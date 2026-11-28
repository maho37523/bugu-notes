package com.dspro.android.data.notes

import java.util.UUID

/**
 * Pure Kotlin block model for mixed text/image note bodies (no Android dependencies).
 */
internal sealed class NoteDocBlock {
    abstract val id: String

    data class TextBlock(override val id: String, val text: String) : NoteDocBlock()

    data class ImageBlock(
        override val id: String,
        val attachmentId: String,
        val alt: String,
        val widthFraction: Float,
        val horizontalBias: Float,
        val alignment: AttachmentAlignment = AttachmentAlignment.LEFT,
        val explicitBias: Float? = null,
    ) : NoteDocBlock() {
        val path: String get() = "attachment:$attachmentId"

        fun clampedWidthFraction(): Float =
            widthFraction.coerceIn(ImageLayoutMath.MIN_WIDTH_FRACTION, ImageLayoutMath.MAX_WIDTH_FRACTION)

        fun clampedBias(): Float = horizontalBias.coerceIn(0f, 1f)
    }
}

internal data class ParagraphDropSlot(
    val textBlockId: String,
    /** Insert after this paragraph index within [textBlockId]; -1 means before the first paragraph. */
    val afterParagraphIndex: Int,
)

internal sealed class ImageDropTarget {
    data class InText(val slot: ParagraphDropSlot) : ImageDropTarget()
    /** Insert before [insertAt] in the block list (after removing the dragged image). */
    data class AtBlockIndex(val insertAt: Int) : ImageDropTarget()
}

internal object NoteBlockDocument {
    private val paragraphSplit = Regex("\n\n+")

    fun parse(raw: String): List<NoteDocBlock> {
        val imageRefs = NoteAttachmentMarkdown.references(raw).filter { it.image }
        if (imageRefs.isEmpty()) {
            return listOf(NoteDocBlock.TextBlock(textBlockId(0), raw))
        }
        val blocks = mutableListOf<NoteDocBlock>()
        var cursor = 0
        var textIndex = 0
        for (ref in imageRefs) {
            if (ref.start > cursor) {
                blocks += NoteDocBlock.TextBlock(textBlockId(textIndex++), raw.substring(cursor, ref.start))
            }
            val fraction = ImageLayoutMath.widthPercentToFraction(ref.widthPercent)
            blocks += NoteDocBlock.ImageBlock(
                id = ref.id,
                attachmentId = ref.id,
                alt = ref.alt,
                widthFraction = fraction,
                horizontalBias = ref.resolvedHorizontalBias(),
                alignment = ref.alignment,
                explicitBias = ref.horizontalBias,
            )
            cursor = ref.end
        }
        if (cursor < raw.length) {
            blocks += NoteDocBlock.TextBlock(textBlockId(textIndex++), raw.substring(cursor))
        }
        return normalizeAdjacentImages(blocks)
    }

    fun serialize(blocks: List<NoteDocBlock>): String = normalizeAdjacentImages(blocks).joinToString(separator = "") { block ->
        when (block) {
            is NoteDocBlock.TextBlock -> block.text
            is NoteDocBlock.ImageBlock -> block.toMarkdown()
        }
    }

    fun insertImageAtCursor(
        blocks: List<NoteDocBlock>,
        targetTextBlockId: String,
        cursorOffset: Int,
        newImage: NoteDocBlock.ImageBlock,
    ): List<NoteDocBlock>? {
        val index = blocks.indexOfFirst { it.id == targetTextBlockId && it is NoteDocBlock.TextBlock }
        if (index < 0) return null
        val textBlock = blocks[index] as NoteDocBlock.TextBlock
        val aligned = alignCursorToParagraphBoundary(textBlock.text, cursorOffset)
        val left = textBlock.text.substring(0, aligned)
        val right = textBlock.text.substring(aligned)
        val result = blocks.toMutableList()
        val replacements = listOf(
            textBlock.copy(text = left),
            newImage.copy(id = newImage.attachmentId),
            NoteDocBlock.TextBlock(newTextId(), right),
        )
        result.removeAt(index)
        result.addAll(index, replacements)
        return normalizeAdjacentImages(mergeAdjacentText(result))
    }

