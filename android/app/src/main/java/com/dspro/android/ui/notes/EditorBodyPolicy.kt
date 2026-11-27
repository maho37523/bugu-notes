package com.dspro.android.ui.notes

import com.dspro.android.data.notes.NoteAttachmentMarkdown
import com.dspro.android.data.notes.NoteBlockDocument
import com.dspro.android.ui.MarkdownParser

/** Which continuous-paper body host renders the note. */
internal enum class EditorBodyKind {
    /** Compose [BasicTextField] + [PaperMarkdownReadView]; plain Markdown without inline attachments/tables. */
    ComposeMarkdown,
    /** Block-structured text + image layout, drag, and floating capsule chrome. */
    BlockFlow,
    /** Native [MarkdownInput] for GFM tables and non-image attachment spans. */
    LiveNative,
}

internal data class EditorBodyRoute(
    val kind: EditorBodyKind,
    /** Content still requires the native editor while the user stays in edit mode. */
    val requiresNativeWhileEditing: Boolean,
) {
    fun activeKind(isEditing: Boolean, latchedNativeEdit: Boolean): EditorBodyKind = when (kind) {
        EditorBodyKind.BlockFlow -> EditorBodyKind.BlockFlow
        EditorBodyKind.LiveNative -> EditorBodyKind.LiveNative
        EditorBodyKind.ComposeMarkdown ->
            if (isEditing && latchedNativeEdit) EditorBodyKind.LiveNative else EditorBodyKind.ComposeMarkdown
    }

    companion object {
        fun resolve(markdown: String): EditorBodyRoute {
            val hasMarkdownTable = MarkdownSyntaxCore.containsMarkdownTable(markdown)
            val hasNonImageAttachment = markdown.contains("(attachment:") &&
                NoteAttachmentMarkdown.references(markdown).any { !it.image }
            val hasImageBlocks = markdown.contains("](attachment:") && NoteBlockDocument.hasImageBlocks(markdown)
            val blockFlowImages = hasImageBlocks && !hasMarkdownTable
            val rendersRichContent = hasMarkdownTable || (hasNonImageAttachment && !blockFlowImages)
            val kind = when {
                blockFlowImages -> EditorBodyKind.BlockFlow
                rendersRichContent -> EditorBodyKind.LiveNative
                else -> EditorBodyKind.ComposeMarkdown
            }
            return EditorBodyRoute(kind, requiresNativeWhileEditing = rendersRichContent)
        }
    }
}

/** UTF-16 inclusive range inside a single markdown buffer (paragraph blocks or incremental decorate windows). */
internal data class LiveBlock(val start: Int, val end: Int)

internal fun liveBlocks(source: String): List<LiveBlock> {
    val result = mutableListOf<LiveBlock>()
    var start = 0
    var offset = 0
    var fence: Pair<Char, Int>? = null
    for (line in source.split('\n')) {
        val end = (offset + line.length + 1).coerceAtMost(source.length)
        val trimmed = line.trimStart()
        val marker = trimmed.firstOrNull()
        if (MarkdownParser.isFence(line)) {
            val count = trimmed.takeWhile { it == marker }.length
            val opened = fence
            if (opened == null) fence = marker!! to count
            else if (opened.first == marker && count >= opened.second && trimmed.drop(count).isBlank()) fence = null
        }
        if (fence == null && line.isBlank()) {
            if (end > start) result.add(LiveBlock(start, end))
            start = end
        }
        offset = end
    }
    if (start < source.length) result.add(LiveBlock(start, source.length))
    if (source.isEmpty() || source.endsWith("\n\n")) result.add(LiveBlock(source.length, source.length))
    return result
}