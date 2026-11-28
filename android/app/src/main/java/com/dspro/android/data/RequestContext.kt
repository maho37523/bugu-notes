package com.dspro.android.data

/** Neither the request snapshot nor its routing identity contains a credential. */
internal data class GenerationTarget(val route: String, val model: String, val connectionId: String) {
    companion object {
        fun of(config: ApiConfig) = GenerationTarget(consentDestination(config), config.model, config.connectionId)
    }
}

internal data class GenerationRequest(
    val target: GenerationTarget,
    val turns: List<ChatTurn>,
    val question: String,
    val effort: ThinkingEffort,
    val budget: Int?,
    val temperature: Double?,
    val webSearch: Boolean,
    val consent: SendConsent,
    val advertisedLevels: List<String>? = null,
    val search: CapturedSearch? = null,
    val workspaceHarness: WorkspaceHarnessRequest? = null,
    val inspiration: Boolean = false,
) {
    fun options(config: ApiConfig): ApiConfig {
        require(GenerationTarget.of(config) == target) { "连接或模型已改变" }
        return config.copy(effort = effort, thinkingBudget = budget, temperature = temperature, webSearchEnabled = webSearch, advertisedThinkingLevels = advertisedLevels)
    }
}

internal data class CapturedSearch(val sources: List<Source>, val reference: ChatTurn?)

/** The same request assembly is used by every transport; only the selected scope is supplied. */
internal fun requestContextTurns(
    turns: List<ChatTurn>,
    projectId: String?,
    instructions: String,
    memories: List<String>,
    conversationInstructions: String = "",
): List<ChatTurn> = buildList {
    if (instructions.isNotBlank()) add(ChatTurn("system", "项目指令：\n$instructions"))
    if (conversationInstructions.isNotBlank()) {
        val precedence = if (instructions.isNotBlank()) "若与项目指令冲突，以项目指令为准。\n" else ""
        add(ChatTurn("system", "会话补充指令：\n$precedence$conversationInstructions"))
    }
    if (memories.isNotEmpty()) add(ChatTurn("system", "${if (projectId == null) "全局记忆" else "当前项目记忆"}：\n" + memories.joinToString("\n") { "- $it" }))
    addAll(turns)
}
