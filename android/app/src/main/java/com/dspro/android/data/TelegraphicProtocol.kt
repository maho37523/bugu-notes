package com.dspro.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal class TelegraphicHttpException(val status: Int, val detail: String) :
    java.io.IOException("HTTP $status")

internal fun telegraphicConfig(config: ApiConfig): ApiConfig = config.copy(
    model = config.fastModel.trim().ifEmpty { config.model },
    effort = ThinkingEffort.Auto,
    thinkingBudget = null,
    temperature = null,
)

// Video has a hard cost limit. A generic gateway can still use the single-image API
// for photos, while video requires a model with a documented low-cost vision profile.
internal fun supportsBudgetedVideo(config: ApiConfig): Boolean {
    val model = config.model.removePrefix("models/")
    return when (config.provider) {
        "deepseek" -> model in setOf("deepseek-flash", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp")
        "anthropic" -> model.startsWith("claude-") && !model.startsWith("claude-2")
        "gemini" -> model.startsWith("gemini-2.") || model.startsWith("gemini-3") || model.startsWith("gemini-4")
        "openai" -> model.matches(Regex("(?:gpt-4o|gpt-4\\.1|gpt-5\\.4-mini)(?:-20[0-9]{2}-[0-9]{2}-[0-9]{2})?"))
        else -> false
    }
}

internal const val TELEGRAPHIC_MAX_OUTPUT_TOKENS = 420
internal const val MAIN_DISTILL_MAX_OUTPUT_TOKENS = 4_096
internal data class DistillCompletion(val text: String, val truncated: Boolean = false)

internal data class BudgetedCollage(val edge: Int, val tokens: Int)

// Use the official endpoint and a bounded image size together with the model's low-detail profile.
internal fun budgetedCollage(config: ApiConfig): BudgetedCollage? {
    val host = runCatching { URI(config.apiBase).host }.getOrNull()
    val model = config.model.removePrefix("models/")
    return when {
        host == "api.deepseek.com" && config.protocol == ApiProtocol.OPENAI_COMPATIBLE &&
            config.provider == "deepseek" && supportsBudgetedVideo(config) -> BudgetedCollage(336, 256)
        host == "api.openai.com" && config.protocol == ApiProtocol.OPENAI_COMPATIBLE &&
            config.provider == "openai" && model.matches(Regex("(?:gpt-4o|gpt-4\\.1)(?:-20[0-9]{2}-[0-9]{2}-[0-9]{2})?")) -> BudgetedCollage(1024, 85)
        host == "api.openai.com" && config.protocol == ApiProtocol.OPENAI_COMPATIBLE &&
            config.provider == "openai" && model.matches(Regex("gpt-5\\.4-mini(?:-20[0-9]{2}-[0-9]{2}-[0-9]{2})?")) -> BudgetedCollage(336, 146)
        host == "api.anthropic.com" && config.protocol == ApiProtocol.CLAUDE_MESSAGES &&
            config.provider == "anthropic" && supportsBudgetedVideo(config) -> BudgetedCollage(336, 144)
        host == "generativelanguage.googleapis.com" && config.protocol == ApiProtocol.GEMINI_NATIVE &&
            config.provider == "gemini" -> when {
                model.startsWith("gemini-2.5-flash") -> BudgetedCollage(336, 258)
                model.startsWith("gemini-3") || model.startsWith("gemini-4") -> BudgetedCollage(1024, 280)
                else -> null
            }
        else -> null
    }
}

internal fun buildTelegraphicBody(
    config: ApiConfig, systemPrompt: String, userText: String, imageBase64: String?,
    maxTokens: Int, temperature: Float, lowDetailImage: Boolean = false,
    extraImages: List<String> = emptyList(), fullDetailImages: Boolean = false,
): JSONObject {
    val images = listOfNotNull(imageBase64) + extraImages
    val turns = listOf(ChatTurn("system", systemPrompt), ChatTurn("user", userText, imageBase64 = imageBase64))

    return when (config.protocol) {
        ApiProtocol.CLAUDE_MESSAGES -> buildClaudeRequestBody(config, turns + extraImages.map { ChatTurn("user", "", imageBase64 = it) }).apply {
            remove("thinking")
            if (config.model == "claude-sonnet-5-5") {
                put("thinking", JSONObject().put("type", "between_tools"))
            } else {
                put("thinking", JSONObject().put("type", "disabled"))
                put("temperature", temperature.toDouble())
            }
            put("stream", false).put("max_tokens", maxTokens)
        }
        ApiProtocol.GEMINI_NATIVE -> buildGeminiRequestBody(config, turns).apply {
            val generation = JSONObject().put("maxOutputTokens", maxTokens).put("temperature", temperature.toDouble())
            val model = config.model.removePrefix("models/")
            when {
                model.startsWith("gemini-3") -> generation.put("thinkingConfig",
                    JSONObject().put("thinkingLevel", if (model.contains("pro")) "LOW" else "MINIMAL"))
                model.startsWith("gemini-2.5") -> generation.put("thinkingConfig",
                    JSONObject().put("thinkingBudget", if (model.contains("pro")) 128 else 0))
            }
            if (!fullDetailImages && images.isNotEmpty() && (model.startsWith("gemini-3") || model.startsWith("gemini-4"))) {
                generation.put("mediaResolution", "MEDIA_RESOLUTION_LOW")
            }
            put("generationConfig", generation)
            if (images.isNotEmpty()) {
                val parts = getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
                images.forEach { parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", it))) }
            }
        }
        ApiProtocol.OPENAI_COMPATIBLE -> buildChatRequestBody(config, turns).apply {
            put("stream", false)
            val nativeReasoning = config.provider == "openai" &&
                config.model.let { it.startsWith("gpt-5") || it.startsWith("gpt-6") || it.matches(Regex("o[134].*")) }
            if (nativeReasoning) {
                put("max_completion_tokens", maxTokens)
                if (config.model.startsWith("gpt-5.4") || config.model.startsWith("gpt-6")) {
                    put("reasoning_effort", "none")
                    put("temperature", temperature.toDouble())
                }
            } else {
                put("max_tokens", maxTokens)
                put("temperature", temperature.toDouble())
            }
            if (config.provider == "deepseek") put("thinking", JSONObject().put("type", "disabled"))
            if (config.provider == "aliyun") put("enable_thinking", false)
            if (images.isNotEmpty()) {
                val messages = getJSONArray("messages")
                val blocks = messages.getJSONObject(1).getJSONArray("content")
                extraImages.forEach { image ->
                    blocks.put(JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$image")))
                }
                val detail = when {
                    fullDetailImages && config.provider in setOf("openai", "openrouter") -> "high"
                    lowDetailImage || config.provider in setOf("openai", "openrouter") -> "low"
                    else -> null
                }
                if (detail != null) for (index in 1 until blocks.length()) {
                    blocks.getJSONObject(index).getJSONObject("image_url").put("detail", detail)
                }
            }
        }
        ApiProtocol.CHATGPT_RESPONSES -> error("快脑使用 API 连接")
    }
}

internal fun decodeTelegraphicResponse(protocol: ApiProtocol, raw: String, modelLabel: String = "快脑"): String =
    decodeCompletion(protocol, raw, modelLabel, acceptOutputLimit = false).text

internal fun decodeCompletion(
    protocol: ApiProtocol, raw: String, modelLabel: String, acceptOutputLimit: Boolean,
): DistillCompletion {
    val root = JSONObject(raw)
    fun text(parts: JSONArray?, key: String, include: (JSONObject) -> Boolean) = buildString {
        if (parts != null) for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (include(part)) append(part.optString(key))
        }
    }
    fun finish(value: String, reason: String, atLimit: String, success: Set<String>): DistillCompletion {
        if (reason == atLimit && acceptOutputLimit && value.trim().length >= 20) {
            return DistillCompletion(value, truncated = true)
        }
        check(reason in success) { "${modelLabel}未正常结束" }
        return DistillCompletion(value)
    }
    return when (protocol) {
        ApiProtocol.CLAUDE_MESSAGES -> {
            val reason = root.optString("stop_reason")
            if (!acceptOutputLimit) check(reason != "max_tokens") { "回复到达输出上限" }
            finish(text(root.getJSONArray("content"), "text") { it.optString("type") == "text" },
                reason, "max_tokens", setOf("", "end_turn", "stop_sequence"))
        }
        ApiProtocol.GEMINI_NATIVE -> {
            val candidate = root.getJSONArray("candidates").getJSONObject(0)
            finish(text(candidate.optJSONObject("content")?.optJSONArray("parts"), "text") { !it.optBoolean("thought") },
                candidate.optString("finishReason"), "MAX_TOKENS", setOf("STOP"))
        }
        ApiProtocol.OPENAI_COMPATIBLE -> {
            val choice = root.getJSONArray("choices").getJSONObject(0)
            val message = choice.optJSONObject("message")
            check((message?.opt("refusal") as? String).isNullOrBlank()) { "模型拒绝了此请求" }
            finish((message?.opt("content") as? String).orEmpty(), choice.optString("finish_reason"), "length", setOf("", "stop"))
        }
        ApiProtocol.CHATGPT_RESPONSES -> error("快脑使用 API 连接")
    }
}
