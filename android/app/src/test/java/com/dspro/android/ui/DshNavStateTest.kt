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
}