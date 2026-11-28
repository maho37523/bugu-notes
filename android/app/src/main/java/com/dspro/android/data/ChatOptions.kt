package com.dspro.android.data

/** Capability ranges verified against official docs; unknown models keep the server default. */
fun supportedThinkingEfforts(provider: String, model: String, advertised: List<String>? = null): List<ThinkingEffort> {
    val values = if (advertised != null) advertised else if (provider == "chatgpt") emptyList() else when {
        provider == "moonshot-cn" && model in moonshotModels -> listOf("low", "high", "max")
        provider == "deepseek" && model in setOf("deepseek-flash", "deepseek-v4-pro") -> listOf("none", "low", "high", "max")
        provider == "openai" && model in setOf("gpt-6.1-sol", "gpt-6-astra") -> listOf("low", "medium", "high", "xhigh", "max")
        provider == "openai" && (model == "gpt-5.4-mini" || model == "gpt-5.4-mini-2026-03-17") -> listOf("none", "low", "medium", "high", "xhigh")
        provider == "anthropic" && model in setOf("claude-opus-4-5", "claude-opus-4-5-20251101") -> listOf("low", "medium", "high")
        provider == "anthropic" && model in setOf("claude-opus-4-6", "claude-sonnet-4-6") -> listOf("low", "medium", "high", "max")
        provider == "anthropic" && model in setOf("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5") -> listOf("low", "medium", "high", "xhigh", "max")
        provider == "aliyun" && model in setOf("qwen3.8-max", "qwen3.8-max-0902", "qwen3.8-flash", "qwen3.8-2.4t-a95b", "qwen3.8-27b") -> listOf("none", "low", "medium", "xhigh")
        else -> emptyList()
    }
    val canonical = if (provider == "deepseek") values.map { when (it) { "minimal" -> "low"; "medium", "xhigh" -> "high"; "ultra" -> "max"; else -> it } } else values
    val off = if (provider == "anthropic" && model in setOf("claude-sonnet-5-5", "claude-haiku-5-5") || supportsThinkingBudget(provider, model)) listOf(ThinkingEffort.None) else emptyList()
    return (listOf(ThinkingEffort.Auto) + off + canonical.mapNotNull { value -> ThinkingEffort.entries.find { it != ThinkingEffort.Auto && it.apiValue == value } }).distinct()
}

fun supportsThinkingBudget(provider: String, model: String): Boolean = provider == "anthropic" && model in setOf(
    "claude-opus-4-5", "claude-opus-4-5-20251101", "claude-sonnet-4-5", "claude-sonnet-4-5-20250929", "claude-haiku-4-5", "claude-haiku-4-5-20251001", "claude-opus-4-6", "claude-sonnet-4-6")

fun effectiveThinkingEffort(config: ApiConfig, advertised: List<String>? = null): ThinkingEffort =
    config.effort.takeIf { it in supportedThinkingEfforts(config.provider, config.model, advertised ?: config.advertisedThinkingLevels) } ?: ThinkingEffort.Auto

fun providerLabel(provider: String): String = when (provider) {
    "deepseek" -> "DeepSeek"; "openai" -> "OpenAI API"; "chatgpt" -> "ChatGPT 订阅"
    "anthropic" -> "Claude API"; "moonshot-cn" -> "Kimi 中国站（按量）"; "aliyun" -> "阿里云百炼"
    else -> apiPreset(provider)?.label ?: "自定义 API"
}

fun suggestedChatModels(provider: String): List<String> = when (provider) {
    "deepseek" -> listOf("deepseek-flash", "deepseek-v4-pro")
    "openai" -> listOf("gpt-4o-mini", "gpt-5.4-mini", "gpt-6.1-sol")
    "anthropic" -> listOf("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5")
    "aliyun" -> listOf("qwen-plus", "qwen3.8-max", "qwen3.8-flash", "qwen3.7-plus")
    "moonshot-cn" -> emptyList()
    else -> listOfNotNull(apiPreset(provider)?.model?.takeIf { it.isNotBlank() })
}

data class ComposerModel(val id: String, val label: String, val effort: ThinkingEffort, val supportedEfforts: List<ThinkingEffort>, val thinkingBudget: Int? = null)
data class ComposerConnection(val provider: String, val label: String, val model: String, val models: List<ComposerModel>)

internal const val MOONSHOT_CN_BASE = "https://api.moonshot.cn/v1"
internal val moonshotModels = setOf("kimi-k3.1-pro", "kimi-k3")
internal val mimoTextModels = setOf("mimo-v2.6-pro", "mimo-v2.6-flash")

internal fun moonshotProtocolTarget(config: ApiConfig): String? =
    if (config.provider == "moonshot-cn" && config.connectionId.isNotBlank()) "${config.connectionId}:${config.model}" else null

internal fun supportsTemperature(config: ApiConfig): Boolean =
    config.provider == "openai" && config.baseUrl.trim().trimEnd('/') in setOf("https://api.openai.com/v1", "https://api.openai.com/v1/chat/completions") &&
        config.model in setOf("gpt-4o-mini", "gpt-4o-mini-2024-07-18")