    fun buildParagraphDropSlots(blocks: List<NoteDocBlock>, draggingImageId: String): List<ParagraphDropSlot> {
        val slots = mutableListOf<ParagraphDropSlot>()
        blocks.forEach { block ->
            when (block) {
                is NoteDocBlock.TextBlock -> {
                    val paragraphs = splitParagraphs(block.text)
                    if (paragraphs.size == 1 && paragraphs[0].isEmpty()) {
                        slots += ParagraphDropSlot(block.id, -1)
                    } else {
                        slots += ParagraphDropSlot(block.id, -1)
                        paragraphs.indices.forEach { i -> slots += ParagraphDropSlot(block.id, i) }
                    }
                }
                is NoteDocBlock.ImageBlock -> if (block.id != draggingImageId) Unit
            }
        }
        return slots.distinct()
    }

    fun buildImageDropTargets(blocks: List<NoteDocBlock>, draggingImageId: String): List<ImageDropTarget> {
        val targets = mutableListOf<ImageDropTarget>()
        buildParagraphDropSlots(blocks, draggingImageId).forEach { targets += ImageDropTarget.InText(it) }
        for (insertAt in 0..blocks.size) {
            targets += ImageDropTarget.AtBlockIndex(insertAt)
        }
        return targets
    }

    fun imageBlockIndex(blocks: List<NoteDocBlock>, imageId: String): Int =
        blocks.indexOfFirst { it is NoteDocBlock.ImageBlock && it.id == imageId }

    fun isDropTargetNoOp(blocks: List<NoteDocBlock>, imageId: String, target: ImageDropTarget): Boolean =
        moveImageToDropTarget(blocks, imageId, target) == null

    fun moveImageToBlockIndex(
        blocks: List<NoteDocBlock>,
        imageId: String,
        insertAt: Int,
    ): List<NoteDocBlock>? {
        val merged = moveImageToBlockIndexRaw(blocks, imageId, insertAt) ?: return null
        return merged.takeIf { serialize(merged) != serialize(blocks) }
    }

    fun moveImageToDropTarget(
        blocks: List<NoteDocBlock>,
        imageId: String,
        target: ImageDropTarget,
    ): List<NoteDocBlock>? {
        val moved = when (target) {
            is ImageDropTarget.InText -> moveImageToParagraphSlot(blocks, imageId, target.slot)
            is ImageDropTarget.AtBlockIndex -> moveImageToBlockIndexRaw(blocks, imageId, target.insertAt)
        } ?: return null
        return moved.takeIf { serialize(moved) != serialize(blocks) }
    }

    fun moveImageToParagraphSlot(
        blocks: List<NoteDocBlock>,
        draggingImageId: String,
        targetSlot: ParagraphDropSlot,
    ): List<NoteDocBlock>? {
        val imageIndex = imageBlockIndex(blocks, draggingImageId)
        if (imageIndex < 0) return null
        val image = blocks[imageIndex] as NoteDocBlock.ImageBlock
        val textIndex = blocks.indexOfFirst { it.id == targetSlot.textBlockId && it is NoteDocBlock.TextBlock }
        if (textIndex < 0) return null
        if (targetSlot.afterParagraphIndex == -1 && textIndex == imageIndex + 1) {
            return normalizeAdjacentImages(mergeAdjacentText(blocks))
        }
        val textBlock = blocks[textIndex] as NoteDocBlock.TextBlock
        val body = textBlock.text.trimStart('\r', '\n').trimEnd('\r', '\n')
        val paragraphs = splitParagraphs(body).filter { it.isNotEmpty() }.ifEmpty { listOf("") }
        val splitIndex = (targetSlot.afterParagraphIndex + 1).coerceIn(0, paragraphs.size)
        var leftText = joinParagraphs(paragraphs.subList(0, splitIndex))
        val rightText = joinParagraphs(paragraphs.subList(splitIndex, paragraphs.size))
        if (leftText.isNotEmpty() && rightText.isNotEmpty() && !leftText.endsWith('\n')) {
            leftText += "\n"
        }
        val withoutImage = blocks.filterNot { it is NoteDocBlock.ImageBlock && it.id == draggingImageId }
        val hostIndex = when {
            imageIndex < textIndex -> textIndex - 1
            imageIndex > textIndex -> textIndex
            else -> return null
        }.coerceIn(0, withoutImage.lastIndex)
        val rebuilt = withoutImage.toMutableList()
        rebuilt.removeAt(hostIndex)
        val chunk = listOf(
            NoteDocBlock.TextBlock(textBlock.id, leftText),
            image,
            NoteDocBlock.TextBlock(newTextId(), rightText),
        )
        rebuilt.addAll(hostIndex, chunk)
        return normalizeAdjacentImages(mergeAdjacentText(rebuilt))
    }

