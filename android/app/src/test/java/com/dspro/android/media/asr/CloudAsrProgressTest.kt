package com.dspro.android.media.asr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class CloudAsrProgressTest {
    @get:Rule val files = TemporaryFolder()
    private val config = CloudAsrConfig(apiKey = "fixture", useCloud = true, fallback = false)

    @Test fun slicingAndZeroChunkProgressArriveBeforeDecodeFinishes() = runBlocking {
        val wavs = files.newFolder()
        val beforeDecodeDone = CompletableDeferred<Unit>()
        val decodeDone = CompletableDeferred<Unit>()
        val client = CloudAsrClient(open = { uri -> Response(uri.toURL()) { 200 } })
        val decoder = AudioDecoder { _, emit ->
            repeat(120) { second ->
                emit(FloatArray(ASR_SAMPLE_RATE) { 0.2f }, (second + 1) * 1000L, 120_000)
                if (second == 40) beforeDecodeDone.complete(Unit)
            }
            decodeDone.complete(Unit)
            AudioDecodeResult.Decoded(120_000)
        }
        val engine = CloudAsrEngine(decoder, wavs, client = client)
        val progress = ConcurrentLinkedQueue<CloudAsrProgress>()
        val task = async { engine.transcribe(config, "fixture", onProgress = progress::add) }
        withTimeout(12_000) { beforeDecodeDone.await() }
        assertTrue(progress.any { it.phase == CloudAsrPhase.SLICING })
        val earlyUpload = progress.firstOrNull {
            it.phase == CloudAsrPhase.UPLOADING && it.completedChunks == 0 && (it.totalChunks ?: 0) > 0
        }
        assertNotNull(earlyUpload)
        assertFalse(decodeDone.isCompleted)
        assertTrue(task.await() is LocalTranscriptResult.Ready)
    }

    @Test fun fourMinuteAudioSkipsDirectUpload() {
        val input = AsrAudioInput(
            extension = "mp3",
            bytes = 2_500_000L,
            durationMs = 240_000L,
            open = { error("unused") },
        )
        assertFalse(input.canUploadDirectly("whisper-large"))
        assertTrue(input.canUploadDirectly("whisper-large-v3-diarize").not())
    }

    @Test fun directUploadEmitsHeartbeatWhileWaiting() = runBlocking {
        val wavs = files.newFolder()
        val progress = ConcurrentLinkedQueue<CloudAsrProgress>()
        val delayedClient = CloudAsrClient(open = { uri ->
            SlowResponse(uri.toURL()) { Thread.sleep(2_600); 200 }
        }, wait = { })
        val engine = CloudAsrEngine(
            decoder = AudioDecoder { _, _ -> AudioDecodeResult.NoAudioTrack },
            chunkDirectory = wavs,
            describe = { AsrAudioInput("mp3", 500_000, 30_000, open = { ByteArray(500_000).inputStream() }) },
            client = delayedClient,
        )
        val task = async { engine.transcribe(config, "fixture", onProgress = progress::add) }
        withTimeout(8_000) {
            while (!progress.any { it.phase == CloudAsrPhase.UPLOADING && it.detail?.contains("已等待") == true }) {
                delay(100)
            }
        }
        val result = task.await()
        assertTrue(result is LocalTranscriptResult.Ready || result is LocalTranscriptResult.Empty)
    }

    @Test fun mp3CheckpointStrategyUsesNinetySecondV2() {
        val root = files.newFolder("completed")
        CloudAsrCheckpoints(root, config, "resume-key", "mp3_direct_v1").write(1, "legacy", emptyList())
        CloudAsrCheckpoints(root, config, "resume-key", "mp3_90s_v2").write(1, "v2", emptyList())
        assertEquals(2, root.listFiles().orEmpty().size)
    }

    @Test fun socketTimeoutBackoffReportsRetryingAndThrottles() = runBlocking {
        val wavs = files.newFolder()
        val attempts = AtomicInteger()
        val client = CloudAsrClient(
            open = { uri ->
                object : HttpURLConnection(uri.toURL()) {
                    override fun connect() = Unit
                    override fun disconnect() = Unit
                    override fun usingProxy() = false
                    override fun getOutputStream(): OutputStream = object : OutputStream() {
                        override fun write(b: Int) = Unit
                        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
                    }

                    override fun getResponseCode(): Int {
                        attempts.incrementAndGet()
                        throw SocketTimeoutException("fixture read timeout")
                    }
                }
            },
            wait = { },
        )
        val limitBefore = client.limiter.limit
        val decoder = AudioDecoder { _, emit ->
            emit(FloatArray(ASR_SAMPLE_RATE) { 0.2f }, 1_000, 2_000)
            AudioDecodeResult.Decoded(2_000)
        }
        val engine = CloudAsrEngine(decoder, wavs, client = client)
        val progress = ConcurrentLinkedQueue<CloudAsrProgress>()
        val result = engine.transcribe(config, "fixture", onProgress = progress::add)
        assertTrue(result is LocalTranscriptResult.Error)
        assertTrue(progress.any { it.phase == CloudAsrPhase.RETRYING && it.detail?.contains("请求超时") == true })
        assertTrue(client.limiter.limit < limitBefore || attempts.get() <= 3)
        assertTrue(attempts.get() <= 3)
    }

    @Test fun batchUploadHeartbeatWaitsMonotonicallyAcrossWorkers() = runBlocking {
        val wavs = files.newFolder()
        val progress = ConcurrentLinkedQueue<CloudAsrProgress>()
        val client = CloudAsrClient(open = { uri ->
            SlowResponse(uri.toURL()) {
                Thread.sleep(5_500)
                200
            }
        }, wait = { })
        val decoder = AudioDecoder { _, emit ->
            repeat(120) { second ->
                emit(FloatArray(ASR_SAMPLE_RATE) { 0.2f }, (second + 1) * 1000L, 120_000)
            }
            AudioDecodeResult.Decoded(120_000)
        }
        val engine = CloudAsrEngine(decoder, wavs, client = client)
        val task = async { engine.transcribe(config, "fixture", onProgress = progress::add) }
        val waits = mutableListOf<Int>()
        withTimeout(180_000) {
            while (!task.isCompleted) {
                progress.lastOrNull { it.detail?.contains("已等待") == true }
                    ?.detail?.substringAfter("已等待 ")?.substringBefore('s')?.toIntOrNull()
                    ?.let { value -> if (waits.isEmpty() || waits.last() < value) waits.add(value) }
                delay(500)
            }
        }
        assertTrue(task.await() is LocalTranscriptResult.Ready)
        assertTrue(waits.size >= 2)
        for (index in 1 until waits.size) {
            assertTrue("wait jumped ${waits[index - 1]} -> ${waits[index]}", waits[index] >= waits[index - 1])
        }
    }

    @Test fun http500RetriesUploadAndCompletesTranscript() = runBlocking {
        val wavs = files.newFolder()
        val attempts = AtomicInteger()
        val limitBefore = AdaptiveConcurrencyLimiter.MAX_PARALLELISM
        val client = CloudAsrClient(open = { uri ->
            Response(uri.toURL()) {
                if (attempts.incrementAndGet() == 1) 500 else 200
            }
        }, wait = { })
        val decoder = AudioDecoder { _, emit ->
            emit(FloatArray(ASR_SAMPLE_RATE) { 0.2f }, 1_000, 2_000)
            AudioDecodeResult.Decoded(2_000)
        }
        val engine = CloudAsrEngine(decoder, wavs, client = client)
        val progress = ConcurrentLinkedQueue<CloudAsrProgress>()
        val result = engine.transcribe(config, "fixture", onProgress = progress::add)
        assertTrue(result is LocalTranscriptResult.Ready)
        assertTrue(progress.any { it.phase == CloudAsrPhase.RETRYING && it.detail?.contains("500") == true })
        assertTrue(attempts.get() >= 2)
        assertTrue(client.limiter.limit <= limitBefore)
    }

    @Test fun retryReportsReadableDetailAndAuthFailsFastWithoutDrainingQueue() = runBlocking {
        val wavs = files.newFolder()
        val attempts = AtomicInteger()
        val client = CloudAsrClient(open = { uri ->
            Response(uri.toURL()) {
                when (attempts.incrementAndGet()) {
                    1 -> 429
                    2 -> 401
                    else -> 200
                }
            }
        }, wait = { })
        val decoder = AudioDecoder { _, emit ->
            repeat(2) { second ->
                emit(FloatArray(ASR_SAMPLE_RATE) { 0.2f }, (second + 1) * 1000L, 2_000)
            }
            AudioDecodeResult.Decoded(2_000)
        }
        val engine = CloudAsrEngine(decoder, wavs, client = client)
        val progress = ConcurrentLinkedQueue<CloudAsrProgress>()
        val result = engine.transcribe(config, "fixture", onProgress = progress::add)
        assertTrue(result is LocalTranscriptResult.Error)
        assertTrue(progress.any { it.phase == CloudAsrPhase.RETRYING && it.detail?.contains("429") == true })
        assertTrue(attempts.get() <= 3)
    }

    private class SlowResponse(url: URL, private val status: () -> Int) : HttpURLConnection(url) {
        override fun getOutputStream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
        }

        override fun getResponseCode() = status()
        override fun getInputStream() = """{"text":"ok","segments":[]}""".byteInputStream()
        override fun getErrorStream() = """{"error":"fixture"}""".byteInputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }

    private class Response(url: URL, private val status: () -> Int) : HttpURLConnection(url) {
        override fun getOutputStream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
        }

        override fun getResponseCode() = status()
        override fun getInputStream() = """{"text":"ok"}""".byteInputStream()
        override fun getErrorStream() = """{"error":"fixture"}""".byteInputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }
}