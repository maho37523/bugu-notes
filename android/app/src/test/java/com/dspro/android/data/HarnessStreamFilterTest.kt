package com.dspro.android.data

import org.junit.Assert.*
import org.junit.Test

class HarnessStreamFilterTest {
    private val frame = """<harness_call>{"tool":"get_current_project_overview","args":{}}</harness_call>"""

    @Test fun plainTextAndNearMissPrefixesPassThroughUnchanged() {
        val text = "公式 a < b，HTML <header>，普通 JSON {a: 1} <"
        val filter = HarnessStreamFilter()
        assertEquals(text, text.map { filter.push(it.toString()) }.joinToString("") + filter.finish())
        assertNull(filter.call)
        assertFalse(filter.malformed)
    }

    @Test fun completeFrameIsNeverVisibleEvenWhenItFollowsProse() {
        val filter = HarnessStreamFilter()
        assertEquals("前面是普通文字。随后也是。", filter.push("前面是普通文字。${frame}随后也是。") + filter.finish())
        assertEquals(WorkspaceTool.Overview, filter.call?.tool)
        assertEquals("{}", filter.call?.argsJson)
    }

    @Test fun everyPossibleSplitIncludingSingleCharacterChunksStaysInvisible() {
        for (split in frame.indices) {
            val filter = HarnessStreamFilter()
            assertEquals("split $split", "", filter.push(frame.take(split)) + filter.push(frame.drop(split)) + filter.finish())
            assertNotNull(filter.call)
        }
        val filter = HarnessStreamFilter()
        frame.forEach { assertEquals("", filter.push(it.toString())) }
        assertEquals("", filter.finish())
        assertNotNull(filter.call)
    }

    @Test fun removesTruncationInvalidJsonDuplicateAndOversizedCalls() {
        val broken = listOf("<har", frame.substringBefore("</"), frame.replace("{}", "{oops}"),
            frame.replace("\"tool\"", "'tool'"), frame + frame,
            frame.replace("{}", "{\"page\":0,}"), "<HARNESS_CALL>" + "x".repeat(MAX_HARNESS_FRAME_SIZE + 1) + "</HARNESS_CALL>")
        for (input in broken) {
            val filter = HarnessStreamFilter()
            assertEquals("", filter.push(input) + filter.finish())
            assertTrue(filter.malformed)
            assertNull(filter.call)
        }
    }
}
