package com.dspro.android.ui.notes

import android.widget.Toast
import androidx.activity.compose.BackHandler
import com.dspro.android.ui.PaperDivider
import com.dspro.android.ui.paperBackground
import com.dspro.android.ui.paperPressable
import com.dspro.android.data.notes.sourceUrl
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.Stable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import com.dspro.android.ui.paperGrain
import com.dspro.android.ui.paperSecondaryText
import com.dspro.android.ui.paperAccentText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.data.notes.NoteAttachmentMarkdown
import com.dspro.android.ui.MoveLocationDialog
import com.dspro.android.data.notes.NoteRevisionEntity
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.DshIconButton
import com.dspro.android.ui.DshPill
import com.dspro.android.ui.DshSheetShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private data class NoteDraft(val title: String, val folderId: String?, val projectId: String?, val pinned: Boolean, val revision: Int)
private class AttachmentRequest(val noteId: String, val insertion: AttachmentInsertion) {
    var received = false
}

/** Optional holder supplied by the caller to keep an unsaved note intact across editor remounts. */
@Stable
class NewNoteEditorState(
    title: String = "",
    content: String = "",
    folderId: String? = null,
    projectId: String? = null,
    pinned: Boolean = false,
    titleEdited: Boolean = false,
) {
    internal var document: NoteDocument? = null
    var title by mutableStateOf(title)
    var content by mutableStateOf(content)
    var folderId by mutableStateOf(folderId)
    var projectId by mutableStateOf(projectId)
    var pinned by mutableStateOf(pinned)
    var titleEdited by mutableStateOf(titleEdited)
}

internal enum class NoteEditorDestination { Settings, Reminders, Library, Location }
internal data class NoteReadingPosition(val start: Int, val end: Int, val scroll: Int)

@OptIn(ExperimentalMaterial3Api::class)
private class CollaborationSheetSizing {
    var windowHeight = 0
    val expandedTop get() = (windowHeight * 0.1f).roundToInt()

    fun lift(offset: Int): Int {
        val middle = windowHeight / 2f
        val end = if (offset < middle) expandedTop.toFloat() else windowHeight.toFloat()
        val progress = 1f - abs(offset - middle) / abs(end - middle).coerceAtLeast(1f)
        return (windowHeight * 0.05f * progress.coerceIn(0f, 1f)).roundToInt()
    }