    private fun moveImageToBlockIndexRaw(
        blocks: List<NoteDocBlock>,
        imageId: String,
        insertAt: Int,
    ): List<NoteDocBlock>? {
        val idx = imageBlockIndex(blocks, imageId)
        if (idx < 0) return null
        if (insertAt == idx || insertAt == idx + 1) return null
        val image = blocks[idx] as NoteDocBlock.ImageBlock
        val without = blocks.toMutableList().also { it.removeAt(idx) }
        var at = insertAt
        if (at > idx) at--
        at = at.coerceIn(0, without.size)
        without.add(at, image)
        return normalizeAdjacentImages(without)
    }

    fun stepMoveImage(blocks: List<NoteDocBlock>, imageId: String, direction: Int): List<NoteDocBlock>? {
        if (direction !in listOf(-1, 1)) return null
        val steps = expandSteps(blocks)
        val imageIndex = steps.indexOfFirst { it is StepImage && it.id == imageId }
        if (imageIndex < 0) return null
        val target = imageIndex + direction
        if (target !in steps.indices) return null
        if (steps[target] is StepImage && direction == -1) {
            // Swap with adjacent image: still one step
        }
        val mutable = steps.toMutableList()
        val moving = mutable.removeAt(imageIndex)
        mutable.add(target, moving)
        return normalizeAdjacentImages(collapseSteps(mutable))
    }

    fun imageBlockIdAtOffset(raw: String, offset: Int): String? =
        NoteAttachmentMarkdown.references(raw)
            .firstOrNull { it.image && offset in it.start until it.end }
            ?.id

    fun imageMarkdownStart(blocks: List<NoteDocBlock>, imageId: String): Int {
        var offset = 0
        for (block in blocks) {
            when (block) {
                is NoteDocBlock.TextBlock -> offset += block.text.length
                is NoteDocBlock.ImageBlock -> {
                    if (block.id == imageId) return offset
                    offset += block.toMarkdown().length
                }
            }
        }
        return -1
    }

    fun imageReferenceSpan(blocks: List<NoteDocBlock>, imageId: String): Pair<Int, String>? {
        val start = imageMarkdownStart(blocks, imageId)
        if (start < 0) return null
        val image = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().first { it.id == imageId }
        val source = image.toMarkdown()
        return start to source
    }

    fun hasImageBlocks(raw: String): Boolean =
        NoteAttachmentMarkdown.references(raw).any { it.image }

    /** Maps a markdown [offset] to a text block id and inner caret offset for image insertion. */
    fun textAnchorForOffset(blocks: List<NoteDocBlock>, offset: Int): Pair<String, Int>? {
        var cursor = 0
        for (block in blocks) {
            when (block) {
                is NoteDocBlock.TextBlock -> {
                    val end = cursor + block.text.length
                    if (offset <= end) {
                        return block.id to (offset - cursor).coerceIn(0, block.text.length)
                    }
                    cursor = end
                }
                is NoteDocBlock.ImageBlock -> {
                    val span = block.toMarkdown().length
                    if (offset < cursor + span) return null
                    cursor += span
                }
            }
        }
        return blocks.filterIsInstance<NoteDocBlock.TextBlock>().lastOrNull()
            ?.let { it.id to it.text.length }
    }

    fun defaultTextAnchor(blocks: List<NoteDocBlock>): Pair<String, Int>? =
        blocks.filterIsInstance<NoteDocBlock.TextBlock>().lastOrNull()?.let { it.id to it.text.length }

    fun imageBlockFromReference(reference: String): NoteDocBlock.ImageBlock? {
        val trimmed = reference.trim()
        val ref = NoteAttachmentMarkdown.references(trimmed).firstOrNull { it.image }
            ?: NoteAttachmentMarkdown.inlineReferences(trimmed).singleOrNull()?.takeIf { it.image }
            ?: return null
        val fraction = ImageLayoutMath.widthPercentToFraction(ref.widthPercent)
        return NoteDocBlock.ImageBlock(
            id = ref.id,
            attachmentId = ref.id,
            alt = ref.alt,
            widthFraction = fraction,
            horizontalBias = ref.resolvedHorizontalBias(),
            alignment = ref.alignment,
            explicitBias = ref.horizontalBias,
        )
    }

