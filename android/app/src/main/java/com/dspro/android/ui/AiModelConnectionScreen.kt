package com.dspro.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dspro.android.data.*
import com.dspro.android.data.chatgpt.ChatGptAccounts
import com.dspro.android.AppContainer
import kotlinx.coroutines.launch

@Composable
fun AiModelConnectionScreen(
    appContainer: AppContainer,
    configStore: ApiConfigStore,
    chatGptAccounts: ChatGptAccounts,
    clientFactory: (ApiConfig) -> ChatClient,
    onSaved: () -> Unit,
    onBack: () -> Unit,
    onMenu: (() -> Unit)? = null,
    expandAsrPanel: Boolean = false,
) {
    val chatState by chatGptAccounts.state.collectAsState()
    var connections by remember(chatState) { mutableStateOf(appContainer.unifiedConnections()) }
    var slots by remember(connections) { mutableStateOf(appContainer.slotAssignments()) }
    var editor by remember { mutableStateOf<UnifiedAiConnection?>(null) }
    var slotPicker by remember { mutableStateOf<AiCapabilitySlot?>(null) }
    var showAsr by remember(expandAsrPanel) { mutableStateOf(expandAsrPanel) }
    val scope = rememberCoroutineScope()
    val c = Dsh.colors
    LaunchedEffect(chatState) {
        connections = appContainer.unifiedConnections()
        slots = appContainer.slotAssignments()
    }

    editor?.let { target ->
        val cfg = when (target.kind) {
            AiConnectionKind.ChatGptSubscription -> appContainer.loadConfig("chatgpt").copy(chatGptAccountId = target.accountId)
            else -> appContainer.loadConfig(target.provider)
        }
        ApiSettingsScreen(
            config = cfg,
            clientFactory = clientFactory,
            chatGptAccounts = chatGptAccounts,
            onSave = { saved ->
                if (configStore.save(saved)) {
                    connections = appContainer.unifiedConnections()
                    slots = appContainer.slotAssignments()
                    editor = null
                    onSaved()
                }
            },
            onClear = {
                configStore.clear(target.provider)
                connections = appContainer.unifiedConnections()
                slots = appContainer.slotAssignments()
                editor = null
            },
            onBack = { editor = null },
            onProviderChange = { appContainer.loadConfig(it) },
            onMenu = null,
        )
        return
    }

    ConnectionPage(onBack, onMenu, title = "AI 模型与连接") {
        AiSectionLabel("能力分工")
        CompactPaperGroup {
            slots.forEachIndexed { index, slot ->
                CompactSlotRow(slot, onClick = {
                    when (slot.slot) {
                        AiCapabilitySlot.Asr -> showAsr = !showAsr
                        else -> slotPicker = slot.slot
                    }
                })
                if (index < slots.lastIndex) HorizontalDivider(color = c.hairline, thickness = 0.5.dp)
            }
        }
        if (showAsr) {
            Spacer(Modifier.height(10.dp))
            AsrSettingsPanel(configStore, appContainer.cloudAsr, appContainer.asrModels)
        }
        Spacer(Modifier.height(14.dp))
        AiSectionLabel("连接与账号")
        CompactPaperGroup {
            connections.forEachIndexed { index, conn ->
                CompactConnectionRow(conn, onClick = { editor = conn })
                if (index < connections.lastIndex) HorizontalDivider(color = c.hairline, thickness = 0.5.dp)
            }
        }
        TextButton(onClick = {
            editor = connections.firstOrNull { it.provider == "deepseek" && it.kind == AiConnectionKind.ApiKey }
                ?: UnifiedAiConnection(
                    "api:custom",
                    "自定义 API",
                    AiConnectionKind.ApiKey,
                    "custom",
                    status = AiConnectionStatus.NotConfigured,
                )
        }) {
            Text("添加连接", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(16.dp))
    }

    slotPicker?.let { targetSlot ->
        SlotBindingSheet(
            slot = targetSlot,
            connections = connections.filter {
                it.status == AiConnectionStatus.Ready || it.kind == AiConnectionKind.ApiKey
            },
            onDismiss = { slotPicker = null },
            onApply = { conn, model ->
                scope.launch {
                    val ok = when (targetSlot) {
                        AiCapabilitySlot.Primary -> configStore.bindPrimarySlot(
                            conn.provider,
                            model,
                            conn.accountId,
                        )
                        AiCapabilitySlot.Fast -> configStore.bindFastSlot(conn.provider, model, conn.accountId)
                        AiCapabilitySlot.Asr -> false
                    }
                    if (ok) {
                        connections = appContainer.unifiedConnections()
                        slots = appContainer.slotAssignments()
                        slotPicker = null
                        onSaved()
                    }
                }
            },
            composer = { appContainer.composerForConnection(it) },
        )
    }
}

@Composable
private fun CompactPaperGroup(content: @Composable ColumnScope.() -> Unit) {
    val c = Dsh.colors
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.5.dp, c.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
private fun CompactSlotRow(slot: SlotAssignment, onClick: () -> Unit) {
    val c = Dsh.colors
    val scheme = MaterialTheme.colorScheme
    val statusColor = when (slot.status) {
        AiConnectionStatus.Ready -> c.primary
        AiConnectionStatus.AuthExpired -> scheme.error
        AiConnectionStatus.NotConfigured -> c.subtle
    }
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(slot.slot.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${slot.connection?.displayName ?: "未绑定"} · ${slot.modelLabel.ifBlank { "—" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.muted,
                )
                if (slot.hint.isNotBlank()) {
                    Text(slot.hint, style = MaterialTheme.typography.labelSmall, color = c.subtle)
                }
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = c.subtle, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun CompactConnectionRow(conn: UnifiedAiConnection, onClick: () -> Unit) {
    val c = Dsh.colors
    val scheme = MaterialTheme.colorScheme
    val statusColor = when (conn.status) {
        AiConnectionStatus.Ready -> c.primary
        AiConnectionStatus.AuthExpired -> scheme.error
        AiConnectionStatus.NotConfigured -> c.subtle
    }
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(conn.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                    Surface(color = c.accentSoft, shape = MaterialTheme.shapes.extraSmall) {
                        Text(
                            conn.authBadge,
                            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = c.muted,
                        )
                    }
                }
                val statusText = when (conn.status) {
                    AiConnectionStatus.Ready -> "已就绪"
                    AiConnectionStatus.AuthExpired -> conn.statusDetail.ifBlank { "登录已过期，点击重登" }
                    AiConnectionStatus.NotConfigured -> conn.statusDetail.ifBlank { "未配置" }
                }
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (conn.status == AiConnectionStatus.AuthExpired) scheme.error else c.muted,
                )
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = c.subtle, modifier = Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SlotBindingSheet(
    slot: AiCapabilitySlot,
    connections: List<UnifiedAiConnection>,
    onDismiss: () -> Unit,
    onApply: (UnifiedAiConnection, String) -> Unit,
    composer: (UnifiedAiConnection) -> ComposerConnection?,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, shape = PaperTokens.SheetShape) {
        Text(
            "${slot.title} · 选择连接与模型",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            connections.forEach { conn ->
                val models = composer(conn)?.models.orEmpty()
                if (models.isEmpty() && conn.status != AiConnectionStatus.Ready) return@forEach
                Text(conn.displayName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                models.forEach { model ->
                    Surface(
                        onClick = { onApply(conn, model.id) },
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        ListItem(headlineContent = { Text(model.label) })
                    }
                }
            }
        }
    }
}

@Composable
private fun AiSectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = Dsh.colors.subtle,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}