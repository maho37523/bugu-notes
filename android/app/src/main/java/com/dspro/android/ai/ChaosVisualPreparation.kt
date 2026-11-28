package com.dspro.android.ai

import android.content.Context
import android.net.Uri
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.data.notes.DistillUnitProgressReporter
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.distill.UnifiedNotePayload
import com.dspro.android.media.AndroidNativeMediaSlicer
import com.dspro.android.media.CapturedMedia
import com.dspro.android.media.DistillVisuals
import com.dspro.android.media.HttpRedirectClient
import com.dspro.android.media.ResolvedMedia
import com.dspro.android.media.ResolvedMediaType
import com.dspro.android.media.downloadPostCollage
import com.dspro.android.network.GhostSnifferParser
import com.dspro.android.network.LinkMetaExtractor
import java.io.File
import java.util.UUID

internal suspend fun chaosPrepareVisuals(
    context: Context,
    note: NoteEntity,
    source: ResolvedMedia,
    visualPrimary: Boolean,
    slicer: AndroidNativeMediaSlicer,
    media: CapturedMedia,
    http: HttpRedirectClient,
    onProgress: (DistillProgress) -> Unit,
    storePreview: suspend (NoteEntity, String?, File) -> Unit,
): DistillVisuals {
    val report = DistillUnitProgressReporter(DistillStage.EXTRACTING_MEDIA, onProgress)
    fun unit(done: Int, total: Int) = report.emit(done, total)
    val local = note.localMediaUri
    val visuals = if (source.mediaType == ResolvedMediaType.IMAGE_POST) {
        val collage = downloadPostCollage(context, source.imageUrls.take(6), source.imageHeaders, http, ::unit)
        DistillVisuals(imageCollage = collage, error = "图文原图下载或解码失败".takeIf { collage == null })
    } else {
        val result = when {
            local != null -> slicer.sliceLocalUri(context, media.uri(local), visualPrimary, ::unit)
            note.mediaType == "VIDEO" -> {
                val uri = source.video?.url ?: return DistillVisuals(error = "请从相册重新分享视频")
                slicer.sliceLocalUri(context, media.uri(uri), visualPrimary, ::unit)
            }
            else -> {
                val platform = (ChaosDerived.sourceUrl(note.derivedJson) ?: LinkMetaExtractor.firstUrl(note.content))
                    ?.let(GhostSnifferParser::streamPlatform)
                val track = source.video ?: return DistillVisuals(error = "未解析到视频直链")
                if (track.url.startsWith("file:")) slicer.sliceLocalUri(context, Uri.parse(track.url), visualPrimary, ::unit)
                else slicer.slice(track, platform, visualPrimary, ::unit)
            }
        }
        result.fold(
            onSuccess = { DistillVisuals(it.subtitleWalls.map(::File), it.panoramas.map(::File), coverFrame = it.coverFramePath?.let(::File)) },
            onFailure = { error ->
                val reason = if (error is IllegalStateException || error is IllegalArgumentException) error.message else null
                DistillVisuals(error = reason ?: "视频抽帧失败")
            },
        )
    }
    try {
        val anchor = visuals.coverFrame
        if (anchor != null && media.preview(UnifiedNotePayload.storedCoverPath(note.distilledCollagePath, note.mediaType)) == null) {
            val dir = File(context.filesDir, "collages")
            check(dir.mkdirs() || dir.isDirectory)
            val preview = File(dir, "cover_${UUID.randomUUID()}.jpg")
            try {
                anchor.copyTo(preview)
            } catch (error: Throwable) {
                preview.delete()
                throw error
            }
            storePreview(note, local, preview)
        }
        return visuals
    } catch (error: Throwable) {
        visuals.release()
        throw error
    }
}