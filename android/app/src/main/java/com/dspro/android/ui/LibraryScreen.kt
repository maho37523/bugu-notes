package com.dspro.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dspro.android.data.Session
import com.dspro.android.data.notes.FolderEntity
import com.dspro.android.data.notes.LibraryNoteRow

@Composable
internal fun LibraryScreen(
    notes: List<LibraryNoteRow>, sessions: List<Session>, folders: List<FolderEntity>,
    notePreview: @Composable (LibraryNoteRow) -> Unit,
    previewOnLongPress: Boolean = false, chatPreview: suspend (Session) -> String = { "" },
    filter: ContentFilter, section: LibrarySection, folderId: String?,
    onFilter: (ContentFilter) -> Unit, onFolder: (String?) -> Unit,
    onOpenNote: (LibraryNoteRow) -> Unit, onOpenChat: (Session) -> Unit,
    onNoteAction: (LibraryNoteRow, ContentAction) -> Unit,
    onChatAction: (Session, ContentAction) -> Unit,
    onFolderAction: (FolderEntity, ContentAction) -> Unit,
    expandedFolderIds: List<String> = emptyList(),
    onToggleFolder: (String) -> Unit = {},
    focusFolderId: String? = null,
    onFolderFocused: (String) -> Unit = {},
    projectId: String?, onNewFolder: (String?) -> Unit = {},
    recentNote: LibraryNoteRow? = null,
    onResumeNote: () -> Unit = {},
    onNewNote: () -> Unit = {},
    onNewChat: () -> Unit = {},
    creationEnabled: Boolean = true,
    notebookLabel: String = UNCATEGORIZED_WORKSPACE_LABEL,
    onSelectNotebook: () -> Unit = {},
    selection: BatchSelection = BatchSelection(),
    onEnterSelection: (String) -> Unit = {},
    onEnterSelectionChat: (Long) -> Unit = {},
    onToggleSelected: (String) -> Unit = {},
    onToggleChat: (Long) -> Unit = {},
    onVisibleItems: (Set<String>, Set<Long>) -> Unit = { _, _ -> },
    batchBar: @Composable () -> Unit = {},
) {
    val c = Dsh.colors
    val foldersById = remember(folders) { folders.associateBy { it.id } }
    fun isArchived(id: String): Boolean {
        var cursor = foldersById[id]
        val seen = mutableSetOf<String>()
        while (cursor != null) {
            if (!seen.add(cursor.id) || cursor.archivedAt != null) return true
            cursor = cursor.parentId?.let(foldersById::get)
        }
        return false
    }
    val tree = remember(folders, projectId) { WorkspaceFolderTree(folders, projectId) }
    val recentNoteTitle = recentNote?.takeIf { note -> note.folderId?.let(tree::contains) != false }
        ?.title?.ifBlank { "无标题笔记" }
    val expandedIds = expandedFolderIds.toSet()
    val visibleTreeFolders = remember(tree, expandedIds) { tree.visible(expandedIds) }
    val selectableNotes = remember(notes, filter, visibleTreeFolders, expandedIds, section) {
        val expandedVisible = visibleTreeFolders.map { it.id }.filter { it in expandedIds }.toSet()
        notes.filter { note ->
            filter != ContentFilter.Chats && when (section) {
                LibrarySection.Library -> note.archivedAt == null && (note.folderId == null || note.folderId in expandedVisible)
                LibrarySection.Archive -> note.deletedAt == null && note.archivedAt != null
                LibrarySection.Trash -> false
            }
        }.map { it.id }.toSet()
    }
    val selectableChats = remember(sessions, filter, visibleTreeFolders, expandedIds, section) {
        val expandedVisible = visibleTreeFolders.map { it.id }.filter { it in expandedIds }.toSet()
        sessions.filter { session ->
            filter != ContentFilter.Notes && when (section) {
                LibrarySection.Library -> !session.archived && !session.deleted &&
                    (session.folderId == null || session.folderId in expandedVisible)
                LibrarySection.Archive -> !session.deleted && session.archived
                LibrarySection.Trash -> false
            }
        }.map { it.id }.toSet()
    }
    val visibleFolders = folders.filter { folder ->
        when (section) {
            LibrarySection.Library -> folder.parentId == folderId && !isArchived(folder.id)
            LibrarySection.Archive -> if (folderId == null) {
                folder.archivedAt != null && folder.parentId?.let(::isArchived) != true
            } else folder.parentId == folderId && isArchived(folder.id)
            LibrarySection.Trash -> false
        }
    }
    val visibleNotes = notes.filter { note -> filter != ContentFilter.Chats && when (section) {
        LibrarySection.Library -> note.folderId == folderId && note.archivedAt == null && note.deletedAt == null
        LibrarySection.Archive -> note.deletedAt == null && if (folderId == null) note.archivedAt != null else note.folderId == folderId && isArchived(folderId)
        LibrarySection.Trash -> note.deletedAt != null
    } }
    val standaloneChats = sessions.filter { it.boundNoteId == null }
    val visibleChats = standaloneChats.filter { session -> filter != ContentFilter.Notes && when (section) {
        LibrarySection.Library -> session.folderId == folderId && !session.archived && !session.deleted
        LibrarySection.Archive -> !session.deleted && if (folderId == null) session.archived else session.folderId == folderId && isArchived(folderId)
        LibrarySection.Trash -> session.deleted
    } }
    LaunchedEffect(section, selectableNotes, selectableChats, visibleNotes, visibleChats, folderId, filter) {
        when (section) {
            LibrarySection.Library -> onVisibleItems(selectableNotes, selectableChats)
            LibrarySection.Archive -> onVisibleItems(visibleNotes.map { it.id }.toSet(), visibleChats.map { it.id }.toSet())
            LibrarySection.Trash -> Unit
        }
    }
    var previewGeneration by remember { mutableIntStateOf(0) }
    var previewTitle by remember { mutableStateOf("") }
    var previewingNote by remember { mutableStateOf<LibraryNoteRow?>(null) }
    var previewText by remember { mutableStateOf<String?>(null) }
    var previewOpen by remember { mutableStateOf<(() -> Unit)?>(null) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    fun previewNote(note: LibraryNoteRow) { previewingNote = note }
    fun previewChat(chat: Session) {
        val generation = ++previewGeneration
        previewTitle = chat.title; previewText = "正在读取…"; previewOpen = { onOpenChat(chat) }
        scope.launch {
            val content = runCatching { chatPreview(chat) }.getOrDefault("无法读取此对话")
            if (previewOpen != null && previewGeneration == generation) previewText = content
        }
    }
    previewingNote?.let { note ->
        AlertDialog(
            onDismissRequest = { previewingNote = null },
            title = { Text(note.title.ifBlank { "无标题笔记" }) },
            text = { androidx.compose.foundation.text.selection.SelectionContainer {
                Box(Modifier.heightIn(max = 420.dp).fillMaxWidth()) { notePreview(note) }
            } },
            confirmButton = {
                if (section == LibrarySection.Library) TextButton(onClick = { previewingNote = null; onOpenNote(note) }) { Text("打开内容") }
            },
            dismissButton = { TextButton(onClick = { previewingNote = null }) { Text("关闭") } },
        )
    }
    if (previewText != null) AlertDialog(onDismissRequest = { previewText = null; previewOpen = null },
        title = { Text(previewTitle.ifBlank { "无标题" }) },
        text = { androidx.compose.foundation.text.selection.SelectionContainer {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { Text(previewText.orEmpty().ifEmpty { "内容为空" }) }
        } },
        confirmButton = {
            if (section == LibrarySection.Library) TextButton(onClick = { previewOpen?.invoke(); previewText = null; previewOpen = null }) { Text("打开内容") }
        },
        dismissButton = { TextButton(onClick = { previewText = null; previewOpen = null }) { Text("关闭") } })
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().background(c.main)) {
            LibraryFilters(filter, onFilter)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = PaperTokens.ScreenPadding, end = PaperTokens.ScreenPadding, bottom = 24.dp)) {
                if (folderId != null) item(key = "folder-breadcrumb") {
                    val path = buildList {
                        var current = folderId?.let(foldersById::get)
                        val seen = mutableSetOf<String>()
                        while (current != null && seen.add(current.id)) { add(current); current = current.parentId?.let(foldersById::get) }
                    }.asReversed()
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onFolder(foldersById[folderId]?.parentId) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Outlined.ArrowBack, "返回上一级", tint = c.muted)
                        }
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onFolder(null) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(if (section == LibrarySection.Archive) "归档" else if (section == LibrarySection.Trash) "回收站" else "目录", color = c.muted) }
                            path.forEach { row ->
                                Text("/", color = c.subtle)
                                TextButton(onClick = { onFolder(row.id) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (row.id == folderId) c.accent else c.muted) }
                            }
                        }

                    }
                }
                items(visibleFolders, key = { "folder:${it.id}" }, contentType = { "folder" }) { folder ->
                    val folderActions = if (folder.archivedAt == null) listOf(ContentAction.Rename, ContentAction.MoveFolder, ContentAction.Archive, ContentAction.Trash) else listOf(ContentAction.Unarchive, ContentAction.Trash)
                    LibraryRow(icon = { Icon(Icons.Outlined.Folder, null) }, title = folder.name, subtitle = if (isArchived(folder.id)) "已归档文件夹" else "文件夹", onOpen = { onFolder(folder.id) }, actions = folderActions, action = { onFolderAction(folder, it) })
                }
                items(visibleNotes, key = { "note:${it.id}" }, contentType = { "note" }) { note ->
                    val restore = if (section == LibrarySection.Trash) ContentAction.Restore else ContentAction.Unarchive
                    LibraryRow(
                        icon = { Icon(Icons.Outlined.Description, null) },
                        title = note.title.ifBlank { "无标题笔记" },
                        subtitle = "",
                        onPreview = when {
                            selection.active -> null
                            previewOnLongPress -> ({ previewNote(note) })
                            section == LibrarySection.Archive -> ({
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onEnterSelection(note.id)
                            })
                            else -> null
                        },
                        onOpen = {
                            if (selection.active) onToggleSelected(note.id)
                            else previewNote(note)
                        },
                        selected = (note.id in selection.noteIds).takeIf { selection.active },
                        actions = actionsFor(section),
                        action = { onNoteAction(note, it) },
                        restoreAction = if (selection.active) null else { { onNoteAction(note, restore) } },
                        restoreLabel = actionLabel(restore),
                    )
                }
                items(visibleChats, key = { "chat:${it.id}" }, contentType = { "chat" }) { session ->
                    val restore = if (section == LibrarySection.Trash) ContentAction.Restore else ContentAction.Unarchive
                    LibraryRow(
                        icon = { Icon(Icons.Outlined.ChatBubbleOutline, null) },
                        title = session.title,
                        subtitle = session.updated,
                        onPreview = when {
                            selection.active -> null
                            previewOnLongPress -> ({ previewChat(session) })
                            section == LibrarySection.Archive -> ({
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onEnterSelectionChat(session.id)
                            })
                            else -> null
                        },
                        onOpen = {
                            if (selection.active) onToggleChat(session.id)
                            else previewChat(session)
                        },
                        selected = (session.id in selection.chatIds).takeIf { selection.active },
                        actions = actionsFor(section),
                        action = { onChatAction(session, it) },
                        restoreAction = if (selection.active) null else { { onChatAction(session, restore) } },
                        restoreLabel = actionLabel(restore),
                        paperCard = true,
                        compactCard = true,
                    )
                }
                if (visibleFolders.isEmpty() && visibleNotes.isEmpty() && visibleChats.isEmpty()) item {
                    Text("这里还没有内容", color = MaterialTheme.colorScheme.paperSecondaryText, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(28.dp))
                }
            }
        }
    }
    if (section == LibrarySection.Library || section == LibrarySection.Archive) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.paperBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                AnimatedVisibility(
                    selection.active,
                    enter = paperFastVerticalExpand(),
                    exit = paperFastVerticalShrink(),
                ) {
                    batchBar()
                }
            },
            floatingActionButton = {
                if (section == LibrarySection.Library && !selection.active) Row(
                    Modifier.navigationBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onNewChat,
                        enabled = creationEnabled,
                        modifier = Modifier.heightIn(min = 52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp),
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("灵感对话", maxLines = 1)
                    }
                    Button(
                        onClick = onNewNote,
                        enabled = creationEnabled,
                        modifier = Modifier.heightIn(min = 52.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp),
                    ) {
                        Icon(Icons.Outlined.Add, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("新建笔记", maxLines = 1)
                    }
                }
            },
        ) { padding ->
            if (section == LibrarySection.Library) {
                Column(Modifier.fillMaxSize().padding(padding).cancelDirectoryTapOnDrag()) {
                    if (!selection.active) TextButton(onClick = onSelectNotebook, modifier = Modifier.padding(start = 12.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.paperAccentText)) {
                        Text(notebookLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                    }
                    if (!selection.active) LibraryFilters(filter, onFilter)
                    FolderTree(
                        notes = notes.filter { it.archivedAt == null && it.deletedAt == null && filter != ContentFilter.Chats },
                        sessions = standaloneChats.filter { !it.archived && !it.deleted && filter != ContentFilter.Notes },
                        onOpenNote = onOpenNote, onOpenChat = onOpenChat,
                        onNoteAction = onNoteAction, onChatAction = onChatAction,
                        onPreviewNote = if (previewOnLongPress) ::previewNote else null,
                        onPreviewChat = if (previewOnLongPress) ::previewChat else null,
                        tree = tree, rows = visibleTreeFolders, selectedId = folderId, expandedIds = expandedIds,
                        focusFolderId = focusFolderId, onFolderFocused = onFolderFocused,
                        onFolder = onFolder, recentNoteTitle = recentNoteTitle, onResumeNote = onResumeNote,
                        onToggleFolder = onToggleFolder, onFolderAction = onFolderAction, onNewFolder = onNewFolder,
                        selection = selection,
                        onEnterSelection = onEnterSelection,
                        onEnterSelectionChat = onEnterSelectionChat,
                        onToggleSelected = onToggleSelected,
                        onToggleChat = onToggleChat,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            } else {
                Box(Modifier.fillMaxSize().padding(padding)) { content() }
            }
        }
    } else content()
}

@Composable
private fun LibraryFilters(filter: ContentFilter, onFilter: (ContentFilter) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        .padding(horizontal = PaperTokens.ScreenPadding).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PaperTokens.CompactPadding)) {
        ContentFilter.entries.forEach { item ->
            val label = when (item) {
                ContentFilter.All -> "全部"
                ContentFilter.Notes -> "笔记"
                ContentFilter.Chats -> "对话"
            }
            FilterChip(
                selected = filter == item,
                onClick = { onFilter(item) },
                label = { Text(label) },
                shape = CircleShape,
                border = null,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    labelColor = MaterialTheme.colorScheme.paperSecondaryText,
                ),
            )
        }
    }
    PaperDivider(Modifier.padding(horizontal = PaperTokens.ScreenPadding))
}

