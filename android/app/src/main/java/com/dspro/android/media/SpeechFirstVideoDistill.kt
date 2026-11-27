package com.dspro.android.media

import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.network.SocialPlatform
import java.io.File

internal suspend fun completeSpeechFirstVideo(
    note: NoteEntity,
    startingConfig: ApiConfig,
    url: String?,
    address: String?,
    platform: SocialPlatform?,
    localVideo: Boolean,
    resolved: ResolvedMedia,
    share: String,
    transcriptError: LocalTranscriptResult?,
    downloaded: File?,
    onStage: (DistillStage) -> Unit,
    substantialSpeech: (String) -> Boolean,
    distillTranscriptPath: suspend (String, String?) -> ChaosDistillResult,
    silentVisualPath: suspend () -> ChaosDistillResult,
    errorFor: LocalTranscriptResult.() -> ChaosDistillResult.Failed,
): ChaosDistillResult {
    if (transcriptError == null && downloaded == null && resolved.failure != null) {
        return ChaosDistillResult.Failed(resolved.failure.message)
    }
    (transcriptError as? LocalTranscriptResult.Error)?.let { return it.errorFor() }
    if (transcriptError is LocalTranscriptResult.Ready && substantialSpeech(transcriptError.text)) {
        val track = downloaded?.toURI()?.toASCIIString() ?: resolved.video?.url
        return distillTranscriptPath(transcriptError.text, track)
    }
    if (SpeechFirstVideoPolicy.allowsSilentVisualDistill(transcriptError)) {
        DistillTrace.i(
            "distill_silent_video",
            mapOf("noteId" to DistillTrace.shortNoteId(note.id), "platform" to (platform?.name ?: "none")),
        )
        return silentVisualPath()
    }
    val reason = SpeechFirstVideoPolicy.asrOutcomeFailure(platform, transcriptError, resolved.video != null)
        ?: (transcriptError?.let { (it as? LocalTranscriptResult.Error)?.message } ?: "音频转写未完成")
    DistillTrace.w(
        "distill_asr_required",
        mapOf("noteId" to DistillTrace.shortNoteId(note.id), "platform" to (platform?.name ?: "none"), "reason" to reason),
    )
    return ChaosDistillResult.Failed(reason)
}

internal fun speechFirstAsrFailure(
    platform: SocialPlatform?,
    result: LocalTranscriptResult,
    hasVideo: Boolean,
    errorFor: LocalTranscriptResult.() -> ChaosDistillResult.Failed,
) = ChaosDistillResult.Failed(
    SpeechFirstVideoPolicy.asrOutcomeFailure(platform, result, hasVideo) ?: result.errorFor().error,
)