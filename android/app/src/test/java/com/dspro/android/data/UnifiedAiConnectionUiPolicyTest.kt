package com.dspro.android.data

import com.dspro.android.data.chatgpt.ChatGptAccountSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedAiConnectionUiPolicyTest {

    @Test
    fun connectionChips_includeChatGptAlongsideApiPresets() {
        val labels = UnifiedAiConnectionUiPolicy.connectionChipLabels()
        assertTrue(apiProviderPresets.all { preset -> labels.contains(preset.label) })
        assertTrue(labels.contains(UnifiedAiConnectionUiPolicy.CHATGPT_SUBSCRIPTION_LABEL))
        assertEquals(apiProviderPresets.size + 1, labels.size)
    }

    @Test
    fun aggregate_preservesConfiguredApiAndSubscriptions() {
        val deepseek = ApiConfig(provider = "deepseek", apiKey = "sk-test", model = "deepseek-flash")
        val chatGpt = ApiConfig(
            provider = "chatgpt",
            model = "gpt-5",
            chatGptAccountId = "acct-1",
            chatGptPlanEnabled = true,
        )
        val accounts = listOf(
            ChatGptAccountSummary(
                id = "acct-1",
                label = "工作",
                email = "work@example.com",
                signedIn = true,
                planEnabled = true,
                models = emptyList(),
                needsWelcome = false,
                pendingSignOut = false,
            ),
        )
        val inputs = AiRegistryInputs(
            activeProvider = "deepseek",
            loadProvider = { provider, _, account ->
                when (provider) {
                    "deepseek" -> deepseek
                    "chatgpt" -> chatGpt.copy(chatGptAccountId = account ?: chatGpt.chatGptAccountId)
                    else -> ApiConfig(provider = provider)
                }
            },
            loadPrimary = { deepseek },
            loadFast = { deepseek },
            chatGptAccounts = accounts,
        )
        val merged = AiConnectionRegistry.aggregate(inputs)
        assertTrue(merged.any { it.id == "api:deepseek" && it.kind == AiConnectionKind.ApiKey })
        assertTrue(merged.any { it.id == "sub:acct-1" && it.kind == AiConnectionKind.ChatGptSubscription })
    }

    @Test
    fun userFacingCopy_rejectsDistillWording() {
        assertTrue(UnifiedAiConnectionUiPolicy.userFacingCopyAllowed(AiCapabilitySlot.Primary.blurb))
        assertTrue(UnifiedAiConnectionUiPolicy.userFacingCopyAllowed(AiCapabilitySlot.Fast.blurb))
        assertTrue(UnifiedAiConnectionUiPolicy.userFacingCopyAllowed(AiCapabilitySlot.Asr.blurb))
    }
}