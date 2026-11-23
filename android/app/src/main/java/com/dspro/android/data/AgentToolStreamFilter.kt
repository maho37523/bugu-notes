package com.dspro.android.data

import org.json.JSONObject

/** Keeps potential protocol prefixes and frames out of the visible stream. */
internal class AgentToolStreamFilter(private val parseNested: Boolean = true) {
    private val prefix = StringBuilder()
    private val frame = StringBuilder()
    private var closingTag: String? = null
    private var endMatch = 0
    private var overflow = false
    private val parsed = mutableListOf<ToolCall>()

    var malformed = false
        private set
    val calls: List<ToolCall> get() = if (malformed) emptyList() else parsed
    val call: ToolCall? get() = calls.singleOrNull()

    fun push(chunk: String): String = buildString {
        for (char in chunk) {
            val end = closingTag
            if (end != null) {
                if (!overflow) {
                    frame.append(char)
                    if (frame.length > MAX_HARNESS_FRAME_SIZE) {
                        frame.clear()
                        overflow = true
                    }
                }
                val normalized = char.lowercaseChar().normalizedPipe()
                endMatch = when {
                    normalized == end[endMatch] -> endMatch + 1
                    normalized == '<' -> 1
                    else -> 0
                }
                if (endMatch == end.length) {
                    val calls = if (overflow) emptyList() else runCatching { parseFrame(frame.toString()) }.getOrDefault(emptyList())
                    if (calls.isEmpty() || parsed.size + calls.size > MAX_TOOL_STEPS ||
                        end == HARNESS_CLOSE && parsed.isNotEmpty()
                    ) malformed = true else parsed += calls
                    closingTag = null
                    endMatch = 0
                    overflow = false
                    frame.clear()
                }
            } else if (prefix.isNotEmpty() || char == '<') {
                prefix.append(char)
                val candidate = prefix.toString().lowercase().replace('｜', '|')
                val tag = tagNames.firstOrNull { candidate == "$it>" || candidate == "$it " || candidate == "$it\t" ||
                    candidate == "$it\n" || candidate == "$it\r" }
                when {
                    tagNames.any { candidate == "$it/" } -> Unit
                    tagNames.any { candidate == "$it/>" } -> {
                        malformed = true
                        prefix.clear()
                    }
                    tag != null -> {
                        if (tag.startsWith("</")) {
                            malformed = true
                            if (char != '>') closingTag = ">"
                        } else {
                            closingTag = "</${tag.drop(1)}>"
                            frame.append(prefix)
                        }
                        prefix.clear()
                    }
                    tagNames.any { it.startsWith(candidate) } -> Unit
                    else -> {
                        // The last character may start a new candidate.
                        if (char == '<') append(prefix.substring(0, prefix.length - 1)) else append(prefix)
                        prefix.clear()
                        if (char == '<') prefix.append(char)
                    }
                }
            } else append(char)
        }
    }

    fun finish(): String {
        val tail = prefix.toString()
        prefix.clear()
        if (closingTag != null || tail.length > 1 && tail != "</") malformed = true
        return if (malformed) "" else tail
    }

    private fun parseFrame(raw: String): List<ToolCall> {
        val name = raw.drop(1).takeWhile { it != '>' && !it.isWhitespace() }.lowercase().replace('｜', '|')
        return when (name) {
            "harness_call" -> listOfNotNull(parseHarnessToolCall(raw))
            "tool_call", "function_calls" -> listOfNotNull(parseToolBody(raw.substringAfter('>').substringBeforeLast("</").trim()))
                .ifEmpty {
                    if (!parseNested) return emptyList()
                    val nested = AgentToolStreamFilter(parseNested = false)
                    if (nested.push(raw.substringAfter('>').substringBeforeLast("</")).isBlank() && nested.finish().isBlank())
                        nested.calls else emptyList()
                }
            "|dsml|calls", "|dsml|invoke" -> parseDsml(raw, name)
            else -> emptyList()
        }
    }

    private fun parseToolBody(body: String): ToolCall? = runCatching {
        parseHarnessToolCall("<harness_call>$body</harness_call>") ?: run {
            val json = JSONObject(body)
            val tool = json.optString("name")
            val arguments = json.opt("arguments") ?: json.opt("parameters") ?: json.opt("args") ?: JSONObject()
            normalizedCall(tool, arguments.toString())
        }
    }.getOrNull()

    private fun parseDsml(raw: String, name: String): List<ToolCall> {
        val body = if (name == "|dsml|calls") raw.substringAfter('>').substringBeforeLast("</") else raw
        val matches = invokeTag.findAll(body).toList()
        if (matches.isEmpty() || invokeTag.replace(body, "").isNotBlank()) return emptyList()
        return matches.map { invocation ->
            val tool = attribute(invocation.groupValues[1], "name") ?: return emptyList()
            val parameters = invocation.groupValues[2]
            val parts = parameterTag.findAll(parameters).toList()
            if (parameterTag.replace(parameters, "").isNotBlank()) return emptyList()
            val args = if (parts.size == 1 && attribute(parts[0].groupValues[1], "name") == "args") {
                val part = parts.single()
                val value = part.groupValues[2].trim().decodeXml()
                if (value.startsWith('"')) JSONObject("{\"args\":$value}").optString("args") else value
            } else {
                val json = JSONObject()
                for (part in parts) {
                    val attributes = part.groupValues[1]
                    val key = attribute(attributes, "name") ?: return emptyList()
                    if (json.has(key)) return emptyList()
                    val value = part.groupValues[2].decodeXml()
                    json.put(key, if (attribute(attributes, "string") == "false")
                        JSONObject("{\"value\":${value.trim()}}").get("value") else value)
                }
                json.toString()
            }
            normalizedCall(tool, args) ?: return emptyList()
        }
    }

    private fun normalizedCall(tool: String, args: String): ToolCall? {
        val wire = WorkspaceTool.fromWireName(tool)?.wireName ?: return null
        return parseHarnessToolCall("<harness_call>{\"tool\":\"$wire\",\"args\":$args}</harness_call>")
    }

    private fun attribute(raw: String, name: String): String? =
        attributes.findAll(raw).firstOrNull { it.groupValues[1].equals(name, ignoreCase = true) }
            ?.groupValues?.get(3)?.decodeXml()

    private companion object {
        val tagNames = listOf("harness_call", "tool_call", "function_calls", "|dsml|calls", "|dsml|invoke", "|dsml|parameter")
            .flatMap { listOf("<$it", "</$it") }
        val invokeTag = Regex("""<[|｜]DSML[|｜]invoke\b([^>]*)>([\s\S]*?)</[|｜]DSML[|｜]invoke>""", RegexOption.IGNORE_CASE)
        val parameterTag = Regex("""<[|｜]DSML[|｜]parameter\b([^>]*)>([\s\S]*?)</[|｜]DSML[|｜]parameter>""", RegexOption.IGNORE_CASE)
        val attributes = Regex("""(?:^|\s)([\w-]+)\s*=\s*(["'])(.*?)\2""")
    }
}

private fun Char.normalizedPipe() = if (this == '｜') '|' else this

private fun String.decodeXml() = replace("&quot;", "\"").replace("&apos;", "'")
    .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

internal fun sanitizeAgentText(text: String): String = AgentToolStreamFilter().run { push(text) + finish() }
