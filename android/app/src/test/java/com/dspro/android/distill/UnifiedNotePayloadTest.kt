package com.dspro.android.distill

import org.junit.Assert.*
import org.junit.Test

class UnifiedNotePayloadTest {
    @Test fun previewsSixThousandCharactersWithoutSplittingSurrogates() {
        val body = "文".repeat(238) + "😀" + "字".repeat(5760)
        val payload = UnifiedNotePayload("完整标题", null, body, null)
        assertTrue(payload.previewText.length <= 240)
        assertEquals("文".repeat(238) + "…", payload.previewText)
        assertEquals(body, payload.content)
    }

    @Test fun usesCompleteIntroSentencesAndFoldsBodyWhitespace() {
        val payload = UnifiedNotePayload(" 完整的\n标题 ", "这是第一句话。\n这是第二句话！反叛来得", "原文", null)
        assertEquals("完整的 标题", payload.title)
        assertEquals("这是第一句话。 这是第二句话！", payload.summary)
        assertEquals("原文", payload.previewText)
        assertEquals("正文 第一节。", UnifiedNotePayload.preview("正文\n\n第一节。 " + "文".repeat(6000)))
        assertEquals("可见正文", UnifiedNotePayload("标题", "半句导语", "可见正文", null).previewText)
        assertEquals("可见正文", UnifiedNotePayload("标题", "文".repeat(6000) + "。", "可见正文", null).previewText)
    }

    @Test fun generatedBodyDoesNotEmbedInferenceImages() {
        val body = "正文。\n\n![推理图](/cache/grid.jpg)\n![来源原图](/media/original.jpg)"
        val clean = UnifiedNotePayload.withoutInferenceImages(body)
        assertFalse("grid.jpg" in clean)
        assertTrue("![来源原图](/media/original.jpg)" in clean)
    }

    @Test fun onlyAcceptsPersistentSingleFrameOrOriginalImageCovers() {
        for (name in listOf("grid.jpg", "subtitle_wall.jpg", "cover_GRID.png", "distill-visual-1.jpg",
            "distill-cover-1.jpg", "panorama.jpg", "distill-post-1.jpg")) {
            assertNull(name, UnifiedNotePayload("标题", null, "正文", "/files/$name").coverImagePath)
        }
        assertNull(UnifiedNotePayload.storedCoverPath("/files/collage_legacy.jpg", "VIDEO"))
        assertNotNull(UnifiedNotePayload.storedCoverPath("/files/collage_original.jpg", "IMAGE"))
        assertEquals("/files/cover_frame.jpg", UnifiedNotePayload.storedCoverPath("/files/cover_frame.jpg", "VIDEO"))
    }
}
