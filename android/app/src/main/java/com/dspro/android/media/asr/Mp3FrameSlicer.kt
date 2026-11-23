package com.dspro.android.media.asr

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

internal data class Mp3SliceChunk(
    val index: Int,
    val file: File,
    val startMs: Double,
    val endMs: Double,
    val byteSize: Long,
)

internal sealed class Mp3SliceResult {
    data class Success(val chunks: List<Mp3SliceChunk>, val totalDurationMs: Double) : Mp3SliceResult()
    data class Fallback(val reason: String) : Mp3SliceResult()
}

/**
 * Pure Kotlin MP3 frame scanner and chunk writer (Layer III only, streaming I/O).
 */
internal object Mp3FrameSlicer {
    const val TARGET_CHUNK_MS = 540_000.0
    const val MAX_CHUNK_BYTES = 18 * 1024 * 1024
    private const val MAX_SKIP_RATIO = 0.05

    private val BITRATE_V1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val BITRATE_V2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    private val SAMPLE_RATE_V1 = intArrayOf(44100, 48000, 32000)
    private val SAMPLE_RATE_V2 = intArrayOf(22050, 24000, 16000)
    private val SAMPLE_RATE_V25 = intArrayOf(11025, 12000, 8000)

    suspend fun slice(
        source: File,
        outputDir: File,
        targetChunkMs: Double = TARGET_CHUNK_MS,
        maxChunkBytes: Int = MAX_CHUNK_BYTES,
    ): Mp3SliceResult {
        val created = mutableListOf<File>()
        if (!source.isFile || source.length() < 4) return Mp3SliceResult.Fallback("not a file")
        if (!outputDir.isDirectory && !outputDir.mkdirs() && !outputDir.isDirectory) {
            return Mp3SliceResult.Fallback("output dir")
        }
        return try {
            RandomAccessFile(source, "r").use { input ->
                val fileSize = input.length()
                var offset = skipId3v2(input, fileSize)
                if (offset < 0) return cleanup(created, Mp3SliceResult.Fallback("id3"))
                val audioEnd = trimId3v1End(fileSize, input)
                if (offset >= audioEnd) return cleanup(created, Mp3SliceResult.Fallback("empty audio"))

                val sync = findValidatedSync(input, offset, audioEnd) ?: return cleanup(created, Mp3SliceResult.Fallback("no sync"))
                var position = sync
                var skipped = sync - offset
                val firstFrame = readFrameInfo(input, position, audioEnd) ?: return cleanup(created, Mp3SliceResult.Fallback("bad first frame"))
                val skipXing = firstFrame.hasVbrInfo && position == sync

                val chunks = mutableListOf<Mp3SliceChunk>()
                var chunkIndex = 1
                var chunkStartMs = 0.0
                var chunkDurationMs = 0.0
                var chunkBytes = 0L
                var chunkFile: File? = null
                var chunkOut: FileOutputStream? = null
                var totalDurationMs = 0.0
                var validFrames = 0

                fun closeChunk(endMs: Double) {
                    chunkOut?.flush()
                    chunkOut?.close()
                    chunkOut = null
                    val file = chunkFile ?: return
                    if (chunkBytes > 0) {
                        chunks += Mp3SliceChunk(chunkIndex, file, chunkStartMs, endMs, chunkBytes)
                        chunkIndex++
                    } else {
                        file.delete()
                        created.remove(file)
                    }
                    chunkFile = null
                    chunkBytes = 0
                    chunkDurationMs = 0.0
                }

                fun openChunk() {
                    val file = File.createTempFile("asr-", ".mp3", outputDir)
                    created += file
                    chunkFile = file
                    chunkOut = FileOutputStream(file)
                }

                while (position < audioEnd) {
                    currentCoroutineContext().ensureActive()
                    val frame = readFrameInfo(input, position, audioEnd)
                    if (frame == null) {
                        position++
                        skipped++
                        if (skipped.toDouble() / fileSize.coerceAtLeast(1) > MAX_SKIP_RATIO) {
                            return cleanup(created, Mp3SliceResult.Fallback("sync loss"))
                        }
                        continue
                    }
                    if (skipXing && position == sync) {
                        position += frame.size
                        continue
                    }
                    val frameMs = frame.durationMs
                    val wouldExceedBytes = chunkBytes > 0 && chunkBytes + frame.size > maxChunkBytes
                    val reachedDuration = chunkDurationMs >= targetChunkMs && chunkBytes > 0
                    if (wouldExceedBytes || reachedDuration) {
                        val chunkEndMs = chunkStartMs + chunkDurationMs
                        closeChunk(chunkEndMs)
                        chunkStartMs = chunkEndMs
                    }
                    if (chunkOut == null) openChunk()
                    input.seek(position)
                    copyBytes(input, chunkOut!!, frame.size)
                    chunkBytes += frame.size
                    chunkDurationMs += frameMs
                    totalDurationMs += frameMs
                    validFrames++
                    position += frame.size
                }
                if (chunkOut != null) {
                    closeChunk(chunkStartMs + chunkDurationMs)
                }
                if (validFrames == 0) return cleanup(created, Mp3SliceResult.Fallback("no frames"))
                Mp3SliceResult.Success(chunks, totalDurationMs)
            }
        } catch (_: Exception) {
            cleanup(created, Mp3SliceResult.Fallback("read error"))
        }
    }

    private fun cleanup(created: List<File>, result: Mp3SliceResult): Mp3SliceResult {
        created.forEach { runCatching { it.delete() } }
        return result
    }

