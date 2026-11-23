package com.dspro.android.data.notes

import com.dspro.android.ai.ChaosDerived
import com.dspro.android.ai.contentDigest
import com.dspro.android.distill.GeneratedNoteText
import com.dspro.android.distill.UnifiedNotePayload
import java.net.URI

private fun String.httpSource(): String? = runCatching { URI(this) }.getOrNull()
    ?.takeIf { it.host != null && it.scheme?.lowercase() in setOf("http", "https") }?.let { this }

internal val NoteEntity.sourceUrl: String?
    get() = ChaosDerived.sourceUrl(derivedJson)?.httpSource()

internal fun chaosCapture(
    id: String, text: String, mediaType: String, uri: String?, previewPath: String? = null,
    titleOverride: String? = null, now: Long = System.currentTimeMillis(),
): NoteEntity {
    val source = GeneratedNoteText.firstUrl(text)
    val content = if (source != null) GeneratedNoteText.cleanGeneratedBody(text) else text
    val title = titleOverride ?: if (source != null && content.isBlank()) "链接笔记"
        else chaosEntryTitle(content, mediaType, screenPreview = previewPath != null && uri == null)
    val payload = UnifiedNotePayload(title, null, content, UnifiedNotePayload.storedCoverPath(previewPath, mediaType), source)
    return NoteEntity(id, payload.title, payload.content, createdAt = now, updatedAt = now, isChaosEntry = true,
        mediaType = mediaType, localMediaUri = uri, distilledCollagePath = payload.coverImagePath,
        derivedJson = ChaosDerived.withSourceUrl(null, payload.sourceUrl), distillStatus = "PENDING")
}

internal fun recoveredChaosBody(row: NoteEntity): NoteEntity? {
    if (!row.isChaosEntry || row.deletedAt != null || row.archivedAt != null || row.distillStatus == "PENDING") return null
    val old = row.content.trim()
    val source = old.httpSource()
    if (source == null && !(old.isEmpty() && row.mediaType == "VIDEO" && row.distillStatus == "DONE")) return null
    val (legacyTitle, legacyBody) = ChaosDerived.recoverableText(row.derivedJson)
    val body = sequenceOf(legacyBody, row.summary80).filterNotNull()
        .map { GeneratedNoteText.cleanGeneratedBody(UnifiedNotePayload.withoutInferenceImages(it)) }
        .firstOrNull(String::isNotBlank) ?: return null
    val title = sequenceOf(row.title.takeUnless { it == SHARE_PENDING_TITLE || it == LEGACY_SHARE_PENDING_TITLE }, legacyTitle).filterNotNull()
        .map { GeneratedNoteText.cleanDraft(GeneratedNoteText.cleanGeneratedBody(it)) }
        .firstOrNull(String::isNotBlank) ?: chaosEntryTitle(body, row.mediaType)
    return row.copy(title = title, content = body, contentHash = contentDigest(body),
        derivedJson = ChaosDerived.withSourceUrl(row.derivedJson, source))
}

internal fun NoteEntity.chaosCard(): NoteCardUiModel {
    val source = sourceUrl ?: GeneratedNoteText.firstUrl(content)
    val stage = DistillStage.fromStatus(distillStatus).let { initial ->
        if (initial == DistillStage.PARSING_LINK && source == null) {
            if (mediaType == "VIDEO" || mediaType == "IMAGE") DistillStage.EXTRACTING_MEDIA else DistillStage.DISTILLING
        } else initial
    }
    return NoteCardUiModel(id, UnifiedNotePayload.preview(title), UnifiedNotePayload.preview(content),
        UnifiedNotePayload.storedCoverPath(distilledCollagePath, mediaType), createdAt, stage, distillError, source)
}

internal fun NoteEntity.pendingCaptureTitle(): String =
    if (title in setOf(SHARE_PENDING_TITLE, LEGACY_SHARE_PENDING_TITLE))
        if (mediaType == "LINK" && content.isBlank()) "链接笔记"
        else chaosEntryTitle(content, mediaType) else title