    fun insertImageReference(
        raw: String,
        textBlockId: String,
        cursorOffset: Int,
        reference: String,
    ): String? {
        val image = imageBlockFromReference(reference) ?: return null
        val blocks = parse(raw)
        val updated = insertImageAtCursor(blocks, textBlockId, cursorOffset, image) ?: return null
        return serialize(updated)
    }

    private sealed interface MoveStep
    private data class StepParagraph(val textId: String, val paragraphIndex: Int, val content: String) : MoveStep
    private data class StepImage(val id: String, val block: NoteDocBlock.ImageBlock) : MoveStep

    private fun expandSteps(blocks: List<NoteDocBlock>): List<MoveStep> = buildList {
        blocks.forEach { block ->
            when (block) {
                is NoteDocBlock.TextBlock -> {
                    splitParagraphs(block.text).forEachIndexed { index, paragraph ->
                        add(StepParagraph(block.id, index, paragraph))
                    }
                    if (block.text.isEmpty()) add(StepParagraph(block.id, 0, ""))
                }
                is NoteDocBlock.ImageBlock -> add(StepImage(block.id, block))
            }
        }
    }

    private fun collapseSteps(steps: List<MoveStep>): List<NoteDocBlock> {
        val result = mutableListOf<NoteDocBlock>()
        val paragraphPieces = mutableListOf<String>()

        fun flushParas() {
            result += NoteDocBlock.TextBlock(newTextId(), joinParagraphs(paragraphPieces))
            paragraphPieces.clear()
        }

        steps.forEach { step ->
            when (step) {
                is StepParagraph -> paragraphPieces += step.content
                is StepImage -> {
                    if (paragraphPieces.isNotEmpty()) flushParas()
                    result += step.block
                }
            }
        }
        if (paragraphPieces.isNotEmpty()) flushParas()
        return result
    }

    private fun removeImageBlock(blocks: List<NoteDocBlock>, imageId: String): List<NoteDocBlock>? {
        val index = blocks.indexOfFirst { it is NoteDocBlock.ImageBlock && it.id == imageId }
        if (index < 0) return null
        val result = blocks.toMutableList()
        result.removeAt(index)
        return mergeAdjacentText(result)
    }

    private fun normalizeAdjacentImages(blocks: List<NoteDocBlock>): List<NoteDocBlock> {
        if (blocks.isEmpty()) return listOf(NoteDocBlock.TextBlock(newTextId(), ""))
        val result = mutableListOf<NoteDocBlock>()
        blocks.forEach { block ->
            when (block) {
                is NoteDocBlock.TextBlock -> result += block
                is NoteDocBlock.ImageBlock -> {
                    if (result.lastOrNull() is NoteDocBlock.ImageBlock) {
                        result += NoteDocBlock.TextBlock(newTextId(), "")
                    }
                    result += block.copy(
                        widthFraction = block.clampedWidthFraction(),
                        horizontalBias = block.clampedBias(),
                    )
                }
            }
        }
        if (result.firstOrNull() is NoteDocBlock.ImageBlock) {
            result.add(0, NoteDocBlock.TextBlock(newTextId(), ""))
        }
        if (result.lastOrNull() is NoteDocBlock.ImageBlock) {
            result += NoteDocBlock.TextBlock(newTextId(), "")
        }
        return mergeAdjacentText(result)
    }

    /** Joins former block-flow text neighbours after an image block is removed — single `\n` only. */
    internal fun joinAdjacentBlockTexts(left: String, right: String): String {
        val l = left.trimEnd('\r', '\n')
        val r = right.trimStart('\r', '\n')
        if (l.isEmpty()) return r
        if (r.isEmpty()) return l
        return "$l\n$r"
    }

    fun imageBlockIdForAttachment(blocks: List<NoteDocBlock>, attachmentId: String): String? =
        blocks.filterIsInstance<NoteDocBlock.ImageBlock>().firstOrNull {
            it.id == attachmentId || it.attachmentId == attachmentId
        }?.id

