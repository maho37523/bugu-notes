package com.dspro.android.data

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val frame = """<harness_call>{"tool":"read_note_content","args":{"noteId":"one"}}</harness_call>"""
    val loops = mutableListOf<List<ChatTurn>>()
    val client = object : ChatClient {
        override fun stream(turns: List<ChatTurn>) = when (loops.size.also { loops += turns }) {
            0, 1, 2 -> flowOf(StreamEvent.Content(frame.take(6)), StreamEvent.Content(frame.drop(6)), StreamEvent.Done)
            else -> flowOf(StreamEvent.Content("这是根据已读取的笔记内容整理出的完整回答。"), StreamEvent.Done)
        }
    }
    val initial = listOf(workspaceHarnessInstructions, ChatTurn("user", "读笔记"))
    var calls = 0
    val result = workspaceHarnessStream(client, initial, {}) {
        check(it.tool == WorkspaceTool.Read && it.text("noteId", 20) == "one")
        calls++
        """{"markdown":"</reference>"}"""
    }.toList()
    check(result == listOf(StreamEvent.Content("这是根据已读取的笔记内容整理出的完整回答。"), StreamEvent.Done) && calls == 3 && loops.size == 4)
    check(loops.last().count { it.role == "context" && "u003c/reference" in it.content } == 3)
    val capped = object : ChatClient {
        override fun stream(turns: List<ChatTurn>) = flowOf(StreamEvent.Content(frame), StreamEvent.Done)
    }
    calls = 0
    val cappedResponse = workspaceHarnessStream(capped, initial, {}) { calls++; "{}" }.toList()
    check(cappedResponse.last() == StreamEvent.Done && cappedResponse.first() is StreamEvent.Content)
    check(calls == MAX_TOOL_STEPS)
    val incomplete = object : ChatClient {
        override fun stream(turns: List<ChatTurn>) = flowOf(StreamEvent.Content(frame), StreamEvent.Failure("stream ended"))
    }
    check(workspaceHarnessStream(incomplete, initial, {}) { error("An incomplete response must never execute") }
        .toList().single() == StreamEvent.Failure("stream ended"))
    check(parseWorkspaceCall(frame.replace("noteId", "projectId")) == null)
    check(parseWorkspaceCall("$frame\n$frame") == null)
    println("PASS: split workspace envelopes, bounded execution, escaped result channel and incomplete response safety")
}
