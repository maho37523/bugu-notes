package com.dspro.android.media.asr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CloudAsrEngineAndParserTest {
    @get:Rule val directory = TemporaryFolder()
    private val config = CloudAsrConfig(apiKey = "synthetic-key", useCloud = true)
    private val wav = WavHeaderWriter.silenceProbe()
    private val input = AsrAudioInput("wav", wav.size.toLong(), 500, open = { wav.inputStream() })

    @Test fun sendsStreamingMultipartAndKeepsNegotiatedLightweightForm() = runBlocking {
        val requests = mutableListOf<Fixture>()
        val client = CloudAsrClient(open = { endpoint ->
            assertEquals("/v1/audio/transcriptions", endpoint.path)
            val unsupported = requests.isEmpty()
            Fixture(endpoint.toURL(), if (unsupported) 400 else 200,
                if (unsupported) """{"error":"response_format not supported"}""" else """{"text":"测试文字"}""").also { requests.add(it) }
        })
        repeat(2) { assertEquals("""{"text":"测试文字"}""", client.upload(config, input)) }
        assertEquals(3, requests.size)
        assertTrue(requests.first().form.contains("name=\"response_format\""))
        for (request in requests) {
            assertEquals("Bearer synthetic-key", request.headers["Authorization"])
            assertTrue(request.headers["Content-Type"]!!.startsWith("multipart/form-data; boundary="))
            assertTrue(request.form.contains("name=\"model\"\r\n\r\nXingChenAGI/XingChenASR-V3.2-Ultra"))
            assertTrue(request.form.contains("filename=\"audio.wav\""))
            assertTrue(request.form.contains("RIFF"))
            assertEquals(30_000, request.connectTimeout)
            assertEquals(180_000, request.readTimeout)
            assertTrue(request.closed)
        }
        assertTrue(requests.drop(1).none { "response_format" in it.form })
        assertTrue(requests.none { "timestamp_granularities[]" in it.form })
    }

    @Test fun retries429WithTheSpecifiedBackoffAndGroqTimestampField() = runBlocking {
        val delays = mutableListOf<Long>()
        val requests = mutableListOf<Fixture>()
        val client = CloudAsrClient(open = { uri ->
            Fixture(uri.toURL(), if (requests.size < 3) 429 else 200, """{"text":"ok"}""").also { requests.add(it) }
        }, wait = { delays.add(it) })
        val groq = config.select(CloudAsrPreset.GROQ).copy(apiKey = config.apiKey)
        assertEquals("""{"text":"ok"}""", client.upload(groq, input))
        assertEquals(listOf(2000L, 4000, 8000), delays)
        assertTrue(requests.all { "name=\"timestamp_granularities[]\"\r\n\r\nsegment" in it.form })
    }

    @Test fun connectionProbeTreatsEmpty200AsSuccessAndReports401And429() = runBlocking {
        val statuses = ArrayDeque(listOf(200, 401, 429))
        val client = CloudAsrClient(open = { Fixture(it.toURL(), statuses.removeFirst(), "") },
            wait = { error("connection test should report rate limiting immediately") })
        val engine = CloudAsrEngine(AudioDecoder { _, _ -> error("probe must not decode a file") }, directory.root, client = client)
        engine.test(config)
        assertEquals("API Key 无效", runCatching { engine.test(config) }.exceptionOrNull()?.message)
        assertTrue(runCatching { engine.test(config) }.exceptionOrNull()?.message.orEmpty().contains("限流"))
        assertTrue(statuses.isEmpty())
    }

    @Test fun parsesSegmentSpeakersIntegerMillisecondsAndCoarseFallback() {
        val first = CloudAsrResponseParser.parse(
            """{"segments":[{"start":2.5,"end":4.2,"text":"<|zh|>甲","speaker":"A"},{"start":1.0,"end":2.0,"text":"乙","speaker":"B"}]}""",
            10_000, 8000)
        assertEquals(listOf(11_000L, 12_500L), first.map { it.startMs })
        assertEquals(listOf("乙", "甲"), first.map { it.text })
        assertTrue(first.all { it.speaker?.startsWith("说话人") == true })
        val second = CloudAsrResponseParser.parse("""{"utterances":[{"start":1000,"end":1200,"text":"丙","speaker_id":2}]}""", 18_000, 8_000)
        assertEquals(19_200L, second.single().endMs)
        val third = CloudAsrResponseParser.parse("""{"text":"丁"}""", 26_000, 4000)
        assertEquals(TranscriptSegment(26_000, 30_000, "丁"), third.single())
        val formatted = SenseVoiceTextCleaner.format(first + second + third, 30_000)
        assertTrue(formatted.startsWith("[00:11][说话人"))
        assertTrue(formatted.endsWith("[00:26] 丁"))
    }

    @Test fun shortAudioUploadsOriginalAndDiarizeUsesExpandedThreshold() = runBlocking {
        assertTrue(input.copy(bytes = 12_000_000, durationMs = 360_000).canUploadDirectly("ASR-Diarize"))
        assertFalse(input.copy(bytes = 8_000_001).canUploadDirectly(config.model))
        val client = CloudAsrClient(open = { Fixture(it.toURL(), 200, """{"text":"原始文件"}""") })
        val engine = CloudAsrEngine(AudioDecoder { _, _ -> error("direct upload must not decode") }, directory.root,
            describe = { input }, client = client)
        assertEquals(LocalTranscriptResult.Ready("[00:00] 原始文件"), engine.transcribe(config, "fixture") { })
        assertTrue(directory.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun cancellingLiveUploadsClosesConnectionsAndRemovesAllTemporaryWavs() = runBlocking {
        val sequence = AtomicInteger()
        val active = AtomicInteger()
        val both = CompletableDeferred<Unit>()
        val client = CloudAsrClient(open = { uri ->
            if (sequence.incrementAndGet() == 1) Fixture(uri.toURL(), 200, """{"text":"首片"}""")
            else object : HttpURLConnection(uri.toURL()) {
                private val disconnected = CountDownLatch(1)
                override fun getResponseCode(): Int {
                    if (active.incrementAndGet() == 2) both.complete(Unit)
                    try {
                        check(disconnected.await(10, TimeUnit.SECONDS))
                        return 503
                    } finally { active.decrementAndGet() }
                }
                override fun getOutputStream(): OutputStream = object : OutputStream() {
                    override fun write(value: Int) = Unit
                    override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
                }
                override fun connect() = Unit
                override fun disconnect() { disconnected.countDown() }
                override fun usingProxy() = false
            }
        })
        val decoder = AudioDecoder { _, emit ->
            val pcm = FloatArray(ASR_SAMPLE_RATE) { 0.25f }
            repeat(800) { second -> emit(pcm, (second + 1) * 1000L, 800_000) }
            AudioDecodeResult.Decoded(800_000)
        }
        val engine = CloudAsrEngine(decoder, directory.root, client = client)
        val job = launch { engine.transcribe(config, "synthetic") { } }
        withTimeout(7_000) { both.await() }
        assertTrue(sequence.get() >= 3)
        withTimeout(3_000) { job.cancelAndJoin() }
        assertEquals(0, active.get())
        assertTrue(directory.root.listFiles().orEmpty().isEmpty())
    }

    private class Fixture(url: URL, private val status: Int, private val response: String) : HttpURLConnection(url) {
        val headers = mutableMapOf<String, String>()
        private val request = ByteArrayOutputStream()
        val form: String get() = request.toString(Charsets.UTF_8.name())
        var closed = false
        override fun setRequestProperty(key: String, value: String) { headers[key] = value }
        override fun getOutputStream() = request
        override fun getInputStream() = response.byteInputStream()
        override fun getErrorStream() = response.byteInputStream()
        override fun getResponseCode() = status
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
    }
}
