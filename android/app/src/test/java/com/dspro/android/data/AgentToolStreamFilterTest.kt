package com.dspro.android.data

import org.junit.Assert.*
import org.junit.Test

class AgentToolStreamFilterTest {
    private val noteId = "6c9a6061-ce65-4b35-9f61-1be8b380a041"
    private val dsml = """<｜DSML｜calls><｜DSML｜invoke name="read_note_content"><｜DSML｜parameter name="args" string="false">{"noteId":"$noteId"}</｜DSML｜parameter></｜DSML｜invoke></｜DSML｜calls>"""
    private val args = """{"tool":"read_note_content","args":{"noteId":"$noteId"}}"""

    @Test fun allDialectFramesAreInvisibleAtEveryChunkBoundary() {
        val frames = listOf(dsml, dsml.replace('｜', '|'), "<harness_call>$args</harness_call>",
            "<tool_call>$args</tool_call>", "<function_calls><tool_call>$args</tool_call></function_calls>")
        for (frame in frames) {
            for (split in 0..frame.length) {
                val filter = AgentToolStreamFilter()
                assertEquals("", filter.push(frame.take(split)))
                assertEquals("", filter.push(frame.drop(split)) + filter.finish())
                assertEquals(WorkspaceTool.Read, filter.call?.tool)
                assertEquals(noteId, filter.call?.workspaceCall()?.text("noteId", 100))
            }
            val filter = AgentToolStreamFilter()
            frame.forEach { assertEquals("", filter.push(it.toString())) }
            assertEquals("", filter.finish())
            assertNotNull(filter.call)
        }
    }

    @Test fun supportsIndependentTypedParametersAndJsonEncodedArgs() {
        val invoke = """<|DSML|invoke name='search_notes'><|DSML|parameter name='query' string='true'>天气</|DSML|parameter><|DSML|parameter name='page' string='false'>2</|DSML|parameter></|DSML|invoke>"""
        val filter = AgentToolStreamFilter()
        assertEquals("正文。", filter.push("正文。$invoke") + filter.finish())
        val call = requireNotNull(filter.call).workspaceCall()
        assertEquals(WorkspaceTool.Search, call.tool)
        assertEquals("天气", call.text("query", 240))
        assertEquals(2, call.page())

        val encoded = dsml.replace("""{"noteId":"$noteId"}""", """"{\"noteId\":\"$noteId\"}"""")
        val encodedFilter = AgentToolStreamFilter()
        assertEquals("", encodedFilter.push(encoded) + encodedFilter.finish())
        assertEquals(noteId, encodedFilter.call?.workspaceCall()?.text("noteId", 100))
    }

    @Test fun unfinishedGuardsAndStrayClosersAreSanitizedWithoutRemovingOrdinaryMarkup() {
        listOf("<har", "<｜", "<|", "<tool_", "<func", dsml.substringBefore("</｜DSML｜parameter>")).forEach {
            assertEquals("正文 ", sanitizeAgentText("正文 $it"))
        }
        assertEquals("甲乙", sanitizeAgentText("甲</|DSML|invoke>乙"))
        assertEquals("甲<header>乙", sanitizeAgentText("甲<header>乙"))
        assertEquals("甲乙", sanitizeAgentText("甲<tool_call/>乙"))
    }
}
