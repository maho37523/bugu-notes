package com.dspro.android.distill

/** Normalized capture and AI result, independent of Room's historical column names. */
internal class UnifiedNotePayload(
    title: String,
    summary: String?,
    val content: String,
    coverImagePath: String?,
    val sourceUrl: String? = null,
) {
    val title = oneLine(title).ifBlank { "无标题笔记" }
    val summary = completeIntro(summary.orEmpty())
    val coverImagePath = safeCoverPath(coverImagePath)
    val previewText: String get() = preview(content)

    companion object {
        private const val PREVIEW_LIMIT = 240
        private val whitespace = Regex("""[\s\p{Z}]+""")
        private val sentenceEnd = Regex("""[。！？!?]+[”’」』）"']*|\.[”’」』）"']*(?=\s|$)""")
        private val inlineImage = Regex("""!\[[^\]\n]*]\(([^)\n]+)\)""")
        private val inferencePath = Regex("""grid|subtitle[-_ ]?wall|panorama|distill[-_](visual|post|cover)""", RegexOption.IGNORE_CASE)

        private fun oneLine(text: String) = text.replace(whitespace, " ").trim()

        fun completeIntro(text: String): String {
            val value = oneLine(text)
            val end = sentenceEnd.findAll(value).take(2).lastOrNull()?.range?.last ?: return ""
            return value.substring(0, end + 1)
        }

        fun preview(text: String): String {
            val value = oneLine(text)
            if (value.length <= PREVIEW_LIMIT) return value
            val prefix = value.take(PREVIEW_LIMIT - 1).dropLastWhile(Char::isHighSurrogate).trimEnd()
            val sentence = sentenceEnd.findAll(prefix).lastOrNull()?.range?.last
            return if (sentence != null) prefix.substring(0, sentence + 1) else "$prefix…"
        }

        fun withoutInferenceImages(content: String): String = inlineImage.replace(content) { match ->
            if (inferencePath.containsMatchIn(match.groupValues[1])) "" else match.value
        }.trim()

        fun safeCoverPath(path: String?): String? =
            path?.takeIf { it.isNotBlank() && !inferencePath.containsMatchIn(it) }

        fun storedCoverPath(path: String?, mediaType: String): String? = safeCoverPath(path)?.takeIf {
            // Images already used a single original image before the cover naming convention.
            mediaType == "IMAGE" || it.substringAfterLast('/').startsWith("cover_")
        }
    }
}
