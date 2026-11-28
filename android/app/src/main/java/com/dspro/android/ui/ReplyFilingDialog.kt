package com.dspro.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.FolderEntity
import com.dspro.android.data.notes.NoteEntity

@Composable
internal fun ReplyFilingDialog(
    body: String, partial: Boolean, append: Boolean, initialTitle: String, project: String,
    sessionFolderId: String?, folders: List<FolderEntity>, notes: List<NoteEntity>, folderPath: (String?) -> String,
    savedSelection: (NoteEntity) -> Int?, busy: Boolean,
    onDismiss: () -> Unit, onSave: (String, String?, NoteEntity?, Int?) -> Unit,
) {
    var title by remember { mutableStateOf(initialTitle) }
    var folderId by remember { mutableStateOf(sessionFolderId) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var targetSnapshot by remember { mutableStateOf<NoteEntity?>(null) }
    var insert by remember(selectedId) { mutableStateOf(false) }
    val target = targetSnapshot
    val targetChanged = target != null && notes.firstOrNull { it.id == target.id } != target
    val insertion = target?.let(savedSelection)
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (append) "加入已有笔记" else "存为新笔记") },
        text = { Column(Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (partial) "部分回答" else "回答预览")
            Text(body, maxLines = 14)
            Text(project)
            if (!append) {
                OutlinedTextField(title, { title = it }, label = { Text("笔记标题") }, singleLine = true)
                (listOf<String?>(null) + folders.filter { it.archivedAt == null }.map { it.id }).forEach { id ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(folderId == id, { folderId = id }, enabled = !busy)
                        Text(folderPath(id))
                    }
                }
            } else {
                notes.forEach { note ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selectedId == note.id && !targetChanged, { selectedId = note.id; targetSnapshot = note }, enabled = !busy)
                        Text("${note.title} · ${folderPath(note.folderId)}")
                    }
                }
                if (targetChanged) Text("目标笔记已变化，请重新选择后预览。")
                else if (target != null) {
                    Text("现有正文末尾")
                    Text(target.content.takeLast(400), maxLines = 8)
                    if (insertion != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(insert, { insert = it })
                        Text("在上次光标位置插入")
                    }
                    Text(if (insert && insertion != null) "插入位置 ${insertion + 1}" else "追加到正文末尾")
                }
            }
        } },
        confirmButton = { TextButton(
            onClick = { onSave(title, if (append) target?.folderId else folderId, target, insertion.takeIf { insert }) },
            enabled = !busy && if (append) target != null && !targetChanged else title.isNotBlank() && (folderId == null || folders.any { it.id == folderId && it.archivedAt == null }),
        ) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}
