package com.dspro.android.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dspro.android.AppContainer
import com.dspro.android.ContentDestination
import com.dspro.android.data.*
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.ChatDraft
import com.dspro.android.data.notes.DraftAttachment
import com.dspro.android.data.notes.hasUnsentContent
import com.dspro.android.ui.notes.ProjectsScreen
import com.dspro.android.ui.notes.NoteEditorScreen
import com.dspro.android.ui.notes.NoteEditorDestination
import com.dspro.android.ui.notes.NoteCollaborationCapture
import com.dspro.android.ui.notes.NoteReadingPosition
import com.dspro.android.ui.notes.NoteRemindersDialog
import com.dspro.android.ui.notes.NoteAttachmentPreview
import com.dspro.android.data.notes.ChatAttachment
import com.dspro.android.data.notes.ChatAttachmentFiles
import com.dspro.android.data.notes.AttachmentOperations
import com.dspro.android.data.notes.AttachmentOperation
import com.dspro.android.data.notes.AttachmentOwner
import com.dspro.android.data.notes.AttachmentTransfers
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.ui.notes.NotesViewModel
import com.dspro.android.ui.notes.MemoryScreen
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private enum class DshSheet { Attach, Sources, More }
private const val MAX_MARKDOWN_IMPORT_BYTES = 2L * 1024L * 1024L

private typealias PendingAttachment = ChatAttachment

private data class ChatModelChoice(val provider: String, val model: String, val effort: ThinkingEffort, val budget: Int?)

private data class DraftInput(
    val owner: AttachmentOwner,
    val folderId: String?,
    val text: String,
    val quote: String?,
    val noteIds: List<String>,
    val attachment: PendingAttachment?,
)

private data class ReviewedSources(
    val draftKey: String,
    val target: GenerationTarget,
    val snapshot: com.dspro.android.data.notes.ContextSnapshot,
    val turns: List<ChatTurn>,
    val lines: List<String>,
)

private data class ReplyFiling(val token: String, val messageId: Long, val session: Session, val body: String, val partial: Boolean)
private class EditorConversation {
    var sessionId by mutableLongStateOf(0L)
    var historyFor by mutableLongStateOf(-1L)
    var loadFailed by mutableStateOf(false)
    var loadAttempt by mutableIntStateOf(0)
    var input by mutableStateOf("")
    val messages = mutableStateListOf<ChatMessage>()
    var capture: NoteCollaborationCapture? = null
}

private data class EditorSend(
    val conversation: EditorConversation,
    val capture: NoteCollaborationCapture,
    val note: NoteEntity,
    val selection: Boolean,
) {
    fun consentKey() = if (conversation.sessionId == 0L) "editor:${note.id}" else "chat:${conversation.sessionId}"
}

