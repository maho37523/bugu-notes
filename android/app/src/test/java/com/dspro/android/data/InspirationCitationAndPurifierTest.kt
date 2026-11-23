package com.dspro.android.data

import org.junit.Assert.*
import org.junit.Test

class InspirationCitationAndPurifierTest {
    @Test fun parsesSingleAndMultipleCitations() {
        val parts = InspirationReplyContent.splitInline("见 [[note:n1|Alpha]] 与 [[note:n2|Beta]]。")
        assertEquals(5, parts.size)
        assertTrue(parts[0] is InlinePart.Prose)
        assertEquals(InlinePart.Citation("n1", "Alpha"), parts[1])
        assertEquals(InlinePart.Citation("n2", "Beta"), parts[3])
    }

    @Test fun malformedCitationsDegradeWithoutRawSyntax() {
        val malformed = "标题 [[note:|只有标题]] 和 [[note:n3"
        val parts = InspirationReplyContent.splitInline(malformed)
        val joined = parts.filterIsInstance<InlinePart.Prose>().joinToString("") { it.text }
        assertFalse(joined.contains("[[note:"))
        assertTrue(joined.contains("只有标题"))
        val purified = InspirationReplyContent.purifyForStorage(malformed)
        assertFalse(purified.contains("[[note:"))
    }

    @Test fun purifierRemovesHarnessAndRewritesCitations() {
        val raw = """
            结论如下。
            依据 [[note:abc|项目复盘]] 的记载。
            <harness_call>{"tool":"read_note_content"}</harness_call>
        """.trimIndent()
        val purified = InspirationReplyContent.purifyForStorage(raw)
        assertFalse(purified.contains("harness_call"))
        assertFalse(purified.contains("[[note:"))
        assertTrue(purified.contains("《项目复盘》"))
        assertTrue(purified.contains("结论如下"))
    }

    @Test fun appendMergeKeepsOriginalBodyAndPureReply() {
        val original = "# 原笔记\n\n第一段"
        val reply = InspirationReplyContent.purifyForStorage("补充 [[note:n1|标题]]\n<harness_call>x</harness_call>")
        val merged = listOf(original, "---\n\n$reply").filter { it.isNotEmpty() }.joinToString("\n\n")
        assertTrue(merged.startsWith(original))
        assertTrue(merged.contains("《标题》"))
        assertFalse(merged.contains("harness_call"))
        assertFalse(merged.contains("[[note:"))
    }
}