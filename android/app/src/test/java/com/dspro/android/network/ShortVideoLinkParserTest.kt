package com.dspro.android.network

import org.junit.Assert.*
import org.junit.Test

class ShortVideoLinkParserTest {
    @Test
    fun extractsShareCommandUrlsAndPlatforms() {
        val token = """
            2.84 复制打开抖音 https://v.douyin.com/AbCdEfG/ 看看这个教程
            长按复制此条消息 https://xhslink.com/o/fixture
        """.trimIndent()
        assertEquals("https://v.douyin.com/AbCdEfG/", ShortVideoLinkParser.extractTargetUrl(token))
        assertEquals(ShortVideoPlatform.DOUYIN, ShortVideoLinkParser.platformOfText(token))
        assertEquals(2, ShortVideoLinkParser.extractAllUrls(token).size)
        assertEquals(ShortVideoPlatform.XIAOHONGSHU, ShortVideoLinkParser.platformOf("https://xhslink.com/a/fixture"))
        assertEquals(ShortVideoPlatform.XIAOHONGSHU, ShortVideoLinkParser.platformOf("http://xhslink.cn/o/fixture"))
        assertEquals(ShortVideoPlatform.DOUYIN, ShortVideoLinkParser.platformOf("https://www.iesdouyin.com/share/video/42"))
    }

    @Test
    fun stripShareNoiseRemovesWholeShareLines() {
        val noisy = """
            复制打开抖音，看看这条视频
            https://v.douyin.com/AbCdEfG/
            作者评论：步骤图解很清楚
        """.trimIndent()
        val cleaned = ShortVideoLinkParser.stripShareNoise(noisy)
        assertTrue(cleaned.contains("步骤图解很清楚"))
        assertFalse(cleaned.contains("https://"))
    }

    @Test
    fun distillContextKeepsAuthorText() {
        val cleaned = ShortVideoLinkParser.distillContextText(
            "1.23 复制此链接 https://xhslink.com/a/fixture 仅保留正文要点",
        )
        assertEquals("仅保留正文要点", cleaned)
        val mixed = ShortVideoLinkParser.distillContextText("""
            复制打开抖音 https://v.douyin.com/AbCdEfG/
            这段是中肯的学习心得，不应被误删。
        """.trimIndent())
        assertTrue(mixed.contains("学习心得"))
        assertFalse(mixed.contains("https://"))
        assertFalse(mixed.contains("复制打开"))
    }
}