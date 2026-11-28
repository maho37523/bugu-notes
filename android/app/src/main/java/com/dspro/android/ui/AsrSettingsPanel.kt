package com.dspro.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.dspro.android.data.ApiConfigStore
import com.dspro.android.media.asr.AsrModelManager
import com.dspro.android.media.asr.CloudAsrConfig
import com.dspro.android.media.asr.AsrDurationEmaStore
import com.dspro.android.media.asr.AsrDurationEstimator
import com.dspro.android.media.asr.CloudAsrEngine
import com.dspro.android.media.asr.CloudAsrPreset
import com.dspro.android.media.asr.cloudAsrError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AsrSettingsPanel(store: ApiConfigStore, cloud: CloudAsrEngine, models: AsrModelManager) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val emaStore = remember { AsrDurationEmaStore(context) }
    val colors = MaterialTheme.colorScheme
    val actions = ButtonDefaults.textButtonColors(contentColor = colors.paperAccentText)
    val choices = FilterChipDefaults.filterChipColors(labelColor = colors.onSurface)
    val fields = OutlinedTextFieldDefaults.colors(
        unfocusedLabelColor = colors.paperSecondaryText,
        focusedLabelColor = colors.paperAccentText,
        cursorColor = colors.paperAccentText,
        selectionColors = TextSelectionColors(colors.paperAccentText, colors.paperAccentText.copy(alpha = 0.23f)),
    )
    var saved by remember { mutableStateOf<CloudAsrConfig?>(null) }
    var draft by remember { mutableStateOf(CloudAsrConfig()) }
    var visible by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(store) {
        draft = withContext(Dispatchers.IO) { store.loadCloudAsr() }
        saved = draft
    }
    val enabled = saved != null && !saving && !testing
    fun edit(next: CloudAsrConfig) {
        draft = next
        feedback = null
    }
    Surface(Modifier.fillMaxWidth(), color = colors.surfaceContainerLow, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("语音转写", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(draft.useCloud, { edit(draft.copy(useCloud = true)) }, { Text("云端极速 API") },
                    enabled = enabled, colors = choices)
                FilterChip(!draft.useCloud, { edit(draft.copy(useCloud = false)) }, { Text("纯本地离线") },
                    enabled = enabled, colors = choices)
            }
            if (draft.useCloud) {
                Text("保存后，待转写音频将发送到所选服务。测试连接只发送 0.5 秒静音。",
                    color = colors.paperSecondaryText, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (preset in CloudAsrPreset.entries.take(2)) {
                        FilterChip(draft.preset == preset, { edit(draft.select(preset)) }, { Text(preset.title) },
                            enabled = enabled, colors = choices)
                    }
                }
                FilterChip(draft.preset == CloudAsrPreset.CUSTOM, { edit(draft.select(CloudAsrPreset.CUSTOM)) },
                    { Text(CloudAsrPreset.CUSTOM.title) }, enabled = enabled, colors = choices)
                OutlinedTextField(draft.baseUrl, {
                    edit(draft.copy(baseUrl = it, apiKey = ""))
                }, label = { Text("Base URL") }, singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), colors = fields)
                OutlinedTextField(draft.apiKey, { edit(draft.copy(apiKey = it)) }, label = { Text("API Key") },
                    singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), colors = fields,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton(onClick = { visible = !visible }, colors = actions) {
                        Text(if (visible) "隐藏" else "显示")
                    } })
                OutlinedTextField(draft.model, { edit(draft.copy(model = it)) }, label = { Text("模型") },
                    singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth(), colors = fields)
                val emaKey = AsrDurationEstimator.storageKey(draft.preset, draft.model)
                Text(
                    AsrDurationEstimator.settingsHint(draft.preset, draft.model, emaStore.load(emaKey)),
                    color = colors.paperSecondaryText,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (draft.preset.models.isNotEmpty()) {
                    TextButton(onClick = { menu = true }, enabled = enabled, colors = actions) { Text("选择预设模型") }
                    DropdownMenu(menu, { menu = false }, modifier = Modifier.widthIn(max = 320.dp)) {
                        draft.preset.models.forEach { model ->
                            DropdownMenuItem(text = { Text(model) }, onClick = {
                                edit(draft.copy(model = model))
                                menu = false
                            })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("云端不可用时自动切换本地离线转写", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                    Switch(draft.fallback, { edit(draft.copy(fallback = it)) }, enabled = enabled)
                }
            } else if (draft.validationError() == null) {
                Text("云端 API Key 已配置，可切换至云端极速 API。", color = colors.paperSecondaryText,
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft.useCloud) {
                    TextButton(enabled = enabled, colors = actions, onClick = {
                        val config = draft.normalized()
                        testing = true
                        feedback = null
                        scope.launch {
                            try {
                                cloud.test(config)
                                feedback = "连接成功，模型可用" to true
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                feedback = cloudAsrError(error) to false
                            } finally {
                                testing = false
                            }
                        }
                    }) { Text(if (testing) "正在测试…" else "测试连接") }
                }
                if (saved != draft || saving) {
                    TextButton(enabled = enabled, colors = actions, onClick = {
                        val config = draft.normalized()
                        val error = config.validationError().takeIf { config.useCloud }
                        if (error != null) {
                            feedback = error to false
                        } else {
                            saving = true
                            scope.launch {
                                try {
                                    val ok = withContext(Dispatchers.IO) { store.saveCloudAsr(config) }
                                    if (ok) {
                                        saved = config
                                        draft = config
                                        visible = false
                                    }
                                    feedback = if (ok) "已保存" to true else "安全存储不可用，设置未保存" to false
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    }) { Text("保存转写设置") }
                }
            }
            feedback?.let { (message, success) ->
                Text(message, color = if (success) colors.paperSecondaryText else colors.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            AsrModelSettingsCard(models, emaStore)
        }
    }
}

private fun CloudAsrConfig.normalized() = copy(baseUrl = baseUrl.trim(), apiKey = apiKey.trim(), model = model.trim())