@Composable
private fun FolderTree(
    notes: List<LibraryNoteRow>, sessions: List<Session>, onOpenNote: (LibraryNoteRow) -> Unit, onOpenChat: (Session) -> Unit,
    onNoteAction: (LibraryNoteRow, ContentAction) -> Unit, onChatAction: (Session, ContentAction) -> Unit,
    onPreviewNote: ((LibraryNoteRow) -> Unit)?, onPreviewChat: ((Session) -> Unit)?,
    tree: WorkspaceFolderTree, rows: List<FolderEntity>, selectedId: String?, expandedIds: Set<String>,
    focusFolderId: String?, onFolderFocused: (String) -> Unit,
    onFolder: (String?) -> Unit, onToggleFolder: (String) -> Unit, onFolderAction: (FolderEntity, ContentAction) -> Unit,
    recentNoteTitle: String?, onResumeNote: () -> Unit,
    onNewFolder: (String?) -> Unit,
    selection: BatchSelection,
    onEnterSelection: (String) -> Unit,
    onEnterSelectionChat: (Long) -> Unit,
    onToggleSelected: (String) -> Unit,
    onToggleChat: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Dsh.colors
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val notesByFolder = remember(notes) { notes.groupBy { it.folderId } }
    val chatsByFolder = remember(sessions) { sessions.groupBy { it.folderId } }
    fun leafCount(id: String?) = notesByFolder[id].orEmpty().size + chatsByFolder[id].orEmpty().size

    LaunchedEffect(focusFolderId, selectedId, rows, recentNoteTitle, notesByFolder, chatsByFolder, expandedIds) {
        val destination = focusFolderId?.takeIf { it == selectedId } ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.id == destination }
        if (index >= 0) {
            val headerCount = if (recentNoteTitle == null) 1 else 2
            val preceding = rows.take(index).sumOf { 1 + if (it.id in expandedIds) leafCount(it.id) else 0 }
            listState.scrollToItem(headerCount + leafCount(null) + preceding)
            onFolderFocused(destination)
        }
    }

    fun LazyListScope.leaves(parent: String?, depth: Int) {
        val indent = Modifier.padding(start = (depth.coerceAtMost(6) * 12).dp)
        items(notesByFolder[parent].orEmpty(), key = { "note:${it.id}" }, contentType = { "note" }) { note ->
            LibraryRow(icon = { Icon(Icons.Outlined.Description, null, Modifier.size(18.dp)) },
                title = note.title.ifBlank { "无标题笔记" }, subtitle = "",
                onOpen = { if (selection.active) onToggleSelected(note.id) else onOpenNote(note) },
                actions = actionsFor(LibrarySection.Library), action = { onNoteAction(note, it) },
                onPreview = { if (!selection.active) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onEnterSelection(note.id)
                } },
                selected = (note.id in selection.noteIds).takeIf { selection.active }, modifier = indent, paperCard = true)
        }
        items(chatsByFolder[parent].orEmpty(), key = { "chat:${it.id}" }, contentType = { "chat" }) { session ->
            LibraryRow(
                icon = { Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(18.dp)) },
                title = session.title,
                subtitle = if (session.messages.isEmpty()) "未发送" else "",
                onOpen = { if (selection.active) onToggleChat(session.id) else onOpenChat(session) },
                actions = actionsFor(LibrarySection.Library),
                action = { onChatAction(session, it) },
                onPreview = { if (!selection.active) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onEnterSelectionChat(session.id)
                } },
                selected = (session.id in selection.chatIds).takeIf { selection.active },
                modifier = indent,
                paperCard = true,
                compactCard = true,
            )
        }
    }
    Column(modifier.background(c.main)) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = PaperTokens.ScreenPadding, end = PaperTokens.ScreenPadding, top = PaperTokens.CompactPadding, bottom = 88.dp)) {
            if (!selection.active && recentNoteTitle != null) item(key = "recent-note") {
                Surface(
                    onClick = onResumeNote,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(
                        Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Outlined.Description, null, Modifier.size(16.dp), tint = c.muted)
                        Text("继续笔记 · $recentNoteTitle", Modifier.weight(1f), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp), tint = c.muted)
                    }
                }
            }
            item(key = "folder-tree-root") {
                val selected = selectedId == null
                val tint = if (selected) MaterialTheme.colorScheme.paperAccentText else MaterialTheme.colorScheme.paperSecondaryText
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(PaperTokens.ShapeSm)
                    .background(if (selected) c.navActive else c.main).clickable(enabled = !selection.active) { onFolder(null) }
                    .semantics { if (selected) contentDescription = "根目录，当前位置" }
                    .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Folder, null, tint = tint, modifier = Modifier.size(18.dp))
                    Text("根目录", color = tint, modifier = Modifier.weight(1f).padding(start = 10.dp),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    if (!selection.active) IconButton(onClick = { onFolder(null); onNewFolder(null) }) {
                        Icon(Icons.Outlined.Add, "新建文件夹", Modifier.size(19.dp), tint = c.subtle)
                    }
                }
            }
            leaves(null, 1)
            rows.forEach { folder ->
                val depth = tree.path(folder.id).orEmpty().size - 1
                item(key = "tree:${folder.id}", contentType = "folder") {
                    val hasChildren = !tree.children[folder.id].isNullOrEmpty() || leafCount(folder.id) > 0
                    val toggle = { onFolder(folder.id); if (hasChildren) onToggleFolder(folder.id) }
                    var menu by remember(folder.id) { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().padding(start = (depth.coerceAtMost(6) * 12).dp).clip(PaperTokens.ShapeSm)
                        .background(if (selectedId == folder.id) c.navActive else c.main)
                        .clickable(enabled = !selection.active, onClick = toggle).semantics { contentDescription = "${folder.name}，层级 ${depth + 1}${if (selectedId == folder.id) "，当前位置" else ""}" },
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = toggle, enabled = !selection.active, modifier = Modifier.size(48.dp)) {
                            Icon(if (folder.id in expandedIds) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, if (hasChildren) "${folder.name}，${if (folder.id in expandedIds) "折叠" else "展开"}" else "打开 ${folder.name}", tint = c.subtle, modifier = Modifier.size(18.dp))
                        }
                        Text(folder.name, color = if (selectedId == folder.id) MaterialTheme.colorScheme.paperAccentText else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Box {
                            if (!selection.active) IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreHoriz, "${folder.name} 操作", Modifier.size(19.dp), tint = c.subtle) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                listOf(ContentAction.Rename, ContentAction.MoveFolder, ContentAction.Archive, ContentAction.Trash).forEach { action -> DropdownMenuItem(text = { Text(actionLabel(action)) }, onClick = { menu = false; onFolderAction(folder, action) }) }
                                DropdownMenuItem(text = { Text("新建子文件夹") }, onClick = { menu = false; onFolder(folder.id); onNewFolder(folder.id) })
                            }
                        }
                    }
                }
                if (folder.id in expandedIds) leaves(folder.id, depth + 1)
            }
        }
    }
}

