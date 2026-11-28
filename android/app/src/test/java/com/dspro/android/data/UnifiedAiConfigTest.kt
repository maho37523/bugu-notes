package com.dspro.android.data

import com.dspro.android.data.chatgpt.ChatGptAccountSummary
import com.dspro.android.data.chatgpt.ChatGptModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedAiConfigTest {

    @Test
    fun aggregate_mergesApiKeysAndSubscriptionsWithoutIdCollisions() {
        val deepseek = ApiConfig(provider = "deepseek", apiKey = "sk-test", model = "deepseek-flash", connectionId = "conn-ds")
        val openai = ApiConfig(provider = "openai", apiKey = "sk-openai", model = "gpt-4o-mini", connectionId = "conn-oa")
        val chatGpt = ApiConfig(
            provider = "chatgpt",
            model = "gpt-5",
            chatGptAccountId = "acct-1",
            chatGptPlanEnabled = true,
        )
        val accounts = listOf(
            account("acct-1", signedIn = true, plan = true),
            account("acct-2", signedIn = false, plan = false),
        )
        val inputs = registryInputs(
            active = "deepseek",
            loaders = mapOf(
                "deepseek" to deepseek,
                "openai" to openai,
                "chatgpt" to chatGpt,
            ),
            accounts = accounts,
        )
        val merged = AiConnectionRegistry.aggregate(inputs)
        val ids = merged.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(merged.any { it.id == "api:deepseek" && it.kind == AiConnectionKind.ApiKey })
        assertTrue(merged.any { it.id == "api:openai" && it.kind == AiConnectionKind.ApiKey })
        assertTrue(merged.any { it.id == "sub:acct-1" && it.status == AiConnectionStatus.Ready })
        assertTrue(merged.any { it.id == "sub:acct-2" && it.status == AiConnectionStatus.AuthExpired })
        assertTrue(merged.any { it.id == "api:ollama" })
        assertEquals(3 + 2, merged.size) // DeepSeek + OpenAI + local Ollama, two ChatGPT accounts
    }

    @Test
    fun slotRouting_isolatesExpiredChatGptFromApiKey() {
        val primaryChat = ApiConfig(
            provider = "chatgpt",
            model = "gpt-5",
            chatGptAccountId = "acct-1",
            chatGptPlanEnabled = false,
        )
        val fastApi = ApiConfig(provider = "deepseek", apiKey = "sk", model = "deepseek-flash", fastModel = "deepseek-flash")
        val accounts = listOf(account("acct-1", signedIn = true, plan = false))
        val inputs = registryInputs(
            active = "chatgpt",
            loaders = mapOf("chatgpt" to primaryChat, "deepseek" to fastApi),
            accounts = accounts,
            primary = primaryChat,
            fast = fastApi,
        )
        val connections = AiConnectionRegistry.aggregate(inputs)
        val slots = AiConnectionRegistry.slotAssignments(inputs, connections)
        val primarySlot = slots.first { it.slot == AiCapabilitySlot.Primary }
        val fastSlot = slots.first { it.slot == AiCapabilitySlot.Fast }
        assertEquals(AiConnectionStatus.AuthExpired, primarySlot.status)
        assertEquals(AiConnectionStatus.Ready, fastSlot.status)
        assertEquals("deepseek", fastSlot.connection?.provider)

        val switchedPrimary = primaryChat.copy(provider = "deepseek", apiKey = "sk", model = "deepseek-flash", chatGptAccountId = "")
        val switchedInputs = inputs.copy(
            activeProvider = "deepseek",
            loadPrimary = { switchedPrimary },
            loadProvider = { provider, _, account ->
                when (provider) {
                    "deepseek" -> switchedPrimary
                    "chatgpt" -> primaryChat
                    else -> ApiConfig(provider = provider)
                }
            },
        )
        val after = AiConnectionRegistry.slotAssignments(switchedInputs, connections)
        val healed = after.first { it.slot == AiCapabilitySlot.Primary }
        assertEquals(AiConnectionStatus.Ready, healed.status)
        assertEquals("api:deepseek", healed.connection?.id)
    }

    @Test
    fun pickerSections_groupsAvailableAndExpiredConnections() {
        val readySub = UnifiedAiConnection(
            id = "sub:ok",
            displayName = "工作账号",
            kind = AiConnectionKind.ChatGptSubscription,
            provider = "chatgpt",
            accountId = "ok",
            status = AiConnectionStatus.Ready,
        )
        val expiredSub = readySub.copy(id = "sub:bad", accountId = "bad", status = AiConnectionStatus.AuthExpired)
        val api = UnifiedAiConnection(
            id = "api:deepseek",
            displayName = "DeepSeek",
            kind = AiConnectionKind.ApiKey,
            provider = "deepseek",
            status = AiConnectionStatus.Ready,
        )
        val emptyApi = api.copy(id = "api:custom", provider = "custom", status = AiConnectionStatus.NotConfigured)
        val sections = AiConnectionRegistry.buildPickerSections(listOf(readySub, expiredSub, api, emptyApi)) { conn ->
            when (conn.id) {
                "sub:ok" -> ComposerConnection("chatgpt", "ChatGPT", "gpt-5", listOf(ComposerModel("gpt-5", "GPT-5", ThinkingEffort.Auto, listOf(ThinkingEffort.Auto))))
                "sub:bad" -> ComposerConnection("chatgpt", "ChatGPT", "", emptyList())
                "api:deepseek" -> ComposerConnection(
                    "deepseek",
                    "DeepSeek",
                    "deepseek-flash",
                    listOf(ComposerModel("deepseek-flash", "Flash", ThinkingEffort.Auto, listOf(ThinkingEffort.Auto))),
                )
                else -> null
            }
        }
        assertEquals(2, sections.available.size)
        assertTrue(sections.available.any { it.connection.id == "sub:ok" })
        assertTrue(sections.available.any { it.connection.id == "api:deepseek" })
        assertEquals(1, sections.unavailable.size)
        assertEquals("sub:bad", sections.unavailable.single().connection.id)
        assertTrue(sections.unavailable.single().models.isEmpty())
        assertNull(
            AiConnectionRegistry.buildPickerSections(listOf(emptyApi)) {
                ComposerConnection("custom", "自定义", "", emptyList())
            }.available.firstOrNull { it.connection.id == "api:custom" },
        )
    }

    private fun account(id: String, signedIn: Boolean, plan: Boolean) = ChatGptAccountSummary(
        id = id,
        label = "账号 $id",
        email = "$id@example.com",
        signedIn = signedIn,
        planEnabled = plan,
        models = listOf(ChatGptModel("gpt-5", "GPT-5")),
        needsWelcome = false,
        pendingSignOut = false,
    )

    private fun registryInputs(
        active: String,
        loaders: Map<String, ApiConfig>,
        accounts: List<ChatGptAccountSummary>,
        primary: ApiConfig? = null,
        fast: ApiConfig? = null,
    ): AiRegistryInputs {
        val load: (String, String?, String?) -> ApiConfig = { provider, model, account ->
            loaders[provider]?.let { base ->
                base.copy(model = model ?: base.model, chatGptAccountId = account ?: base.chatGptAccountId)
            } ?: ApiConfig(provider = provider, model = model.orEmpty())
        }
        return AiRegistryInputs(
            activeProvider = active,
            loadProvider = load,
            loadPrimary = { primary ?: loaders[active] ?: ApiConfig(provider = active) },
            loadFast = { fast ?: loaders["deepseek"] ?: loaders[active] ?: ApiConfig(provider = active) },
            chatGptAccounts = accounts,
        )
    }
}