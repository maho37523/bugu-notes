package com.dspro.android.media.asr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.OutputStream
import java.net.HttpURLConnection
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
        val earlyUpload = progress.firstOrNull { it.phase == CloudAsrPhase.UPLOADING && it.detail?.contains("0/") == true }
        assertNotNull(earlyUpload)
        assertFalse(decodeDone.isCompleted)
        assertTrue(task.await() is LocalTranscriptResult.Ready)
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