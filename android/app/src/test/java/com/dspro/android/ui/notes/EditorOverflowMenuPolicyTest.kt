package com.dspro.android.ui.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorOverflowMenuPolicyTest {

    @Test
    fun plainTextNote_keepsCompactMenuWithDeleteLast() {
        val items = EditorOverflowMenuPolicy.buildItems(
            EditorOverflowMenuInput(
                isChaosEntry = false,
                hasTranscriptMeta = false,
                canReorganize = false,
                showArchive = true,
            ),
        )
        assertEquals(listOf(EditorOverflowAction.MoveFolder, EditorOverflowAction.Export, EditorOverflowAction.Archive, EditorOverflowAction.Delete), items)
        assertEquals(EditorOverflowAction.Delete, items.last())
        assertTrue(items.size <= EditorOverflowMenuPolicy.MAX_VISIBLE_ITEMS)
    }

    @Test
    fun mediaNoteWithTranscript_showsTranscriptAndReorganizeWhenChaos() {
        val items = EditorOverflowMenuPolicy.buildItems(
            EditorOverflowMenuInput(
                isChaosEntry = true,
                hasTranscriptMeta = true,
                canReorganize = true,
                showArchive = false,
            ),
        )
        assertEquals(
            listOf(
                EditorOverflowAction.Transcript,
                EditorOverflowAction.Reorganize,
                EditorOverflowAction.MoveChaos,
                EditorOverflowAction.Export,
                EditorOverflowAction.Delete,
            ),
            items,
        )
        assertFalse(items.contains(EditorOverflowAction.Archive))
    }

    @Test
    fun chaosDraftWithoutTranscript_omitsTranscriptAndArchive() {
        val items = EditorOverflowMenuPolicy.buildItems(
            EditorOverflowMenuInput(
                isChaosEntry = true,
                hasTranscriptMeta = false,
                canReorganize = false,
                showArchive = false,
            ),
        )
        assertEquals(
            listOf(EditorOverflowAction.MoveChaos, EditorOverflowAction.Export, EditorOverflowAction.Delete),
            items,
        )
    }
}