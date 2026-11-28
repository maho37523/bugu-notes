package com.dspro.android.data

import org.json.JSONObject

internal sealed interface InspirationScope {
    data class CurrentGroup(val folderId: String? = null) : InspirationScope
    data object AllNotes : InspirationScope
    data object None : InspirationScope
}

internal data class WorkspaceHarnessRequest(
    val projectId: String?,
    val creationId: String,
    val scope: InspirationScope = InspirationScope.CurrentGroup(),
) {
    val consentScope get() = "workspace-harness:" + when (scope) {
        InspirationScope.AllNotes -> "all-notes"
        InspirationScope.None -> "none"
        is InspirationScope.CurrentGroup -> scope.folderId?.let { "folder:$it" }
            ?: (projectId?.let { "project:$it" } ?: "unfiled")
    }
}

internal enum class WorkspaceTool(val wireName: String, val fields: Set<String>) {
    Overview("get_current_project_overview", setOf("page")),
    Search("search_workspace_notes", setOf("query", "page")),
    Read("read_note_content", setOf("noteId")),
    Create("create_workspace_note", setOf("title", "content", "folderId"));

    companion object {
        fun fromWireName(name: String) = if (name == "search_notes") Search else entries.firstOrNull { it.wireName == name }
    }
}

internal data class WorkspaceCall(val tool: WorkspaceTool, val args: JSONObject) {
    fun text(key: String, limit: Int): String =
        requireNotNull(args.opt(key) as? String).also { require(it.isNotBlank() && it.length <= limit) }

    fun page(): Int {
        if (!args.has("page")) return 0
        val raw = requireNotNull(args.opt("page") as? Number).toDouble()
        require(raw in 0.0..100_000.0 && raw == raw.toInt().toDouble())
        return raw.toInt()
    }
}

internal const val MAX_TOOL_STEPS = 5
internal const val HARNESS_MARKER = "<harness_call"
internal const val HARNESS_CLOSE = "</harness_call>"
internal const val MAX_HARNESS_FRAME_SIZE = 64_000
private const val OPEN = "$HARNESS_MARKER>"

internal data class ToolCall(val tool: WorkspaceTool, val argsJson: String) {
    fun workspaceCall() = WorkspaceCall(tool, JSONObject(argsJson))
    fun envelope() = "$OPEN{\"tool\":\"${tool.wireName}\",\"args\":$argsJson}$HARNESS_CLOSE"
}

// Android's JSONObject also accepts JavaScript syntax. The text protocol accepts only JSON
// strings, numbers, booleans and null in arguments, with at most three named arguments.
private const val quoted = """"(?:[^"\\\x00-\x1F]++|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+""""
private const val whitespace = """[ \t\n\r]*"""
private const val number = """-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?"""
private const val scalar = "(?:$quoted|$number|true|false|null)"
private const val argument = "$quoted$whitespace:$whitespace$scalar"
private const val args = "\\{$whitespace(?:$argument(?:$whitespace,$whitespace$argument){0,2})?$whitespace\\}"
private val strictCall = Regex(
    "\\{$whitespace(?:\"tool\"$whitespace:$whitespace$quoted$whitespace,$whitespace\"args\"$whitespace:$whitespace$args|" +
        "\"args\"$whitespace:$whitespace$args$whitespace,$whitespace\"tool\"$whitespace:$whitespace$quoted)$whitespace\\}",
)

internal fun parseHarnessToolCall(text: String): ToolCall? = runCatching {
    val trimmed = text.trim()
    require(trimmed.length <= MAX_HARNESS_FRAME_SIZE && trimmed.startsWith(OPEN, ignoreCase = true) && trimmed.endsWith(HARNESS_CLOSE, ignoreCase = true))
    val body = trimmed.substring(OPEN.length, trimmed.length - HARNESS_CLOSE.length).trim()
    require(runCatching { strictCall.matches(body) }.getOrDefault(false))
    val json = JSONObject(body)
    require(json.keys().asSequence().toSet() == setOf("tool", "args"))
    val tool = requireNotNull(WorkspaceTool.fromWireName(json.getString("tool")))
    val args = json.getJSONObject("args")
    require(args.keys().asSequence().all { it in tool.fields })
    ToolCall(tool, args.toString())
}.getOrNull()

internal fun parseWorkspaceCall(text: String): WorkspaceCall? = parseHarnessToolCall(text)?.workspaceCall()
