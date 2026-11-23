package com.dspro.android.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dspro.android.media.DistillForegroundService
import com.dspro.android.media.asr.AsrModelImport
import com.dspro.android.media.asr.AsrDurationEmaStore
import com.dspro.android.media.asr.AsrDurationEstimator
import com.dspro.android.media.asr.AsrModelManager
import com.dspro.android.media.asr.AsrModelState
import com.dspro.android.media.asr.CloudAsrPreset
import com.dspro.android.media.formatModelMb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AsrModelSettingsCard(models: AsrModelManager, emaStore: AsrDurationEmaStore? = null) {
    val state by models.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val ema = emaStore ?: remember { AsrDurationEmaStore(context) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val actions = ButtonDefaults.textButtonColors(contentColor = colors.paperAccentText)
    var pickerError by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val resolver = context.contentResolver
            val files = withContext(Dispatchers.IO) { runCatching { uris.map { modelImport(resolver, it) } }.getOrNull() }
            if (files == null) pickerError = "无法读取所选模型文件"
            else models.importFiles(files)
        }
    }

    fun download() {
        pickerError = null
        if (!DistillForegroundService.downloadModels(context)) models.reportStartFailure()
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("离线语音转写模型", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Text(
                AsrDurationEstimator.settingsHint(
                    CloudAsrPreset.SILICONFLOW,
                    "sensevoice-local",
                    ema.load(AsrDurationEstimator.storageKey(CloudAsrPreset.SILICONFLOW, "sensevoice-local", localOffline = true)),
                    localOffline = true,
                ),
                color = colors.paperSecondaryText,
                style = MaterialTheme.typography.bodySmall,
            )
            when (val value = state) {
                AsrModelState.NotInstalled -> {
                    Text("未安装 · SenseVoice Small INT8 + Silero VAD", color = colors.paperSecondaryText)
                    TextButton(onClick = ::download, colors = actions) { Text("下载模型") }
                }
                is AsrModelState.Downloading -> {
                    Text(
                        com.dspro.android.media.asr.AsrProgressFormatter.formatModelDownloadLabel(value.bytes, value.total),
                        color = colors.paperSecondaryText,
                    )
                    LinearProgressIndicator(
                        progress = { (value.bytes.toDouble() / value.total.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.paperAccentText,
                        trackColor = colors.surfaceVariant,
                    )
                    TextButton(onClick = { DistillForegroundService.cancelModelDownload(context) }, colors = actions) { Text("取消") }
                }
                AsrModelState.Importing -> Text("正在导入和校验模型文件…", color = colors.paperSecondaryText)
                is AsrModelState.Ready -> {
                    Text("已就绪 · 占用 ${formatModelMb(value.bytes)}", color = colors.paperSecondaryText)
                    TextButton(onClick = {
                        pickerError = null
                        scope.launch { models.delete() }
                    }, colors = actions) { Text("删除释放空间") }
                }
                is AsrModelState.Failed -> {
                    Text("模型安装失败 · ${value.reason}", color = colors.error)
                    TextButton(onClick = ::download, colors = actions) { Text("断点重试") }
                }
            }
            pickerError?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
            if (state !is AsrModelState.Downloading && state != AsrModelState.Importing) {
                TextButton(onClick = {
                    pickerError = null
                    runCatching { picker.launch(arrayOf("*/*")) }.onFailure { pickerError = "无法打开文件选择器" }
                }, colors = actions) { Text("从本地导入模型文件") }
            }
        }
    }
}

private fun modelImport(resolver: ContentResolver, uri: Uri): AsrModelImport {
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
    return AsrModelImport(requireNotNull(name)) { requireNotNull(resolver.openInputStream(uri)) }
}
