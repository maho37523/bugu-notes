package com.dspro.android.media

import android.media.MediaExtractor
import android.media.MediaFormat
import com.dspro.android.domain.media.MediaSource
import com.dspro.android.media.asr.M4aAudioSlicer
import com.dspro.android.media.asr.M4aSliceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

internal sealed class RemoteAudioExtractResult {
    data class Success(
        val audioFile: File,
        val durationMs: Long,
        val networkBytes: Long,
        val declaredBytes: Long,
        val containerDurationMs: Long,
        val extractMs: Long,
    ) : RemoteAudioExtractResult()

    data class Fallback(val reason: String) : RemoteAudioExtractResult()
}

/** Instrumentation / lab only — not invoked from production [TranscriptMediaDownloader]. */
internal class RemoteAudioTrackExtractor(private val cacheDir: File) {

    suspend fun extractForTranscript(
        video: MediaSource,
        stopAfterMs: Long? = null,
        singleFile: Boolean = true,
    ): RemoteAudioExtractResult = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        val headered = video.headers + mapOf("Accept-Encoding" to "identity")
        val metaSource = RemoteRangeMediaDataSource(video.url, headered)
        val declared = runCatching { metaSource.getSize() }.getOrDefault(-1L)
        val containerDurationMs = probeContainerDuration(metaSource) ?: -1L
        val dataSource = RemoteRangeMediaDataSource(video.url, headered)
        val sliceDir = File(cacheDir, "remote-audio-${System.nanoTime()}").also { it.mkdirs() }
        try {
            val slice = M4aAudioSlicer.sliceFromDataSource(
                dataSource,
                sliceDir,
                stopAfterMs = stopAfterMs,
                maxChunkMs = if (singleFile) Long.MAX_VALUE / 2 else M4aAudioSlicer.TARGET_CHUNK_MS,
            )
            when (slice) {
                is M4aSliceResult.Success -> {
                    val audio = slice.chunks.singleOrNull()?.file
                        ?: return@withContext RemoteAudioExtractResult.Fallback("chunked remote audio unsupported")
                    val elapsed = (System.nanoTime() - started) / 1_000_000
                    val read = dataSource.bytesRead()
                    DistillTrace.i(
                        "remote_audio_extract_ok",
                        mapOf(
                            "network" to read,
                            "declared" to declared,
                            "out" to audio.length(),
                            "audioMs" to slice.totalDurationMs,
                            "ms" to elapsed,
                        ),
                    )
                    RemoteAudioExtractResult.Success(
                        audioFile = audio,
                        durationMs = slice.totalDurationMs,
                        networkBytes = read,
                        declaredBytes = declared,
                        containerDurationMs = containerDurationMs,
                        extractMs = elapsed,
                    )
                }
                is M4aSliceResult.Fallback -> RemoteAudioExtractResult.Fallback(slice.reason)
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            DistillTrace.w("remote_audio_extract_fail", mapOf("reason" to error.javaClass.simpleName))
            RemoteAudioExtractResult.Fallback(error.message ?: error.javaClass.simpleName)
        } finally {
            sliceDir.listFiles()?.forEach { child ->
                if (!child.name.endsWith(".m4a")) child.delete()
            }
        }
    }

    private fun probeContainerDuration(dataSource: android.media.MediaDataSource): Long? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(dataSource)
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
                mime.startsWith("audio/")
            } ?: return null
            val format = extractor.getTrackFormat(track)
            if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1000 else null
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }
}