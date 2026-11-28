package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.network.PlatformMediaSniffer
import com.dspro.android.network.SniffedMediaResult

internal object XhsDirectExtract {
    fun resolveDefaultDirect(
        sniffed: SniffedMediaResult?,
        direct: DirectMediaPayload,
        bindUrl: (String) -> MediaSource?,
    ): Pair<ResolvedMedia?, String?> {
        val stream = (sniffed?.videoStreamUrl?.takeIf { PlatformMediaSniffer.isHttpMediaUrl(it) }
            ?: direct.videoUrl)?.let(bindUrl)
        if (DistillContentContract.directPayloadIsVideoPost(direct) && stream == null) {
            return null to "检测到小红书视频，未捕获到可下载视频流，请点『页面提取』轻点播放视频，或保存后从相册导入"
        }
        val media = when {
            stream != null -> ResolvedMedia(
                ResolvedMediaType.VIDEO, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(), video = stream,
            )
            sniffed != null && (sniffed.imageUrls.isNotEmpty() ||
                XhsPostClassifier.hasSubstantialText(sniffed.title, sniffed.description)) -> ResolvedMedia(
                ResolvedMediaType.IMAGE_POST, sniffed.title, sniffed.description, imageUrls = sniffed.imageUrls,
            )
            else -> direct.videoUrl?.let(bindUrl)?.let { ResolvedMedia(ResolvedMediaType.VIDEO, video = it) }
        }
        return media to null
    }
}