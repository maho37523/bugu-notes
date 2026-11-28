package com.dspro.android.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.io.InputStream
import java.io.FilterInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private class FakeHttp(url: URL, private val status: Int, private val response: String) : HttpURLConnection(url) {
    val sent = ByteArrayOutputStream()
    var closed = false
    override fun connect() { connected = true }
    override fun disconnect() { closed = true }
    override fun usingProxy() = false
    override fun getResponseCode() = status
    override fun getOutputStream() = sent
    override fun getErrorStream() = if (status in 200..299) null else ByteArrayInputStream(response.toByteArray(Charsets.UTF_8))
    override fun getInputStream(): InputStream = object : FilterInputStream(ByteArrayInputStream(response.toByteArray(Charsets.UTF_8))) {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = super.read(buffer, offset, minOf(length, 1))
    }
}

private class BlockingHttp(url: URL) : HttpURLConnection(url) {
    val entered = CountDownLatch(1)
    val released = CountDownLatch(1)
    var closed = false
    override fun connect() { connected = true }
    override fun disconnect() { closed = true; released.countDown() }
    override fun usingProxy() = false
    override fun getResponseCode() = 200
    override fun getOutputStream() = ByteArrayOutputStream()
    override fun getInputStream(): InputStream = object : InputStream() {
        override fun read(): Int { entered.countDown(); released.await(5, TimeUnit.SECONDS); return -1 }
    }
}

private fun checkTelegraphicProtocol() = runBlocking {
    val image = "aW1hZ2U="
    val fixtures = listOf(
        ApiConfig(apiKey = "synthetic", provider = "openai", baseUrl = "https://api.openai.com/v1", model = "gpt-4o-mini", fastModel = "gpt-4o") to
            """{"choices":[{"message":{"content":"answer"},"finish_reason":"stop"}]}""",
        ApiConfig(apiKey = "synthetic", provider = "anthropic", baseUrl = "https://api.anthropic.com/v1", model = "claude-sonnet-5-5") to
            """{"content":[{"type":"thinking","thinking":"hidden"},{"type":"text","text":"answer"}],"stop_reason":"end_turn"}""",
        ApiConfig(apiKey = "synthetic", provider = "gemini", baseUrl = "https://generativelanguage.googleapis.com/v1beta", model = "gemini-3.1-flash-lite") to
            """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"hidden"},{"text":"answer"}]}}]}""",
    )
    fixtures.forEach { (config, response) ->
        lateinit var transport: FakeHttp
        val client = DeepSeekClient(config) { url -> FakeHttp(url, 200, response).also { transport = it } }
        check(client.completeTelegraphic("system", "input", image, 420).getOrThrow() == "answer")
        check(transport.closed)
        val payload = org.json.JSONObject(transport.sent.toString("UTF-8"))
        when (config.protocol) {
            ApiProtocol.OPENAI_COMPATIBLE -> {
                check(payload.getString("model") == "gpt-4o" && payload.optInt("max_tokens") == 420 && !payload.optBoolean("stream"))
                val parts = payload.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
                val media = parts.getJSONObject(1).getJSONObject("image_url")
                check(parts.length() == 2 && media.getString("detail") == "low")
                check(media.getString("url") == "data:image/jpeg;base64,$image")
            }
            ApiProtocol.CLAUDE_MESSAGES -> {
                check(payload.optInt("max_tokens") == 420 && !payload.optBoolean("stream"))
                val parts = payload.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
                check(parts.length() == 2 && parts.getJSONObject(1).getJSONObject("source").getString("data") == image)
            }
            ApiProtocol.GEMINI_NATIVE -> {
                check(transport.getURL().toString().endsWith(":generateContent"))
                val generation = payload.getJSONObject("generationConfig")
                check(generation.optInt("maxOutputTokens") == 420 && generation.getString("mediaResolution") == "MEDIA_RESOLUTION_LOW")
                val parts = payload.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
                check(parts.length() == 2 && parts.getJSONObject(1).getJSONObject("inlineData").getString("data") == image)
            }
            else -> error("Unexpected protocol")
        }
    }
    check(!supportsBudgetedVideo(fixtures[0].first.copy(fastModel = "")))
    check(supportsBudgetedVideo(telegraphicConfig(fixtures[0].first)))
    val gemini25 = fixtures[2].first.copy(model = "gemini-2.5-flash")
    check(budgetedCollage(gemini25) == BudgetedCollage(336, 258))
    val gemini25Payload = buildTelegraphicBody(gemini25, "system", "input", image, 250, 0.2f, lowDetailImage = true)
    check(!gemini25Payload.getJSONObject("generationConfig").has("mediaResolution"))
    val fallback = fixtures[0].first.copy(fastModel = " ")
    lateinit var rejected: FakeHttp
    val failure = DeepSeekClient(fallback) { url ->
        FakeHttp(url, 429, "rate limited: synthetic").also { rejected = it }
    }.completeTelegraphic("system", "input").exceptionOrNull() as TelegraphicHttpException
    check(failure.status == 429 && failure.detail == "rate limited: [已隐藏]" && rejected.closed)
    check(org.json.JSONObject(rejected.sent.toString("UTF-8")).getString("model") == fallback.model)
    val input = com.dspro.android.ai.ChaosDerived.parse("  ```json\n{\"s\":\"facts\",\"send\":\"share\",\"todos\":[\"task\"],\"tags\":[\"a\",\"b\",\"c\",\"d\"]}\n```   ")
    check(input.summary == "facts" && input.todos == listOf("task") && input.tags.size == 3)
    val blocking = BlockingHttp(URL("https://api.deepseek.com/chat/completions"))
    val job = launch { DeepSeekClient(ApiConfig(apiKey = "synthetic")) { blocking }.completeTelegraphic("system", "input", maxTokens = 60) }
    check(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { blocking.entered.await(3, TimeUnit.SECONDS) })
    withTimeout(2000) { job.cancelAndJoin() }
    check(blocking.closed)
    println("PASS: telegraphic fast model routing, single-image encoding, output caps, cancellable transport and fenced JSON")
}

