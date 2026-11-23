package com.dspro.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.File
import java.io.BufferedReader
import java.net.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import java.util.concurrent.atomic.AtomicReference

data class ChatTurn(val role: String, val content: String, val imageBase64: String? = null, val imageMime: String = "image/jpeg", val quotedText: String? = null, val reasoningContent: String? = null, val protocolTarget: String? = null)

sealed interface StreamEvent {
    data class Content(val text: String) : StreamEvent
    data class Reasoning(val text: String) : StreamEvent
    data class Failure(val message: String) : StreamEvent
    data object Done : StreamEvent
}

interface ChatClient {
    fun stream(turns: List<ChatTurn>): Flow<StreamEvent>
}

internal fun openApiConnection(url: URL): HttpURLConnection =
    (if (url.protocol == "http" && url.host == "127.0.0.1") url.openConnection(Proxy.NO_PROXY)
    else url.openConnection()) as HttpURLConnection

class DeepSeekClient(
    private val config: ApiConfig,
    private val openConnection: (URL) -> HttpURLConnection = ::openApiConnection,
) : ChatClient {

    suspend fun completeTelegraphic(
        systemPrompt: String,
        userText: String,
        imageBase64: String? = null,
        maxTokens: Int = 300,
        temperature: Float = 0.2f,
        lowDetailImage: Boolean = false,
    ): Result<String> = runCompletion { target, active ->
        require(maxTokens in 1..TELEGRAPHIC_MAX_OUTPUT_TOKENS && temperature in 0f..2f &&
            (imageBase64?.length ?: 0) <= 2_000_000)
        val payload = buildTelegraphicBody(target, systemPrompt, userText, imageBase64, maxTokens, temperature, lowDetailImage)
        completeJson(target, active, payload, readTimeout = 15_000)
    }

    internal suspend fun completeMainDistill(
        systemPrompt: String,
        userText: String,
        images: List<String>,
        maxTokens: Int,
        lowDetail: Boolean,
    ): Result<String> = mainDistill(systemPrompt, userText, images, maxTokens, lowDetail, streaming = false)
        .map(DistillCompletion::text)

    internal suspend fun completeMediaDistill(
        systemPrompt: String,
        userText: String,
        images: List<String>,
        maxTokens: Int,
        lowDetail: Boolean,
    ): Result<DistillCompletion> = mainDistill(systemPrompt, userText, images, maxTokens, lowDetail, streaming = !lowDetail)

    private suspend fun mainDistill(
        systemPrompt: String, userText: String, images: List<String>, maxTokens: Int, lowDetail: Boolean, streaming: Boolean,
    ): Result<DistillCompletion> = runCompletion(useFastModel = false) { target, active ->
        require(maxTokens in 1..MAIN_DISTILL_MAX_OUTPUT_TOKENS && images.size <= 4 && images.all { it.length in 1..4_000_000 })
        val payload = buildTelegraphicBody(target, systemPrompt, userText, images.firstOrNull(),
            maxTokens, 0.2f, lowDetail, images.drop(1), fullDetailImages = !lowDetail)
        if (streaming && target.protocol != ApiProtocol.GEMINI_NATIVE) payload.put("stream", true)
        completionPost(target, active, payload, 120_000, streaming) { reader ->
            if (streaming && !reader.startsWithJson()) {
                val decoder = ChatStreamDecoder(target.protocol, target.provider, acceptOutputLimit = true)
                val content = StringBuilder()
                readChatStream(reader, decoder) { event ->
                    when (event) {
                        is StreamEvent.Content -> {
                            check(content.length + event.text.length <= COMPLETION_CHAR_LIMIT) { "主脑回复过大" }
                            content.append(event.text)
                        }
                        is StreamEvent.Failure -> error(event.message)
                        else -> Unit
                    }
                }
                DistillCompletion(content.toString(), decoder.wasTruncated)
            } else decodeCompletion(target.protocol, reader.readCompletion(), "主脑", acceptOutputLimit = true)
        }
    }

    @OptIn(InternalCoroutinesApi::class)
    private suspend fun <T> runCompletion(
        useFastModel: Boolean = true,
        action: suspend (ApiConfig, AtomicReference<HttpURLConnection?>) -> T,
    ): Result<T> = withContext(Dispatchers.IO) {
        val target = telegraphicConfig(if (useFastModel) config else config.copy(fastModel = ""))
        val active = AtomicReference<HttpURLConnection?>(null)
        val coroutine = currentCoroutineContext()
        val cancelHook = coroutine.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause is CancellationException) active.getAndSet(null)?.disconnect()
        }
        try {
            check(target.protocol != ApiProtocol.CHATGPT_RESPONSES)
            requestConfigError(target)?.let { error(it) }
            val response = action(target, active)
            coroutine.ensureActive()
            Result.success(response)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            coroutine.ensureActive()
            Result.failure(error)
        } finally {
            cancelHook.dispose()
            active.getAndSet(null)?.disconnect()
        }
    }

    private suspend fun completeJson(
        target: ApiConfig, active: AtomicReference<HttpURLConnection?>, payload: JSONObject, readTimeout: Int,
    ): String = completionPost(target, active, payload, readTimeout, streaming = false) {
        decodeTelegraphicResponse(target.protocol, it.readCompletion())
    }

    private suspend fun <T> completionPost(
        target: ApiConfig,
        active: AtomicReference<HttpURLConnection?>,
        payload: JSONObject,
        readTimeout: Int,
        streaming: Boolean,
        read: suspend (BufferedReader) -> T,
    ): T {
        val url = if (target.protocol == ApiProtocol.GEMINI_NATIVE && !streaming)
            target.endpoint.substringBefore(":streamGenerateContent") + ":generateContent" else target.endpoint
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        val coroutine = currentCoroutineContext()
        val connection = openConnection(URL(url))
        active.set(connection)
        try {
            coroutine.ensureActive()
            connection.apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                this.readTimeout = readTimeout
                doOutput = true
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", if (streaming) "text/event-stream" else "application/json")
                if (streaming) setRequestProperty("Accept-Encoding", "identity")
                applyApiHeaders(target)
                setFixedLengthStreamingMode(bytes.size)
            }
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val body = try {
                    connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { input ->
                        val buffer = CharArray(512)
                        var size = 0
                        while (size < buffer.size) {
                            coroutine.ensureActive()
                            val count = input.read(buffer, size, buffer.size - size)
                            if (count < 0) break
                            size += count
                        }
                        String(buffer, 0, size)
                    }.orEmpty()
                } catch (_: java.io.IOException) {
                    ""
                }
                val key = target.apiKey.trim()
                val detail = if (key.isEmpty()) body else body.replace(key, "[已隐藏]")
                throw TelegraphicHttpException(code, detail.trim().ifBlank { parseError(code) })
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { read(it) }
        } finally {
            if (active.compareAndSet(connection, null)) connection.disconnect()
        }
    }

    @OptIn(InternalCoroutinesApi::class)
    override fun stream(turns: List<ChatTurn>): Flow<StreamEvent> = flow {
        if (config.provider == "chatgpt") {
            emit(StreamEvent.Failure("ChatGPT 订阅必须使用专用授权连接"))
            return@flow
        }
        requestConfigError(config)?.let {
            emit(StreamEvent.Failure(it))
            return@flow
        }
        val body = try {
            turns.forEach { turn -> turn.imageBase64?.let { image ->
                imageRequestError(config, turn.imageMime, image.length)?.let { throw IllegalArgumentException(it) }
            } }
            when (config.protocol) {
                ApiProtocol.CLAUDE_MESSAGES -> buildClaudeRequestBody(config, turns)
                ApiProtocol.GEMINI_NATIVE -> buildGeminiRequestBody(config, turns)
                else -> buildChatRequestBody(config, turns)
            }
        } catch (error: IllegalArgumentException) {
            emit(StreamEvent.Failure(error.message ?: "消息或图片不符合当前模型的要求"))
            return@flow
        }

        var connection: HttpURLConnection? = null
        val activeConnection = AtomicReference<HttpURLConnection?>(null)
        val cancelHook = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause is CancellationException) activeConnection.getAndSet(null)?.disconnect()
        }
        try {
            connection = openConnection(URL(config.endpoint)).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 180_000
                doOutput = true
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Connection", "keep-alive")
                applyApiHeaders(config)
            }
            activeConnection.set(connection)
            currentCoroutineContext().ensureActive()
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = connection.responseCode
            if (code !in 200..299) {
                emit(StreamEvent.Failure(parseError(code)))
                return@flow
            }

            val reader = connection.inputStream.bufferedReader(Charsets.UTF_8)
            val decoder = ChatStreamDecoder(config.protocol, config.provider)
            reader.use { readChatStream(it, decoder) { event -> emit(event) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            emit(StreamEvent.Failure("网络请求失败，请检查连接后重试"))
        } finally {
            cancelHook.dispose()
            activeConnection.getAndSet(null)?.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    private fun parseError(code: Int): String {
        return when (code) {
            401 -> "API Key 无效，请检查后重试"
            403 -> "当前账号无权访问该服务或模型"
            402 -> "账户余额不足，请先充值"
            429 -> "请求太频繁，请稍后再试"
            else -> "请求失败（HTTP $code）"
        }
    }
}

private const val COMPLETION_CHAR_LIMIT = 128 * 1024

private fun BufferedReader.startsWithJson(): Boolean {
    mark(256)
    var first = read()
    var remaining = 254
    while (first >= 0 && first.toChar().isWhitespace() && remaining-- > 0) first = read()
    reset()
    return first == '{'.code
}

private suspend fun BufferedReader.readCompletion(): String {
    val buffer = CharArray(4096)
    return buildString {
        while (true) {
            currentCoroutineContext().ensureActive()
            val size = read(buffer)
            if (size < 0) break
            check(length + size <= COMPLETION_CHAR_LIMIT) { "整理回复过大" }
            append(buffer, 0, size)
        }
    }
}

private suspend fun readChatStream(
    reader: BufferedReader, decoder: ChatStreamDecoder, emit: suspend (StreamEvent) -> Unit,
) {
    val data = StringBuilder()
    suspend fun dispatch() {
        if (data.isNotBlank()) decoder.accept(data.toString()).forEach { emit(it) }
        data.clear()
    }
    while (!decoder.isFinished) {
        currentCoroutineContext().ensureActive()
        val line = reader.readLine() ?: break
        if (line.isEmpty()) {
            dispatch()
        } else if (line.startsWith("data:")) {
            val offset = if (line.startsWith("data: ")) 6 else 5
            check(data.length + line.length - offset <= COMPLETION_CHAR_LIMIT) { "流式响应事件过大" }
            if (data.isNotEmpty()) data.append('\n')
            data.append(line, offset, line.length)
        }
    }
    dispatch()
    decoder.endOfInput().forEach { emit(it) }
}
