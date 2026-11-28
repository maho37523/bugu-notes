package com.dspro.android.media.asr

import android.media.MediaExtractor
import com.dspro.android.media.DistillTrace
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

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

    suspend fun slice(
        source: File,
        outputDir: File,
        onSampleProgress: ((processedMs: Long, totalMs: Long?) -> Unit)? = null,
    ): M4aSliceResult {
        if (!source.isFile || source.length() < 8) return fallback("not a file")
        if (!outputDir.isDirectory && !outputDir.mkdirs() && !outputDir.isDirectory) return fallback("output dir")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source.absolutePath)
            return M4aSliceMux.sliceFromExtractor(extractor, outputDir, onSampleProgress = onSampleProgress)
        } catch (error: kotlin.coroutines.cancellation.CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            DistillTrace.w("m4a_slice_fail", mapOf("reason" to error.javaClass.simpleName))
            return fallback(error.javaClass.simpleName)
        } finally {
            extractor.release()
        }
    }

    suspend fun sliceFromDataSource(
        dataSource: android.media.MediaDataSource,
        outputDir: File,
        stopAfterMs: Long? = null,
        maxChunkMs: Long = TARGET_CHUNK_MS,
    ): M4aSliceResult {
        if (!outputDir.isDirectory && !outputDir.mkdirs() && !outputDir.isDirectory) return fallback("output dir")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(dataSource)
            return M4aSliceMux.sliceFromExtractor(extractor, outputDir, stopAfterMs, maxChunkMs)
        } catch (error: kotlin.coroutines.cancellation.CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            DistillTrace.w("m4a_slice_fail", mapOf("reason" to error.javaClass.simpleName))
            return fallback(error.javaClass.simpleName)
        } finally {
            extractor.release()
        }
    }

    private fun fallback(reason: String): M4aSliceResult {
        DistillTrace.i("m4a_slice_fallback", mapOf("reason" to reason))
        return M4aSliceResult.Fallback(reason)
    }
}