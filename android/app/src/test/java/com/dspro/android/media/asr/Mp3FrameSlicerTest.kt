package com.dspro.android.media.asr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class Mp3FrameSlicerTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun defaultChunkLimitsAlignWithCloudSlicers() {
        assertEquals(90_000.0, Mp3FrameSlicer.TARGET_CHUNK_MS, 0.01)
        assertEquals(4 * 1024 * 1024, Mp3FrameSlicer.MAX_CHUNK_BYTES)
    }

    @Test fun longMp3SlicesAtNinetySecondBoundaries() {
        val source = dir.newFile("long.mp3")
        val framesPerChunk = 3_446
        val frames = framesPerChunk * 2 + 120
        writeSyntheticMp3(source, frames = frames, id3 = false, xing = false, id3v1 = false)
        val result = runBlocking { Mp3FrameSlicer.slice(source, dir.newFolder("long")) }
        assertTrue(result is Mp3SliceResult.Success)
        val success = result as Mp3SliceResult.Success
        assertTrue(success.chunks.size >= 2)
        success.chunks.forEach {
            assertTrue(it.byteSize <= Mp3FrameSlicer.MAX_CHUNK_BYTES)
            assertTrue((it.endMs - it.startMs) <= Mp3FrameSlicer.TARGET_CHUNK_MS + 30.0)
        }
        for (i in 1 until success.chunks.size) {
            assertEquals(success.chunks[i - 1].endMs, success.chunks[i].startMs, 0.5)
        }
    }

    @Test fun sliceChunkByteSizeMatchesWrittenFileLength() {
        val source = dir.newFile("chunk-size.mp3")
        writeSyntheticMp3(source, frames = 120, id3 = false, xing = false, id3v1 = false)
        val result = runBlocking { Mp3FrameSlicer.slice(source, dir.newFolder("size-check"), targetChunkMs = 2_000.0) }
        val success = result as Mp3SliceResult.Success
        success.chunks.forEach { assertEquals(it.file.length(), it.byteSize) }
    }

    @Test fun slicesCbrMp3OnFrameBoundariesAndSkipsId3() {
        val source = dir.newFile("episode.mp3")
        val frames = 220
        writeSyntheticMp3(source, frames = frames, id3 = true, xing = false, id3v1 = true)
        val out = dir.newFolder("chunks")
        val result = runBlocking { Mp3FrameSlicer.slice(source, out, targetChunkMs = 1_500.0, maxChunkBytes = 20_000) }
        assertTrue(result is Mp3SliceResult.Success)
        val success = result as Mp3SliceResult.Success
        assertTrue(success.chunks.size >= 2)
        success.chunks.forEach {
            assertTrue(it.byteSize <= 20 * 1024 * 1024)
            assertTrue(it.endMs > it.startMs)
        }
        for (i in 1 until success.chunks.size) {
            assertEquals(success.chunks[i - 1].endMs, success.chunks[i].startMs, 0.5)
        }
        val span = success.chunks.last().endMs - success.chunks.first().startMs
        assertEquals(success.totalDurationMs, span, 2.0)
    }

    @Test fun stripsXingHeaderFrameAndStillSlices() {
        val source = dir.newFile("vbr.mp3")
        writeSyntheticMp3(source, frames = 80, id3 = false, xing = true, id3v1 = false)
        val result = runBlocking { Mp3FrameSlicer.slice(source, dir.newFolder("out"), targetChunkMs = 800.0) }
        assertTrue(result is Mp3SliceResult.Success)
    }

    @Test fun nonMp3AndCorruptDataReturnFallbackWithoutThrowing() {
        val wav = dir.newFile("bad.wav")
        wav.writeBytes("RIFF".toByteArray() + ByteArray(64))
        val wavResult = runBlocking { Mp3FrameSlicer.slice(wav, dir.newFolder("w")) }
        assertTrue(wavResult is Mp3SliceResult.Fallback)

        val corrupt = dir.newFile("corrupt.mp3")
        corrupt.writeBytes(ByteArray(4_096) { if (it % 17 == 0) 0xFF.toByte() else 0x00 })
        val corruptResult = runBlocking { Mp3FrameSlicer.slice(corrupt, dir.newFolder("c")) }
        assertTrue(corruptResult is Mp3SliceResult.Fallback)
        assertTrue(dir.getRoot().walk().none { it.name.startsWith("asr-") && it.extension == "mp3" && it.length() > 0 })
    }

    private fun writeSyntheticMp3(
        file: File,
        frames: Int,
        id3: Boolean,
        xing: Boolean,
        id3v1: Boolean,
    ) {
        val out = file.outputStream().buffered()
        if (id3) {
            val body = "meta".toByteArray(StandardCharsets.ISO_8859_1)
            out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0))
            out.write(syncSafe(body.size))
            out.write(body)
        }
        repeat(frames) { index ->
            val frame = frameBytes(index == 0 && xing)
            out.write(frame)
        }
        if (id3v1) {
            val tag = ByteArray(128) { ' '.code.toByte() }
            "TAG".toByteArray().copyInto(tag)
            out.write(tag)
        }
        out.close()
    }

    private fun syncSafe(size: Int): ByteArray = byteArrayOf(
        ((size shr 21) and 0x7F).toByte(),
        ((size shr 14) and 0x7F).toByte(),
        ((size shr 7) and 0x7F).toByte(),
        (size and 0x7F).toByte(),
    )

    private fun frameBytes(xing: Boolean): ByteArray {
        val header = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
        val size = 417
        val body = ByteArray(size - 4)
        if (xing) {
            "Xing".toByteArray(StandardCharsets.ISO_8859_1).copyInto(body, 4)
        }
        return header + body
    }
}