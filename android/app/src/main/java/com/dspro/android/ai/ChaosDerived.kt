package com.dspro.android.ai

import com.dspro.android.distill.UnifiedNotePayload
import org.json.JSONArray
import org.json.JSONObject

internal data class ChaosDerived(
    val summary: String,
    val send: String,
    val todos: List<String>,
    val tags: List<String>,
    val points: List<String> = emptyList(),
    val title: String? = null,
    val sourceUrl: String? = null,
    val content: String = "",
) {
    fun encode(): String = JSONObject().put("s", summary).put("send", send)
        .put("todos", JSONArray(todos)).put("tags", JSONArray(tags)).put("points", JSONArray(points))
        .apply {
            if (content.isNotBlank()) put("content", content)
            title?.let { put("title", it) }
            sourceUrl?.let { put("sourceUrl", it) }
        }.toString()

    fun toMarkdown(): String = content.ifBlank {
        buildList {
            UnifiedNotePayload.completeIntro(summary).takeIf { it.isNotBlank() }?.let(::add)
            if (points.isNotEmpty()) add(points.joinToString("\n") { "- $it" })
            if (isEmpty() && summary.isNotBlank()) add(summary)
            if (isEmpty() && send.isNotBlank()) add(send)
            if (isEmpty() && todos.isNotEmpty()) add(todos.joinToString("\n") { "- [ ] $it" })
        }.joinToString("\n\n")
    }

    companion object {
        fun parse(text: String): ChaosDerived {
            val json = JSONObject(stripJsonFence(text))
            return ChaosDerived(json.getString("s").trim(), json.getString("send").trim().firstCharacters(600),
                array(json.getJSONArray("todos"), 10), array(json.getJSONArray("tags"), 3),
                json.optJSONArray("points")?.let { values ->
                    (0 until values.length()).map { values.getString(it).trim() }.filter(String::isNotBlank)
                }.orEmpty(), title = json.optString("title").trim().takeIf(String::isNotBlank),
                content = json.optString("content").trim())
        }

        fun parseMedia(
            text: String, sourceUrl: String?, truncated: Boolean, fallbackTitle: String, clean: (String) -> String,
        ): ChaosDerived {
            val content = stripJsonFence(text)
            if (!truncated) return parseMediaJson(JSONObject(content), sourceUrl, clean)
            val draft = if (content.startsWith("```")) content.substringAfter('\n', "").trim() else content
            val structured = draft.startsWith('{')
            val json = if (structured) completeJsonPrefix(draft) ?: JSONObject() else JSONObject()
            val points = json.optJSONArray("points") ?: JSONArray().also { json.put("points", it) }
            if (json.optJSONArray("todos") == null) json.put("todos", JSONArray())
            if (!json.has("send")) json.put("send", "")
            val title = clean(fallbackTitle).ifBlank { "视频笔记" }
            if (!structured) clean(draft).lines().filter(String::isNotBlank).forEach { points.put(it) }
            if (!json.has("s")) json.put("s", "")
            if (clean(json.optString("title")).isBlank()) json.put("title", title)
            return parseMediaJson(json, sourceUrl, clean)
        }

        // The media schema uses strings and arrays. Close containers at the last complete value.
        private fun completeJsonPrefix(content: String): JSONObject? {
            val closers = mutableListOf<Char>()
            var checkpoint = 0
            var suffix = ""
            var previous = ' '
            var quoted = false
            var escaped = false
            var valueString = false
            for ((index, char) in content.withIndex()) {
                if (quoted) {
                    if (escaped) escaped = false
                    else if (char == '\\') escaped = true
                    else if (char == '"') {
                        quoted = false
                        if (valueString) {
                            checkpoint = index + 1
                            suffix = closers.asReversed().joinToString("")
                        }
                        previous = char
                    }
                    continue
                }
                when (char) {
                    '"' -> {
                        quoted = true
                        valueString = previous == ':' || closers.lastOrNull() == ']'
                    }
                    '{' -> closers.add('}')
                    '[' -> closers.add(']')
                    '}', ']' -> {
                        if (closers.lastOrNull() != char) break
                        closers.removeAt(closers.lastIndex)
                        checkpoint = index + 1
                        suffix = closers.asReversed().joinToString("")
                    }
                }
                if (!char.isWhitespace()) previous = char
            }
            return if (checkpoint == 0) null
                else runCatching { JSONObject(content.take(checkpoint) + suffix) }.getOrNull()
        }

        fun recoverableText(value: String?): Pair<String?, String?> {
            cached(value)?.let { return it.title to it.toMarkdown() }
            val old = value?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null to null
            val title = old.opt("title") as? String
            val body = sequenceOf("content", "s", "summary", "send")
                .mapNotNull { old.opt(it) as? String }.firstOrNull(String::isNotBlank)
            return title to body
        }

        fun withSourceUrl(value: String?, url: String?): String? {
            if (url == null) return value
            val data = runCatching { JSONObject(value.orEmpty()) }.getOrElse { JSONObject() }
            return data.put("sourceUrl", url).toString()
        }

        fun sourceUrl(value: String?): String? = value?.let {
            runCatching { (JSONObject(it).opt("sourceUrl") as? String)?.takeIf(String::isNotBlank) }.getOrNull()
        }

        private fun parseMediaJson(json: JSONObject, sourceUrl: String?, clean: (String) -> String): ChaosDerived {
            fun list(key: String) = json.getJSONArray(key).let { values ->
                (0 until values.length()).asSequence().map { singleLine(clean(values.getString(it))) }
                    .filter(String::isNotBlank).toList()
            }
            val title = singleLine(clean(json.getString("title")))
            val summary = singleLine(clean(json.getString("s")))
            require(title.isNotBlank()) { "模型返回的标题为空" }
            return ChaosDerived(summary, clean(json.getString("send")).firstCharacters(600),
                list("todos"), json.optJSONArray("tags")?.let { array(it, 3) }.orEmpty(), list("points"), title, sourceUrl,
                clean(json.optString("content")).trim())
        }

        private fun array(values: JSONArray, limit: Int): List<String> =
            (0 until minOf(values.length(), limit)).map { values.getString(it).trim().firstCharacters(160) }
                .filter { it.isNotBlank() }

        private fun singleLine(value: String): String = value.lineSequence().map(String::trim)
            .filter(String::isNotEmpty).joinToString(" ")

        fun cached(value: String?): ChaosDerived? = value?.let {
            runCatching {
                val json = JSONObject(it)
                if (json.has("title")) parseMediaJson(json, sourceUrl(it)) { value -> value } else parse(it).copy(sourceUrl = sourceUrl(it))
            }.getOrNull()
        }
    }
}
