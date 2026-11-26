package com.dspro.android.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.dspro.android.data.notes.NoteEntity

internal fun workspacePaneFor(chaosMode: Boolean, screen: Screen): String = when {
    screen == Screen.Trash -> "trash"
    screen == Screen.Archive -> "archive"
    chaosMode -> "chaos"
    else -> "library"
}

@Stable
internal class DshNavState {
    var screen by mutableStateOf(Screen.Library)
    var editingNoteId by mutableStateOf<String?>(null)
    var lastEditorNoteId by mutableStateOf<String?>(null)
    var newNoteDraft by mutableStateOf<NoteEntity?>(null)
    var settingsBack by mutableStateOf(Screen.Library)
    var connectionBack by mutableStateOf(Screen.Settings)
    var memoryBack by mutableStateOf(Screen.StandaloneChat)
    var chaosMode by mutableStateOf(false)
    var expandAsrInConnection by mutableStateOf(false)
    val folders = DshFolderNavigation()

    fun workspacePane(): String = workspacePaneFor(chaosMode, screen)

    fun openBlankNote(projectId: String?, folderId: String?, id: String = java.util.UUID.randomUUID().toString()): NoteEntity {
        val now = System.currentTimeMillis()
        val draft = NoteEntity(id, "", "", folderId, projectId, createdAt = now, updatedAt = now)
        newNoteDraft = draft
        editingNoteId = id
        screen = Screen.NoteEditor
        return draft
    }

    fun openNote(noteId: String) {
        newNoteDraft = null
        editingNoteId = noteId
        screen = Screen.NoteEditor
    }

    fun openLibrary() {
        chaosMode = false
        editingNoteId = null
        newNoteDraft = null
        screen = Screen.Library
    }

    fun openSettings(from: Screen = screen) {
        if (screen != Screen.Settings && screen != Screen.Api && screen != Screen.Memory) {
            settingsBack = from
            screen = Screen.Settings
        }
    }

    fun openConnection(from: Screen) {
        connectionBack = from
        screen = Screen.Api
    }

    fun returnToWorkspace() {
        chaosMode = false
        editingNoteId = null
        newNoteDraft = null
        screen = Screen.Library
    }

    fun applySidebarItem(item: WorkspaceSidebarItem) {
        when (item) {
            WorkspaceSidebarItem.Settings -> openSettings()
            WorkspaceSidebarItem.Archive -> {
                openLibrary()
                folders.archiveFolderId = null
                screen = Screen.Archive
            }
            WorkspaceSidebarItem.Trash -> {
                openLibrary()
                screen = Screen.Trash
            }
        }
    }

    companion object {
        val Saver = listSaver(
            save = { state ->
                listOf(
                    state.screen.name,
                    state.editingNoteId,
                    state.lastEditorNoteId,
                    state.newNoteDraft?.id,
                    state.newNoteDraft?.projectId,
                    state.newNoteDraft?.folderId,
                    state.settingsBack.name,
                    state.connectionBack.name,
                    state.memoryBack.name,
                    state.chaosMode,
                    state.expandAsrInConnection,
                    state.folders.libraryFolderId,
                    state.folders.libraryExpandedFolderIds,
                    state.folders.archiveFolderId,
                    state.folders.scopeKey,
                    state.folders.exportJson(),
                )
            },
            restore = { items ->
                DshNavState().apply {
                    screen = Screen.entries.first { it.name == items[0] }
                    editingNoteId = items[1] as String?
                    lastEditorNoteId = items[2] as String?
                    val draftId = items[3] as String?
                    if (draftId != null) {
                        val projectId = items[4] as String?
                        val folderId = items[5] as String?
                        val now = System.currentTimeMillis()
                        newNoteDraft = NoteEntity(draftId, "", "", folderId, projectId, createdAt = now, updatedAt = now)
                    }
                    settingsBack = Screen.entries.first { it.name == items[6] }
                    connectionBack = Screen.entries.first { it.name == items[7] }
                    memoryBack = Screen.entries.first { it.name == items[8] }
                    chaosMode = items[9] as Boolean
                    expandAsrInConnection = items[10] as Boolean
                    @Suppress("UNCHECKED_CAST")
                    folders.libraryFolderId = items[11] as String?
                    @Suppress("UNCHECKED_CAST")
                    folders.libraryExpandedFolderIds = items[12] as List<String>
                    folders.archiveFolderId = items[13] as String?
                    folders.scopeKey = items[14] as String
                    folders.importJson(items[15] as String)
                }
            },
        )
    }
}