    fun offset(state: SheetState): Int = try {
        state.requireOffset().roundToInt()
    } catch (_: IllegalStateException) {
        windowHeight / 2
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteEditorScreen(
    noteId: String,
    repository: NotesRepository,
    chaos: com.dspro.android.ai.ChaosEngineService? = null,
    onConfigureFast: () -> Unit = {},
    collaborationContent: @Composable (
        note: NoteEntity,
        captured: NoteCollaborationCapture,
        onApply: (NoteCollaborationEdit, String, Boolean) -> Unit,
    ) -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenDestination: (NoteEditorDestination) -> Unit,
    onBack: () -> Unit,
    backLabel: String = "返回目录",
    newDraft: NoteEntity? = null,
    newDraftState: NewNoteEditorState? = null,
    editorSessionState: NewNoteEditorState? = null,
    initialPosition: NoteReadingPosition? = null,
    onPosition: (NoteReadingPosition) -> Unit = {},
    registerNavigationGuard: (((() -> Unit) -> Unit)?) -> Unit = {},
    onTrashed: (Map<String, Long>) -> Unit = {},
) {
    val c = Dsh.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val hostView = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var isEditing by rememberSaveable(noteId) { mutableStateOf(newDraft != null && (newDraftState?.content ?: newDraft.content).isBlank()) }
    var focusTarget by remember(noteId) { mutableStateOf(EditorFocusTarget.BODY.takeIf { isEditing }) }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val attachmentFiles = remember(repository) { NoteAttachmentFiles(context.applicationContext, repository) }
    val noteAttachments by repository.noteAttachments(noteId).collectAsStateWithLifecycle(initialValue = emptyList())
    var detailsExpanded by remember(noteId) { mutableStateOf(false) }
    var exportingAttachment by remember { mutableStateOf<com.dspro.android.data.notes.AttachmentEntity?>(null) }
    var attachmentRequest by remember { mutableStateOf<AttachmentRequest?>(null) }
    val activeNoteId by rememberUpdatedState(noteId)
    val saveLock = remember(noteId) { Mutex() }
    val allTags by repository.tags.collectAsStateWithLifecycle(initialValue = emptyList())
    val revisions by repository.observeRevisions(noteId).collectAsStateWithLifecycle(initialValue = emptyList())
    val manualRevisions = remember(revisions) { revisions.filter { it.kind == "manual" } }

    var title by remember(noteId, newDraftState) { mutableStateOf(newDraftState?.title.orEmpty()) }
    var titleEdited by remember(noteId, newDraftState) { mutableStateOf(newDraftState?.titleEdited ?: false) }
    var document by remember(noteId, newDraft, newDraftState) {
        mutableStateOf(editorSessionState?.document ?: if (newDraft != null) NoteDocument(newDraftState?.content ?: newDraft.content) else null)
    }
    fun dismissInput() {
        (hostView.findFocus() as? MarkdownInput)?.let {
            it.finishComposition()
            it.clearFocus()
        }
        focusManager.clearFocus(force = true)
        document?.let { current ->
            if (current.value.composition != null) current.edit(current.value.copy(composition = null))
        }
        keyboard?.hide()
        isEditing = false
        focusTarget = null
    }
    var attachmentMenu by remember(noteId, document) { mutableStateOf<AttachmentInsertion?>(null) }
    var attachmentAnchor by remember { mutableStateOf(IntRect.Zero) }
    var editorOrigin by remember { mutableStateOf(IntOffset.Zero) }
    var folderId by remember(noteId, newDraft, newDraftState) { mutableStateOf(if (newDraftState != null) newDraftState.folderId else newDraft?.folderId) }
    var projectId by remember(noteId, newDraft, newDraftState) { mutableStateOf(if (newDraftState != null) newDraftState.projectId else newDraft?.projectId) }
    var pinned by remember(noteId, newDraft, newDraftState) { mutableStateOf(newDraftState?.pinned ?: newDraft?.pinned ?: false) }
    var selectedTagIds by remember(noteId) { mutableStateOf<List<String>>(emptyList()) }
    var persistedEditorText by remember(noteId) { mutableStateOf<Pair<String, String>?>(null) }
    var deleting by remember(noteId) { mutableStateOf(false) }
    var hydrated by remember(noteId) { mutableStateOf(newDraft != null) }
    var editorDirty by remember(noteId) { mutableStateOf(newDraft != null) }
    var noteMissing by remember(noteId) { mutableStateOf(false) }
    val loaded = document != null && hydrated
    val meaningfulNewNote = newDraft != null && (document?.readMarkdown()?.isNotBlank() == true || (titleEdited && title.isNotBlank()) || revisions.isNotEmpty() || noteAttachments.isNotEmpty())
    var draftSaved by remember(noteId) { mutableStateOf(false) }
    val storedNote by remember(repository, noteId) { repository.observeNote(noteId) }.collectAsStateWithLifecycle(initialValue = null)
    val transcriptMeta by repository.observeTranscriptMeta(noteId).collectAsStateWithLifecycle(initialValue = null)
    var showTranscriptSheet by remember(noteId) { mutableStateOf(false) }
    var reorganizingTranscript by remember(noteId) { mutableStateOf(false) }
    val updatedAt = storedNote?.updatedAt
    val folders by repository.folders.collectAsStateWithLifecycle(initialValue = emptyList())
    val groupLabel = folders.firstOrNull { it.id == folderId }?.name ?: "未分组"
    var showDerived by remember(noteId) { mutableStateOf(false) }
    var derivedLoading by remember(noteId) { mutableStateOf(false) }
    var fastEnabled by remember(chaos) { mutableStateOf(false) }
    var distillEnabled by remember(chaos) { mutableStateOf(false) }
    LaunchedEffect(chaos) {
        withContext(Dispatchers.IO) { (chaos?.canPredict() == true) to (chaos?.canDistill() == true) }.let { (fast, main) ->
            fastEnabled = fast
            distillEnabled = main
        }
    }
    val derived = remember(storedNote?.derivedJson) { com.dspro.android.ai.ChaosDerived.cached(storedNote?.derivedJson) }
    var matchedDerivedText by remember(noteId) { mutableStateOf<Pair<String, String>?>(null) }
    val sheetText = if (showDerived) document?.readMarkdown() else null
    LaunchedEffect(sheetText, storedNote?.contentHash) {
        val text = sheetText ?: return@LaunchedEffect
        val hash = storedNote?.contentHash ?: return@LaunchedEffect
        val sameBody = withContext(Dispatchers.Default) { hash == com.dspro.android.ai.contentDigest(text) }
        matchedDerivedText = (text to hash).takeIf { sameBody }
    }
    val derivedCurrent = matchedDerivedText?.let { (text, hash) -> text == sheetText && hash == storedNote?.contentHash } == true
    var saveLabel by remember(noteId) { mutableStateOf("自动保存") }
    var collaboration by remember(noteId) { mutableStateOf<NoteCollaborationCapture?>(null) }
    var undoSnapshot by remember(noteId) { mutableStateOf<TextFieldValue?>(null) }
    var appliedRevision by remember(noteId) { mutableIntStateOf(-1) }
    var appliedTextChange by remember(noteId) { mutableStateOf(false) }
    var showGuide by remember(noteId) { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var missingWikiTitle by remember(noteId) { mutableStateOf<String?>(null) }
    var showTagSheet by remember { mutableStateOf(false) }
    var showVersionSave by remember { mutableStateOf(false) }
    var showVersionHistory by remember { mutableStateOf(false) }
    var showNewFolder by remember { mutableStateOf(false) }
    var renameRevision by remember { mutableStateOf<NoteRevisionEntity?>(null) }
    var versionBusy by remember(noteId) { mutableStateOf(false) }
    var versionSaveFailed by remember(noteId) { mutableStateOf(false) }
    var renameFailed by remember(noteId) { mutableStateOf(false) }
    var versionName by remember { mutableStateOf("") }
    var newFolderName by remember { mutableStateOf("") }
    var newTagName by remember { mutableStateOf("") }
    var leaving by remember(noteId) { mutableStateOf(false) }

    LaunchedEffect(noteId) {
        if (newDraft != null) return@LaunchedEffect
        var note = repository.getNote(noteId)
        if (note?.mediaType == "VIDEO" && !note.isChaosEntry && note.distillStatus == "DONE" && note.content.isBlank()) {
            com.dspro.android.ai.ChaosDerived.cached(note.derivedJson)?.toMarkdown()?.let { body ->
                repository.recoverVideoBody(noteId, body)
                note = repository.getNote(noteId)
            }
        }
        val initialNote = note
        if (initialNote == null) {
            noteMissing = true
            return@LaunchedEffect
        }
        persistedEditorText = initialNote.title to initialNote.content
        title = initialNote.title
        folderId = initialNote.folderId
        projectId = initialNote.projectId
        pinned = initialNote.pinned
        selectedTagIds = repository.tagIds(noteId)
        val staleSessionBody = document?.readMarkdown().orEmpty()
        val mustResyncBody = document == null ||
            (initialNote.content.isNotBlank() && staleSessionBody.isBlank()) ||
            (!editorDirty && staleSessionBody != initialNote.content)
        if (mustResyncBody) {
            editorDirty = false
            document = NoteDocument(initialNote.content).apply {
                initialPosition?.let { position ->
                    val selection = androidx.compose.ui.text.TextRange(
                        position.start.coerceIn(0, initialNote.content.length), position.end.coerceIn(0, initialNote.content.length),
                    )
                    edit(value.copy(selection = selection))
                    scrollY = position.scroll.coerceAtLeast(0)
                }
                if (initialPosition == null && initialNote.isChaosEntry && initialNote.distillStatus == "SKIPPED") {
                    edit(value.copy(selection = androidx.compose.ui.text.TextRange(initialNote.content.length)))
                }
            }
        }
        hydrated = true
    }

    val latestPositionCallback by rememberUpdatedState(onPosition)
    LaunchedEffect(noteId, document) {
        val current = document ?: return@LaunchedEffect
        snapshotFlow { NoteReadingPosition(current.value.selection.start, current.value.selection.end, current.scrollY) }
            .collect { latestPositionCallback(it) }
    }

    val currentDraftContent = document?.readMarkdown().orEmpty()
    SideEffect {
        editorSessionState?.document = document
        if (newDraft != null && newDraftState != null) {
            newDraftState.title = title
            newDraftState.titleEdited = titleEdited
            newDraftState.content = currentDraftContent
            newDraftState.folderId = folderId
            newDraftState.projectId = projectId
            newDraftState.pinned = pinned
        }
    }

    fun adoptSavedText(current: NoteDocument, before: Pair<String, String>, saved: NoteEntity) {
        if (title == before.first) title = saved.title
        if (current.readMarkdown() == before.second && current.value.composition == null && before.second != saved.content) {
            val selection = current.value.selection
            current.edit(TextFieldValue(saved.content, androidx.compose.ui.text.TextRange(
                selection.start.coerceAtMost(saved.content.length), selection.end.coerceAtMost(saved.content.length),
            )))
        }
        persistedEditorText = saved.title to saved.content
    }

    val composingBody = document?.value?.composition != null
    LaunchedEffect(hydrated, storedNote?.title, storedNote?.content, composingBody) {
        if (!hydrated || newDraft != null || composingBody || deleting) return@LaunchedEffect
        saveLock.withLock {
            val baseline = persistedEditorText ?: return@withLock
            val current = document ?: return@withLock
            val saved = repository.getNote(noteId) ?: return@withLock
            adoptSavedText(current, baseline, saved)
        }
    }

    suspend fun persistDraft(allowDeleting: Boolean = false, force: Boolean = false) {
        saveLock.withLock {
            if (!hydrated || deleting && !allowDeleting) return@withLock
            val current = document ?: return@withLock
            val draft = NoteDraft(title, folderId, projectId, pinned, current.revision)
            val markdown = current.readMarkdown()
            val baseline = persistedEditorText
            val userCommitted = when {
                newDraft != null -> true
                baseline == null -> false
                else -> markdown != baseline.second || title != baseline.first
            }
            val metadataDirty = newDraft == null && storedNote?.let {
                folderId != it.folderId || pinned != it.pinned
            } == true
            if (newDraft == null && !force && !userCommitted && !metadataDirty) return@withLock
            val savedTitle = if (newDraft != null && !titleEdited || draft.title.isBlank()) {
                NoteAttachmentMarkdown.automaticTitle(markdown)
            } else draft.title
            if (newDraft != null) {
                val saved = repository.upsertNewNoteDraft(noteId, savedTitle, markdown, draft.folderId, draft.projectId, draft.pinned, titleEdited)
                draftSaved = saved != null
                if (saved != null) repository.setTags(noteId, selectedTagIds)
            } else {
                val baselineSnapshot = baseline ?: return@withLock
                if (current.value.composition != null) return@withLock
                val saved = repository.updateNote(
                    id = noteId, title = if (draft.title == baselineSnapshot.first) draft.title else savedTitle,
                    content = markdown, folderId = draft.folderId, pinned = draft.pinned,
                    previousEditorText = baselineSnapshot,
                    userCommitted = userCommitted,
                ) ?: return@withLock
                adoptSavedText(current, draft.title to markdown, saved)
                editorDirty = false
            }
            if (document === current && draft == NoteDraft(title, folderId, projectId, pinned, current.revision)) {
                if (newDraft == null && title.isBlank() || newDraft != null && !titleEdited) title = savedTitle
                saveLabel = "已保存"
            }
        }
    }

    suspend fun trySave(): Boolean = try {
        persistDraft()
        true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        saveLabel = "保存失败"
        false
    }

    fun queueDerived() {
        val engine = chaos ?: return
        val text = document?.readMarkdown()?.takeIf { it.isNotBlank() } ?: return
        if (!distillEnabled || deleting || storedNote?.distillStatus == "PENDING") return
        derivedLoading = true
        engine.syncDerivedBlocks(noteId, text) { success ->
            scope.launch {
                derivedLoading = false
                if (!success) Toast.makeText(context, "AI 视图生成失败，请重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openDerived() {
        dismissInput()
        showDerived = true
    }

    if (showDerived) DerivedPaperSheet(derived, derivedLoading, derived != null && !derivedCurrent, distillEnabled,
        onDismiss = { showDerived = false },
        onRefresh = { scope.launch { if (trySave()) queueDerived() } },
        onOptions = { showDerived = false; onConfigureFast() },
        onReplace = { replacement ->
            if (derivedCurrent) {
                document?.edit(TextFieldValue(replacement, androidx.compose.ui.text.TextRange(replacement.length)))
                showDerived = false
            }
        },
    )

    fun retrySave() {
        scope.launch {
            saveLabel = "自动保存中"
            if (!trySave()) Toast.makeText(context, "保存失败，请重试", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(noteId) {
        snapshotFlow {
            val base = persistedEditorText
            val current = document?.takeIf { hydrated }
            val dirty = current != null && base != null && (
                newDraft != null ||
                    current.readMarkdown() != base.second || title != base.first ||
                    storedNote?.let { folderId != it.folderId || pinned != it.pinned } == true
            )
            if (dirty) current to NoteDraft(title, folderId, projectId, pinned, current.revision) else null
        }.collectLatest { draft ->
            if (draft != null) {
                saveLabel = "自动保存中"
                delay(500)
                trySave()
            }
        }
    }

    DisposableEffect(lifecycleOwner, noteId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && document != null) {
                lifecycleOwner.lifecycleScope.launch { trySave() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (document != null) lifecycleOwner.lifecycleScope.launch { trySave() }
        }
    }

    LaunchedEffect(selectedTagIds, loaded, newDraft, meaningfulNewNote) {
        if (loaded && (newDraft == null || meaningfulNewNote)) repository.setTags(noteId, selectedTagIds)
    }

    LaunchedEffect(noteId) {
        while (true) {
            delay(10 * 60 * 1000L)
            val markdown = document?.readMarkdown()
            val canKeepNewDraft = newDraft == null || !markdown.isNullOrBlank() || (titleEdited && title.isNotBlank())
            if (!markdown.isNullOrBlank() && canKeepNewDraft) {
                if (newDraft != null && !trySave()) continue
                try {
                    repository.saveVersion(noteId, markdown, "自动检查点", "auto")
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    android.util.Log.w("NoteEditor", "Automatic version checkpoint could not be saved")
                }
            }
        }
    }

    fun saveAndLeave(action: suspend () -> Unit) {
        if (leaving) return
        dismissInput()
        leaving = true
        scope.launch {
            try {
                if (trySave()) action()
                else Toast.makeText(context, "保存失败，请重试", Toast.LENGTH_SHORT).show()
            } finally {
                leaving = false
            }
        }
    }

    val currentNavigation by rememberUpdatedState<(()->Unit)->Unit> { action -> saveAndLeave { action() } }
    DisposableEffect(noteId) {
        registerNavigationGuard { action -> currentNavigation(action) }
        onDispose { registerNavigationGuard(null) }
    }

    fun openTagSheet() {
        if (!loaded) return
        if (newDraft == null || draftSaved || storedNote != null) {
            showTagSheet = true
        } else {
            Toast.makeText(context, "首次保存后可以添加标签", Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler { if (isEditing) dismissInput() else saveAndLeave { onBack() } }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var shownIme by remember(noteId) { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) shownIme = true
        else if (shownIme) {
            shownIme = false
            if (isEditing) dismissInput()
        }
    }

    LaunchedEffect(appliedRevision, collaboration != null) {
        if (collaboration == null && undoSnapshot != null) {
            delay(4_000)
            undoSnapshot = null
        }
    }

    fun copyAll() {
        scope.launch {
            val markdown = document?.readMarkdown() ?: return@launch
            clipboard.setText(AnnotatedString(markdown))
            Toast.makeText(context, "已复制全文", Toast.LENGTH_SHORT).show()
        }
    }

    collaboration?.let { captured ->
        val sheetState = rememberModalBottomSheetState()
        var applying by remember(captured) { mutableStateOf(false) }
        val sizing = remember { CollaborationSheetSizing() }
        ModalBottomSheet(
            onDismissRequest = { collaboration = null },
            sheetState = sheetState,
            shape = DshSheetShape,
            containerColor = MaterialTheme.colorScheme.background,
            modifier = Modifier.layout { measurable, constraints ->
                // Keep Material's anchors based on the whole window. Lift its half anchor to 55%.
                sizing.windowHeight = constraints.maxHeight
                val sheet = measurable.measure(constraints)
                layout(sheet.width, sheet.height) {
                    sheet.placeRelative(0, -sizing.lift(sizing.offset(sheetState)))
                }
            },
        ) {
            // Cap the measured sheet at 90%, then keep the composer within the visible part.
            Box(Modifier.fillMaxWidth().layout { measurable, constraints ->
                val fullContentHeight = (constraints.maxHeight - sizing.expandedTop).coerceAtLeast(0)
                val offset = sizing.offset(sheetState)
                val clippedHeight = (offset - sizing.lift(offset) - sizing.expandedTop).coerceAtLeast(0)
                val visibleHeight = (fullContentHeight - clippedHeight).coerceAtLeast(0)
                val chat = measurable.measure(constraints.copy(minHeight = visibleHeight, maxHeight = visibleHeight))
                layout(chat.width, fullContentHeight) { chat.placeRelative(0, 0) }
            }) {
                val collaborationTitle = if (newDraft != null && !titleEdited || title.isBlank()) {
                    NoteAttachmentMarkdown.automaticTitle(captured.fullText).ifBlank { "无标题笔记" }
                } else title
                val note = NoteEntity(
                    noteId, collaborationTitle, captured.fullText, folderId, projectId, pinned,
                    createdAt = storedNote?.createdAt ?: newDraft?.createdAt ?: 0L, updatedAt = updatedAt ?: 0L,
                )
                collaborationContent(note, captured, apply@{ action, reply, useSelection ->
                    val current = document ?: return@apply
                    if (collaboration !== captured || applying) return@apply
                    val previous = current.value
                    val next = captured.apply(previous, useSelection, action, reply)
                    if (next == null) {
                        Toast.makeText(context, "正文已变化，请重新打开 AI 协作", Toast.LENGTH_SHORT).show()
                        return@apply
                    }
                    applying = true
                    if (next != previous) {
                        undoSnapshot = previous
                        appliedTextChange = next.text != previous.text
                        current.edit(next)
                        editorDirty = true
                        appliedRevision = current.revision
                    }
                    scope.launch {
                        sheetState.hide()
                        if (collaboration === captured) collaboration = null
                    }
                })
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val markdown = document?.readMarkdown() ?: return@launch
                try {
                    withContext(Dispatchers.IO) {
                        val stream = checkNotNull(context.contentResolver.openOutputStream(uri))
                        stream.use { it.write(NoteAttachmentMarkdown.withoutImageSizes(markdown).toByteArray(Charsets.UTF_8)) }
                    }
                    Toast.makeText(context, "已导出 Markdown", Toast.LENGTH_SHORT).show()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    Toast.makeText(context, "导出失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun isCurrent(request: AttachmentRequest): Boolean =
        activeNoteId == request.noteId && !leaving && request.insertion.matches(document)

    fun chooseAgain() {
        Toast.makeText(context, "正文位置已变化，请重新选择附件", Toast.LENGTH_LONG).show()
    }

    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val request = attachmentRequest
        if (request?.received == true) return@rememberLauncherForActivityResult
        if (uri == null) attachmentRequest = null
        else if (request == null) chooseAgain()
        else {
            request.received = true
            scope.launch {
                try {
                    val row = attachmentFiles.importIfCurrent(request.noteId, uri, { isCurrent(request) }) { row ->
                        request.insertion.insert(NoteAttachmentFiles.reference(row))
                    }
                    if (row == null) chooseAgain()
                    else if (!trySave()) Toast.makeText(context, "附件已导入，正文保存失败，请重试保存", Toast.LENGTH_LONG).show()
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) { Toast.makeText(context, error.message ?: "附件导入失败", Toast.LENGTH_LONG).show() }
                finally { attachmentRequest = null }
            }
        }
    }

    fun launchAttachmentPicker(insertion: AttachmentInsertion, mime: String) {
        if (attachmentRequest != null) return
        val request = AttachmentRequest(noteId, insertion)
        if (!isCurrent(request)) {
            chooseAgain()
            return
        }
        attachmentRequest = request
        try {
            attachmentPicker.launch(arrayOf(mime))
        } catch (_: Exception) {
            attachmentRequest = null
            Toast.makeText(context, "无法打开选择器", Toast.LENGTH_SHORT).show()
        }
    }
    val singleAttachmentExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val row = exportingAttachment
        exportingAttachment = null
        if (uri != null && row != null) scope.launch {
            try { attachmentFiles.exportFile(row, uri); Toast.makeText(context, "附件副本已导出", Toast.LENGTH_SHORT).show() }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { Toast.makeText(context, "附件导出失败", Toast.LENGTH_SHORT).show() }
        }
    }
    val bundleExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            try { attachmentFiles.export(noteId, document?.readMarkdown().orEmpty(), uri); Toast.makeText(context, "已导出 Markdown 与附件", Toast.LENGTH_SHORT).show() }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { Toast.makeText(context, "附件导出失败，请检查副本是否存在", Toast.LENGTH_LONG).show() }
        }
    }

    missingWikiTitle?.let { target ->
        AlertDialog(
            onDismissRequest = { missingWikiTitle = null },
            title = { Text("未找到双链笔记") },
            text = { Text("在当前项目中创建《$target》？") },
            confirmButton = { TextButton(onClick = {
                missingWikiTitle = null
                saveAndLeave { onOpenNote(repository.findOrCreateByTitle(target, projectId).id) }
            }) { Text("创建笔记") } },
            dismissButton = { TextButton(onClick = { missingWikiTitle = null }) { Text("取消") } },
        )
    }

    fun openGuide() {
        dismissInput()
        showGuide = true
    }

    if (showGuide) document?.let { current ->
        MarkdownGuideSheet(onDismiss = { showGuide = false }, onInsert = { example ->
            insertMarkdownExample(current, example.source, example.block)
            showGuide = false
        })
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.paperBackground).paperGrain(c.onSurface).imePadding().navigationBarsPadding()) {
        if (noteMissing) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("笔记已不存在", color = c.muted)
            TextButton(onClick = { onBack() }) { Text(backLabel) }
        } else Column(Modifier.fillMaxSize().onGloballyPositioned {
            val origin = it.positionInRoot()
            editorOrigin = IntOffset(origin.x.roundToInt(), origin.y.roundToInt())
        }, horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DshIconButton(Icons.AutoMirrored.Outlined.ArrowBack, backLabel, { saveAndLeave { onBack() } }, size = 48.dp)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (saveLabel == "保存失败") TextButton(onClick = { retrySave() }) { Text("保存失败 · 重试", fontSize = 11.sp) }
                    else if (saveLabel == "自动保存中") Text(saveLabel, color = c.subtle, style = MaterialTheme.typography.labelSmall)
                }
                if (storedNote?.isChaosEntry == true) {
                    val promoteSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    OutlinedButton(
                        onClick = {
                            saveAndLeave {
                                try {
                                    repository.promoteChaosToFormal(noteId, projectId)
                                    folderId = null
                                    Toast.makeText(context, "已移入笔记", Toast.LENGTH_SHORT).show()
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    Toast.makeText(context, "移入笔记失败，请重试", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = hydrated && !leaving,
                        interactionSource = promoteSource,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .height(40.dp)
                            .paperPressable(
                                enabled = hydrated && !leaving,
                                interactionSource = promoteSource,
                                hapticOnRelease = hydrated && !leaving,
                            ),
                    ) { Text("移入笔记", style = MaterialTheme.typography.labelMedium) }
                }
                Box {
                    DshIconButton(Icons.Outlined.MoreVert, "更多", { if (loaded) showMore = true }, size = 48.dp, iconSize = 20.dp)
                    DropdownMenu(expanded = showMore, onDismissRequest = { showMore = false }) {
                        storedNote?.sourceUrl?.let { url ->
                            DropdownMenuItem(text = { Text("打开原链接") }, onClick = {
                                showMore = false
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                        .addCategory(android.content.Intent.CATEGORY_BROWSABLE))
                                }.onFailure { Toast.makeText(context, "无法打开原链接", Toast.LENGTH_SHORT).show() }
                            })
                        }
                        DropdownMenuItem(text = { Text("Markdown 语法指南") }, onClick = {
                            showMore = false
                            openGuide()
                        })
                        DropdownMenuItem(text = { Text("标签") }, onClick = { showMore = false; openTagSheet() })
                        DropdownMenuItem(
                            text = { Text("版本历史（${manualRevisions.size}）") },
                            leadingIcon = { Icon(Icons.Outlined.History, null, Modifier.size(16.dp), tint = c.muted) },
                            onClick = { showMore = false; showVersionHistory = true },
                        )
                        DropdownMenuItem(text = { Text("目录") }, onClick = {
                            showMore = false
                            saveAndLeave { onOpenDestination(NoteEditorDestination.Library) }
                        })
                        DropdownMenuItem(text = { Text("查看标题和位置") }, onClick = {
                            showMore = false
                            onOpenDestination(NoteEditorDestination.Location)
                        })
                        DropdownMenuItem(text = { Text("移动位置") }, onClick = { showMore = false; detailsExpanded = true })
                        NoteDestinationMenu { destination ->
                            showMore = false
                            saveAndLeave { onOpenDestination(destination) }
                        }
                        DropdownMenuItem(text = { Text("复制笔记（含版本与附件）") }, onClick = {
                            showMore = false
                            saveAndLeave { val copied = repository.copyNote(noteId); onOpenNote(copied.id) }
                        })
                        DropdownMenuItem(
                            text = { Text("复制全文") },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)) },
                            onClick = { showMore = false; copyAll() },
                        )
                        transcriptMeta?.let {
                            DropdownMenuItem(
                                text = { Text("逐字稿") },
                                onClick = { showMore = false; showTranscriptSheet = true },
                            )
                            if (storedNote?.isChaosEntry == true && chaos != null) {
                                DropdownMenuItem(
                                    text = { Text("重新整理") },
                                    enabled = !reorganizingTranscript,
                                    onClick = {
                                        showMore = false
                                        if (reorganizingTranscript) return@DropdownMenuItem
                                        reorganizingTranscript = true
                                        chaos.distillChaosItem(noteId, force = true)
                                        reorganizingTranscript = false
                                    },
                                )
                            }
                        }
                        if (newDraft == null || meaningfulNewNote || storedNote != null) {
                            DropdownMenuItem(
                                text = { Text("保存版本…", fontSize = 12.sp) },
                                leadingIcon = { Icon(Icons.Outlined.Save, null, Modifier.size(16.dp), tint = c.muted) },
                                onClick = { showMore = false; versionName = ""; versionSaveFailed = false; showVersionSave = true },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (noteAttachments.isEmpty()) "导出 Markdown" else "导出 Markdown 和附件（ZIP）", fontSize = 12.sp) },
                            leadingIcon = { Icon(Icons.Outlined.Save, null, Modifier.size(16.dp), tint = c.muted) },
                            onClick = {
                                showMore = false
                                val safeName = (title.ifBlank { "笔记" }).replace(Regex("[\\\\/:*?\"<>|]"), "_")
                                if (noteAttachments.isEmpty()) exportLauncher.launch("$safeName.md")
                                else bundleExport.launch("$safeName.zip")
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(if (pinned) "取消置顶" else "置顶笔记", fontSize = 12.sp) },
                            leadingIcon = { Icon(Icons.Outlined.PushPin, null, Modifier.size(16.dp), tint = c.muted) },
                            onClick = { showMore = false; pinned = !pinned; editorDirty = true },
                        )
                        DropdownMenuItem(
                            text = { Text("移入回收站", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) },
                            onClick = { showMore = false; showDeleteDialog = true },
                        )
                    }
                }
            }
            PaperDivider()
            val current = document
            if (current != null && loaded) {
                key(current) {
                    ContinuousNoteEditor(
                        document = current,
                        isEditing = isEditing,
                        focusBody = focusTarget == EditorFocusTarget.BODY,
                        onFocusApplied = { focusTarget = null },
                        onEditBody = { offset ->
                            if (offset != null) current.edit(current.value.copy(selection = TextRange(offset), composition = null))
                            isEditing = true
                            editorDirty = true
                            focusTarget = EditorFocusTarget.BODY
                        },
                        dismissInput = ::dismissInput,
                        header = {
                            NoteTitleField(title, isEditing, focusTarget == EditorFocusTarget.TITLE,
                                onFocusApplied = { focusTarget = null },
                                onEdit = { isEditing = true; focusTarget = EditorFocusTarget.TITLE },
                                onChange = { title = it; editorDirty = true; if (newDraft != null) titleEdited = true })
                            val body = current.value.text
                            val characterCount = remember(body) { body.codePoints().filter { !Character.isWhitespace(it) }.count() }
                            val time = updatedAt
                            val characterLabel = if (characterCount == 0L && storedNote?.distillStatus == "PENDING")
                                "正在整理" else "$characterCount 字"
                            Row(
                                Modifier.widthIn(max = 720.dp).fillMaxWidth()
                                    .padding(horizontal = EditorHorizontalPaddingDp.dp).padding(top = 4.dp, bottom = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "$characterLabel · $groupLabel · ${time?.let { "更新于 ${relativeTime(it)}" } ?: "新笔记"}",
                                    modifier = Modifier.weight(1f, fill = false),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.paperSecondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                transcriptMeta?.let { meta ->
                                    DshPill(
                                        text = transcriptMetaLabel(meta),
                                        modifier = Modifier.padding(start = 8.dp),
                                        onClick = { showTranscriptSheet = true },
                                    )
                                }
                            }
                            storedNote?.takeIf { it.mediaType == "IMAGE" || it.mediaType == "VIDEO" || it.distilledCollagePath != null }?.let { note ->
                                chaos?.let { Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                                    com.dspro.android.ui.chaos.CapturedMediaPreview(note, it.media)
                                } }
                            }
                        },
                        attachments = noteAttachments,
                        attachmentFiles = attachmentFiles,
                        attachmentBusy = attachmentRequest != null,
                        attachmentMenuOpen = attachmentMenu != null,
                        onAttachmentAnchor = { attachmentAnchor = it },
                        onAttachmentMenu = { attachmentMenu = it },
                        onImageExport = { row ->
                            exportingAttachment = row
                            singleAttachmentExport.launch(row.name)
                        },
                        onImageReplace = { insertion -> launchAttachmentPicker(insertion, "image/*") },
                        onMarkdownGuide = ::openGuide,
                        onDerived = ::openDerived,
                        ghostRequest = if (fastEnabled && chaos != null && !showDerived && collaboration == null) {
                            { prefix, suffix -> chaos.predictGhostText(noteId, projectId, title, prefix, suffix, storedNote?.summary80) }
                        } else null,
                        onCollaborate = { field ->
                            undoSnapshot = null
                            collaboration = NoteCollaborationCapture(field)
                        },
                        undoOverlay = {
                            AnimatedVisibility(
                                visible = collaboration == null && undoSnapshot != null && appliedRevision == current.revision,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                Surface(shape = RoundedCornerShape(50), color = c.surfaceContainer, shadowElevation = 4.dp) {
                                    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("已应用 AI 修改", style = MaterialTheme.typography.labelMedium)
                                        TextButton(onClick = {
                                            val snapshot = undoSnapshot
                                            if (snapshot != null && appliedRevision == current.revision) {
                                                if (appliedTextChange) current.undo()
                                                if (current.value != snapshot) current.edit(snapshot)
                                            }
                                            undoSnapshot = null
                                        }) { Text("撤销", color = MaterialTheme.colorScheme.primary) }
                                    }
                                }
                            }
                        },
                        onWikiLink = { target ->
                            saveAndLeave {
                                val note = repository.findInProject(target, projectId)
                                if (note == null) missingWikiTitle = target else onOpenNote(note.id)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("加载中…", color = c.subtle, fontSize = 12.sp)
                }
            }
        }
        attachmentMenu?.let { insertion ->
            AttachmentMenu(
                anchor = attachmentAnchor.translate(-editorOrigin),
                attachments = noteAttachments,
                onDismiss = { attachmentMenu = null },
                onAttach = { attachmentMenu = null; launchAttachmentPicker(insertion, "*/*") },
                onPhoto = { attachmentMenu = null; launchAttachmentPicker(insertion, "image/*") },
                onExport = { row ->
                    attachmentMenu = null
                    exportingAttachment = row
                    singleAttachmentExport.launch(NoteAttachmentFiles.safeName(row.name))
                },
                modifier = Modifier.matchParentSize(),
            )
        }
    }

    if (detailsExpanded) EditorMoveLocationDialog(
        repository, projectId, folderId, newDraft != null,
        onDismiss = { detailsExpanded = false },
        onMove = { project, destination ->
            saveLock.withLock {
                if (newDraft != null) repository.validateMoveDestination(project, destination)
                else repository.moveToFolder(noteId, destination)
                projectId = project
                folderId = destination
                editorDirty = true
            }
        },
    )

    if (showNewFolder) {
        AlertDialog(
            onDismissRequest = { showNewFolder = false },
            containerColor = c.surface,
            title = { Text("新建分类", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    placeholder = { Text("例如：产品 / 阅读", fontSize = 12.sp, color = c.subtle) },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newFolderName.isNotBlank()) {
                        scope.launch {
                            val folder = repository.createFolder(newFolderName.trim(), projectId)
                            folderId = folder.id
                            newFolderName = ""
                            showNewFolder = false
                        }
                    }
                }) { Text("创建并选中", color = c.accent) }
            },
            dismissButton = { TextButton(onClick = { showNewFolder = false }) { Text("取消", color = c.muted) } },
        )
    }

    if (showVersionSave) {
        AlertDialog(
            onDismissRequest = { if (!versionBusy) showVersionSave = false },
            containerColor = c.surface,
            title = { Text("保存版本", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    OutlinedTextField(
                        value = versionName,
                        onValueChange = { versionName = it; versionSaveFailed = false },
                        enabled = !versionBusy,
                        isError = versionSaveFailed,
                        supportingText = { if (versionSaveFailed) Text("版本保存失败，请重试") },
                        placeholder = { Text("版本名称，例如：方案定稿", fontSize = 12.sp, color = c.subtle) },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("工作副本仍会自动保存；这个版本不会被自动覆盖。", color = c.subtle, fontSize = 9.5.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !versionBusy, onClick = {
                    if (versionBusy) return@TextButton
                    versionBusy = true
                    scope.launch {
                        try {
                            val markdown = document?.readMarkdown() ?: return@launch
                            if (newDraft != null && markdown.isBlank() && !(titleEdited && title.isNotBlank()) && revisions.isEmpty() && noteAttachments.isEmpty()) {
                                showVersionSave = false
                                return@launch
                            }
                            if (newDraft != null && !trySave()) {
                                versionSaveFailed = true
                                return@launch
                            }
                            val name = versionName.ifBlank { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()) }
                            repository.saveVersion(noteId, markdown, name, "manual")
                            versionName = ""
                            showVersionSave = false
                            Toast.makeText(context, "版本已保存", Toast.LENGTH_SHORT).show()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            versionSaveFailed = true
                        } finally {
                            versionBusy = false
                        }
                    }
                }) { Text("保存", color = c.accent) }
            },
            dismissButton = { TextButton(enabled = !versionBusy, onClick = { showVersionSave = false }) { Text("取消", color = c.muted) } },
        )
    }

    renameRevision?.let { revision ->
        AlertDialog(
            onDismissRequest = { if (!versionBusy) renameRevision = null },
            title = { Text("重命名版本") },
            text = {
                OutlinedTextField(versionName, { versionName = it; renameFailed = false },
                    enabled = !versionBusy, singleLine = true, isError = renameFailed,
                    supportingText = { if (renameFailed) Text("名称保存失败，请重试") })
            },
            confirmButton = {
                TextButton(enabled = !versionBusy && versionName.isNotBlank(), onClick = {
                    if (versionBusy) return@TextButton
                    versionBusy = true
                    scope.launch {
                        try {
                            repository.renameVersion(noteId, revision.id, versionName)
                            renameRevision = null
                            versionName = ""
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            renameFailed = true
                        } finally {
                            versionBusy = false
                        }
                    }
                }) { Text("保存名称") }
            },
            dismissButton = { TextButton(enabled = !versionBusy, onClick = { renameRevision = null }) { Text("取消") } },
        )
    }

    if (showVersionHistory) {
        ModalBottomSheet(
            onDismissRequest = { if (!versionBusy) showVersionHistory = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = DshSheetShape,
            containerColor = c.surfaceContainer,
            dragHandle = { BottomSheetDefaults.DragHandle(color = c.hairlineStrong) },
        ) {
            LazyColumn(
                Modifier.navigationBarsPadding().heightIn(max = 560.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text("版本历史", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("恢复前会保存当前正文。", color = c.muted, fontSize = 11.sp)
                }
                if (manualRevisions.isEmpty()) {
                    item { Text("还没有手动版本，可从更多菜单保存版本。", color = c.subtle, fontSize = 12.sp) }
                }
                items(manualRevisions, key = { it.id }) { revision ->
                    VersionRow(
                        revision, enabled = !versionBusy && document != null,
                        onRename = { versionName = revision.name; renameFailed = false; renameRevision = revision },
                        onRestore = restore@{
                            val current = document ?: return@restore
                            if (versionBusy) return@restore
                            val before = current.revision
                            val markdown = current.readMarkdown()
                            versionBusy = true
                            scope.launch {
                                try {
                                    if (!trySave()) {
                                        Toast.makeText(context, "当前正文保存失败，请重试恢复", Toast.LENGTH_LONG).show()
                                        return@launch
                                    }
                                    try {
                                        repository.saveVersion(noteId, markdown, "恢复前", "auto")
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (_: Exception) {
                                        Toast.makeText(context, "恢复前的版本保存失败，请重试恢复", Toast.LENGTH_LONG).show()
                                        return@launch
                                    }
                                    if (leaving || activeNoteId != noteId || document !== current || current.revision != before) {
                                        Toast.makeText(context, "正文已变化，请重试恢复", Toast.LENGTH_LONG).show()
                                        return@launch
                                    }
                                    document = NoteDocument(revision.content)
                                    showVersionHistory = false
                                    val message = if (trySave()) "已恢复 v${revision.version}" else "已恢复 v${revision.version}，正文保存失败，请重试保存"
                                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                } finally {
                                    versionBusy = false
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    if (showTagSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTagSheet = false },
            shape = DshSheetShape,
            containerColor = c.surfaceContainer,
            dragHandle = { BottomSheetDefaults.DragHandle(color = c.hairlineStrong) },
        ) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("标签", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    allTags.filter { it.archivedAt == null || it.id in selectedTagIds }.forEach { tag ->
                        val selected = selectedTagIds.contains(tag.id)
                        Surface(
                            color = if (selected) c.primaryContainer else c.background,
                            shape = RoundedCornerShape(7.dp),
                            modifier = Modifier.clip(RoundedCornerShape(7.dp)).clickable {
                                selectedTagIds = if (selected) selectedTagIds - tag.id else selectedTagIds + tag.id
                            },
                        ) {
                            Text(
                                "#${tag.name}",
                                color = if (selected) c.accent else c.muted,
                                fontSize = 10.5.sp,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newTagName,
                        onValueChange = { newTagName = it },
                        placeholder = { Text("新标签", fontSize = 11.sp, color = c.subtle) },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (newTagName.isNotBlank()) {
                                scope.launch {
                                    val tag = repository.createTag(newTagName.trim())
                                    selectedTagIds = selectedTagIds + tag.id
                                    newTagName = ""
                                }
                            }
                        },
                        shape = RoundedCornerShape(9.dp),
                    ) { Text("添加", fontSize = 11.sp) }
                }
                Spacer(Modifier.height(12.dp))
                Text("点选标签后会自动保存", color = c.subtle, fontSize = 9.5.sp)
            }
        }
    }

    transcriptMeta?.takeIf { showTranscriptSheet }?.let { meta ->
        TranscriptSheet(
            noteId = noteId,
            meta = meta,
            repository = repository,
            onDismiss = { showTranscriptSheet = false },
            onReorganize = if (storedNote?.isChaosEntry == true && chaos != null) {
                {
                    if (!reorganizingTranscript) {
                        reorganizingTranscript = true
                        chaos.distillChaosItem(noteId, force = true)
                        reorganizingTranscript = false
                    }
                }
            } else {
                null
            },
            onWrittenToBody = { content ->
                val current = document
                if (current != null) {
                    val selection = current.value.selection
                    current.edit(
                        TextFieldValue(
                            content,
                            TextRange(selection.start.coerceAtMost(content.length), selection.end.coerceAtMost(content.length)),
                        ),
                    )
                    persistedEditorText = title to content
                    editorDirty = true
                }
            },
        )
    }

    if (showDeleteDialog) {
        com.dspro.android.ui.DeleteNoteDialog(busy = deleting, onDismiss = { showDeleteDialog = false }) {
            dismissInput()
            deleting = true
            scope.launch {
                try {
                    persistDraft(allowDeleting = true)
                    val receipt = saveLock.withLock { repository.moveNotesToTrash(listOf(noteId)) }
                    onTrashed(receipt)
                    onBack()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    deleting = false
                    showDeleteDialog = false
                    Toast.makeText(context, "移入回收站失败，请重试", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

}

@Composable
private fun VersionRow(revision: NoteRevisionEntity, enabled: Boolean, onRename: () -> Unit, onRestore: () -> Unit) {
    val c = Dsh.colors
    Surface(
        color = c.background,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                "v${revision.version} · ${revision.name.ifBlank { revision.reason }}",
                color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
            Text(relativeTime(revision.createdAt), color = c.subtle, fontSize = 11.sp)
            Row(Modifier.align(Alignment.End)) {
                TextButton(enabled = enabled, onClick = onRename) { Text("重命名") }
                TextButton(enabled = enabled, onClick = onRestore) { Text("恢复") }
            }
        }
    }
}


private fun relativeTime(time: Long): String {
    val diff = System.currentTimeMillis() - time
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        else -> java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(time))
    }
}


@Composable
private fun NoteDestinationMenu(open: (NoteEditorDestination) -> Unit) {
    DropdownMenuItem(text = { Text("设置") }, onClick = { open(NoteEditorDestination.Settings) })
    DropdownMenuItem(text = { Text("笔记闹钟") }, onClick = { open(NoteEditorDestination.Reminders) })
}

private enum class EditorFocusTarget { TITLE, BODY }

@Composable
private fun NoteTitleField(
    title: String, isEditing: Boolean, focusTitle: Boolean, onFocusApplied: () -> Unit,
    onEdit: () -> Unit, onChange: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.titleLarge.copy(color = colors.onBackground)
    val keyboard = LocalSoftwareKeyboardController.current
    val requester = remember { FocusRequester() }
    var value by remember { mutableStateOf(TextFieldValue(title)) }
    val field = if (value.text == title) value else TextFieldValue(title,
        TextRange(value.selection.start.coerceAtMost(title.length), value.selection.end.coerceAtMost(title.length)))
    val modifier = Modifier.fillMaxWidth()
        .padding(horizontal = EditorHorizontalPaddingDp.dp).padding(top = 6.dp)
    if (isEditing) {
        BasicTextField(
            value = field, onValueChange = { value = it; onChange(it.text) },
            textStyle = style, cursorBrush = androidx.compose.ui.graphics.SolidColor(Dsh.colors.primary),
            maxLines = 4,
            modifier = modifier.focusRequester(requester),
            decorationBox = { inner ->
                Box {
                    if (title.isBlank()) Text("无标题笔记", color = colors.paperSecondaryText, style = style)
                    inner()
                }
            },
        )
        LaunchedEffect(focusTitle) {
            if (focusTitle) {
                requester.requestFocus()
                keyboard?.show()
                onFocusApplied()
            }
        }
    } else {
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        val activate by rememberUpdatedState<(Int) -> Unit> { offset ->
            value = TextFieldValue(title, TextRange(offset.coerceIn(0, title.length)))
            onEdit()
        }
        Text(title.ifBlank { "无标题笔记" },
            modifier.pointerInput(title) {
                detectTapGestures(onTap = { activate(layout?.getOffsetForPosition(it) ?: 0) })
            }.semantics { onClick("编辑标题") { activate(title.length); true } },
            color = if (title.isBlank()) colors.paperSecondaryText else colors.onBackground,
            style = style, maxLines = 4, overflow = TextOverflow.Ellipsis, onTextLayout = { layout = it })
    }
}

@Composable
private fun EditorMoveLocationDialog(
    repository: NotesRepository,
    projectId: String?,
    folderId: String?,
    isDraft: Boolean,
    onDismiss: () -> Unit,
    onMove: suspend (String?, String?) -> Unit,
) {
    var targetProject by remember(projectId) { mutableStateOf(projectId) }
    val folders by remember(targetProject) { repository.observeFolders(targetProject) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    MoveLocationDialog(
        folders, targetProject, folderId.takeIf { targetProject == projectId },
        onDismiss = onDismiss,
        onMove = { destination -> onMove(targetProject, destination) },
        header = if (!isDraft) null else ({
            val projects by repository.workspaceProjects.collectAsStateWithLifecycle(initialValue = emptyList())
            var chooseProject by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { chooseProject = true }) {
                    Text(projects.firstOrNull { it.id == targetProject }?.name ?: "未分类项目")
                }
                DropdownMenu(chooseProject, { chooseProject = false }) {
                    DropdownMenuItem(text = { Text(com.dspro.android.ui.UNCATEGORIZED_WORKSPACE_LABEL) }, onClick = { targetProject = null; chooseProject = false })
                    projects.filter { it.archivedAt == null }.forEach { project ->
                        DropdownMenuItem(text = { Text(project.name) }, onClick = { targetProject = project.id; chooseProject = false })
                    }
                }
            }
        }),
    )
}
