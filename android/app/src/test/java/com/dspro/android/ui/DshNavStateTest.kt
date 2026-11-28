package com.dspro.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DshNavStateTest {
    @Test
    fun openBlankNoteSetsEditorRouteAndDraft() {
        val nav = DshNavState()
        val draft = nav.openBlankNote("project-a", "folder-b", id = "note-1")
        assertEquals(Screen.NoteEditor, nav.screen)
        assertEquals("note-1", nav.editingNoteId)
        assertEquals(draft, nav.newNoteDraft)
        assertEquals("folder-b", nav.newNoteDraft?.folderId)
    }

    @Test
    fun openNoteClearsDraft() {
        val nav = DshNavState()
        nav.openBlankNote(null, null, "draft-1")
        nav.openNote("saved-9")
        assertEquals("saved-9", nav.editingNoteId)
        assertNull(nav.newNoteDraft)
        assertEquals(Screen.NoteEditor, nav.screen)
    }

    @Test
    fun openSettingsPreservesWorkspacePane() {
        val nav = DshNavState()
        nav.chaosMode = true
        nav.screen = Screen.Library
        assertEquals("chaos", nav.workspacePane())
        nav.openSettings(Screen.Library)
        assertEquals(Screen.Settings, nav.screen)
        assertEquals("chaos", nav.workspacePane())
        assertEquals(Screen.Library, nav.settingsBack)
    }

    @Test
    fun returnToWorkspaceClearsEditorFields() {
        val nav = DshNavState()
        nav.openBlankNote(null, null, "n1")
        nav.lastEditorNoteId = "n1"
        nav.returnToWorkspace()
        assertEquals(Screen.Library, nav.screen)
        assertNull(nav.editingNoteId)
        assertNull(nav.newNoteDraft)
        assertEquals("n1", nav.lastEditorNoteId)
    }

    @Test
    fun openConnectionRemembersOrigin() {
        val nav = DshNavState()
        nav.screen = Screen.StandaloneChat
        nav.openConnection(Screen.StandaloneChat)
        assertEquals(Screen.Api, nav.screen)
        assertEquals(Screen.StandaloneChat, nav.connectionBack)
    }

    @Test
    fun sidebarArchiveOpensArchiveAndClearsChaos() {
        val nav = DshNavState()
        nav.chaosMode = true
        nav.folders.archiveFolderId = "old"
        nav.applySidebarItem(WorkspaceSidebarItem.Archive)
        assertEquals(Screen.Archive, nav.screen)
        assertNull(nav.folders.archiveFolderId)
        assertEquals(false, nav.chaosMode)
    }

    @Test
    fun sidebarTrashOpensTrashScreen() {
        val nav = DshNavState()
        nav.applySidebarItem(WorkspaceSidebarItem.Trash)
        assertEquals(Screen.Trash, nav.screen)
    }

    @Test
    fun folderScopeSwitchPersistsSelection() {
        val nav = DshNavState()
        nav.folders.libraryFolderId = "f-global"
        nav.folders.libraryExpandedFolderIds = listOf("e1")
        nav.folders.onProjectScopeChanged("p1")
        assertEquals("project:p1", nav.folders.scopeKey)
        assertNull(nav.folders.libraryFolderId)
        nav.folders.libraryFolderId = "f-p1"
        nav.folders.onProjectScopeChanged(null)
        assertEquals("global", nav.folders.scopeKey)
        assertEquals("f-global", nav.folders.libraryFolderId)
        assertEquals(listOf("e1"), nav.folders.libraryExpandedFolderIds)
    }
}