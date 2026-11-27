package com.dspro.android.media

import com.dspro.android.ai.ChaosDerived
import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.ai.dryGoodsRequest
import com.dspro.android.ai.mainDistillConfig
import com.dspro.android.data.notes.pendingCaptureTitle
import com.dspro.android.ai.firstCharacters
import com.dspro.android.distill.GeneratedNoteText.cleanDraft
import com.dspro.android.distill.GeneratedNoteText.omitUrls
import com.dspro.android.distill.LongContentDraft
import com.dspro.android.distill.TruncatedDraftStitcher
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.DeepSeekClient
import com.dspro.android.data.DistillCompletion
import com.dspro.android.data.MAIN_DISTILL_MAX_OUTPUT_TOKENS
import com.dspro.android.data.budgetedCollage
import com.dspro.android.data.encodeFile
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.TranscriptCapture
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.domain.media.MediaSource
import com.dspro.android.domain.media.SoftTranscriptResult
import com.dspro.android.domain.media.TranscriptProvider
import com.dspro.android.media.asr.LocalMediaTranscriptProvider
import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.media.asr.MODEL_REQUIRED_MESSAGE
import com.dspro.android.media.asr.TranscriptFingerprint
import com.dspro.android.media.asr.UnifiedTranscriptRouter
import com.dspro.android.network.DouyinXhsShareUrls
import com.dspro.android.network.GhostSnifferParser
import com.dspro.android.network.PlatformMediaSniffer
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.StreamKind
import com.dspro.android.network.StreamUrlClassifier
import com.dspro.android.network.webUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import org.json.JSONObject

internal data class DistillVisuals(
    val subtitleWalls: List<File> = emptyList(),
    val panoramas: List<File> = emptyList(),
    val imageCollage: File? = null,
    val error: String? = null,
    val coverFrame: File? = null,
) {
    fun release() = (subtitleWalls + panoramas + listOfNotNull(imageCollage, coverFrame)).forEach { it.delete() }
}

