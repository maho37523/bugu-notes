package com.dspro.android.media

import android.content.Context
import com.dspro.android.domain.media.MediaSource
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.webUri
import java.io.File
import java.net.HttpURLConnection

internal data class TranscriptTrackLoad(
    val file: File,
    val remoteAudioOnly: Boolean,
)

internal class TranscriptMediaDownloader(
    private val context: Context,
    private val http: HttpRedirectClient = HttpRedirectClient(),
) {
    suspend fun loadForTranscript(
        video: MediaSource,
        platform: SocialPlatform?,
        audioOnly: Boolean,
        onDownload: (MediaDownloadProgress) -> Unit = {},
    ): TranscriptTrackLoad =
        TranscriptTrackLoad(downloadForTranscript(video, platform, audioOnly, onDownload), remoteAudioOnly = audioOnly)

    suspend fun downloadForTranscript(
        video: MediaSource,
        platform: SocialPlatform?,
        audioOnly: Boolean,
        onDownload: (MediaDownloadProgress) -> Unit = {},
    ): File {
        val uri = requireNotNull(webUri(video.url))
        val file = File.createTempFile("distill-track-", if (audioOnly) ".m4a" else ".mp4", context.cacheDir)
        var complete = false
        try {
            val available = MediaDownloadBudget.volumeStatFs(context.cacheDir).availableBytes
            val limit = MediaDownloadBudget.transcriptByteLimit(context.cacheDir)
            DistillTrace.i(
                "distill_download_budget",
                mapOf(
                    "audioOnly" to audioOnly,
                    "available" to available,
                    "limit" to limit,
                    "host" to uri.host.orEmpty(),
                ),
            )
            http.get(uri, video.headers + ("Accept-Encoding" to "identity"),
                { (platform == null || platform.acceptsResource(it)) && webUri(it.toASCIIString()) != null }) { connection, _, status ->
                check(status == HttpURLConnection.HTTP_OK) { "媒体下载失败（HTTP $status）" }
                val type = connection.contentType.orEmpty().substringBefore(';').trim().lowercase()
                check(type in setOf("application/mp4", "application/octet-stream", "binary/octet-stream", "") ||
                    type.startsWith(if (audioOnly) "audio/" else "video/")) { "服务器未返回可解码媒体" }
                val declared = connection.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
                DistillTrace.i(
                    "distill_download_probe",
                    mapOf("declared" to declared, "limit" to limit, "type" to type.ifBlank { "unknown" }),
                )
                downloadMediaBody(connection, file, limit, progress = onDownload, availableBytes = available)
            }
            complete = true
            DistillTrace.i("distill_download_file", mapOf("bytes" to file.length(), "audioOnly" to audioOnly))
            return file
        } finally {
            if (!complete) file.delete()
        }
    }
}