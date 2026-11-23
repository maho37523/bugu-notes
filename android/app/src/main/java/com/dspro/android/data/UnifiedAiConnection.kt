package com.dspro.android.data

import com.dspro.android.data.chatgpt.ChatGptAccountSummary
import com.dspro.android.media.asr.CloudAsrConfig
enum class AiConnectionKind { ApiKey, ChatGptSubscription }

enum class AiConnectionStatus { Ready, AuthExpired, NotConfigured }

enum class AiCapabilitySlot(val title: String, val blurb: String) {
    Primary("主脑", "长文整理、深度整理与默认对话"),
    Fast("快脑", "自动标题与 AI 视图摘要"),
    Asr("语音转写", "录音与媒体转写所用模型"),
}

data class UnifiedAiConnection(
    val id: String,
    val displayName: String,
    val kind: AiConnectionKind,
    /** Routing provider id (`deepseek`, `chatgpt`, …). */
    val provider: String,
    val accountId: String = "",
    val status: AiConnectionStatus,
    val statusDetail: String = "",
) {
    val authBadge: String get() = when (kind) {
        AiConnectionKind.ChatGptSubscription -> "订阅"
        AiConnectionKind.ApiKey -> "API"
    }
}

data class SlotAssignment(
    val slot: AiCapabilitySlot,
    val connection: UnifiedAiConnection?,
    val modelId: String,
    val modelLabel: String,
    val status: AiConnectionStatus,
    val hint: String = "",
)

data class UnifiedPickerGroup(
    val connection: UnifiedAiConnection,
    val provider: String,
    val accountId: String,
    val currentModel: String,
    val models: List<ComposerModel>,
)

data class UnifiedPickerSections(
    val available: List<UnifiedPickerGroup>,
    val unavailable: List<UnifiedPickerGroup>,
)

/** Snapshot inputs for pure JVM aggregation and slot routing tests. */
data class AiRegistryInputs(
    val activeProvider: String,
    val loadProvider: (String, String?, String?) -> ApiConfig,
    val loadPrimary: () -> ApiConfig,
    val loadFast: () -> ApiConfig,
    val chatGptAccounts: List<ChatGptAccountSummary>,
    val chatGptSecure: Boolean = true,
    val asr: CloudAsrConfig = CloudAsrConfig(),
    val asrLocalModelReady: Boolean = false,
)

object AiConnectionRegistry {

    fun aggregate(inputs: AiRegistryInputs): List<UnifiedAiConnection> {
        val api = apiProviderPresets.mapNotNull { preset ->
            val cfg = inputs.loadProvider(preset.id, null, null)
            if (!cfg.isConfigured && preset.id != inputs.activeProvider && !cfg.hasCredentials) return@mapNotNull null
            apiConnection(preset.id, preset.label, cfg)
        }
        val subs = inputs.chatGptAccounts.map { subscriptionConnection(it, inputs.chatGptSecure) }
        return (api + subs).distinctBy { it.id }
    }

    fun slotAssignments(inputs: AiRegistryInputs, connections: List<UnifiedAiConnection>): List<SlotAssignment> {
        val primary = inputs.loadPrimary()
        val fast = inputs.loadFast()
        val byId = connections.associateBy { it.id }
        val primaryConn = connectionForConfig(primary, connections)
        val fastConn = connectionForConfig(fast, connections)
        val fastModel = fast.fastModel.takeIf { it.isNotBlank() } ?: fast.model
        val fastLabel = fast.displayModel.takeIf { fastModel == fast.model }
            ?: fastModel.ifBlank { fast.displayModel }
        val fastHint = slowFastHint(fast)
        return listOf(
            SlotAssignment(
                AiCapabilitySlot.Primary,
                primaryConn,
                primary.model,
                primary.displayModel.ifBlank { primary.model },
                primaryConn?.status ?: if (primary.isConfigured) AiConnectionStatus.Ready else AiConnectionStatus.NotConfigured,
            ),
            SlotAssignment(
                AiCapabilitySlot.Fast,
                fastConn,
                fastModel,
                fastLabel.ifBlank { "未指定" },
                fastConn?.status ?: if (fast.isConfigured) AiConnectionStatus.Ready else AiConnectionStatus.NotConfigured,
                hint = fastHint,
            ),
            asrSlot(inputs),
        )
    }

    fun resolveSlot(slot: AiCapabilitySlot, inputs: AiRegistryInputs): ApiConfig = when (slot) {
        AiCapabilitySlot.Primary -> inputs.loadPrimary()
        AiCapabilitySlot.Fast -> inputs.loadFast()
        AiCapabilitySlot.Asr -> inputs.loadPrimary()
    }

