package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.network.PlatformMediaSniffer
import com.dspro.android.network.SniffedMediaResult
import com.dspro.android.network.SocialPlatform
import org.json.JSONObject

internal object DouyinDirectExtract {
    fun resolve(
        sniffed: SniffedMediaResult?,
        direct: DirectMediaPayload,
        bindUrl: (String) -> MediaSource?,
    ): Pair<ResolvedMedia?, String?> {
        val stream = (sniffed?.videoStreamUrl?.takeIf { PlatformMediaSniffer.isHttpMediaUrl(it) }
            ?: direct.videoUrl)?.let(bindUrl)
        if (stream != null) {
            return ResolvedMedia(
                ResolvedMediaType.VIDEO, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(), video = stream,
            ) to null
        }
        if (sniffed?.hitLoginWall == true) {
            return null to com.dspro.android.network.PLATFORM_LOGIN_ERROR
        }
        val images = sniffed?.imageUrls.orEmpty()
        if (images.isNotEmpty()) {
            return ResolvedMedia(
                ResolvedMediaType.IMAGE_POST, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(), imageUrls = images,
            ) to null
        }
        val hasMedia = !direct.videoUrl.isNullOrBlank() || direct.pageExtractJson?.let(::snapshotHasStream) == true
        if (!hasMedia) {
            return null to "页面未捕获到视频流，请在视频页轻点播放后再提取，或保存后用相册导入"
        }
        return defaultDirect(sniffed, direct, bindUrl)
    }

    private fun snapshotHasStream(json: String): Boolean = runCatching {
        val root = JSONObject(json)
        if (root.optBoolean("hitChallenge")) return false
        PlatformMediaResolver.networkVideoUrl(SocialPlatform.DOUYIN, root.optString("src")) != null
    }.getOrDefault(false)

    private fun defaultDirect(
        sniffed: SniffedMediaResult?,
        direct: DirectMediaPayload,
        bindUrl: (String) -> MediaSource?,
    ): Pair<ResolvedMedia?, String?> {
        val stream = (sniffed?.videoStreamUrl?.takeIf { PlatformMediaSniffer.isHttpMediaUrl(it) }
            ?: direct.videoUrl)?.let(bindUrl)
        if (stream != null) {
            return ResolvedMedia(
                ResolvedMediaType.VIDEO, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(), video = stream,
            ) to null
        }
        if (DistillContentContract.directPayloadIsVideoPost(direct)) {
            return null to "页面未捕获到可下载视频流，请在视频页轻点播放后再提取，或保存后用相册导入"
        }
        val images = sniffed?.imageUrls.orEmpty()
        if (images.isNotEmpty()) {
            return ResolvedMedia(
                ResolvedMediaType.IMAGE_POST, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(), imageUrls = images,
            ) to null
        }
        if (sniffed != null && XhsPostClassifier.hasSubstantialText(sniffed.title, sniffed.description, minChars = 48)) {
            return ResolvedMedia(
                ResolvedMediaType.IMAGE_POST, sniffed.title, sniffed.description, imageUrls = images,
            ) to null
        }
        return null to "页面未捕获到可下载视频流，请在视频页轻点播放后再提取，或保存后用相册导入"
    }
}