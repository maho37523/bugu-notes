package com.dspro.android.ui

import org.junit.Assert.*
import org.junit.Test

class MultiSelectDirectEntryTest {
    @Test fun toolbarEntryImmediatelyActivatesEvenWhenTheListIsEmpty() {
        val state = BatchSelection().enter()
        assertTrue(state.active)
        assertEquals(0, state.totalCount)
        assertFalse(state.allSelected(emptySet()))
        assertEquals(state, state.toggleAll(emptySet()))
    }

    @Test fun mixedChatSelectionToggleAllAndExit() {
        val visibleNotes = setOf("a", "b")
        val visibleChats = setOf(1L, 2L)
        val mixed = BatchSelection().enter(noteId = "a", chatId = 2L).toggleNote("b")
        assertEquals(setOf("a", "b"), mixed.noteIds)
        assertEquals(setOf(2L), mixed.chatIds)
        assertEquals(3, mixed.totalCount)
        val all = mixed.toggleAll(visibleNotes, visibleChats)
        assertTrue(all.allSelected(visibleNotes, visibleChats))
        assertEquals(visibleChats, all.chatIds)
        assertEquals(emptySet<Long>(), all.toggleAll(visibleNotes, visibleChats).chatIds)
    }

    @Test fun longPressSelectAllDeselectAndBothExitPathsDiscardSelection() {
        val visible = setOf("a", "b", "c")
        val longPress = BatchSelection().enter("b")
        assertTrue(longPress.active)
        assertEquals(setOf("b"), longPress.ids)
        val all = longPress.toggleAll(visible)
        assertTrue(all.allSelected(visible))
        assertEquals(visible, all.noteIds)
        val deselected = all.toggleAll(visible)
        assertTrue(deselected.active)
        assertFalse(deselected.allSelected(visible))
        assertTrue(deselected.ids.isEmpty())

        val cancelled = all.exit()
        val backedOut = longPress.exit()
        for (state in listOf(cancelled, backedOut)) {
            assertFalse(state.active)
            assertTrue(state.ids.isEmpty())
            assertEquals(state, state.toggle("a").toggleAll(visible))
            assertTrue(state.enter().ids.isEmpty())
        }
    }
}
