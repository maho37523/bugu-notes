package com.dspro.android.ui

import com.dspro.android.ui.settings.PlatformPassportDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.ChatTurn
import com.dspro.android.data.ChatClient
import com.dspro.android.data.chatgpt.ChatGptAccounts
import com.dspro.android.data.StreamEvent
import com.dspro.android.data.normalizedDestination
import com.dspro.android.data.requestDestinationError
import com.dspro.android.data.loadApiModelCatalog
import com.dspro.android.data.ApiCatalogModel
import com.dspro.android.data.MOONSHOT_CN_BASE
import com.dspro.android.data.ApiProviderPreset
import com.dspro.android.data.UnifiedAiConnectionUiPolicy
import com.dspro.android.data.apiProviderPresets
import com.dspro.android.data.requestConfigError
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiSettingsScreen(
    config: ApiConfig,
    clientFactory: (ApiConfig) -> ChatClient,
    chatGptAccounts: ChatGptAccounts,
    onSave: (ApiConfig) -> Unit,
    onClear: (String) -> Unit,
    onBack: () -> Unit,
    onProviderChange: (String) -> ApiConfig,
    onMenu: (() -> Unit)? = null,
) {
    val c = Dsh.colors
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var apiKey by remember(config.apiKey) { mutableStateOf(config.apiKey) }
    var baseUrl by remember(config.baseUrl) { mutableStateOf(config.baseUrl) }
    var model by remember(config.model) { mutableStateOf(config.model) }
    var fastModel by remember(config.provider, config.fastModel) { mutableStateOf(config.fastModel) }
    var backgroundAi by remember(config.provider, config.backgroundAiEnabled) { mutableStateOf(config.backgroundAiEnabled) }
    var deepMedia by remember(config.provider, config.deepMediaEnabled) { mutableStateOf(config.deepMediaEnabled) }
    var workspaceId by remember(config.workspaceId) { mutableStateOf(config.workspaceId) }
    var provider by remember(config.provider) { mutableStateOf(config.provider) }
    var storageAvailable by remember(config.secureStorageAvailable) { mutableStateOf(config.secureStorageAvailable) }
    var trustDestination by remember(config.trustedBaseUrl) { mutableStateOf(config.hasTrustedDestination()) }
    var webSearch by remember(config.webSearchEnabled) { mutableStateOf(config.webSearchEnabled) }
    var showKey by remember { mutableStateOf(false) }
    var showPassport by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testJob by remember { mutableStateOf<Job?>(null) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var catalog by remember(provider, apiKey, baseUrl, workspaceId) { mutableStateOf<List<ApiCatalogModel>>(emptyList()) }
    var catalogStatus by remember(provider, apiKey, baseUrl, workspaceId) { mutableStateOf("") }
    var showCatalog by remember(provider, apiKey, baseUrl, workspaceId) { mutableStateOf(false) }
    var loadingCatalog by remember(provider, apiKey, baseUrl, workspaceId) { mutableStateOf(false) }
    var catalogJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(provider, apiKey, baseUrl, workspaceId, trustDestination) {
        catalogJob?.cancel()
    }
    val moonshotModelVerified = provider != "moonshot-cn" || catalog.any { it.id == model } ||
        remember(provider, apiKey, model) { onProviderChange(provider) }.let { stored ->
            stored.provider == "moonshot-cn" && stored.isConfigured && stored.apiKey == apiKey.trim() && stored.model == model
        }

    fun selectProvider(id: String, preset: ApiProviderPreset? = null) {
        testJob?.cancel()
        testing = false
        testResult = null
        catalogJob?.cancel()
        showKey = false
        val selected = onProviderChange(id)
        val destination = preset?.baseUrl ?: selected.baseUrl
        val reuseCredentials = preset == null || id == "custom" ||
            normalizedDestination(selected.apiBase, id == "ollama") == normalizedDestination(destination, id == "ollama")
        provider = id
        apiKey = selected.apiKey.takeIf { reuseCredentials }.orEmpty()
        baseUrl = if (id == "custom") selected.baseUrl else destination
        model = if (id == "custom") selected.model else preset?.model ?: selected.model
        fastModel = selected.fastModel
        backgroundAi = selected.backgroundAiEnabled && selected.baseUrl == baseUrl
        deepMedia = selected.deepMediaEnabled && backgroundAi && reuseCredentials
        workspaceId = selected.workspaceId.takeIf { reuseCredentials }.orEmpty()
        webSearch = selected.webSearchEnabled
        storageAvailable = selected.secureStorageAvailable
        trustDestination = selected.hasTrustedDestination() && selected.baseUrl == baseUrl
    }

    fun draft() = ApiConfig(
        apiKey = apiKey.trim(),
        baseUrl = if (provider == "moonshot-cn") MOONSHOT_CN_BASE else baseUrl.trim(),
        model = model.trim(),
        fastModel = fastModel.trim(),
        backgroundAiEnabled = backgroundAi,
        deepMediaEnabled = backgroundAi && deepMedia,
        effort = config.effort,
        provider = provider,
        webSearchEnabled = webSearch,
        workspaceId = workspaceId.trim(),
        secureStorageAvailable = storageAvailable,
        trustedBaseUrl = if (trustDestination) baseUrl.trim() else "",
    )

    fun test() {
        val cfg = draft()
        if (!cfg.secureStorageAvailable || !onProviderChange(cfg.provider).secureStorageAvailable) {
            testResult = false to "安全存储不可用，请检查设备后重新配置"
            return
        }
        requestConfigError(cfg)?.let {
            testResult = false to it
            return
        }
        if (!moonshotModelVerified) { testResult = false to "请先读取 Kimi 账号目录并选择模型"; return }
        testing = true
        testResult = null
        testJob = scope.launch {
            testResult = try {
                withTimeout(25_000) {
                    var terminal: Pair<Boolean, String>? = null
                    var sawText = false
                    clientFactory(cfg).stream(listOf(ChatTurn("user", "只回复 ok"))).collect { event ->
                        when (event) {
                            is StreamEvent.Content -> if (event.text.isNotBlank()) sawText = true
                            is StreamEvent.Failure -> if (terminal == null) terminal = false to event.message
                            StreamEvent.Done -> if (terminal == null) terminal = if (sawText) true to "连接成功，模型可用" else false to "服务未返回正文"
                            else -> Unit
                        }
                    }
                    terminal ?: (false to "连接未完整结束")
                }
            } catch (e: TimeoutCancellationException) {
                false to "连接超时"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false to "连接失败或超时"
            } finally {
                testing = false
            }
        }
    }

    fun fetchModels() {
        val request = draft()
        loadingCatalog = true
        catalogStatus = ""
        catalogJob = scope.launch {
            try {
                val found = loadApiModelCatalog(request)
                catalog = found
                if (found.isEmpty()) catalogStatus = "此账号目录没有候选模型"
                else showCatalog = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                catalogStatus = when (error) {
                    is IllegalArgumentException, is IllegalStateException -> error.message ?: "模型目录读取失败"
                    else -> "模型目录读取失败，请检查网络或服务商配置"
                }
            } finally {
                loadingCatalog = false
            }
        }
    }

    ConnectionPage(onBack, onMenu) {
                Text(
                    if (provider == "chatgpt") "连接设置 · ChatGPT 订阅" else "连接设置 · API Key",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                if (provider != "chatgpt") {
                    Text(
                        "各服务商的 Key 分开保存在本机。连接测试会发送一条固定短消息，并可能产生 API 费用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.muted,
                    )
                }
                if (!storageAvailable) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "安全存储不可用，无法读取、保存或发送凭据；请检查设备后重新配置。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.height(14.dp))

                ApiSection("厂商预设")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    apiProviderPresets.forEach { preset ->
                        FilterChip(
                            selected = provider == preset.id,
                            onClick = { selectProvider(preset.id, preset) },
                            label = { Text(preset.label, style = MaterialTheme.typography.labelMedium) },
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = provider == preset.id,
                                borderColor = c.hairline,
                                selectedBorderColor = c.accent,
                            ),
                        )
                    }
                    FilterChip(
                        selected = provider == "chatgpt",
                        onClick = { selectProvider("chatgpt") },
                        label = { Text(UnifiedAiConnectionUiPolicy.CHATGPT_SUBSCRIPTION_LABEL, style = MaterialTheme.typography.labelMedium) },
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = provider == "chatgpt",
                            borderColor = c.hairline,
                            selectedBorderColor = c.accent,
                        ),
                    )
                }
                if (provider == "chatgpt") {
                    Spacer(Modifier.height(12.dp))
                    ChatGptSubscriptionPanel(
                        accounts = chatGptAccounts,
                        current = draft(),
                        onUse = onSave,
                        onPassport = { showPassport = true },
                    )
                    Spacer(Modifier.height(24.dp))
                    return@ConnectionPage
                }
                Text("协议 · ${draft().protocol.label}", color = c.muted, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = c.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, c.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Key, null, Modifier.size(17.dp), tint = c.muted)
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (provider == "ollama") "API Key（可选）" else "API Key", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                Text("sk-… · 仅保存在本机加密存储", color = c.subtle, fontSize = 9.5.sp)
                            }
                            if (provider == config.provider && draft().apiKey == config.apiKey && config.isConfigured) {
                                Text("已配置", color = c.accent, fontSize = 9.5.sp)
                            }
                        }
                        Spacer(Modifier.height(9.dp))
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it; deepMedia = false },
                            placeholder = { Text("sk-...", fontSize = 12.sp, color = c.subtle) },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(onClick = { showKey = !showKey }, modifier = Modifier.size(34.dp)) {
                                    Icon(
                                        if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        "显示或隐藏 Key",
                                        Modifier.size(17.dp),
                                        tint = c.subtle,
                                    )
                                }
                            },
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Link, null, Modifier.size(17.dp), tint = c.muted)
                            Spacer(Modifier.width(9.dp))
                            Text("Base URL", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp)
                        }
                        Spacer(Modifier.height(7.dp))
                        OutlinedTextField(
                            value = if (provider == "moonshot-cn") MOONSHOT_CN_BASE else baseUrl,
                            readOnly = provider == "moonshot-cn",
                            onValueChange = { backgroundAi = false; deepMedia = false; baseUrl = it; trustDestination = false },
                            singleLine = true,
                            placeholder = { Text("https://api.deepseek.com", fontSize = 12.sp, color = c.subtle) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(when (provider) {
                            "moonshot-cn" -> "中国站按量 Key 只发送到此官方地址。"
                            "ollama" -> "默认地址连接此 Android 设备上的 Ollama。其他设备请填写 HTTPS 地址。"
                            else -> "请求内容和 Key 会发送到此地址；非官方地址需要确认。"
                        }, color = c.subtle, fontSize = 9.5.sp)
                        if (requestDestinationError(draft()) != null || trustDestination) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = trustDestination, onCheckedChange = { trustDestination = it })
                                Text("我确认将此连接的 Key 和对话发送到该地址", color = c.muted, fontSize = 11.sp)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                if (provider == "anthropic") {
                    OutlinedTextField(workspaceId, { workspaceId = it; deepMedia = false }, label = { Text("Workspace ID（按需填写）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                }
                if (provider == "deepseek") {
                    Surface(color = c.surface, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, c.hairline)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("联网搜索", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                                Text("调用 DeepSeek Search API，可能产生额外费用", color = c.subtle, fontSize = 9.5.sp)
                            }
                            Switch(checked = webSearch, onCheckedChange = { webSearch = it })
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
                ApiSection("模型")
                Surface(
                    color = c.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, c.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        if (provider == "deepseek") ModelChoice(
                            title = "DeepSeek-V4.1-Flash",
                            subtitle = "快，支持视觉；适合日常对话",
                            selected = model == "deepseek-flash",
                            onClick = { model = "deepseek-flash" },
                        )
                        Spacer(Modifier.height(6.dp))
                        if (provider == "deepseek") ModelChoice(
                            title = "DeepSeek-V4-Pro",
                            subtitle = "更强推理，响应更慢，不支持视觉",
                            selected = model == "deepseek-v4-pro",
                            onClick = { model = "deepseek-v4-pro" },
                        )
                        val connection = draft()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = model,
                                onValueChange = { model = it },
                                readOnly = provider == "moonshot-cn",
                                label = { Text("模型 ID") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                enabled = storageAvailable && connection.hasCredentials &&
                                    requestDestinationError(connection) == null && !loadingCatalog,
                                onClick = ::fetchModels,
                            ) { Text(if (loadingCatalog) "拉取中…" else "拉取模型") }
                        }
                        if (catalogStatus.isNotBlank()) Text(catalogStatus, color = c.muted)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = fastModel,
                            onValueChange = { fastModel = it.take(200) },
                            label = { Text("快脑模型 ID（摘要等后台任务）") },
                            placeholder = { Text("留空使用主模型") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("允许主脑整理与派生，以及快脑在后台参考同项目笔记生成摘要", Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall)
                            androidx.compose.material3.Switch(backgroundAi, { backgroundAi = it; if (!it) deepMedia = false })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("高清视觉整理：允许向此连接的主脑发送字幕图、人物锚点、全景图和页面原文，可能产生额外费用",
                                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            androidx.compose.material3.Switch(checked = backgroundAi && deepMedia,
                                onCheckedChange = { deepMedia = it }, enabled = backgroundAi)
                        }

                    }
                }

                testResult?.let { (ok, message) ->
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        color = if (ok) c.accentSoft else scheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                null,
                                Modifier.size(16.dp),
                                tint = if (ok) c.primary else scheme.onErrorContainer,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(message, color = if (ok) c.onSurface else scheme.onErrorContainer, fontSize = 10.5.sp)
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSave(draft()) },
                        enabled = requestConfigError(draft()) == null && moonshotModelVerified && !loadingCatalog,
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onPrimary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).height(42.dp),
                    ) {
                        Text("保存配置", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { test() },
                        enabled = !testing,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, c.hairlineStrong),
                        modifier = Modifier.weight(1f).height(42.dp),
                    ) {
                        Text(if (testing) "测试中…" else "测试连接", color = c.muted, fontSize = 12.sp)
                    }
                }
                if ((apiKey.isNotBlank() || provider == "ollama" && config.provider == provider && config.isConfigured) && storageAvailable) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (provider == "ollama") "清除本地连接" else "清除当前 API Key",
                        color = scheme.error,
                        fontSize = 10.5.sp,
                        modifier = Modifier
                            .clickable { testJob?.cancel(); testing = false; onClear(provider); apiKey = ""; deepMedia = false }
                            .padding(vertical = 8.dp),
                    )
                }
                TextButton(onClick = { showPassport = true }) { Text("平台通行证", color = scheme.onSurface) }
                Spacer(Modifier.height(22.dp))
                Text(
                    "提示：API Key 通过 Android Keystore 加密后保存在本机；请求只会发送到你填写的 Base URL。",
                    color = c.subtle,
                    fontSize = 9.5.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(30.dp))
    }
    if (showPassport) PlatformPassportDialog(onDismiss = { showPassport = false })
    if (showCatalog) {
        AlertDialog(
            onDismissRequest = { showCatalog = false },
            title = { Text("选择模型") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(catalog, key = { it.id }) { row ->
                        ModelChoice(title = row.label, subtitle = row.id, selected = model == row.id, onClick = {
                            model = row.id
                            showCatalog = false
                        })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCatalog = false }) { Text("关闭") } },
        )
    }
}

private fun ApiConfig.hasTrustedDestination(): Boolean {
    val ollama = provider == "ollama"
    val destination = normalizedDestination(baseUrl, ollama)
    return destination != null && destination == normalizedDestination(trustedBaseUrl, ollama)
}

@Composable
private fun ApiSection(text: String) {
    Text(
        text.uppercase(),
        color = Dsh.colors.subtle,
        fontSize = 9.sp,
        letterSpacing = 0.7.sp,
        modifier = Modifier.padding(start = 3.dp, bottom = 6.dp),
    )
}

@Composable
private fun ModelChoice(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    val c = Dsh.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = c.muted, fontSize = 9.5.sp)
        }
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.subtle),
        )
    }
}