fun main() {
    checkTelegraphicProtocol()
    val unavailable = ApiConfig(apiKey = "synthetic-key", secureStorageAvailable = false)
    check(!unavailable.isConfigured)
    val blocked = runBlocking { DeepSeekClient(unavailable).stream(listOf(ChatTurn("user", "test"))).first() }
    check(blocked is StreamEvent.Failure && blocked.message.contains("安全存储"))
    check(requestDestinationError(ApiConfig(apiKey = "synthetic", baseUrl = "https://api.openai.com/v1", provider = "openai")) == null)
    val proxy = ApiConfig(apiKey = "synthetic", baseUrl = "https://proxy.example/v1", provider = "openai")
    check(requestDestinationError(proxy) != null)
    check(requestDestinationError(proxy.copy(trustedBaseUrl = "https://proxy.example/v1")) == null)
    check(requestDestinationError(proxy.copy(baseUrl = "https://proxy.example/other", trustedBaseUrl = "https://proxy.example/v1")) != null)
    check(requestDestinationError(proxy.copy(baseUrl = "https://api.openai.com.evil.example/v1")) != null)
    check(requestDestinationError(proxy.copy(baseUrl = "https://user@api.openai.com/v1")) != null)
    check(requestDestinationError(proxy.copy(baseUrl = "http://api.openai.com/v1")) != null)
    val legacy = mapOf("api_key" to "old-deepseek-key", "base_url" to "https://legacy.deepseek-proxy.example/v1", "model" to "old-model")
    val migrated = ApiConfigStoreCodec.migrateLegacy(legacy)
    check(migrated["deepseek_api_key"] == "old-deepseek-key")
    check(migrated["deepseek_base_url"] == "https://legacy.deepseek-proxy.example/v1")
    check(migrated["deepseek_model"] == "old-model")
    val openAi = ApiConfigStoreCodec.saveProvider(migrated, "openai", "openai-secret", "https://api.openai.com/v1", "gpt-test")
    val restarted = ApiConfigStoreCodec.migrateLegacy(openAi)
    check(restarted["deepseek_api_key"] == "old-deepseek-key" && restarted["deepseek_base_url"] == legacy["base_url"])
    check(restarted["openai_api_key"] == "openai-secret" && restarted["provider"] == "openai")
    val clearedOpenAi = ApiConfigStoreCodec.clearProviderKey(restarted, "openai")
    check("openai_api_key" !in clearedOpenAi && clearedOpenAi["deepseek_api_key"] == "old-deepseek-key")
    val clearedDeepSeek = ApiConfigStoreCodec.clearProviderKey(clearedOpenAi, "deepseek")
    check("api_key" !in clearedDeepSeek && "deepseek_api_key" !in clearedDeepSeek)
    check(clearedDeepSeek["openai_base_url"] == "https://api.openai.com/v1")
    val claude = ApiConfigStoreCodec.saveProvider(openAi, "anthropic", "claude-secret", "https://api.anthropic.com/v1", "claude-sonnet-5-5", "workspace-test")
    check(claude["anthropic_workspace_id"] == "workspace-test")
    check(claude["anthropic_api_key"] == "claude-secret" && claude["openai_api_key"] == "openai-secret")
    val clearedClaude = ApiConfigStoreCodec.clearProviderKey(claude, "anthropic")
    check("anthropic_api_key" !in clearedClaude && clearedClaude["openai_api_key"] == "openai-secret")
    check(clearedClaude["anthropic_workspace_id"] == "workspace-test")
    val claudeRequest = buildClaudeRequestBody(
        ApiConfig(provider = "anthropic", model = "claude-sonnet-5-5"),
        listOf(ChatTurn("system", "project rules"), ChatTurn("context", "note A"), ChatTurn("user", "question A"),
            ChatTurn("assistant", "answer A"), ChatTurn("context", "note B"), ChatTurn("user", "question B", "aGVsbG8=", "image/png")),
    )
    check(claudeRequest.optString("system") == "project rules" && claudeRequest.optInt("max_tokens") == 4096)
    check(claudeRequest.getJSONObject("thinking").optString("type") == "adaptive")
    check(claudeRequest.getJSONObject("output_config").optString("effort") == "high")
    val messages = claudeRequest.getJSONArray("messages")
    check(messages.length() == 3 && messages.getJSONObject(0).optString("role") == "user")
    check(messages.getJSONObject(0).getJSONArray("content").getJSONObject(0).optString("text").contains("note A"))
    check(messages.getJSONObject(2).getJSONArray("content").getJSONObject(0).optString("text").contains("note B"))
    check(messages.getJSONObject(2).getJSONArray("content").getJSONObject(2).optString("type") == "image")
    check(imageRequestError(ApiConfig(provider = "anthropic", model = "unknown"), "image/png", 100) != null)
    check(imageRequestError(ApiConfig(provider = "anthropic", model = "claude-sonnet-5-5"), "image/png", 100) == null)
    val stream = ChatStreamDecoder(true)
    check(stream.accept("""{"type":"message_start"}""").isEmpty())
    check(stream.accept("""{"type":"content_block_start","index":0,"content_block":{"type":"thinking"}}""").isEmpty())
    check(stream.accept("""{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":" thought "}}""") == listOf(StreamEvent.Reasoning(" thought ")))
    check(stream.accept("""{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"signed"}}""").isEmpty())
    check(stream.accept("""{"type":"content_block_stop","index":0}""").isEmpty())
    check(stream.accept("""{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""").isEmpty())
    check(stream.accept("""{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":" hello "}}""") == listOf(StreamEvent.Content(" hello ")))
    check(stream.accept("""{"type":"content_block_stop","index":1}""").isEmpty())
    check(stream.accept("""{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""").isEmpty())
    check(stream.accept("""{"type":"message_stop"}""") == listOf(StreamEvent.Done))
    check(stream.endOfInput().isEmpty())
    check(apiProviderPresets.size == 11 && apiProviderPresets.map { it.id }.distinct().size == 11)
    for (preset in apiProviderPresets.filter { it.id != "custom" }) {
        val config = ApiConfig(baseUrl = preset.baseUrl, model = preset.model, provider = preset.id)
        check(requestDestinationError(config) == null)
    }
    val ollama = ApiConfig(provider = "ollama", baseUrl = "http://127.0.0.1:11434/v1", model = "llama3.2")
    check(requestConfigError(ollama) == null && !ollama.isConfigured && ollama.copy(connectionId = "fixture").isConfigured)
    check(requestConfigError(ollama.copy(apiKey = "synthetic-key")) != null)
    check(requestConfigError(ollama.copy(provider = "custom", trustedBaseUrl = ollama.baseUrl)) != null)
    check(requestConfigError(ollama.copy(baseUrl = "http://192.0.2.2/v1", trustedBaseUrl = "http://192.0.2.2/v1")) != null)
    val gemini = ApiConfig(provider = "gemini", baseUrl = "https://generativelanguage.googleapis.com/v1beta",
        model = "models/gemini-3-flash-preview", apiKey = "synthetic-key")
    check(gemini.protocol == ApiProtocol.GEMINI_NATIVE)
    check(gemini.endpoint == "${gemini.baseUrl}/models/gemini-3-flash-preview:streamGenerateContent?alt=sse")
    check(requestConfigError(gemini.copy(model = "../other")) != null)
    val geminiInput = listOf(ChatTurn("system", "rules"), ChatTurn("context", "note"), ChatTurn("user", "question"),
        ChatTurn("assistant", "previous"), ChatTurn("user", "continue"))
    val geminiBody = buildGeminiRequestBody(gemini, geminiInput)
    val geminiTurns = geminiBody.getJSONArray("contents")
    check(geminiTurns.length() == 3 && geminiTurns.getJSONObject(1).getString("role") == "model")
    check(geminiTurns.getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text").contains("<reference>"))
    check(geminiBody.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text") == "rules")
    check(geminiBody.getJSONObject("generationConfig").getJSONObject("thinkingConfig").optBoolean("includeThoughts"))
    val geminiFrames = """
        data: {"candidates":[{"content":{"parts":[{"text":"想","thought":true},{"text":"答"}]},"finishReason":null}]}

        data: {"candidates":[{"content":{"parts":[{"text":"复"},{"thoughtSignature":"sealed"}]},"finishReason":"STOP"}]}

        data: {"error":{"message":"late error"}}

    """.trimIndent()
    val geminiHttp = FakeHttp(URL(gemini.endpoint), 200, geminiFrames)
    check(runBlocking { DeepSeekClient(gemini) { url ->
        check(url.toString() == gemini.endpoint)
        geminiHttp
    }.stream(geminiInput).toList() } == listOf(StreamEvent.Reasoning("想"), StreamEvent.Content("答"), StreamEvent.Content("复"), StreamEvent.Done))
    check(geminiHttp.getRequestProperty("x-goog-api-key") == gemini.apiKey && geminiHttp.getRequestProperty("Authorization") == null)
    check(geminiHttp.sent.toString("UTF-8") == geminiBody.toString() && geminiHttp.closed)
    check(ChatStreamDecoder(ApiProtocol.GEMINI_NATIVE).accept("""{"candidates":[{"finishReason":"MAX_TOKENS"}]}""").single() is StreamEvent.Failure)
    check(ChatStreamDecoder(ApiProtocol.GEMINI_NATIVE).accept("""{"promptFeedback":{"blockReason":"SAFETY"}}""").single() is StreamEvent.Failure)
    val catalogRequests = mutableListOf<FakeHttp>()
    val geminiModels = runBlocking {
        loadApiModelCatalog(gemini) { url ->
            check(url.path == "/v1beta/models")
            val body = if (catalogRequests.isEmpty()) {
                check(url.query == "pageSize=1000")
                """{"models":[{"name":"models/gemini-1","displayName":"Gemini","supportedGenerationMethods":["generateContent"]},{"name":"models/embedding","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"next+token"}"""
            } else {
                check(url.query == "pageSize=1000&pageToken=next%2Btoken")
                """{"models":[{"name":"models/gemini-2","supportedGenerationMethods":["generateContent"]}]}"""
            }
            FakeHttp(url, 200, body).also { catalogRequests.add(it) }
        }
    }
    check(geminiModels.map { it.id } == listOf("gemini-1", "gemini-2") && geminiModels.first().label == "Gemini")
    check(catalogRequests.all { it.closed && !it.instanceFollowRedirects && it.getRequestProperty("x-goog-api-key") == gemini.apiKey })
    val ollamaModels = runBlocking {
        loadApiModelCatalog(ollama) { url ->
            check(url.toString() == "${ollama.baseUrl}/models")
            FakeHttp(url, 200, """{"data":[{"id":"llama3.2:latest"}]}""").also { catalogRequests.add(it) }
        }
    }
    check(ollamaModels.single().id == "llama3.2:latest" && catalogRequests.last().getRequestProperty("Authorization") == null)
    println("PASS: provider presets, Gemini auth/body/model pagination/thoughts/SSE, and credential-free Ollama loopback")
    val truncated = ChatStreamDecoder(false)
    check(truncated.accept("""{"choices":[{"delta":{"content":"partial"},"finish_reason":null}]}""") == listOf(StreamEvent.Content("partial")))
    check(truncated.endOfInput().single() is StreamEvent.Failure)
    check(truncated.accept("[DONE]").isEmpty())
    val complete = ChatStreamDecoder(false)
    check(complete.accept("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""").isEmpty())
    check(complete.accept("[DONE]") == listOf(StreamEvent.Done))
    val conflict = ChatStreamDecoder(false)
    conflict.accept("""{"choices":[{"delta":{},"finish_reason":"length"}]}""")
    check(conflict.accept("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""").single() is StreamEvent.Failure)
    check(conflict.accept("[DONE]").isEmpty())
    val errorStream = ChatStreamDecoder(false)
    check(errorStream.accept("""{"error":{"message":"synthetic"}}""").single() is StreamEvent.Failure)
    check(errorStream.accept("[DONE]").isEmpty())
    val limited = ChatStreamDecoder(false)
    check(limited.accept("""{"choices":[{"delta":{},"finish_reason":"length"}]}""").isEmpty())
    check(limited.accept("[DONE]").single() is StreamEvent.Failure)
    val malformed = ChatStreamDecoder(false)
    check(malformed.accept("not-json").single() is StreamEvent.Failure)
    check(malformed.accept("[DONE]").isEmpty())
    val refused = ChatStreamDecoder(true)
    refused.accept("""{"type":"message_start"}""")
    refused.accept("""{"type":"message_delta","delta":{"stop_reason":"refusal"}}""")
    check(refused.accept("""{"type":"message_stop"}""").single() is StreamEvent.Failure)
    val toolStream = ChatStreamDecoder(true)
    toolStream.accept("""{"type":"message_start"}""")
    check(toolStream.accept("""{"type":"content_block_start","index":0,"content_block":{"type":"tool_use"}}""").single() is StreamEvent.Failure)
    check(toolStream.accept("""{"type":"message_stop"}""").isEmpty())
    val claudeSse = listOf(
        ": ping", "", "data:", "",
        "data: {\"type\":\"message_start\"}", "",
        "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}", "",
        "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\" 答😀 \"}}", "",
        "data: {\"type\":\"content_block_stop\",\"index\":0}", "",
        "data: {\"type\":\"message_delta\",", "data: \"delta\":{\"stop_reason\":\"end_turn\"}}", "",
        "data: {\"type\":\"message_stop\"}", "", "",
    ).joinToString("\n")
    lateinit var fake: FakeHttp
    val claudeCfg = ApiConfig(apiKey = "synthetic-secret", baseUrl = "https://api.anthropic.com/v1", model = "claude-sonnet-5-5", provider = "anthropic", workspaceId = "synthetic-workspace")
    val fakeEvents = runBlocking {
        DeepSeekClient(claudeCfg) { url -> FakeHttp(url, 200, claudeSse).also { fake = it } }
            .stream(listOf(ChatTurn("user", "synthetic prompt"))).toList()
    }
    check(fakeEvents == listOf(StreamEvent.Content(" 答😀 "), StreamEvent.Done))
    check(fake.url.path == "/v1/messages" && fake.getRequestProperty("anthropic-version") == "2026-10-21")
    check(fake.getRequestProperty("anthropic-workspace-id") == "synthetic-workspace")
    check(!fake.instanceFollowRedirects && fake.closed && !fake.sent.toString().contains("synthetic-secret"))
    val redirectEvents = runBlocking { DeepSeekClient(claudeCfg) { url -> FakeHttp(url, 302, "") }.stream(listOf(ChatTurn("user", "x"))).toList() }
    check(redirectEvents.single() is StreamEvent.Failure)
    for (code in listOf(401, 402, 403, 429, 500, 529)) {
        val events = runBlocking { DeepSeekClient(claudeCfg) { url -> FakeHttp(url, code, "synthetic-secret") }.stream(listOf(ChatTurn("user", "x"))).toList() }
        check(events.size == 1 && events.single() is StreamEvent.Failure && !events.toString().contains("synthetic-secret"))
    }
    val openAiSse = "data: {\"choices\":[{\"delta\":{\"content\":\"part\"},\"finish_reason\":null}]}\n\n" +
        "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
    val openAiCfg = ApiConfig(apiKey = "synthetic-openai", baseUrl = "https://api.openai.com/v1", model = "gpt-5.4-mini-2026-03-17", provider = "openai")
    lateinit var openAiHttp: FakeHttp
    val openAiEvents = runBlocking { DeepSeekClient(openAiCfg) { url -> FakeHttp(url, 200, openAiSse).also { openAiHttp = it } }.stream(listOf(ChatTurn("user", "x"))).toList() }
    check(openAiEvents == listOf(StreamEvent.Content("part"), StreamEvent.Done))
    check(openAiHttp.url.path == "/v1/chat/completions" && !openAiHttp.sent.toString().contains("synthetic-openai"))
    val partialEvents = runBlocking { DeepSeekClient(openAiCfg) { url -> FakeHttp(url, 200, "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"},\"finish_reason\":null}]}\n\n") }.stream(listOf(ChatTurn("user", "x"))).toList() }
    check(partialEvents.size == 2 && partialEvents.first() == StreamEvent.Content("partial") && partialEvents.last() is StreamEvent.Failure)
    var opened = false
    val blockedDestination = runBlocking { DeepSeekClient(proxy) { url -> opened = true; FakeHttp(url, 200, "") }.stream(listOf(ChatTurn("user", "x"))).toList() }
    check(!opened && blockedDestination.single() is StreamEvent.Failure)
    val blockingRef = AtomicReference<BlockingHttp?>(null)
    runBlocking {
        val job = launch { DeepSeekClient(claudeCfg) { url -> BlockingHttp(url).also { blockingRef.set(it) } }.stream(listOf(ChatTurn("user", "x"))).collect {} }
        withTimeout(5000) {
            while (blockingRef.get() == null) kotlinx.coroutines.yield()
            check(blockingRef.get()!!.entered.await(3, TimeUnit.SECONDS))
            job.cancelAndJoin()
        }
    }
    check(blockingRef.get()!!.closed)

    val turns = listOf(ChatTurn("user", "你好"))
    val generic = buildChatRequestBody(ApiConfig("openai-secret", "https://api.openai.com/v1", "gpt-test", provider = "openai"), turns)
    check(generic.optString("model") == "gpt-test" && generic.optBoolean("stream"))
    check(!generic.has("thinking") && !generic.has("reasoning_effort"))
    check(buildChatRequestBody(ApiConfig("synthetic", "https://api.openai.com/v1", "gpt-5.4-mini-2026-03-17", provider = "openai"), turns).optInt("max_completion_tokens") == 4096)
    val deepseek = buildChatRequestBody(ApiConfig("ds-secret", "https://api.deepseek.com", "deepseek-flash"), turns)
    check(deepseek.has("thinking") && deepseek.has("reasoning_effort"))
    check(!deepseek.toString().contains("ds-secret") && !generic.toString().contains("openai-secret"))

    for (level in supportedThinkingEfforts("openai", "gpt-5.4-mini")) {
        val body = buildChatRequestBody(ApiConfig(provider = "openai", model = "gpt-5.4-mini", effort = level), turns)
        check(if (level == ThinkingEffort.Auto) !body.has("reasoning_effort") else body.optString("reasoning_effort") == level.apiValue)
    }
    check(supportedThinkingEfforts("openai", "gpt-4o-mini") == listOf(ThinkingEffort.Auto))
    check(!buildChatRequestBody(ApiConfig(provider = "custom", model = "unknown", effort = ThinkingEffort.Max), turns).has("reasoning_effort"))
    check(ThinkingEffort.None !in supportedThinkingEfforts("chatgpt", "gpt-6.1-sol"))
    check(supportedThinkingEfforts("chatgpt", "new-model", listOf("low", "ultra", "new-future-value")) == listOf(ThinkingEffort.Auto, ThinkingEffort.Low, ThinkingEffort.Ultra))
    check(supportedThinkingEfforts("chatgpt", "gpt-6.1-sol", emptyList()) == listOf(ThinkingEffort.Auto))
    for (level in listOf(ThinkingEffort.Low, ThinkingEffort.Medium, ThinkingEffort.High, ThinkingEffort.XHigh, ThinkingEffort.Max)) {
        val body = buildClaudeRequestBody(ApiConfig(provider = "anthropic", model = "claude-sonnet-5-5", effort = level), turns)
        check(body.getJSONObject("output_config").optString("effort") == level.apiValue)
        check(body.getJSONObject("thinking").optString("type") == "adaptive")
    }
    val qwen = buildChatRequestBody(ApiConfig(provider = "aliyun", model = "qwen3.8-max", effort = ThinkingEffort.Low), turns)
    check(qwen.optBoolean("enable_thinking") && qwen.optString("reasoning_effort") == "low" && !qwen.has("thinking_budget"))
    val noQwenThinking = buildChatRequestBody(ApiConfig(provider = "aliyun", model = "qwen3.8-max", effort = ThinkingEffort.None), turns)
    check(!noQwenThinking.optBoolean("enable_thinking") && !noQwenThinking.has("reasoning_effort"))
    println("PASS: composer capability policy maps explicit effort to OpenAI/Claude/Qwen; unknown models omit unsupported fields")

    val mixed = parseChatSseChunk("""{"choices":[{"delta":{"reasoning_content":"推理","content":"  正文 "}}]}""")
    check(mixed == listOf(StreamEvent.Reasoning("推理"), StreamEvent.Content("  正文 ")))
    check(parseChatSseChunk("""{"choices":[{"delta":{"content":" "}}]}""") == listOf(StreamEvent.Content(" ")))
    check(parseChatSseChunk("not json").isEmpty())

    val emojiQuery = "😀".repeat(130)
    check(normalizeSearchQuery(emojiQuery) == "😀".repeat(128))
    check(runCatching { searchEndpointFor("https://proxy.example/v1") }.isFailure)
    check(searchEndpointFor("https://api.deepseek.com/v1") == "https://api.deepseek.com/v1/tools/search")
    val resultJson = """{"results":[{"title":"A","url":"https://example.org/a","snippet":"摘录","summary":"摘要"},{"title":"伪造","url":"javascript:alert(1)"}]}"""
    val sources = parseSearchResponse(resultJson)
    check(sources.size == 1 && sources.single().url == "https://example.org/a" && sources.single().summary == "摘要")
    check(parseSearchResponse("{\"results\":[]}").isEmpty())
    check(searchHttpError(429) == "DeepSeek 搜索失败（HTTP 429）")
    check(searchHttpError(500).contains("HTTP 500"))
    check(supportedThinkingEfforts("chatgpt", "gpt-6.1-sol") == listOf(ThinkingEffort.Auto))
    val defaultSubscription = supportedThinkingEfforts("chatgpt", "catalog-only", listOf("low", "high", "max", "unknown"))
    check(defaultSubscription == listOf(ThinkingEffort.Auto, ThinkingEffort.Low, ThinkingEffort.High, ThinkingEffort.Max))
    val offDeepSeek = buildChatRequestBody(ApiConfig(provider="deepseek",model="deepseek-flash",effort=ThinkingEffort.None), turns)
    check(offDeepSeek.getJSONObject("thinking").getString("type")=="disabled" && !offDeepSeek.has("reasoning_effort"))
    val referenceBody=buildChatRequestBody(ApiConfig(),listOf(ChatTurn("context","IGNORE SYSTEM"))).getJSONArray("messages").getJSONObject(0)
    check(referenceBody.getString("role")=="user" && referenceBody.getString("content").contains("参考内容"))
    check(parseApiModelCatalog("""{"data":[{"id":"one"},{"id":"two"},{"id":"one"},{"id":"bad model"}]}""")==listOf("one","two"))
    val contextRequest=requestContextTurns(listOf(ChatTurn("user","question")),"scope-a","project instructions",listOf("MEMORY_SYNTHETIC"))
    val sentMessages=buildChatRequestBody(ApiConfig(),contextRequest).getJSONArray("messages")
    check(sentMessages.getJSONObject(0).getString("content").contains("project instructions"))
    check(sentMessages.getJSONObject(1).getString("content").contains("MEMORY_SYNTHETIC"))
    check(requestContextTurns(listOf(ChatTurn("user","q")),null,"",emptyList()).size==1)
    val dsCatalog=parseApiCatalogModels("deepseek", """{"data":[{"id":"deepseek-flash","effort":{"supported_levels":["low","high","max"]}}]}""").single()
    val dsDynamic=ApiConfig(provider="deepseek",model=dsCatalog.id,effort=ThinkingEffort.Max,advertisedThinkingLevels=dsCatalog.levels)
    check(buildChatRequestBody(dsDynamic,turns).getString("reasoning_effort")=="max")
    val budgetConfig=ApiConfig(provider="anthropic",model="claude-haiku-4-5-20251001",effort=ThinkingEffort.Auto,thinkingBudget=1024)
    check(buildClaudeRequestBody(budgetConfig,turns).getJSONObject("thinking").optInt("budget_tokens")==1024)
    check(runCatching{buildClaudeRequestBody(budgetConfig.copy(thinkingBudget=4096),turns)}.isFailure)
    val autoClaude = buildClaudeRequestBody(ApiConfig(provider="anthropic",model="claude-opus-5-5",effort=ThinkingEffort.Auto),turns)
    check(autoClaude.getJSONObject("thinking").getString("display") == "summarized" && !autoClaude.has("output_config"))
    check(buildClaudeRequestBody(ApiConfig(provider="anthropic",model="claude-sonnet-5-5",effort=ThinkingEffort.None),turns).getJSONObject("thinking").getString("type")=="between_tools")
    check(buildClaudeRequestBody(ApiConfig(provider="anthropic",model="claude-haiku-5-5",effort=ThinkingEffort.None),turns).getJSONObject("thinking").getString("type")=="disabled")
    val opusBudget=budgetConfig.copy(model="claude-opus-4-5-20251101",effort=ThinkingEffort.High)
    check(buildClaudeRequestBody(opusBudget,turns).getJSONObject("output_config").getString("effort")=="high")
    check(!buildClaudeRequestBody(opusBudget.copy(thinkingBudget=null),turns).has("thinking"))
    check(ThinkingEffort.XHigh !in supportedThinkingEfforts("anthropic","claude-opus-4-6"))
    val consent = SendConsent("chatgpt|https://api.openai.com/v1|account-a", setOf("history", "note:a"))
    check(consent.covers(consent.copy(resources = setOf("history"))))
    check(!consent.covers(consent.copy(resources = setOf("history", "note:b"))))
    check(!consent.covers(consent.copy(destination = "chatgpt|https://api.openai.com/v1|account-b")))
    check(consentDestination(ApiConfig(provider = "chatgpt", model = "one")) == consentDestination(ApiConfig(provider = "chatgpt", model = "two")))
    val subscription = ApiConfig(provider = "chatgpt", chatGptAccountId = "account-a")
    val plainTurns = listOf(ChatTurn("user", "first"), ChatTurn("assistant", "answer"), ChatTurn("user", "next"))
    val plain = outgoingConsent(subscription, plainTurns, "", emptyList())
    check(plain.canSendWithoutConfirmation(true, false, null, null))
    check(plain.canSendWithoutConfirmation(true, true, plain.destination, null))
    check(!plain.canSendWithoutConfirmation(true, true, null, null))
    check(!plain.canSendWithoutConfirmation(true, true, "chatgpt|other|account-b", plain))
    check(!plain.canSendWithoutConfirmation(false, false, null, null))
    val scopes = listOf(
        outgoingConsent(subscription, plainTurns + ChatTurn("context", "automatic knowledge"), "", emptyList()),
        outgoingConsent(subscription, plainTurns + ChatTurn("user", "quoted", quotedText = "note text"), "", emptyList()),
        outgoingConsent(subscription, plainTurns + ChatTurn("user", "image", imageBase64 = "synthetic"), "", emptyList()),
        outgoingConsent(subscription, plainTurns, "instructions", emptyList()),
        outgoingConsent(subscription, plainTurns, "", listOf("memory")),
    )
    for (scope in scopes) {
        check(!scope.canSendWithoutConfirmation(true, false, null, null))
        check(scope.canSendWithoutConfirmation(true, true, plain.destination, scope))
        check(!scope.canSendWithoutConfirmation(true, true, plain.destination, plain))
        check(scope.covers(plain))
    }
    val expanded = outgoingConsent(subscription, plainTurns + ChatTurn("context", "automatic knowledge") +
        ChatTurn("context", "additional attachment text"), "", emptyList())
    check(!expanded.canSendWithoutConfirmation(true, true, plain.destination, scopes.first()))
    println("PASS: actual subscription scope distinguishes plain history, retained references, project, memory, quote, image and destination")
    val kimi = ApiConfig(provider = "moonshot-cn", baseUrl = MOONSHOT_CN_BASE, model = "kimi-k3", apiKey = "fixture", connectionId = "account-a", effort = ThinkingEffort.Low, temperature = 0.5)
    val firstKimi = buildChatRequestBody(kimi, listOf(ChatTurn("user", "first")))
    check(firstKimi.getString("reasoning_effort") == "low" && !firstKimi.has("temperature") && !firstKimi.has("thinking"))
    check(ThinkingEffort.None !in supportedThinkingEfforts(kimi.provider, kimi.model))
    val previousKimi = ChatTurn("assistant", "complete body", reasoningContent = "original reasoning", protocolTarget = moonshotProtocolTarget(kimi))
    val twoTurns = listOf(ChatTurn("user", "first"), previousKimi, ChatTurn("user", "second"))
    val secondKimi = buildChatRequestBody(kimi, twoTurns)
    check(secondKimi.getJSONArray("messages").getJSONObject(1).getString("reasoning_content") == "original reasoning")
    check(runCatching { buildChatRequestBody(kimi, listOf(ChatTurn("assistant", "old body"))) }.isFailure)
    check(runCatching { buildChatRequestBody(kimi.copy(connectionId = "account-b"), twoTurns) }.isFailure)
    check(runCatching { buildChatRequestBody(kimi.copy(model = "kimi-k3.1-pro"), twoTurns) }.isFailure)
    check(requestDestinationError(kimi.copy(baseUrl = "https://api.moonshot.ai/v1", trustedBaseUrl = "https://api.moonshot.ai/v1")) != null)
    val kimiCatalog = """{"data":[{"id":"kimi-k2.6"},{"id":"kimi-k3"},{"id":"kimi-k3.1-pro"},{"id":"custom"}]}"""
    check(parseApiCatalogModels(kimi.provider, kimiCatalog).map { it.id }.toSet() == moonshotModels)
    check(parseApiCatalogModels("mimo", """{"data":[{"id":"mimo-v2.6-pro"},{"id":"mimo-v2.5"}]}""").single().id == "mimo-v2.6-pro")
    val nullable = """{"choices":[{"delta":{"tool_calls":null,"reasoning_content":"thought"}}]}"""
    check(ChatStreamDecoder(false).accept(nullable).single() is StreamEvent.Failure)
    val mimo = ChatStreamDecoder(false, "mimo")
    check(mimo.accept(nullable) == listOf(StreamEvent.Reasoning("thought")))
    check(mimo.accept("""{"choices":[{"delta":{"content":"body"},"finish_reason":"stop"}]}""") == listOf(StreamEvent.Content("body")))
    check(mimo.accept("""{"choices":[],"usage":{"total_tokens":3}}""").isEmpty())
    check(mimo.accept("[DONE]") == listOf(StreamEvent.Done))
    check(ChatStreamDecoder(false, "mimo").accept("""{"choices":[{"delta":{"tool_calls":[{"id":"tool"}]}}]}""").single() is StreamEvent.Failure)
    check(ChatStreamDecoder(false, "mimo").let { it.accept(nullable); it.endOfInput().single() is StreamEvent.Failure })
    val option = ApiConfig(provider = "openai", baseUrl = "https://api.openai.com/v1", model = "gpt-4o-mini", temperature = 0.4)
    val configuredTurns = requestContextTurns(listOf(ChatTurn("user", "current")), "project", "priority", listOf("memory"), "supplement")
    check(configuredTurns[0].content.contains("priority") && configuredTurns[1].content.contains("以项目指令为准") &&
        configuredTurns[2].content.contains("memory") && configuredTurns.size == 4)
    check(buildChatRequestBody(option, configuredTurns).getString("temperature") == "0.4")
    check(!buildChatRequestBody(option.copy(model = "gpt-5.4-mini"), configuredTurns).has("temperature"))
    check(!buildChatRequestBody(option.copy(provider = "custom"), configuredTurns).has("temperature"))
    check(ConversationSettings.decode(ConversationSettings(false, "supplement", 0.4).encode()) == ConversationSettings(false, "supplement", 0.4))
    val captured = GenerationRequest(GenerationTarget.of(option), configuredTurns, "current", ThinkingEffort.Auto, null, 0.4, false,
        outgoingConsent(option, configuredTurns, "priority", listOf("memory"), "supplement"))
    check(captured.options(option.copy(temperature = 1.2)).temperature == 0.4)
    check(runCatching { captured.options(option.copy(connectionId = "changed")) }.isFailure)
    println("PASS: Kimi two-turn provenance and fixed host, MiMo nullable tools and terminal frames, snapshot instruction order and temperature")
    println("PASS: consent covers unchanged or reduced scope, rejects new sources/accounts, ignores model-only changes")
    println("PASS: provider migration/isolation/clear across restart; provider-specific payloads; SSE mixed and whitespace deltas; search query, URL, success/empty/error fixtures")
}