    private fun mergeAdjacentText(blocks: List<NoteDocBlock>): List<NoteDocBlock> {
        if (blocks.isEmpty()) return blocks
        val merged = mutableListOf<NoteDocBlock>()
        blocks.forEach { block ->
            when (block) {
                is NoteDocBlock.ImageBlock -> merged += block
                is NoteDocBlock.TextBlock -> {
                    val last = merged.lastOrNull()
                    if (last is NoteDocBlock.TextBlock) {
                        val joined = joinAdjacentBlockTexts(last.text, block.text)
                        merged[merged.lastIndex] = last.copy(text = joined.trimStart('\r', '\n'))
                    } else {
                        merged += block
                    }
                }
            }
        }
        return merged
    }

    /** Character offsets immediately after each natural paragraph (for layout drop lines). */
    fun replaceImageBlock(
        blocks: List<NoteDocBlock>,
        imageId: String,
        transform: (NoteDocBlock.ImageBlock) -> NoteDocBlock.ImageBlock,
    ): List<NoteDocBlock>? {
        val idx = blocks.indexOfFirst { it is NoteDocBlock.ImageBlock && it.id == imageId }
        if (idx < 0) return null
        val image = blocks[idx] as NoteDocBlock.ImageBlock
        val result = blocks.toMutableList()
        result[idx] = transform(image)
        return normalizeAdjacentImages(result)
    }

    fun withImageWidthFraction(blocks: List<NoteDocBlock>, imageId: String, widthFraction: Float): List<NoteDocBlock>? =
        replaceImageBlock(blocks, imageId) { block ->
            block.copy(widthFraction = widthFraction.coerceIn(ImageLayoutMath.MIN_WIDTH_FRACTION, ImageLayoutMath.MAX_WIDTH_FRACTION))
        }

    fun withImageAlignment(blocks: List<NoteDocBlock>, imageId: String, alignment: AttachmentAlignment): List<NoteDocBlock>? =
        replaceImageBlock(blocks, imageId) { block ->
            val bias = ImageLayoutMath.alignmentToBias(alignment)
            block.copy(alignment = alignment, horizontalBias = bias, explicitBias = null)
        }

    internal fun paragraphInsertOffsets(text: String): List<Int> {
        if (text.isEmpty()) return emptyList()
        val paragraphs = splitParagraphs(text)
        val offsets = mutableListOf<Int>()
        var pos = 0
        paragraphs.forEachIndexed { index, para ->
            pos += para.length
            offsets += pos
            if (index < paragraphs.lastIndex) {
                while (pos < text.length && text[pos] == '\n') pos++
            }
        }
        return offsets
    }

    internal fun splitParagraphs(text: String): List<String> {
        if (text.isEmpty()) return listOf("")
        val chunks = text.split(paragraphSplit)
        val paragraphs = mutableListOf<String>()
        chunks.forEach { chunk ->
            if (chunk.contains('\n')) paragraphs += chunk.split('\n')
            else paragraphs += chunk
        }
        return if (paragraphs.isEmpty()) listOf("") else paragraphs
    }

    private fun joinParagraphs(paragraphs: List<String>): String = paragraphs.joinToString("\n")

    private fun alignCursorToParagraphBoundary(text: String, cursorOffset: Int): Int {
        val safe = cursorOffset.coerceIn(0, text.length)
        if (safe == 0 || safe == text.length) return safe
        val prev = text[safe - 1]
        val next = text[safe]
        if (prev == '\n' || next == '\n') return safe
        val lineStart = text.lastIndexOf('\n', safe - 1) + 1
        val lineEnd = text.indexOf('\n', safe).takeIf { it >= 0 } ?: text.length
        val distToStart = safe - lineStart
        val distToEnd = lineEnd - safe
        return if (distToStart <= distToEnd) lineStart else lineEnd
    }

    private fun textBlockId(index: Int): String = "text-$index"

    private fun newTextId(): String = "text-${UUID.randomUUID()}"

    internal fun NoteDocBlock.ImageBlock.toMarkdown(): String {
        val percent = ImageLayoutMath.fractionToWidthPercent(clampedWidthFraction())
        val bias = explicitBias ?: if (clampedWidthFraction() < 0.99f) clampedBias() else null
        return NoteAttachmentReference(
            start = 0,
            end = 0,
            alt = alt,
            id = attachmentId,
            image = true,
            widthPercent = percent,
            alignment = alignment,
            horizontalBias = bias,
        ).markdown("attachment:$attachmentId", percent, alignment, bias)
    }
}