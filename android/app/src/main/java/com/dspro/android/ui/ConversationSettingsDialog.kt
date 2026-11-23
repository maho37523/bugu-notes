package com.dspro.android.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dspro.android.background.AppNotifications
import com.dspro.android.data.ConversationSettings

@Composable
internal fun ConversationSettingsDialog(
    current: ConversationSettings,
    temperatureSupported: Boolean,
    noteTitles: List<String>,
    hasQuote: Boolean,
    hasAttachment: Boolean,
    hasKnowledge: Boolean,
    includeKnowledge: Boolean,
    onNotes: () -> Unit,
    onSave: (ConversationSettings, Boolean, Boolean, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var history by remember { mutableStateOf(current.includeHistory) }
    var instructions by remember { mutableStateOf(current.instructions) }
    var temperature by remember { mutableStateOf(current.temperature?.toString().orEmpty()) }
    var knowledge by remember { mutableStateOf(includeKnowledge) }
    var quote by remember { mutableStateOf(hasQuote) }
    var attachment by remember { mutableStateOf(hasAttachment) }
    val value = temperature.toDoubleOrNull()
    val valid = !temperatureSupported || temperature.isBlank() || value != null && value.isFinite() && value in 0.0..2.0
    val context = LocalContext.current
    var notifications by remember { mutableStateOf(AppNotifications.enabled(context, AppNotifications.COMPLETED)) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifications = AppNotifications.enabled(context, AppNotifications.COMPLETED)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("当前对话设置") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(history, { history = it })
                    Text("发送对话历史", Modifier.padding(start = 8.dp))
                }
                Text("关闭后保留原消息；记忆仍按当前范围设置发送。")
                OutlinedTextField(instructions, { instructions = it.take(4000) }, label = { Text("会话补充指令") },
                    supportingText = { Text("与项目指令冲突时，项目指令优先。") }, minLines = 2)
                if (temperatureSupported) OutlinedTextField(temperature, { temperature = it.take(8) },
                    label = { Text("temperature（0–2，留空用默认）") }, singleLine = true, isError = !valid)
                else if (current.temperature != null) Text("已保存的 temperature 会在支持它的连接和模型中使用。")
                Text("本次引用")
                Text(noteTitles.joinToString("、").ifBlank { "尚未选择笔记" })
                TextButton(onClick = onNotes) { Text("管理引用笔记") }
                if (hasKnowledge) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(knowledge, { knowledge = it })
                    Text("本次包含项目知识库")
                }
                if (hasQuote) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(quote, { quote = it })
                    Text("本次包含引用片段")
                }
                if (hasAttachment) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(attachment, { attachment = it })
                    Text("本次包含附件")
                }
                if (Build.VERSION.SDK_INT >= 33 && !notifications) {
                    TextButton(onClick = { request.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("启用回答完成通知") }
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = {
            onSave(ConversationSettings(history, instructions.trim(), if (temperatureSupported) value else current.temperature), knowledge, quote, attachment)
        }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
