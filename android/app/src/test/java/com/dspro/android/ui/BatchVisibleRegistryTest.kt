package com.dspro.android.ui

import org.junit.Assert.*
import org.junit.Test

class BatchVisibleRegistryTest {
    private val registry = BatchVisibleRegistry()

    @Test fun backgroundPrewarmDoesNotOverwriteForegroundLibrarySlot() {
        registry.update("library", setOf("n1", "n2"), setOf(1L))
        registry.update("chaos", setOf("c1", "c2", "c3"))
        val library = registry.itemsFor("library")
        assertEquals(setOf("n1", "n2"), library.notes)
        assertEquals(setOf(1L), library.chats)
        assertTrue(library.hasAny)
        registry.update("chaos", emptySet())
        val libraryAfter = registry.itemsFor("library")
        assertEquals(setOf("n1", "n2"), libraryAfter.notes)
        assertEquals(setOf(1L), libraryAfter.chats)
    }

    @Test fun dualTabKeepsIndependentSnapshotsWithoutReReport() {
        registry.update("library", setOf("a"), setOf(10L))
        registry.update("chaos", setOf("b", "c"))
        assertTrue(registry.itemsFor("chaos").hasAny)
        assertTrue(registry.itemsFor("library").hasAny)
        assertEquals(setOf("b", "c"), registry.itemsFor("chaos").notes)
        assertEquals(setOf("a"), registry.itemsFor("library").notes)
        assertEquals(setOf(10L), registry.itemsFor("library").chats)
    }

    @Test fun archiveSlotIsolatedFromLibrary() {
        registry.update("library", setOf("lib"), setOf(2L))
        registry.update("archive", setOf("arc1"))
        assertEquals(setOf("lib"), registry.itemsFor("library").notes)
        registry.update("archive", setOf("arc1", "arc2"))
        assertEquals(setOf("lib"), registry.itemsFor("library").notes)
        assertEquals(setOf(2L), registry.itemsFor("library").chats)
    }

    @Test fun retainSelectionOnlyOnActivePaneAndPrunesWhenActiveRefreshes() {
        val selected = BatchSelection().enter(noteId = "keep")
        registry.update("chaos", emptySet())
        val afterChaos = registry.retainSelectionIfActive("chaos", "library", selected)
        assertEquals(selected, afterChaos)
        registry.update("library", setOf("keep", "other"), emptySet())
        val retained = registry.retainSelectionIfActive("library", "library", selected)
        assertEquals(setOf("keep"), retained.noteIds)
        registry.update("library", setOf("other"), emptySet())
        val pruned = registry.retainSelectionIfActive("library", "library", retained)
        assertTrue(pruned.noteIds.isEmpty())
    }

    @Test fun trashPaneReturnsEmptySnapshot() {
        registry.update("library", setOf("x"))
        val trash = registry.itemsFor("trash")
        assertFalse(trash.hasAny)
        assertTrue(trash.notes.isEmpty())
        assertTrue(trash.chats.isEmpty())
    }
}