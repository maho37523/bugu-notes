package com.dspro.android.testing

import android.app.Instrumentation
import android.net.Uri
import com.dspro.android.media.asr.AudioDecodeResult
import com.dspro.android.media.asr.AndroidAsrAudioInput
import com.dspro.android.media.asr.isEncryptedAudio
import com.dspro.android.media.HttpRedirectClient
import com.dspro.android.media.PodcastLink
import com.dspro.android.media.PodcastLinkResolver
import java.net.HttpURLConnection
import com.dspro.android.media.asr.StreamingAudioDecoder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

internal object AsrAudioDecodeChecks {
    fun run(test: Instrumentation): String = runBlocking {
        val context = test.targetContext
        val decoder = StreamingAudioDecoder(context)
        val fixture = File.createTempFile("synthetic-asr-", ".wav", context.cacheDir)
        try {
            writeToneFixture(fixture)
            val source = Uri.fromFile(fixture).toString()
            val entered = CompletableDeferred<Unit>()
            val attempt = launch {
                decoder.decode(source) { _, _, _ ->
                    entered.complete(Unit)
                    awaitCancellation()
                }
            }
            withTimeout(10_000) { entered.await() }
            withTimeout(3_000) { attempt.cancelAndJoin() }

            var frames = 0
            var chunks = 0
            var crossings = 0
            var previous = 0f
            var lastMs = 0L
            val result = decoder.decode(source) { samples, elapsedMs, totalMs ->
                check(samples.isNotEmpty() && samples.size < 8192)
                check(elapsedMs >= lastMs && totalMs in 1_999..2_001)
                lastMs = elapsedMs
                frames += samples.size
                chunks++
                for (sample in samples) {
                    check(sample in -1f..1f)
                    if (previous <= 0 && sample > 0) crossings++
                    previous = sample
                }
            }
            check(result == AudioDecodeResult.Decoded(2_000) && lastMs == 2_000L)
            check(abs(frames - 32_000) <= 1 && abs(crossings - 880) <= 1 && chunks > 1)
            val direct = checkNotNull(AndroidAsrAudioInput(context).describe(source))
            check(direct.canUploadDirectly("fixture") && direct.bytes == fixture.length() && !isEncryptedAudio(fixture))
            val rss = """<rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
                <item><title>测试 &amp; 正片</title><enclosure url="https://media.example.invalid/episode.mp3"/></item>
                </channel></rss>"""
            val resolver = PodcastLinkResolver(HttpRedirectClient(checkHost = {}, open = { url ->
                object : HttpURLConnection(url) {
                    override fun getResponseCode() = 200
                    override fun getContentType() = "application/rss+xml"
                    override fun getInputStream() = rss.byteInputStream()
                    override fun disconnect() = Unit
                    override fun connect() = Unit
                    override fun usingProxy() = false
                }
            }))
            val episode = resolver.resolve("https://media.example.invalid/feed.xml") as PodcastLink.Audio
            check(episode.title == "测试 & 正片" && episode.url.path == "/episode.mp3")
            "native RSS and original WAV fast path verified; 44.1 kHz stereo WAV decoded and resampled into $frames mono frames in $chunks buffers; cancelled decoder released before retry"
        } finally {
            fixture.delete()
        }
    }

    private fun writeToneFixture(file: File) {
        val rate = 44_100
        val frames = rate * 2
        val size = frames * 4
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
        header.putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
        header.put("data".toByteArray()).putInt(size)
        file.outputStream().buffered().use { output ->
            output.write(header.array())
            val stereoFrame = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(frames) { index ->
                val wave = sin(index * (2 * PI * 440 / rate))
                stereoFrame.clear()
                stereoFrame.putShort((wave * 24_000).toInt().toShort()).putShort((wave * 8_000).toInt().toShort())
                output.write(stereoFrame.array())
            }
        }
    }
}
