package com.dspro.android.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
    var chaosMode by mutableStateOf(false)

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

    fun openSettings(from: Screen = screen) {
        if (screen != Screen.Settings && screen != Screen.Api && screen != Screen.Memory) {
            settingsBack = from
            screen = Screen.Settings
        }
    }

    fun returnToWorkspace() {
        chaosMode = false
        editingNoteId = null
        newNoteDraft = null
        screen = Screen.Library
    }
}