    fun buildPickerSections(
        connections: List<UnifiedAiConnection>,
        composer: (UnifiedAiConnection) -> ComposerConnection?,
    ): UnifiedPickerSections {
        val groups = connections.mapNotNull { conn ->
            val models = composer(conn)?.models.orEmpty()
            if (models.isEmpty() && conn.status == AiConnectionStatus.NotConfigured) return@mapNotNull null
            val current = composer(conn)?.model.orEmpty()
            UnifiedPickerGroup(conn, conn.provider, conn.accountId, current, models)
        }
        val (ready, blocked) = groups.partition { it.connection.status == AiConnectionStatus.Ready && it.models.isNotEmpty() }
        return UnifiedPickerSections(ready, blocked)
    }

    internal fun apiConnection(provider: String, label: String, cfg: ApiConfig): UnifiedAiConnection {
        val id = "api:$provider"
        val status = when {
            !cfg.secureStorageAvailable -> AiConnectionStatus.NotConfigured
            cfg.isConfigured -> AiConnectionStatus.Ready
            else -> AiConnectionStatus.NotConfigured
        }
        val detail = when (status) {
            AiConnectionStatus.NotConfigured -> if (!cfg.secureStorageAvailable) "安全存储不可用" else "未填写 API Key"
            else -> ""
        }
        return UnifiedAiConnection(id, label, AiConnectionKind.ApiKey, provider, status = status, statusDetail = detail)
    }

    internal fun subscriptionConnection(account: ChatGptAccountSummary, secure: Boolean): UnifiedAiConnection {
        val status = when {
            !secure -> AiConnectionStatus.NotConfigured
            account.pendingSignOut -> AiConnectionStatus.AuthExpired
            !account.signedIn -> AiConnectionStatus.AuthExpired
            !account.planEnabled -> AiConnectionStatus.AuthExpired
            else -> AiConnectionStatus.Ready
        }
        val detail = when (status) {
            AiConnectionStatus.AuthExpired -> "登录已过期，点击重登"
            AiConnectionStatus.NotConfigured -> "安全存储不可用"
            else -> ""
        }
        val name = account.label.ifBlank { account.email }.ifBlank { "ChatGPT" }
        return UnifiedAiConnection(
            id = "sub:${account.id}",
            displayName = name,
            kind = AiConnectionKind.ChatGptSubscription,
            provider = "chatgpt",
            accountId = account.id,
            status = status,
            statusDetail = detail,
        )
    }

    internal fun connectionForConfig(config: ApiConfig, connections: List<UnifiedAiConnection>): UnifiedAiConnection? =
        if (config.provider == "chatgpt") {
            val id = config.chatGptAccountId
            connections.firstOrNull { it.kind == AiConnectionKind.ChatGptSubscription && it.accountId == id }
                ?: connections.firstOrNull { it.provider == "chatgpt" && it.accountId.isBlank() }
        } else {
            connections.firstOrNull { it.kind == AiConnectionKind.ApiKey && it.provider == config.provider }
        }

    private fun asrSlot(inputs: AiRegistryInputs): SlotAssignment {
        val asr = inputs.asr
        val track = when {
            asr.useCloud && asr.isConfigured -> "云端极速"
            inputs.asrLocalModelReady -> "本地离线"
            asr.fallback -> "本地离线（可回落）"
            else -> "未配置"
        }
        val model = when {
            asr.useCloud -> asr.model.ifBlank { asr.preset.models.firstOrNull().orEmpty() }
            inputs.asrLocalModelReady -> "SenseVoice 本地"
            else -> "—"
        }
        val label = when {
            asr.useCloud -> asr.preset.title
            else -> "本地模型"
        }
        val status = when {
            asr.useCloud && asr.isConfigured -> AiConnectionStatus.Ready
            !asr.useCloud && inputs.asrLocalModelReady -> AiConnectionStatus.Ready
            else -> AiConnectionStatus.NotConfigured
        }
        return SlotAssignment(
            AiCapabilitySlot.Asr,
            UnifiedAiConnection(
                id = "asr:cloud",
                displayName = label,
                kind = AiConnectionKind.ApiKey,
                provider = asr.preset.name.lowercase(),
                status = status,
                statusDetail = track,
            ),
            model,
            if (model == "—") track else model,
            status,
            hint = track,
        )
    }

    private fun slowFastHint(config: ApiConfig): String {
        if (config.provider != "chatgpt" && config.protocol != ApiProtocol.CHATGPT_RESPONSES) return ""
        val slow = config.model.contains("pro", ignoreCase = true) ||
            config.model.contains("o1", ignoreCase = true) ||
            config.model.contains("o3", ignoreCase = true) ||
            config.chatGptPlanEnabled
        return if (slow) "快脑当前绑定偏慢的模型，后台任务可能略有延迟" else ""
    }
}

internal val CloudAsrConfig.isConfigured: Boolean
    get() = useCloud && apiKey.isNotBlank() && model.isNotBlank() && baseUrl.isNotBlank()