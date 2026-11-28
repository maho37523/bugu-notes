package com.dspro.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.dspro.android.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Contains display metadata only. Credentials stay in the existing config/account stores. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatModelPicker(
    sections: UnifiedPickerSections,
    currentProvider: String,
    currentAccountId: String = "",
    currentModel: String,
    onDismiss: () -> Unit,
    onConfigure: () -> Unit,
    onRefreshModels: suspend (String, String) -> UnifiedPickerSections,
    onApply: (String, String, ThinkingEffort, Int?, String) -> Unit,
) {
    var groups by remember { mutableStateOf(sections.available + sections.unavailable) }
    var refreshing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun groupFor(provider: String, account: String) = groups.find {
        it.provider == provider && (provider != "chatgpt" || it.accountId == account)
    }
    var active by remember {
        mutableStateOf(
            groupFor(currentProvider, currentAccountId) ?: sections.available.firstOrNull(),
        )
    }
    val model = active?.currentModel?.takeIf { it.isNotBlank() } ?: currentModel
    val selected = active?.models?.find { it.id == model } ?: active?.models?.find { it.id == currentModel }
    var effort by remember(active, model, selected) { mutableStateOf(selected?.effort ?: ThinkingEffort.Auto) }
    var budgetEnabled by remember(active, model, selected) { mutableStateOf(selected?.thinkingBudget != null) }
    var budget by remember(active, model, selected) { mutableStateOf(selected?.thinkingBudget?.toString() ?: "1024") }
    val provider = active?.provider.orEmpty()
    val accountId = active?.accountId.orEmpty()
    val budgetSupported = supportsThinkingBudget(provider, model)
    val validBudget = !budgetSupported || !budgetEnabled || effort == ThinkingEffort.None || budget.toIntOrNull()?.let { it in 1024..4095 } == true
    var manual by remember(provider) { mutableStateOf(false) }
    var manualModel by remember(provider) { mutableStateOf("") }
    var showThinking by remember(provider) { mutableStateOf(false) }
    val levels = selected?.supportedEfforts ?: supportedThinkingEfforts(provider, model)
    val validModel = validModelId(model) && (provider !in setOf("chatgpt", "moonshot-cn") || selected != null)
    val validManual = validModelId(manualModel)
    val expired = active?.connection?.status == AiConnectionStatus.AuthExpired
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = PaperTokens.SheetShape,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Text("选择模型", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).imePadding().navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    groups.forEach { item ->
                        val conn = item.connection
                        val dot = when (conn.status) {
                            AiConnectionStatus.Ready -> Dsh.colors.primary
                            AiConnectionStatus.AuthExpired -> MaterialTheme.colorScheme.error
                            AiConnectionStatus.NotConfigured -> Dsh.colors.subtle
                        }
                        FilterChip(
                            selected = active?.connection?.id == conn.id,
                            onClick = {
                                active = item
                                status = ""
                            },
                            enabled = !refreshing,
                            label = {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
                                    Text(conn.displayName)
                                    Text(conn.authBadge, style = MaterialTheme.typography.labelSmall)
                                }
                            },
                        )
                    }
                }
                if (groups.isEmpty()) Text("请先配置一个模型连接")
                if (expired) {
                    Text(
                        active?.connection?.statusDetail?.ifBlank { "登录已过期" } ?: "登录已过期",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = onConfigure) { Text("前往重登") }
                }
            }
            if (!expired) {
                items(active?.models.orEmpty(), key = { it.id }) { item ->
                    val activeSelection = provider == currentProvider &&
                        (provider != "chatgpt" || accountId == currentAccountId) && item.id == currentModel
                    Surface(
                        onClick = { onApply(provider, item.id, item.effort, item.thinkingBudget, accountId) },
                        enabled = !refreshing && validModelId(item.id),
                        color = if (activeSelection) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        ListItem(
                            headlineContent = { Text(item.label) },
                            trailingContent = if (activeSelection) ({ Icon(Icons.Outlined.Check, "当前模型") }) else null,
                            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        )
                    }
                }
            }
            item {
                if (active != null && !expired) {
                    TextButton(onClick = {
                        scope.launch {
                            refreshing = true; status = ""
                            try {
                                val next = onRefreshModels(provider, accountId)
                                groups = next.available + next.unavailable
                                active = groupFor(provider, accountId) ?: next.available.firstOrNull()
                                status = if (active?.models.isNullOrEmpty()) "此账号目录没有可用候选模型" else "模型列表已刷新"
                            } catch (e: CancellationException) { throw e }
                            catch (error: Exception) {
                                status = (error.message ?: "刷新未完成，请检查连接或重新登录") +
                                    if (provider == "moonshot-cn") "，保留上次可用目录" else ""
                            } finally { refreshing = false }
                        }
                    }, enabled = !refreshing) { Text(if (refreshing) "正在刷新模型…" else "刷新可用模型") }
                    if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                }
                if (active != null && !expired && provider !in setOf("chatgpt", "moonshot-cn")) {
                    TextButton(onClick = { manual = !manual }) { Text(if (manual) "收起模型 ID" else "输入其他模型 ID") }
                    if (manual) {
                        OutlinedTextField(
                            value = manualModel, onValueChange = { if (it.length <= 200) manualModel = it },
                            label = { Text("模型 ID") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            onClick = { onApply(provider, manualModel, ThinkingEffort.Auto, null, accountId) },
                            enabled = !refreshing && validManual,
                        ) { Text("添加并切换") }
                    }
                }
                if (provider == currentProvider && (provider != "chatgpt" || accountId == currentAccountId) && validModel && !expired) {
                    TextButton(onClick = { showThinking = !showThinking }) {
                        Text(if (showThinking) "收起思考设置" else "当前模型的思考设置")
                    }
                }
            }
            if (provider == currentProvider && (provider != "chatgpt" || accountId == currentAccountId) && validModel && showThinking && !expired) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("思考设置 · ${effort.label}")
                    FilterChip(effort == ThinkingEffort.Auto && !budgetEnabled, { effort = ThinkingEffort.Auto; budgetEnabled = false }, label = { Text("模型默认") })
                    if (ThinkingEffort.None in levels) {
                        if (effort == ThinkingEffort.Auto && !budgetEnabled) {
                            TextButton(onClick = { effort = ThinkingEffort.None }) { Text("自定义思考开关") }
                        } else Row {
                            Text(if (provider == "anthropic" && model == "claude-sonnet-5-5") "启用前置思考" else "启用思考", modifier = Modifier.weight(1f))
                            Switch(effort != ThinkingEffort.None, { enabled ->
                                effort = if (enabled) levels.firstOrNull { it !in setOf(ThinkingEffort.Auto, ThinkingEffort.None) } ?: ThinkingEffort.Auto else ThinkingEffort.None
                                if (budgetSupported) budgetEnabled = enabled
                            })
                        }
                    }
                    val grades = levels.filter { it !in setOf(ThinkingEffort.Auto, ThinkingEffort.None) }
                    if (grades.isNotEmpty() && effort != ThinkingEffort.None) {
                        if (grades.size > 1) {
                            Slider(value = grades.indexOf(effort).coerceAtLeast(0).toFloat(),
                                enabled = effort != ThinkingEffort.Auto,
                                onValueChange = { effort = grades[it.roundToInt().coerceIn(grades.indices)] },
                                valueRange = 0f..grades.lastIndex.toFloat(), steps = (grades.size - 2).coerceAtLeast(0))
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            grades.forEach { level -> FilterChip(effort == level, { effort = level }, label = { Text(level.label) }) }
                        }
                        Text("档位直接对应：${grades.joinToString(" / ") { it.apiValue }}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (levels.size == 1) Text("此模型未声明可调强度，将使用模型默认设置。", style = MaterialTheme.typography.bodySmall)
                    if (budgetSupported && effort != ThinkingEffort.None) {
                        Row {
                            Checkbox(budgetEnabled, { budgetEnabled = it })
                            Text("设置思考 token 预算")
                        }
                        if (budgetEnabled) OutlinedTextField(budget, { budget = it.filter(Char::isDigit).take(6) }, label = { Text("1024–4095 token") },
                            supportingText = { Text("本应用总输出上限4096 token；预算需小于上限。这是token数，不是强度百分比。") }, isError = !validBudget)
                    }
                    TextButton(
                        enabled = !refreshing && validBudget,
                        onClick = {
                            val amount = if (budgetSupported && budgetEnabled && effort != ThinkingEffort.None) budget.toIntOrNull() else null
                            onApply(provider, model, effort, amount, accountId)
                        },
                    ) { Text("保存思考设置") }
                }
            }
            item { TextButton(onClick = onConfigure) { Text("管理连接") } }
        }
    }
}

private fun validModelId(value: String): Boolean =
    value.isNotBlank() && value.length <= 200 && value.none { it.isWhitespace() || it.isISOControl() }