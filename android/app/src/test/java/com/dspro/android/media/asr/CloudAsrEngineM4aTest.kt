package com.dspro.android.media.asr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

class CloudAsrEngineM4aTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun m4aChunksReportSlicingUploadingAndUseAudioMp4() = runBlocking {
        val wavs = directory.newFolder("chunks")
        val source = directory.newFile("clip.mp4").absolutePath
        val chunkFile = directory.newFile("chunk1.m4a")
        chunkFile.writeBytes(ByteArray(128) { 1 })
        val phases = mutableListOf<Pair<CloudAsrPhase, String?>>()
        val uploads = AtomicInteger()
        val captured = mutableListOf<M4aFixture>()
        val client = CloudAsrClient(open = { uri ->
            M4aFixture(uri.toURL(), 200, """{"text":"无损片"}""").also {
                uploads.incrementAndGet()
                captured += it
            }
        })
        val engine = CloudAsrEngine(
            decoder = AudioDecoder { _, _ -> error("m4a path must not decode") },
            chunkDirectory = wavs,
            describe = { null },
            client = client,
            sliceM4a = { _, _, _ ->
                M4aSliceResult.Success(
                    listOf(
                        M4aSliceChunk(1, chunkFile, 0, 90_000, chunkFile.length()),
                    ),
                    90_000,
                )
            },
        )
        val result = engine.transcribe(CloudAsrConfig(apiKey = "k", useCloud = true), "file://$source") {
            phases += it.phase to it.detail
        }
        assertTrue(result is LocalTranscriptResult.Ready)
        assertEquals(1, uploads.get())
        assertTrue(phases.any { it.first == CloudAsrPhase.SLICING })
        assertTrue(phases.any { it.first == CloudAsrPhase.UPLOADING && it.second == "上传中" })
        assertTrue(phases.any { it.first == CloudAsrPhase.COMPLETED })
        val body = String(captured.single().form, Charsets.UTF_8)
        assertTrue(body.contains("Content-Type: audio/mp4"))
        assertTrue(body.contains("filename=\"chunk.m4a\""))
    }

    @Test fun unsupportedM4aUploadFallsBackToWavPipeline() = runBlocking {
        val wavs = directory.newFolder("wav")
        val source = directory.newFile("clip.mp4").absolutePath
        val chunkFile = directory.newFile("chunk1.m4a")
        chunkFile.writeBytes(ByteArray(64))
        var decodeRuns = 0
        val attempt = AtomicInteger()
        val client = CloudAsrClient(open = { uri ->
            when (attempt.incrementAndGet()) {
                1 -> M4aFixture(uri.toURL(), 415, """{"error":"unsupported file extension m4a"}""")
                else -> M4aFixture(uri.toURL(), 200, """{"text":"wav回退"}""")
            }
        })
        val engine = CloudAsrEngine(
            decoder = AudioDecoder { _, emit ->
                decodeRuns++
                emit(FloatArray(ASR_SAMPLE_RATE), 1_000, 1_000)
                AudioDecodeResult.Decoded(1_000)
            },
            chunkDirectory = wavs,
            client = client,
            sliceM4a = { _, _, _ ->
                M4aSliceResult.Success(
                    listOf(M4aSliceChunk(1, chunkFile, 0, 1_000, chunkFile.length())),
                    1_000,
                )
            },
        )
        val result = engine.transcribe(CloudAsrConfig(apiKey = "k", useCloud = true), "file://$source") { }
        assertTrue(result is LocalTranscriptResult.Ready)
        assertTrue(decodeRuns >= 1)
    }

    @Test fun shortM4aCanUploadDirectly() {
        val input = AsrAudioInput("m4a", 2_000_000, 45_000, open = { error("unused") })
        assertTrue(input.canUploadDirectly("whisper-1"))
    }

    private class M4aFixture(url: URL, private val status: Int, private val response: String) : HttpURLConnection(url) {
        val form: ByteArray get() = request.toByteArray()
        var streamingContentLength: Int = 0
            private set
        private val request = ByteArrayOutputStream()
        var closed = false

        override fun setRequestProperty(key: String, value: String) = Unit
        override fun setFixedLengthStreamingMode(contentLength: Int) {
            streamingContentLength = contentLength
        }

        override fun getOutputStream(): OutputStream = request
        override fun getInputStream() = response.byteInputStream()
        override fun getErrorStream() = response.byteInputStream()
        override fun getResponseCode() = status
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
    }
}