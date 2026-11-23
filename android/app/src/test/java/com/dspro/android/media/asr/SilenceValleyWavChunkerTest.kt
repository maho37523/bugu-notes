package com.dspro.android.media.asr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SilenceValleyWavChunkerTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun writesStandardLittleEndianHeader() {
        val data = WavHeaderWriter.header(8_000)
        assertEquals(44, data.size)
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        fun tag() = ByteArray(4).also { buffer.get(it) }.decodeToString()
        assertEquals("RIFF", tag())
        assertEquals(16_036, buffer.int)
        assertEquals("WAVE", tag())
        assertEquals("fmt ", tag())
        assertEquals(16, buffer.int)
        assertEquals(1, buffer.short.toInt())
        assertEquals(1, buffer.short.toInt())
        assertEquals(16_000, buffer.int)
        assertEquals(32_000, buffer.int)
        assertEquals(2, buffer.short.toInt())
        assertEquals(16, buffer.short.toInt())
        assertEquals("data", tag())
        assertEquals(16_000, buffer.int)
    }

    @Test fun cutsTwoSilenceValleysWithoutSampleOrOffsetDrift() = runBlocking {
        val chunks = split(600, setOf(230, 465))
        assertTrue(chunks.size >= 3)
        assertEquals(600_000L, chunks.sumOf { it.durationMs })
        chunks.zipWithNext().forEach { (first, second) -> assertEquals(first.offsetMs + first.durationMs, second.offsetMs) }
    }

    @Test fun continuousSpeechHitsThe95SecondSafetyLimit() = runBlocking {
        val chunks = split(96, emptySet())
        assertEquals(listOf(95_000L, 1000L), chunks.map { it.durationMs })
        assertEquals(listOf(0L, 95_000L), chunks.map { it.offsetMs })
    }

    private suspend fun split(seconds: Int, valleys: Set<Int>): List<WavChunk> {
        val chunks = mutableListOf<WavChunk>()
        val voice = FloatArray(16_000) { if (it % 2 == 0) 0.25f else -0.25f }
        val valley = voice.copyOf().apply { fill(0f, 0, 6400) }
        val emit: suspend (WavChunk) -> Unit = {
            assertEquals(44 + it.durationMs * 32, it.file.length())
            assertTrue(it.file.delete())
            chunks.add(it)
        }
        SilenceValleyWavChunker(directory.root).use { chunker ->
            repeat(seconds) { second -> chunker.accept(if (second in valleys) valley else voice, emit) }
            chunker.finish(emit)
        }
        assertTrue(directory.root.listFiles().orEmpty().isEmpty())
        return chunks
    }
}
