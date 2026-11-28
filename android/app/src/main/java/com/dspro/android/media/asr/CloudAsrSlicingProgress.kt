package com.dspro.android.media.asr

import java.io.File

internal suspend fun defaultM4aSlice(
    source: File,
    dir: File,
    onProgress: ((Long, Long?) -> Unit)? = null,
): M4aSliceResult = M4aAudioSlicer.slice(source, dir, onProgress)

internal suspend fun sliceM4aTracked(
    slice: suspend (File, File, ((Long, Long?) -> Unit)?) -> M4aSliceResult,
    file: File,
    dir: File,
    onProgress: (CloudAsrProgress) -> Unit,
    parallelism: Int,
): M4aSliceResult = slice(file, dir, m4aSliceProgressHandler(onProgress, parallelism))

internal fun m4aSliceProgressHandler(
    onProgress: (CloudAsrProgress) -> Unit,
    parallelism: Int,
): (Long, Long?) -> Unit = { processedMs, totalMs ->
    onProgress(
        CloudAsrProgress(
            processedMs,
            totalMs,
            parallelism,
            estimatedTotal = totalMs == null,
            phase = CloudAsrPhase.SLICING,
            detail = "无损提取音轨中…",
        ),
    )
}