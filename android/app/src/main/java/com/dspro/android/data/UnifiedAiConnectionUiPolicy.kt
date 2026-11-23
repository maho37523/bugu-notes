package com.dspro.android.data

/** Pure JVM helpers for unified connection settings UI. */
object UnifiedAiConnectionUiPolicy {
    val providerPresetLabels: List<String> = apiProviderPresets.map { it.label }

    const val CHATGPT_SUBSCRIPTION_LABEL = "ChatGPT 订阅"

    fun connectionChipLabels(): List<String> = providerPresetLabels + CHATGPT_SUBSCRIPTION_LABEL

    fun isChatGptSubscriptionChip(label: String): Boolean = label == CHATGPT_SUBSCRIPTION_LABEL

    fun userFacingCopyAllowed(text: String): Boolean = !text.contains("提纯")
}