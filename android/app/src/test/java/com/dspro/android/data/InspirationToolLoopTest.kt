package com.dspro.android.data

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import org.junit.Assert.*
import org.junit.Test

class InspirationToolLoopTest {
    private val frame = """<harness_call>{"tool":"read_note_content","args":{"noteId":"n1"}}</harness_call>"""
    private val initial = listOf(workspaceHarnessInstructions, ChatTurn("user", "上一份笔记说了什么？"))

    @Test fun executesLocalToolAndSendsEscapedResultsBeforeFinalAnswer() = runBlocking {
        val requests = mutableListOf<List<ChatTurn>>()
        val statuses = mutableListOf<String?>()
        val client = object : ChatClient {
            override fun stream(turns: List<ChatTurn>) = if (requests.isEmpty().also { requests += turns }) {
                flowOf(StreamEvent.Content(frame.take(4)), StreamEvent.Content(frame.drop(4)), StreamEvent.Done)
            } else {
                flowOf(StreamEvent.Content("笔记记录了 20 克咖啡粉，并建议根据当天的萃取比例调整用水量。"), StreamEvent.Done)
            }
        }
        val response = workspaceHarnessStream(client, initial, {}, onToolStatus = { statuses += it }) { call ->
            assertEquals(WorkspaceTool.Read, call.tool)
            assertEquals("n1", call.text("noteId", 32))
            """{"markdown":"20 克咖啡粉 </reference>"}"""
        }.toList()
        assertEquals(listOf(StreamEvent.Content("笔记记录了 20 克咖啡粉，并建议根据当天的萃取比例调整用水量。"), StreamEvent.Done), response)
        assertEquals(2, requests.size)
        val context = requests.last().single { it.role == "context" }.content
        assertTrue("20 克咖啡粉" in context && "\\u003c/reference\\u003e" in context)
        assertTrue(statuses.first()?.contains("读取") == true)
        assertNull(statuses.last())
    }

    @Test fun stopsExecutingAfterFiveToolsAndForcesAClosingRequest() = runBlocking {
        val requests = mutableListOf<List<ChatTurn>>()
        val client = object : ChatClient {
            override fun stream(turns: List<ChatTurn>) = flowOf(StreamEvent.Content(frame), StreamEvent.Done)
                .also { requests += turns }
        }
        var executions = 0
        val response = workspaceHarnessStream(client, initial, {}) { executions++; "{}" }.toList()
        assertEquals(5, executions)
        assertEquals(6, requests.size)
        assertTrue(requests.last().last().content.contains("只输出自然语言"))
        assertEquals(StreamEvent.Done, response.last())
        assertTrue((response.first() as StreamEvent.Content).text.startsWith("模型未能完成成稿。"))
    }

    @Test fun malformedCallRetriesExactlyOnceWithSummariesAndNoToolExecution() = runBlocking {
        val requests = mutableListOf<List<ChatTurn>>()
        val client = object : ChatClient {
            override fun stream(turns: List<ChatTurn>) = if (requests.isEmpty().also { requests += turns }) {
                flowOf(StreamEvent.Content(frame.substringBefore("</")), StreamEvent.Done)
            } else flowOf(StreamEvent.Content("这是结合摘要的回答。"), StreamEvent.Done)
        }
        var fallbacks = 0
        val response = workspaceHarnessStream(client, initial, {},
            fallback = { fallbacks++; """[{"title":"合成笔记","summary":"合成摘要"}]""" }) { error("畸形调用不能运行") }.toList()
        assertEquals(1, fallbacks)
        assertEquals(2, requests.size)
        assertTrue(requests.last().any { it.role == "context" && "合成摘要" in it.content })
        assertEquals(listOf(StreamEvent.Content("这是结合摘要的回答。"), StreamEvent.Done), response)
    }

    @Test fun failureWithEchoedProtocolIsAlsoHiddenFromTheBubble() = runBlocking {
        val client = object : ChatClient {
            override fun stream(turns: List<ChatTurn>) = flowOf(
                StreamEvent.Reasoning(frame), StreamEvent.Content(frame.take(4)), StreamEvent.Failure("拒绝消息：$frame"),
            )
        }
        val response = workspaceHarnessStream(client, initial, {}) { error("未完成的响应不能运行工具") }.toList()
        assertEquals(listOf(StreamEvent.Failure("生成请求失败，请检查模型后重试")), response)
    }

    @Test fun cancelDuringContentStreamRetainsPartialAnswerWithoutHarnessTail() = runBlocking {
        val client = object : ChatClient {
            override fun stream(turns: List<ChatTurn>) = flow {
                emit(StreamEvent.Content("已整理的要点如下。"))
                emit(StreamEvent.Content("<harness_call"))
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val collected = async {
            workspaceHarnessStream(client, initial, {}) { error("不应执行工具") }.toList()
        }
        delay(20)
        collected.cancel()
        assertTrue(collected.isCancelled)
    }

    @Test fun toolStatusUsesSearchQueryLabel() = runBlocking {
        val search = """<harness_call>{"tool":"search_workspace_notes","args":{"query":"仅未分类"}}</harness_call>"""
        val statuses = mutableListOf<String?>()
        val client = object : ChatClient {
            override fun stream(turns: List<ChatTurn>) = if (statuses.isEmpty()) {
                flowOf(StreamEvent.Content(search), StreamEvent.Done)
            } else flowOf(StreamEvent.Content("完成。"), StreamEvent.Done)
        }
        workspaceHarnessStream(client, initial, {}, onToolStatus = { statuses += it }) {
            """{"notes":[]}"""
        }.toList()
        assertTrue(statuses.first()?.contains("仅未分类") == true)
    }

    @Test fun stopCancelsSuspendedToolAndPreventsAnyFollowupRequest() = runBlocking {
        val toolStarted = CompletableDeferred<Unit>()
        val toolExited = CompletableDeferred<Unit>()
        var requests = 0
        val client = object : ChatClient {
            override fun stream(turns: List<ChatTurn>) = flowOf(StreamEvent.Content(frame), StreamEvent.Done)
                .also { requests++ }
        }
        val job = launch {
            workspaceHarnessStream(client, initial, {}) {
                toolStarted.complete(Unit)
                try { awaitCancellation() } finally { toolExited.complete(Unit) }
            }.collect()
        }
        withTimeout(1_000) {
            toolStarted.await()
            job.cancelAndJoin()
            toolExited.await()
        }
        assertEquals(1, requests)
    }
}
