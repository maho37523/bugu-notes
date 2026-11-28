package com.dspro.android.ui.chaos

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.*
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dspro.android.ai.ChaosEngineService
import com.dspro.android.network.GhostSnifferParser
import com.dspro.android.network.PLATFORM_LOGIN_ERROR
import com.dspro.android.network.SocialPlatform
import com.dspro.android.ai.firstCharacters
import com.dspro.android.ui.settings.PlatformPassportDialog
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.NoteCardUiModel
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.distill.UnifiedNotePayload
import com.dspro.android.ui.BatchSelection
import com.dspro.android.ui.ChaosCompactAction
import com.dspro.android.ui.ChaosFailureActionBar
import com.dspro.android.ui.PaperTokens
import com.dspro.android.ui.PaperSubtleDivider
import com.dspro.android.ui.cardBorder
import com.dspro.android.ui.chaos.ChaosCardAction
import com.dspro.android.ui.chaos.ChaosFailureInputs
import com.dspro.android.ui.chaos.chaosFailureActionPlan
import com.dspro.android.ui.subtleBorderColor
import com.dspro.android.ui.DistillStageKey
import com.dspro.android.ui.DshIconButton
import com.dspro.android.ui.SelectionBadge
import com.dspro.android.ui.PaperDivider
import com.dspro.android.ui.PaperMotionPolicy
import com.dspro.android.ui.rememberChaosCardTransitionSpec
import com.dspro.android.ui.paperFastVerticalExpand
import com.dspro.android.ui.paperFastVerticalShrink
import com.dspro.android.ui.paperPressable
import com.dspro.android.ui.rememberAnimatedProgress
import com.dspro.android.ui.rememberPaperMotionTokens
import com.dspro.android.ui.paperBackground
import com.dspro.android.ui.LocalThumbnailLoader
import com.dspro.android.ui.localThumbnail
import com.dspro.android.ui.paperSecondaryText
import com.dspro.android.ui.paperAccentText
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.media.CapturedMedia
import com.dspro.android.media.DistillForegroundService
import com.dspro.android.media.FOREGROUND_EXTRACT_HINT
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.media.PodcastLinkResolver
import com.dspro.android.media.asr.MODEL_REQUIRED_MESSAGE
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale

