package com.dspro.android.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.NotesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class NoteDraft(val title: String, val folderId: String?, val projectId: String?, val pinned: Boolean, val revision: Int)

internal class NoteEditorDraftController(
    private val repository: NotesRepository,
    private val noteId: String,
    private val saveLock: Mutex,
) {
    suspend fun persistDraft(
        hydrated: Boolean,
        deleting: Boolean,
        document: NoteDocument?,
        title: String,
        folderId: String?,
        projectId: String?,
        pinned: Boolean,
        newDraft: NoteEntity?,
        titleEdited: Boolean,
        storedNote: NoteEntity?,
        persistedEditorText: Pair<String, String>?,
        allowDeleting: Boolean = false,
        force: Boolean = false,
        onAdopt: (NoteDocument, Pair<String, String>, NoteEntity) -> Unit,
        onDraftSaved: (Boolean) -> Unit,
        onTitleUpdate: (String) -> Unit,
        onSaveLabel: (String) -> Unit,
        onEditorDirty: (Boolean) -> Unit,
        selectedTagIds: List<String>,
    ) {
        saveLock.withLock {
            if (!hydrated || deleting && !allowDeleting) return@withLock
            val current = document ?: return@withLock
            val draft = NoteDraft(title, folderId, projectId, pinned, current.revision)
            val markdown = current.readMarkdown()
            val baseline = persistedEditorText
            val userCommitted = when {
                newDraft != null -> true
                baseline == null -> false
                else -> markdown != baseline.second || title != baseline.first
            }
            val metadataDirty = newDraft == null && storedNote?.let {
                folderId != it.folderId || pinned != it.pinned
            } == true
            if (newDraft == null && !force && !userCommitted && !metadataDirty) return@withLock
            val savedTitle = if (newDraft != null && !titleEdited || draft.title.isBlank()) {
                com.dspro.android.data.notes.NoteAttachmentMarkdown.automaticTitle(markdown)
            } else draft.title
            if (newDraft != null) {
                val saved = repository.upsertNewNoteDraft(noteId, savedTitle, markdown, draft.folderId, draft.projectId, draft.pinned, titleEdited)
                onDraftSaved(saved != null)
                if (saved != null) repository.setTags(noteId, selectedTagIds)
            } else {
                val baselineSnapshot = baseline ?: return@withLock
                if (current.value.composition != null) return@withLock
                val saved = repository.updateNote(
                    id = noteId, title = if (draft.title == baselineSnapshot.first) draft.title else savedTitle,
                    content = markdown, folderId = draft.folderId, pinned = draft.pinned,
                    previousEditorText = baselineSnapshot,
                    userCommitted = userCommitted,
                ) ?: return@withLock
                onAdopt(current, draft.title to markdown, saved)
                onEditorDirty(false)
            }
            if (document === current && draft == NoteDraft(title, folderId, projectId, pinned, current.revision)) {
                if (newDraft == null && title.isBlank() || newDraft != null && !titleEdited) onTitleUpdate(savedTitle)
                onSaveLabel("已保存")
            }
        }
    }

    suspend fun trySave(
        hydrated: Boolean,
        deleting: Boolean,
        document: NoteDocument?,
        title: String,
        folderId: String?,
        projectId: String?,
        pinned: Boolean,
        newDraft: NoteEntity?,
        titleEdited: Boolean,
        storedNote: NoteEntity?,
        persistedEditorText: Pair<String, String>?,
        onAdopt: (NoteDocument, Pair<String, String>, NoteEntity) -> Unit,
        onDraftSaved: (Boolean) -> Unit,
        onTitleUpdate: (String) -> Unit,
        onSaveLabel: (String) -> Unit,
        onEditorDirty: (Boolean) -> Unit,
        selectedTagIds: List<String>,
    ): Boolean = try {
        persistDraft(
            hydrated, deleting, document, title, folderId, projectId, pinned, newDraft, titleEdited,
            storedNote, persistedEditorText, onAdopt = onAdopt, onDraftSaved = onDraftSaved,
            onTitleUpdate = onTitleUpdate, onSaveLabel = onSaveLabel, onEditorDirty = onEditorDirty,
            selectedTagIds = selectedTagIds,
        )
        true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        onSaveLabel("保存失败")
        false
    }
}

