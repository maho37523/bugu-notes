package com.dspro.android.distill

import com.dspro.android.ai.ChaosDerived
import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.ai.stripJsonFence
import com.dspro.android.data.DistillCompletion
import org.json.JSONObject

internal const val MIN_DISTILLED_BODY_LENGTH = 20
internal const val EMPTY_DISTILLED_BODY = "AI 成稿异常，点重试可秒速恢复"

internal object LongContentDraft {
    private val heading = Regex("""^#\s+(.+)$""")
    private val envelopeStart = Regex("""^\{\s*(?:"[^"\n]*"\s*:|$)""")
    private val contentField = Regex(""""content"\s*:\s*"""")
    private val titleField = Regex(""""title"\s*:\s*"""")
    // ICU on Android rejects an unescaped `}` when it is not closing a `{…}` quantifier.
    private val envelopeEnd = Regex("""\s*\}\s*$""")
    private val nextField = Regex("""\s*,\s*"(?:title|content|s|points|todos|tags|send|summary|sourceUrl)"\s*:""")

    fun finish(
        response: DistillCompletion, fallbackTitle: String, sourceUrl: String?, mapExtracts: List<String> = emptyList(),
    ): ChaosDistillResult {
        val draft = parse(response, fallbackTitle, sourceUrl)
        val body = draft.content.takeIf { it.length >= MIN_DISTILLED_BODY_LENGTH }
            ?: mapExtracts.map(::cleanExtract).filter(String::isNotBlank).distinct().joinToString("\n\n")
        if (body.length < MIN_DISTILLED_BODY_LENGTH) return ChaosDistillResult.Failed(EMPTY_DISTILLED_BODY)
        val intro = UnifiedNotePayload.completeIntro(
            body.lineSequence().firstOrNull { it.isNotBlank() && !it.trimStart().startsWith('#') }.orEmpty(),
        )
        return ChaosDistillResult.Done(draft.copy(content = body, summary = intro))
    }

    fun cleanExtract(text: String): String {
        val draft = unwrap(text)
        return if (isEnvelope(draft)) parse(DistillCompletion(draft), "", null).content else cleanBody(draft)
    }

    internal fun parse(response: DistillCompletion, fallbackTitle: String, sourceUrl: String?): ChaosDerived {
        val draft = unwrap(response.text)
        val (title, body) = if (isEnvelope(draft)) {
            val json = runCatching { JSONObject(draft) }.getOrNull()
            val legacy = runCatching {
                ChaosDerived.parseMedia(draft, sourceUrl, response.truncated, fallbackTitle, GeneratedNoteText::cleanDraft)
            }.getOrNull()
            val content = json?.let { it.opt("content") as? String }
                ?: recoverField(draft, contentField)
                ?: legacy?.takeIf { it.points.isNotEmpty() }?.copy(content = "")?.toMarkdown()
            val title = (json?.opt("title") as? String) ?: recoverField(draft, titleField) ?: legacy?.title
            if (legacy != null) {
                return legacy.copy(title = cleanTitle(title, fallbackTitle), content = cleanBody(content.orEmpty()))
            }
            title to content.orEmpty()
        } else {
            val first = draft.substringBefore('\n').trim()
            val rest = draft.substringAfter('\n', "")
            val explicitTitle = heading.matchEntire(first)?.groupValues?.get(1)
                ?: first.takeIf { it.length in 1..80 && rest.startsWith('\n') && it.first() !in "#*-+>\"" }
            explicitTitle to if (explicitTitle == null) draft else rest
        }
        return ChaosDerived("", "", emptyList(), emptyList(), title = cleanTitle(title, fallbackTitle),
            sourceUrl = sourceUrl, content = cleanBody(body))
    }

    private fun cleanTitle(title: String?, fallback: String) =
        GeneratedNoteText.cleanDraft(title.orEmpty()).ifBlank { GeneratedNoteText.cleanDraft(fallback) }

    private fun cleanBody(body: String) = GeneratedNoteText.cleanGeneratedBody(UnifiedNotePayload.withoutInferenceImages(body))

    private fun unwrap(text: String): String {
        val draft = stripJsonFence(text.trim()).trim()
        val firstLine = draft.substringBefore('\n').trim()
        return if (firstLine in setOf("```", "```json", "```markdown", "```md")) {
            draft.substringAfter('\n', "").trim().removeSuffix("```").trimEnd()
        } else draft
    }

    private fun isEnvelope(draft: String) = envelopeStart.containsMatchIn(draft)

    // Retain raw line breaks and unescaped quotes inside a value. Only an envelope delimiter ends it.
    private fun recoverField(text: String, field: Regex): String? {
        val start = field.find(text)?.range?.last?.plus(1) ?: return null
        return buildString {
            var index = start
            while (index < text.length) {
                val char = text[index++]
                if (char == '"') {
                    if (nextField.matchAt(text, index) != null || envelopeEnd.matchAt(text, index) != null) break
                }
                if (char != '\\') {
                    append(char)
                    continue
                }
                if (index == text.length) break
                when (val escape = text[index++]) {
                    '"', '\\', '/' -> append(escape)
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    'b' -> append('\b')
                    'f' -> append('\u000c')
                    'u' -> {
                        val hex = text.substring(index, minOf(index + 4, text.length))
                        if (hex.length != 4) break
                        val code = hex.toIntOrNull(16)
                        if (code == null) append("\\u") else {
                            append(code.toChar())
                            index += 4
                        }
                    }
                    else -> append('\\').append(escape)
                }
            }
        }.dropLastWhile(Char::isHighSurrogate)
    }
}