@Composable
internal fun ChaosModeScreen(
    repository: NotesRepository,
    engine: ChaosEngineService,
    onConnection: () -> Unit,
    onAsrSettings: () -> Unit,
    onOpenNote: (String) -> Unit,
    selection: BatchSelection,
    onEnterSelection: (String) -> Unit,
    onToggleSelected: (String) -> Unit,
    onVisibleNotes: (Set<String>) -> Unit,
    onPromote: (String) -> Unit, onTrash: (String) -> Unit,
    batchBar: @Composable () -> Unit, chaosImeActive: Boolean = true,
) {
    val cards = remember(repository) { repository.observeChaosCards() }
    val persisted by cards.collectAsStateWithLifecycle(initialValue = emptyList())
    val distillQueue by DistillForegroundService.queueSnapshot.collectAsStateWithLifecycle()
    val optimistic by engine.optimisticCards.collectAsStateWithLifecycle()
    val progress by engine.distillProgress.collectAsStateWithLifecycle()
    val entries = remember(persisted, optimistic) {
        val loaded = persisted.map { it.id }.toSet()
        optimistic.filterNot { it.id in loaded } + persisted
    }
    val persistedIds = remember(persisted) { persisted.map { it.id }.toSet() }
    LaunchedEffect(persistedIds) { onVisibleNotes(persistedIds) }
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    LaunchedEffect(persisted) { engine.acknowledgeCaptures(persisted.map { it.id }.toSet()) }
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val inputActionColors = ButtonDefaults.textButtonColors(contentColor = colors.paperAccentText)
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    var passport by rememberSaveable { mutableStateOf<SocialPlatform?>(null) }
    var extracting by remember { mutableStateOf<Pair<String, String>?>(null) }
    var importVideoFor by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }

    fun capture(text: String, uri: android.net.Uri? = null, type: String? = null) {
        draft = ""
        engine.capture(text, uri, type) {
            scope.launch {
                if (draft.isBlank()) draft = text
                snackbar.showSnackbar("条目保存失败，请重试")
            }
        }
        if (engine.optimisticCards.value.isNotEmpty()) scope.launch { listState.scrollToItem(0) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val type = engine.mediaKind(uri, null)
            if (type != null) capture(draft, uri, type)
            else scope.launch { snackbar.showSnackbar("无法识别选择的媒体文件") }
        }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = importVideoFor
        importVideoFor = null
        if (uri != null && id != null) {
            engine.bindImportedVideo(id, uri) { message ->
                scope.launch { snackbar.showSnackbar(message) }
            }
        }
    }

    Scaffold(
        containerColor = colors.paperBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            AnimatedVisibility(
                selection.active,
                enter = paperFastVerticalExpand(),
                exit = paperFastVerticalShrink(),
            ) {
                batchBar()
            }
            if (!selection.active) Column(Modifier.fillMaxWidth().background(colors.paperBackground)
                .windowInsetsPadding(
                    if (chaosImeActive) WindowInsets.ime.union(WindowInsets.navigationBars) else WindowInsets.navigationBars,
                )) {
                PaperSubtleDivider()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PaperTokens.ScreenPadding)
                        .padding(top = 6.dp, bottom = PaperTokens.CompactPadding),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val fieldBorder = subtleBorderColor(colors)
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.firstCharacters(15_000) },
                        placeholder = { Text("随手写下文字或链接", color = colors.paperSecondaryText) },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 4,
                        shape = PaperTokens.ShapeMd,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.surfaceContainerLow,
                            unfocusedContainerColor = colors.surfaceContainerLow,
                            unfocusedBorderColor = fieldBorder,
                            focusedBorderColor = colors.primary.copy(alpha = 0.6f),
                        ),
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(colors = inputActionColors, onClick = {
                            runCatching { picker.launch(arrayOf("image/*", "video/*", "audio/*")) }
                                .onFailure { scope.launch { snackbar.showSnackbar("无法打开文件选择器") } }
                        }) { Text("媒体/音频") }
                        TextButton(colors = inputActionColors, onClick = {
                            val text = clipboard.getText()?.text.orEmpty()
                            if (text.isNotBlank()) draft = (draft + (if (draft.isBlank()) "" else "\n") + text).firstCharacters(15_000)
                        }) { Text("粘贴") }
                        Spacer(Modifier.weight(1f))
                        val recordSource = remember { MutableInteractionSource() }
                        Button(
                            onClick = { capture(draft) },
                            enabled = draft.isNotBlank(),
                            interactionSource = recordSource,
                            modifier = Modifier.paperPressable(
                                enabled = draft.isNotBlank(),
                                interactionSource = recordSource,
                                hapticOnRelease = draft.isNotBlank(),
                            ),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.paperAccentText),
                        ) { Text("记录") }
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = listState, contentPadding = PaddingValues(PaperTokens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(PaperTokens.CardGap)) {
            if (entries.isEmpty()) item {
                Text("文字、链接、图片、视频和音频都会先保存在这里。", color = colors.paperSecondaryText, modifier = Modifier.padding(8.dp))
                TextButton(colors = inputActionColors, onClick = onConnection) { Text("主脑连接设置") }
            }
            items(if (selection.active) persisted else entries, key = { it.id }, contentType = { "note" }) { entry ->
                val note = if (entry.stage.active) {
                    val running = progress[entry.id]
                    val queued = entry.stage == DistillStage.PARSING_LINK && running == null &&
                        entry.id in distillQueue.queuedIds && entry.id != distillQueue.activeId
                    when {
                        queued -> entry.copy(stage = DistillStage.QUEUED)
                        else -> entry.copy(stage = running?.stage ?: entry.stage)
                    }
                } else entry
                val sourceUrl = note.sourceUrl
                val sourcePlatform = sourceUrl?.let(GhostSnifferParser::platform)
                val extractionUrl = sourceUrl.takeIf {
                    sourcePlatform == SocialPlatform.XHS || sourcePlatform == SocialPlatform.DOUYIN ||
                        sourceUrl?.let(PodcastLinkResolver::platformTitle) != null
                }
                ChaosCard(
                    note,
                    open = { if (selection.active) onToggleSelected(note.id) else onOpenNote(note.id) },
                    onLongPress = if (!selection.active && note.id in persistedIds) ({
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onEnterSelection(note.id)
                    }) else null,
                    selected = (note.id in selection.ids).takeIf { selection.active },
                    retry = { engine.distillChaosItem(note.id) },
                    cancel = { engine.cancelDistill(note.id) },
                    reorganize = { engine.distillChaosItem(note.id, force = true) },
                    configure = onConnection,
                    configureAsr = onAsrSettings,
                    progress = progress[note.id],
                    openPassport = { passport = sourcePlatform ?: SocialPlatform.DOUYIN },
                    extract = extractionUrl?.let { url -> { extracting = note.id to url } },
                    reExtract = extractionUrl?.let { url -> { extracting = note.id to url } },
                    importVideo = if (extractionUrl != null) {
                        {
                            importVideoFor = note.id
                            runCatching { importPicker.launch(arrayOf("video/*")) }
                                .onFailure { scope.launch { snackbar.showSnackbar("无法打开文件选择器") } }
                        }
                    } else null,
                    promote = { onPromote(note.id) },
                    delete = { onTrash(note.id) },
                )
            }
        }
    }
    passport?.let { PlatformPassportDialog(it, onDismiss = { passport = null }) }
    extracting?.let { (id, url) ->
        key(id, url) {
            ForegroundMediaExtractDialog(
                url,
                onDismiss = { message ->
                    extracting = null
                    if (message != null) scope.launch { snackbar.showSnackbar(message) }
                },
                onExtracted = { payload ->
                    extracting = null
                    if (!DistillForegroundService.start(context, id, direct = payload)) {
                        scope.launch { snackbar.showSnackbar("系统暂时无法启动整理，请再次提取") }
                    }
                },
                onImportLocalVideo = {
                    extracting = null
                    importVideoFor = id
                    runCatching { importPicker.launch(arrayOf("video/*")) }
                        .onFailure { scope.launch { snackbar.showSnackbar("无法打开文件选择器") } }
                },
            )
        }
    }

}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChaosCard(
    note: NoteCardUiModel,
    open: () -> Unit,
    onLongPress: (() -> Unit)?,
    selected: Boolean?,
    retry: () -> Unit,
    cancel: () -> Unit,
    reorganize: () -> Unit,
    configure: () -> Unit,
    configureAsr: () -> Unit,
    progress: DistillProgress?,
    openPassport: () -> Unit,
    extract: (() -> Unit)?,
    reExtract: (() -> Unit)?,
    importVideo: (() -> Unit)?,
    promote: () -> Unit,
    delete: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val motion = rememberPaperMotionTokens()
    var menuOpen by remember { mutableStateOf(false) }
    val time = remember(context, note.createdAt) {
        android.text.format.DateFormat.getTimeFormat(context).format(Date(note.createdAt))
    }
    val cardSelected = selected == true
    val borderColor by animateColorAsState(
        targetValue = if (cardSelected) colors.primary else subtleBorderColor(colors),
        animationSpec = motion.colorSpec(PaperMotionPolicy.MICRO_MS),
        label = "chaosCardBorder",
    )
    val stroke = cardBorder(colors, cardSelected)
    val statusKey = DistillStageKey(
        active = note.stage.active && selected == null,
        needsAction = selected == null &&
            (note.stage == DistillStage.NEEDS_WEB_EXTRACT || note.stage == DistillStage.FAILED),
        stageName = note.stage.name,
    )
    val chaosStatusTransition = rememberChaosCardTransitionSpec()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surfaceContainerLow,
        shape = PaperTokens.ShapeMd,
        border = BorderStroke(stroke.width, borderColor),
    ) {
        Column(
            Modifier.semantics { selected?.let { this.selected = it } }
                .clip(PaperTokens.ShapeMd)
                .combinedClickable(
                    onClickLabel = if (selected == null) "打开笔记" else "切换选择",
                    onClick = open,
                    onLongClick = onLongPress,
                )
                .padding(PaperTokens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(note.title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val cover by localThumbnail(note.coverImagePath)
            if (note.previewText.isNotBlank() || cover != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(note.previewText, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = colors.paperSecondaryText, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    cover?.let { bitmap ->
                        Box(Modifier.size(64.dp).clip(PaperTokens.ShapeSm)) {
                            Image(bitmap.asImageBitmap(), "封面", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (note.coverImagePath?.let(LocalThumbnailLoader::isLongImage) == true) {
                                Text(
                                    "长图",
                                    Modifier.align(Alignment.BottomEnd).padding(2.dp)
                                        .background(colors.surfaceContainerHigh.copy(alpha = 0.9f), PaperTokens.ShapeXs)
                                        .padding(horizontal = 4.dp),
                                    fontSize = 9.sp,
                                    color = colors.paperSecondaryText,
                                )
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(time, Modifier.weight(1f), fontSize = 11.sp, color = colors.paperSecondaryText, maxLines = 1)
                if (selected != null) SelectionBadge(selected)
                else Box {
                    DshIconButton(Icons.Outlined.MoreHoriz, "更多操作", { menuOpen = true },
                        size = 28.dp, tint = colors.paperSecondaryText)
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("移入笔记") }, onClick = { menuOpen = false; promote() })
                        DropdownMenuItem(text = { Text("重新整理") }, onClick = { menuOpen = false; reorganize() },
                            enabled = !note.stage.active)
                        DropdownMenuItem(text = { Text("移入回收站", color = colors.error) }, onClick = { menuOpen = false; delete() })
                    }
                }
            }
            AnimatedContent(
                targetState = statusKey,
                transitionSpec = chaosStatusTransition,
                label = "chaosCardStatus",
            ) { key ->
                when {
                    key.active -> {
                        val percent = progress?.takeIf { it.stage == note.stage }?.percent
                        val animated = rememberAnimatedProgress(PaperMotionPolicy.progressFromPercent(percent))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    Modifier.weight(1f).heightIn(min = 28.dp).clip(PaperTokens.ShapeSm)
                                        .background(colors.secondaryContainer).padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    CircularProgressIndicator(
                                        Modifier.size(12.dp),
                                        strokeWidth = 1.5.dp,
                                        color = colors.paperAccentText,
                                    )
                                    val capsuleProgress = progress?.takeIf { it.stage == note.stage }
                                    key(
                                        capsuleProgress?.cloudPhase,
                                        capsuleProgress?.completedChunks,
                                        capsuleProgress?.totalChunks,
                                        capsuleProgress?.downloadPercent,
                                        capsuleProgress?.downloadBytesRead to capsuleProgress?.downloadBytesPerSecond,
                                        capsuleProgress?.localPercent,
                                        capsuleProgress?.label,
                                    ) {
                                        Text(
                                            capsuleProgress?.label ?: note.stage.label,
                                            fontSize = 12.sp, color = colors.onSecondaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                ChaosCompactAction("取消", emphasized = false, click = cancel)
                            }
                            if (percent != null) {
                                LinearProgressIndicator(
                                    progress = { animated },
                                    modifier = Modifier.fillMaxWidth().height(2.dp).clip(PaperTokens.PillShape),
                                    color = colors.paperAccentText,
                                    trackColor = colors.outlineVariant.copy(alpha = 0.5f),
                                )
                            }
                        }
                    }
                    key.needsAction -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val needsPage = note.stage == DistillStage.NEEDS_WEB_EXTRACT
                            val message = if (needsPage) {
                                note.error?.takeIf { it.isNotBlank() }
                                    ?: if (extract != null) FOREGROUND_EXTRACT_HINT else "分享链接已变更，可以重试"
                            } else note.error.orEmpty().ifBlank { "整理失败" }
                            Text(message, fontSize = 12.sp, color = if (needsPage) colors.paperSecondaryText else colors.error)
                            val canWeb = note.sourceUrl?.let(GhostSnifferParser::platform) != null || message == PLATFORM_LOGIN_ERROR
                            val needsForeground = (needsPage && extract != null) || (!needsPage && reExtract != null)
                            val plan = chaosFailureActionPlan(
                                ChaosFailureInputs(
                                    needsForegroundExtract = needsForeground,
                                    canImportVideo = importVideo != null,
                                    canOpenWebSession = canWeb,
                                ),
                            )
                            val extras = buildList {
                                if (message == MODEL_REQUIRED_MESSAGE || message.contains("转写") ||
                                    message.startsWith("API Key") || message.contains("离线模型")
                                ) {
                                    add(ChaosCardAction.CONFIGURE_ASR)
                                } else if (!needsPage) {
                                    add(ChaosCardAction.CONFIGURE)
                                }
                            }
                            ChaosFailureActionBar(plan, overflowExtras = extras, onAction = { action ->
                                when (action) {
                                    ChaosCardAction.FOREGROUND_CAPTURE -> when {
                                        needsPage && extract != null -> extract()
                                        reExtract != null -> reExtract()
                                    }
                                    ChaosCardAction.IMPORT_VIDEO -> importVideo?.invoke()
                                    ChaosCardAction.RETRY -> retry()
                                    ChaosCardAction.WEB_SESSION -> openPassport()
                                    ChaosCardAction.CONFIGURE_ASR -> configureAsr()
                                    ChaosCardAction.CONFIGURE -> configure()
                                }
                            })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CapturedMediaPreview(note: NoteEntity, media: CapturedMedia) {
    val type = when (note.mediaType) {
        "AUDIO" -> "audio/*"
        "VIDEO" -> "video/*"
        "IMAGE" -> "image/*"
        else -> null
    }
    val localMedia = type != null
    if (!localMedia && note.distilledCollagePath == null) return
    val context = LocalContext.current
    val coverPath = UnifiedNotePayload.storedCoverPath(note.distilledCollagePath, note.mediaType)
    val image by localThumbnail(coverPath)
    var duration by remember(note.localMediaUri, note.mediaType) { mutableStateOf<Long?>(null) }
    LaunchedEffect(note.localMediaUri, note.mediaType) {
        duration = note.localMediaUri?.takeIf { note.mediaType == "VIDEO" }?.let { media.videoDuration(it) }
    }
    val open = {
        runCatching {
            val uri = media.viewingUri(requireNotNull(note.localMediaUri))
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { Toast.makeText(context, "原始媒体当前不可打开", Toast.LENGTH_SHORT).show() }
        Unit
    }
    if (image != null) {
        Box(Modifier.fillMaxWidth().heightIn(max = 120.dp).clip(PaperTokens.ShapeSm)
            .then(if (note.localMediaUri != null) Modifier.clickable(onClickLabel = "打开原始媒体", onClick = open) else Modifier)) {
            Image(requireNotNull(image).asImageBitmap(),
                when (note.mediaType) { "IMAGE" -> "图片"; "VIDEO" -> "视频预览"; else -> "媒体预览" },
                Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
            duration?.let {
                Surface(Modifier.align(Alignment.BottomEnd).padding(6.dp), shape = PaperTokens.PillShape, color = MaterialTheme.colorScheme.inverseSurface) {
                    Text(String.format(Locale.ROOT, "%02d:%02d", it / 60_000, it / 1000 % 60),
                        color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        }
    } else if (localMedia) {
        val label = when (note.mediaType) { "AUDIO" -> "音频"; "VIDEO" -> "视频"; else -> "图片" }
        if (note.localMediaUri != null) TextButton(onClick = open) { Text(if (note.mediaType == "IMAGE") "打开原图" else "打开原$label") }
        else Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
