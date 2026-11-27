package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.domain.media.VisualGridPlanner
import com.dspro.android.media.VisualPrimaryPolicy
import com.dspro.android.media.PlatformMediaResolver.Companion.filterPostImages
import com.dspro.android.network.DouyinXhsShareUrls
import com.dspro.android.network.SniffedMediaResult
import com.dspro.android.network.SocialPlatform
import java.net.URI
import com.dspro.android.network.StreamKind
import com.dspro.android.network.StreamUrlClassifier
import org.junit.Assert.*
import org.junit.Test

class DouyinXhsDistillRoutingTest {
  @Test
  fun shareTokenExtractsDouyinOrXhsUrlWithoutLeavingCommandText() {
    val token = """
        2.84 复制打开抖音 https://v.douyin.com/AbCdEfG/ 看看这个教程 #干货 #教程
        长按复制此条消息 https://xhslink.com/o/fixture
    """.trimIndent()
    assertEquals("https://v.douyin.com/AbCdEfG/", DouyinXhsShareUrls.extractTargetUrl(token))
    val context = DouyinXhsShareUrls.distillContextText(token)
    assertFalse(context.contains("复制打开抖音"))
    assertFalse(context.contains("https://"))
    assertFalse(context.contains("xhslink"))
  }

  @Test
  fun streamClassifierSkipsBlobCoversAndTinyProbes() {
    assertNull(PlatformMediaResolver.networkVideoUrl(SocialPlatform.DOUYIN, "blob:https://www.douyin.com/temporary"))
    assertNull(PlatformMediaResolver.networkVideoUrl(SocialPlatform.XHS, "https://sns-img.xhscdn.com/cover.jpg"))
    assertNull(StreamUrlClassifier.classify("https://v3.douyinvod.com/ads/sample.mp4", "video/mp4", 4096))
    assertEquals(StreamKind.VIDEO, StreamUrlClassifier.classify("https://v3.douyinvod.com/abc/file.mp4", "video/mp4", 120_000))
    assertEquals(StreamKind.AUDIO, StreamUrlClassifier.classify("https://v3.douyinvod.com/abc/talk.m4a"))
  }

  @Test
  fun softSubtitleCoverageRejectsSparseLongformCaptions() {
    assertFalse(SoftSubtitleCoverage.usable(1_800, "开篇一句"))
    val dense = "口播".repeat(400)
    assertTrue(SoftSubtitleCoverage.usable(1_800, dense))
    assertTrue(SoftSubtitleCoverage.usable(0, dense))
  }

  @Test
  fun speechDensitySelectsTranscriptOrVisualPrimary() {
    val dense = "口播".repeat(90)
    assertEquals(DistillMediaRoute.TranscriptPrimary, DistillMediaRouting.route(60, dense))
    assertEquals(DistillMediaRoute.VisualPrimary, DistillMediaRouting.route(45, "嗯嗯好的"))
    assertEquals(DistillMediaRoute.VisualPrimary, DistillMediaRouting.route(45, ""))
    assertEquals(DistillMediaRoute.TranscriptPrimary, DistillMediaRouting.route(900, ""))
  }

  @Test
  fun visualPrimarySamplingRespectsDurationAndHardCaps() {
    val short = VisualGridPlanner.visualPrimaryTimesMs(45_000)
    assertTrue(short.size in 8..16)
    assertTrue(short.first() >= VisualPrimaryPolicy.EDGE_MARGIN_MS)
    assertTrue(short.all { it in 0 until 45_000 })
    assertTrue(short.zipWithNext().all { (a, b) -> b - a in 2_000L..6_000L })

    val longSilent = VisualGridPlanner.visualPrimaryTimesMs(1_800_000)
    assertEquals(VisualGridPlanner.VISUAL_PRIMARY_MAX_FRAMES, longSilent.size)
    assertTrue(VisualGridPlanner.visualPrimaryPanoramaGrids(longSilent.size).size <= VisualGridPlanner.VISUAL_PRIMARY_MAX_GRIDS)
  }

