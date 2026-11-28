package com.dspro.android.testing

import android.app.Instrumentation
import android.webkit.CookieManager
import com.dspro.android.domain.media.MediaSource
import com.dspro.android.media.HttpRedirectClient
import com.dspro.android.media.PlatformMediaResolver
import com.dspro.android.media.RemoteAudioTrackExtractor
import com.dspro.android.media.RemoteAudioExtractResult
import com.dspro.android.media.asr.M4aAudioSlicer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File

internal object RemoteAudioExtractChecks {
    fun run(test: Instrumentation, shareUrl: String, phase: String): String = runBlocking {
        val context = test.targetContext
        if (phase == "local") return@runBlocking localBenchmark(context.cacheDir)
        val resolver = PlatformMediaResolver(
            HttpRedirectClient(),
            cookieFor = { CookieManager.getInstance().getCookie(it) },
        )
        val resolved = requireNotNull(resolver.resolve(shareUrl)) { "share page unresolved" }
        val stream = requireNotNull(resolved.video) { "no video stream" }
        val extractor = RemoteAudioTrackExtractor(context.cacheDir)
        val shortMs = 90_000L
        val short = extractWithRetry(extractor, stream, shortMs)
        val shortStats = when (short) {
            is RemoteAudioExtractResult.Success -> JSONObject().apply {
                put("networkBytes", short.networkBytes)
                put("declaredBytes", short.declaredBytes)
                put("outBytes", short.audioFile.length())
                put("audioMs", short.durationMs)
                put("ms", short.extractMs)
                put("ratio", if (short.declaredBytes > 0) short.networkBytes.toDouble() / short.declaredBytes else 0.0)
            }.also { short.audioFile.delete() }
            is RemoteAudioExtractResult.Fallback -> throw IllegalStateException("short probe failed: ${short.reason}")
        }
        val localRef = localDownloadReference(context.cacheDir)
        val fullSummary = if (phase == "full") {
            val full = extractor.extractForTranscript(stream, stopAfterMs = null, singleFile = true)
            when (full) {
                is RemoteAudioExtractResult.Success -> {
                    val ratio = if (full.declaredBytes > 0) full.networkBytes.toDouble() / full.declaredBytes else 0.0
                    val outBytes = full.audioFile.length()
                    val sliceCheck = M4aAudioSlicer.slice(full.audioFile, context.cacheDir)
                    val ok = sliceCheck is com.dspro.android.media.asr.M4aSliceResult.Success && sliceCheck.totalDurationMs > 7_000_000
                    full.audioFile.delete()
                    check(ok) { "full slice integrity failed" }
                    "full network=${full.networkBytes} declared=${full.declaredBytes} out=$outBytes ratio=${"%.3f".format(ratio)} ms=${full.extractMs} durationMs=${full.durationMs}"
                }
                is RemoteAudioExtractResult.Fallback -> throw IllegalStateException("full extract failed: ${full.reason}")
            }
        } else {
            "full skipped"
        }
        buildString {
            append("share=$shareUrl streamHost=")
            append(runCatching { java.net.URI(stream.url).host }.getOrDefault("?"))
            append(" short=")
            append(shortStats)
            if (localRef != null) {
                append(" localFileBytes=")
                append(localRef.length())
            }
            append(' ')
            append(fullSummary)
        }
    }

    private suspend fun extractWithRetry(
        extractor: RemoteAudioTrackExtractor,
        stream: MediaSource,
        stopAfterMs: Long?,
    ): RemoteAudioExtractResult {
        var last: RemoteAudioExtractResult = RemoteAudioExtractResult.Fallback("uninitialized")
        repeat(3) { attempt ->
            last = extractor.extractForTranscript(stream, stopAfterMs = stopAfterMs, singleFile = true)
            if (last is RemoteAudioExtractResult.Success) return last
            if (attempt < 2) kotlinx.coroutines.delay(1_500L)
        }
        return last
    }

    private fun localDownloadReference(cacheDir: File): File? =
        cacheDir.listFiles()?.filter { it.name.startsWith("distill-track-") && it.name.endsWith(".mp4") }
            ?.maxByOrNull { it.length() }

    private suspend fun localBenchmark(cacheDir: File): String {
        val local = localDownloadReference(cacheDir) ?: throw IllegalStateException("no local distill-track mp4")
        val started = System.nanoTime()
        val slice = M4aAudioSlicer.slice(local, cacheDir)
        val elapsed = (System.nanoTime() - started) / 1_000_000
        when (slice) {
            is com.dspro.android.media.asr.M4aSliceResult.Success -> {
                val outBytes = slice.chunks.sumOf { it.byteSize }
                slice.chunks.forEach { it.file.delete() }
                return "local container=${local.length()} audioOut=$outBytes durationMs=${slice.totalDurationMs} sliceMs=$elapsed chunks=${slice.chunks.size}"
            }
            is com.dspro.android.media.asr.M4aSliceResult.Fallback -> throw IllegalStateException("local slice: ${slice.reason}")
        }
    }
}