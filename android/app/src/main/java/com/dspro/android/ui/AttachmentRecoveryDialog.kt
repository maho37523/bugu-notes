package com.dspro.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.AttachmentPreservation
import com.dspro.android.data.notes.AttachmentRecovery
import com.dspro.android.data.notes.AttachmentReference
import java.io.File
import kotlinx.coroutines.launch

@Composable
internal fun AttachmentRecoveryDialog(
    recovery: AttachmentRecovery,
    reason: String,
    onDismiss: () -> Unit,
    onRemoved: (AttachmentReference) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var references by remember { mutableStateOf<List<AttachmentReference>?>(null) }
    var selected by remember { mutableStateOf<AttachmentReference?>(null) }
    var proof by remember { mutableStateOf<AttachmentPreservation?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching { recovery.references() }.onSuccess { references = it }
            .onFailure { status = "附件清单读取失败，原数据已保留" }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val reference = selected
        if (uri == null || reference == null) busy = false
        else scope.launch {
            try {
                proof = recovery.preserve(reference, uri)
                status = "原件已导出，SHA-256 与字节数校验通过。"
            } catch (_: Exception) { status = "导出或校验失败，原附件和引用均已保留。" }
            finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("备份容量与附件保全") },
        text = {
            Column {
                Text(reason)
                Text("单文件最多 25 MiB，去重后合计 100 MiB，最多 10,000 个文件。先导出校验，再明确移除草稿引用；原私有副本保留。")
                if (status.isNotBlank()) Text(status)
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("正在处理，请保留此页面…")
                }
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(references.orEmpty()) { reference ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(reference.label)
                            Text("${reference.name} · ${File(reference.path).length()} 字节" +
                                if (File(reference.path).length() > 25L * 1024 * 1024) " · 超过单文件上限" else "")
                            TextButton(enabled = !busy, onClick = {
                                selected = reference; proof = null; busy = true
                                exporter.launch(reference.name.ifBlank { "附件原件" })
                            }) { Text("导出原件并校验") }
                            val preserved = proof?.takeIf { it.reference == reference }
                            if (preserved != null && reference.canRemoveDraftReference) {
                                TextButton(enabled = !busy, onClick = {
                                    busy = true
                                    scope.launch {
                                        try {
                                            recovery.removePreservedDraftReference(preserved)
                                            onRemoved(reference)
                                            proof = null
                                            references = recovery.references()
                                            status = "已移除该草稿引用，正文和原文件保留。请重新导出整库备份。"
                                        } catch (_: Exception) { status = "草稿或文件已变化，未移除引用。请重新检查并重试。" }
                                        finally { busy = false }
                                    }
                                }) { Text("确认移除这条草稿附件引用") }
                            }
                            if (!reference.canRemoveDraftReference) Text("此附件属于笔记、版本或消息；保全后请到所属内容处理。")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("关闭") } },
    )
}