  @Test
  fun xhsImagesAreDedupedFilteredAndCapped() {
    val urls = listOf(
      "https://sns-img.xhscdn.com/1.jpg",
      "https://sns-img.xhscdn.com/1.jpg",
      "https://sns-img.xhscdn.com/avatar/self.jpg",
      "https://sns-img.xhscdn.com/preview.jpg",
      "https://sns-img.xhscdn.com/2.jpg",
      "https://sns-img.xhscdn.com/3.jpg",
      "https://sns-img.xhscdn.com/4.jpg",
      "https://sns-img.xhscdn.com/5.jpg",
      "https://sns-img.xhscdn.com/6.jpg",
      "https://sns-img.xhscdn.com/7.jpg",
      "https://sns-img.xhscdn.com/8.jpg",
      "https://sns-img.xhscdn.com/9.jpg",
    )
    val filtered = filterPostImages(urls.asSequence(), SocialPlatform.XHS)
    assertEquals(9, filtered.size)
    assertTrue(filtered.none { it.contains("avatar", ignoreCase = true) })
    assertEquals(1, filtered.count { it.endsWith("/1.jpg") })

    val cleaned = DouyinXhsShareUrls.distillContextText(
      "1.23 复制此链接 https://xhslink.com/a/fixture 仅保留正文要点",
    )
    assertEquals("仅保留正文要点", cleaned)
  }

  @Test
  fun douyinIdentityReadsModalIdAndDirectExtractRequiresStream() {
    assertEquals("4242" to "video", PlatformMediaResolver.douyinIdentity(URI("https://www.douyin.com/discover?modal_id=4242")))
    val (media, error) = XhsPostClassifier.resolveDirectNote(
      SocialPlatform.DOUYIN,
      DirectMediaPayload("https://www.douyin.com/video/1", null, null),
      SniffedMediaResult("DOUYIN", "标题", "简介", refererUrl = "https://www.douyin.com/video/1"),
    ) { null }
    assertNull(media)
    assertTrue(error.orEmpty().contains("视频流"))
  }

  @Test
  fun douyinVideoForegroundDoesNotFallBackToTitleOnlyImagePost() {
    val page = "https://www.douyin.com/video/fixture"
    val sniffed = SniffedMediaResult("DOUYIN", "仅有标题", "仅有简介", refererUrl = page)
    val snapshot = """{"title":"仅有标题","description":"仅有简介","isVideoPost":true,"src":"blob:https://www.douyin.com/x"}"""
    val (media, error) = XhsPostClassifier.resolveDirectNote(
      SocialPlatform.DOUYIN,
      DirectMediaPayload(page, pageExtractJson = snapshot),
      sniffed,
    ) { null }
    assertNull(media)
    assertTrue(error.orEmpty().contains("视频流"))
    assertFalse(DistillContentContract.directPayloadIsVideoPost(DirectMediaPayload(page)))
    assertTrue(DistillContentContract.directPayloadIsVideoPost(DirectMediaPayload(page, pageExtractJson = snapshot)))
  }

  @Test
  fun distillContractRejectsDouyinVideoWithoutTranscriptOrFrames() {
    assertNull(
      DistillContentContract.visualDistillFailure(
        SocialPlatform.DOUYIN,
        ResolvedMedia(ResolvedMediaType.VIDEO, "标题", "简介", video = MediaSource("https://v.douyinvod.com/a.mp4")),
        transcriptError = null,
        visualPrimary = false,
        frameCount = 0,
        hasCollagePreview = false,
      ),
    )
    assertEquals(
      "抖音：未完成音频转写，不能仅凭标题或简介整理",
      DistillContentContract.visualDistillFailure(
        SocialPlatform.DOUYIN,
        ResolvedMedia(ResolvedMediaType.VIDEO, "标题", "简介", video = MediaSource("https://v.douyinvod.com/a.mp4")),
        transcriptError = null,
        visualPrimary = false,
        frameCount = 2,
        hasCollagePreview = true,
      ),
    )
    assertNull(
      DistillContentContract.visualDistillFailure(
        SocialPlatform.DOUYIN,
        ResolvedMedia(ResolvedMediaType.IMAGE_POST, "标题", "短", imageUrls = listOf("https://pic/a.jpg")),
        null,
        visualPrimary = false,
        frameCount = 0,
        hasCollagePreview = true,
      ),
    )
  }
}