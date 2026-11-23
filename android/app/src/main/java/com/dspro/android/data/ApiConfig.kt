package com.dspro.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.dspro.android.media.asr.CloudAsrConfig
import com.dspro.android.media.asr.CloudAsrPreset

enum class ThinkingEffort(val apiValue: String, val label: String) {
    Auto("", "模型默认"), None("none", "不思考"), Minimal("minimal", "最少"), Low("low", "低"),
    Medium("medium", "中"), High("high", "高"), XHigh("xhigh", "很高"), Max("max", "极高"), Ultra("ultra", "最高"),
}

enum class ApiProtocol(val label: String) {
    OPENAI_COMPATIBLE("OpenAI 兼容"), CLAUDE_MESSAGES("Claude Messages"), GEMINI_NATIVE("Gemini 原生"),
    CHATGPT_RESPONSES("ChatGPT 订阅"),
}

internal data class ApiProviderPreset(val id: String, val label: String, val baseUrl: String, val model: String)

internal val apiProviderPresets = listOf(
    ApiProviderPreset("deepseek", "DeepSeek", "https://api.deepseek.com", "deepseek-flash"),
    ApiProviderPreset("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    ApiProviderPreset("anthropic", "Claude", "https://api.anthropic.com/v1", "claude-sonnet-5-5"),
    ApiProviderPreset("gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-3.1-flash-lite"),
    ApiProviderPreset("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    ApiProviderPreset("siliconflow", "硅基流动 (SiliconFlow)", "https://api.siliconflow.cn/v1", "Qwen/Qwen3.6-27B"),
    ApiProviderPreset("moonshot-cn", "Kimi", MOONSHOT_CN_BASE, "kimi-k3.1-pro"),
    ApiProviderPreset("zhipu", "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4.7"),
    ApiProviderPreset("aliyun", "通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    ApiProviderPreset("ollama", "本地 Ollama", "http://127.0.0.1:11434/v1", "llama3.2"),
    ApiProviderPreset("custom", "自定义兼容", "", ""),
)

private val apiPresetsById = apiProviderPresets.associateBy { it.id }
internal fun apiPreset(provider: String): ApiProviderPreset? = apiPresetsById[provider]

data class ApiConfig(
    val apiKey: String = "",
    val baseUrl: String = "https://api.deepseek.com",
    val model: String = "deepseek-flash",
    val effort: ThinkingEffort = ThinkingEffort.High,
    val provider: String = "deepseek",
    val webSearchEnabled: Boolean = false,
    val workspaceId: String = "",
    val secureStorageAvailable: Boolean = true,
    val trustedBaseUrl: String = "",
    val chatGptAccountId: String = "",
    val chatGptPlanEnabled: Boolean = false,
    val chatGptAccountLabel: String = "",
    val chatGptModelLabel: String = "",
    val thinkingBudget: Int? = null,
    val advertisedThinkingLevels: List<String>? = null,
    val connectionId: String = "",
    val temperature: Double? = null,
    val modelAvailable: Boolean = true,
    val fastModel: String = "",
    val backgroundAiEnabled: Boolean = false,
    val deepMediaEnabled: Boolean = false,
) {
    val isConfigured: Boolean get() = secureStorageAvailable && modelAvailable && if (provider == "chatgpt")
        chatGptAccountId.isNotBlank() && chatGptPlanEnabled && model.isNotBlank()
        else hasCredentials && (provider != "ollama" || connectionId.isNotBlank() && model.isNotBlank()) &&
            (provider != "moonshot-cn" || connectionId.isNotBlank() && model in moonshotModels)

    internal val hasCredentials: Boolean get() = apiKey.isNotBlank() || provider == "ollama"
    val protocol: ApiProtocol get() = when (provider) {
        "anthropic" -> ApiProtocol.CLAUDE_MESSAGES
        "gemini" -> ApiProtocol.GEMINI_NATIVE
        "chatgpt" -> ApiProtocol.CHATGPT_RESPONSES
        else -> ApiProtocol.OPENAI_COMPATIBLE
    }

    val displayModel: String
        get() = if (provider == "chatgpt" && chatGptModelLabel.isNotBlank()) chatGptModelLabel else when (model) {
            "deepseek-v4-pro" -> "DeepSeek-V4-Pro"
            "deepseek-flash" -> "DeepSeek-V4.1-Flash"
            else -> model
        }

    internal val apiBase: String get() = baseUrl.trim().trimEnd('/').let { base ->
        when (protocol) {
            ApiProtocol.OPENAI_COMPATIBLE -> base.removeSuffix("/chat/completions")
            ApiProtocol.CLAUDE_MESSAGES -> base.removeSuffix("/messages")
            else -> base
        }
    }

    val endpoint: String get() = when (protocol) {
        ApiProtocol.OPENAI_COMPATIBLE -> "$apiBase/chat/completions"
        ApiProtocol.CLAUDE_MESSAGES -> "$apiBase/messages"
        ApiProtocol.GEMINI_NATIVE -> "$apiBase/models/${model.removePrefix("models/")}:streamGenerateContent?alt=sse"
        ApiProtocol.CHATGPT_RESPONSES -> "https://api.openai.com/v1/responses"
    }
}

class ApiConfigStore(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences? by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext, "ds_api_secure", masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrNull()
    }

    internal fun loadCloudAsr(): CloudAsrConfig = runCatching {
        val store = prefs ?: return CloudAsrConfig()
        val preset = CloudAsrPreset.entries.firstOrNull {
            it.name == store.getString("asr_preset", null)
        } ?: CloudAsrPreset.SILICONFLOW
        CloudAsrConfig(
            preset = preset,
            baseUrl = store.getString("asr_base_url", preset.baseUrl).orEmpty(),
            apiKey = store.getString("asr_api_key", "").orEmpty(),
            model = store.getString("asr_model", preset.models.firstOrNull()).orEmpty(),
            useCloud = store.getBoolean("asr_use_cloud", false),
            fallback = store.getBoolean("asr_local_fallback", true),
        )
    }.getOrElse { CloudAsrConfig() }

    internal fun saveCloudAsr(config: CloudAsrConfig): Boolean = runCatching {
        prefs?.edit()?.putString("asr_preset", config.preset.name)
            ?.putString("asr_base_url", config.baseUrl)
            ?.putString("asr_api_key", config.apiKey)
            ?.putString("asr_model", config.model)
            ?.putBoolean("asr_use_cloud", config.useCloud)
            ?.putBoolean("asr_local_fallback", config.fallback)
            ?.commit() ?: false
    }.getOrDefault(false)

    fun load(providerOverride: String? = null, modelOverride: String? = null, accountOverride: String? = null): ApiConfig = runCatching {
        val prefs = prefs ?: return ApiConfig(provider = providerOverride ?: "deepseek", secureStorageAvailable = false)
        val provider = providerOverride ?: (prefs.getString("provider", "deepseek") ?: "deepseek")
        if (provider == "deepseek") {
            val migrated = ApiConfigStoreCodec.migrateLegacy(prefs.all)
            prefs.edit().apply {
                listOf("deepseek_api_key", "deepseek_base_url", "deepseek_model").forEach { key ->
                    if (!prefs.contains(key)) putString(key, migrated[key]?.toString().orEmpty())
                }
            }.apply()
        }
        val legacyKey = prefs.getString("api_key", "") ?: ""
        val storedKey = prefs.getString("${provider}_api_key", null)
        val storedBase = prefs.getString("${provider}_base_url", null)
        val storedModel = prefs.getString("${provider}_model", null)
        val key = storedKey ?: if (provider == "deepseek") legacyKey else ""
        val preset = apiPreset(provider)
        val defaultBase = if (provider == "chatgpt") "https://api.openai.com/v1" else preset?.baseUrl ?: "https://api.deepseek.com"
        val defaultModel = if (provider in setOf("chatgpt", "moonshot-cn")) "" else preset?.model ?: "deepseek-flash"
        val selectedModel = modelOverride ?: storedModel ?: if (provider == "deepseek") prefs.getString("model", defaultModel) ?: defaultModel else defaultModel
        val accountId = if (provider == "chatgpt") accountOverride ?: prefs.getString("chatgpt_account_id", "").orEmpty() else ""
        val effortKey = effortPreferenceKey(provider, selectedModel, accountId)
        val storedEffort = prefs.getString(effortKey, null) ?: prefs.getString("${provider}_reasoning_effort", null)
        ApiConfig(
            apiKey = if (provider == "chatgpt") "" else key,
            baseUrl = storedBase ?: if (provider == "deepseek") prefs.getString("base_url", defaultBase) ?: defaultBase else defaultBase,
            model = selectedModel,
            effort = ThinkingEffort.entries.firstOrNull { it.apiValue == storedEffort }
                ?: if (provider == "deepseek") ThinkingEffort.entries.firstOrNull { it.apiValue == prefs.getString("reasoning_effort", null) }
                    ?: if (prefs.getBoolean("thinking", true)) ThinkingEffort.High else ThinkingEffort.None
                else ThinkingEffort.Auto,
            thinkingBudget = prefs.getString("budget:$effortKey", null)?.toIntOrNull(),
            provider = provider,
            webSearchEnabled = prefs.getBoolean("web_search_enabled", false),
            connectionId = prefs.getString("${provider}_connection_id", "").orEmpty(),
            workspaceId = prefs.getString("${provider}_workspace_id", "") ?: "",
            trustedBaseUrl = prefs.getString("${provider}_trusted_base_url", "") ?: "",
            chatGptAccountId = accountId,
            fastModel = prefs.getString("${provider}_fast_model", "").orEmpty(),
            backgroundAiEnabled = storedBase?.let { prefs.getString("${provider}_background_ai_destination", null) == it } == true,
            deepMediaEnabled = storedBase != null && prefs.getString("${provider}_deep_media_destination", null) ==
                "$storedBase\n${prefs.getString("${provider}_workspace_id", "").orEmpty()}",
        )
    }.getOrElse { ApiConfig(provider = providerOverride ?: "deepseek", secureStorageAvailable = false) }

    internal fun loadBackgroundConfig(): ApiConfig {
        val current = load()
        if (current.protocol != ApiProtocol.CHATGPT_RESPONSES) return current
        return runCatching { prefs?.getString("background_ai_provider", null)?.let { load(it) } }.getOrNull() ?: current
    }

    fun save(config: ApiConfig): Boolean = runCatching {
        if (!config.secureStorageAvailable) return false
        val prefs = prefs ?: return false
        if (config.provider == "chatgpt" && config.apiKey.isNotEmpty()) return false
        val next = ApiConfigStoreCodec.saveProvider(prefs.all, config.provider, config.apiKey, config.baseUrl, config.model, config.workspaceId)
        prefs.edit()
            .putString("provider", next["provider"].toString())
            .putString("${config.provider}_api_key", next["${config.provider}_api_key"].toString())
            .putString("${config.provider}_base_url", next["${config.provider}_base_url"].toString())
            .putString("${config.provider}_model", next["${config.provider}_model"].toString())
            .putString("${config.provider}_workspace_id", next["${config.provider}_workspace_id"].toString())
            .putString("${config.provider}_trusted_base_url", config.trustedBaseUrl)
            .putString("${config.provider}_fast_model", config.fastModel.trim())
            .putString("${config.provider}_background_ai_destination", config.baseUrl.takeIf { config.backgroundAiEnabled })
            .putString("${config.provider}_deep_media_destination",
                "${config.baseUrl}\n${config.workspaceId}".takeIf { config.backgroundAiEnabled && config.deepMediaEnabled })
            .putString(effortPreferenceKey(config.provider, config.model, config.chatGptAccountId), config.effort.apiValue)
            .putString("budget:${effortPreferenceKey(config.provider, config.model, config.chatGptAccountId)}", config.thinkingBudget?.toString())
            .apply {
                if (config.provider != "chatgpt") {
                    val prefix = config.provider
                    val existingId = prefs.getString("${prefix}_connection_id", "").orEmpty()
                    val id = existingId.takeIf { it.isNotBlank() && prefs.getString("${prefix}_api_key", "") == config.apiKey }
                        ?: java.util.UUID.randomUUID().toString()
                    putString("${prefix}_connection_id", id)
                    if (config.backgroundAiEnabled) putString("background_ai_provider", prefix)
                }
                if (config.provider == "chatgpt") putString("chatgpt_account_id", config.chatGptAccountId)
                else {
                    putBoolean("web_search_enabled", config.webSearchEnabled)
                    if (config.provider == "deepseek") putString("reasoning_effort", config.effort.apiValue)
                }
            }
            .commit()
    }.getOrDefault(false)

    fun bindPrimarySlot(provider: String, model: String, accountId: String = ""): Boolean {
        val account = accountId.takeIf { provider == "chatgpt" && it.isNotBlank() }
        val base = load(provider, model.takeIf { it.isNotBlank() }, account)
        val next = base.copy(
            model = model.ifBlank { base.model },
            chatGptAccountId = account.orEmpty(),
        )
        return save(next)
    }

    fun bindFastSlot(provider: String, model: String, accountId: String = ""): Boolean {
        val account = accountId.takeIf { provider == "chatgpt" && it.isNotBlank() }
        val base = load(provider, null, account)
        val fastId = model.trim().ifBlank { base.model }
        val next = base.copy(
            fastModel = fastId,
            backgroundAiEnabled = true,
            chatGptAccountId = account.orEmpty(),
        )
        if (!save(next)) return false
        val store = prefs ?: return false
        return store.edit().putString("background_ai_provider", provider).commit()
    }

    fun clear(provider: String): Boolean = runCatching {
        val prefs = prefs ?: return false
        val next = ApiConfigStoreCodec.clearProviderKey(prefs.all, provider)
        val secureCleared = prefs.edit().apply {
            if ("${provider}_api_key" !in next) remove("${provider}_api_key")
            remove("${provider}_connection_id")
            remove("${provider}_background_ai_destination")
            remove("${provider}_deep_media_destination")
            if (provider == "deepseek" && "api_key" !in next) remove("api_key")
        }.commit()
        if (!secureCleared) return false
        appContext.getSharedPreferences("ds_api_fallback", Context.MODE_PRIVATE).edit().apply {
            remove("${provider}_api_key")
            if (provider == "deepseek") remove("api_key")
        }.commit()
    }.getOrDefault(false)
}

internal fun effortPreferenceKey(provider: String, model: String, accountId: String = "") =
    "effort:$provider:${accountId.length}:$accountId:$model"
