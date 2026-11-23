package com.dspro.android.media.asr

import com.dspro.android.media.DistillTrace
import com.dspro.android.media.readDistillBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException

internal data class AsrAudioInput(
    val extension: String,
    val bytes: Long,
    val durationMs: Long,
    val open: () -> InputStream,
    val uploadName: String? = null,
) {
    fun canUploadDirectly(model: String): Boolean {
        val diarize = model.contains("diarize", ignoreCase = true)
        val maxBytes = if (diarize) 6_000_000L else 3_000_000L
        val maxDuration = if (diarize) 120_000L else 60_000L
        return extension in setOf("wav", "mp3", "m4a") && bytes in 1..maxBytes && durationMs in 1..maxDuration
    }
}

internal enum class CloudAsrPhase { SLICING, UPLOADING, RETRYING, COMPLETED }

internal data class CloudAsrProgress(
    val processedMs: Long,
    val totalMs: Long?,
    val parallelism: Int,
    val estimatedTotal: Boolean = false,
    val completedChunks: Int = 0,
    val totalChunks: Int? = null,
    val phase: CloudAsrPhase = CloudAsrPhase.UPLOADING,
    val detail: String? = null,
)

internal class M4aCloudFormatException(message: String) : IOException(message)

internal class CloudAsrEngine(
    private val decoder: AudioDecoder,
    private val chunkDirectory: File,
    private val describe: (String) -> AsrAudioInput? = { null },
    private val client: CloudAsrClient = CloudAsrClient(),
    private val durationStore: AsrDurationEmaStore? = null,
    private val sliceM4a: suspend (File, File) -> M4aSliceResult = { source, dir -> M4aAudioSlicer.slice(source, dir) },
) {
    private val decoding = Mutex()

    suspend fun test(config: CloudAsrConfig) {
        val wav = WavHeaderWriter.silenceProbe()
        client.probe(config, AsrAudioInput("wav", wav.size.toLong(), 500, open = { ByteArrayInputStream(wav) }))
    }

    suspend fun transcribe(
        config: CloudAsrConfig, source: String, resumeKey: String? = null, onProgress: (CloudAsrProgress) -> Unit,
    ): LocalTranscriptResult = withContext(Dispatchers.IO) {
        val startedAt = System.nanoTime()
        try {
            config.validationError()?.let { throw AsrRequestException(it) }
            val input = describe(source)
            if (input != null && input.canUploadDirectly(config.model)) {
                DistillTrace.i("cloud_asr_strategy", mapOf("strategy" to "DIRECT", "ext" to input.extension))
                onProgress(
                    CloudAsrProgress(
                        0L,
                        input.durationMs.takeIf { it > 0 },
                        1,
                        phase = CloudAsrPhase.UPLOADING,
                        completedChunks = 0,
                        totalChunks = 1,
                        detail = "上传中",
                    ),
                )
                val segments = coroutineScope {
                    val heartbeat = launch {
                        delay(2_000)
                        var waited = 2
                        while (isActive) {
                            onProgress(
                                CloudAsrProgress(
                                    0L, input.durationMs.takeIf { it > 0 }, client.limiter.limit,
                                    completedChunks = 0, totalChunks = 1, phase = CloudAsrPhase.UPLOADING,
                                    detail = "已等待 ${waited}s",
                                ),
                            )
                            delay(1_000)
                            waited++
                        }
                    }
                    val uploadStarted = System.nanoTime()
                    val parsed = try {
                        CloudAsrResponseParser.parse(
                            client.upload(config, input) { status, waitMs ->
                                onProgress(
                                    CloudAsrProgress(
                                        0L, input.durationMs.takeIf { it > 0 }, client.limiter.limit,
                                        completedChunks = 0, totalChunks = 1, phase = CloudAsrPhase.RETRYING,
                                        detail = AsrProgressFormatter.retryDetail(status, waitMs, 0, 1),
                                    ),
                                )
                            },
                            0,
                            input.durationMs,
                        )
                    } finally {
                        heartbeat.cancel()
                    }
                    DistillTrace.i(
                        "cloud_asr_upload",
                        mapOf(
                            "ext" to input.extension,
                            "status" to 200,
                            "bytes" to input.bytes,
                            "ms" to (System.nanoTime() - uploadStarted) / 1_000_000,
                            "chunks" to 1,
                        ),
                    )
                    parsed
                }
                client.limiter.succeeded()
                val total = input.durationMs.coerceAtLeast(1L)
                onProgress(
                    CloudAsrProgress(
                        total, total, 1,
                        completedChunks = 1, totalChunks = 1, phase = CloudAsrPhase.COMPLETED,
                    ),
                )
                return@withContext recordAndFormat(config, segments, total, startedAt)
            }
            decoding.withLock {
                purgeChunkArtifacts()
                onProgress(
                    CloudAsrProgress(
                        0L, null, client.limiter.limit,
                        phase = CloudAsrPhase.SLICING, detail = "无损提取音轨中…",
                    ),
                )
                val container = prepareContainerSource(source)
                if (container != null) {
                    DistillTrace.i("cloud_asr_strategy", mapOf("strategy" to "M4A", "ext" to container.extension))
                    val sliceStarted = System.nanoTime()
                    val slice = sliceM4a(container.file, chunkDirectory)
                    val sliceMs = (System.nanoTime() - sliceStarted) / 1_000_000
                    when (slice) {
                        is M4aSliceResult.Success -> {
                            DistillTrace.i(
                                "m4a_slice_ready",
                                mapOf("chunks" to slice.chunks.size, "ms" to sliceMs,
                                    "bytes" to slice.chunks.sumOf { it.byteSize }),
                            )
                            val checkpoints = resumeKey?.let { checkpoints(config, it, SLICE_STRATEGY_M4A) }
                            try {
                                val result = uploadM4aChunks(config, slice, checkpoints, onProgress)
                                if (container.deleteWhenDone) container.file.delete()
                                return@withContext recordAndFormat(config, result.first, result.second, startedAt)
                            } catch (error: M4aCloudFormatException) {
                                DistillTrace.w("cloud_asr_m4a_fallback", mapOf("reason" to error.message))
                                checkpoints?.clear()
                            }
                        }
                        is M4aSliceResult.Fallback -> DistillTrace.i("cloud_asr_m4a_fallback", mapOf("reason" to slice.reason))
                    }
                    if (container.deleteWhenDone) container.file.delete()
                }
                val prepared = prepareMp3Source(source)
                if (prepared != null) {
                    DistillTrace.i("cloud_asr_strategy", mapOf("strategy" to "MP3"))
                    val slice = Mp3FrameSlicer.slice(prepared.file, chunkDirectory)
                    val checkpoints = resumeKey?.let {
                        checkpoints(config, it, SLICE_STRATEGY_MP3)
                    }
                    when (slice) {
                        is Mp3SliceResult.Success -> {
                            val result = uploadMp3Chunks(config, slice, checkpoints, onProgress)
                            if (prepared.deleteWhenDone) prepared.file.delete()
                            return@withContext recordAndFormat(config, result.first, result.second, startedAt)
                        }
                        is Mp3SliceResult.Fallback -> Unit
                    }
                    if (prepared.deleteWhenDone) prepared.file.delete()
                }
                DistillTrace.i("cloud_asr_strategy", mapOf("strategy" to "WAV"))
                return@withContext chunked(
                    config, source, resumeKey?.let { checkpoints(config, it, SLICE_STRATEGY_WAV) }, onProgress, startedAt,
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            LocalTranscriptResult.Error(cloudAsrError(error))
        }
    }

    suspend fun clearCheckpoints(config: CloudAsrConfig, resumeKey: String) = decoding.withLock {
        checkpoints(config, resumeKey, SLICE_STRATEGY_M4A).clear()
        checkpoints(config, resumeKey, SLICE_STRATEGY_MP3).clear()
        checkpoints(config, resumeKey, SLICE_STRATEGY_WAV).clear()
    }

    private fun checkpoints(config: CloudAsrConfig, resumeKey: String, strategy: String) =
        CloudAsrCheckpoints(chunkDirectory.resolve("completed"), config, resumeKey, strategy)

    private suspend fun chunked(
        config: CloudAsrConfig,
        source: String,
        checkpoints: CloudAsrCheckpoints?,
        onProgress: (CloudAsrProgress) -> Unit,
        startedAt: Long,
    ): LocalTranscriptResult {
        onProgress(
            CloudAsrProgress(
                0L, null, client.limiter.limit,
                phase = CloudAsrPhase.SLICING, detail = "音频切片中…",
            ),
        )
        val workers = AdaptiveConcurrencyLimiter.MAX_PARALLELISM
        val disk = Semaphore(workers)
        val queue = Channel<WavChunk>(capacity = 4, onUndeliveredElement = { it.file.delete() })
        val results = ConcurrentHashMap<Int, List<TranscriptSegment>>()
        val failure = AtomicReference<Exception?>()
        val progressLock = Any()
        var totalDurationMs: Long? = null
        var estimatedChunks: Int? = null
        var totalChunks: Int? = null
        var completedChunkCount = 0
        var phase = CloudAsrPhase.SLICING
        var detail: String? = "音频切片中…"
        val chunkDurations = ConcurrentHashMap<Int, Long>()
        val completedDurations = ConcurrentHashMap<Int, Long>()
        var processedMs = 0L
        var latest: CloudAsrProgress? = null
        fun publish(change: () -> Unit = {}) = synchronized(progressLock) {
            change()
            val estimatedTotal = totalDurationMs == null && estimatedChunks != null
            val totalMs = totalDurationMs ?: estimatedChunks?.times(WAV_CHUNK_MS)
            processedMs = maxOf(processedMs, completedDurations.values.sum())
            val next = CloudAsrProgress(
                processedMs, totalMs, client.limiter.limit, estimatedTotal,
                completedChunks = completedChunkCount,
                totalChunks = totalChunks,
                phase = phase,
                detail = detail,
            )
            if (next != latest) {
                latest = next
                onProgress(next)
            }
        }
        var slicedChunks = 0
        suspend fun submit(wav: WavChunk) {
            chunkDurations[wav.index] = wav.durationMs
            slicedChunks++
            totalChunks = maxOf(totalChunks ?: wav.index, wav.index, slicedChunks)
            if (phase == CloudAsrPhase.SLICING && completedChunkCount == 0) {
                publish {
                    phase = CloudAsrPhase.UPLOADING
                    detail = "0/${totalChunks} 段 · 上传中"
                }
            }
            queue.send(wav)
        }
        try {
            return coroutineScope {
                val uploads = List(workers) {
                    launch {
                        for (wav in queue) {
                            val index = wav.index
                            try {
                                val digest = checkpoints?.let { CloudAsrCheckpoints.digest(wav.file, wav.offsetMs) }
                                val cached = digest?.let { checkpoints?.read(index, it) }
                                val segments = cached ?: run {
                                    val audio = AsrAudioInput("wav", wav.file.length(), wav.durationMs, open = wav.file::inputStream)
                                    val chunkTotal = totalChunks
                                    val uploadStarted = System.nanoTime()
                                    val response = coroutineScope {
                                        val heartbeat = launch {
                                            delay(2_000)
                                            var waited = 2
                                            while (isActive) {
                                                publish {
                                                    phase = CloudAsrPhase.UPLOADING
                                                    detail = AsrProgressFormatter.uploadWaitDetail(completedChunkCount, chunkTotal, waited, index)
                                                }
                                                delay(1_000)
                                                waited++
                                            }
                                        }
                                        try {
                                            client.upload(config, audio) { status, waitMs ->
                                                publish {
                                                    phase = CloudAsrPhase.RETRYING
                                                    detail = AsrProgressFormatter.retryDetail(status, waitMs, completedChunkCount, chunkTotal, index)
                                                }
                                            }
                                        } finally {
                                            heartbeat.cancel()
                                        }
                                    }
                                    DistillTrace.i(
                                        "cloud_asr_upload",
                                        mapOf(
                                            "ext" to "wav",
                                            "status" to 200,
                                            "bytes" to wav.file.length(),
                                            "ms" to (System.nanoTime() - uploadStarted) / 1_000_000,
                                            "chunks" to index,
                                        ),
                                    )
                                    val parsed = CloudAsrResponseParser.parse(response, wav.offsetMs, wav.durationMs)
                                        .map { segment ->
                                            segment.copy(speaker = segment.speaker?.let { "$index:$it" })
                                        }
                                    if (digest != null) checkpoints?.write(index, digest, parsed)
                                    client.limiter.succeeded()
                                    parsed
                                }
                                results[index] = segments
                                completedDurations[index] = chunkDurations[index] ?: wav.durationMs
                                publish {
                                    completedChunkCount++
                                    phase = CloudAsrPhase.UPLOADING
                                    detail = null
                                }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                currentCoroutineContext().ensureActive()
                                if (failure.compareAndSet(null, error)) {
                                    coroutineContext.job.cancelChildren()
                                }
                            } finally {
                                wav.file.delete()
                                disk.release()
                            }
                        }
                    }
                }
                val slicingHeartbeat = launch {
                    delay(2_000)
                    var elapsed = 2
                    while (isActive) {
                        publish {
                            phase = CloudAsrPhase.SLICING
                            detail = "音频切片中…（已耗时 ${elapsed}s）"
                        }
                        delay(1_000)
                        elapsed++
                    }
                }
                val decoded = try {
                    SilenceValleyWavChunker(chunkDirectory, beforeWritingChunk = { disk.acquire() }).use { chunker ->
                        decoder.decode(source) { samples, _, duration ->
                        if (totalDurationMs == null && duration > 0) {
                            publish {
                                totalDurationMs = duration
                                estimatedChunks = ((duration + WAV_CHUNK_MS - 1) / WAV_CHUNK_MS).toInt()
                                totalChunks = estimatedChunks
                                if (completedChunkCount == 0) {
                                    phase = CloudAsrPhase.UPLOADING
                                    detail = "0/$estimatedChunks 段 · 上传中"
                                }
                            }
                        }
                            chunker.accept(samples, ::submit)
                        }.also { chunker.finish(::submit) }
                    }
                } finally {
                    slicingHeartbeat.cancel()
                }
                totalDurationMs = (decoded as? AudioDecodeResult.Decoded)?.durationMs ?: totalDurationMs
                publish {
                    totalChunks = maxOf(totalChunks ?: 0, results.size + completedChunkCount, estimatedChunks ?: 0)
                        .takeIf { it > 0 }
                    if (completedChunkCount >= (totalChunks ?: 0) && (totalChunks ?: 0) > 0) {
                        phase = CloudAsrPhase.COMPLETED
                    }
                }
                queue.close()
                uploads.joinAll()
                failure.get()?.let { throw it }
                if (decoded is AudioDecodeResult.NoAudioTrack) LocalTranscriptResult.NoAudioTrack
                else {
                    val durationMs = (decoded as AudioDecodeResult.Decoded).durationMs
                    onProgress(
                        CloudAsrProgress(
                            durationMs, durationMs, client.limiter.limit,
                            completedChunks = totalChunks ?: completedChunkCount,
                            totalChunks = totalChunks,
                            phase = CloudAsrPhase.COMPLETED,
                        ),
                    )
                    val formatted = format(results.toSortedMap().values.flatten(), durationMs)
                    val elapsed = (System.nanoTime() - startedAt) / 1_000_000
                    durationStore?.record(config, durationMs, elapsed)
                    formatted
                }
            }
        } finally {
            queue.cancel()
        }
    }

    private suspend fun uploadM4aChunks(
        config: CloudAsrConfig,
        slice: M4aSliceResult.Success,
        checkpoints: CloudAsrCheckpoints?,
        onProgress: (CloudAsrProgress) -> Unit,
    ): Pair<List<TranscriptSegment>, Long> {
        val workers = AdaptiveConcurrencyLimiter.MAX_PARALLELISM
        val disk = Semaphore(workers)
        val queue = Channel<M4aSliceChunk>(capacity = workers, onUndeliveredElement = { it.file.delete() })
        val results = ConcurrentHashMap<Int, List<TranscriptSegment>>()
        val failure = AtomicReference<Exception?>()
        val progressLock = Any()
        val totalMs = slice.totalDurationMs.coerceAtLeast(1L)
        val totalChunks = slice.chunks.size
        var completedChunkCount = 0
        var phase = CloudAsrPhase.UPLOADING
        var detail: String? = "0/$totalChunks 段 · 上传中"
        val completedDurations = ConcurrentHashMap<Int, Long>()
        var processedMs = 0L
        var latest: CloudAsrProgress? = null
        fun publish(change: () -> Unit = {}) = synchronized(progressLock) {
            change()
            processedMs = maxOf(processedMs, completedDurations.values.sum())
            val next = CloudAsrProgress(
                processedMs, totalMs, client.limiter.limit, estimatedTotal = false,
                completedChunks = completedChunkCount, totalChunks = totalChunks, phase = phase, detail = detail,
            )
            if (next != latest) {
                latest = next
                onProgress(next)
            }
        }
        return coroutineScope {
            val uploads = List(workers) {
                launch {
                    for (chunk in queue) {
                        val index = chunk.index
                        disk.acquire()
                        try {
                            val offsetMs = chunk.startMs
                            val durationMs = (chunk.endMs - chunk.startMs).coerceAtLeast(1L)
                            val digest = checkpoints?.let { CloudAsrCheckpoints.digest(chunk.file, offsetMs) }
                            val cached = digest?.let { checkpoints?.read(index, it) }
                            val segments = cached ?: run {
                                val audio = AsrAudioInput(
                                    extension = "m4a",
                                    bytes = chunk.byteSize,
                                    durationMs = durationMs,
                                    open = chunk.file::inputStream,
                                    uploadName = "chunk.m4a",
                                )
                                val uploadStarted = System.nanoTime()
                                val response = coroutineScope {
                                    val heartbeat = launch {
                                        delay(2_000)
                                        var waited = 2
                                        while (isActive) {
                                            publish {
                                                phase = CloudAsrPhase.UPLOADING
                                                detail = AsrProgressFormatter.uploadWaitDetail(completedChunkCount, totalChunks, waited, index)
                                            }
                                            delay(1_000)
                                            waited++
                                        }
                                    }
                                    try {
                                        client.uploadM4a(config, audio) { status, waitMs ->
                                            publish {
                                                phase = CloudAsrPhase.RETRYING
                                                detail = AsrProgressFormatter.retryDetail(status, waitMs, completedChunkCount, totalChunks, index)
                                            }
                                        }
                                    } finally {
                                        heartbeat.cancel()
                                    }
                                }
                                DistillTrace.i(
                                    "cloud_asr_upload",
                                    mapOf(
                                        "ext" to "m4a",
                                        "status" to 200,
                                        "bytes" to audio.bytes,
                                        "ms" to (System.nanoTime() - uploadStarted) / 1_000_000,
                                        "chunks" to index,
                                    ),
                                )
                                val parsed = CloudAsrResponseParser.parse(response, offsetMs, durationMs)
                                    .map { segment ->
                                        segment.copy(speaker = segment.speaker?.let { "$index:$it" })
                                    }
                                if (digest != null) checkpoints?.write(index, digest, parsed)
                                client.limiter.succeeded()
                                parsed
                            }
                            results[index] = segments
                            completedDurations[index] = durationMs
                            publish {
                                completedChunkCount++
                                phase = CloudAsrPhase.UPLOADING
                                detail = null
                            }
                        } catch (error: M4aCloudFormatException) {
                            throw error
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            currentCoroutineContext().ensureActive()
                            if (failure.compareAndSet(null, error)) {
                                coroutineContext.job.cancelChildren()
                            }
                        } finally {
                            chunk.file.delete()
                            disk.release()
                        }
                    }
                }
            }
            publish()
            slice.chunks.forEach { queue.send(it) }
            queue.close()
            uploads.joinAll()
            failure.get()?.let { throw it }
            val segments = results.toSortedMap().values.flatten()
            onProgress(
                CloudAsrProgress(
                    totalMs, totalMs, client.limiter.limit,
                    completedChunks = totalChunks, totalChunks = totalChunks, phase = CloudAsrPhase.COMPLETED,
                ),
            )
            segments to totalMs
        }
    }

    private suspend fun uploadMp3Chunks(
        config: CloudAsrConfig,
        slice: Mp3SliceResult.Success,
        checkpoints: CloudAsrCheckpoints?,
        onProgress: (CloudAsrProgress) -> Unit,
    ): Pair<List<TranscriptSegment>, Long> {
        val workers = AdaptiveConcurrencyLimiter.MAX_PARALLELISM
        val disk = Semaphore(workers)
        val queue = Channel<Mp3SliceChunk>(capacity = workers, onUndeliveredElement = { it.file.delete() })
        val results = ConcurrentHashMap<Int, List<TranscriptSegment>>()
        val failure = AtomicReference<Exception?>()
        val progressLock = Any()
        val totalMs = slice.totalDurationMs.toLong().coerceAtLeast(1L)
        val totalChunks = slice.chunks.size
        var completedChunkCount = 0
        var phase = CloudAsrPhase.UPLOADING
        var detail: String? = "0/$totalChunks 段 · 上传中"
        val completedDurations = ConcurrentHashMap<Int, Long>()
        var processedMs = 0L
        var latest: CloudAsrProgress? = null
        fun publish(change: () -> Unit = {}) = synchronized(progressLock) {
            change()
            processedMs = maxOf(processedMs, completedDurations.values.sum())
            val next = CloudAsrProgress(
                processedMs, totalMs, client.limiter.limit, estimatedTotal = false,
                completedChunks = completedChunkCount, totalChunks = totalChunks, phase = phase, detail = detail,
            )
            if (next != latest) {
                latest = next
                onProgress(next)
            }
        }
        return coroutineScope {
            val uploads = List(workers) {
                launch {
                    for (chunk in queue) {
                        val index = chunk.index
                        disk.acquire()
                        try {
                            val offsetMs = chunk.startMs.toLong()
                            val durationMs = (chunk.endMs - chunk.startMs).toLong().coerceAtLeast(1L)
                            val digest = checkpoints?.let { CloudAsrCheckpoints.digest(chunk.file, offsetMs) }
                            val cached = digest?.let { checkpoints?.read(index, it) }
                            val segments = cached ?: run {
                                val audio = AsrAudioInput(
                                    extension = "mp3",
                                    bytes = chunk.byteSize,
                                    durationMs = durationMs,
                                    open = chunk.file::inputStream,
                                    uploadName = "chunk_%03d.mp3".format(index),
                                )
                                val uploadStarted = System.nanoTime()
                                val response = coroutineScope {
                                    val heartbeat = launch {
                                        delay(2_000)
                                        var waited = 2
                                        while (isActive) {
                                            publish {
                                                phase = CloudAsrPhase.UPLOADING
                                                detail = AsrProgressFormatter.uploadWaitDetail(completedChunkCount, totalChunks, waited, index)
                                            }
                                            delay(1_000)
                                            waited++
                                        }
                                    }
                                    try {
                                        client.upload(config, audio) { status, waitMs ->
                                            publish {
                                                phase = CloudAsrPhase.RETRYING
                                                detail = AsrProgressFormatter.retryDetail(status, waitMs, completedChunkCount, totalChunks, index)
                                            }
                                        }
                                    } finally {
                                        heartbeat.cancel()
                                    }
                                }
                                DistillTrace.i(
                                    "cloud_asr_upload",
                                    mapOf(
                                        "ext" to "mp3",
                                        "status" to 200,
                                        "bytes" to chunk.byteSize,
                                        "ms" to (System.nanoTime() - uploadStarted) / 1_000_000,
                                        "chunks" to index,
                                    ),
                                )
                                val parsed = CloudAsrResponseParser.parse(response, offsetMs, durationMs)
                                    .map { segment ->
                                        segment.copy(speaker = segment.speaker?.let { "$index:$it" })
                                    }
                                if (digest != null) checkpoints?.write(index, digest, parsed)
                                client.limiter.succeeded()
                                parsed
                            }
                            results[index] = segments
                            completedDurations[index] = durationMs
                            publish {
                                completedChunkCount++
                                phase = CloudAsrPhase.UPLOADING
                                detail = null
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            currentCoroutineContext().ensureActive()
                            if (failure.compareAndSet(null, error)) {
                                coroutineContext.job.cancelChildren()
                            }
                        } finally {
                            chunk.file.delete()
                            disk.release()
                        }
                    }
                }
            }
            publish()
            slice.chunks.forEach { queue.send(it) }
            queue.close()
            uploads.joinAll()
            failure.get()?.let { throw it }
            val segments = results.toSortedMap().values.flatten()
            onProgress(
                CloudAsrProgress(
                    totalMs, totalMs, client.limiter.limit,
                    completedChunks = totalChunks, totalChunks = totalChunks, phase = CloudAsrPhase.COMPLETED,
                ),
            )
            segments to totalMs
        }
    }

    private fun recordAndFormat(
        config: CloudAsrConfig,
        segments: List<TranscriptSegment>,
        durationMs: Long,
        startedAt: Long,
    ): LocalTranscriptResult {
        val elapsed = (System.nanoTime() - startedAt) / 1_000_000
        durationStore?.record(config, durationMs, elapsed)
        return format(segments, durationMs)
    }

    private fun purgeChunkArtifacts() {
        chunkDirectory.listFiles().orEmpty()
            .filter { it.name.startsWith("asr-") && it.extension in setOf("wav", "mp3", "m4a") }
            .forEach { it.delete() }
    }

    private fun prepareContainerSource(source: String): PreparedContainer? {
        val described = describe(source)
        val file = runCatching {
            val uri = URI(source)
            if (uri.scheme == "file") File(uri) else null
        }.getOrNull()?.takeIf { it.isFile }
        val ext = file?.extension?.lowercase().orEmpty().ifBlank { described?.extension.orEmpty() }
        if (!CONTAINER_EXTENSIONS.contains(ext)) return null
        if (file != null) return PreparedContainer(file, ext, deleteWhenDone = false)
        val remote = described ?: return null
        if (remote.extension !in CONTAINER_EXTENSIONS) return null
        val temp = File.createTempFile("asr-src-", ".$ext", chunkDirectory)
        temp.outputStream().buffered().use { output ->
            remote.open().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
        return if (temp.length() > 0) PreparedContainer(temp, ext, deleteWhenDone = true) else {
            temp.delete()
            null
        }
    }

    private data class PreparedContainer(val file: File, val extension: String, val deleteWhenDone: Boolean)

    private fun prepareMp3Source(source: String): PreparedMp3? {
        val described = describe(source)
        val file = runCatching {
            val uri = URI(source)
            if (uri.scheme == "file") File(uri) else null
        }.getOrNull()?.takeIf { it.isFile }
        if (file != null && (described?.extension == "mp3" || Mp3FrameSlicer.sniffMp3(file))) {
            return PreparedMp3(file, deleteWhenDone = false)
        }
        if (described?.extension != "mp3") return null
        val temp = Mp3FrameSlicer.copyStreamToTemp(BufferedInputStream(described.open()), chunkDirectory)
        return if (Mp3FrameSlicer.sniffMp3(temp)) {
            PreparedMp3(temp, deleteWhenDone = true)
        } else {
            temp.delete()
            null
        }
    }

    private data class PreparedMp3(val file: File, val deleteWhenDone: Boolean)

    private fun format(segments: List<TranscriptSegment>, duration: Long): LocalTranscriptResult {
        if (segments.isEmpty()) return LocalTranscriptResult.Empty
        val speakers = linkedMapOf<String, Int>()
        val ordered = segments.sortedBy(TranscriptSegment::startMs).map { segment ->
            segment.copy(speaker = segment.speaker?.let { id -> "说话人${speakers.getOrPut(id) { speakers.size + 1 }}" })
        }
        return LocalTranscriptResult.Ready(SenseVoiceTextCleaner.format(ordered, duration))
    }

    private companion object {
        const val SLICE_STRATEGY_M4A = "m4a_lossless_v1"
        const val SLICE_STRATEGY_MP3 = "mp3_direct_v1"
        const val SLICE_STRATEGY_WAV = "wav_silence_v1"
        const val WAV_CHUNK_MS = 90_000L
        val CONTAINER_EXTENSIONS = setOf("mp4", "m4a", "mov", "3gp")
    }
}

internal class AsrRequestException(message: String) : IOException(message)

internal fun cloudAsrError(error: Exception): String = when (error) {
    is AsrRequestException -> error.message.orEmpty()
    is SocketTimeoutException -> "语音转写网络连接超时"
    is UnknownHostException, is ConnectException, is SocketException -> "无法连接云端转写服务，请检查网络"
    else -> "云端转写未完成，请检查音频、网络和语音转写设置"
}

internal class CloudAsrClient(
    private val open: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection },
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val lightweightEndpoints = ConcurrentHashMap.newKeySet<Pair<URI, String>>()
    val limiter = AdaptiveConcurrencyLimiter()

    suspend fun probe(config: CloudAsrConfig, audio: AsrAudioInput) {
        config.validationError()?.let { throw AsrRequestException(it) }
        limiter.withPermit { post(config, checkNotNull(config.endpoint()), audio, false).bodyOrThrow() }
    }

    suspend fun upload(config: CloudAsrConfig, audio: AsrAudioInput, onThrottled: (Int, Long) -> Unit = { _, _ -> }): String {
        config.validationError()?.let { throw AsrRequestException(it) }
        val endpoint = checkNotNull(config.endpoint())
        val mode = endpoint to config.model
        val verbose = mode !in lightweightEndpoints
        val response = request(config, endpoint, audio, verbose, onThrottled)
        if (verbose && response.unsupportedFields()) {
            lightweightEndpoints.add(mode)
            return request(config, endpoint, audio, false, onThrottled).bodyOrThrow()
        }
        return response.bodyOrThrow()
    }

    suspend fun uploadM4a(
        config: CloudAsrConfig,
        audio: AsrAudioInput,
        onThrottled: (Int, Long) -> Unit = { _, _ -> },
    ): String {
        config.validationError()?.let { throw AsrRequestException(it) }
        val endpoint = checkNotNull(config.endpoint())
        val mode = endpoint to config.model
        val verbose = mode !in lightweightEndpoints
        val response = request(config, endpoint, audio, verbose, onThrottled)
        if (response.unsupportedAudioFormat()) throw M4aCloudFormatException("云端不支持 m4a（HTTP ${response.status}）")
        if (verbose && response.unsupportedFields()) {
            lightweightEndpoints.add(mode)
            val second = request(config, endpoint, audio, false, onThrottled)
            if (second.unsupportedAudioFormat()) throw M4aCloudFormatException("云端不支持 m4a（HTTP ${second.status}）")
            return second.bodyOrThrow()
        }
        return response.bodyOrThrow()
    }

    private suspend fun request(
        config: CloudAsrConfig, endpoint: URI, audio: AsrAudioInput, verbose: Boolean, onThrottled: (Int, Long) -> Unit,
    ): Response {
        for (attempt in 0..RETRY_DELAYS.size) {
            try {
                val response = limiter.withPermit { post(config, endpoint, audio, verbose) }
                if (response.status in RETRY_STATUSES) limiter.throttled()
                if (response.status !in RETRY_STATUSES || attempt == RETRY_DELAYS.size) return response
                onThrottled(response.status, RETRY_DELAYS[attempt])
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                if (attempt == RETRY_DELAYS.size || error !is SocketTimeoutException && error !is SocketException) throw error
            }
            wait(RETRY_DELAYS[attempt])
        }
        error("转写重试序列已结束")
    }

    @OptIn(InternalCoroutinesApi::class)
    private suspend fun post(config: CloudAsrConfig, endpoint: URI, audio: AsrAudioInput, verbose: Boolean): Response =
        withContext(Dispatchers.IO) {
            val coroutine = currentCoroutineContext()
            val connection = open(endpoint)
            val cancel = coroutine.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
                if (cause is CancellationException) connection.disconnect()
            }
            try {
                coroutine.ensureActive()
                val boundary = "Sujian-${UUID.randomUUID()}"
                val prefix = buildString {
                    fun field(name: String, value: String) {
                        append("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
                    }
                    field("model", config.model)
                    if (verbose) {
                        field("response_format", "verbose_json")
                        if (endpoint.host.lowercase() in setOf("api.groq.com", "api.openai.com")) {
                            field("timestamp_granularities[]", "segment")
                        }
                    }
                    val ext = when (audio.extension) {
                        "mp3" -> "mp3"
                        "m4a" -> "m4a"
                        else -> "wav"
                    }
                    val mime = when (ext) {
                        "mp3" -> "audio/mpeg"
                        "m4a" -> "audio/mp4"
                        else -> "audio/wav"
                    }
                    val filename = audio.uploadName ?: "audio.$ext"
                    append("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$filename\"\r\n")
                    append("Content-Type: $mime\r\n\r\n")
                }.toByteArray()
                val suffix = "\r\n--$boundary--\r\n".toByteArray()
                connection.apply {
                    requestMethod = "POST"
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    useCaches = false
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                    setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    setFixedLengthStreamingMode(prefix.size + audio.bytes + suffix.size)
                }
                connection.outputStream.use { output ->
                    output.write(prefix)
                    audio.open().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var remaining = audio.bytes
                        while (remaining > 0) {
                            coroutine.ensureActive()
                            val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                            if (count < 0) throw AsrRequestException("音频文件读取不完整，请重新导入")
                            output.write(buffer, 0, count)
                            remaining -= count
                        }
                    }
                    output.write(suffix)
                }
                val status = connection.responseCode
                val stream = if (status == 200) connection.inputStream else connection.errorStream
                val body = stream?.use {
                    if (status == 200) it.readDistillBytes(4 * 1024 * 1024)
                    else it.readNBytesCompat(32 * 1024)
                }?.toString(Charsets.UTF_8).orEmpty()
                Response(status, body)
            } finally {
                cancel.dispose()
                connection.disconnect()
            }
        }

    private data class Response(val status: Int, val body: String) {
        fun unsupportedFields(): Boolean {
            if (status != 400 && status != 422) return false
            val detail = body.lowercase()
            return (detail.contains("response_format") || detail.contains("timestamp_granularities") ||
                detail.contains("unknown field") || detail.contains("unexpected parameter") ||
                detail.contains("extra field") || detail.contains("extra_forbidden") || detail.contains("未知参数"))
        }

        fun unsupportedAudioFormat(): Boolean {
            if (status !in setOf(400, 415, 422)) return false
            val detail = body.lowercase()
            return detail.contains("format") || detail.contains("extension") || detail.contains("m4a") ||
                detail.contains("mp4") || detail.contains("file type") || detail.contains("unsupported") ||
                detail.contains("mime") || detail.contains("格式") || detail.contains("扩展名")
        }

        fun bodyOrThrow(): String = when (status) {
            200 -> body
            401 -> throw AsrRequestException("API Key 无效")
            403 -> throw AsrRequestException("API Key 无权使用该转写模型")
            404 -> throw AsrRequestException("转写模型或接口不存在，请检查 Base URL 和模型名")
            429 -> throw AsrRequestException("云端转写限流或额度不足，请稍后重试")
            else -> throw AsrRequestException("云端转写服务返回 HTTP $status")
        }
    }

    private companion object {
        val RETRY_STATUSES = setOf(429, 502, 503, 504)
        val RETRY_DELAYS = longArrayOf(2000, 4000, 8000)
    }
}

private suspend fun InputStream.readNBytesCompat(limit: Int): ByteArray {
    val buffer = ByteArray(limit)
    var read = 0
    while (read < limit) {
        currentCoroutineContext().ensureActive()
        val next = read(buffer, read, limit - read)
        if (next < 0) break
        read += next
    }
    return buffer.copyOf(read)
}
