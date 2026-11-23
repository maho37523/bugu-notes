package com.dspro.android.data.notes

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptCodecTest {
    @Test fun sanitizeRemovesAsrTags() {
        val raw = "<|zh|>你好<|emo_unknown|>，<|en|>world。<harness_call>skip</harness_call>[[note:abc]]"
        assertEquals("你好，world。", TranscriptCodec.sanitizeTranscriptText(raw))
    }

    @Test fun encodeDecodeSegmentsSurvivesUnicodeAndQuotes() {
        val segments = listOf(
            TranscriptSegmentMs(0, 1200, "「引号」与换行\n第二句"),
            TranscriptSegmentMs(1200, 2400, "emoji 🎙 结束"),
        )
        val json = requireNotNull(TranscriptCodec.encodeSegments(segments))
        val decoded = TranscriptCodec.decodeSegments(json)
        assertEquals(segments, decoded)
        val roundTrip = JSONArray(json)
        assertEquals(2, roundTrip.length())
    }

    @Test fun decodeSegmentsToleratesIllegalJson() {
        assertTrue(TranscriptCodec.decodeSegments("{bad").isEmpty())
    }

    @Test fun formatTimestampBoundaries() {
        assertEquals("00:59", TranscriptCodec.formatTimestamp(59_000))
        assertEquals("01:00", TranscriptCodec.formatTimestamp(60_000))
        assertEquals("01:00:00", TranscriptCodec.formatTimestamp(3_600_000))
    }

    @Test fun buildDisplayBlocksRespectMaxChunkWithoutLoss() {
        val body = "句子".repeat(260)
        val blocks = TranscriptCodec.buildDisplayBlocks(body, segmentsJson = null, maxChunkChars = 420)
        assertTrue(blocks.all { it.text.length <= 420 })
        assertEquals(body, blocks.joinToString("") { it.text })
    }

    @Test fun findSearchMatchesCaseInsensitiveWithoutOverflow() {
        val blocks = TranscriptCodec.buildDisplayBlocks("Alpha beta ALPHA", null)
        val result = TranscriptCodec.findSearchMatches(blocks, "alpha")
        assertEquals(2, result.total)
        result.matches.forEach { match ->
            val text = blocks[match.blockIndex].text
            assertTrue(match.start in 0..text.length)
            assertTrue(match.end in match.start..text.length)
        }
    }

    @Test fun parseTimestampedLinesExtractsSegments() {
        val text = "[01:05] 第一段。\n[01:06] 第二段。"
        val parsed = TranscriptCodec.parseTimestampedLines(text)
        assertEquals(2, parsed.first.size)
        assertTrue(parsed.second.contains("第一段"))
    }
}