package com.dspro.android.ui.notes

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.dspro.android.ai.ChaosDerived
import com.dspro.android.ai.InlineBusParser
import com.dspro.android.ui.PaperTokens
import com.dspro.android.ui.chaos.insertCalendarEvent

internal data class PaperInlineAction(val offset: Int, val label: String, val click: () -> Unit)

internal data class PaperSuggestion(val snapshot: TextFieldValue, val text: String, val ink: Color)

internal fun NoteDocument.insertAt(offset: Int, addition: String) {
    val current = value
    if (current.composition != null || offset !in 0..current.text.length) return
    edit(TextFieldValue(current.text.replaceRange(offset, offset, addition), TextRange(offset + addition.length)))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DerivedPaperSheet(
    derived: ChaosDerived?,
    loading: Boolean,
    changed: Boolean,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onOptions: () -> Unit,
    onReplace: (String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(onDismissRequest = onDismiss, shape = PaperTokens.SheetShape, containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.52f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row {
                Text("AI 视图", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (enabled) TextButton(onClick = onRefresh, enabled = !loading) { Text(if (derived == null) "生成" else "重新生成") }
                else TextButton(onClick = onOptions) { Text("主脑连接设置") }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (derived == null) {
                Text(if (enabled) "暂无派生内容" else "开启此连接的后台处理权限后可生成派生内容。")
            } else {
                if (changed) Text("正文已更新，当前显示上次结果", style = MaterialTheme.typography.labelMedium)
                Text("精简摘要", style = MaterialTheme.typography.titleSmall)
                val summary = derived.summary.ifBlank { derived.send }
                Text(summary.ifBlank { "暂无摘要" })
                Row {
                    TextButton(enabled = summary.isNotBlank(), onClick = { clipboard.setText(AnnotatedString(summary)) }) { Text("复制") }
                    TextButton(enabled = !changed && summary.isNotBlank(), onClick = { onReplace(summary) }) { Text("替换原文") }
                }
                Text("待办事项", style = MaterialTheme.typography.titleSmall)
                if (derived.todos.isEmpty()) Text("暂无事项")
                derived.todos.forEach { task ->
                    val start = remember(task) { InlineBusParser.calendarTime(task) }
                    Row {
                        Text(task, Modifier.weight(1f).padding(top = 10.dp))
                        if (start != null) TextButton(onClick = { insertCalendarEvent(context, task, start) }) { Text("+ 日历") }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
