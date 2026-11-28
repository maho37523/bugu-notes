package com.dspro.android.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptChunkerTest {
    @Test fun atOrBelowThresholdIsReturnedVerbatim() {
        for (transcript in listOf("", "  示例。\n", "字".repeat(8_000))) {
            assertEquals(listOf(transcript), TranscriptChunker.split(transcript))
        }
    }

    @Test fun longPodcastCutsAtSentencesAndRetainsTheExactOverlap() {
        for (length in listOf(28_000, 30_000)) {
            val transcript = (0 until length / 40).joinToString("") { index ->
                "第${index.toString().padStart(4, '0')}句讨论一个合成案例".padEnd(39, '字') + "。"
            }
            val chunks = TranscriptChunker.split(transcript)
            assertEquals(if (length == 28_000) 5 else 6, chunks.size)
            assertTrue(chunks.all { it.length <= 6_200 && it.endsWith('。') })
            assertTrue(chunks.dropLast(1).all { it.length >= 5_500 })
            assertTrue(chunks.zipWithNext().all { (left, right) -> left.takeLast(200) == right.take(200) })
            assertEquals(transcript, chunks.first() + chunks.drop(1).joinToString("") { it.drop(200) })
        }
    }

    @Test fun veryLongUnpunctuatedTranscriptHasABoundedNumberOfChunks() {
        val chunks = TranscriptChunker.split("字".repeat(100_000))
        assertEquals(12, chunks.size)
        assertTrue(chunks.all { it.length == 6_000 })
    }
}
