package com.dspro.android.media.asr

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class WavChunk(val file: File, val offsetMs: Long, val durationMs: Long, val index: Int)

internal class SilenceValleyWavChunker(
    private val directory: File,
    private val beforeWritingChunk: suspend () -> Unit = {},
) : AutoCloseable {
    private var file: File? = null
    private var output: RandomAccessFile? = null
    private val bytes = ByteArray(WINDOW * 2)
    private var reserved = false
    private var nextIndex = 1
    private var samples = 0
    private var offset = 0L
    private var windowSamples = 0
    private var energy = 0.0
    private var valley = HARD_LIMIT
    private var valleyEnergy = WINDOW * 0.015 * 0.015

    suspend fun accept(pcm: FloatArray, emit: suspend (WavChunk) -> Unit) {
        val context = currentCoroutineContext()
        var start = 0
        while (start < pcm.size) {
            context.ensureActive()
            reserveChunk()
            if (output == null) open()
            val length = minOf(pcm.size - start, WINDOW - windowSamples)
            for (i in 0 until length) {
                val value = pcm[start + i].takeIf(Float::isFinite)?.coerceIn(-1f, 1f) ?: 0f
                val sample = (value * 32768f).roundToInt().coerceIn(-32768, 32767)
                bytes[2 * i] = sample.toByte()
                bytes[2 * i + 1] = (sample shr 8).toByte()
                energy += value.toDouble() * value
            }
            checkNotNull(output).write(bytes, 0, length * 2)
            start += length
            samples += length
            windowSamples += length
            if (windowSamples == WINDOW) {
                val midpoint = samples - WINDOW / 2
                if (midpoint >= MIN_LIMIT && (energy < valleyEnergy ||
                        energy == valleyEnergy && abs(midpoint - TARGET) < abs(valley - TARGET))) {
                    valley = midpoint
                    valleyEnergy = energy
                }
                windowSamples = 0
                energy = 0.0
                if (samples == HARD_LIMIT) cut(valley, emit)
            }
        }
    }

    suspend fun finish(emit: suspend (WavChunk) -> Unit) {
        if (samples > 0) {
            reserveChunk()
            cut(samples, emit)
        }
    }

    private suspend fun reserveChunk() {
        if (!reserved) {
            beforeWritingChunk()
            reserved = true
        }
    }

    private fun open() {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "无法创建转写分片目录" }
        val next = File.createTempFile("asr-", ".wav", directory)
        file = next
        output = RandomAccessFile(next, "rw").also { it.write(WavHeaderWriter.header(0)) }
    }

    private suspend fun cut(at: Int, emit: suspend (WavChunk) -> Unit) {
        val completed = checkNotNull(file)
        val previous = checkNotNull(output)
        val tail = samples - at
        file = null
        output = null
        var transferred = false
        try {
            previous.use {
                if (tail > 0) {
                    open()
                    previous.seek(WavHeaderWriter.SIZE + at * 2L)
                    var remaining = tail * 2
                    while (remaining > 0) {
                        currentCoroutineContext().ensureActive()
                        val count = minOf(remaining, bytes.size)
                        previous.readFully(bytes, 0, count)
                        checkNotNull(output).write(bytes, 0, count)
                        remaining -= count
                    }
                }
                previous.setLength(WavHeaderWriter.SIZE + at * 2L)
                previous.seek(0)
                previous.write(WavHeaderWriter.header(at.toLong()))
            }
            val startMs = offset * 1000 / ASR_SAMPLE_RATE
            offset += at
            samples = tail
            // The retained tail begins at a 100 ms boundary and is shorter than the search window.
            windowSamples = tail % WINDOW
            energy = 0.0
            valley = HARD_LIMIT
            valleyEnergy = WINDOW * 0.015 * 0.015
            emit(WavChunk(completed, startMs, offset * 1000 / ASR_SAMPLE_RATE - startMs, nextIndex++))
            transferred = true
            reserved = false
        } finally {
            if (!transferred) completed.delete()
        }
    }

    override fun close() {
        try {
            output?.close()
        } finally {
            file?.delete()
        }
    }

    private companion object {
        const val WINDOW = ASR_SAMPLE_RATE / 5
        const val TARGET = 90 * ASR_SAMPLE_RATE
        const val MIN_LIMIT = 79 * ASR_SAMPLE_RATE
        const val HARD_LIMIT = 95 * ASR_SAMPLE_RATE
    }
}
