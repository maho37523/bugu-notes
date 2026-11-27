package com.dspro.android.media.asr

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.dspro.android.media.DistillTrace
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer

internal data class M4aSliceChunk(
    val index: Int,
    val file: File,
    val startMs: Long,
    val endMs: Long,
    val byteSize: Long,
)

internal sealed class M4aSliceResult {
    data class Success(val chunks: List<M4aSliceChunk>, val totalDurationMs: Long) : M4aSliceResult()
    data class Fallback(val reason: String) : M4aSliceResult()
}

internal object M4aAudioSlicer {
    const val TARGET_CHUNK_MS = 90_000L
    private const val MIME_AAC = "audio/mp4a-latm"

    suspend fun slice(source: File, outputDir: File): M4aSliceResult {
        if (!source.isFile || source.length() < 8) return fallback("not a file")
        if (!outputDir.isDirectory && !outputDir.mkdirs() && !outputDir.isDirectory) return fallback("output dir")
        val created = mutableListOf<File>()
        val started = System.nanoTime()
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(source.absolutePath)
            val audioTrack = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME) == MIME_AAC
            } ?: return fallback("no aac track")
            val format = extractor.getTrackFormat(audioTrack)
            extractor.selectTrack(audioTrack)

            val chunks = mutableListOf<M4aSliceChunk>()
            var chunkIndex = 1
            var chunkStartMs = 0L
            var chunkFile: File? = null
            var muxerTrack = -1
            var chunkBytes = 0L
            var totalDurationMs = 0L

            fun closeMuxer(endMs: Long) {
                runCatching {
                    muxer?.stop()
                }
                runCatching {
                    muxer?.release()
                }
                muxer = null
                val file = chunkFile
                if (file != null && chunkBytes > 0) {
                    chunks += M4aSliceChunk(chunkIndex, file, chunkStartMs, endMs, file.length())
                    chunkIndex++
                } else {
                    file?.delete()
                    created.remove(file)
                }
                chunkFile = null
                chunkBytes = 0L
            }

            fun openChunk() {
                val file = File.createTempFile("asr-", ".m4a", outputDir)
                created += file
                chunkFile = file
                val next = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxerTrack = next.addTrack(format)
                next.start()
                muxer = next
            }

            val bufferSize = (if (android.os.Build.VERSION.SDK_INT >= 29) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 262144) else 262144).coerceAtLeast(65536)
            val buffer = ByteBuffer.allocate(bufferSize)
            val info = android.media.MediaCodec.BufferInfo()
            var sawSample = false

            while (true) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime
                val sampleMs = (sampleTimeUs / 1_000L).coerceAtLeast(0L)
                val durationSoFar = sampleMs - chunkStartMs
                if (chunkBytes > 0 && durationSoFar >= TARGET_CHUNK_MS) {
                    closeMuxer(sampleMs)
                    chunkStartMs = sampleMs
                }
                if (muxer == null) openChunk()
                info.offset = 0
                info.size = sampleSize
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_SYNC_FRAME else 0
                info.presentationTimeUs = (sampleTimeUs - chunkStartMs * 1_000L).coerceAtLeast(0L)
                buffer.position(0)
                buffer.limit(sampleSize)
                checkNotNull(muxer).writeSampleData(muxerTrack, buffer, info)
                chunkBytes += sampleSize
                sawSample = true
                totalDurationMs = maxOf(totalDurationMs, sampleMs)
                if (!extractor.advance()) break
            }

            if (!sawSample) return cleanup(created, fallback("empty track"))
            val lastMs = maxOf(totalDurationMs, chunkStartMs + 1)
            closeMuxer(lastMs)
            if (chunks.isEmpty()) return cleanup(created, fallback("no chunks"))

            val elapsed = (System.nanoTime() - started) / 1_000_000
            DistillTrace.i(
                "m4a_slice_done",
                mapOf(
                    "chunks" to chunks.size,
                    "ms" to elapsed,
                    "bytes" to chunks.sumOf { it.byteSize },
                ),
            )
            return M4aSliceResult.Success(chunks, lastMs.coerceAtLeast(1))
        } catch (error: kotlin.coroutines.cancellation.CancellationException) {
            created.forEach { it.delete() }
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            DistillTrace.w("m4a_slice_fail", mapOf("reason" to error.javaClass.simpleName))
            return cleanup(created, fallback(error.javaClass.simpleName))
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private fun cleanup(files: MutableList<File>, result: M4aSliceResult): M4aSliceResult {
        files.forEach { it.delete() }
        files.clear()
        return result
    }

    private fun fallback(reason: String): M4aSliceResult {
        DistillTrace.i("m4a_slice_fallback", mapOf("reason" to reason))
        return M4aSliceResult.Fallback(reason)
    }
}