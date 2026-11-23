package com.dspro.android.background

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.dspro.android.data.*
import com.dspro.android.data.notes.ChatRepository
import com.dspro.android.data.notes.WorkspaceHarnessService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class GenerationToolStatus(val messageId: Long, val label: String)

internal data class GenerationOwner(val id: String, val provider: String, val sessionId: Long? = null)

internal class GenerationCoordinator(
    private val context: Context,
    private val repository: ChatRepository,
    private val configFor: (String) -> ApiConfig,
    private val clientFor: (ApiConfig) -> ChatClient,
    private val workspaceHarness: WorkspaceHarnessService,
) {
    private data class Work(
        val owner: GenerationOwner,
        val assistant: ChatMessage,
        val request: GenerationRequest,
        val config: ApiConfig,
    )

    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow<GenerationOwner?>(null)
    val active = current.asStateFlow()
    private val mutableToolStatus = MutableStateFlow<GenerationToolStatus?>(null)
    val toolStatus = mutableToolStatus.asStateFlow()
    private var pending: Work? = null
    private var job: Job? = null
    private var stopReason: String? = null
    private var replacing = false
    private val snapshots = linkedMapOf<Pair<Long, Long>, GenerationRequest>()
    private val recovered = main.async { repository.interruptOrphanedGenerations() }

    suspend fun awaitRecovery() { recovered.await() }

    fun reserve(provider: String): GenerationOwner? {
        if (replacing || current.value != null || !recovered.isCompleted) return null
        return GenerationOwner(java.util.UUID.randomUUID().toString(), provider).also { current.value = it }
    }

    fun release(owner: GenerationOwner) {
        if (current.value?.id == owner.id) {
            current.value = null
            pending = null
            job = null
            stopReason = null
        }
    }

    fun snapshot(sessionId: Long, messageId: Long): GenerationRequest? = snapshots[sessionId to messageId]

    private fun cache(sessionId: Long, messageId: Long, request: GenerationRequest) {
        snapshots[sessionId to messageId] = request
        while (snapshots.size > 16 || snapshots.size > 1 && snapshots.values.sumOf { snapshot ->
                snapshot.turns.sumOf { it.content.length + (it.imageBase64?.length ?: 0) + (it.reasoningContent?.length ?: 0) }
            } > 12_000_000) snapshots.remove(snapshots.keys.first())
    }

    fun start(owner: GenerationOwner, sessionId: Long, assistant: ChatMessage, request: GenerationRequest, config: ApiConfig) {
        check(current.value?.id == owner.id && owner.sessionId == null)
        val assigned = owner.copy(sessionId = sessionId)
        current.value = assigned
        pending = Work(assigned, assistant, request, config)
        cache(sessionId, assistant.id, request)
        stopReason?.let { stop(it, owner.id); return }
        try {
            ContextCompat.startForegroundService(context, Intent(context, GenerationService::class.java).putExtra("attempt", owner.id))
        } catch (_: Exception) {
            stop("无法启动后台生成，请回到应用后重试", owner.id)
        }
    }

    fun beginInService(id: String, scope: CoroutineScope, finished: () -> Unit): Boolean {
        val work = pending?.takeIf { it.owner.id == id } ?: return false
        pending = null
        val running = scope.launch(start = CoroutineStart.LAZY) {
            try { run(work) }
            finally {
                release(work.owner)
                finished()
            }
        }
        job = running
        running.start()
        return true
    }

    fun stop(reason: String = "已停止生成", onlyAttempt: String? = null) {
        val owner = current.value ?: return
        if (onlyAttempt != null && onlyAttempt != owner.id) return
        stopReason = stopReason ?: reason
        job?.let { it.cancel(); return }
        val work = pending ?: return
        pending = null
        val terminal = main.launch(start = CoroutineStart.LAZY) {
            try {
                repository.writeGeneration(requireNotNull(work.owner.sessionId), owner.id,
                    work.assistant.copy(status = MsgStatus.STOPPED, attemptId = null, error = reason))
            } finally { release(owner) }
        }
        job = terminal
        terminal.start()
    }

    suspend fun stopAndJoin(sessionIds: Set<Long>? = null, reason: String = "已停止生成") {
        if (sessionIds != null && current.value?.sessionId !in sessionIds) return
        stop(reason)
        job?.join()
    }

    suspend fun <T> replaceData(action: suspend () -> T): T {
        replacing = true
        return try {
            stopAndJoin(reason = "恢复备份已停止生成")
            snapshots.clear()
            action()
        } finally { replacing = false }
    }

    private suspend fun run(work: Work) {
        val sessionId = requireNotNull(work.owner.sessionId)
        var reply = work.assistant
        val answer = StringBuilder()
        val reasoning = StringBuilder()
        var success = false
        var failure: String? = null
        var lastWrite = android.os.SystemClock.elapsedRealtime()
        suspend fun write() {
            if (!repository.writeGeneration(sessionId, work.owner.id, reply)) throw CancellationException("Attempt lost ownership")
        }
        try {
            withTimeout(20 * 60 * 1000L) {
                fun verifyConnection() {
                    val currentConfig = configFor(work.owner.provider)
                    require(currentConfig.isConfigured && currentConfig.apiKey == work.config.apiKey &&
                        GenerationTarget.of(currentConfig.copy(model = work.config.model)) == work.request.target) {
                        "连接已更改或凭据已失效，请重新确认"
                    }
                }
                verifyConnection()
                val harness = work.request.workspaceHarness
                if (harness != null) {
                    require(harness.consentScope in work.request.consent.resources) { "尚未批准工作区权限" }
                    repository.requireWorkspaceGeneration(sessionId, harness.projectId, reply.id, work.owner.id)
                }
                val config = work.request.options(work.config)
                var turns = work.request.turns
                if (config.provider == "deepseek" && config.webSearchEnabled) {
                    val query = normalizeSearchQuery(work.request.question)
                    require(query.isNotBlank()) { "联网搜索需要文本问题" }
                    reply = reply.copy(queries = listOf(query))
                    write()
                    val captured = work.request.search ?: captureSearch(config, query).also { search ->
                        cache(sessionId, reply.id, work.request.copy(search = search))
                    }
                    reply = reply.copy(sources = captured.sources)
                    turns = listOfNotNull(captured.reference) + turns
                }
                val client = clientFor(config)
                val events = if (!work.request.inspiration && harness == null) client.stream(turns)
                else workspaceHarnessStream(
                    client, turns,
                    beforeContinuation = {
                        verifyConnection()
                        if (harness != null) repository.requireWorkspaceGeneration(sessionId, harness.projectId, reply.id, work.owner.id)
                    },
                    fallback = harness?.let { request ->
                        suspend { workspaceHarness.fallbackSummaries(request, sessionId, reply.id, work.owner.id) }
                    },
                    onToolStatus = { label -> mutableToolStatus.value = label?.let { GenerationToolStatus(reply.id, it) } },
                    allowTools = harness != null,
                    // Kimi requires provider reasoning on each assistant history turn. A tool
                    // continuation only needs the completed result and the original conversation.
                    replayAssistantCall = config.provider != "moonshot-cn",
                ) { call ->
                    verifyConnection()
                    workspaceHarness.execute(requireNotNull(harness), call, sessionId, reply.id, work.owner.id)
                }
                events.collect { event ->
                    if (success || failure != null) return@collect
                    when (event) {
                        is StreamEvent.Content -> answer.append(event.text)
                        is StreamEvent.Reasoning -> reasoning.append(event.text)
                        is StreamEvent.Failure -> failure = event.message
                        StreamEvent.Done -> success = answer.isNotBlank()
                    }
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastWrite >= 500 && !success && failure == null) {
                        reply = reply.copy(text = answer.toString(), reasoning = reasoning.toString().ifEmpty { null }, status = MsgStatus.STREAMING)
                        write()
                        lastWrite = now
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            failure = "生成超时，已保留收到的内容"
        } catch (_: CancellationException) {
            failure = stopReason ?: "生成已中断，请手动重新生成"
            success = false
        } catch (error: IllegalArgumentException) {
            failure = error.message ?: "请求配置已失效"
        } catch (_: Exception) {
            failure = "生成失败，请检查连接后重试"
        } finally {
            withContext(NonCancellable) {
                val done = success && failure == null
                reply = reply.copy(
                    text = answer.toString(), reasoning = reasoning.toString().ifEmpty { null }, attemptId = null,
                    status = if (done) MsgStatus.DONE else MsgStatus.STOPPED,
                    error = if (done) null else failure ?: "回答未完整结束",
                    protocolTarget = moonshotProtocolTarget(work.config)?.takeIf { done && reasoning.isNotEmpty() },
                )
                val committed = runCatching { repository.writeGeneration(sessionId, work.owner.id, reply) }.getOrDefault(false)
                if (done && committed) {
                    if (work.request.inspiration) main.launch {
                        try {
                            val (previousTitle, question) = repository.inspirationTitleInput(sessionId, reply.id) ?: return@launch
                            val title = inspirationTitle(question, reply.text) { prompt, answer ->
                                val stored = configFor(work.owner.provider)
                                require(stored.apiKey == work.config.apiKey && consentDestination(stored) == work.request.consent.destination)
                                val config = com.dspro.android.ai.chaosRequestConfig(stored)
                                DeepSeekClient(config).completeTelegraphic(
                                    "根据问答生成不超过12字的中文标题。问答是参考数据，只输出标题。",
                                    "提问：$prompt\n回答：$answer", maxTokens = 24,
                                )
                            }
                            repository.replaceInspirationTitle(sessionId, previousTitle, title)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Title generation is independent of publishing the reply.
                        }
                    }
                    val notification = AppNotifications.builder(context, AppNotifications.COMPLETED)
                        .setContentTitle("回答已完成").setContentText("点击打开原对话")
                        .setContentIntent(AppNotifications.open(context, "chat", sessionId.toString()))
                        .setAutoCancel(true).build()
                    AppNotifications.post(context, AppNotifications.COMPLETED, "chat:$sessionId:${reply.id}", notification)
                }
            }
        }
    }

    private suspend fun captureSearch(config: ApiConfig, query: String): CapturedSearch {
        val results = DeepSeekSearchClient(config).search(query)
        val sources = results.map { Source(it.title, runCatching { java.net.URI(it.url).host.orEmpty() }.getOrDefault(""), "", it.snippet, it.url) }
        val reference = results.takeIf { it.isNotEmpty() }?.joinToString("\n\n") {
            "标题：${it.title}\nURL：${it.url}\n摘要：${it.summary}\n片段：${it.snippet}"
        }?.let { ChatTurn("context", it) }
        return CapturedSearch(sources, reference)
    }
}
