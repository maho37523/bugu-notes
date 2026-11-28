package com.dspro.android.data

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class InspirationFinalSynthesisTest {
    private val harness = """<harness_call>{"tool":"get_current_project_overview","args":{}}</harness_call>"""
    private val dsml = """<｜DSML｜invoke name="read_note_content"><｜DSML｜parameter name="noteId" string="true">note-1</｜DSML｜parameter></｜DSML｜invoke>"""
    private val finalText = "项目笔记记录了三个可执行步骤，分别是整理现有资料、核对边界和安排下一次复盘。"
    private val initial = listOf(workspaceHarnessInstructions, ChatTurn("user", "项目有哪些下一步？"))

    @Test fun executesHarnessThenDsmlAndPublishesOnlySynthesis() = runBlocking {
        val requests = mutableListOf<List<ChatTurn>>()
        val client = scripted(requests, "我先查看项目概览。$harness", "我再读笔记。$dsml", finalText)
        val executed = mutableListOf<WorkspaceTool>()
        val answer = workspaceHarnessStream(client, initial, {}) { call ->
            executed += call.tool
            if (call.tool == WorkspaceTool.Read) {
                assertEquals("note-1", call.text("noteId", 32))
                """{"noteId":"note-1","title":"复盘","markdown":"核对边界"}"""
            } else """{"notes":[{"noteId":"note-1","title":"复盘","summary":"项目进度"}]}"""
        }.toList()
        assertEquals(listOf(WorkspaceTool.Overview, WorkspaceTool.Read), executed)
        assertEquals(listOf(StreamEvent.Content(finalText), StreamEvent.Done), answer)
        assertEquals(3, requests.size)
    }

    @Test fun emptyAndTransitionRepliesTriggerOneToolFreeRequest() = runBlocking {
        for (preview in listOf("", "我再整理一下。")) {
            val requests = mutableListOf<List<ChatTurn>>()
            val client = scripted(requests, harness, preview, finalText)
            val result = workspaceHarnessStream(client, initial, {}) { """{"notes":[]}""" }.toList()
            assertEquals(listOf(StreamEvent.Content(finalText), StreamEvent.Done), result)
            assertEquals(3, requests.size)
            assertFalse(requests.last().any { "harness_call" in it.content })
            assertTrue(requests.last().last().content.contains("资料已读取完毕"))
            assertTrue(requests.last().any { it.role == "context" })
        }
    }

    @Test fun terminalProtocolEchoFallsBackToActualNotesWithoutAnyFurtherCall() = runBlocking {
        val requests = mutableListOf<List<ChatTurn>>()
        val client = scripted(requests, harness, "", "我查一下。<｜DSML｜calls>")
        var executions = 0
        val result = workspaceHarnessStream(client, initial, {}) {
            executions++
            """{"notes":[{"noteId":"note-1","title":"复盘","summary":"安排下一次复盘"}]}"""
        }.toList()
        assertEquals(1, executions)
        assertEquals(3, requests.size)
        assertEquals(StreamEvent.Done, result.last())
        val content = (result.first() as StreamEvent.Content).text
        assertTrue("安排下一次复盘" in content)
        assertFalse("DSML" in content || "我查一下" in content)
    }

    private fun scripted(requests: MutableList<List<ChatTurn>>, vararg bodies: String) = object : ChatClient {
        override fun stream(turns: List<ChatTurn>) = flowOf(
            *bodies[requests.size.also { requests += turns }].chunked(3).map { StreamEvent.Content(it) }.toTypedArray(),
            StreamEvent.Done,
        )
    }
}
