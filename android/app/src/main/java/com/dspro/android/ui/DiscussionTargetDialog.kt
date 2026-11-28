package com.dspro.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dspro.android.data.Session
import com.dspro.android.data.notes.ChatDraft
import com.dspro.android.data.notes.NoteEntity

internal data class DiscussionSelection(val note: NoteEntity, val excerpt: String?)

@Composable
internal fun DiscussionTargetDialog(
    selection: DiscussionSelection,
    project: String,
    sessions: List<Session>,
    folderPath: (String?) -> String,
    loadDraft: suspend (Long) -> ChatDraft?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Long?, ChatDraft?, Boolean) -> Unit,
) {
    var target by remember(selection) { mutableStateOf<Long?>(null) }
    var draft by remember(selection) { mutableStateOf<ChatDraft?>(null) }
    var loaded by remember(selection, target) { mutableStateOf(target == null) }
    var replace by remember(selection, target) { mutableStateOf(false) }
    LaunchedEffect(target) {
        val id = target
        draft = if (id == null) null else runCatching { loadDraft(id) }.getOrElse { return@LaunchedEffect }
        loaded = true
    }
    val hasExcerpt = selection.excerpt != null
    val needsReplacement = hasExcerpt && !draft?.quoteText.isNullOrBlank()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (hasExcerpt) "用选中片段讨论" else "用这篇笔记讨论") },
        text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            Text("${selection.note.title} · $project")
            selection.excerpt?.let { Text(it.take(240), maxLines = 4) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(target == null, { target = null }, enabled = !busy)
                Text("新对话 · ${folderPath(selection.note.folderId)}")
            }
            sessions.forEach { session ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(target == session.id, { target = session.id }, enabled = !busy)
                    Text("${session.title} · ${folderPath(session.folderId)}")
                }
            }
            if (!loaded) Text("正在读取目标草稿。若读取失败，可以重新选择。")
            draft?.let {
                if (it.text.isNotBlank()) Text("已有输入 · ${it.text.take(100)}", maxLines = 3)
                Text("已有笔记 ${it.selectedNoteIds.size} 篇 · 附件 ${it.pendingAttachments.size} 个")
            }
            if (needsReplacement) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(replace, { replace = it }, enabled = !busy)
                Text("替换原片段：${draft?.quoteText.orEmpty().take(60)}", maxLines = 3)
            }
        } },
        confirmButton = { TextButton(onClick = { onConfirm(target, draft, replace) }, enabled = !busy && loaded && (!needsReplacement || replace)) {
            Text("加入对话草稿")
        } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}
