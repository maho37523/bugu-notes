package com.dspro.android.ui.notes

import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.data.notes.TranscriptWriteMode

internal object TranscriptWriteBackSync {
    suspend fun persistThenApply(
        persistDraft: suspend () -> Boolean,
        apply: suspend () -> NoteEntity?,
    ): NoteEntity? {
        if (!persistDraft()) return null
        return apply()
    }

    suspend fun persistThenApply(
        persistDraft: suspend () -> Boolean,
        repository: NotesRepository,
        noteId: String,
        mode: TranscriptWriteMode,
    ): NoteEntity? = persistThenApply(persistDraft) {
        repository.applyTranscriptToBody(noteId, mode)
    }
}