    private fun skipId3v2(input: RandomAccessFile, fileSize: Long): Long {
        var position = 0L
        val header = ByteArray(10)
        while (position + 10 <= fileSize) {
            input.seek(position)
            if (input.read(header) < 10) break
            if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) break
            val size = syncSafeInt(header, 6)
            var tagLen = 10L + size
            if (header[5].toInt() and 0x10 != 0) tagLen += 10
            position += tagLen
        }
        return position
    }

    private fun trimId3v1End(fileSize: Long, source: RandomAccessFile): Long {
        if (fileSize < 128) return fileSize
        val tag = ByteArray(3)
        source.seek(fileSize - 128)
        if (source.read(tag) == 3 && tag[0] == 'T'.code.toByte() && tag[1] == 'A'.code.toByte() && tag[2] == 'G'.code.toByte()) {
            return fileSize - 128
        }
        return fileSize
    }

    private fun findValidatedSync(input: RandomAccessFile, start: Long, end: Long): Long? {
        var position = start
        val limit = end - 4
        while (position < limit) {
            if (isSync(input, position)) {
                val sizes = mutableListOf<Int>()
                var cursor = position
                repeat(3) {
                    val frame = readFrameInfo(input, cursor, end) ?: return@repeat
                    sizes += frame.size
                    cursor += frame.size
                }
                if (sizes.size == 3 && cursor <= end) return position
            }
            position++
        }
        return null
    }

    private fun isSync(input: RandomAccessFile, offset: Long): Boolean {
        if (offset + 2 > input.length()) return false
        input.seek(offset)
        val b0 = input.read()
        val b1 = input.read()
        return b0 == 0xFF && b1 and 0xE0 == 0xE0
    }

    internal data class FrameInfo(val size: Int, val durationMs: Double, val hasVbrInfo: Boolean)

    fun readFrameInfo(input: RandomAccessFile, offset: Long, end: Long): FrameInfo? {
        if (offset + 4 > end) return null
        val header = ByteArray(4)
        input.seek(offset)
        if (input.read(header) < 4) return null
        if (header[0] != 0xFF.toByte() || header[1].toInt() and 0xE0 != 0xE0) return null
        val versionBits = header[1].toInt() shr 3 and 0x03
        if (versionBits == 0x01) return null
        val layerBits = header[1].toInt() shr 1 and 0x03
        if (layerBits != 0x01) return null
        val bitrateIndex = header[2].toInt() shr 4 and 0x0F
        val sampleIndex = header[2].toInt() shr 2 and 0x03
        val padding = header[2].toInt() shr 1 and 0x01
        if (bitrateIndex == 0 || bitrateIndex == 15 || sampleIndex == 3) return null
        val mpeg1 = versionBits == 0x03
        val bitrates = if (mpeg1) BITRATE_V1 else BITRATE_V2
        val sampleRates = when (versionBits) {
            0x03 -> SAMPLE_RATE_V1
            0x02 -> SAMPLE_RATE_V2
            else -> SAMPLE_RATE_V25
        }
        val bitrateKbps = bitrates[bitrateIndex]
        val sampleRate = sampleRates[sampleIndex]
        if (bitrateKbps == 0 || sampleRate == 0) return null
        val frameBytes = if (mpeg1) {
            (144_000 * bitrateKbps) / sampleRate + padding
        } else {
            (72_000 * bitrateKbps) / sampleRate + padding
        }
        if (frameBytes < 4 || offset + frameBytes > end) return null
        val samplesPerFrame = if (mpeg1) 1152 else 576
        val durationMs = samplesPerFrame * 1000.0 / sampleRate
        val hasVbr = detectVbrInfo(input, offset, frameBytes)
        return FrameInfo(frameBytes, durationMs, hasVbr)
    }

    private fun detectVbrInfo(input: RandomAccessFile, frameOffset: Long, frameSize: Int): Boolean {
        val scanLen = minOf(frameSize - 4, 120)
        if (scanLen <= 0) return false
        val buffer = ByteArray(scanLen)
        input.seek(frameOffset + 4)
        val read = input.read(buffer)
        if (read <= 0) return false
        val text = String(buffer, 0, read, Charsets.ISO_8859_1)
        return "Xing" in text || "Info" in text || "VBRI" in text
    }

    private fun syncSafeInt(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0x7F shl 21) or
            (bytes[offset + 1].toInt() and 0x7F shl 14) or
            (bytes[offset + 2].toInt() and 0x7F shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun copyBytes(input: RandomAccessFile, output: FileOutputStream, count: Int) {
        val buffer = ByteArray(8192)
        var remaining = count
        while (remaining > 0) {
            val chunk = minOf(remaining, buffer.size)
            input.readFully(buffer, 0, chunk)
            output.write(buffer, 0, chunk)
            remaining -= chunk
        }
    }

    fun sniffMp3(source: File): Boolean {
        return runCatching {
            RandomAccessFile(source, "r").use { input ->
                val end = trimId3v1End(input.length(), input)
                val start = skipId3v2(input, end)
                findValidatedSync(input, start, end) != null
            }
        }.getOrDefault(false)
    }

    fun copyToTemp(source: File, dir: File): File {
        val dest = File.createTempFile("asr-src-", ".mp3", dir)
        source.inputStream().buffered().use { input ->
            dest.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        return dest
    }

    fun copyStreamToTemp(input: BufferedInputStream, dir: File): File {
        val dest = File.createTempFile("asr-src-", ".mp3", dir)
        dest.outputStream().buffered().use { output -> input.copyTo(output) }
        return dest
    }
}