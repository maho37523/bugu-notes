package com.dspro.android.data.notes

import com.dspro.android.ui.LongImageTilePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class NoteAttachmentBlockParserTest {
    @Test
    fun splitsTextImagesGalleryAndFiles() {
        val md = """
            第一段
            ![a](attachment:a1)
            ![b](attachment:a2)

            中间说明
            [doc](attachment:doc1)
        """.trimIndent()
        val blocks = NoteAttachmentBlockParser.parse(md)
        assertTrue(blocks[0] is NoteBodyBlock.Text)
        assertTrue(blocks.any { it is NoteBodyBlock.ImageGallery })
        assertTrue(blocks.any { it is NoteBodyBlock.Attachment && !it.reference.image })
    }

    @Test
    fun widthAndAlignmentRoundTrip() {
        val md = "![图 {bugu-width=75%} {bugu-align=center}](attachment:id-1)"
        val ref = NoteAttachmentMarkdown.references(md).single()
        assertEquals(75, ref.widthPercent)
        assertEquals(AttachmentAlignment.CENTER, ref.alignment)
        assertEquals(md, ref.markdown("attachment:${ref.id}", ref.widthPercent, ref.alignment))
        val legacy = "![旧图](attachment:legacy)"
        val legacyRef = NoteAttachmentMarkdown.references(legacy).single()
        assertEquals(100, legacyRef.widthPercent)
        assertEquals(AttachmentAlignment.LEFT, legacyRef.alignment)
    }

    @Test
    fun moveRemoveKeepsMarkdownValid() {
        val md = "上\n\n![a](attachment:a)\n\n中\n\n![b](attachment:b)\n\n下"
        val bStart = md.indexOf("![b]")
        val moved = NoteAttachmentBlockParser.moveBlock(md, bStart, up = true)
        assertNotNull(moved)
        assertTrue(moved!!.indexOf("![b]") < moved.indexOf("中"))
        val removed = NoteAttachmentBlockParser.removeBlock(moved, moved.indexOf("![b]"))
        assertNotNull(removed)
        assertTrue("attachment:b" !in removed!!)
        assertTrue(removed.contains("上") && removed.contains("下"))
    }

    @Test
    fun imageWidthAndAlignmentMarkdownRoundTrip() {
        val reference = NoteAttachmentMarkdown.inlineReferences("![图](attachment:id)").single()
        val sized = reference.markdown("attachment:id", 75, AttachmentAlignment.CENTER)
        assertTrue(sized.contains("bugu-width=75%"))
        assertTrue(sized.contains("bugu-align=center"))
        val parsed = NoteAttachmentMarkdown.inlineReferences(sized).single()
        assertEquals(75, parsed.widthPercent)
        assertEquals(AttachmentAlignment.CENTER, parsed.alignment)
        val moved = NoteAttachmentBlockParser.moveBlock("上\n\n$sized\n\n下", "上\n\n".length, up = false)
        assertNotNull(moved)
        assertTrue(moved!!.indexOf(sized) > moved.indexOf("下"))
    }

    @Test
    fun unifiedPreviewModeRoutesLongImagesToTiledScroll() {
        val screenshot = LongImageTilePlanner.probe(1080, 2400)
        val calendar = LongImageTilePlanner.probe(900, 15000)
        val square = LongImageTilePlanner.probe(1200, 1200)
        assertEquals(AttachmentImageLayout.UnifiedImagePreviewMode.TILED_FULL_WIDTH, AttachmentImageLayout.unifiedPreviewMode(screenshot))
        assertEquals(AttachmentImageLayout.UnifiedImagePreviewMode.TILED_FULL_WIDTH, AttachmentImageLayout.unifiedPreviewMode(calendar))
        assertEquals(AttachmentImageLayout.UnifiedImagePreviewMode.ZOOMABLE, AttachmentImageLayout.unifiedPreviewMode(square))
        assertTrue(LongImageTilePlanner.fullscreenTiles(calendar, 1080).isNotEmpty())
        assertTrue(LongImageTilePlanner.fullscreenTiles(square, 1080).isEmpty())
    }

    @Test
    fun layoutPreservesBitmapAspectRatio() {
        val measure = AttachmentImageLayout.layout(
            containerWidthPx = 1080f,
            horizontalPaddingPx = 40f,
            widthPercent = 100,
            imageWidth = 1600,
            imageHeight = 900,
            longImage = false,
            maxPreviewHeightPx = 1200f,
        )
        val rendered = AttachmentImageLayout.displayAspect(measure)
        val source = AttachmentImageLayout.sourceAspect(1600, 900)
        assertEquals(source, rendered, 0.001f)
        val longMeasure = AttachmentImageLayout.layout(
            containerWidthPx = 1080f,
            horizontalPaddingPx = 40f,
            widthPercent = 100,
            imageWidth = 900,
            imageHeight = 4000,
            longImage = true,
            maxPreviewHeightPx = 480f,
        )
        assertEquals(AttachmentImageLayout.ScaleMode.CROP_TOP, longMeasure.mode)
        assertTrue(longMeasure.height <= 480.1f)
        assertTrue(longMeasure.height <= 480.1f)
        assertTrue(longMeasure.width > 0f && longMeasure.height > 0f)
    }
}