package com.dspro.android.media.asr

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.dspro.android.data.notes.DistillProgressThrottle
import com.dspro.android.media.DistillTrace
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer

internal object M4aSliceMux {
    private const val MIME_AAC = "audio/mp4a-latm"

    suspend fun sliceFromExtractor(
        extractor: MediaExtractor,
        outputDir: File,
        stopAfterMs: Long? = null,
        maxChunkMs: Long = M4aAudioSlicer.TARGET_CHUNK_MS,
        onSampleProgress: ((processedMs: Long, totalMs: Long?) -> Unit)? = null,
    ): M4aSliceResult {
        val created = mutableListOf<File>()
        val started = System.nanoTime()
        var muxer: MediaMuxer? = null
        try {
            val audioTrack = (0 until extractor.trackCount).firstOrNull { index ->
                val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
                mime == MIME_AAC || mime.startsWith("audio/")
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
            val throttle = DistillProgressThrottle(400)
            val declaredTotalMs = format.getLong(MediaFormat.KEY_DURATION)
                .takeIf { it > 0 }
                ?.let { it / 1_000L }

            fun closeMuxer(endMs: Long) {
                runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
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
            val info = MediaCodec.BufferInfo()
            var sawSample = false

            while (true) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime
                val sampleMs = (sampleTimeUs / 1_000L).coerceAtLeast(0L)
                if (stopAfterMs != null && sampleMs > stopAfterMs) break
                val durationSoFar = sampleMs - chunkStartMs
                if (chunkBytes > 0 && durationSoFar >= maxChunkMs) {
                    closeMuxer(sampleMs)
                    chunkStartMs = sampleMs
                }
                if (muxer == null) openChunk()
                info.offset = 0
                info.size = sampleSize
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_SYNC_FRAME else 0
                info.presentationTimeUs = (sampleTimeUs - chunkStartMs * 1_000L).coerceAtLeast(0L)
                buffer.position(0)
                buffer.limit(sampleSize)
                checkNotNull(muxer).writeSampleData(muxerTrack, buffer, info)
                chunkBytes += sampleSize
                sawSample = true
                totalDurationMs = maxOf(totalDurationMs, sampleMs)
                throttle.emit {
                    onSampleProgress?.invoke(
                        sampleMs,
                        declaredTotalMs ?: totalDurationMs.takeIf { it > 0 },
                    )
                }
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