private data class NewWorkspaceContent(
    val chat: Boolean, val projectId: String?, val folderId: String?, val path: String,
    val unavailable: Boolean, val temporary: ChatDraft?, val keepActiveDraft: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DshApp(
    appContainer: AppContainer,
    appearance: AppThemeConfig,
    notification: ContentDestination?,
    consumeNotification: () -> Unit,
) = CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
    val c = Dsh.colors
    val dark = Dsh.dark
    val onToggleDark = { appContainer.setDarkMode(if (dark) AppDarkMode.LIGHT else AppDarkMode.DARK) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val draftMutex = remember { Mutex() }
    val interactionMutex = remember { Mutex() }
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val configStore = appContainer.apiConfigStore
    val notesRepository: NotesRepository = appContainer.notesRepository
    val projectsRepository = appContainer.projectsRepository
    val chatRepository = appContainer.chatRepository
    val generation = appContainer.generation
    val memoryRepository = appContainer.memoryRepository
    val workspaceSearchService = appContainer.workspaceSearchService
    val notesViewModel: NotesViewModel = viewModel()
    var apiConfig by remember { mutableStateOf(appContainer.loadConfig()) }
    var modelPickerSections by remember { mutableStateOf<UnifiedPickerSections?>(null) }
    val chatGptState by appContainer.chatGptAccounts.state.collectAsStateWithLifecycle()
    LaunchedEffect(chatGptState) {
        if (apiConfig.provider == "chatgpt") apiConfig = appContainer.loadConfig("chatgpt")
    }

    val workspacePreferences = remember { WorkspacePreferences(context) }
    var creationPreferences by remember { mutableStateOf(workspacePreferences.load()) }
    var showKnowledgeSettings by remember { mutableStateOf(false) }
    var showCreationSettings by remember { mutableStateOf(false) }
    val editorSessions = remember { mutableMapOf<String, com.dspro.android.ui.notes.NewNoteEditorState>() }
    val creationNotes = remember { mutableStateMapOf<String?, String>() }
    val creationChats = remember { mutableStateMapOf<String?, Long>() }
    val blankNotes = remember { mutableMapOf<String, Pair<com.dspro.android.data.notes.NoteEntity, com.dspro.android.ui.notes.NewNoteEditorState>>() }
    var sourceFrames by rememberSaveable { mutableStateOf<List<Bundle>>(emptyList()) }
    var savedLocation by rememberSaveable { mutableStateOf<Bundle?>(null) }
    // Position changes are saved with the activity and do not invalidate the editor viewport.
    val editorPositions by rememberSaveable { mutableStateOf(Bundle()) }
    val startupLocation = remember { WorkspaceLocation.restore(savedLocation) }
    var locationReady by remember { mutableStateOf(false) }
    val readingPositions = remember { mutableMapOf<Long, ChatReadingPosition>() }
    var showIdentity by remember { mutableStateOf(false) }
    var editorNavigationGuard by remember { mutableStateOf<((() -> Unit) -> Unit)?>(null) }
    var editingNoteId by remember { mutableStateOf<String?>(null) }
    var newNoteDraft by remember { mutableStateOf<com.dspro.android.data.notes.NoteEntity?>(null) }
    var newNoteState by remember { mutableStateOf(com.dspro.android.ui.notes.NewNoteEditorState()) }
    var libraryFilter by rememberSaveable { mutableStateOf(ContentFilter.All) }
    var libraryFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryFolderFocus by rememberSaveable { mutableStateOf<String?>(null) }
    var archiveFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryExpandedFolderIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var folderNavigationJson by rememberSaveable { mutableStateOf("{}") }
    var folderNavigationScope by rememberSaveable { mutableStateOf("global") }
    var creationRequest by remember { mutableStateOf<NewWorkspaceContent?>(null) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var folderNameInput by remember { mutableStateOf("") }
    var folderDialogProjectId by remember { mutableStateOf<String?>(null) }
    var folderDialogParentId by remember { mutableStateOf<String?>(null) }
    var folderDeleteTarget by remember { mutableStateOf<com.dspro.android.data.notes.FolderEntity?>(null) }
    var folderDeleteSummary by remember { mutableStateOf<com.dspro.android.data.notes.FolderDeletionSummary?>(null) }
    var libraryMenuNote by remember { mutableStateOf<com.dspro.android.data.notes.NoteEntity?>(null) }
    var libraryMenuChat by remember { mutableStateOf<Session?>(null) }
    var libraryMenuFolder by remember { mutableStateOf<com.dspro.android.data.notes.FolderEntity?>(null) }
    var libraryAction by remember { mutableStateOf<ContentAction?>(null) }
    var libraryNameInput by remember { mutableStateOf("") }
    var activeProjectId by remember { mutableStateOf<String?>(null) }
    val projects by projectsRepository.projects.collectAsStateWithLifecycle(initialValue = emptyList())
    val activeProject = projects.firstOrNull { it.id == activeProjectId }
    LaunchedEffect(activeProjectId) {
        val nextScope = activeProjectId?.let { "project:$it" } ?: "global"
        if (nextScope == folderNavigationScope) return@LaunchedEffect
        val saved = runCatching { org.json.JSONObject(folderNavigationJson) }.getOrDefault(org.json.JSONObject())
        saved.put(folderNavigationScope, org.json.JSONObject()
            .put("selected", libraryFolderId ?: org.json.JSONObject.NULL)
            .put("expanded", org.json.JSONArray(libraryExpandedFolderIds)))
        val restored = saved.optJSONObject(nextScope) ?: org.json.JSONObject()
        val selected = restored.opt("selected")?.takeUnless { it == org.json.JSONObject.NULL }?.toString()
        val expanded = restored.optJSONArray("expanded")?.let { rows -> (0 until rows.length()).map { rows.getString(it) } }.orEmpty()
        folderNavigationJson = saved.toString()
        libraryFolderId = selected
        libraryExpandedFolderIds = expanded
        folderNavigationScope = nextScope
    }
    val memoryFlow = remember(activeProjectId) { memoryRepository.observe(activeProjectId) }
    val memoryRowsState = remember(memoryFlow) { mutableStateOf<List<com.dspro.android.data.notes.MemoryEntity>?>(null) }
    LaunchedEffect(memoryFlow) { memoryFlow.collect { memoryRowsState.value = it } }
    val memoryRows by memoryRowsState
    val memories = memoryRows.orEmpty().filter { it.projectId == activeProjectId }
    var showGlobalMemory by remember { mutableStateOf(false) }
    val globalMemoryFlow = remember { memoryRepository.observe(null) }
    val globalMemories by globalMemoryFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var screen by remember { mutableStateOf(Screen.Library) }
    var chaosMode by rememberSaveable { mutableStateOf(false) }
    var batchSelection by remember { mutableStateOf(BatchSelection()) }
    var visibleBatchIds by remember { mutableStateOf(emptySet<String>()) }
    var batchMove by remember { mutableStateOf<Pair<Boolean, Set<String>>?>(null) }
    val trashSnackbar = remember { SnackbarHostState() }
    LaunchedEffect(screen, chaosMode, activeProjectId) {
        batchSelection = BatchSelection()
    }
    val librarySection = when (screen) {
        Screen.Archive -> LibrarySection.Archive
        Screen.Trash -> LibrarySection.Trash
        else -> LibrarySection.Library
    }
    var settingsBack by rememberSaveable { mutableStateOf(Screen.Library) }
    var showAsrModels by rememberSaveable { mutableStateOf(false) }
    var connectionBack by rememberSaveable { mutableStateOf(Screen.Settings) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchTag by rememberSaveable { mutableStateOf<String?>(null) }
    var searchType by rememberSaveable { mutableStateOf<String?>(null) }
    val searchIdentity = Triple(activeProjectId, searchQuery, searchTag)
    val searchFlow = remember(searchIdentity) {
        workspaceSearchService.search(activeProjectId, searchQuery, searchTag).map { searchIdentity to it }
    }
    val searchEmission by searchFlow.collectAsStateWithLifecycle(initialValue = searchIdentity to emptyList())
    val searchResults = if (searchEmission.first == searchIdentity) searchEmission.second else emptyList()
    var memoryBack by rememberSaveable { mutableStateOf(Screen.StandaloneChat) }
    var sessions by remember { mutableStateOf<List<Session>>(emptyList()) }
    var activeId by remember { mutableStateOf(0L) }
    var focusReading by remember { mutableStateOf<ChatReadingPosition?>(null) }
    var readingRequest by remember { mutableIntStateOf(0) }
    var appliedReadingRequest by remember { mutableIntStateOf(-1) }
    var readingWaitsForMessage by remember { mutableStateOf(false) }
    var pendingSearchPosition by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val searchListState = rememberLazyListState()
    var draftHydratedFor by remember { mutableStateOf<Long?>(null) }
    var temporaryDraftHydratedFor by remember { mutableStateOf<String?>(null) }
    var temporaryGeneration by remember { mutableIntStateOf(0) }
    var temporaryFolderId by remember { mutableStateOf<String?>(null) }
    var chatLoaded by remember { mutableStateOf(false) }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var nextMessageId by remember { mutableLongStateOf(System.currentTimeMillis() * 1000) }
    var input by remember { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<PendingAttachment?>(null) }
    var loadedDraft by remember { mutableStateOf<ChatDraft?>(null) }
    var lastSavedDraft by remember { mutableStateOf<DraftInput?>(null) }
    var savingDraft by remember { mutableStateOf<DraftInput?>(null) }
    var failedDraft by remember { mutableStateOf<DraftInput?>(null) }
    var draftLoadFailed by remember { mutableStateOf(false) }
    var retryNavigation by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingNotes by remember { mutableStateOf<List<com.dspro.android.data.notes.NoteEntity>>(emptyList()) }
    var validatedNoteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var validatingNoteDraft by remember { mutableStateOf(false) }
    var inspirationPreparation by remember { mutableStateOf<Job?>(null) }
    var renameSessionTarget by remember { mutableStateOf<Session?>(null) }
    var quoteDraft by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val quotedText = quoteDraft?.takeIf { it.first == activeId }?.second
    fun setQuote(text: String) {
        workspacePreferences.forgetExcerpt(activeId)
        quoteDraft = activeId to text
    }
    var filing by remember { mutableStateOf<ReplyFiling?>(null) }
    var filedReply by remember { mutableStateOf<Pair<ReplyFiling, com.dspro.android.data.notes.NoteEntity>?>(null) }
    var showNotePicker by remember { mutableStateOf(false) }
    var notePickerMode by remember { mutableStateOf("reference") }
    val noteItems by notesViewModel.items.collectAsStateWithLifecycle()
    val pickerNoteItems by notesViewModel.pickerItems.collectAsStateWithLifecycle()
    val pickerFolders by notesViewModel.folders.collectAsStateWithLifecycle()
    val folderLoadState by notesViewModel.folderLoadState.collectAsStateWithLifecycle()
    val archivedNotes by notesRepository.archivedNotes.collectAsStateWithLifecycle(initialValue = emptyList())
    val archivedChats by chatRepository.archivedSessions.collectAsStateWithLifecycle(initialValue = emptyList())
    val trashedChats by chatRepository.trashedSessions.collectAsStateWithLifecycle(initialValue = emptyList())
    val trashFlow = remember(notesRepository) { notesRepository.observeTrash() }
    val trashedNotes by trashFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val standaloneTrash = trashedChats.filter { it.boundNoteId == null }
    LaunchedEffect(screen) {
        if (screen == Screen.Trash) {
            try { notesRepository.cleanupTrash() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { android.util.Log.w("RecycleBin", "Automatic cleanup could not finish", error) }
        }
    }
    var folderRenameTarget by remember { mutableStateOf<com.dspro.android.data.notes.FolderEntity?>(null) }
    val generationOwner by generation.active.collectAsStateWithLifecycle()
    val isStreaming = inspirationPreparation != null || generationOwner?.sessionId == activeId
    val toolStatus by generation.toolStatus.collectAsStateWithLifecycle()
    LaunchedEffect(chatGptState, generationOwner?.id) {
        if (generationOwner?.provider == "chatgpt" && !appContainer.loadConfig("chatgpt").isConfigured) {
            generation.stop("订阅连接已失效")
        }
    }
    var messageHydratedFor by remember { mutableStateOf<Long?>(null) }
    var showConversationSettings by remember { mutableStateOf(false) }
    var reminderNoteId by remember { mutableStateOf<String?>(null) }
    var temporarySettings by remember(activeProjectId) { mutableStateOf(workspacePreferences.temporarySettings(activeProjectId)) }
    val scopeKey = if (activeId == 0L) "draft:${activeProjectId ?: "global"}" else "chat:$activeId"
    val chatModelChoices = remember { mutableStateMapOf<String, ChatModelChoice>() }
    fun modelKey(): String = if (activeId == 0L) "$scopeKey:$temporaryGeneration" else "chat:$activeId"
    fun inspirationConfig(): ApiConfig = chatModelChoices[modelKey()]?.let { choice ->
        appContainer.decorateConfig(configStore.load(choice.provider, choice.model).copy(effort = choice.effort, thinkingBudget = choice.budget))
    } ?: apiConfig
    var harnessExcluded by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val includeHarness = scopeKey !in harnessExcluded
    var knowledgeExcluded by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var memoryExcluded by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var historyExcluded by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val includeKnowledge = scopeKey !in knowledgeExcluded
    val includeMemoryToday = scopeKey !in memoryExcluded
    val includeHistoryToday = scopeKey !in historyExcluded
    fun setRequestScope(excluded: List<String>, include: Boolean) =
        if (include) excluded.filterNot { it == scopeKey } else (excluded + scopeKey).distinct().takeLast(32)
    var resendText by remember { mutableStateOf<String?>(null) }
    var showApplicableMemories by remember { mutableStateOf(false) }
    var memoryEnabled by remember { mutableStateOf(workspacePreferences.memoryEnabled()) }
    val consentPrefs = remember { context.getSharedPreferences("ds_send_consent", android.content.Context.MODE_PRIVATE) }
    var rememberSendConsent by remember { mutableStateOf(true) }
    var pendingConsent by remember { mutableStateOf<SendConsent?>(null) }
    fun consentKey(id: Long = activeId): String = if (id == 0L) "draft:${activeProjectId ?: "global"}:$temporaryGeneration" else "chat:$id"
    fun readConsent(key: String): SendConsent? = runCatching {
        val json = org.json.JSONObject(consentPrefs.getString(key, null) ?: return@runCatching null)
        val resources = json.getJSONArray("resources")
        SendConsent(json.getString("destination"), (0 until resources.length()).map { resources.getString(it) }.toSet())
    }.getOrNull()
    fun writeConsent(key: String, consent: SendConsent) {
        val previous = readConsent(key)?.takeIf { it.destination == consent.destination }
        consentPrefs.edit().putString(key, org.json.JSONObject().put("destination", consent.destination)
            .put("resources", org.json.JSONArray((previous?.resources.orEmpty() + consent.resources).toList())).toString()).apply()
    }
    var pendingRetryConfirmation by remember { mutableStateOf<ChatMessage?>(null) }
    var pendingEditorSend by remember { mutableStateOf<EditorSend?>(null) }
    var confirmationConfig by remember { mutableStateOf<ApiConfig?>(null) }
    var confirmationKey by remember { mutableStateOf("") }
    var reviewedForConfirmation by remember { mutableStateOf<ReviewedSources?>(null) }
    var lastSourcesPreview by remember { mutableStateOf<ReviewedSources?>(null) }
    var sourcesPreview by remember { mutableStateOf<ReviewedSources?>(null) }
    fun requestConfirmation(config: ApiConfig, key: String, consent: SendConsent, retry: ChatMessage? = null, reviewed: ReviewedSources? = null, editor: EditorSend? = null) {
        reviewedForConfirmation = reviewed
        confirmationConfig = config
        confirmationKey = key
        pendingConsent = consent
        pendingRetryConfirmation = retry
        pendingEditorSend = editor
        rememberSendConsent = true
    }
    val sidebarPrefs = remember { context.getSharedPreferences("ds_sidebar", android.content.Context.MODE_PRIVATE) }
    val sidebarItems = remember {
        val saved = sidebarPrefs.getStringSet("visible", null)
        WorkspaceSidebarItem.entries.filter { saved == null || it.name in saved }.toSet()
    }
    var moveSessionTarget by remember { mutableStateOf<Session?>(null) }
    var moveSessionProject by remember { mutableStateOf(false) }
    var deleteSessionTarget by remember { mutableStateOf<Session?>(null) }
    var workspaceBusy by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<DshSheet?>(null) }
    var sourceMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var backupReview by remember { mutableStateOf<Pair<Uri, com.dspro.android.data.notes.BackupSummary>?>(null) }
    var backupBusy by remember { mutableStateOf(false) }
    var attachmentRecoveryReason by remember { mutableStateOf<String?>(null) }
    val attachmentOperations = remember { AttachmentOperations() }
    val chatAttachmentFiles = remember { ChatAttachmentFiles(context.applicationContext, notesRepository) }
    var attachmentJob by remember { mutableStateOf<Job?>(null) }
    var attachmentImporting by remember { mutableStateOf(false) }
    var imageOperation by remember { mutableStateOf<AttachmentOperation?>(null) }
    var fileOperation by remember { mutableStateOf<AttachmentOperation?>(null) }
    fun invalidateAttachmentImport() {
        attachmentOperations.invalidate()
        attachmentJob?.cancel()
        attachmentImporting = false
    }
    fun beginAttachmentSelection(): AttachmentOperation {
        invalidateAttachmentImport()
        return attachmentOperations.begin(AttachmentOwner(activeProjectId, activeId, temporaryGeneration))
    }
    DisposableEffect(Unit) { onDispose { attachmentOperations.invalidate(); attachmentJob?.cancel() } }

    fun showTrashUndo(receipt: Map<String, Long>) {
        if (receipt.isEmpty()) return
        scope.launch {
            if (trashSnackbar.showSnackbar("已移入回收站", "撤销", withDismissAction = true,
                    duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                try { notesRepository.restoreNotes(receipt.keys, receipt) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { trashSnackbar.showSnackbar("还原失败，请在回收站重试") }
            }
        }
    }

    fun trashNotes(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            try {
                val receipt = notesRepository.moveNotesToTrash(ids)
                batchSelection = BatchSelection()
                showTrashUndo(receipt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                trashSnackbar.showSnackbar("移入回收站失败，请重试")
            }
        }
    }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(activeProjectId, pickerFolders, folderLoadState) {
        if (!folderLoadState.loaded || folderLoadState.projectId != activeProjectId) return@LaunchedEffect
        val selected = libraryFolderId
        if (selected != null && pickerFolders.none { it.id == selected }) {
            libraryFolderId = null
            libraryExpandedFolderIds = libraryExpandedFolderIds.filter { id -> pickerFolders.any { it.id == id } }
            toast("所选文件夹已不存在，已返回当前项目根目录")
        } else {
            libraryExpandedFolderIds = libraryExpandedFolderIds.filter { id -> pickerFolders.any { it.id == id } }
        }
    }

    var markdownTargetProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var markdownTargetFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    val markdownPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val targetProjectId = markdownTargetProjectId
            val targetFolderId = markdownTargetFolderId
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else "导入笔记.md"
                    } ?: "导入笔记.md"
                    val output = java.io.ByteArrayOutputStream()
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val allowance = (MAX_MARKDOWN_IMPORT_BYTES + 1 - total).coerceAtMost(buffer.size.toLong()).toInt()
                            if (allowance <= 0) break
                            val count = stream.read(buffer, 0, allowance)
                            if (count < 0) break
                            total += count
                            if (total > MAX_MARKDOWN_IMPORT_BYTES) error("Markdown 文件超过 2 MB 上限")
                            output.write(buffer, 0, count)
                        }
                    } ?: error("无法打开所选文件")
                    val markdown = output.toByteArray().toString(Charsets.UTF_8)
                    val title = name.replace(Regex("(?i)\\.md$"), "").ifBlank { "导入笔记" }
                    notesRepository.importMarkdown(title, markdown, targetProjectId, targetFolderId)
                }
            }
            imported.onSuccess { note ->
                if (activeProjectId == targetProjectId && libraryFolderId == targetFolderId) {
                    sourceFrames = emptyList()
                    editingNoteId = note.id
                    newNoteDraft = null
                    screen = Screen.NoteEditor
                    toast("已导入笔记《${note.title}》")
                } else {
                    toast("笔记已导入到原工作区；当前范围已变化，因此未打开该笔记")
                }
            }.onFailure {
                toast(it.message?.takeIf { message -> message.contains("2 MB") || message.contains("打开所选") } ?: "Markdown 导入失败，请确认文件可读取且不超过 2 MB")
            }
        }
    }
    val backupExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) {
            backupBusy = false
            workspaceBusy = false
        } else scope.launch {
            backupBusy = true
            runCatching { appContainer.backupService.exportTo(uri) }
                .onSuccess { toast("已导出 ${it.counts.values.sum()} 条数据记录") }
                .onFailure { attachmentRecoveryReason = it.message ?: "备份导出失败" }
            backupBusy = false
            workspaceBusy = false
        }
    }
    val backupImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            backupBusy = false
            workspaceBusy = false
        } else scope.launch {
            backupBusy = true
            runCatching { appContainer.backupService.inspect(uri) }
                .onSuccess { backupReview = uri to it }
                .onFailure { toast(it.message ?: "无法读取备份"); workspaceBusy = false }
            backupBusy = false
        }
    }

    val listState = rememberLazyListState()
    fun requestReading(position: ChatReadingPosition? = null, awaitArrival: Boolean = false) {
        focusReading = position
        readingWaitsForMessage = awaitArrival
        readingRequest++
    }
    fun currentReading(): ChatReadingPosition? {
        if (screen == Screen.StandaloneChat && readingRequest == appliedReadingRequest) {
            val id = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == listState.firstVisibleItemIndex }?.key as? Long
            if (id != null && messages.any { it.id == id }) return ChatReadingPosition(id, listState.firstVisibleItemScrollOffset)
        }
        return focusReading ?: readingPositions[activeId]
    }
    fun captureLocation(): WorkspaceLocation {
        val anchor = currentReading()
        return WorkspaceLocation(screen, activeProjectId, activeId, editingNoteId,
            if (screen == Screen.Archive) archiveFolderId else libraryFolderId,
            anchor?.messageId, anchor?.offset ?: 0, searchQuery, searchTag, searchType,
            searchListState.firstVisibleItemIndex, searchListState.firstVisibleItemScrollOffset,
            blankNote = newNoteDraft != null, contentFolderId = newNoteDraft?.folderId ?: temporaryFolderId)
    }
    fun captureReading() { currentReading()?.let { if (activeId != 0L) readingPositions[activeId] = it } }
    fun pushSource() {
        captureReading()
        sourceFrames = (sourceFrames + captureLocation().save()).takeLast(32)
    }
    LaunchedEffect(locationReady, chatLoaded) {
        if (locationReady && chatLoaded) snapshotFlow { captureLocation() }.collect { savedLocation = it.save() }
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val activeSession = sessions.firstOrNull { it.id == activeId }
        ?: Session(0L, workspacePreferences.draftTitle(activeProjectId), "刚刚", emptyList(), projectId = activeProjectId, folderId = temporaryFolderId)
    val activeSessionTitles by chatRepository.activeSessions.collectAsStateWithLifecycle(emptyList())
    val titlesById = remember(activeSessionTitles) { activeSessionTitles.associate { it.id to it.title } }
    val title = titlesById[activeId]
        ?: if (activeId == 0L) NEW_INSPIRATION_TITLE else activeSession.title
    val inspirationGroup = activeSession.folderId?.let { id -> pickerFolders.firstOrNull { it.id == id }?.name }
        ?: activeProject?.name
    val inspirationScopes = remember { mutableStateMapOf<String, InspirationScope>() }
    val currentInspirationGroup = InspirationScope.CurrentGroup(activeSession.folderId)
    val defaultInspirationScope = currentInspirationGroup
    val inspirationScope = when (val scope = inspirationScopes[modelKey()]) {
        is InspirationScope.CurrentGroup -> currentInspirationGroup
        null -> defaultInspirationScope
        else -> scope
    }
    val inspirationScopeLabel = when (inspirationScope) {
        InspirationScope.AllNotes -> "全部笔记"
        InspirationScope.None -> "不挂载笔记"
        is InspirationScope.CurrentGroup -> if (activeProjectId == null && activeSession.folderId == null) {
            "仅未分类"
        } else "当前分组（${inspirationGroup ?: UNCATEGORIZED_WORKSPACE_LABEL}）"
    }
    var showInspirationScope by remember(activeId) { mutableStateOf(false) }

    val conversationSettings = if (activeId == 0L) temporarySettings else
        runCatching { ConversationSettings.decode(activeSession.generationSettings) }.getOrDefault(ConversationSettings())

    LaunchedEffect(activeId) {
        val id = activeId
        if (id != 0L) chatRepository.messages(id).collect { latest ->
            if (activeId != id) return@collect
            val previous = messages.associateBy { it.id }
            messages.clear()
            messages.addAll(latest.map { message ->
                val ui = previous[message.id]
                message.copy(reasoningExpanded = ui?.reasoningExpanded == true, liked = ui?.liked)
            })
            messageHydratedFor = id
        }
    }

    fun updateMessage(id: Long, block: (ChatMessage) -> ChatMessage) {
        val index = messages.indexOfFirst { it.id == id }
        if (index >= 0) messages[index] = block(messages[index])
    }

    fun stopStreaming() {
        inspirationPreparation?.cancel()
        if (generation.active.value?.sessionId == activeId) generation.stop()
    }

    fun draftInput(attachment: PendingAttachment? = pendingAttachment) = DraftInput(
        AttachmentOwner(activeProjectId, activeId, temporaryGeneration),
        temporaryFolderId.takeIf { activeId == 0L }, input, quoteDraft?.takeIf { it.first == activeId }?.second,
        pendingNotes.map { it.id }.take(8), attachment,
    )

    fun draftReady() = if (activeId == 0L) temporaryDraftHydratedFor == (activeProjectId ?: "__global__")
        else draftHydratedFor == activeId

    fun resetDraftState() {
        invalidateAttachmentImport()
        temporaryGeneration++
        draftHydratedFor = null
        temporaryDraftHydratedFor = null
        loadedDraft = null
        lastSavedDraft = null
        savingDraft = null
        failedDraft = null
        draftLoadFailed = false
        retryNavigation = null
        input = ""
        pendingAttachment = null
        pendingNotes = emptyList()
        validatedNoteIds = emptySet()
        quoteDraft = null
    }

    fun loadDraft() {
        val owner = draftInput().owner
        draftLoadFailed = false
        scope.launch {
            try {
                val draft = if (owner.sessionId == 0L) chatRepository.getTemporaryDraft(owner.projectId)
                    else chatRepository.getDraft(owner.sessionId)
                val notes = draft?.selectedNoteIds.orEmpty().mapNotNull { notesRepository.getNote(it) }
                    .filter { it.projectId == owner.projectId && it.deletedAt == null && it.archivedAt == null }
                if (draftInput().owner != owner) return@launch
                loadedDraft = draft
                if (owner.sessionId == 0L && temporaryFolderId == null) temporaryFolderId = draft?.folderId
                input = draft?.text.orEmpty()
                quoteDraft = draft?.quoteText?.let { owner.sessionId to it }
                pendingAttachment = draft?.pendingAttachments?.firstOrNull()?.let {
                    PendingAttachment(it.name, it.mime, it.localPath, it.textContent)
                }
                pendingNotes = notes
                validatedNoteIds = notes.map { it.id }.toSet()
                if (owner.sessionId == 0L) temporaryDraftHydratedFor = owner.projectId ?: "__global__"
                else draftHydratedFor = owner.sessionId
                lastSavedDraft = draftInput().let { snapshot ->
                    if (owner.sessionId == 0L) snapshot.copy(folderId = draft?.folderId) else snapshot
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (draftInput().owner == owner) draftLoadFailed = true
            }
        }
    }

    fun activateTemporaryChat(projectId: String?, folderId: String? = null) {
        captureReading()
        resetDraftState()
        workspacePreferences.draftTitle(projectId)
        activeId = 0L
        requestReading()
        activeProjectId = projectId
        temporaryFolderId = folderId
        notesViewModel.setProject(projectId)
        messages.clear()
        loadDraft()
    }

    fun activateSession(session: Session) {
        if (session.id == 0L) {
            activateTemporaryChat(session.projectId, session.folderId)
            return
        }
        captureReading()
        resetDraftState()
        if (sessions.none { it.id == session.id }) sessions = listOf(session) + sessions
        activeId = session.id
        creationChats[session.projectId] = session.id
        requestReading(readingPositions[session.id])
        messageHydratedFor = null
        temporaryFolderId = session.folderId
        activeProjectId = session.projectId
        notesViewModel.setProject(activeProjectId)
        messages.clear()
        messages.addAll(session.messages)
        loadDraft()
    }

    fun openNoteFromHere(note: com.dspro.android.data.notes.NoteEntity) {
        if (screen == Screen.NoteEditor && editingNoteId == note.id) return
        pushSource()
        if (note.projectId != activeProjectId) activateTemporaryChat(note.projectId)
        newNoteDraft = null
        editingNoteId = note.id
        screen = Screen.NoteEditor
    }

    suspend fun persistDraft(expected: DraftInput = draftInput(), accepted: DraftInput = expected): Boolean = draftMutex.withLock {
        if (!draftReady() || draftInput() != expected) return@withLock false
        if (accepted == lastSavedDraft && failedDraft == null) return@withLock true
        savingDraft = accepted
        val (projectId, sessionId) = accepted.owner
        try {
            val previous = loadedDraft
            val storedAttachments = accepted.attachment?.let { item ->
                previous?.pendingAttachments?.takeIf { old -> old.firstOrNull()?.localPath == item.path } ?: run {
                    val file = File(item.path)
                    check(file.isFile) { "附件副本不存在，草稿未保存" }
                    listOf(DraftAttachment(item.path.hashCode().toUInt().toString(), item.name, item.mime, item.path, file.length(), item.text))
                }
            }.orEmpty()
            val selectedNoteIds = if (accepted.noteIds == lastSavedDraft?.noteIds) previous?.selectedNoteIds ?: accepted.noteIds else accepted.noteIds
            val draft = ChatDraft(
                sessionId, accepted.text,
                quoteMessageId = previous?.quoteMessageId?.takeIf { previous.quoteText == accepted.quote },
                quoteText = accepted.quote, selectedNoteIds = selectedNoteIds,
                pendingAttachments = storedAttachments, folderId = accepted.folderId,
            )
            val empty = draft.text.isBlank() && draft.quoteText == null && draft.quoteMessageId == null &&
                draft.selectedNoteIds.isEmpty() && draft.pendingAttachments.isEmpty() && draft.folderId == null
            val stored = if (empty && sessionId == 0L) {
                chatRepository.clearTemporaryDraft(projectId)
                null
            } else {
                if (sessionId == 0L) chatRepository.saveTemporaryDraft(projectId, draft) else chatRepository.saveDraft(draft)
                draft
            }
            if (draftInput().owner == accepted.owner) {
                loadedDraft = stored
                lastSavedDraft = accepted
                failedDraft = null
            }
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (draftInput().owner == accepted.owner) failedDraft = expected
            false
        } finally {
            if (savingDraft == accepted) savingDraft = null
        }
    }

    fun receiveAttachment(uri: Uri?, operation: AttachmentOperation?) {
        if (operation == null || !attachmentOperations.isCurrent(operation)) return
        if (uri == null) { invalidateAttachmentImport(); return }
        fun current() = attachmentOperations.isCurrent(operation) &&
            operation.owner == AttachmentOwner(activeProjectId, activeId, temporaryGeneration)
        if (!current() || workspaceBusy || backupBusy || validatingNoteDraft) return
        attachmentImporting = true
        attachmentJob = scope.launch {
            try {
                chatAttachmentFiles.import(uri, { attachmentOperations.isCurrent(operation) }) { item ->
                    interactionMutex.withLock {
                        if (!current() || workspaceBusy || backupBusy || validatingNoteDraft) false
                        else {
                            workspaceBusy = true
                            try {
                                val expected = draftInput()
                                if (!persistDraft(expected, expected.copy(attachment = item))) {
                                    toast("附件未保存，原附件已保留，请重试")
                                    return@withLock false
                                }
                                pendingAttachment = item
                                toast(if (item.mime == "application/pdf") "附件已保存；PDF 最多提取前 64 页、12,000 字符" else "附件已保存；文本最多提取 12,000 字符")
                                true
                            } finally { workspaceBusy = false }
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (current()) toast(error.message?.takeIf { it.contains("附件") || it.contains("备份") || it.contains("文字") } ?: "附件处理失败，原附件已保留，请重试")
            } finally {
                if (attachmentOperations.isCurrent(operation)) attachmentImporting = false
            }
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val operation = imageOperation
        imageOperation = null
        receiveAttachment(uri, operation)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val operation = fileOperation
        fileOperation = null
        receiveAttachment(uri, operation)
    }

    val currentDraft = draftInput()
    LaunchedEffect(currentDraft, draftReady(), workspaceBusy, backupBusy, validatingNoteDraft) {
        if (!draftReady() || workspaceBusy || backupBusy || validatingNoteDraft || currentDraft == lastSavedDraft || currentDraft == failedDraft) return@LaunchedEffect
        kotlinx.coroutines.delay(350)
        // The write runs independently of this debounce so typing can cancel the timer, not a transaction already in flight.
        scope.launch { persistDraft(currentDraft) }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (draftReady() && !workspaceBusy && !backupBusy && !validatingNoteDraft) {
            val expected = draftInput()
            scope.launch { persistDraft(expected) }
        }
    }

    suspend fun sessionForProject(projectId: String?): Session =
        sessions.firstOrNull { it.boundNoteId == null && !it.archived && !it.deleted && it.projectId == projectId }
            ?: Session(0L, workspacePreferences.draftTitle(projectId), "刚刚", emptyList(), projectId = projectId)

    fun workspaceChange(action: suspend () -> Unit) {
        if (!chatLoaded || workspaceBusy || backupBusy || validatingNoteDraft || !draftReady() || attachmentRecoveryReason != null) return
        workspaceBusy = true
        retryNavigation = null
        scope.launch {
            try {
                interactionMutex.withLock {
                    if (!persistDraft()) {
                        retryNavigation = { workspaceChange(action) }
                        return@withLock
                    }
                    invalidateAttachmentImport()
                    action()
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                toast("操作失败，请重试")
            } finally {
                workspaceBusy = false
            }
        }
    }

    fun openSession(session: Session, messageId: Long? = null, fromSearch: Boolean = false) = workspaceChange {
        val destination = chatRepository.findSession(session.id)?.takeUnless { it.boundNoteId != null || it.archived || it.deleted || it.projectId != session.projectId }
        if (destination == null) {
            toast("原对话已不可用")
        } else {
            if (fromSearch || screen == Screen.Library) pushSource()
            if (destination.id != activeId) activateSession(destination)
            if (messageId != null) requestReading(ChatReadingPosition(messageId, 0))
            editingNoteId = null
            newNoteDraft = null
            screen = Screen.StandaloneChat
            drawerState.close()
        }
    }

    suspend fun defaultDestination(): Pair<String?, String?> {
        val project = creationPreferences.projectId
        val folder = creationPreferences.folderId
        var available = project == null || projectsRepository.get(project)?.archivedAt == null && projectsRepository.get(project) != null
        var row = folder?.let { notesRepository.getFolder(it) }
        if (folder != null && row == null) available = false
        val seen = mutableSetOf<String>()
        while (row != null) {
            if (!seen.add(row.id) || row.projectId != project || row.archivedAt != null) { available = false; break }
            row = row.parentId?.let { notesRepository.getFolder(it) }
        }
        if (!available) { toast("默认保存位置已不可用，使用未分类项目根目录"); return null to null }
        return project to folder
    }

    fun guardEditorNavigation(action: () -> Unit) {
        if (screen == Screen.NoteEditor) editorNavigationGuard?.invoke(action) ?: action()
        else action()
    }

    fun openBlankNote(projectId: String?, folderId: String?, id: String = java.util.UUID.randomUUID().toString()) {
        val now = System.currentTimeMillis()
        val draft = NoteEntity(id, "", "", folderId, projectId, createdAt = now, updatedAt = now)
        newNoteState = com.dspro.android.ui.notes.NewNoteEditorState(folderId = folderId, projectId = projectId)
        blankNotes[id] = draft to newNoteState
        newNoteDraft = draft
        editingNoteId = id
        screen = Screen.NoteEditor
    }

    fun openLibrary() {
        chaosMode = false
        editingNoteId = null
        newNoteDraft = null
        sourceFrames = emptyList()
        screen = Screen.Library
    }

    fun returnToMainWorkspace() = workspaceChange {
        archiveFolderId = null
        screen = Screen.Library
        scope.launch { drawerState.close() }
    }

    suspend fun restoreLocation(location: WorkspaceLocation) {
        val project = location.projectId?.let { projectsRepository.get(it) }
        val projectValid = location.projectId == null || project != null && project.archivedAt == null
        val projectId = location.projectId.takeIf { projectValid }
        val session = location.sessionId.takeIf { it != 0L }?.let { chatRepository.findSession(it) }
            ?.takeIf { it.boundNoteId == null && it.projectId == projectId && !it.archived && !it.deleted }
        if (session != null && session.id != activeId) activateSession(session)
        else if (session == null && (activeProjectId != projectId || activeId != 0L ||
                location.screen == Screen.StandaloneChat && temporaryFolderId != location.contentFolderId)) {
            val chatFolder = location.contentFolderId?.takeIf { workspaceSearchService.availableFolder(projectId, it) }
            activateTemporaryChat(projectId, chatFolder)
        }
        if (session != null) requestReading(location.messageId?.let { ChatReadingPosition(it, location.messageOffset) })
        if (location.screen == Screen.Search) {
            searchQuery = location.query
            searchTag = location.tag
            searchType = location.type
            pendingSearchPosition = location.searchIndex to location.searchOffset
        }
        val scopeKey = projectId?.let { "project:$it" } ?: "global"
        val folder = location.folderId?.takeIf { workspaceSearchService.availableFolder(projectId, it) }
        if (location.screen == Screen.Archive) {
            archiveFolderId = location.folderId?.takeIf { notesRepository.getFolder(it)?.projectId == projectId }
        } else if (folderNavigationScope == scopeKey) libraryFolderId = folder
        else {
            val saved = org.json.JSONObject(folderNavigationJson)
            val target = saved.optJSONObject(scopeKey) ?: org.json.JSONObject()
            target.put("selected", folder ?: org.json.JSONObject.NULL)
            saved.put(scopeKey, target)
            folderNavigationJson = saved.toString()
        }
        val storedNote = location.noteId?.let { notesRepository.getNote(it) }
        val note = storedNote?.takeIf { it.projectId == projectId && notesRepository.reminderNoteActive(it.id) }
        val blank = location.noteId?.takeIf { storedNote == null }?.let { blankNotes[it] }
            ?.takeIf { it.first.projectId == projectId }
        val canRestoreBlank = projectValid && location.blankNote && location.noteId != null &&
            storedNote == null
        val valid = projectValid && when (location.screen) {
            Screen.NoteEditor -> note != null || blank != null || canRestoreBlank
            Screen.StandaloneChat -> location.sessionId == 0L || session != null
            else -> true
        }
        editingNoteId = note?.id.takeIf { valid }
        newNoteDraft = null
        if (valid && note == null && blank != null) {
            editingNoteId = blank.first.id
            newNoteDraft = blank.first
            newNoteState = blank.second
        } else if (valid && canRestoreBlank) {
            val draftFolder = location.contentFolderId?.takeIf { workspaceSearchService.availableFolder(projectId, it) }
            openBlankNote(projectId, draftFolder, checkNotNull(location.noteId))
        }
        if (valid) screen = location.screen
        else {
            openLibrary()
            toast("原来的内容已不可用，已返回目录")
        }
    }

    fun rememberRecentNote(note: NoteEntity) {
        if (note.isChaosEntry) return
        creationNotes[note.projectId] = note.id
        workspacePreferences.rememberNote(note.projectId, note.id)
    }

    suspend fun rememberCurrentNote() {
        if (screen != Screen.NoteEditor) return
        val noteId = editingNoteId ?: return
        val note = notesRepository.getNote(noteId) ?: return
        if (notesRepository.reminderNoteActive(noteId)) rememberRecentNote(note)
    }

    fun returnFromContent() = workspaceChange {
        rememberCurrentNote()
        captureReading()
        val previous = WorkspaceLocation.restore(sourceFrames.lastOrNull())
        if (previous != null) {
            sourceFrames = sourceFrames.dropLast(1)
            restoreLocation(previous)
        } else openLibrary()
    }

    LaunchedEffect(screen, searchResults, pendingSearchPosition) {
        val position = pendingSearchPosition ?: return@LaunchedEffect
        if (screen == Screen.Search && searchResults.isNotEmpty()) {
            searchListState.scrollToItem(position.first.coerceIn(0, searchResults.lastIndex), position.second)
            pendingSearchPosition = null
        }
    }

    val latestNotification by rememberUpdatedState(notification)
    val acknowledgeNotification by rememberUpdatedState(consumeNotification)
    var attemptedNotification by remember { mutableStateOf<ContentDestination?>(null) }

    fun openNotification(target: ContentDestination) = guardEditorNavigation {
        workspaceChange {
            if (latestNotification != target) return@workspaceChange
            if (target.kind == "chaos") {
                openLibrary()
                chaosMode = true
                locationReady = true
                drawerState.close()
                if (latestNotification == target) acknowledgeNotification()
                return@workspaceChange
            }
            val session = if (target.kind == "chat") target.id.toLongOrNull()
                ?.let { chatRepository.findSession(it) }?.takeUnless { it.archived || it.deleted } else null
            val noteId = if (target.kind == "chat") session?.boundNoteId else target.id
            if (noteId != null) {
                val note = notesRepository.getNote(noteId)
                if (note == null || !notesRepository.reminderNoteActive(note.id)) toast("原笔记已不可用")
                else if (screen != Screen.NoteEditor || editingNoteId != note.id) {
                    if (locationReady) pushSource()
                    if (activeProjectId != note.projectId) activateTemporaryChat(note.projectId)
                    newNoteDraft = null
                    editingNoteId = note.id
                    screen = Screen.NoteEditor
                }
            } else if (session != null) {
                if (locationReady && (screen != Screen.StandaloneChat || session.id != activeId)) pushSource()
                if (session.id != activeId) activateSession(session)
                newNoteDraft = null
                editingNoteId = null
                screen = Screen.StandaloneChat
                drawerState.close()
            } else toast("原对话已不可用")
            locationReady = true
            if (latestNotification == target) acknowledgeNotification()
        }
    }

    LaunchedEffect(notification, chatLoaded, workspaceBusy, backupBusy, validatingNoteDraft, draftReady(), attachmentRecoveryReason) {
        val target = notification ?: return@LaunchedEffect
        if (!chatLoaded || workspaceBusy || backupBusy || validatingNoteDraft || !draftReady() || attachmentRecoveryReason != null || attemptedNotification == target) return@LaunchedEffect
        attemptedNotification = target
        openNotification(target)
    }

    suspend fun openStartupEditor(project: String?, folder: String?) {
        val note = workspacePreferences.recentNote(project)?.let { notesRepository.getNote(it) }
            ?.takeIf { it.projectId == project && notesRepository.reminderNoteActive(it.id) }
        if (note == null) openBlankNote(project, folder)
        else {
            newNoteDraft = null
            editingNoteId = note.id
            screen = Screen.NoteEditor
        }
    }

    suspend fun checkedPath(project: String?, folder: String?): String? {
        if (folder == null) return "根目录"
        val parts = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var id: String? = folder
        while (id != null && seen.add(id)) {
            val row = notesRepository.getFolder(id)?.takeIf { it.projectId == project && it.archivedAt == null } ?: return null
            parts.add(row.name)
            id = row.parentId
        }
        return if (id == null) parts.asReversed().joinToString(" / ") else null
    }

    suspend fun createWorkspaceContent(request: NewWorkspaceContent) {
        val path = checkedPath(request.projectId, request.folderId)
        val project = request.projectId?.let { projectsRepository.get(it) }
        check(path != null && (request.projectId == null || project != null && project.archivedAt == null)) { "目标位置已不可用" }
        if (request.chat) {
            val titleForDraft = workspacePreferences.draftTitle(request.projectId)
            val settings = workspacePreferences.temporarySettings(request.projectId).encode()
            val previous = chatRepository.startAnotherDraft(request.projectId, request.folderId, request.temporary, titleForDraft, settings)
            if (previous != null) sessions = listOf(previous) + sessions
            workspacePreferences.clearDraftTime(request.projectId)
            workspacePreferences.clearTemporarySettings(request.projectId)
            activateTemporaryChat(request.projectId, request.folderId)
            temporarySettings = ConversationSettings()
            editingNoteId = null
            newNoteDraft = null
            screen = Screen.StandaloneChat
        } else {
            if (request.projectId != activeProjectId) activateTemporaryChat(request.projectId)
            openBlankNote(request.projectId, request.folderId)
        }
        sourceFrames = emptyList()
        creationRequest = null
    }

    fun prepareCreation(chat: Boolean, here: Boolean) = guardEditorNavigation {
        workspaceChange {
            val desiredProject = if (here) activeProjectId else creationPreferences.projectId
            val desiredFolder = if (here) libraryFolderId else creationPreferences.folderId
            val projectRow = desiredProject?.let { projectsRepository.get(it) }
            val validProject = desiredProject == null || projectRow != null && projectRow.archivedAt == null
            val project = desiredProject.takeIf { validProject }
            val path = if (validProject) checkedPath(project, desiredFolder) else null
            val folder = desiredFolder.takeIf { path != null }
            val draft = if (chat) chatRepository.getTemporaryDraft(project) else null
            val request = NewWorkspaceContent(chat, project, folder, "${projectRow?.name?.takeIf { validProject } ?: UNCATEGORIZED_WORKSPACE_LABEL} / ${path ?: "根目录"}",
                path == null, draft, chat && activeId != 0L && loadedDraft?.hasUnsentContent() == true)
            if (request.unavailable || request.temporary?.hasUnsentContent() == true || request.keepActiveDraft) {
                creationRequest = request
            } else createWorkspaceContent(request)
        }
    }

    fun selectWorkspaceItem(item: WorkspaceSidebarItem) = guardEditorNavigation {
        workspaceChange {
            if (item == WorkspaceSidebarItem.Settings) {
                if (screen != Screen.Settings && screen != Screen.Api && screen != Screen.Memory) {
                    settingsBack = screen
                    showAsrModels = false
                    screen = Screen.Settings
                }
            } else {
                openLibrary()
                archiveFolderId = null
                screen = if (item == WorkspaceSidebarItem.Archive) Screen.Archive else Screen.Trash
            }
            drawerState.close()
        }
    }

    LaunchedEffect(Unit) {
        generation.awaitRecovery()
        sessions = chatRepository.loadSessions()
        val initial = startupLocation
        if (initial != null) {
            activateTemporaryChat(initial.projectId)
            restoreLocation(initial)
            locationReady = true
        } else if (latestNotification == null) {
            val (project, folder) = defaultDestination()
            activateTemporaryChat(project, folder)
            when (creationPreferences.startupPage) {
                StartupPage.Library -> {
                    libraryFolderId = folder
                    screen = Screen.Library
                }
                StartupPage.Editor -> openStartupEditor(project, folder)
                StartupPage.Chat -> screen = Screen.StandaloneChat
            }
            locationReady = true
        } else activateTemporaryChat(null)
        chatLoaded = true
    }

    fun switchProject(projectId: String?) {
        if (projectId != activeProjectId) {
            workspaceChange {
                val previous = sessions.firstOrNull {
                    it.boundNoteId == null && it.id == creationChats[projectId] && it.projectId == projectId && !it.archived && !it.deleted
                }
                if (previous == null) activateTemporaryChat(projectId) else activateSession(previous)
                editingNoteId = null
                searchTag = null
                sourceFrames = emptyList()
                screen = Screen.Library
            }
        } else {
            screen = Screen.Library
        }
    }

    fun deleteChats(ids: Set<Long>) = workspaceChange {
        generation.stopAndJoin(ids, "对话已移入回收站")
        chatRepository.trash(ids)
        sessions = sessions.map { if (it.id in ids) it.copy(deleted = true) else it }
        if (activeId in ids) {
            activateTemporaryChat(activeProjectId)
            screen = Screen.Library
        }
    }

    fun archiveChat(id: Long) = workspaceChange {
        generation.stopAndJoin(setOf(id), "对话已归档")
        chatRepository.archive(id)
        sessions = sessions.map { if (it.id == id) it.copy(archived = true) else it }
        if (id == activeId) activateSession(sessionForProject(activeProjectId))
        sheet = null
        toast("对话已归档")
    }

    fun archiveCurrentScope() = workspaceChange {
        val projectId = activeProjectId
        generation.stopAndJoin(sessions.filter { it.projectId == projectId }.map { it.id }.toSet(), "对话已归档")
        chatRepository.archiveAll(projectId)
        sessions = sessions.map { if (it.projectId == projectId) it.copy(archived = true) else it }
        activateSession(sessionForProject(projectId))
        sheet = null
    }

    fun moveChat(session: Session, projectId: String?) = workspaceChange {
        if (session.projectId == projectId) return@workspaceChange
        generation.stopAndJoin(setOf(session.id), "对话已移动到其他项目")
        chatRepository.move(session.id, projectId)
        sessions = sessions.map { if (it.id == session.id) it.copy(projectId = projectId, folderId = null) else it }
        if (session.id == activeId) activateSession(sessions.first { it.id == session.id })
        screen = Screen.StandaloneChat
        drawerState.close()
    }

    fun userPrompt(text: String, quote: String?): String =
        if (quote == null) text else "引用片段：\n${quote.take(4000)}\n\n用户消息：\n$text"

    fun snapshotContextTurns(snapshotJson: String?): List<ChatTurn> {
        val snapshot = snapshotJson?.let { runCatching { appContainer.contextSnapshotService.decode(it) }.getOrNull() } ?: return emptyList()
        return buildList {
            snapshot.knowledgeManifest?.let { add(ChatTurn("context", it)) }
            snapshot.notes.takeIf { it.isNotEmpty() }?.let { notes ->
                add(ChatTurn("context", "用户引用了以下笔记。请结合这些内容回答：\n\n" + notes.joinToString("\n\n---\n\n") {
                    "《${it.title}》[${it.id}] 来源：${it.source}${if (it.truncated) "（已截断）" else ""}\n${it.content}"
                }))
            }
            snapshot.attachmentText?.takeIf { it.isNotBlank() }?.let { add(ChatTurn("context", "原始附件文本：\n\n$it")) }
        }
    }

    fun chatHistory(history: List<ChatMessage>, config: ApiConfig, includeSnapshots: Boolean = true): List<ChatTurn> = history.flatMap { message ->
        when {
            message.role == Role.USER && !includeSnapshots -> listOf(ChatTurn("user", message.text))
            message.role == Role.USER -> {
                val quote = message.contextSnapshot?.let { raw ->
                    runCatching { appContainer.contextSnapshotService.decode(raw).quoteText }.getOrNull()
                } ?: message.quoteText
                snapshotContextTurns(message.contextSnapshot) +
                    ChatTurn("user", userPrompt(message.text, quote), quotedText = quote)
            }
            message.role == Role.ASSISTANT && config.provider == "moonshot-cn" -> listOf(ChatTurn("assistant", message.text,
                reasoningContent = message.reasoning.takeIf { message.status == MsgStatus.DONE },
                protocolTarget = message.protocolTarget))
            message.role == Role.ASSISTANT && message.text.isNotBlank() -> listOf(ChatTurn("assistant", message.text))
            else -> emptyList()
        }
    }

    fun credentialStillAvailable(config: ApiConfig): Boolean {
        val stored = appContainer.loadConfig(config.provider)
        if (!stored.secureStorageAvailable || stored.apiKey != config.apiKey || consentDestination(stored) != consentDestination(config) ||
            (config.provider == "chatgpt" && (!stored.isConfigured || stored.chatGptAccountId != config.chatGptAccountId))) {
            apiConfig = stored
            toast("安全存储不可用或连接已更改，请重新确认连接设置")
            return false
        }
        return true
    }

    fun editorSendIsCurrent(editor: EditorSend): Boolean =
        screen == Screen.NoteEditor && editingNoteId == editor.note.id &&
            editor.conversation.capture === editor.capture

    fun send(approved: SendConsent? = null, rememberApproval: Boolean = false, previewOnly: Boolean = false, editor: EditorSend? = null) {
        val inspiration = editor == null && screen == Screen.StandaloneChat
        val immediate = inspiration && !previewOnly
        fun selectedConfig() = if (inspiration) inspirationConfig() else apiConfig
        val originalText = editor?.conversation?.input ?: input
        val text = originalText.trim()
        if (!chatLoaded || workspaceBusy || backupBusy || backupReview != null || generation.active.value != null ||
            pendingConsent != null) return
        if (editor != null && (!editorSendIsCurrent(editor) || text.isEmpty())) return
        if (editor == null && activeId != 0L && messageHydratedFor != activeId) return
        if (validatingNoteDraft) return
        val draftIds = if (editor == null) pendingNotes.map { it.id }.toSet() else emptySet()
        if (!immediate && draftIds.isNotEmpty() && !validatedNoteIds.containsAll(draftIds)) {
            val expectedSession = activeId
            val expectedProject = activeProjectId
            validatingNoteDraft = true
            scope.launch {
                val refreshed = runCatching { draftIds.mapNotNull { notesRepository.getNote(it) } }.getOrElse {
                    validatingNoteDraft = false
                    toast("无法验证引用笔记，请稍后重试")
                    return@launch
                }
                validatingNoteDraft = false
                if (activeId != expectedSession || activeProjectId != expectedProject || pendingNotes.map { it.id }.toSet() != draftIds) return@launch
                if (refreshed.size != draftIds.size || refreshed.any { it.projectId != expectedProject || it.deletedAt != null }) {
                    toast("引用笔记已删除或移出当前项目，请重新选择")
                    pendingNotes = refreshed.filter { it.projectId == expectedProject && it.deletedAt == null }
                    validatedNoteIds = emptySet()
                    return@launch
                }
                pendingNotes = refreshed
                validatedNoteIds = draftIds
                send(approved, rememberApproval, previewOnly)
            }
            return
        }
        if (editor == null && attachmentImporting) { toast("附件正在处理，请完成后发送或取消附件选择"); return }
        if (!previewOnly && text.isEmpty() && pendingAttachment == null && pendingNotes.isEmpty() && quotedText.isNullOrBlank()) return
        if (!previewOnly && !selectedConfig().isConfigured) {
            toast(if (!selectedConfig().secureStorageAvailable) "安全存储不可用，请检查设备后重新配置" else if (selectedConfig().provider == "chatgpt") "请先登录并授权 ChatGPT，然后选择可用模型" else "请先配置 API Key")
            if (editor != null) return
            settingsBack = Screen.StandaloneChat
            connectionBack = Screen.StandaloneChat
            workspaceChange { screen = if (selectedConfig().provider == "chatgpt") Screen.Api else Screen.Settings }
            return
        }
        val requestConfig = appContainer.decorateConfig(selectedConfig())
        if (!previewOnly && !credentialStillAvailable(requestConfig)) return
        val sendProjectId = if (editor == null) activeProjectId else editor.note.projectId
        val sendProject = if (editor == null) activeProject else projects.firstOrNull { it.id == sendProjectId }
        val useMemory = editor == null && memoryEnabled && includeMemoryToday
        if ((sendProjectId != null && sendProject == null) || (useMemory && memoryRows == null)) {
            toast("项目资料或记忆仍在加载，请稍后重试")
            return
        }
        val requestInstructions = sendProject?.instructions.orEmpty()
        val requestMemories = if (useMemory) memories.filter { it.enabled }.take(8).map { it.content } else emptyList()
        if (!previewOnly) requestConfigError(requestConfig)?.let { toast(it); return }
        val attachment = pendingAttachment.takeIf { editor == null }
        val prompt = text.ifBlank {
            when {
                attachment?.mime?.startsWith("image/") == true -> "请分析这张图片。"
                attachment != null -> "请阅读这个附件，提炼核心结论。"
                pendingNotes.isNotEmpty() -> "请结合我引用的笔记进行分析。"
                !quotedText.isNullOrBlank() -> "请分析我引用的片段。"
                else -> ""
            }
        }
        val attachmentText = attachment?.text?.takeIf { it.isNotBlank() }
        val settings = if (editor == null) conversationSettings else ConversationSettings()
        val includeProjectKnowledge = editor == null && !inspiration && includeKnowledge
        val sendMessages = editor?.conversation?.messages ?: messages
        val history = if (!settings.includeHistory || editor == null && !includeHistoryToday) emptyList() else if (requestConfig.provider == "moonshot-cn") {
            chatHistory(sendMessages.takeLast(24), requestConfig, includeSnapshots = editor == null && !inspiration)
        } else chatHistory(sendMessages, requestConfig, includeSnapshots = editor == null && !inspiration).takeLast(24)
        val hasSent = sendMessages.any { it.role == Role.USER }
        val referencedNotes = if (editor != null) emptyList() else
            pendingNotes.take(8).filter { (immediate || it.id in validatedNoteIds) && it.projectId == activeProjectId && it.deletedAt == null }.distinctBy { it.id }
        val noteBoundary = if (inspiration) WorkspaceHarnessRequest(sendProjectId, java.util.UUID.randomUUID().toString(), inspirationScope) else null
        val harness = noteBoundary?.takeIf { includeHarness && inspirationScope != InspirationScope.None }
        val useHarness = harness != null
        val sendConsentKey = editor?.consentKey() ?: consentKey()
        val sendSessionId = editor?.conversation?.sessionId ?: activeId
        val sendTemporaryFolderId = temporaryFolderId
        val sendQuote = quotedText.takeIf { editor == null }
        val isNewEditorNote = editor != null && newNoteDraft?.id == editor.note.id
        val now = "%02d:%02d".format(
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
            java.util.Calendar.getInstance().get(java.util.Calendar.MINUTE)
        )
        val chosenModelKey = modelKey()
        validatingNoteDraft = true
        if (immediate) input = ""
        val preparation = scope.launch(start = CoroutineStart.LAZY) {
            val preparationContext = currentCoroutineContext()
            var committed = false
            try {
                val imageBase64 = attachment?.takeIf { it.mime.startsWith("image/") }?.let { item ->
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val file = File(item.path)
                            if (file.length() <= 6 * 1024 * 1024) Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                            else null
                        }.getOrNull()
                    }
                }
                if (attachment?.mime?.startsWith("image/") == true && imageBase64 == null) {
                    toast("图片文件无法读取或超过 6 MB，请选择较小的图片")
                    return@launch
                }
                if (imageBase64 != null && !previewOnly) {
                    imageRequestError(requestConfig, attachment?.mime ?: "", imageBase64.length)?.let { toast(it); return@launch }
                }

                val snapshotResult = runCatching {
                    if (immediate && draftIds.isNotEmpty() && noteBoundary?.scope != InspirationScope.None) {
                        check(draftIds.all { id ->
                            notesRepository.getNote(id)?.let { it.projectId == sendProjectId && it.deletedAt == null && it.archivedAt == null } == true
                        }) { "引用笔记已删除、归档或移出当前项目，请重新选择" }
                    }
                    val capturedNote = editor?.let {
                        val stored = notesRepository.getNote(it.note.id)
                        check((stored == null && isNewEditorNote) ||
                            (stored != null && stored.projectId == sendProjectId && stored.archivedAt == null && stored.deletedAt == null)) {
                            "当前笔记已不可用于 AI 协作"
                        }
                        if (it.selection) it.note.copy(content = requireNotNull(it.capture.excerpt)) else it.note
                    }
                    appContainer.contextSnapshotService.build(
                        sendProjectId,
                        if (noteBoundary == null) referencedNotes.map { it.id }
                        else appContainer.workspaceHarness.accessibleNotes(noteBoundary, referencedNotes.map { it.id }),
                        sendQuote,
                        attachmentText,
                        attachment?.takeIf { it.mime.startsWith("image/") }?.path,
                        attachment?.takeIf { it.mime.startsWith("image/") }?.mime,
                        attachment?.takeIf { it.mime.startsWith("image/") }?.name,
                        includeKnowledge = includeProjectKnowledge,
                        capturedNote = capturedNote,
                    )
                }
                val snapshot = snapshotResult.getOrElse {
                    if (it is CancellationException) throw it
                    validatingNoteDraft = false
                    if (editor == null && activeId == sendSessionId) {
                        input = originalText
                        pendingAttachment = attachment
                        pendingNotes = referencedNotes
                        quoteDraft = sendQuote?.let { sendSessionId to it }
                        validatedNoteIds = emptySet()
                    }
                    toast(it.message ?: "构建请求上下文失败")
                    return@launch
                }.let { if (editor == null) it.copy(excerptSource = workspacePreferences.excerpt(sendSessionId, it.quoteText)) else it }
                val targetCurrent = if (editor == null) {
                    activeId == sendSessionId && activeProjectId == sendProjectId && consentKey() == sendConsentKey
                } else editorSendIsCurrent(editor) && editor.consentKey() == sendConsentKey
                if (!targetCurrent ||
                    appContainer.decorateConfig(selectedConfig()) != requestConfig || (!previewOnly && !credentialStillAvailable(requestConfig))) {
                    validatingNoteDraft = false
                    return@launch
                }
                val snapshotJson = appContainer.contextSnapshotService.encode(snapshot)
                val turns = history + snapshotContextTurns(snapshotJson) +
                    ChatTurn("user", userPrompt(prompt, snapshot.quoteText), imageBase64, attachment?.mime ?: "image/jpeg", snapshot.quoteText)
                if (!previewOnly && requestConfig.provider == "moonshot-cn" && turns.any { turn ->
                        turn.role == "assistant" && (turn.protocolTarget != moonshotProtocolTarget(requestConfig) || turn.reasoningContent.isNullOrEmpty())
                    }) {
                    validatingNoteDraft = false
                    toast("历史中有无法用于当前 Kimi 连接或模型的回复。请在对话设置关闭历史，或新建对话。")
                    return@launch
                }
                val outgoing = requestContextTurns(turns, sendProjectId, requestInstructions, requestMemories, settings.instructions)
                    .let { if (useHarness) listOf(workspaceHarnessInstructions) + it else it }
                val summary = buildList {
                    add("${providerLabel(requestConfig.provider)} · ${requestConfig.model}")
                    if (harness != null) add("工作区 AI · $inspirationScopeLabel · 查询、读取并按你的要求新建一篇笔记")
                    snapshot.notes.forEach { note ->
                        val source = when {
                            editor?.selection == true -> "笔记片段"
                            editor != null -> "笔记全文"
                            note.source == "note" -> "手选"
                            else -> "知识库"
                        }
                        val count = if (note.truncated) "已截断 ${note.content.length}/${note.originalLength}" else "已读取 ${note.content.length}"
                        val date = note.updatedAt?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
                        add("$source · ${note.title} · ${note.folderPath ?: "旧快照"} · $count 字符${date?.let { " · 更新于 $it" }.orEmpty()}")
                    }
                    if (snapshot.knowledgeManifest != null) add(snapshot.knowledgeManifest.lineSequence().first())
                    else add(if (includeProjectKnowledge) "本次未读取知识库目录" else "本次关闭知识库")
                    if (snapshot.notReadCount > 0) add("知识库有 ${snapshot.notReadCount} 篇正文未读取")
                    snapshot.quoteText?.let {
                        val source = snapshot.excerptSource?.let { origin -> "笔记片段 · ${origin.title}" } ?: "引用片段"
                        add("$source · ${it.length} 字符")
                    }
                    snapshot.attachmentText?.let { add("附件 ${attachment?.name.orEmpty()} · 提取文本 ${it.length} 字符") }
                    if (imageBase64 != null) add("图片附件 · ${attachment?.name.orEmpty()}")
                    add("历史 ${history.size} 条 · 记忆 ${requestMemories.size} 条")
                    add("项目指令${if (requestInstructions.isBlank()) "未使用" else "已使用"} · 会话指令${if (settings.instructions.isBlank()) "未使用" else "已使用"}")
                    if (requestConfig.webSearchEnabled) add("启用联网搜索时会发送本次问题")
                }
                val reviewed = ReviewedSources(sendConsentKey, GenerationTarget.of(requestConfig), snapshot, outgoing, summary)
                if (previewOnly) {
                    validatingNoteDraft = false
                    lastSourcesPreview = reviewed
                    sourcesPreview = reviewed
                    return@launch
                }
                val consent = outgoingConsent(requestConfig, turns, requestInstructions, requestMemories, settings.instructions)
                    .let { grant -> if (harness == null) grant else grant.copy(resources = grant.resources + harness.consentScope) }
                val approvalChanged = approved != null && (approved != consent || reviewedForConfirmation != reviewed)
                val previewChanged = approved == null && lastSourcesPreview?.let { it.draftKey == sendConsentKey && it != reviewed } == true
                if (!immediate && (approvalChanged || previewChanged || approved == null && !consent.canSendWithoutConfirmation(
                        requestConfig.provider == "chatgpt", hasSent, consentPrefs.getString("last:$sendConsentKey", null), readConsent(sendConsentKey),
                    ))) {
                    validatingNoteDraft = false
                    if (approvalChanged || previewChanged) toast("本次资料或发送目标已变化，请重新核对")
                    requestConfirmation(requestConfig, sendConsentKey, consent, reviewed = reviewed, editor = editor)
                    return@launch
                }
                preparationContext.ensureActive()
                val owner = generation.reserve(requestConfig.provider)
                if (owner == null) { validatingNoteDraft = false; return@launch }
                val user = ChatMessage(
                    id = nextMessageId++, role = Role.USER, text = prompt, time = now,
                    attachment = attachment?.name, noteRef = snapshot.notes.joinToString("、") { it.title }.ifBlank { null },
                    quoteText = snapshot.quoteText, contextSnapshot = snapshotJson,
                )
                val assistant = ChatMessage(nextMessageId++, Role.ASSISTANT, "", now,
                    status = MsgStatus.THINKING, attemptId = owner.id, memory = requestMemories)
                val request = GenerationRequest(
                    GenerationTarget.of(requestConfig),
                    outgoing,
                    prompt, requestConfig.effort, requestConfig.thinkingBudget,
                    settings.temperature.takeIf { supportsTemperature(requestConfig) }, requestConfig.webSearchEnabled, consent,
                    advertisedLevels = requestConfig.advertisedThinkingLevels?.toList(),
                    workspaceHarness = harness,
                    inspiration = inspiration,
                )
                withContext(kotlinx.coroutines.NonCancellable) {
                    try {
                        val committedId = if (editor != null) {
                            val chat = editor.conversation
                            val saved = chatRepository.commitEditorChat(editor.note, isNewEditorNote, sendSessionId, listOf(user, assistant))
                            if (chat.sessionId != saved.id) {
                                chat.messages.addAll(listOf(user, assistant))
                                chat.sessionId = saved.id
                            }
                            saved.id
                        } else if (sendSessionId == 0L) {
                            val created = draftMutex.withLock {
                                chatRepository.commitTemporaryChat(sendProjectId, sendTemporaryFolderId,
                                    if (inspiration) NEW_INSPIRATION_TITLE else workspacePreferences.draftTitle(sendProjectId),
                                    messages.toList() + listOf(user, assistant), settings.encode())
                            }
                            workspacePreferences.clearDraftTime(sendProjectId)
                            workspacePreferences.clearTemporarySettings(sendProjectId)
                            temporarySettings = ConversationSettings()
                            temporaryGeneration++
                            temporaryDraftHydratedFor = null
                            sessions = listOf(created) + sessions
                            messages.clear()
                            messages.addAll(created.messages)
                            consentPrefs.edit().remove(sendConsentKey).remove("last:$sendConsentKey").apply()
                            if (inspiration) {
                                chatModelChoices.remove(chosenModelKey)?.let { chatModelChoices["chat:${created.id}"] = it }
                                inspirationScopes.remove(chosenModelKey)?.let { inspirationScopes["chat:${created.id}"] = it }
                            }
                            activeId = created.id
                            creationChats[created.projectId] = created.id
                            messageHydratedFor = created.id
                            draftHydratedFor = created.id
                            loadedDraft = null
                            lastSavedDraft = null
                            failedDraft = null
                            created.id
                        } else {
                            draftMutex.withLock {
                                chatRepository.appendGeneration(sendSessionId, listOf(user, assistant), clearDraftOnCommit = true)
                            }
                            sessions = sessions.map { if (it.id == sendSessionId && it.messages.isEmpty()) it.copy(messages = listOf(user, assistant)) else it }
                            sendSessionId
                        }
                        val committedKey = "chat:$committedId"
                        if (approved == consent && rememberApproval) writeConsent(committedKey, consent)
                        consentPrefs.edit().putString("last:$committedKey", consent.destination).apply()
                        if (editor != null) {
                            editor.conversation.input = ""
                            reviewedForConfirmation = null
                        } else {
                            requestReading(ChatReadingPosition(assistant.id, 0), awaitArrival = true)
                            input = ""
                            pendingAttachment = null
                            pendingNotes = emptyList()
                            validatedNoteIds = emptySet()
                            quoteDraft = null
                            loadedDraft = null
                            lastSavedDraft = draftInput()
                            failedDraft = null
                            harnessExcluded = setRequestScope(harnessExcluded, true)
                            knowledgeExcluded = setRequestScope(knowledgeExcluded, true)
                            memoryExcluded = setRequestScope(memoryExcluded, true)
                            historyExcluded = setRequestScope(historyExcluded, true)
                            workspacePreferences.forgetExcerpt(sendSessionId)
                            lastSourcesPreview = null
                            reviewedForConfirmation = null
                        }
                        keyboard?.hide()
                        committed = true
                        generation.start(owner, committedId, assistant, request, requestConfig)
                        if (!preparationContext.isActive) generation.stop(onlyAttempt = owner.id)
                    } catch (error: Exception) {
                        generation.release(owner)
                        toast(error.message ?: "保存对话失败")
                    }
                }
            } finally {
                if (immediate) {
                    inspirationPreparation = null
                    if (!committed && activeId == sendSessionId && activeProjectId == sendProjectId && input.isEmpty()) input = originalText
                }
                validatingNoteDraft = false
            }
        }
        if (immediate) inspirationPreparation = preparation
        preparation.start()
    }

    fun regenerate(msg: ChatMessage, approved: SendConsent? = null) {
        if (!chatLoaded || workspaceBusy || backupBusy || validatingNoteDraft || activeId == 0L ||
            generation.active.value != null || pendingConsent != null) return
        val config = appContainer.decorateConfig(inspirationConfig())
        val request = generation.snapshot(activeId, msg.id)
        val expectedScope = inspirationScope.takeUnless { it == InspirationScope.None || !includeHarness }
        if (request == null || request.target != GenerationTarget.of(config) ||
            request.inspiration && request.workspaceHarness?.scope != expectedScope) {
            val index = messages.indexOfFirst { it.id == msg.id }
            resendText = messages.take(index.coerceAtLeast(0)).lastOrNull { it.role == Role.USER }?.text
            if (resendText == null) toast("原请求不可复用，请使用当前设置重新发送")
            return
        }
        if (!credentialStillAvailable(config)) return
        if (!request.inspiration && approved != request.consent) {
            requestConfirmation(config, consentKey(), request.consent, msg)
            return
        }
        val sessionId = activeId
        val owner = generation.reserve(config.provider) ?: return
        val assistant = ChatMessage(nextMessageId++, Role.ASSISTANT, "", msg.time, status = MsgStatus.THINKING,
            attemptId = owner.id, version = 1, versionCount = 2)
        validatingNoteDraft = true
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withContext(kotlinx.coroutines.NonCancellable) {
                try {
                    chatRepository.appendGeneration(sessionId, listOf(assistant))
                    consentPrefs.edit().putString("last:chat:$sessionId", request.consent.destination).apply()
                    generation.start(owner, sessionId, assistant, request, config)
                } catch (error: Exception) {
                    generation.release(owner)
                    toast(error.message ?: "保存对话失败")
                } finally { validatingNoteDraft = false }
            }
        }
    }

    val showingChat = screen == Screen.StandaloneChat && draftReady()
    LaunchedEffect(showingChat, activeId, messageHydratedFor, readingRequest, messages.size) {
        if (!showingChat || activeId == 0L || appliedReadingRequest == readingRequest || messageHydratedFor != activeId) return@LaunchedEffect
        val position = focusReading
        val index = position?.let { anchor -> messages.indexOfFirst { it.id == anchor.messageId } } ?: messages.lastIndex
        if (index >= 0) listState.scrollToItem(index, position?.offset ?: 0)
        else if (readingWaitsForMessage) return@LaunchedEffect
        else if (position != null) {
            toast("原消息已不可用，已显示最新位置")
            if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
        }
        appliedReadingRequest = readingRequest
    }

    fun restoreSettingsDestination(destination: Screen) {
        if (destination == Screen.NoteEditor && editingNoteId == null) openLibrary()
        else screen = destination
    }

    fun closeScreen() = workspaceChange {
        if (screen == Screen.Settings) showAsrModels = false
        restoreSettingsDestination(when (screen) {
            Screen.Api -> connectionBack
            Screen.Memory -> memoryBack
            Screen.Settings -> settingsBack
            else -> Screen.Library
        })
    }

    fun openDirectory() = workspaceChange {
        rememberCurrentNote()
        captureReading()
        openLibrary()
    }

    fun applyContentAction(note: com.dspro.android.data.notes.NoteEntity? = null, chat: Session? = null, action: ContentAction, projectId: String? = null) {
        scope.launch {
            try {
                if (note != null) when (action) {
                    ContentAction.Rename -> notesRepository.updateNote(note.id, libraryNameInput.trim(), note.content, note.folderId, note.pinned)
                    ContentAction.MoveFolder -> Unit
                    ContentAction.MoveProject -> notesRepository.moveToProject(note.id, projectId)
                    ContentAction.Archive -> notesRepository.archive(note.id)
                    ContentAction.Unarchive -> notesRepository.unarchive(note.id)
                    ContentAction.Trash -> showTrashUndo(notesRepository.moveNotesToTrash(listOf(note.id)))
                    ContentAction.Restore -> notesRepository.restoreNote(note.id)
                    ContentAction.DeletePermanently -> notesRepository.permanentlyDelete(note.id)
                }
                if (chat != null && action in setOf(ContentAction.Archive, ContentAction.Trash, ContentAction.DeletePermanently, ContentAction.MoveProject))
                    generation.stopAndJoin(setOf(chat.id), "对话已变更")
                if (chat != null) when (action) {
                    ContentAction.Rename -> chatRepository.renameSession(chat.id, libraryNameInput.trim())
                    ContentAction.MoveFolder -> Unit
                    ContentAction.MoveProject -> chatRepository.move(chat.id, projectId)
                    ContentAction.Archive -> chatRepository.archive(chat.id)
                    ContentAction.Unarchive -> chatRepository.unarchive(chat.id)
                    ContentAction.Trash -> chatRepository.trash(listOf(chat.id))
                    ContentAction.Restore -> chatRepository.restore(chat.id)
                    ContentAction.DeletePermanently -> chatRepository.permanentlyDelete(listOf(chat.id))
                }
                if (chat != null) {
                    sessions = sessions.filterNot { action == ContentAction.DeletePermanently && it.id == chat.id }
                        .map { if (it.id == chat.id) it.copy(archived = action == ContentAction.Archive || (it.archived && action != ContentAction.Unarchive), deleted = action == ContentAction.Trash || (it.deleted && action != ContentAction.Restore), folderId = if (action == ContentAction.MoveProject) null else it.folderId, projectId = if (action == ContentAction.MoveProject) projectId else it.projectId, title = if (action == ContentAction.Rename) libraryNameInput.trim() else it.title) else it }
                    if (chat.id == activeId && action in setOf(ContentAction.Trash, ContentAction.DeletePermanently)) {
                        activateTemporaryChat(activeProjectId)
                        screen = Screen.Library
                    }
                }
                if (action == ContentAction.Unarchive) toast("已取消归档")
                if (action == ContentAction.Archive) toast("已归档")
                libraryAction = null; libraryMenuNote = null; libraryMenuChat = null; libraryMenuFolder = null
            } catch (error: Exception) { toast(error.message ?: "操作失败") }
        }
    }

    BackHandler(enabled = batchSelection.active || screen != Screen.Library || chaosMode || libraryFolderId != null || drawerState.isOpen) {
        if (batchSelection.active) batchSelection = batchSelection.exit()
        else if (drawerState.isOpen) scope.launch { drawerState.close() }
        else if (screen.isContent) guardEditorNavigation { returnFromContent() }
        else if (screen == Screen.Archive && archiveFolderId != null) {
            archiveFolderId = pickerFolders.firstOrNull { it.id == archiveFolderId }?.parentId
        } else if (screen == Screen.Library && chaosMode) {
            chaosMode = false
        } else if (screen == Screen.Library && libraryFolderId != null) {
            libraryFolderId = pickerFolders.firstOrNull { it.id == libraryFolderId }?.parentId
        } else if (screen == Screen.Archive || screen == Screen.Trash) returnToMainWorkspace()
        else closeScreen()
    }

    if (showApplicableMemories) AlertDialog(onDismissRequest = { showApplicableMemories = false },
        title = { Text(if (activeProjectId == null) "本次适用的全局记忆" else "本次适用的项目记忆") },
        text = { Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
            Text(if (activeProjectId == null) "全局记忆仅用于未分类对话。" else "仅使用「${activeProject?.name.orEmpty()}」项目记忆，不自动混入全局或其他项目。")
            if (!memoryEnabled) Text("记忆总开关已关闭，本次不发送记忆。")
            else if (memoryRows == null) Text("记忆正在加载。")
            else {
                val applicable = memories.filter { it.enabled }.take(8)
                if (applicable.isEmpty()) Text("没有启用的适用记忆。")
                applicable.forEachIndexed { index, row -> Text("${index + 1}. ${row.content}", Modifier.padding(top = 8.dp)) }
                if (memories.count { it.enabled } > 8) Text("按创建时间取最近8条；其他启用记录本次不发送。")
            }
        } }, confirmButton = { TextButton(onClick = {
            workspaceChange { showApplicableMemories = false; showGlobalMemory = activeProjectId == null; memoryBack = Screen.StandaloneChat; screen = Screen.Memory }
        }) { Text("管理记忆") } }, dismissButton = { TextButton(onClick = { showApplicableMemories = false }) { Text("关闭") } })

    if (showKnowledgeSettings && activeProject != null) com.dspro.android.ui.notes.KnowledgeSettings(activeProject, notesRepository, projectsRepository) { showKnowledgeSettings = false }
    if (showCreationSettings) CreationSettingsDialog(creationPreferences, projects, notesRepository,
        onSave = { creationPreferences = it; workspacePreferences.save(it); showCreationSettings = false },
        onDismiss = { showCreationSettings = false })

    val visibleNote = editingNoteId?.let { id ->
        pickerNoteItems.firstOrNull { it.note.id == id }?.note ?: archivedNotes.firstOrNull { it.id == id }
    }
    fun folderPath(folderId: String?): String {
        if (folderId == null) return "根目录"
        val parts = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var id: String? = folderId
        while (id != null && seen.add(id)) {
            val folder = pickerFolders.firstOrNull { it.id == id } ?: return "位置暂不可用"
            parts.add(folder.name)
            id = folder.parentId
        }
        return if (id == null) parts.asReversed().joinToString(" / ") else "位置暂不可用"
    }
    val projectLabel = activeProject?.name ?: if (activeProjectId == null) UNCATEGORIZED_WORKSPACE_LABEL else "正在读取项目"
    val identityTitle = visibleNote?.title?.ifBlank { "无标题笔记" } ?: "空白笔记草稿"
    val identityFolder = visibleNote?.folderId ?: newNoteDraft?.folderId
    val recentNoteId = creationNotes[activeProjectId] ?: workspacePreferences.recentNote(activeProjectId)
    val recentNote = pickerNoteItems.firstOrNull {
        it.note.id == recentNoteId && it.note.projectId == activeProjectId &&
            it.note.archivedAt == null && it.note.deletedAt == null
    }?.note
    LaunchedEffect(screen, visibleNote?.id, visibleNote?.isChaosEntry, activeProjectId) {
        val note = visibleNote ?: return@LaunchedEffect
        if (screen == Screen.NoteEditor && note.projectId == activeProjectId &&
            notesRepository.reminderNoteActive(note.id)) {
            rememberRecentNote(note)
        }
    }
    creationRequest?.let { request ->
        val hasTempDraft = request.temporary?.hasUnsentContent() == true
        val keep = hasTempDraft || request.keepActiveDraft
        AlertDialog(
            onDismissRequest = { if (!workspaceBusy) creationRequest = null },
            title = { Text(if (request.chat) "新建对话" else "新建笔记") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("位置 · ${request.path}")
                if (request.unavailable) Text("原位置已不可用。可以确认使用这里的根目录，或取消后重新选择位置。")
                if (keep) Text("已有未发草稿。保留后可从目录继续处理。")
            } },
            confirmButton = { TextButton(enabled = !workspaceBusy, onClick = { workspaceChange {
                createWorkspaceContent(request)
            } }) { Text(when {
                keep -> "保留草稿并新建"
                request.unavailable -> "确认在根目录新建"
                else -> "确认新建"
            }) } },
            dismissButton = { Row {
                if (keep) TextButton(enabled = !workspaceBusy, onClick = { workspaceChange {
                    if (hasTempDraft && (request.projectId != activeProjectId || activeId != 0L)) activateTemporaryChat(request.projectId)
                    editingNoteId = null
                    newNoteDraft = null
                    screen = Screen.StandaloneChat
                    creationRequest = null
                } }) { Text("继续原草稿") }
                TextButton(enabled = !workspaceBusy, onClick = { creationRequest = null }) { Text("取消") }
            } },
        )
    }
    fun replyNoteTitle(body: String): String = body.lineSequence().firstOrNull { it.isNotBlank() }
        ?.trim()?.removePrefix("#")?.trim()?.take(36)?.takeIf { it.isNotBlank() } ?: "对话摘录"

    fun configureChatConnection() = guardEditorNavigation {
        workspaceChange {
            modelPickerSections = null
            connectionBack = screen
            screen = Screen.Api
        }
    }

    filing?.let { selected ->
        val initialTitle = replyNoteTitle(selected.body)
        ReplyFilingDialog(selected.body, selected.partial, true, initialTitle, projectLabel, selected.session.folderId,
            pickerFolders.filter { it.projectId == selected.session.projectId }, pickerNoteItems.map { it.note }.filter {
                it.projectId == selected.session.projectId && it.deletedAt == null && it.archivedAt == null
            }, ::folderPath,
            savedSelection = { note -> editorPositions.getIntArray(note.id)?.getOrNull(1)?.takeIf { it in 0..note.content.length } },
            busy = workspaceBusy, onDismiss = { filing = null },
            onSave = { proposedTitle, folder, expected, insertion -> workspaceChange {
                val origin = chatRepository.findSession(selected.session.id)
                if (origin == null || origin.deleted || origin.archived || origin.projectId != selected.session.projectId) {
                    toast("来源对话已不可用")
                    return@workspaceChange
                }
                if (!chatRepository.hasMessage(selected.session.id, selected.messageId)) {
                    toast("来源消息已不存在")
                    return@workspaceChange
                }
                if (expected != null && editorSessions[expected.id]?.document?.readMarkdown()?.let { it != expected.content } == true) {
                    toast("目标笔记还有未保存的修改，请返回保存后重试")
                    return@workspaceChange
                }
                try {
                    val note = notesRepository.fileReply(selected.token, selected.session.projectId, folder, proposedTitle, selected.body, expected, insertion)
                    editorSessions.remove(note.id)
                    filing = null
                    filedReply = selected to note
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    toast(error.message?.takeIf { it.contains("目标") || it.contains("位置") } ?: "保存失败，请重试")
                }
            } },
        )
    }
    filedReply?.let { (selected, note) ->
        AlertDialog(onDismissRequest = { filedReply = null }, title = { Text("已保存到笔记") },
            text = { Text("${note.title} · $projectLabel · ${folderPath(note.folderId)}") },
            confirmButton = { TextButton(onClick = { workspaceChange {
                val target = notesRepository.getNote(note.id)
                if (target == null || target.archivedAt != null || target.deletedAt != null || target.projectId != activeProjectId) {
                    toast("保存的笔记已不可用")
                } else {
                    val frame = captureLocation().copy(messageId = selected.messageId, messageOffset = 0)
                    sourceFrames = (sourceFrames + frame.save()).takeLast(32)
                    editingNoteId = target.id
                    newNoteDraft = null
                    screen = Screen.NoteEditor
                }
                filedReply = null
            } }) { Text("打开笔记") } },
            dismissButton = { TextButton(onClick = { filedReply = null }) { Text("继续对话") } },
        )
    }
    if (showIdentity) AlertDialog(
        onDismissRequest = { showIdentity = false },
        title = { Text(identityTitle) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("笔记 · $projectLabel")
            Text(folderPath(identityFolder))
        } },
        confirmButton = { TextButton(onClick = { showIdentity = false }) { Text("关闭") } },
    )

    fun contentBackLabel(): String = when (WorkspaceLocation.restore(sourceFrames.lastOrNull())?.screen) {
        Screen.Search -> "返回搜索"
        Screen.NoteEditor -> "返回原笔记"
        Screen.StandaloneChat -> "返回原对话"
        else -> "返回目录"
    }

    val workspaceStatus: @Composable () -> Unit = {
        val showDraftStatus = draftReady() &&
            (failedDraft != null || retryNavigation != null ||
                screen == Screen.StandaloneChat &&
                (currentDraft != lastSavedDraft || loadedDraft?.hasUnsentContent() == true))
        val showPendingNotification = notification != null && attemptedNotification == notification && !workspaceBusy
        if (showDraftStatus || showPendingNotification) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 22.dp)) {
                    if (showDraftStatus) {
                        val status = when {
                            failedDraft != null -> "草稿保存失败，当前输入仍在"
                            savingDraft != null -> "正在保存草稿…"
                            currentDraft != lastSavedDraft -> "草稿未保存"
                            else -> "草稿已保存"
                        }
                        Text(status, color = if (failedDraft != null) MaterialTheme.colorScheme.error else c.subtle,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    if (failedDraft != null && !workspaceBusy && !backupBusy) Row {
                        TextButton(onClick = {
                            val retry = retryNavigation
                            if (retry != null) retry() else workspaceChange {}
                        }) { Text("重试保存") }
                        if (retryNavigation != null) TextButton(onClick = { retryNavigation = null }) { Text("留在此处") }
                    }
                    if (notification != null && showPendingNotification) Row {
                        TextButton(onClick = { openNotification(notification) }) { Text("重试打开通知内容") }
                        TextButton(onClick = { retryNavigation = null; acknowledgeNotification() }) { Text("取消打开") }
                    }
                }
            }
        }
    }

    val libraryStateHolder = rememberSaveableStateHolder()
    val mainContent: @Composable (() -> Unit) -> Unit = { openDrawer ->
        val showChaos = screen == Screen.Library && chaosMode
        val openSearch = {
            workspaceChange { searchType = null; searchTag = null; screen = Screen.Search }
            Unit
        }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.paperBackground)) {
            if (chatLoaded && screen == Screen.Library) {
                MainTopBar(chaosMode, { chaosMode = it; visibleBatchIds = emptySet() }, openDrawer, openSearch,
                    batchSelection, visibleBatchIds, { batchSelection = batchSelection.exit() },
                    { batchSelection = batchSelection.toggleAll(visibleBatchIds) },
                    { keyboard?.hide(); batchSelection = batchSelection.enter() })
            } else if (chatLoaded && screen == Screen.Archive) {
                WorkspaceToolTopBar("归档 · $projectLabel", onBack = ::returnToMainWorkspace) {
                    DshIconButton(Icons.Outlined.Search, "搜索当前工作区", openSearch, size = 48.dp, tint = c.subtle)
                }
            }
            if (!draftReady() && draftLoadFailed && screen != Screen.StandaloneChat) {
                TextButton(onClick = ::loadDraft) { Text("草稿读取失败，点击重试") }
            }
            if (screen != Screen.StandaloneChat) workspaceStatus()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    !chatLoaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("正在恢复工作区…", color = c.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    screen == Screen.Trash -> com.dspro.android.ui.notes.TrashScreen(
                        notes = trashedNotes, chats = standaloneTrash, onBack = ::returnToMainWorkspace,
                        onRestore = { notes, chats ->
                            notesRepository.restoreNotes(notes)
                            chats.forEach { chatRepository.restore(it) }
                            if (chats.isNotEmpty()) sessions = chatRepository.loadSessions()
                        },
                        onDelete = { notes, chats ->
                            notesRepository.permanentlyDeleteNotes(notes)
                            chatRepository.permanentlyDelete(chats)
                            sessions = sessions.filterNot { it.id in chats }
                        },
                        onError = ::toast,
                    )
                    screen == Screen.Library || screen == Screen.Archive -> {
                        val workspacePane = when {
                            screen == Screen.Archive -> "archive"
                            chaosMode -> "chaos"
                            else -> "library"
                        }
                        var previousPane by rememberSaveable { mutableStateOf("library") }
                        val forwardTab = remember(workspacePane, previousPane) {
                            val order = mapOf("library" to 0, "chaos" to 1, "archive" to 2)
                            (order[workspacePane] ?: 0) >= (order[previousPane] ?: 0)
                        }
                        LaunchedEffect(workspacePane) { previousPane = workspacePane }
                        val workspaceTransition = rememberLibraryWorkspaceTransitionSpec(forwardTab)
                        AnimatedContent(
                            targetState = workspacePane,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = workspaceTransition,
                            label = "libraryWorkspace",
                        ) { pane ->
                        when (pane) {
                            "chaos" -> libraryStateHolder.SaveableStateProvider("black-hole") {
                                com.dspro.android.ui.chaos.ChaosModeScreen(
                                    notesRepository, appContainer.chaos, ::configureChatConnection,
                                    onAsrSettings = { workspaceChange {
                                        settingsBack = screen
                                        showAsrModels = true
                                        screen = Screen.Settings
                                    } },
                                    onOpenNote = { id -> workspaceChange {
                                        val note = notesRepository.getNote(id)
                                        if (note == null || !notesRepository.reminderNoteActive(id)) toast("原笔记已不可用")
                                        else openNoteFromHere(note)
                                    } },
                                    selection = batchSelection,
                                    onEnterSelection = { batchSelection = batchSelection.enter(it) },
                                    onToggleSelected = { batchSelection = batchSelection.toggle(it) },
                                    onVisibleNotes = { visibleBatchIds = it; batchSelection = batchSelection.copy(ids = batchSelection.ids intersect it) },
                                    onPromote = { batchMove = true to setOf(it) },
                                    onTrash = { trashNotes(setOf(it)) },
                                    batchBar = {
                                        BatchActions(batchSelection.ids.isNotEmpty(),
                                            onMove = { batchMove = true to batchSelection.ids },
                                            onTrash = { trashNotes(batchSelection.ids) },
                                            onReorganize = {
                                                val ids = batchSelection.ids
                                                scope.launch {
                                                    try {
                                                        appContainer.chaos.reorganize(ids)
                                                        batchSelection = BatchSelection()
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (_: Exception) {
                                                        toast("重新整理未完成，请重试")
                                                    }
                                                }
                                            })
                                    },
                                )
                            }
                            else -> {
                        val noteRows by remember(notesRepository, activeProjectId) {
                            notesRepository.observeLibraryNoteRows(activeProjectId)
                        }.collectAsStateWithLifecycle(initialValue = emptyList())
                        val visibleChats = when (librarySection) {
                            LibrarySection.Library -> sessions.filter { it.boundNoteId == null && it.projectId == activeProjectId && !it.archived && !it.deleted }
                                .map { row -> titlesById[row.id]?.let { row.copy(title = it) } ?: row }
                            LibrarySection.Archive -> (sessions.filter { it.projectId == activeProjectId && !it.deleted } + archivedChats).distinctBy { it.id }.filter { it.boundNoteId == null && it.projectId == activeProjectId }
                            LibrarySection.Trash -> trashedChats.filter { it.boundNoteId == null && it.projectId == activeProjectId }
                        }
                        LibraryScreen(
                            notes = noteRows, sessions = visibleChats,
                            notebookLabel = projectLabel,
                            onSelectNotebook = { workspaceChange { screen = Screen.Projects } },
                            notePreview = { row ->
                                val files = remember(notesRepository) { NoteAttachmentFiles(context.applicationContext, notesRepository) }
                                var note by remember(row.id) { mutableStateOf<NoteEntity?>(null) }
                                LaunchedEffect(row.id) { note = notesRepository.getNote(row.id) }
                                val rows by remember(row.id) { notesRepository.noteAttachments(row.id) }
                                    .collectAsStateWithLifecycle(initialValue = emptyList())
                                note?.let { NoteAttachmentPreview(it.content, rows, files) }
                            },
                            previewOnLongPress = creationPreferences.previewOnLongPress,
                            chatPreview = { session -> chatRepository.loadMessages(session.id).joinToString("\n\n") { it.text } },
                            folders = pickerFolders,
                            filter = libraryFilter, section = librarySection,
                            folderId = if (librarySection == LibrarySection.Library) libraryFolderId else archiveFolderId,
                            expandedFolderIds = libraryExpandedFolderIds,
                            focusFolderId = libraryFolderFocus,
                            onFolderFocused = { id -> if (libraryFolderFocus == id) libraryFolderFocus = null },
                            onToggleFolder = { folderId -> libraryExpandedFolderIds = if (folderId in libraryExpandedFolderIds) libraryExpandedFolderIds - folderId else libraryExpandedFolderIds + folderId },
                            onFilter = { libraryFilter = it }, onFolder = {
                                if (librarySection == LibrarySection.Library) libraryFolderId = it else archiveFolderId = it
                            },
                            onOpenNote = { note -> workspaceChange {
                            val current = notesRepository.getNote(note.id)
                            if (current == null || current.projectId != activeProjectId) toast("笔记已不可用")
                            else openNoteFromHere(current)
                        } },
                            onOpenChat = { openSession(it) },
                            onNoteAction = { row, action ->
                                scope.launch {
                                    val note = notesRepository.getNote(row.id)
                                    if (note == null || note.projectId != activeProjectId) {
                                        toast("笔记已不可用")
                                    } else {
                                        libraryNameInput = note.title
                                        if (action in setOf(ContentAction.Rename, ContentAction.MoveFolder, ContentAction.MoveProject, ContentAction.DeletePermanently)) {
                                            libraryMenuNote = note
                                            libraryAction = action
                                        } else applyContentAction(note = note, action = action)
                                    }
                                }
                            },
                            onChatAction = { session, action ->
                                libraryNameInput = session.title
                                if (action in setOf(ContentAction.Rename, ContentAction.MoveFolder, ContentAction.MoveProject, ContentAction.DeletePermanently)) { libraryMenuChat = session; libraryAction = action }
                                else applyContentAction(chat = session, action = action)
                            },
                            onFolderAction = { folder, action ->
                                when (action) {
                                    ContentAction.Rename -> { libraryNameInput = folder.name; folderRenameTarget = folder }
                                    ContentAction.MoveFolder -> { libraryMenuFolder = folder; libraryAction = ContentAction.MoveFolder }
                                    ContentAction.Archive -> scope.launch {
                                        notesRepository.setFolderArchived(folder.id, true)
                                        if (libraryFolderId == folder.id || libraryFolderId?.let { id -> generateSequence(id) { current -> pickerFolders.firstOrNull { it.id == current }?.parentId }.any { it == folder.id } } == true) {
                                            archiveFolderId = null
                                            screen = Screen.Archive
                                        }
                                    }
                                    ContentAction.Unarchive -> scope.launch { notesRepository.setFolderArchived(folder.id, false); screen = Screen.Library }
                                    ContentAction.Trash -> scope.launch { folderDeleteSummary = notesRepository.folderDeletionSummary(folder.id); folderDeleteTarget = folder }
                                    else -> Unit
                                }
                            },
                            projectId = activeProjectId,
                            recentNote = noteRows.firstOrNull { it.id == recentNote?.id },
                            onResumeNote = { recentNote?.let { note -> workspaceChange {
                                if (notesRepository.reminderNoteActive(note.id)) openNoteFromHere(note)
                                else toast("原笔记已不可用")
                            } } },
                            onNewNote = { prepareCreation(chat = false, here = true) },
                            onNewChat = { prepareCreation(chat = true, here = true) },
                            creationEnabled = draftReady() && !workspaceBusy && !backupBusy && !validatingNoteDraft,
                            onNewFolder = { parentId -> folderDialogProjectId = activeProjectId; folderDialogParentId = parentId; folderNameInput = ""; showFolderDialog = true },
                            selection = batchSelection,
                            onEnterSelection = { batchSelection = batchSelection.enter(it) },
                            onToggleSelected = { batchSelection = batchSelection.toggle(it) },
                            onVisibleNotes = { visibleBatchIds = it; batchSelection = batchSelection.copy(ids = batchSelection.ids intersect it) },
                            batchBar = {
                                BatchActions(batchSelection.ids.isNotEmpty(),
                                    onMove = { batchMove = false to batchSelection.ids },
                                    onTrash = { trashNotes(batchSelection.ids) })
                            },
                        )
                            }
                        }
                        }
                    }
                    screen == Screen.Search -> WorkspaceSearchScreen(
                        query = searchQuery,
                        listState = searchListState,
                        onQueryChange = { searchQuery = it },
                        results = searchResults,
                        tags = pickerNoteItems.flatMap { it.tags }.distinctBy { it.id },
                        selectedTag = searchTag,
                        selectedType = searchType,
                        scopeName = activeProject?.name ?: UNCATEGORIZED_WORKSPACE_LABEL,
                        onTag = { searchTag = it },
                        onType = {
                            searchType = it
                            if (it == "chat" || it == "folder") searchTag = null
                        },
                        onOpen = { result ->
                            if (result.kind == "folder" && result.folderId != null) {
                                val projectSnapshot = activeProjectId
                                workspaceChange {
                                    if (result.projectId == projectSnapshot && workspaceSearchService.availableFolder(projectSnapshot, result.folderId)) {
                                        if (activeProjectId == projectSnapshot) {
                                            libraryFolderId = result.folderId
                                            libraryFolderFocus = result.folderId
                                            val pathIds = generateSequence(result.folderId) { id -> pickerFolders.firstOrNull { it.id == id }?.parentId }.toList()
                                            libraryExpandedFolderIds = (libraryExpandedFolderIds + pathIds).distinct()
                                            screen = Screen.Library
                                        }
                                    } else toast("文件夹已移动、归档或删除，请重新搜索")
                                }
                            } else if (result.kind == "note" && result.noteId != null) {
                                workspaceChange {
                                    val note = notesRepository.getNote(result.noteId)
                                    if (note == null || note.projectId != activeProjectId || note.deletedAt != null || note.archivedAt != null) toast("原笔记已不可用")
                                    else openNoteFromHere(note)
                                }
                            } else if (result.sessionId != null) {
                                val session = sessions.firstOrNull { it.boundNoteId == null && it.id == result.sessionId && !it.archived && !it.deleted }
                                if (session == null) toast("原对话已不可用")
                                else openSession(session, result.messageId, fromSearch = true)
                            }
                        },
                        onBack = { screen = Screen.Library },
                    )
                    screen == Screen.Settings -> SettingsScreen(
                        appearance = appearance,
                        onThemeStyle = appContainer::setThemeStyle,
                        onDarkMode = appContainer::setDarkMode,
                        onFontStyle = appContainer::setFontStyle,
                        onCreationSettings = { showCreationSettings = true },
                        onKnowledgeSettings = if (activeProject != null) ({ showKnowledgeSettings = true }) else null,
                        memory = memoryEnabled,
                        onToggleMemory = { memoryEnabled = !memoryEnabled; workspacePreferences.setMemoryEnabled(memoryEnabled) },
                        onMemory = { showGlobalMemory = false; memoryBack = Screen.Settings; screen = Screen.Memory },
                        onGlobalMemory = { showGlobalMemory = true; memoryBack = Screen.Settings; screen = Screen.Memory },
                        inProject = activeProjectId != null,
                        onApi = { connectionBack = Screen.Settings; screen = Screen.Api },
                        asrModels = appContainer.asrModels,
                        asrStore = appContainer.apiConfigStore,
                        cloudAsr = appContainer.cloudAsr,
                        showAsrModels = showAsrModels,
                        onBackupExport = {
                            if (!workspaceBusy && !validatingNoteDraft && (if (activeId == 0L) temporaryDraftHydratedFor == (activeProjectId ?: "__global__") else draftHydratedFor == activeId)) scope.launch {
                                backupBusy = true
                                workspaceBusy = true
                                try {
                                    interactionMutex.withLock {
                                        check(persistDraft()) { "草稿未保存，重试后才能导出备份" }
                                        backupExportPicker.launch("素笺-备份.zip")
                                    }
                                } catch (e: Exception) {
                                    backupBusy = false
                                    workspaceBusy = false
                                    toast(e.message ?: "无法准备备份")
                                }
                            }
                        },
                        onBackupImport = {
                            if (!workspaceBusy && !validatingNoteDraft && (if (activeId == 0L) temporaryDraftHydratedFor == (activeProjectId ?: "__global__") else draftHydratedFor == activeId)) {
                                backupBusy = true
                                workspaceBusy = true
                                backupImportPicker.launch(arrayOf("application/zip", "application/octet-stream"))
                            }
                        },
                        onMarkdownImport = {
                            markdownTargetProjectId = activeProjectId
                            markdownTargetFolderId = libraryFolderId
                            markdownPicker.launch(arrayOf("text/markdown", "text/plain", "application/octet-stream"))
                        },
                        onArchived = { openLibrary(); archiveFolderId = null; screen = Screen.Archive },
                        onTrash = { openLibrary(); archiveFolderId = null; screen = Screen.Trash },
                        versionName = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "未知版本",
                        privacyDisclosure = if (apiConfig.provider == "chatgpt") "使用所选账号的 ChatGPT 订阅；请求及引用资料会发送至 OpenAI，本地笔记和对话保存在设备上" else if (apiConfig.isConfigured) "请求会发送至 ${apiConfig.baseUrl.removePrefix("https://").removePrefix("http://")}；本地资料保存在设备上" else "笔记和对话保存在设备上；配置 API 后，请求内容会发送至所配置服务",
                        onBack = { restoreSettingsDestination(settingsBack) },
                        onMenu = null,
                    )
                    screen == Screen.Api -> AiModelConnectionScreen(
                        appContainer = appContainer,
                        configStore = configStore,
                        chatGptAccounts = appContainer.chatGptAccounts,
                        clientFactory = appContainer::chatClient,
                        onSaved = {
                            apiConfig = appContainer.loadConfig()
                            toast("连接设置已更新")
                        },
                        onBack = { restoreSettingsDestination(connectionBack) },
                        onMenu = null,
                    )
                    screen == Screen.Memory -> MemoryScreen(
                        projectName = if (showGlobalMemory) null else activeProject?.name,
                        memories = if (showGlobalMemory) globalMemories else memories,
                        onAdd = { text ->
                            val projectId = if (showGlobalMemory) null else activeProjectId
                            scope.launch { memoryRepository.add(projectId, text) }
                        },
                        onDelete = { id -> scope.launch { memoryRepository.delete(id) } },
                        onToggle = { memory, enabled ->
                            scope.launch { memoryRepository.setEnabled(memory.id, enabled) }
                        },
                        onBack = { closeScreen() },
                    )
                    screen == Screen.Projects -> ProjectsScreen(
                        projects = projects,
                        activeProjectId = activeProjectId,
                        onSelect = { project -> switchProject(project?.id) },
                        onCreate = { name ->
                            workspaceChange {
                                val project = projectsRepository.create(name)
                                activateSession(sessionForProject(project.id))
                                editingNoteId = null
                                searchTag = null
                                sourceFrames = emptyList()
                                screen = Screen.Library
                            }
                        },
                        onArchive = { project, archived ->
                            workspaceChange {
                                if (archived) generation.stopAndJoin(sessions.filter { it.projectId == project.id }.map { it.id }.toSet(), "项目已归档")
                                projectsRepository.setArchived(project.id, archived)
                                if (archived && activeProjectId == project.id) {
                                    activateSession(sessionForProject(null))
                                    editingNoteId = null
                                }
                            }
                        },
                        onDelete = { project ->
                            if (activeProjectId == project.id && editingNoteId != null) {
                                toast("请先保存并退出正在编辑的笔记，再删除项目")
                            } else workspaceChange {
                                generation.stopAndJoin(sessions.filter { it.projectId == project.id }.map { it.id }.toSet(), "项目已删除")
                                projectsRepository.delete(project.id)
                                sessions = chatRepository.loadSessions()
                                if (activeProjectId == project.id) {
                                    activateTemporaryChat(null)
                                    libraryFolderId = null
                                    editingNoteId = null
                                    screen = Screen.Library
                                }
                            }
                        },
                        onBack = { screen = Screen.Library },
                    )
                    screen == Screen.NoteEditor -> {
                        val noteId = checkNotNull(editingNoteId)
                        key(noteId) {
                            val editorConversation = remember { EditorConversation() }
                            LaunchedEffect(editorConversation.loadAttempt) {
                                try {
                                    val saved = chatRepository.getLatestSessionByBoundNoteId(noteId)
                                    editorConversation.sessionId = saved?.id ?: 0L
                                    if (saved == null) editorConversation.historyFor = 0L
                                    editorConversation.loadFailed = false
                                } catch (error: kotlinx.coroutines.CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    editorConversation.loadFailed = true
                                    toast("协作记录读取失败，请重新打开抽屉")
                                }
                            }
                            val sessionId = editorConversation.sessionId
                            LaunchedEffect(sessionId) {
                                if (sessionId != 0L) chatRepository.messages(sessionId).collect { latest ->
                                    val expanded = editorConversation.messages.filter { it.reasoningExpanded }.map { it.id }.toSet()
                                    editorConversation.messages.clear()
                                    editorConversation.messages.addAll(latest.map { it.copy(reasoningExpanded = it.id in expanded) })
                                    editorConversation.historyFor = sessionId
                                }
                            }
                            NoteEditorScreen(
                                noteId = noteId,
                                repository = notesRepository,
                                chaos = appContainer.chaos,
                                onConfigureFast = ::configureChatConnection,
                                registerNavigationGuard = { editorNavigationGuard = it },
                                onTrashed = ::showTrashUndo,
                                collaborationContent = { note, captured, applyReply ->
                                    LaunchedEffect(captured) {
                                        if (editorConversation.loadFailed) editorConversation.loadAttempt++
                                    }
                                    DisposableEffect(captured, editorConversation) {
                                        editorConversation.capture = captured
                                        onDispose {
                                            if (editorConversation.capture === captured) editorConversation.capture = null
                                            if (pendingEditorSend?.capture === captured) {
                                                pendingEditorSend = null
                                                pendingConsent = null
                                                reviewedForConfirmation = null
                                            }
                                        }
                                    }
                                    val editorStreaming = generationOwner?.sessionId == editorConversation.sessionId
                                    val editorBusy = editorConversation.historyFor != sessionId || validatingNoteDraft || workspaceBusy || backupBusy ||
                                        pendingConsent != null || (generationOwner != null && !editorStreaming)
                                    NoteCollaborationChat(
                                        captured = captured,
                                        sessionId = editorConversation.sessionId,
                                        messages = editorConversation.messages,
                                        input = editorConversation.input,
                                        onInputChange = { editorConversation.input = it },
                                        streaming = editorStreaming,
                                        busy = editorBusy,
                                        provider = apiConfig.provider,
                                        modelLabel = apiConfig.displayModel,
                                        apiConfigured = apiConfig.isConfigured,
                                        onConfigure = ::configureChatConnection,
                                        onOpenModelPicker = { modelPickerSections = appContainer.unifiedPickerSections() },
                                        onNewTopic = {
                                            if (!editorBusy && sessionId != 0L) {
                                                validatingNoteDraft = true
                                                scope.launch {
                                                    try {
                                                        generation.stopAndJoin(setOf(sessionId), "已新开协作话题")
                                                        val next = chatRepository.resetNoteCollaboration(noteId, sessionId)
                                                        editorConversation.messages.clear()
                                                        editorConversation.sessionId = next.id
                                                        editorConversation.input = ""
                                                    } catch (error: kotlinx.coroutines.CancellationException) {
                                                        throw error
                                                    } catch (error: Exception) {
                                                        toast(error.message ?: "新开话题失败，请重试")
                                                    } finally {
                                                        validatingNoteDraft = false
                                                    }
                                                }
                                            }
                                        },
                                        onSend = { selected -> send(editor = EditorSend(editorConversation, captured, note, selected)) },
                                        onStop = { if (generation.active.value?.sessionId == editorConversation.sessionId) generation.stop() },
                                        onSources = { sourceMessage = it; sheet = DshSheet.Sources },
                                        onCopy = { text -> clipboard.setText(AnnotatedString(text)); toast("已复制") },
                                        onReasoningToggle = { id ->
                                            val index = editorConversation.messages.indexOfFirst { it.id == id }
                                            if (index >= 0) {
                                                val message = editorConversation.messages[index]
                                                editorConversation.messages[index] = message.copy(reasoningExpanded = !message.reasoningExpanded)
                                            }
                                        },
                                        onApply = applyReply,
                                    )
                                },
                                onOpenNote = { targetId -> workspaceChange {
                                    val target = notesRepository.getNote(targetId)
                                    if (target == null || target.projectId != activeProjectId || target.deletedAt != null || target.archivedAt != null) toast("原笔记已不可用")
                                    else openNoteFromHere(target)
                                } },
                                onOpenDestination = { destination ->
                                    when (destination) {
                                        NoteEditorDestination.Settings -> workspaceChange { settingsBack = Screen.NoteEditor; screen = Screen.Settings }
                                        NoteEditorDestination.Library -> openDirectory()
                                        NoteEditorDestination.Location -> showIdentity = true
                                        NoteEditorDestination.Reminders -> scope.launch {
                                            if (notesRepository.getNote(noteId) != null && editingNoteId == noteId) reminderNoteId = noteId
                                            else toast("请先保存笔记再设置闹钟")
                                        }
                                    }
                                },
                                onBack = { returnFromContent() },
                                backLabel = contentBackLabel(),
                                newDraft = newNoteDraft,
                                newDraftState = if (newNoteDraft != null) newNoteState else null,
                                editorSessionState = editorSessions.getOrPut(noteId) {
                                    if (editorSessions.size >= 8) editorSessions.remove(editorSessions.keys.first())
                                    com.dspro.android.ui.notes.NewNoteEditorState()
                                },
                                initialPosition = editorPositions.getIntArray(noteId)?.let { NoteReadingPosition(it[0], it[1], it[2]) },
                                onPosition = { position ->
                                    val next = intArrayOf(position.start, position.end, position.scroll)
                                    if (editorPositions.getIntArray(noteId)?.contentEquals(next) != true) {
                                        editorPositions.apply {
                                            if (size() >= 32 && !containsKey(noteId)) keySet().firstOrNull()?.let { remove(it) }
                                            putIntArray(noteId, next)
                                        }
                                    }
                                },
                            )
                        }
                    }
                    screen == Screen.StandaloneChat -> {
                        val navigationBusy = !draftReady() || validatingNoteDraft || workspaceBusy || backupBusy
                        val chatBusy = navigationBusy || (generationOwner != null && !isStreaming)
                        val tracedNoteIds = remember(messages) {
                            messages.flatMap { com.dspro.android.data.notes.WorkspaceActionTrace.decode(it.contextSnapshot) }
                                .flatMap { it.notes }.map { it.id }.toSet()
                        }
                        val activeNoteIds = remember(pickerNoteItems) { pickerNoteItems.map { it.note.id }.toSet() }
                        val inspirationCitationAccessible: (String) -> Boolean =
                            { id -> id in activeNoteIds || id in tracedNoteIds }
                        val inspirationContextNoteIdFor: (ChatMessage) -> String? = { msg ->
                            val index = messages.indexOfFirst { it.id == msg.id }
                            val user = messages.getOrNull(index - 1)?.takeIf { it.role == Role.USER }
                            val snap = user?.contextSnapshot?.let { com.dspro.android.data.notes.ContextSnapshotService.decodeJson(it) }
                            when {
                                snap?.excerptSource != null -> snap.excerptSource.noteId
                                snap?.notes?.size == 1 -> snap.notes.single().id
                                activeSession.boundNoteId != null -> activeSession.boundNoteId
                                else -> null
                            }
                        }
                        ChatScaffold(
                            title = if (activeId == 0L) "灵感对话" else title.ifBlank { "未命名对话" },
                            onBack = { returnFromContent() },
                            backLabel = contentBackLabel(),
                            onNewChat = { prepareCreation(chat = true, here = false) },
                            busy = navigationBusy,
                            status = workspaceStatus,
                        ) {
                            if (!draftReady()) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    if (draftLoadFailed) TextButton(onClick = ::loadDraft) { Text("草稿读取失败，点击重试") }
                                    else Text("正在恢复此对话的草稿…", color = c.muted, fontSize = 12.sp)
                                }
                            } else ChatConversation(
                                sessionId = activeId,
                                messages = messages,
                                listState = listState,
                                input = input,
                                busy = chatBusy,
                                onInputChange = { text -> if (!validatingNoteDraft && !workspaceBusy && !backupBusy) {
                                    input = text
                                    if (text.endsWith("[[") && !text.endsWith("[[[") ) {
                                        notePickerMode = "insert"
                                        showNotePicker = true
                                    }
                                } },
                                isStreaming = isStreaming,
                                toolStatus = toolStatus,
                                noteScope = {
                                    Box {
                                        AssistChip(onClick = { showInspirationScope = true },
                                            enabled = !validatingNoteDraft && !isStreaming,
                                            label = { Text("范围：$inspirationScopeLabel") })
                                        DropdownMenu(showInspirationScope, { showInspirationScope = false }) {
                                            val options = listOf(
                                                "当前分组（${inspirationGroup ?: UNCATEGORIZED_WORKSPACE_LABEL}）" to currentInspirationGroup,
                                                "全部笔记" to InspirationScope.AllNotes,
                                                "不挂载笔记" to InspirationScope.None,
                                            )
                                            options.forEach { (label, choice) ->
                                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                                    showInspirationScope = false
                                                    inspirationScopes[modelKey()] = choice
                                                    if (choice == InspirationScope.None) {
                                                        pendingNotes = emptyList()
                                                        validatedNoteIds = emptySet()
                                                    }
                                                })
                                            }
                                        }
                                    }
                                },
                                onSend = { send() },
                                onStop = { stopStreaming() },
                                onLatest = { requestReading() },
                                onOpenSources = { sourceMessage = it; sheet = DshSheet.Sources },
                                onOpenNote = { noteTitle -> workspaceChange {
                                    val note = notesRepository.findInProject(noteTitle, activeProjectId)
                                    if (note == null) toast("当前项目找不到笔记「$noteTitle」")
                                    else openNoteFromHere(note)
                                } },
                                onOpenNoteId = { id -> workspaceChange {
                                    val note = notesRepository.getNote(id)
                                    if (note == null || !notesRepository.reminderNoteActive(id)) toast("原笔记已不可用，已保存的快照仍可查看")
                                    else openNoteFromHere(note)
                                } },
                                noteCitationAccessible = inspirationCitationAccessible,
                                contextNoteIdFor = inspirationContextNoteIdFor,
                                onMessageAction = { msg, action ->
                                    fun purifiedBody(): String {
                                        val pure = com.dspro.android.data.InspirationReplyContent.purifyForStorage(msg.text)
                                        return com.dspro.android.data.notes.NoteAttachmentMarkdown.rewrite(pure) { reference ->
                                            "${reference.alt}（原附件未随回答复制）"
                                        }
                                    }
                                    when (action) {
                                        ChatAction.Copy -> {
                                            clipboard.setText(AnnotatedString(purifiedBody()))
                                            toast("已复制")
                                        }
                                        ChatAction.Regenerate -> regenerate(msg)
                                        ChatAction.Share -> toast("已生成分享链接（演示）")
                                        ChatAction.Speak -> toast("朗读（演示）")
                                        ChatAction.Like -> updateMessage(msg.id) { it.copy(liked = if (it.liked == true) null else true) }
                                        ChatAction.Dislike -> updateMessage(msg.id) { it.copy(liked = if (it.liked == false) null else false) }
                                        ChatAction.Remember -> {
                                            val projectId = activeProjectId
                                            scope.launch {
                                                memoryRepository.add(
                                                    projectId = projectId,
                                                    content = msg.text.take(500),
                                                    sourceType = "chat",
                                                    sourceId = msg.id.toString(),
                                                )
                                                toast(if (projectId == null) "已加入全局记忆" else "已加入项目记忆")
                                            }
                                        }
                                        ChatAction.SaveNote, ChatAction.AppendNote, ChatAction.AppendContextNote -> {
                                            if (msg.text.isBlank() || activeId == 0L) return@ChatConversation
                                            val safeBody = purifiedBody()
                                            val partial = msg.status != MsgStatus.DONE
                                            val token = java.util.UUID.randomUUID().toString()
                                            val body = if (partial) "部分回答\n\n$safeBody" else safeBody
                                            if (action == ChatAction.AppendNote) {
                                                filing = ReplyFiling(token, msg.id, activeSession, body, partial)
                                            } else if (action == ChatAction.AppendContextNote) {
                                                val targetId = inspirationContextNoteIdFor(msg)
                                                if (targetId == null) {
                                                    toast("当前对话没有可追加的笔记上下文")
                                                    return@ChatConversation
                                                }
                                                workspaceChange {
                                                    val origin = chatRepository.findSession(activeSession.id)
                                                    if (origin == null || origin.deleted || origin.archived || origin.projectId != activeSession.projectId) {
                                                        toast("来源对话已不可用")
                                                        return@workspaceChange
                                                    }
                                                    if (!chatRepository.hasMessage(origin.id, msg.id)) {
                                                        toast("来源消息已不存在")
                                                        return@workspaceChange
                                                    }
                                                    val expected = notesRepository.getNote(targetId)
                                                    if (expected == null || expected.deletedAt != null || expected.archivedAt != null) {
                                                        toast("目标笔记已不可用")
                                                        return@workspaceChange
                                                    }
                                                    val appended = "---\n\n$body"
                                                    try {
                                                        val note = notesRepository.fileReply(
                                                            token, expected.projectId, expected.folderId, expected.title, appended, expected,
                                                        )
                                                        editorSessions.remove(note.id)
                                                        filedReply = ReplyFiling(token, msg.id, activeSession, body, partial) to note
                                                        toast("已追加到《${note.title}》")
                                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                                        throw cancelled
                                                    } catch (error: Exception) {
                                                        toast(error.message ?: "追加失败，请重试")
                                                    }
                                                }
                                            } else workspaceChange {
                                                val origin = chatRepository.findSession(activeSession.id)
                                                if (origin == null || origin.deleted || origin.archived || origin.projectId != activeSession.projectId ||
                                                    !chatRepository.hasMessage(origin.id, msg.id)) {
                                                    toast("来源回复已不可用")
                                                    return@workspaceChange
                                                }
                                                val note = notesRepository.fileReply(token, origin.projectId, origin.folderId, replyNoteTitle(safeBody), body)
                                                val frame = captureLocation().copy(messageId = msg.id, messageOffset = 0)
                                                sourceFrames = (sourceFrames + frame.save()).takeLast(32)
                                                editingNoteId = note.id
                                                newNoteDraft = null
                                                screen = Screen.NoteEditor
                                            }
                                        }
                                    }
                                },
                                onReasoningToggle = { id -> updateMessage(id) { it.copy(reasoningExpanded = !it.reasoningExpanded) } },
                                onAddContext = { sheet = DshSheet.Attach },
                                modelLabel = inspirationConfig().let { cfg ->
                                    if (cfg.model.isNotBlank() && cfg.model == cfg.fastModel && modelKey() in chatModelChoices) "快脑 · ${cfg.displayModel}"
                                    else if (cfg.model.isNotBlank() && modelKey() !in chatModelChoices) "主脑 · ${cfg.displayModel}"
                                    else cfg.displayModel
                                },
                                onOpenModelPicker = {
                                    val cfg = inspirationConfig()
                                    modelPickerSections = appContainer.unifiedPickerSections()
                                },
                                provider = inspirationConfig().provider,
                                attachment = pendingAttachment?.name,
                                onClearAttachment = { if (!validatingNoteDraft && !workspaceBusy && !backupBusy) {
                                    val wasImporting = attachmentImporting
                                    invalidateAttachmentImport()
                                    if (!wasImporting) pendingAttachment = null
                                } },
                                noteTitles = pendingNotes.map { it.title },
                                onRemoveNote = { index -> if (!validatingNoteDraft && !workspaceBusy && !backupBusy) { pendingNotes = pendingNotes.filterIndexed { i, _ -> i != index }; validatedNoteIds = emptySet() } },
                                quotedText = quotedText,
                                onClearQuote = { if (!validatingNoteDraft && !workspaceBusy && !backupBusy) quoteDraft = null },
                                onQuote = { if (!validatingNoteDraft && !workspaceBusy && !backupBusy) setQuote(it) },
                                apiConfigured = inspirationConfig().isConfigured,
                                onConfigureApi = { workspaceChange { connectionBack = Screen.StandaloneChat; screen = Screen.Api } },
                            )
                        }
                    }
                }
            }
        }
    }

    MainShell(drawerState, selectionActive = batchSelection.active, sidebar = {
        WorkspaceSidebar(
            selected = when (screen) {
                Screen.Settings, Screen.Api -> WorkspaceSidebarItem.Settings
                Screen.Archive -> WorkspaceSidebarItem.Archive
                Screen.Trash -> WorkspaceSidebarItem.Trash
                else -> null
            },
            visibleItems = sidebarItems + WorkspaceSidebarItem.Trash, dark = dark,
            trashCount = trashedNotes.size + standaloneTrash.size,
            onSelect = ::selectWorkspaceItem,
            onHome = ::returnToMainWorkspace,
            onToggleDark = onToggleDark,
        )
    }) { openDrawer ->
        Box(Modifier.fillMaxSize()) {
            mainContent(openDrawer)
            SnackbarHost(trashSnackbar, Modifier.align(Alignment.BottomCenter).imePadding())
        }
    }
    batchMove?.let { (promote, ids) ->
        BatchMoveSheet(promote, if (promote) null else activeProjectId, projects, notesRepository,
            onDismiss = { batchMove = null },
            onMove = { project, folder ->
                if (promote) notesRepository.promoteChaosToFormal(ids, project, folder)
                else notesRepository.moveNotesToFolder(ids, folder)
                batchMove = null
                batchSelection = BatchSelection()
            },
        )
    }

    reminderNoteId?.let { noteId ->
        NoteRemindersDialog(noteId, appContainer.noteReminders) { reminderNoteId = null }
    }

    if (showConversationSettings) ConversationSettingsDialog(
        conversationSettings, supportsTemperature(apiConfig), pendingNotes.map { it.title },
        quotedText != null, pendingAttachment != null, activeProject?.knowledgeFolderId != null, includeKnowledge,
        onNotes = { showConversationSettings = false; notePickerMode = "reference"; showNotePicker = true },
        onSave = saveSettings@{ settings, knowledge, quote, attachment ->
            if (workspaceBusy || backupBusy || validatingNoteDraft) return@saveSettings
            val session = activeId
            val project = activeProjectId
            workspaceBusy = true
            scope.launch {
                try {
                    if (session == 0L) {
                        check(withContext(Dispatchers.IO) { workspacePreferences.saveTemporarySettings(project, settings) }) { "无法保存对话设置" }
                        if (activeId == session && activeProjectId == project) temporarySettings = settings
                    }
                    else {
                        val encoded = settings.encode()
                        chatRepository.saveGenerationSettings(session, encoded)
                        sessions = sessions.map { if (it.id == session) it.copy(generationSettings = encoded) else it }
                    }
                    if (activeId == session && activeProjectId == project) {
                        knowledgeExcluded = setRequestScope(knowledgeExcluded, knowledge)
                        if (!quote) quoteDraft = null
                        if (!attachment) { invalidateAttachmentImport(); pendingAttachment = null }
                    }
                    showConversationSettings = false
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    toast(error.message ?: "无法保存对话设置")
                } finally { workspaceBusy = false }
            }
        },
        onDismiss = { showConversationSettings = false },
    )

    resendText?.let { text ->
        AlertDialog(
            onDismissRequest = { resendText = null },
            title = { Text("按当前设置重新发送") },
            text = { Text("原请求快照不可用或连接已更换。可将原问题放回输入框，检查当前资料后重新发送。") },
            confirmButton = { TextButton(onClick = {
                if (input.isBlank()) { input = text; resendText = null }
                else toast("请先处理输入框中的草稿")
            }) { Text("放回输入框") } },
            dismissButton = { TextButton(onClick = { resendText = null }) { Text("取消") } },
        )
    }

    modelPickerSections?.let { sections ->
        val forInspiration = screen == Screen.StandaloneChat
        val pickerConfig = if (forInspiration) inspirationConfig() else apiConfig
        ChatModelPicker(
            sections = sections,
            currentProvider = pickerConfig.provider,
            currentAccountId = pickerConfig.chatGptAccountId,
            currentModel = pickerConfig.model,
            onDismiss = { modelPickerSections = null },
            onRefreshModels = { provider, accountId ->
                appContainer.refreshUnifiedPicker(provider, accountId).also {
                    apiConfig = appContainer.loadConfig()
                }
            },
            onConfigure = ::configureChatConnection,
            onApply = { provider, model, effort, budget, accountId ->
                val stored = configStore.load(provider, model, accountId.takeIf { provider == "chatgpt" && it.isNotBlank() })
                val decorated = appContainer.decorateConfig(stored)
                val catalog = chatGptState.accounts.find { it.id == decorated.chatGptAccountId }?.models
                if (generation.active.value != null || validatingNoteDraft || workspaceBusy || backupBusy) {
                    toast("请等待当前操作完成后再切换模型")
                } else if (!decorated.isConfigured || (provider == "chatgpt" && catalog?.none { it.slug == model } != false)) {
                    toast("此连接或模型已不可用，请重新配置")
                } else {
                    val advertised = if (provider == "chatgpt") catalog?.find { it.slug == model }?.reasoningLevels else decorated.advertisedThinkingLevels
                    val updated = decorated.copy(effort = effort, thinkingBudget = budget)
                    if (budget != null && (!supportsThinkingBudget(provider, model) || budget !in 1024..4095)) toast("此模型不支持该思考预算")
                    else if (effort !in supportedThinkingEfforts(provider, model, advertised)) toast("此模型不支持该思考强度")
                    else if (forInspiration) {
                        chatModelChoices[modelKey()] = ChatModelChoice(provider, model, effort, budget)
                        modelPickerSections = null
                    } else if (configStore.save(updated)) {
                        apiConfig = appContainer.loadConfig(provider)
                        modelPickerSections = null
                    } else toast("安全存储不可用，连接设置未保存")
                }
            },
        )
    }

    sourcesPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = { sourcesPreview = null },
            title = { Text("本次使用资料") },
            text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                preview.lines.forEach { line -> Text(line, fontSize = 13.sp) }
                Text("以下选择只应用于这次发送。改动后可以刷新清单。", fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includeHarness, { harnessExcluded = setRequestScope(harnessExcluded, it) })
                    Text("授权工作区 AI 查询、读取及按要求新建笔记")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includeKnowledge, { knowledgeExcluded = setRequestScope(knowledgeExcluded, it) })
                    Text("使用项目知识库")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includeHistoryToday, { historyExcluded = setRequestScope(historyExcluded, it) }, enabled = conversationSettings.includeHistory)
                    Text(if (conversationSettings.includeHistory) "使用对话历史" else "对话设置已关闭历史")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includeMemoryToday, { memoryExcluded = setRequestScope(memoryExcluded, it) }, enabled = memoryEnabled)
                    Text(if (memoryEnabled) "使用记忆" else "设置已关闭记忆")
                }
            } },
            confirmButton = { TextButton(onClick = { send(previewOnly = true) }, enabled = !validatingNoteDraft) { Text("刷新清单") } },
            dismissButton = { TextButton(onClick = { sourcesPreview = null }) { Text("关闭") } },
        )
    }

    pendingConsent?.let { consent ->
        val pendingConfig = confirmationConfig ?: return@let
        val retry = pendingRetryConfirmation
        val editor = pendingEditorSend
        val key = confirmationKey
        fun dismissConfirmation() {
            pendingConsent = null
            pendingRetryConfirmation = null
            pendingEditorSend = null
        }
        val scopes = consent.resources.map { it.substringBefore(':') }.toSet()
        val summary = listOfNotNull(
            "对话文本",
            "引用资料及附件文本".takeIf { "reference" in scopes },
            "引用片段".takeIf { "quote" in scopes },
            "图片附件".takeIf { "image" in scopes },
            "项目指令".takeIf { "project" in scopes },
            "会话指令".takeIf { "conversation-instructions" in scopes },
            "助手历史推理".takeIf { "assistant-reasoning" in scopes },
            "启用的记忆".takeIf { "memory" in scopes },
            "联网搜索问题".takeIf { "web-search" in scopes },
            "当前工作区的目录、笔记摘要和按需读取的正文".takeIf { "workspace-harness" in scopes },
        ).joinToString("、")
        AlertDialog(
            onDismissRequest = ::dismissConfirmation,
            title = { Text(if (retry != null) "使用当前连接重新生成" else "确认发送资料") },
            text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                val subscription = pendingConfig.provider == "chatgpt"
                Text(buildString {
                    appendLine("服务商：${providerLabel(pendingConfig.provider)}")
                    appendLine("模型：${pendingConfig.model}")
                    appendLine("发送至：${pendingConfig.endpoint}")
                    if (subscription) appendLine("账号：${pendingConfig.chatGptAccountLabel.ifBlank { "所选订阅账号" }}")
                    appendLine("资料：$summary")
                    append(if (subscription) "使用所选账号的 ChatGPT 订阅额度。" else "可能产生 API 费用。")
                    if (retry != null) append("原回答会保留。")
                })
                reviewedForConfirmation?.lines?.forEach { line -> Text(line, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
                if (retry == null && "workspace-harness" in scopes) TextButton(onClick = {
                    dismissConfirmation()
                    harnessExcluded = setRequestScope(harnessExcluded, false)
                    send(previewOnly = true)
                }) { Text("关闭本次工作区工具并查看资料") }
                if (retry == null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(rememberSendConsent, { rememberSendConsent = it })
                    Text("记住本对话；账号、地址或资料范围扩大时重新确认", fontSize = 12.sp)
                }
            } },
            confirmButton = { TextButton(onClick = {
                dismissConfirmation()
                val current = if (editor == null) key == consentKey() else editorSendIsCurrent(editor) && key == editor.consentKey()
                if (pendingConfig != appContainer.decorateConfig(apiConfig) || !current) {
                    toast("连接或对话已改变，请重新确认")
                } else if (retry != null) regenerate(retry, consent)
                else send(consent, rememberSendConsent, editor = editor)
            }) { Text(if (retry != null) "重新生成" else "发送") } },
            dismissButton = { TextButton(onClick = ::dismissConfirmation) { Text("取消") } },
        )
    }

    renameSessionTarget?.let { target ->
        var renameText by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameSessionTarget = null },
            title = { Text("重命名对话") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it.take(80) },
                    singleLine = true,
                    label = { Text("对话名称") },
                )
            },
            confirmButton = {
                TextButton(enabled = renameText.trim().isNotEmpty(), onClick = {
                    val clean = renameText.trim().take(80)
                    val exists = sessions.any { it.id == target.id }
                    if (!exists) {
                        renameSessionTarget = null
                    } else {
                        scope.launch {
                            if (chatRepository.renameSession(target.id, clean)) {
                                sessions = sessions.map { if (it.id == target.id) it.copy(title = clean) else it }
                            }
                            renameSessionTarget = null
                        }
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameSessionTarget = null }) { Text("取消") } },
        )
    }

    if (showNotePicker) {
        ModalBottomSheet(
            onDismissRequest = { showNotePicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = DshSheetShape,
            containerColor = c.surfaceContainer,
            dragHandle = { BottomSheetDefaults.DragHandle(color = c.hairlineStrong) },
        ) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text(
                    if (notePickerMode == "insert") "插入笔记双链" else "引用笔记",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    if (notePickerMode == "insert") "选中后会插入 [[标题]]，发送时自动解析"
                    else "最多选 8 篇；合计最多带入 12,000 字，单篇最多 6,000 字",
                    color = c.muted,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(12.dp))
                var pickerQuery by remember(showNotePicker, activeProjectId) { mutableStateOf("") }
                var pickerTag by remember(showNotePicker, activeProjectId) { mutableStateOf<String?>(null) }
                var pickerFolder by remember(showNotePicker, activeProjectId) { mutableStateOf<String?>(null) }
                var selectedPickerIds by remember(showNotePicker, activeProjectId) { mutableStateOf(pendingNotes.map { it.id }.toSet()) }
                val scopedNotes = pickerNoteItems.filter { item ->
                    item.note.projectId == activeProjectId &&
                        (pickerFolder == null || item.note.folderId == pickerFolder) &&
                        (pickerQuery.isBlank() || item.note.title.contains(pickerQuery, true) ||
                        item.folderName.orEmpty().contains(pickerQuery, true) || item.tags.any { it.name.contains(pickerQuery, true) }) &&
                        (pickerTag == null || item.tags.any { it.id == pickerTag })
                }
                OutlinedTextField(
                    value = pickerQuery,
                    onValueChange = { pickerQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("搜索标题、文件夹或分类") },
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { pickerFolder = null }) { Text(if (pickerFolder == null) "✓ 全部文件夹" else "全部文件夹") }
                    pickerFolders.filter { folder -> pickerNoteItems.any { it.note.folderId == folder.id } }.forEach { folder ->
                        TextButton(onClick = { pickerFolder = if (pickerFolder == folder.id) null else folder.id }) {
                            Text(if (pickerFolder == folder.id) "✓ ${folder.name}" else folder.name)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { pickerTag = null }) { Text(if (pickerTag == null) "✓ 全部标签" else "全部标签") }
                    pickerNoteItems.flatMap { it.tags }.distinctBy { it.id }.forEach { tag ->
                        TextButton(onClick = { pickerTag = if (pickerTag == tag.id) null else tag.id }) {
                            Text(if (pickerTag == tag.id) "✓ ${tag.name}" else tag.name)
                        }
                    }
                }
                if (scopedNotes.isEmpty()) {
                    Text("还没有笔记，先去「笔记」写一篇", color = c.subtle, fontSize = 12.sp)
                } else {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 360.dp)) {
                        items(scopedNotes, key = { it.note.id }) { item ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).clickable {
                                if (notePickerMode == "insert") {
                                    input = input + item.note.title + "]]"
                                    if (pendingNotes.none { it.id == item.note.id }) {
                                        if (pendingNotes.size < 8) { pendingNotes = pendingNotes + item.note; validatedNoteIds = emptySet() }
                                        else toast("最多引用 8 篇笔记")
                                    }
                                    showNotePicker = false
                                } else {
                                    selectedPickerIds = if (item.note.id in selectedPickerIds) selectedPickerIds - item.note.id else if (selectedPickerIds.size < 8) selectedPickerIds + item.note.id else selectedPickerIds
                                }
                            }.padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (item.note.id in selectedPickerIds && notePickerMode != "insert") "✓" else "○", color = c.accent, fontSize = 15.sp)
                            Spacer(Modifier.width(9.dp))
                            Icon(Icons.Outlined.Description, null, Modifier.size(15.dp), tint = c.subtle)
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.note.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp, maxLines = 1)
                                Text(
                                    listOfNotNull(item.folderName, item.tags.joinToString { it.name }.takeIf { it.isNotBlank() }, item.note.content.take(48).replace("\n", " ")).joinToString(" · "),
                                    color = c.subtle,
                                    fontSize = 9.5.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    }
                }
                if (notePickerMode != "insert") {
                    Spacer(Modifier.height(10.dp))
                    val selectedNoteRows = pickerNoteItems.filter { it.note.id in selectedPickerIds }
                    val perNoteBudget = (12000 / selectedNoteRows.size.coerceAtLeast(1)).coerceAtMost(6000)
                    val excerptLength = selectedNoteRows.sumOf { it.note.content.length.coerceAtMost(perNoteBudget) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("已选 ${selectedPickerIds.size}/8 · 预计带入 $excerptLength/12000 字", modifier = Modifier.weight(1f), color = c.muted, fontSize = 11.sp)
                        TextButton(onClick = { selectedPickerIds = emptySet() }) { Text("清空") }
                        Button(onClick = {
                            val selected = pickerNoteItems.filter { it.note.id in selectedPickerIds }.map { it.note }
                            pendingNotes = selected.distinctBy { it.id }.take(8)
                            validatedNoteIds = emptySet()
                            showNotePicker = false
                        }) { Text("加入草稿") }
                    }
                }
            }
        }
    }

    attachmentRecoveryReason?.let { reason ->
        AttachmentRecoveryDialog(appContainer.attachmentRecovery, reason,
            onDismiss = { attachmentRecoveryReason = null },
            onRemoved = { reference ->
                val activeScope = activeProjectId?.let { "project:$it" } ?: "global"
                val activeDraftWasUpdated = when (reference.table) {
                    "chat_drafts" -> reference.key == activeId.toString()
                    "temporary_chat_drafts" -> activeId == 0L && reference.key == activeScope
                    else -> false
                }
                if (activeDraftWasUpdated) { invalidateAttachmentImport(); loadDraft() }
            },
        )
    }

    if (sheet != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = sheetState,
            shape = DshSheetShape,
            containerColor = c.surfaceContainer,
            dragHandle = { BottomSheetDefaults.DragHandle(color = c.hairlineStrong) },
        ) {
            when (sheet) {
                DshSheet.Attach -> AttachSheet(
                    onNotes = { sheet = null; notePickerMode = "reference"; showNotePicker = true },
                    onReviewSources = { sheet = null; send(previewOnly = true) },
                    onConversationSettings = { sheet = null; showConversationSettings = true },
                    onCancelImport = if (attachmentImporting) ({ invalidateAttachmentImport() }) else null,
                    onImage = {
                        sheet = null
                        imageOperation = beginAttachmentSelection()
                        imagePicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onFile = {
                        sheet = null
                        fileOperation = beginAttachmentSelection()
                        filePicker.launch(arrayOf("application/pdf", "text/*", "application/json"))
                    },
                )
                DshSheet.Sources -> SourcesSheet(
                    message = sourceMessage,
                    onOpen = { source ->
                        if (source.url.startsWith("https://") || source.url.startsWith("http://")) {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url))) }
                                .onFailure { toast("无法打开来源链接") }
                        } else toast("此来源没有可打开的网页地址")
                    },
                )
                DshSheet.More -> MoreSheet(
                    onRename = { renameSessionTarget = activeSession.takeIf { it.id != 0L }; sheet = null },
                    onCopyAll = {
                        val text = messages.joinToString("\n\n") { msg ->
                            (if (msg.role == Role.USER) "我：" else "AI：") + msg.text
                        }
                        clipboard.setText(AnnotatedString(text))
                        sheet = null
                        toast("已复制整段对话")
                    },
                    onArchive = { archiveChat(activeId) },
                    onArchiveAll = { archiveCurrentScope() },
                    onMove = { sheet = null; moveSessionTarget = activeSession.takeIf { it.id != 0L } },
                    onDelete = {
                        sheet = null
                        deleteSessionTarget = activeSession.takeIf { it.id != 0L }
                    },
                )
                null -> Unit
            }
        }
    }

    moveSessionTarget?.let { session ->
        if (moveSessionProject) AlertDialog(
            onDismissRequest = { moveSessionProject = false },
            title = { Text("移动到项目") },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    val destinations = listOf(null to UNCATEGORIZED_WORKSPACE_LABEL) +
                        projects.filter { it.archivedAt == null }.map { it.id to it.name }
                    destinations.forEach { (id, name) ->
                        TextButton(
                            onClick = { moveSessionTarget = null; moveSessionProject = false; moveChat(session, id) },
                            enabled = id != session.projectId,
                        ) { Text(name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moveSessionProject = false }) { Text("返回") } },
        ) else {
            val targets by remember(session.projectId) { notesRepository.observeFolders(session.projectId) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            MoveLocationDialog(targets, session.projectId, session.folderId, onDismiss = { moveSessionTarget = null },
                onMove = { destination ->
                    chatRepository.moveToFolder(session.id, destination)
                    sessions = sessions.map { if (it.id == session.id) it.copy(folderId = destination) else it }
                }, header = { TextButton(onClick = { moveSessionProject = true }) { Text("移动到其他项目") } })
        }
    }

    deleteSessionTarget?.let { session ->
        AlertDialog(
            onDismissRequest = { deleteSessionTarget = null },
            title = { Text("移入回收站？") },
            text = { Text("「${session.title}」可以在回收站恢复或永久删除。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteSessionTarget = null
                    deleteChats(setOf(session.id))
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteSessionTarget = null }) { Text("取消") } },
        )
    }

    backupReview?.let { (uri, summary) ->
        AlertDialog(
            onDismissRequest = { if (!backupBusy) { backupReview = null; workspaceBusy = false } },
            title = { Text("确认替换本机数据？") },
            text = {
                Column {
                    Text("备份版本 ${summary.version}，包含：", color = c.muted)
                    Spacer(Modifier.height(8.dp))
                    summary.counts.filterValues { it > 0 }.forEach { (table, count) ->
                        val label = when (table) {
                            "notes" -> "笔记"; "folders" -> "文件夹"; "tags" -> "标签"; "note_tags" -> "笔记标签"
                            "note_links" -> "双向链接"; "note_revisions" -> "笔记版本"; "projects" -> "项目"
                            "chat_sessions" -> "对话"; "chat_messages" -> "对话消息"; "memories" -> "记忆"
                            "attachments" -> "附件记录"; "chat_drafts" -> "会话草稿"; else -> table
                        }
                        Text("$label：$count 条", color = c.muted, fontSize = 12.sp)
                    }
                    Text("附件：${summary.attachmentCount} 条", color = c.muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("恢复会完整替换当前笔记、对话、记忆和草稿。连接凭据保持不变。", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !backupBusy, onClick = {
                    scope.launch {
                        backupBusy = true
                        invalidateAttachmentImport()
                        try {
                            AttachmentTransfers.admission.withLock {
                                interactionMutex.withLock {
                                    check(persistDraft()) { "草稿未保存，请重试后再恢复备份" }
                                    generation.replaceData {
                                        draftMutex.withLock { appContainer.noteReminders.replaceData { appContainer.backupService.restore(uri) } }
                                    }
                                    workspacePreferences.clearAllDraftTimes()
                                    workspacePreferences.clearAllTemporarySettings()
                                    temporarySettings = ConversationSettings()
                                    workspacePreferences.forgetAllExcerpts()
                                    editorSessions.clear()
                                    workspacePreferences.clearRecentNotes()
                                    creationNotes.clear()
                                    creationChats.clear()
                                    blankNotes.clear()
                                    readingPositions.clear()
                                    editorPositions.clear()
                                    sourceFrames = emptyList()
                                    libraryFolderFocus = null
                                    backupReview = null
                                    activeProjectId = null
                                    notesViewModel.setProject(null)
                                    consentPrefs.edit().clear().apply()
                                    val restored = chatRepository.loadSessions()
                                    sessions = restored
                                    activateTemporaryChat(null)
                                    openLibrary()
                                    toast("已恢复备份数据")
                                }
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            toast(error.message ?: "恢复失败，原数据已保留")
                        } finally {
                            backupBusy = false
                            workspaceBusy = false
                        }
                    }
                }) { Text(if (backupBusy) "正在恢复…" else "替换并恢复", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !backupBusy, onClick = { backupReview = null; workspaceBusy = false }) { Text("取消") } },
        )
    }

    if (showFolderDialog) AlertDialog(
        onDismissRequest = { showFolderDialog = false },
        title = { Text("新建文件夹") },
        text = { Column { Text("位置：${folderDialogParentId?.let { id -> pickerFolders.firstOrNull { it.id == id }?.name } ?: "${projects.firstOrNull { it.id == folderDialogProjectId }?.name ?: "全局"} 根目录"}"); OutlinedTextField(value = folderNameInput, onValueChange = { folderNameInput = it.take(60) }, singleLine = true, label = { Text("文件夹名称") }) } },
        confirmButton = { TextButton(enabled = folderNameInput.isNotBlank(), onClick = {
            val name = folderNameInput.trim(); val targetProject = folderDialogProjectId; val parent = folderDialogParentId; showFolderDialog = false
            if (targetProject != activeProjectId || (parent != null && (parent != libraryFolderId || librarySection != LibrarySection.Library))) toast("工作区已改变，请重新选择新建位置")
            else scope.launch {
                try {
                    val folder = notesRepository.createFolder(name, targetProject, parent)
                    if (activeProjectId == targetProject) {
                        libraryFolderId = folder.id
                        if (parent != null) libraryExpandedFolderIds = libraryExpandedFolderIds + parent
                    }
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (_: Exception) {
                    toast("无法创建文件夹，请检查目标位置后重试")
                }
            }
        }) { Text("创建") } },
        dismissButton = { TextButton(onClick = { showFolderDialog = false }) { Text("取消") } },
    )

    folderRenameTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { folderRenameTarget = null }, title = { Text("重命名文件夹") },
            text = { OutlinedTextField(value = libraryNameInput, onValueChange = { libraryNameInput = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(enabled = libraryNameInput.isNotBlank(), onClick = {
                val name = libraryNameInput.trim(); folderRenameTarget = null
                scope.launch { notesRepository.renameFolder(folder.id, name) }
            }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { folderRenameTarget = null }) { Text("取消") } },
        )
    }

    folderDeleteTarget?.let { folder ->
        val summary = folderDeleteSummary
        AlertDialog(
            onDismissRequest = { folderDeleteTarget = null; folderDeleteSummary = null },
            title = { Text("删除文件夹？") },
            text = {
                if (summary == null) Text("正在核对文件夹内容…")
                else Text("文件夹会被删除；其中 ${summary.noteCount} 篇笔记、${summary.chatCount} 个对话移动到上一级，${summary.childFolderCount} 个子文件夹提升一级。归档或回收站内容 ${summary.hiddenCount} 项也会一并保留。笔记和对话不会被删除。")
            },
            confirmButton = { TextButton(enabled = summary != null, onClick = {
                val parent = folder.parentId
                folderDeleteTarget = null; folderDeleteSummary = null
                scope.launch {
                    notesRepository.deleteFolder(folder.id)
                    if (libraryFolderId == folder.id) libraryFolderId = parent
                }
            }) { Text("删除文件夹", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { folderDeleteTarget = null; folderDeleteSummary = null }) { Text("取消") } },
        )
    }

    libraryAction?.let { action ->
        val note = libraryMenuNote
        val chat = libraryMenuChat
        val folder = libraryMenuFolder
        fun dismiss() { libraryAction = null; libraryMenuNote = null; libraryMenuChat = null; libraryMenuFolder = null }
        if (action == ContentAction.MoveFolder) {
            val project = folder?.projectId ?: note?.projectId ?: chat?.projectId
            MoveLocationDialog(
                pickerFolders, project, folder?.parentId ?: note?.folderId ?: chat?.folderId,
                onDismiss = ::dismiss, excludedFolderId = folder?.id,
                onMove = { destination ->
                    when {
                        folder != null -> notesRepository.moveFolder(folder.id, destination)
                        note != null -> notesRepository.moveToFolder(note.id, destination)
                        chat != null -> {
                            chatRepository.moveToFolder(chat.id, destination)
                            sessions = sessions.map { if (it.id == chat.id) it.copy(folderId = destination) else it }
                        }
                    }
                },
            )
            return@let
        }
        val needsTarget = action == ContentAction.MoveProject
        AlertDialog(
            onDismissRequest = { libraryAction = null; libraryMenuNote = null; libraryMenuChat = null; libraryMenuFolder = null },
            title = { Text(when (action) { ContentAction.Rename -> "重命名"; ContentAction.MoveFolder -> "移动到文件夹"; ContentAction.MoveProject -> "移动到项目"; ContentAction.DeletePermanently -> "永久删除？"; else -> "操作" }) },
            text = {
                when {
                    action == ContentAction.Rename -> OutlinedTextField(value = libraryNameInput, onValueChange = { libraryNameInput = it.take(80) }, singleLine = true, label = { Text("名称") })
                    action == ContentAction.DeletePermanently -> Text("此操作无法撤销。")
                    action == ContentAction.MoveProject -> Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                        (listOf(null to UNCATEGORIZED_WORKSPACE_LABEL) + projects.filter { it.archivedAt == null }.map { it.id to it.name }).forEach { (destination, name) ->
                            TextButton(onClick = { applyContentAction(note, chat, action, projectId = destination) }) { Text(name) }
                        }
                    }
                }
            },
            confirmButton = {
                if (!needsTarget) TextButton(onClick = {
                    if (action == ContentAction.DeletePermanently) applyContentAction(note, chat, action)
                    else if (action == ContentAction.Rename && libraryNameInput.isNotBlank()) applyContentAction(note, chat, action)
                    else { libraryAction = null; libraryMenuNote = null; libraryMenuChat = null; libraryMenuFolder = null }
                }) { Text(if (action == ContentAction.DeletePermanently) "永久删除" else "保存", color = if (action == ContentAction.DeletePermanently) MaterialTheme.colorScheme.error else c.accent) }
            },
            dismissButton = { if (needsTarget || action == ContentAction.DeletePermanently || action == ContentAction.Rename) TextButton(onClick = { libraryAction = null; libraryMenuNote = null; libraryMenuChat = null; libraryMenuFolder = null }) { Text("取消") } },
        )
    }

}

@Composable
private fun AttachSheet(
    onNotes: () -> Unit,
    onReviewSources: () -> Unit,
    onConversationSettings: () -> Unit,
    onCancelImport: (() -> Unit)?,
    onImage: () -> Unit,
    onFile: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
        Text("资料与附件", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.titleMedium)
        ListItem(
            headlineContent = { Text("引用笔记") },
            leadingContent = { Icon(Icons.Outlined.AlternateEmail, null) },
            modifier = Modifier.clickable(onClick = onNotes),
        )
        ListItem(
            headlineContent = { Text("相册图片") },
            leadingContent = { Icon(Icons.Outlined.Image, null) },
            modifier = Modifier.clickable(onClick = onImage),
        )
        ListItem(
            headlineContent = { Text("本地附件") },
            supportingContent = { Text("PDF、文本或 Markdown") },
            leadingContent = { Icon(Icons.Outlined.PictureAsPdf, null) },
            modifier = Modifier.clickable(onClick = onFile),
        )
        HorizontalDivider(color = Dsh.colors.hairline)
        ListItem(
            headlineContent = { Text("本次使用资料") },
            modifier = Modifier.clickable(onClick = onReviewSources),
        )
        ListItem(
            headlineContent = { Text("对话设置") },
            modifier = Modifier.clickable(onClick = onConversationSettings),
        )
        if (onCancelImport != null) {
            TextButton(onClick = onCancelImport) { Text("取消正在处理的附件") }
        }
    }
}

@Composable
private fun SourcesSheet(message: ChatMessage?, onOpen: (Source) -> Unit) {
    val c = Dsh.colors
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
        Text("来源 · ${message?.sources?.size ?: 0}", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(3.dp))
        Text("来自 DeepSeek Search API 的实际网页结果", color = c.muted, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
        message?.sources?.forEach { source ->
            SourceRow(source) { onOpen(source) }
        }
    }
}

@Composable
private fun MoreSheet(
    onRename: () -> Unit,
    onCopyAll: () -> Unit,
    onArchive: () -> Unit,
    onArchiveAll: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = Dsh.colors
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
        Text("更多", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        MoreRow(Icons.Outlined.ContentCopy, "复制整段对话", onCopyAll)
        MoreRow(Icons.Outlined.Description, "重命名对话", onRename)
        MoreRow(Icons.Outlined.Archive, "归档对话", onArchive)
        MoreRow(Icons.Outlined.Folder, "移动对话", onMove)
        MoreRow(Icons.Outlined.Archive, "归档当前范围全部对话", onArchiveAll)
        MoreRow(Icons.Outlined.DeleteOutline, "移入回收站", onDelete, danger = true)
    }
}

@Composable
private fun MoreRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    val c = Dsh.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = if (danger) MaterialTheme.colorScheme.error else c.muted)
        Spacer(Modifier.width(10.dp))
        Text(title, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp)
    }
}


