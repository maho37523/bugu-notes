package com.dspro.android.ui.notes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dspro.android.data.Session
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.TRASH_RETENTION_MS
import com.dspro.android.ui.DshIconButton
import com.dspro.android.ui.PaperDivider
import com.dspro.android.ui.paperBackground
import com.dspro.android.ui.paperAccentText
import com.dspro.android.ui.paperSecondaryText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun remainingTrashDays(deletedAt: Long, now: Long): Long {
    val day = TRASH_RETENTION_MS / 30
    val remaining = (TRASH_RETENTION_MS - (now - deletedAt)).coerceIn(0, TRASH_RETENTION_MS)
    return (remaining + day - 1) / day
}

@Composable
internal fun TrashScreen(
    notes: List<NoteEntity>,
    chats: List<Session>,
    onBack: () -> Unit,
    onRestore: suspend (Set<String>, Set<Long>) -> Unit,
    onDelete: suspend (Set<String>, Set<Long>) -> Unit,
    onError: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val buttonColors = ButtonDefaults.textButtonColors(contentColor = colors.paperAccentText)
    val scope = rememberCoroutineScope()
    val now = remember(notes) { System.currentTimeMillis() }
    var checkedNotes by remember { mutableStateOf(emptySet<String>()) }
    var checkedChats by remember { mutableStateOf(emptySet<Long>()) }
    var confirmation by remember { mutableStateOf<TrashTargets?>(null) }
    var busy by remember { mutableStateOf(false) }
    val all = TrashTargets(notes.map { it.id }.toSet(), chats.map { it.id }.toSet())
    val checked = TrashTargets(checkedNotes intersect all.notes, checkedChats intersect all.chats)
    fun run(targets: TrashTargets, permanent: Boolean) {
        busy = true
        scope.launch {
            try {
                if (permanent) onDelete(targets.notes, targets.chats) else onRestore(targets.notes, targets.chats)
                checkedNotes -= targets.notes
                checkedChats -= targets.chats
                confirmation = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onError("回收站操作未完成，请重试")
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(colors.paperBackground)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            DshIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "返回笔记主页", onBack, size = 48.dp,
                tint = colors.paperSecondaryText)
            Text("回收站", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { confirmation = all.copy(clear = true) }, enabled = all.size > 0 && !busy, colors = buttonColors) { Text("清空回收站") }
        }
        PaperDivider()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (all.size == 0) item { Text("回收站为空", color = colors.paperSecondaryText) }
            items(notes, key = { "note:${it.id}" }) { note ->
                val target = TrashTargets(notes = setOf(note.id))
                TrashCard(note.title, if (note.isChaosEntry) "来自黑洞" else "来自笔记",
                    "剩余 ${remainingTrashDays(note.deletedAt ?: now, now)} 天",
                    note.id in checked.notes, !busy,
                    { checkedNotes = if (note.id in checkedNotes) checkedNotes - note.id else checkedNotes + note.id },
                    { run(target, false) }, { confirmation = target })
            }
            if (chats.isNotEmpty()) item { Text("已删除的对话", style = MaterialTheme.typography.titleSmall) }
            items(chats, key = { "chat:${it.id}" }) { chat ->
                val target = TrashTargets(chats = setOf(chat.id))
                TrashCard(chat.title, null, null, chat.id in checked.chats, !busy,
                    { checkedChats = if (chat.id in checkedChats) checkedChats - chat.id else checkedChats + chat.id },
                    { run(target, false) }, { confirmation = target })
            }
        }
        if (checked.size > 0) {
            PaperDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("已选 ${checked.size} 项", Modifier.weight(1f))
                TextButton({ run(checked, false) }, enabled = !busy, colors = buttonColors) { Text("还原") }
                TextButton({ confirmation = checked }, enabled = !busy) { Text("彻底删除", color = colors.error) }
            }
        }
    }
    confirmation?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!busy) confirmation = null },
            title = { Text(if (target.clear) "清空回收站？" else "彻底删除 ${target.size} 项？") },
            text = { Text("所选内容、版本和关联的本地附件将被彻底删除。") },
            confirmButton = {
                TextButton({ run(target, true) }, enabled = !busy) { Text("彻底删除", color = colors.error) }
            },
            dismissButton = { TextButton({ confirmation = null }, enabled = !busy) { Text("取消") } },
        )
    }
}

private data class TrashTargets(
    val notes: Set<String> = emptySet(),
    val chats: Set<Long> = emptySet(),
    val clear: Boolean = false,
) {
    val size get() = notes.size + chats.size
}

@Composable
private fun TrashCard(
    title: String, origin: String?, remaining: String?, checked: Boolean, enabled: Boolean,
    onToggle: () -> Unit, onRestore: () -> Unit, onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.paperBackground,
        border = BorderStroke(if (checked) 1.dp else 0.5.dp, if (checked) colors.primary else colors.outlineVariant),
    ) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onToggle).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, { onToggle() }, enabled = enabled)
                Column(Modifier.weight(1f)) {
                    Text(title.ifBlank { "无标题笔记" }, style = MaterialTheme.typography.titleSmall)
                    if (origin != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = colors.surfaceContainer) {
                            Text(origin, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                        }
                        Text(remaining.orEmpty(), color = colors.paperSecondaryText, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onRestore, enabled = enabled, colors = ButtonDefaults.textButtonColors(contentColor = colors.paperAccentText)) { Text("还原") }
                TextButton(onDelete, enabled = enabled) { Text("彻底删除", color = colors.error) }
            }
        }
    }
}