private fun actionsFor(section: LibrarySection): List<ContentAction> = when (section) {
    LibrarySection.Library -> listOf(ContentAction.Rename, ContentAction.MoveFolder, ContentAction.MoveProject, ContentAction.Archive, ContentAction.Trash)
    LibrarySection.Archive -> listOf(ContentAction.Unarchive, ContentAction.Trash)
    LibrarySection.Trash -> listOf(ContentAction.Restore, ContentAction.DeletePermanently)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryRow(
    icon: @Composable () -> Unit, title: String, subtitle: String, onOpen: () -> Unit,
    actions: List<ContentAction>, action: (ContentAction) -> Unit, modifier: Modifier = Modifier,
    restoreAction: (() -> Unit)? = null, restoreLabel: String = "还原", onPreview: (() -> Unit)? = null, selected: Boolean? = null,
    paperCard: Boolean = false,
    compactCard: Boolean = false,
) {
    val c = Dsh.colors
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val motion = rememberPaperMotionTokens()
    val shape = if (paperCard) PaperTokens.ShapeMd else PaperTokens.ShapeSm
    val borderColor by animateColorAsState(
        targetValue = when {
            selected == true -> colors.primary
            paperCard -> colors.outlineVariant.copy(alpha = 0.65f)
            else -> Color.Transparent
        },
        animationSpec = motion.colorSpec(PaperMotionPolicy.MICRO_MS),
        label = "libraryRowBorder",
    )
    val frame = when {
        paperCard -> Modifier.background(colors.surfaceContainerLow, shape).hairlineBorder(borderColor, shape)
        selected == true -> Modifier.focusBorder(borderColor, shape)
        else -> Modifier
    }
    val longClick = when {
        selected != null -> null
        onPreview != null -> onPreview
        else -> ({ menu = true })
    }
    Row(modifier.fillMaxWidth().padding(vertical = if (paperCard) 5.dp else 0.dp)
        .heightIn(min = if (compactCard) 44.dp else 48.dp).clip(shape).then(frame)
        .semantics { selected?.let { this.selected = it } }
        .combinedClickable(onClick = onOpen, onLongClick = longClick)
        .then(if (paperCard) Modifier.padding(if (compactCard) 12.dp else PaperTokens.ScreenPadding) else Modifier.padding(start = 10.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            val ink = if (paperCard) colors.paperSecondaryText else c.subtle
            CompositionLocalProvider(LocalContentColor provides ink) { icon() }
        }
        Column(Modifier.weight(1f).padding(start = 10.dp, top = if (compactCard) 2.dp else 4.dp, bottom = if (compactCard) 2.dp else 4.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium,
                maxLines = if (paperCard && !compactCard) 2 else 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, color = MaterialTheme.colorScheme.paperSecondaryText, style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (restoreAction != null) {
            IconButton(onClick = restoreAction) { Icon(Icons.Outlined.Restore, restoreLabel, Modifier.size(19.dp), tint = c.accent) }
        }
        if (selected == null) Box {
            DshIconButton(Icons.Outlined.MoreHoriz, "更多操作", { menu = true },
                size = if (paperCard) 28.dp else 48.dp, tint = colors.paperSecondaryText)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                actions.forEach { a -> DropdownMenuItem(text = { Text(actionLabel(a)) }, onClick = { menu = false; action(a) }) }
            }
        } else SelectionBadge(selected, Modifier.padding(end = if (paperCard) 3.dp else 12.dp))
    }
}

private fun actionLabel(action: ContentAction): String = when (action) {
    ContentAction.Rename -> "重命名"; ContentAction.MoveFolder -> "移动到文件夹"; ContentAction.MoveProject -> "移动到项目"
    ContentAction.Archive -> "归档"; ContentAction.Unarchive -> "取消归档"; ContentAction.Trash -> "移入回收站"
    ContentAction.Restore -> "还原"; ContentAction.DeletePermanently -> "彻底删除"
}
