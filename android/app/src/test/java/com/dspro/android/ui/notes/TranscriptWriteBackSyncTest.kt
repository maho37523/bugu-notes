package com.dspro.android.ui.notes

import com.dspro.android.data.notes.TranscriptCacheBackfill
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptWriteBackSyncTest {
    @Test
    fun abortsWhenDraftNotPersisted() = runBlocking {
        val steps = mutableListOf<String>()
        val result = TranscriptWriteBackSync.persistThenApply(
            persistDraft = { steps += "persist"; false },
            apply = { steps += "apply"; null },
        )
        assertNull(result)
        assertEquals(listOf("persist"), steps)
    }

    @Test
    fun persistsBeforeApply() = runBlocking {
        val steps = mutableListOf<String>()
        TranscriptWriteBackSync.persistThenApply(
            persistDraft = { steps += "persist"; true },
            apply = { steps += "apply"; null },
        )
        assertEquals(listOf("persist", "apply"), steps)
    }

    @Test
    fun backfillCaptureBuildsMediaImportPayload() {
        assertNull(TranscriptCacheBackfill.capture("n1", "  "))
        val capture = TranscriptCacheBackfill.capture("n1", "口播逐字稿")!!
        assertEquals("n1", capture.noteId)
        assertEquals("口播逐字稿", capture.rawText)
        assertEquals("MEDIA_IMPORT", capture.sourceType)
    }
}