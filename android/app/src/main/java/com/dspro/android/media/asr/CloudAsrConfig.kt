package com.dspro.android.media.asr

import java.net.URI

enum class CloudAsrPreset(val title: String, val baseUrl: String, val models: List<String>) {
    SILICONFLOW("硅基流动", "https://api.siliconflow.cn/v1", listOf(
        "XingChenAGI/XingChenASR-V3.2-Ultra", "XingChenAGI/XingChenASR-V3.2",
        "XingChenAGI/XingChenASR-Diarize-V3.0", "FunAudioLLM/SenseVoiceSmall",
    )),
    GROQ("Groq", "https://api.groq.com/openai/v1", listOf("whisper-large-v3-turbo")),
    CUSTOM("自定义 OpenAI 兼容", "", emptyList()),
}

data class CloudAsrConfig(
    val preset: CloudAsrPreset = CloudAsrPreset.SILICONFLOW,
    val baseUrl: String = preset.baseUrl,
    val apiKey: String = "",
    val model: String = preset.models.firstOrNull().orEmpty(),
    val useCloud: Boolean = false,
    val fallback: Boolean = true,
) {
    fun select(next: CloudAsrPreset) = if (next == preset) this else copy(
        preset = next, baseUrl = next.baseUrl, model = next.models.firstOrNull().orEmpty(), apiKey = "",
    )

    fun endpoint(): URI? = runCatching {
        val uri = URI(baseUrl.trim().trimEnd('/'))
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.query == null && uri.fragment == null)
        URI(uri.toASCIIString() + "/audio/transcriptions")
    }.getOrNull()

    fun validationError(): String? = when {
        endpoint() == null -> "请输入有效的 HTTPS Base URL"
        apiKey.isBlank() || apiKey.length > 4096 || apiKey.any { it.isWhitespace() || it.isISOControl() } -> "请输入有效的 API Key"
        model.isBlank() || model.length > 256 || model.any(Char::isISOControl) -> "请输入有效的模型名"
        else -> null
    }

    override fun toString() = "CloudAsrConfig(${preset.name}, useCloud=$useCloud, fallback=$fallback)"
}
