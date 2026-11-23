package com.dspro.android.media.asr

import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class CloudAsrStreamingPipelineTest {
    @get:Rule val files = TemporaryFolder()
    private val config = CloudAsrConfig(apiKey = "fixture", useCloud = true, fallback = false)

    @Test fun startsFirstUploadBeforeDecoderFinishesAndRunsFourUploadsWithBoundedWavs() = runBlocking {
        val wavs = files.newFolder()
        val firstUpload = CompletableDeferred<Unit>()
        val fourUploads = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val decoded = AtomicBoolean()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val client = CloudAsrClient(open = { uri ->
            Response(uri.toURL()) {
                if (active.incrementAndGet() == 1 && !firstUpload.isCompleted) {
                    assertFalse(decoded.get())
                    firstUpload.complete(Unit)
                }
                peak.accumulateAndGet(active.get(), ::maxOf)
                if (active.get() == 4) fourUploads.complete(Unit)
                try {
                    check(release.await(12, TimeUnit.SECONDS))
                    200
                } finally {
                    active.decrementAndGet()
                }
            }
        })
        val decoder = decoder(5) { second ->
            if (second == 95) withTimeout(8_000) { firstUpload.await() }
            if (second == 5 * 95) decoded.set(true)
        }
        val engine = CloudAsrEngine(decoder, wavs, client = client)
        val progress = ConcurrentLinkedQueue<CloudAsrProgress>()
        val task = async { engine.transcribe(config, "synthetic", onProgress = progress::add) }
        try {
            withTimeout(10_000) { fourUploads.await() }
            assertFalse(decoded.get())
            assertEquals(4, active.get())
            assertTrue(wavs.listFiles().orEmpty().sumOf(File::length) <= 35_000_000L)
        } finally {
            release.countDown()
        }
        assertTrue(task.await() is LocalTranscriptResult.Ready)
        assertEquals(4, peak.get())
        val last = progress.last()
        assertEquals(475_000L, last.processedMs)
        assertEquals(4, last.parallelism)
        assertTrue(wavs.listFiles().orEmpty().isEmpty())
        val label = DistillProgress(
            DistillStage.TRANSCRIBING_CLOUD,
            processedMs = 920_000,
            totalMs = 2_200_000,
            parallelism = 4,
            completedChunks = 2,
            totalChunks = 5,
            cloudPhase = CloudAsrPhase.UPLOADING,
        ).label
        assertTrue(AsrProgressFormatter.containsChunkFraction(label))
        assertTrue(label.contains("2/5"))
    }

    @Test fun throttlingHalvesTheSharedLimitThenRecoversOneSlotPerFourSuccessfulChunks() = runBlocking {
        val responses = AtomicInteger()
        val pauses = mutableListOf<Long>()
        val client = CloudAsrClient(open = { uri ->
            Response(uri.toURL()) {
                when (responses.incrementAndGet()) {
                    1 -> 429
                    2 -> 503
                    else -> 200
                }
            }
        }, wait = { pauses.add(it) })
        val oneSecond = AudioDecoder { _, emit ->
            emit(FloatArray(ASR_SAMPLE_RATE) { 0.25f }, 1000, 1000)
            AudioDecodeResult.Decoded(1000)
        }
        val engine = CloudAsrEngine(oneSecond, files.newFolder(), client = client)
        val limits = mutableListOf<Int>()
        repeat(12) {
            assertTrue(engine.transcribe(config, "fixture") { limits += it.parallelism } is LocalTranscriptResult.Ready)
            val successes = it + 1
            assertEquals(1 + successes / 4, client.limiter.limit)
        }
        assertEquals(listOf(2000L, 4000L), pauses)
        assertEquals(listOf(4, 2, 1, 2, 3, 4), limits.fold(mutableListOf<Int>()) { changes, limit ->
            if (changes.lastOrNull() != limit) changes.add(limit)
            changes
        })
    }

    @Test fun persistedResultsSkipSuccessfulChunksAfterEngineRestartAndClearAfterCacheCommit() = runBlocking {
        val wavs = files.newFolder()
        val cache = LocalTranscriptCache(files.newFolder())
        val attempted = ConcurrentLinkedQueue<Int>()
        fun router(failMiddle: Boolean): UnifiedTranscriptRouter {
            val uploads = AtomicInteger()
            val client = CloudAsrClient(open = { uri ->
                Response(uri.toURL()) { sample ->
                    val chunk = sample / 2048
                    attempted.add(chunk)
                    if (failMiddle && uploads.incrementAndGet() == 2) 500 else 200
                }
            })
            val engine = CloudAsrEngine(decoder(3), wavs, client = client)
            return UnifiedTranscriptRouter(LocalMediaTranscriptProvider { _, _, _ -> error("fallback disabled") },
                cache, loadConfig = { config }, cloud = engine::transcribe, clearCloudCheckpoints = engine::clearCheckpoints)
        }
        val page = "https://example.test/episode"
        val before = TranscriptFingerprint.remote("https://example.test/audio?token=before")
        val after = TranscriptFingerprint.remote("https://example.test/audio?token=after")
        assertTrue(router(true).transcribe("old-download", "capture", page, before) {} is LocalTranscriptResult.Error)
        assertTrue(attempted.size >= 2)
        assertNull(cache.get(before))
        assertEquals(2, wavs.walk().count { it.extension == "json" })
        assertFalse(wavs.walk().any { it.extension == "wav" })

        attempted.clear()
        val result = router(false).transcribe("new-download", "capture", page, after) {} as LocalTranscriptResult.Ready
        assertEquals(1, attempted.size)
        assertEquals(result.text, cache.get(after))
        assertEquals(result.text, router(false).cachedRemote(page, "capture"))
        assertEquals(3, result.text.lines().size)
        assertFalse(wavs.walk().any(File::isFile))
    }

    private fun decoder(count: Int, onSecond: suspend (Int) -> Unit = {}) = AudioDecoder { _, emit ->
        val seconds = count * 95
        repeat(count) { chunk ->
            val pcm = FloatArray(ASR_SAMPLE_RATE) { 0.25f + chunk / 16f }
            repeat(95) { second ->
                val elapsed = chunk * 95 + second + 1
                emit(pcm, elapsed * 1000L, seconds * 1000L)
                onSecond(elapsed)
            }
        }
        AudioDecodeResult.Decoded(seconds * 1000L)
    }

    private class Response(url: URL, private val status: (Int) -> Int) : HttpURLConnection(url) {
        private var sample = 0

        override fun getOutputStream(): OutputStream = object : OutputStream() {
            override fun write(value: Int) = Unit
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                if (length >= 46 && bytes[offset] == 'R'.code.toByte() && bytes[offset + 1] == 'I'.code.toByte()) {
                    sample = (bytes[offset + 44].toInt() and 255) or ((bytes[offset + 45].toInt() and 255) shl 8)
                }
            }
        }

        override fun getResponseCode() = status(sample)
        override fun getInputStream() = """{"text":"已完成片段 $sample"}""".byteInputStream()
        override fun getErrorStream() = "".byteInputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }
}
