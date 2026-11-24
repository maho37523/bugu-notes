package com.dspro.android.data.notes

import com.dspro.android.ui.notes.MarkdownSyntaxCore
import com.dspro.android.data.notes.AttachmentAlignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteBlockDocumentTest {
    private fun img(id: String, width: Int = 100, align: AttachmentAlignment = AttachmentAlignment.LEFT): String {
        val ref = NoteAttachmentMarkdown.inlineReferences("![图](attachment:$id)").single()
        return ref.markdown("attachment:$id", width, align)
    }

    @Test
    fun parseSerializeRoundTripPureText() {
        val raw = "第一段\n\n第二段仍有 **粗体**"
        val blocks = NoteBlockDocument.parse(raw)
        assertEquals(raw, NoteBlockDocument.serialize(blocks))
    }

    @Test
    fun parseSerializePreservesLegacyWidthAndBias() {
        val raw = "头\n\n![图 {bugu-width=50%} {bugu-bias=0.75}](attachment:a1)\n\n尾"
        val once = NoteBlockDocument.serialize(NoteBlockDocument.parse(raw))
        assertEquals(raw, once)
        val image = NoteBlockDocument.parse(raw).filterIsInstance<NoteDocBlock.ImageBlock>().single()
        assertEquals(0.5f, image.widthFraction, 0.001f)
        assertEquals(0.75f, image.horizontalBias, 0.001f)
    }

    @Test
    fun insertImageAtCursorSplitsMidParagraphWithoutLoss() {
        val raw = "前文内容\n\n后文尾巴"
        val blocks = NoteBlockDocument.parse(raw)
        val textId = blocks.filterIsInstance<NoteDocBlock.TextBlock>().single().id
        val splitAt = raw.indexOf("后文")
        val image = NoteDocBlock.ImageBlock("mid", "mid", "图", 1f, 0.5f)
        val updated = NoteBlockDocument.insertImageAtCursor(blocks, textId, splitAt, image)!!
        val serialized = NoteBlockDocument.serialize(updated)
        assertTrue(serialized.startsWith("前文内容"))
        assertTrue(serialized.contains("后文尾巴"))
        assertTrue(serialized.contains("attachment:mid"))
        assertFalse(serialized.contains("前文内容后文"))
        assertNoAdjacentImagesOnly(updated)
    }

    @Test
    fun toggleTaskInBlockFlowPreservesImages() {
        val md = "列首\n- [ ] 任务\n\n${img("a1")}\n\n列尾"
        val blocks = NoteBlockDocument.parse(md)
        val textBefore = blocks.filterIsInstance<NoteDocBlock.TextBlock>().first()
        val toggled = requireNotNull(MarkdownSyntaxCore.toggleTaskAtOffset(textBefore.text, textBefore.text.indexOf("- [ ]")))
        val next = blocks.map {
            if (it is NoteDocBlock.TextBlock && it.id == textBefore.id) it.copy(text = toggled) else it
        }
        val out = NoteBlockDocument.serialize(next)
        assertTrue(out.contains("- [x] 任务"))
        assertTrue(out.contains("attachment:a1"))
        assertEquals(md.indexOf("列尾"), out.indexOf("列尾"))
    }

    @Test
    fun insertImageAtCursorKeepsTextAndInvariant() {
        val blocks = NoteBlockDocument.parse("上\n\n下段文字")
        val textId = blocks.filterIsInstance<NoteDocBlock.TextBlock>().last().id
        val image = NoteDocBlock.ImageBlock(
            id = "new",
            attachmentId = "new",
            alt = "图",
            widthFraction = 1f,
            horizontalBias = 0.5f,
        )
        val mid = "下段".length
        val updated = NoteBlockDocument.insertImageAtCursor(blocks, textId, mid, image)!!
        val serialized = NoteBlockDocument.serialize(updated)
        assertTrue(serialized.contains("上"))
        assertTrue(serialized.contains("下段文字"))
        assertTrue(serialized.contains("attachment:new"))
        assertNoAdjacentImagesOnly(updated)
    }

    @Test
    fun moveImageToParagraphSlot() {
        val md = "段一\n\n段二\n\n${img("a")}\n\n段三"
        val blocks = NoteBlockDocument.parse(md)
        val slots = NoteBlockDocument.buildParagraphDropSlots(blocks, "a")
        val target = slots.first { it.textBlockId != blocks.filterIsInstance<NoteDocBlock.ImageBlock>().single().id && it.afterParagraphIndex == 0 }
        val moved = NoteBlockDocument.moveImageToParagraphSlot(blocks, "a", target)!!
        val text = NoteBlockDocument.serialize(moved)
        assertTrue(text.indexOf("attachment:a") < text.indexOf("段二"))
        assertTrue(text.contains("段一") && text.contains("段三"))
    }

    @Test
    fun insertImageReferenceAtCursor() {
        val text = "段首\n\n段尾"
        val blocks = NoteBlockDocument.parse(text)
        val textId = blocks.filterIsInstance<NoteDocBlock.TextBlock>().first().id
        val ref = img("newid")
        val updated = NoteBlockDocument.insertImageReference(text, textId, 2, ref)
        assertNotNull(updated)
        assertTrue(updated!!.contains("段首"))
        assertTrue(updated.contains("段尾"))
        assertTrue(updated.contains("attachment:newid"))
    }

    @Test
    fun widthChangePreservesAlignment() {
        val md = "![图 {bugu-align=center}](attachment:a)\n\n文"
        val blocks = NoteBlockDocument.parse(md)
        val updated = NoteBlockDocument.withImageWidthFraction(blocks, "a", 0.5f)!!
        val image = updated.filterIsInstance<NoteDocBlock.ImageBlock>().single()
        assertEquals(AttachmentAlignment.CENTER, image.alignment)
        assertEquals(0.5f, image.widthFraction, 0.001f)
    }

    @Test
    fun alignmentChangePreservesWidth() {
        val md = "![图 {bugu-width=60%}](attachment:b)\n\n文"
        val blocks = NoteBlockDocument.parse(md)
        val updated = NoteBlockDocument.withImageAlignment(blocks, "b", AttachmentAlignment.RIGHT)!!
        val image = updated.filterIsInstance<NoteDocBlock.ImageBlock>().single()
        assertEquals(AttachmentAlignment.RIGHT, image.alignment)
        assertEquals(0.6f, image.widthFraction, 0.01f)
    }

    @Test
    fun paragraphInsertOffsetsForMultiParagraphText() {
        val text = "段一\n\n段二\n\n段三"
        val offsets = NoteBlockDocument.paragraphInsertOffsets(text)
        assertEquals(3, offsets.size)
        assertTrue(offsets[0] < offsets[1])
        assertTrue(offsets[1] < offsets[2])
        assertEquals("段一", text.substring(0, offsets[0]).trim())
    }

    @Test
    fun tightTextImageUsesBlockFlowParse() {
        val tight = "段落正文紧贴${img("tight")}继续文字"
        assertTrue(NoteBlockDocument.hasImageBlocks(tight))
        val blocks = NoteBlockDocument.parse(tight)
        val images = blocks.filterIsInstance<NoteDocBlock.ImageBlock>()
        assertEquals(1, images.size)
        assertEquals("tight", images.single().attachmentId)
        assertEquals(tight, NoteBlockDocument.serialize(blocks))
    }

    @Test
    fun mergeAdjacentTextBlocksNeverSticksDangHongParagraphs() {
        val md = "当红\n\n${img("pic")}\n\n当红"
        val blocks = NoteBlockDocument.parse(md)
        val movedHead = NoteBlockDocument.moveImageToDropTarget(
            blocks,
            "pic",
            ImageDropTarget.AtBlockIndex(0),
        )!!
        assertFalse(NoteBlockDocument.serialize(movedHead).contains("当红当红"))
        val reparsed = NoteBlockDocument.splitParagraphs(
            NoteBlockDocument.serialize(movedHead).trim(),
        ).filter { it.contains("当红") }
        assertEquals(2, reparsed.size)

        val movedTail = NoteBlockDocument.moveImageToDropTarget(
            blocks,
            "pic",
            ImageDropTarget.AtBlockIndex(blocks.size),
        )!!
        assertFalse(NoteBlockDocument.serialize(movedTail).contains("当红当红"))
    }

    @Test
    fun joinAdjacentBlockTextsUsesSingleNewline() {
        assertEquals("当红\n当红", NoteBlockDocument.joinAdjacentBlockTexts("当红", "当红"))
        assertEquals("a\nb", NoteBlockDocument.joinAdjacentBlockTexts("a", "b"))
        assertEquals("a\nb", NoteBlockDocument.joinAdjacentBlockTexts("a\n\n", "\n\nb"))
    }

    @Test
    fun imageMiddleInsertRoundTripRestoresSingleNewlineBetweenDangHong() {
        val original = "当红\n当红\n\n${img("pic")}"
        val blocks = NoteBlockDocument.parse(original)
        val imageId = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().single().id
        val textBlock = blocks.filterIsInstance<NoteDocBlock.TextBlock>().first { it.text.contains("当红") }
        val middle = NoteBlockDocument.moveImageToDropTarget(
            blocks,
            imageId,
            ImageDropTarget.InText(ParagraphDropSlot(textBlock.id, 0)),
        )!!
        val backAtEnd = NoteBlockDocument.moveImageToDropTarget(
            middle,
            imageId,
            ImageDropTarget.AtBlockIndex(middle.size),
        )!!
        val serialized = NoteBlockDocument.serialize(backAtEnd)
        assertTrue(serialized.contains("当红\n当红"))
        assertFalse(serialized.contains("当红\n\n当红"))
        assertFalse(serialized.contains("当红当红"))
    }

    @Test
    fun dangHongRecordingDragSequencePreservesSingleNewline() {
        val md = "当红\n当红\n\n${img("pic")}"
        var blocks = NoteBlockDocument.parse(md)
        val imageId = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().single().id
        val textBlock = blocks.filterIsInstance<NoteDocBlock.TextBlock>().first { it.text.contains("当红") }
        val middle = NoteBlockDocument.moveImageToDropTarget(
            blocks,
            imageId,
            ImageDropTarget.InText(ParagraphDropSlot(textBlock.id, 0)),
        )!!
        blocks = NoteBlockDocument.parse(NoteBlockDocument.serialize(middle))
        val imageId2 = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().single().id
        val atHead = NoteBlockDocument.moveImageToDropTarget(
            blocks,
            imageId2,
            ImageDropTarget.AtBlockIndex(0),
        )!!
        val finalText = NoteBlockDocument.serialize(NoteBlockDocument.parse(NoteBlockDocument.serialize(atHead)))
        val bodyOnly = finalText.replace(Regex("!\\[[^\\]]*]\\(attachment:pic\\)"), "")
        assertTrue(bodyOnly.contains("当红\n当红"))
        assertFalse(finalText.contains("当红\n\n当红"))
        assertFalse(finalText.startsWith("\n"))
        assertFalse(finalText.contains("当红当红"))
    }

    @Test
    fun imageAtHeadDropIntoDangHongParagraphGap() {
        val md = "${img("pic")}\n\n当红\n当红"
        val blocks = NoteBlockDocument.parse(md)
        val imageId = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().single().id
        val textBlock = blocks.filterIsInstance<NoteDocBlock.TextBlock>().first { it.text.contains("当红") }

        assertTrue(
            NoteBlockDocument.isDropTargetNoOp(
                blocks,
                imageId,
                ImageDropTarget.InText(ParagraphDropSlot(textBlock.id, -1)),
            ),
        )

        val between = NoteBlockDocument.moveImageToDropTarget(
            blocks,
            imageId,
            ImageDropTarget.InText(ParagraphDropSlot(textBlock.id, 0)),
        )
        assertNotNull(between)
        val movedText = NoteBlockDocument.serialize(between!!)
        assertTrue(movedText.indexOf("attachment:pic") > movedText.indexOf("当红"))
        val firstDang = movedText.indexOf("当红")
        val secondDang = movedText.indexOf("当红", firstDang + 1)
        assertTrue(secondDang > movedText.indexOf("attachment:pic", firstDang))

        val reparsed = NoteBlockDocument.parse(movedText)
        val bodyOnly = movedText.replace(Regex("!\\[[^\\]]*]\\(attachment:pic\\)"), "")
        assertTrue(bodyOnly.contains("当红\n当红"))
        assertFalse(bodyOnly.contains("当红\n\n当红"))
        assertEquals(1, reparsed.filterIsInstance<NoteDocBlock.ImageBlock>().size)
    }

    @Test
    fun imageDroppedBetweenTwoLabeledParagraphsPreservesSingleNewline() {
        val md = "前文\n\n${img("pic")}\n\n第一段\n\n第二段"
        val blocks = NoteBlockDocument.parse(md)
        val imageId = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().single().id
        val host = blocks.filterIsInstance<NoteDocBlock.TextBlock>().first { it.text.contains("第一段") }
        val afterFirst = ParagraphDropSlot(host.id, 0)
        assertFalse(NoteBlockDocument.isDropTargetNoOp(blocks, imageId, ImageDropTarget.InText(afterFirst)))
        val moved = NoteBlockDocument.moveImageToDropTarget(blocks, imageId, ImageDropTarget.InText(afterFirst))
        assertNotNull(moved)
        val text = NoteBlockDocument.serialize(moved!!)
        assertTrue(text.contains("前文"))
        assertTrue(text.indexOf("前文") < text.indexOf("第一段"))
        assertTrue(text.indexOf("第一段") < text.indexOf("attachment:pic"))
        assertTrue(text.indexOf("attachment:pic") < text.indexOf("第二段"))
        assertFalse(text.contains("前文第一段"))
        assertFalse(text.contains("第一段\n\n第二段"))
    }

    @Test
    fun joinAdjacentBlockTextsTreatsLoneNewlinesAsEmpty() {
        assertEquals("当红", NoteBlockDocument.joinAdjacentBlockTexts("\n", "当红"))
        assertEquals("当红", NoteBlockDocument.joinAdjacentBlockTexts("当红", "\n"))
        assertEquals("当红\n当红", NoteBlockDocument.joinAdjacentBlockTexts("当红\n", "\n当红"))
    }

    @Test
    fun dropTargetAtBlockZeroIsNotFilteredWhenImageNotAtHead() {
        val md = "当红\n当红\n\n${img("pic")}"
        val blocks = NoteBlockDocument.parse(md)
        val imageId = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().single().id
        assertFalse(NoteBlockDocument.isDropTargetNoOp(blocks, imageId, ImageDropTarget.AtBlockIndex(0)))
        val moved = NoteBlockDocument.moveImageToDropTarget(blocks, imageId, ImageDropTarget.AtBlockIndex(0))!!
        assertTrue(NoteBlockDocument.serialize(moved).indexOf("attachment:pic") < NoteBlockDocument.serialize(moved).indexOf("当红"))
    }

    @Test
    fun moveImageBeforeFirstBlockAndAfterLastBlock() {
        val md = "当红\n\n${img("pic")}\n\n桑弘"
        val blocks = NoteBlockDocument.parse(md)
        val beforeFirst = NoteBlockDocument.moveImageToDropTarget(
            blocks,
            "pic",
            ImageDropTarget.AtBlockIndex(0),
        )!!
        val beforeText = NoteBlockDocument.serialize(beforeFirst)
        assertTrue(beforeText.indexOf("attachment:pic") < beforeText.indexOf("当红"))
        assertTrue(beforeText.contains("桑弘"))

        val afterLast = NoteBlockDocument.moveImageToDropTarget(
            blocks,
            "pic",
            ImageDropTarget.AtBlockIndex(blocks.size),
        )!!
        val afterText = NoteBlockDocument.serialize(afterLast)
        assertTrue(afterText.indexOf("桑弘") < afterText.indexOf("attachment:pic"))

        val noOp = NoteBlockDocument.moveImageToDropTarget(blocks, "pic", ImageDropTarget.AtBlockIndex(1))
        assertEquals(null, noOp)
    }

    @Test
    fun moveImageIntoMultiParagraphTextMiddle() {
        val md = "第一段\n\n第二段\n\n${img("mid")}\n\n尾段"
        val blocks = NoteBlockDocument.parse(md)
        val textId = blocks.filterIsInstance<NoteDocBlock.TextBlock>().first { it.text.contains("第一段") }.id
        val slot = ParagraphDropSlot(textId, 0)
        val moved = NoteBlockDocument.moveImageToDropTarget(blocks, "mid", ImageDropTarget.InText(slot))!!
        val serialized = NoteBlockDocument.serialize(moved)
        assertTrue(serialized.contains("第一段"))
        assertTrue(serialized.contains("第二段"))
        assertTrue(serialized.indexOf("第一段") < serialized.indexOf("attachment:mid"))
        assertTrue(serialized.indexOf("attachment:mid") < serialized.indexOf("第二段"))
    }

    @Test
    fun moveImageBetweenMultiParagraphSlots() {
        val md = "段一\n\n段二\n\n${img("x")}\n\n段三"
        val blocks = NoteBlockDocument.parse(md)
        val slots = NoteBlockDocument.buildParagraphDropSlots(blocks, "x")
        val target = slots.first { slot ->
            slot.afterParagraphIndex == 0 &&
                blocks.filterIsInstance<NoteDocBlock.TextBlock>().any { it.id == slot.textBlockId && it.text.contains("段一") }
        }
        val moved = NoteBlockDocument.moveImageToParagraphSlot(blocks, "x", target)!!
        val text = NoteBlockDocument.serialize(moved)
        assertTrue(text.indexOf("段一") < text.indexOf("attachment:x"))
        assertTrue(text.indexOf("attachment:x") < text.indexOf("段二"))
        assertTrue(text.contains("段三"))
    }

    @Test
    fun widthFractionSerializeRoundTrip() {
        val md = "![图 {bugu-width=25%}](attachment:w)"
        val image = NoteBlockDocument.parse(md).filterIsInstance<NoteDocBlock.ImageBlock>().single()
        assertEquals(0.25f, image.clampedWidthFraction(), 0.001f)
        val widened = image.copy(widthFraction = 1.05f)
        assertEquals(1f, widened.clampedWidthFraction(), 0.001f)
        val shrunk = image.copy(widthFraction = 0.1f)
        assertEquals(0.25f, shrunk.clampedWidthFraction(), 0.001f)
        assertFalse(NoteBlockDocument.serialize(NoteBlockDocument.parse("![图](attachment:w)")).contains("bugu-width="))
        assertTrue(NoteBlockDocument.serialize(listOf(shrunk)).contains("bugu-width=25%"))
    }

    @Test
    fun stepMoveImageMovesOneStepOnly() {
        val md = "上\n\n${img("a")}\n\n中\n\n${img("b")}\n\n下"
        val blocks = NoteBlockDocument.parse(md)
        val onceDown = NoteBlockDocument.stepMoveImage(blocks, "a", +1)!!
        val textOnce = NoteBlockDocument.serialize(onceDown)
        assertTrue(textOnce.indexOf("attachment:a") > textOnce.indexOf("上"))
        assertTrue(textOnce.indexOf("attachment:a") < textOnce.indexOf("中"))
        val twiceDown = NoteBlockDocument.stepMoveImage(onceDown, "a", +1)!!
        val textTwice = NoteBlockDocument.serialize(twiceDown)
        assertTrue(textTwice.indexOf("attachment:a") > textTwice.indexOf("中"))
        val jumpUp = NoteBlockDocument.stepMoveImage(blocks, "b", -1)!!
        val upText = NoteBlockDocument.serialize(jumpUp)
        assertTrue(upText.indexOf("attachment:b") < upText.indexOf("下"))
        assertTrue(upText.indexOf("attachment:b") > upText.indexOf("中"))
    }

    @Test
    fun blockGlobalCaretRoundTripAcrossMixedBlocks() {
        val md = "前段\n- [ ] 任务\n\n${img("a1")}\n\n后段"
        val blocks = NoteBlockDocument.parse(md)
        val text = blocks.filterIsInstance<NoteDocBlock.TextBlock>().first()
        val local = text.text.indexOf("任务")
        val global = globalOffsetForBlock(blocks, text.id, local)
        val anchor = NoteBlockDocument.textAnchorForOffset(blocks, global)
        assertNotNull(anchor)
        assertEquals(text.id, anchor!!.first)
        assertEquals(local, anchor.second)

        val tail = blocks.filterIsInstance<NoteDocBlock.TextBlock>().last()
        val tailLocal = tail.text.length
        val tailGlobal = globalOffsetForBlock(blocks, tail.id, tailLocal)
        val tailAnchor = NoteBlockDocument.textAnchorForOffset(blocks, tailGlobal)
        assertEquals(tail.id to tailLocal, tailAnchor)
    }

    private fun globalOffsetForBlock(blocks: List<NoteDocBlock>, blockId: String, local: Int): Int {
        var cursor = 0
        blocks.forEach { block ->
            when (block) {
                is NoteDocBlock.TextBlock -> {
                    if (block.id == blockId) return cursor + local
                    cursor += block.text.length
                }
                is NoteDocBlock.ImageBlock -> cursor += img(block.attachmentId).length
            }
        }
        return cursor + local
    }

  private fun assertNoAdjacentImagesOnly(blocks: List<NoteDocBlock>) {
        blocks.windowed(2).forEach { pair ->
            assertTrue(!(pair[0] is NoteDocBlock.ImageBlock && pair[1] is NoteDocBlock.ImageBlock))
        }
        if (blocks.firstOrNull() is NoteDocBlock.ImageBlock) {
            assertTrue(blocks.first() is NoteDocBlock.TextBlock || blocks.size > 1)
        }
    }
}