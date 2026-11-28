package com.dspro.android.media

import com.dspro.android.ai.ChaosDerived
import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.ai.dryGoodsRequest
import com.dspro.android.ai.mainDistillConfig
import com.dspro.android.ai.firstCharacters
import com.dspro.android.data.notes.pendingCaptureTitle
import com.dspro.android.distill.GeneratedNoteText.cleanDraft
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.DistillCompletion
import com.dspro.android.data.MAIN_DISTILL_MAX_OUTPUT_TOKENS
import com.dspro.android.data.budgetedCollage
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.StreamUrlClassifier
import com.dspro.android.network.webUri
import java.io.File

internal class VideoDistillVisualPipeline(
    private val loadConfig: () -> ApiConfig,
    private val extractLink: suspend (String) -> String,
    private val prepareVisuals: suspend (NoteEntity, ResolvedMedia, Boolean, (DistillProgress) -> Unit) -> DistillVisuals,
    private val checkCurrent: suspend (NoteEntity) -> Unit,
    private val encodeImage: (File, Int?) -> String,
    private val complete: suspend (ApiConfig, String, String, List<String>, Int, Boolean) -> DistillCompletion,
    private val toFailure: LocalTranscriptResult.() -> ChaosDistillResult.Failed,
) {
    suspend fun distillVisuals(
        note: NoteEntity, startingConfig: ApiConfig, url: String?, address: String?, platform: SocialPlatform?,
        localVideo: Boolean, resolved: ResolvedMedia, share: String, transcriptError: LocalTranscriptResult?,
        visualPrimary: Boolean,
        onStage: (DistillStage) -> Unit,
        onProgress: (DistillProgress) -> Unit = {},
    ): ChaosDistillResult {
        val video = resolved.mediaType == ResolvedMediaType.VIDEO
        if (resolved.failure != null && resolved.video == null) {
            return (transcriptError as? LocalTranscriptResult.Error)?.toFailure() ?: ChaosDistillResult.Failed(resolved.failure.message)
        }
        SpeechFirstVideoPolicy.blocksVisualBypass(platform, resolved, transcriptError)?.let { reason ->
            DistillTrace.w("distill_asr_required", mapOf("noteId" to DistillTrace.shortNoteId(note.id), "reason" to reason))
            return ChaosDistillResult.Failed(reason)
        }
        onStage(DistillStage.EXTRACTING_MEDIA)
        onProgress(DistillProgress(DistillStage.EXTRACTING_MEDIA))
        val visuals = if (video || resolved.mediaType == ResolvedMediaType.IMAGE_POST) {
            prepareVisuals(note, resolved, visualPrimary, onProgress)
        } else DistillVisuals()
        try {
            val frames = visuals.subtitleWalls + visuals.panoramas
            val preview = visuals.imageCollage ?: visuals.panoramas.firstOrNull() ?: visuals.subtitleWalls.firstOrNull()
            DistillContentContract.visualDistillFailure(
                platform, resolved, transcriptError, visualPrimary, frames.size, preview != null,
            )?.let { reason ->
                DistillTrace.w("distill_content_rejected", mapOf("noteId" to DistillTrace.shortNoteId(note.id), "reason" to reason))
                return (transcriptError as? LocalTranscriptResult.Error)?.toFailure() ?: ChaosDistillResult.Failed(reason)
            }
            if (video && frames.isEmpty()) {
                val stage = visuals.error ?: "未抽出有效视频帧"
                val label = if (localVideo) "本地视频" else platform?.label ?: "视频"
                val prefix = if (platform == SocialPlatform.BILIBILI && !localVideo) "B站未命中字幕且" else "$label："
                if (platform in setOf(SocialPlatform.XHS, SocialPlatform.DOUYIN) &&
                    visuals.error?.startsWith("MP4 下载失败") == true) {
                    return ChaosDistillResult.NeedsForegroundExtract(foregroundExtractReason(resolved))
                }
                return (transcriptError as? LocalTranscriptResult.Error)?.toFailure() ?: ChaosDistillResult.Failed(prefix + stage)
            }

            val initial = mainDistillConfig(startingConfig)
            val extracted = address?.takeIf { !video && resolved.mediaType == ResolvedMediaType.UNKNOWN }?.let { page ->
                val host = webUri(page)?.host
                extractLink(page).lineSequence().map(String::trim).filter {
                    it.isNotBlank() && !it.equals(host, ignoreCase = true) && !StreamUrlClassifier.isSeoPlaceholder(it)
                }.joinToString("\n")
            }
            onStage(DistillStage.DISTILLING)
            onProgress(DistillProgress(DistillStage.DISTILLING))
            val context = joinReferences(resolved.title, resolved.pageText, extracted, share)
            val highDetail = initial.deepMediaEnabled
            val profile = if (highDetail) null else budgetedCollage(initial)
            if (video && !highDetail && profile == null) {
                return ChaosDistillResult.Failed("主脑图片预算不可确认，请在连接设置中开启高清视觉整理后重试")
            }
            if (video && highDetail) {
                val visualHint = if (visualPrimary) {
                    "画面几乎无有效口播，已切换高密度视觉锚点；共 ${visuals.panoramas.size} 张画面拼图。"
                } else {
                    "依次附有 ${visuals.subtitleWalls.size} 张字幕带图和 ${visuals.panoramas.size} 张全景锚点图。"
                }
                val input = joinReferences(context, visualHint)
                val prompt = if (visualPrimary) VISUAL_PRIMARY_ENTITY_PROMPT else ENTITY_PROMPT
                return finish(note, initial, url, prompt, input, frames)
            }
            if (profile != null && preview != null) {
                val request = dryGoodsRequest(context.ifBlank { "整理随附画面" }, profile.tokens, system = BASIC_VISUAL_PROMPT)
                return finish(note, initial, url, BASIC_VISUAL_PROMPT, request.input, listOf(preview), request.maxTokens, profile.edge)
            }
            val images = if (highDetail) listOfNotNull(visuals.imageCollage) else emptyList()
            require(context.isNotBlank() || images.isNotEmpty()) {
                visuals.error ?: if (preview == null) "未找到可整理的正文或媒体" else "主脑图片预算不可确认，请开启高清视觉整理"
            }
            val prompt = if (visualPrimary) VISUAL_PRIMARY_ENTITY_PROMPT else SCENE_PROMPT
            return finish(note, initial, url, prompt, context, images)
        } finally {
            visuals.release()
        }
    }

    private suspend fun finish(
        note: NoteEntity, initial: ApiConfig, url: String?, system: String, input: String,
        images: List<File> = emptyList(), maxTokens: Int = MAIN_DISTILL_MAX_OUTPUT_TOKENS, edge: Int? = null,
    ): ChaosDistillResult.Done {
        val encoded = images.map { encodeImage(it, edge) }
        val response = request(note, initial, system, input, encoded, maxTokens, edge != null)
        val derived = ChaosDerived.parseMedia(response.text, url, truncated = response.truncated,
            fallbackTitle = note.pendingCaptureTitle(), clean = ::cleanDraft)
        require(derived.toMarkdown().isNotBlank()) { "主脑返回的正文为空，请重试" }
        DistillTrace.i("distill_success", mapOf("noteId" to DistillTrace.shortNoteId(note.id)))
        return ChaosDistillResult.Done(derived)
    }

    private suspend fun request(
        note: NoteEntity, initial: ApiConfig, system: String, input: String,
        images: List<String> = emptyList(), maxTokens: Int = MAIN_DISTILL_MAX_OUTPUT_TOKENS, lowDetail: Boolean = false,
    ): DistillCompletion {
        checkCurrent(note)
        val current = mainDistillConfig(loadConfig())
        check(current == initial) { "主脑连接、模型或授权已变更，请重试" }
        return complete(current, system, input.ifBlank { "请整理随附画面。" }, images, maxTokens, lowDetail)
    }

    private fun joinReferences(vararg values: String?): String =
        values.mapNotNull { it?.trim()?.takeIf(String::isNotBlank) }.distinct().joinToString("\n\n").firstCharacters(48_000)
}