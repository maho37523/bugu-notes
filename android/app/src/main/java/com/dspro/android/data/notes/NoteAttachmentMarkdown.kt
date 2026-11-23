package com.dspro.android.data.notes

private val attachmentReference = Regex("""(?<!\\)!?\[((?:\\.|[^\\\[\]])*)]\(attachment:([A-Za-z0-9-]+)\)""")
private val inlineCodeOrEscape = Regex("""\\[\\`*_\[\]]|(`+)[^`\n]+\1(?!`)""")
private val widthSuffix = Regex(""" \{bugu-width=(\d{2,3})%\}$""")
private val alignSuffix = Regex(""" \{bugu-align=(left|center|right)\}$""")
private val biasSuffix = Regex(""" \{bugu-bias=([0-9.]+)\}$""")

internal data class NoteAttachmentReference(
    val start: Int,
    val end: Int,
    val alt: String,
    val id: String,
    val image: Boolean,
    val widthPercent: Int,
    val alignment: AttachmentAlignment = AttachmentAlignment.LEFT,
    val horizontalBias: Float? = null,
) {
    fun resolvedHorizontalBias(): Float =
        ImageLayoutMath.resolvedBias(
            ImageLayoutMath.widthPercentToFraction(widthPercent),
            alignment,
            horizontalBias,
        )

    fun markdown(
        destination: String,
        width: Int = widthPercent,
        alignment: AttachmentAlignment = this.alignment,
        bias: Float? = horizontalBias,
    ): String {
        val prefix = if (image) "!" else ""
        val fraction = ImageLayoutMath.widthPercentToFraction(width)
        val layout = ImageLayoutMath.serializeLayout(
            fraction,
            ImageLayoutMath.resolvedBias(fraction, alignment, bias),
        )
        val widthSuffix = if (image && layout.widthPercent < 100) {
            " {bugu-width=${layout.widthPercent}%}"
        } else ""
        val biasSuffix = if (image && layout.horizontalBias != null) {
            " {bugu-bias=${"%.3f".format(layout.horizontalBias).trimEnd('0').trimEnd('.')}}"
        } else ""
        val alignSuffix = if (image && layout.widthPercent < 100 && layout.horizontalBias == null &&
            layout.alignment != AttachmentAlignment.LEFT
        ) {
            " {bugu-align=${layout.alignment.token}}"
        } else ""
        return "$prefix[$alt$widthSuffix$biasSuffix$alignSuffix]($destination)"
    }
}

internal object NoteAttachmentMarkdown {
    fun fence(line: String): Pair<Char, Int>? {
        if (line.takeWhile { it == ' ' || it == '\t' }.length > 3) return null
        val trimmed = line.trimStart()
        val marker = trimmed.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
        val count = trimmed.takeWhile { it == marker }.length
        return if (count >= 3) marker to count else null
    }

    fun isIndentedCode(line: String): Boolean = line.startsWith("    ") || line.startsWith("\t")

    fun inlineReferences(line: String, offset: Int = 0): List<NoteAttachmentReference> {
        if (!line.contains("](attachment:")) return emptyList()
        val code = inlineCodeOrEscape.findAll(line).filter { it.groups[1] != null }.map { it.range }.toList()
        return attachmentReference.findAll(line).mapNotNull { match ->
            if (code.any { it.first <= match.range.last && it.last >= match.range.first }) return@mapNotNull null
            val image = match.value.startsWith('!')
            if (!image && line.getOrNull(match.range.first - 1) == '!') return@mapNotNull null
            val label = match.groupValues[1]
            var tail = label
            var width = 100
            var alignment = AttachmentAlignment.LEFT
            var explicitBias: Float? = null
            if (image) {
                alignSuffix.find(tail)?.let { match ->
                    alignment = AttachmentAlignment.parse(match.groupValues[1])
                    tail = tail.substring(0, match.range.first)
                }
                biasSuffix.find(tail)?.let { match ->
                    explicitBias = ImageLayoutMath.parseBiasToken(match.groupValues[1])
                    tail = tail.substring(0, match.range.first)
                }
                widthSuffix.find(tail)?.let { match ->
                    width = ImageLayoutMath.parseWidthPercent(match.groupValues[1])
                    tail = tail.substring(0, match.range.first)
                }
            }
            NoteAttachmentReference(
                offset + match.range.first,
                offset + match.range.last + 1,
                tail,
                match.groupValues[2],
                image,
                width,
                alignment,
                explicitBias,
            )
        }.toList()
    }

    fun references(source: String): List<NoteAttachmentReference> = buildList {
        var open: Pair<Char, Int>? = null
        var offset = 0
        for (line in source.split('\n')) {
            val marker = fence(line)
            val current = open
            if (current != null) {
                if (marker != null && marker.first == current.first && marker.second >= current.second &&
                    line.trimStart().drop(marker.second).isBlank()) open = null
            } else if (marker != null) open = marker
            else if (!isIndentedCode(line)) addAll(inlineReferences(line, offset))
            offset += line.length + 1
        }
    }

    fun rewrite(source: String, replace: (NoteAttachmentReference) -> String?): String = buildString(source.length) {
        var cursor = 0
        for (ref in references(source)) {
            val replacement = replace(ref) ?: continue
            append(source, cursor, ref.start)
            append(replacement)
            cursor = ref.end
        }
        append(source, cursor, source.length)
    }

    fun withoutImageSizes(source: String): String = rewrite(source) {
        if (it.image) it.markdown("attachment:${it.id}", width = 100, alignment = AttachmentAlignment.LEFT) else null
    }

    fun automaticTitle(source: String): String {
        val withoutImages = rewrite(source) { if (it.image) "" else null }
        return withoutImages.lineSequence()
            .map { it.trim().trimStart('#').trim() }
            .firstOrNull { it.isNotBlank() }.orEmpty().take(40)
    }
}