internal class VideoDistiller(
    private val loadConfig: () -> ApiConfig,
    private val extractLink: suspend (String) -> String,
    private val transcripts: TranscriptProvider = TranscriptProvider { SoftTranscriptResult() },
    private val resolve: suspend (String) -> ResolvedMedia? = PlatformMediaResolver()::resolve,
    private val prepareVisuals: suspend (NoteEntity, ResolvedMedia, Boolean) -> DistillVisuals = { _, _, _ -> DistillVisuals() },
    private val checkCurrent: suspend (NoteEntity) -> Unit = {},
    private val encodeImage: (File, Int?) -> String = { file, edge ->
        if (edge == null) encodeFile(file, 3_000_000) else previewBase64(file, edge)
    },
    private val complete: suspend (ApiConfig, String, String, List<String>, Int, Boolean) -> DistillCompletion =
        { config, system, input, images, output, lowDetail ->
            DeepSeekClient(config).completeMediaDistill(system, input, images, output, lowDetail).getOrThrow()
        },
    localTranscripts: LocalMediaTranscriptProvider = LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Unavailable },
    private val transcriptRouter: UnifiedTranscriptRouter = UnifiedTranscriptRouter(localTranscripts),
    private val resolvePodcast: suspend (String, String?) -> PodcastLink = { _, _ -> PodcastLink.Other },
    private val downloadPodcast: suspend (PodcastLink.Audio, (Int?) -> Unit) -> File = { _, _ -> error("播客下载不可用") },
    private val downloadTrack: (suspend (MediaSource, SocialPlatform?, Boolean) -> File)? = null,
    private val anchors: suspend (String, Boolean) -> List<File> = { _, _ -> emptyList() },
    private val mediaDurationSeconds: suspend (String) -> Long = { 60L },
    private val loadPersistedTranscript: suspend (String) -> String? = { null },
    private val onTranscriptCaptured: suspend (TranscriptCapture) -> Unit = {},
) {
    suspend fun distill(
        note: NoteEntity, url: String?, direct: DirectMediaPayload? = null, localVideoUri: String? = null,
        onStage: (DistillStage) -> Unit = {},
        onProgress: (DistillProgress) -> Unit = {},
        preferCached: Boolean = false,
    ): ChaosDistillResult {
        val startingConfig = loadConfig()
        val explicitImport = !localVideoUri.isNullOrBlank()
        val boundImport = note.mediaType == "LINK" && !note.localMediaUri.isNullOrBlank()
        val importedVideo = explicitImport || boundImport
        val localVideo = note.mediaType == "VIDEO" || explicitImport
        val localAudio = note.mediaType == "AUDIO"
        val localOnlyCapture = note.mediaType == "VIDEO" || note.mediaType == "AUDIO" || explicitImport
        val platform = url?.let(GhostSnifferParser::streamPlatform)
        DistillTrace.i("distill_platform", mapOf("noteId" to DistillTrace.shortNoteId(note.id), "platform" to (platform?.name ?: "none")))
        val address = url.takeUnless { localOnlyCapture }
        val share = DouyinXhsShareUrls.distillContextText(note.content)
        if (preferCached) {
            loadPersistedTranscript(note.id)?.takeIf(::substantialSpeech)?.let { text ->
                DistillTrace.i(
                    "distill_cache_hit",
                    mapOf("noteId" to DistillTrace.shortNoteId(note.id), "kind" to "persisted", "chars" to text.length),
                )
                onStage(DistillStage.DISTILLING)
                return distillTranscript(
                    note, startingConfig, url, ResolvedMedia(ResolvedMediaType.UNKNOWN), share,
                    text, soft = false, sourceType = "MEDIA_IMPORT",
                )
            }
        }
        val directVideo = address?.let(StreamUrlClassifier::classify) in setOf(StreamKind.VIDEO, StreamKind.UNKNOWN)
        val podcastCandidate = platform == null && !directVideo
        val asrSource = if (transcriptRouter.usesCloud()) "ASR_CLOUD" else "ASR_LOCAL"
        if (address != null && (podcastCandidate || preferCached)) {
            transcriptRouter.cachedRemote(address, note.id)?.let { text ->
                DistillTrace.i(
                    "distill_cache_hit",
                    mapOf("noteId" to DistillTrace.shortNoteId(note.id), "kind" to "remote", "chars" to text.length),
                )
                onStage(DistillStage.DISTILLING)
                return distillTranscript(note, startingConfig, url, ResolvedMedia(ResolvedMediaType.UNKNOWN), share, text, soft = false, sourceType = asrSource)
            }
        }
        if (address != null && podcastCandidate) {
            check(direct == null || direct.pageUrl == address) { "原始链接已变更，请重新提取" }
            when (val podcast = resolvePodcast(address, direct?.videoUrl)) {
                PodcastLink.NeedsPage -> return ChaosDistillResult.NeedsForegroundExtract()
                PodcastLink.Restricted -> return ChaosDistillResult.Failed(PODCAST_RESTRICTED)
                is PodcastLink.Failed -> return ChaosDistillResult.Failed(podcast.message)
                is PodcastLink.Audio -> {
                    val key = TranscriptFingerprint.remote(podcast.url.toASCIIString())
                    val cached = transcriptRouter.cachedMedia(key, address, note.id)
                    if (cached != null) {
                        DistillTrace.i(
                            "distill_cache_hit",
                            mapOf("noteId" to DistillTrace.shortNoteId(note.id), "kind" to "media", "chars" to cached.length),
                        )
                    }
                    val result = if (cached != null) LocalTranscriptResult.Ready(cached) else {
                        if (transcriptRouter.usesCloud()) mainDistillConfig(startingConfig)
                        checkCurrent(note)
                        val file = try {
                            onProgress(DistillProgress(DistillStage.DOWNLOADING_AUDIO))
                            downloadPodcast(podcast) {
                                onProgress(DistillProgress(DistillStage.DOWNLOADING_AUDIO, downloadPercent = it))
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            return ChaosDistillResult.Failed(error.message?.takeIf { error is PodcastDownloadException || error is IllegalStateException }
                                ?: "播客音频下载失败，请检查网络后重试")
                        }
                        try {
                            checkCurrent(note)
                            transcriptRouter.transcribe(file.toURI().toASCIIString(), note.id, address, key, onProgress)
                        } finally {
                            file.delete()
                        }
                    }
                    if (result !is LocalTranscriptResult.Ready) return result.toFailure()
                    onStage(DistillStage.DISTILLING)
                    val durationMs = transcriptDurationSeconds(podcast.url.toASCIIString(), null) * 1000L
                    return distillTranscript(
                        note, startingConfig, url, ResolvedMedia(ResolvedMediaType.UNKNOWN, podcast.title),
                        share, result.text, soft = false, sourceType = asrSource, durationMs = durationMs,
                    )
                }
                PodcastLink.Other -> if (direct != null) return ChaosDistillResult.Failed("页面音频地址无效，请重新提取")
            }
        }
        val resolved = when {
            localOnlyCapture -> ResolvedMedia(ResolvedMediaType.VIDEO,
                video = (note.localMediaUri ?: localVideoUri)?.let { MediaSource(it) })
            direct != null -> {
                require(direct.pageUrl == url && platform != null) { "原始链接已变更，请重新提取" }
                val sniffed = direct.pageExtractJson?.let { GhostSnifferParser.parse(it, platform, direct.pageUrl) }
                val bindUrl = { mediaUrl: String ->
                    PlatformMediaResolver.capturedMedia(
                        platform, mediaUrl, direct.cookie, direct.pageUrl, direct.captureHeaders,
                    )
                }
                val (media, fail) = XhsPostClassifier.resolveDirectNote(platform, direct, sniffed, bindUrl)
                if (fail != null) return ChaosDistillResult.Failed(fail)
                media ?: run {
                    val mediaUrl = requireNotNull(direct.videoUrl) { "页面视频地址无效，请重新提取" }
                    val source = bindUrl(mediaUrl) ?: error("页面视频地址无效，请重新提取")
                    ResolvedMedia(ResolvedMediaType.VIDEO, video = source)
                }
            }
            address != null && platform != null && platform != SocialPlatform.YOUTUBE ->
                resolve(address) ?: ResolvedMedia(ResolvedMediaType.UNKNOWN,
                    failure = MediaResolveFailure(MediaResolveError.SSR_MISSING, "${platform.label}未返回可整理的作品"))
            platform == SocialPlatform.YOUTUBE -> {
                onStage(DistillStage.EXTRACTING_MEDIA)
                val soft = address?.let { transcripts.fetch(it) } ?: SoftTranscriptResult()
                ResolvedMedia(
                    ResolvedMediaType.VIDEO,
                    soft.title,
                    soft.pageText,
                    coverUrl = soft.coverUrl,
                    video = soft.video,
                    softSubtitle = soft.transcript.takeIf(String::isNotBlank),
                    audio = soft.audio,
                    failure = soft.userFacingFailure()?.let {
                        MediaResolveFailure(MediaResolveError.VIDEO_URL, it)
                    } ?: if (soft.transcript.isBlank() && soft.video == null && soft.audio == null) {
                        MediaResolveFailure(MediaResolveError.VIDEO_URL, "YouTube 未获取到字幕或可解码视频")
                    } else null,
                )
            }
            address != null && directVideo ->
                ResolvedMedia(ResolvedMediaType.VIDEO, video = MediaSource(address))
            else -> ResolvedMedia(ResolvedMediaType.UNKNOWN)
        }
        val soft = resolved.softSubtitle?.takeIf(String::isNotBlank)
        if (soft != null && SoftSubtitleCoverage.usable(resolved.durationSeconds, soft)) {
            return transcriptNote(note, startingConfig, url, resolved, share, soft, true,
                resolved.video?.url.takeIf { note.mediaType == "VIDEO" || explicitImport }, onStage)
        }
        if (address != null && !podcastCandidate && !preferCached) {
            transcriptRouter.cachedRemote(address, note.id)?.takeIf(::substantialSpeech)?.let { text ->
                DistillTrace.i(
                    "distill_cache_hit",
                    mapOf("noteId" to DistillTrace.shortNoteId(note.id), "kind" to "remote", "chars" to text.length),
                )
                return transcriptNote(note, startingConfig, url, resolved, share, text, false, null, onStage)
            }
        }
        if (resolved.mediaType == ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT && !boundImport) {
            return ChaosDistillResult.NeedsForegroundExtract(foregroundExtractReason(resolved))
        }
        val active = if (boundImport && resolved.video == null) {
            resolved.copy(video = MediaSource(requireNotNull(note.localMediaUri)))
        } else resolved

        var downloaded: File? = null
        var transcriptError: LocalTranscriptResult? = null
        try {
            val localPipeline = localVideo || localAudio || boundImport
            val source = active.video?.url.takeIf { localPipeline }
            if (localPipeline) {
                if (transcriptRouter.usesCloud()) mainDistillConfig(startingConfig)
                if (localAudio && source == null) return ChaosDistillResult.Failed("原始音频不可用，请重新导入")
                val captureId = note.id.takeIf { localVideo && note.localMediaUri == null }
                checkCurrent(note)
                val result = transcriptRouter.transcribe(source, captureId, progress = onProgress)
                if (result is LocalTranscriptResult.Ready) {
                    val durationSec = transcriptDurationSeconds(source, null)
                    val route = DistillMediaRouting.route(durationSec, result.text)
                    if (localAudio || route == DistillMediaRoute.TranscriptPrimary && substantialSpeech(result.text)) {
                        return transcriptNote(note, startingConfig, url, active, share, result.text, false,
                            source.takeIf { localVideo }, onStage)
                    }
                }
                if (localAudio) return result.toFailure()
                transcriptError = result
            } else if (address != null && downloadTrack != null && (active.video != null || active.audio != null)) {
                if (transcriptRouter.usesCloud()) mainDistillConfig(startingConfig)
                checkCurrent(note)
                val candidates = XhsPostClassifier.downloadCandidates(platform, active, direct, address)
                var lastDownloadError: String? = null
                var videoIdx = 0
                for ((track, audioOnly) in candidates) {
                    val key = TranscriptFingerprint.remote(track.url)
                    val cached = transcriptRouter.cachedMedia(key, address, note.id)
                    if (cached != null && substantialSpeech(cached)) {
                        DistillTrace.i(
                            "distill_cache_hit",
                            mapOf("noteId" to DistillTrace.shortNoteId(note.id), "kind" to "media", "chars" to cached.length),
                        )
                        return transcriptNote(note, startingConfig, url, resolved, share, cached, false, null, onStage)
                    }
                    onStage(DistillStage.EXTRACTING_MEDIA)
                    val downloadStarted = System.nanoTime()
                    val idx = if (audioOnly) -1 else videoIdx++
                    val file = try {
                        downloadTrack.invoke(track, platform, audioOnly)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        lastDownloadError = error.message?.trim()?.takeIf { it.isNotBlank() }
                            ?: error.javaClass.simpleName
                        if (platform == SocialPlatform.XHS && !audioOnly) {
                            XhsPostClassifier.logDownloadTry(track.url, idx, ok = false, status = lastDownloadError)
                        }
                        DistillTrace.w(
                            "distill_download_fail",
                            mapOf(
                                "noteId" to DistillTrace.shortNoteId(note.id),
                                "platform" to (platform?.name ?: "none"),
                                "reason" to lastDownloadError,
                            ),
                        )
                        continue
                    }
                    if (platform == SocialPlatform.XHS && !audioOnly) {
                        XhsPostClassifier.logDownloadTry(track.url, idx, ok = true, status = "200")
                    }
                    DistillTrace.i(
                        "distill_download_ok",
                        mapOf(
                            "noteId" to DistillTrace.shortNoteId(note.id),
                            "bytes" to file.length(),
                            "ms" to (System.nanoTime() - downloadStarted) / 1_000_000,
                            "audioOnly" to audioOnly,
                        ),
                    )
                    if (!audioOnly) downloaded = file
                    try {
                        checkCurrent(note)
                        val localSource = file.toURI().toASCIIString()
                        DistillTrace.i("distill_transcribe_start", mapOf("noteId" to DistillTrace.shortNoteId(note.id)))
                        val result = transcriptRouter.transcribe(localSource, note.id, address, key, onProgress)
                        if (result is LocalTranscriptResult.Ready) {
                            val durationSec = transcriptDurationSeconds(localSource, downloaded)
                            val route = DistillMediaRouting.route(durationSec, result.text)
                            if (route == DistillMediaRoute.TranscriptPrimary && substantialSpeech(result.text)) {
                                return transcriptNote(note, startingConfig, url, active, share, result.text, false,
                                    (downloaded?.toURI()?.toASCIIString() ?: localSource.takeUnless { audioOnly }), onStage)
                            }
                        }
                        transcriptError = result
                        if (result != LocalTranscriptResult.NoAudioTrack && result != LocalTranscriptResult.Empty) break
                    } finally {
                        if (audioOnly) file.delete()
                    }
                }
                if (transcriptError == null && lastDownloadError != null) {
                    if (platform == SocialPlatform.XHS && lastDownloadError.orEmpty().let {
                            it.contains("403", ignoreCase = true) || it.contains("404", ignoreCase = true)
                        }) {
                        return ChaosDistillResult.NeedsForegroundExtract(foregroundExtractReason(active))
                    }
                    val message = if (platform == SocialPlatform.YOUTUBE && lastDownloadError.contains("403", ignoreCase = true)) {
                        "YouTube 音轨下载受限（HTTP 403），可切换干净代理节点，或点击导入本地视频"
                    } else {
                        "音轨下载失败：$lastDownloadError"
                    }
                    transcriptError = LocalTranscriptResult.Error(message)
                }
            }
            val fallback = downloaded?.let { active.copy(video = MediaSource(it.toURI().toASCIIString())) } ?: active
            val visualPrimary = when (val result = transcriptError) {
                is LocalTranscriptResult.Ready -> DistillMediaRouting.route(
                    transcriptDurationSeconds(fallback.video?.url, downloaded),
                    result.text,
                ) == DistillMediaRoute.VisualPrimary
                LocalTranscriptResult.Empty, LocalTranscriptResult.NoAudioTrack -> true
                else -> false
            }
            return distillVisuals(note, startingConfig, url, address, platform, localVideo, fallback, share,
                transcriptError, visualPrimary, onStage)
        } finally {
            downloaded?.delete()
        }
    }

    private suspend fun distillVisuals(
        note: NoteEntity, startingConfig: ApiConfig, url: String?, address: String?, platform: SocialPlatform?,
        localVideo: Boolean, resolved: ResolvedMedia, share: String, transcriptError: LocalTranscriptResult?,
        visualPrimary: Boolean, onStage: (DistillStage) -> Unit,
    ): ChaosDistillResult {
        val video = resolved.mediaType == ResolvedMediaType.VIDEO
        // A failed social resolution never falls back to HTML metadata or the share caption.
        if (resolved.failure != null && resolved.video == null) {
            return (transcriptError as? LocalTranscriptResult.Error)?.toFailure() ?: ChaosDistillResult.Failed(resolved.failure.message)
        }
        onStage(DistillStage.EXTRACTING_MEDIA)
        val visuals = if (video || resolved.mediaType == ResolvedMediaType.IMAGE_POST) {
            prepareVisuals(note, resolved, visualPrimary)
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

    private suspend fun transcriptNote(
        note: NoteEntity, config: ApiConfig, url: String?, resolved: ResolvedMedia, share: String,
        text: String, soft: Boolean, videoSource: String?, onStage: (DistillStage) -> Unit,
        sourceType: String? = null,
        durationMs: Long = 0L,
    ): ChaosDistillResult {
        val initial = mainDistillConfig(config)
        val frames = if (videoSource != null && initial.deepMediaEnabled) {
            onStage(DistillStage.EXTRACTING_VISUAL_ANCHORS)
            anchors(videoSource, HOURS_STAMP.containsMatchIn(text))
        } else emptyList()
        val resolvedSource = sourceType ?: if (soft) {
            "SUBTITLE"
        } else if (transcriptRouter.usesCloud()) {
            "ASR_CLOUD"
        } else {
            "ASR_LOCAL"
        }
        val resolvedDuration = durationMs.takeIf { it > 0 } ?: videoSource?.let { transcriptDurationSeconds(it, null) * 1000L } ?: 0L
        try {
            onStage(DistillStage.DISTILLING)
            return distillTranscript(note, config, url, resolved, share, text, soft, frames, resolvedSource, resolvedDuration)
        } finally {
            frames.forEach { it.delete() }
        }
    }

    private suspend fun distillTranscript(
        note: NoteEntity, config: ApiConfig, url: String?, resolved: ResolvedMedia, share: String,
        transcript: String, soft: Boolean, images: List<File> = emptyList(),
        sourceType: String, durationMs: Long = 0L,
    ): ChaosDistillResult {
        DistillContentContract.transcriptDistillFailure(transcript, soft)?.let {
            return ChaosDistillResult.Failed(it)
        }
        if (substantialSpeech(transcript)) {
            onTranscriptCaptured(
                TranscriptCapture(
                    noteId = note.id,
                    rawText = transcript,
                    sourceType = sourceType,
                    durationMs = durationMs,
                ),
            )
        }
        val initial = mainDistillConfig(config)
        val chunks = TranscriptChunker.splitForDistill(transcript)
        val label = if (soft) "软字幕" else "转写稿"
        if (chunks.size == 1) {
            val input = joinReferences(resolved.title, resolved.pageText.firstCharacters(6_000), share,
                "<$label>\n${chunks.single()}\n</$label>")
            return LongContentDraft.finish(requestContinuing(note, initial, TRANSCRIPT_PROMPT, input, images.map { encodeImage(it, null) }), note.pendingCaptureTitle(), url)
        }
        val roster = if (images.isEmpty()) "" else {
            val response = request(note, initial, ROSTER_PROMPT,
                "<$label>\n${transcript.firstCharacters(1500)}\n</$label>", images.map { encodeImage(it, null) }, 256)
            response.text.trim().firstCharacters(300).takeIf(String::isNotBlank)
                ?.let { "<说话人名单>\n$it\n</说话人名单>\n" }.orEmpty()
        }
        val permits = Semaphore(2)
        val maps = coroutineScope {
            chunks.map { chunk ->
                async {
                    permits.withPermit {
                        LongContentDraft.cleanExtract(
                            request(note, initial, MAP_PROMPT, "$roster<$label>\n$chunk\n</$label>").text,
                        )
                    }
                }
            }.awaitAll()
        }
        var extracts = maps.filter(String::isNotBlank)
        while (extracts.size > TranscriptChunker.MAX_CHUNKS) {
            extracts = extracts.chunked(TranscriptChunker.MAX_CHUNKS).map { group ->
                LongContentDraft.cleanExtract(request(note, initial, MERGE_EXTRACTS_PROMPT, roster + extractReferences(group)).text)
            }.filter(String::isNotBlank)
        }
        val input = joinReferences(resolved.title, resolved.pageText.firstCharacters(4_000), share) + "\n" + roster + extractReferences(extracts)
        val response = if (extracts.isEmpty()) DistillCompletion("") else requestContinuing(note, initial, REDUCE_PROMPT, input)
        return LongContentDraft.finish(response, note.pendingCaptureTitle(), url, maps)
    }

    private fun LocalTranscriptResult.toFailure() = ChaosDistillResult.Failed(when (this) {
        LocalTranscriptResult.ModelNotInstalled -> MODEL_REQUIRED_MESSAGE
        LocalTranscriptResult.NoAudioTrack -> "文件中未找到音轨"
        LocalTranscriptResult.Empty -> "未识别到可转写的语音"
        is LocalTranscriptResult.Error -> message
        else -> "无法解码或转写此音频，请检查原文件和语音转写设置"
    })

    private fun substantialSpeech(value: String) = DistillContentContract.substantialSpeech(value)

    private suspend fun transcriptDurationSeconds(source: String?, downloaded: File?): Long {
        val candidate = downloaded?.toURI()?.toASCIIString() ?: source
        return candidate?.takeIf { it.isNotBlank() }?.let { mediaDurationSeconds(it) } ?: 60L
    }

    private fun extractReferences(extracts: List<String>) =
        extracts.joinToString("\n", prefix = "\n") { "<字幕提炼>\n$it\n</字幕提炼>" }

    private suspend fun finish(
        note: NoteEntity, initial: ApiConfig, url: String?, system: String, input: String,
        images: List<File> = emptyList(), maxTokens: Int = MAIN_DISTILL_MAX_OUTPUT_TOKENS, edge: Int? = null,
    ): ChaosDistillResult.Done {
        val response = request(note, initial, system, input, images.map { encodeImage(it, edge) }, maxTokens, edge != null)
        val derived = ChaosDerived.parseMedia(response.text, url, truncated = response.truncated,
            fallbackTitle = note.pendingCaptureTitle(), clean = ::cleanDraft)
        require(derived.toMarkdown().isNotBlank()) { "主脑返回的正文为空，请重试" }
        DistillTrace.i("distill_success", mapOf("noteId" to DistillTrace.shortNoteId(note.id)))
        return ChaosDistillResult.Done(derived)
    }

    private suspend fun requestContinuing(note: NoteEntity, initial: ApiConfig, prompt: String, input: String, images: List<String> = emptyList()) =
        TruncatedDraftStitcher.continueReduce(request(note, initial, prompt, input, images), input.firstCharacters(4_000)) { request(note, initial, prompt, it, images) }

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
