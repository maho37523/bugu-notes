package com.dspro.android.ui

import com.dspro.android.data.*

internal fun dshUserPrompt(text: String, quote: String?): String =
    if (quote == null) text else "引用片段：\n${quote.take(4000)}\n\n用户消息：\n$text"

internal fun dshSnapshotContextTurns(
    snapshotJson: String?,
    decode: (String) -> com.dspro.android.data.notes.ContextSnapshot,
): List<ChatTurn> {
    val snapshot = snapshotJson?.let { runCatching { decode(it) }.getOrNull() } ?: return emptyList()
    return buildList {
        snapshot.knowledgeManifest?.let { add(ChatTurn("context", it)) }
        snapshot.notes.takeIf { it.isNotEmpty() }?.let { notes ->
            add(ChatTurn("context", "用户引用了以下笔记。请结合这些内容回答：\n\n" + notes.joinToString("\n\n---\n\n") {
                "《${it.title}》[${it.id}] 来源：${it.source}${if (it.truncated) "（已截断）" else ""}\n${it.content}"
            }))
        }
        snapshot.attachmentText?.takeIf { it.isNotBlank() }?.let { add(ChatTurn("context", "原始附件文本：\n\n$it")) }
    }
}

internal fun dshChatHistory(
    history: List<ChatMessage>,
    config: ApiConfig,
    includeSnapshots: Boolean,
    decodeSnapshot: (String) -> com.dspro.android.data.notes.ContextSnapshot,
    moonshotProtocolTarget: (ApiConfig) -> String?,
): List<ChatTurn> = history.flatMap { message ->
    when {
        message.role == Role.USER && !includeSnapshots -> listOf(ChatTurn("user", message.text))
        message.role == Role.USER -> {
            val quote = message.contextSnapshot?.let { raw ->
                runCatching { decodeSnapshot(raw).quoteText }.getOrNull()
            } ?: message.quoteText
            dshSnapshotContextTurns(message.contextSnapshot, decodeSnapshot) +
                ChatTurn("user", dshUserPrompt(message.text, quote), quotedText = quote)
        }
        message.role == Role.ASSISTANT && config.provider == "moonshot-cn" -> listOf(ChatTurn("assistant", message.text,
            reasoningContent = message.reasoning.takeIf { message.status == MsgStatus.DONE },
            protocolTarget = message.protocolTarget))
        message.role == Role.ASSISTANT && message.text.isNotBlank() -> listOf(ChatTurn("assistant", message.text))
        else -> emptyList()
    }
}

