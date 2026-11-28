package com.dspro.android.data.notes

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

private const val SCOPED_LINK_TARGET = """
    SELECT target.id FROM notes AS target
    WHERE target.title = link.toTitle AND target.projectId IS source.projectId
        AND target.isDeleted = 0 AND target.isChaosEntry = 0
    ORDER BY target.updatedAt DESC, target.id LIMIT 1
"""

private const val SCOPED_LINKS = """
    SELECT link.fromNoteId, link.toTitle, ($SCOPED_LINK_TARGET) AS toNoteId
    FROM note_links AS link JOIN notes AS source ON source.id = link.fromNoteId
"""

@Dao
interface NotesDao {
    @Query("SELECT r.* FROM note_reminders r JOIN notes n ON n.id = r.noteId WHERE n.isDeleted = 0 ORDER BY r.minuteOfDay, r.id")
    fun observeReminders(): Flow<List<NoteReminderEntity>>

    @Query("SELECT r.* FROM note_reminders r JOIN notes n ON n.id = r.noteId WHERE n.isDeleted = 0 ORDER BY r.minuteOfDay, r.id")
    suspend fun reminders(): List<NoteReminderEntity>

    @Query("SELECT * FROM note_reminders WHERE id = :id")
    suspend fun reminder(id: String): NoteReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveReminder(reminder: NoteReminderEntity)

    @Query("DELETE FROM note_reminders WHERE id = :id AND noteId = :noteId")
    suspend fun deleteReminder(id: String, noteId: String)

    @Query("DELETE FROM note_reminders WHERE noteId = :noteId")
    suspend fun deleteNoteReminders(noteId: String)

    @Query("UPDATE note_reminders SET enabled = 0 WHERE noteId = :noteId")
    suspend fun disableNoteReminders(noteId: String)

    @Query("UPDATE note_reminders SET enabled = 0 WHERE id = :id AND revision = :revision")
    suspend fun disableReminderOccurrence(id: String, revision: String)


    @Query("SELECT * FROM notes WHERE isChaosEntry = 0 AND isDeleted = 0 AND archivedAt IS NULL ORDER BY pinned DESC, updatedAt DESC")
    fun observeNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE id = :id AND isDeleted = 0 AND archivedAt IS NULL LIMIT 1")
    fun observeNote(id: String): Flow<NoteEntity?>

    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNote(id: String): NoteEntity?

    @Query("SELECT * FROM notes WHERE isChaosEntry = 0 AND isDeleted = 0 AND archivedAt IS NULL AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%') ORDER BY pinned DESC, updatedAt DESC")
    fun search(query: String): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE isChaosEntry = 0 AND isDeleted = 0 AND archivedAt IS NULL AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%') ORDER BY pinned DESC, updatedAt DESC")
    suspend fun searchActiveNotes(query: String): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE projectId IS :projectId AND isChaosEntry = 0 AND isDeleted = 0 AND archivedAt IS NULL AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%') ORDER BY pinned DESC, updatedAt DESC")
    fun searchWorkspace(projectId: String?, query: String): Flow<List<NoteEntity>>

    @Query("SELECT n.* FROM notes n JOIN note_tags nt ON n.id = nt.noteId WHERE n.projectId IS :projectId AND n.isChaosEntry = 0 AND n.isDeleted = 0 AND n.archivedAt IS NULL AND nt.tagId = :tagId AND (:folderId IS NULL OR n.folderId = :folderId) AND (n.title LIKE '%' || :query || '%' OR n.content LIKE '%' || :query || '%') ORDER BY n.pinned DESC, n.updatedAt DESC")
    fun searchWorkspaceTag(projectId: String?, query: String, tagId: String, folderId: String?): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE projectId IS :projectId AND isChaosEntry = 0 AND isDeleted = 0 AND archivedAt IS NULL AND (:folderId IS NULL OR folderId = :folderId) AND (title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%') ORDER BY pinned DESC, updatedAt DESC")
    fun searchWorkspaceFolder(projectId: String?, query: String, folderId: String?): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE title = :title AND projectId IS :projectId AND isChaosEntry = 0 AND isDeleted = 0 ORDER BY updatedAt DESC, id LIMIT 1")
    suspend fun findInProject(title: String, projectId: String?): NoteEntity?

    @Query("SELECT * FROM notes WHERE isChaosEntry = 1 AND isDeleted = 0 AND archivedAt IS NULL ORDER BY updatedAt DESC, id")
    fun observeChaosEntries(): Flow<List<NoteEntity>>

    @Query("""
        UPDATE notes SET isChaosEntry = 0, projectId = :projectId, folderId = :folderId,
            distillStatus = CASE WHEN distillStatus IN ('PENDING', '$NEEDS_FOREGROUND_EXTRACT') THEN 'NONE' ELSE distillStatus END
        WHERE id = :id AND isChaosEntry = 1 AND isDeleted = 0 AND archivedAt IS NULL
    """)
    suspend fun promoteChaosToFormal(id: String, projectId: String?, folderId: String?): Int

    @Query("SELECT id FROM notes WHERE isChaosEntry = 1 AND isDeleted = 0 AND archivedAt IS NULL AND distillStatus = 'PENDING' ORDER BY updatedAt, id")
    suspend fun pendingDistillIds(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM notes WHERE distilledCollagePath = :path OR localMediaUri = :uri)")
    suspend fun hasMediaReference(path: String?, uri: String?): Boolean

    @Query("""
        UPDATE notes SET distillStatus = 'PENDING', distillError = NULL
        WHERE id = :id AND isChaosEntry = 1 AND isDeleted = 0 AND archivedAt IS NULL
            AND distillStatus != 'PENDING' AND (:force OR distillStatus NOT IN ('DONE', 'SKIPPED'))
    """)
    suspend fun prepareDistillRetry(id: String, force: Boolean): Int

    @Query("UPDATE notes SET localMediaUri = :uri WHERE id = :id AND localMediaUri IS NULL AND isDeleted = 0")
    suspend fun setChaosMedia(id: String, uri: String): Int

    @Query("UPDATE notes SET distilledCollagePath = :path WHERE id = :id AND isDeleted = 0 AND localMediaUri IS :source")
    suspend fun setChaosPreview(id: String, source: String, path: String): Int

    @Query("""
        UPDATE notes SET distilledCollagePath = :path
        WHERE id = :id AND content = :expectedContent AND isChaosEntry = 1 AND mediaType IN ('TEXT', 'LINK', 'VIDEO')
            AND (mediaType != 'VIDEO' OR localMediaUri IS NULL)
            AND isDeleted = 0 AND archivedAt IS NULL AND distillStatus = 'PENDING'
    """)
    suspend fun setChaosLinkPreview(id: String, expectedContent: String, path: String): Int

    @Query("""
        UPDATE notes SET distillStatus = :status, distillError = :error,
            title = CASE WHEN title IN ('$SHARE_PENDING_TITLE', '$LEGACY_SHARE_PENDING_TITLE') THEN COALESCE(:sharedTitle, title) ELSE title END
        WHERE id = :id AND isChaosEntry = 1 AND isDeleted = 0 AND archivedAt IS NULL
            AND (distillStatus = 'PENDING' OR (:status = 'PENDING' AND distillStatus != 'DONE'))
    """)
    suspend fun setDistillStatus(id: String, status: String, error: String? = null, sharedTitle: String? = null): Int

    @Query("""
        UPDATE notes SET summary80 = :summary, derivedJson = :derivedJson, contentHash = :hash,
            distillStatus = 'DONE', distillError = NULL,
            title = CASE WHEN title IN ('$SHARE_PENDING_TITLE', '$LEGACY_SHARE_PENDING_TITLE') THEN COALESCE(:sharedTitle, title) ELSE title END
        WHERE id = :id AND content = :expectedContent AND isDeleted = 0 AND archivedAt IS NULL
            AND isChaosEntry = :requiresChaos
    """)
    suspend fun saveDerived(id: String, expectedContent: String, hash: String, summary: String, derivedJson: String,
        requiresChaos: Boolean, sharedTitle: String? = null): Int

    @Query("""
        UPDATE notes SET summary80 = :summary, derivedJson = :derivedJson, contentHash = :hash
        WHERE id = :id AND content = :expectedContent AND isDeleted = 0 AND archivedAt IS NULL
            AND distillStatus != 'PENDING'
    """)
    suspend fun saveAiViews(id: String, expectedContent: String, hash: String, summary: String, derivedJson: String): Int

    @Query("""
        UPDATE notes SET title = :title, content = :content, summary80 = :summary, derivedJson = :derivedJson,
            contentHash = :hash, distillStatus = 'DONE', distillError = NULL, updatedAt = :updatedAt
        WHERE id = :id AND title = :expectedTitle AND content = :expectedContent
            AND isChaosEntry = 1 AND isDeleted = 0 AND archivedAt IS NULL AND distillStatus = 'PENDING'
    """)
    suspend fun saveMediaDistill(id: String, expectedTitle: String, expectedContent: String, title: String,
        content: String, hash: String, summary: String, derivedJson: String, updatedAt: Long): Int

    @Query("""
        UPDATE notes SET title = :title, content = :content, contentHash = :hash, derivedJson = :metadata
        WHERE id = :id AND title = :previousTitle AND content = :previousContent
            AND derivedJson IS :previousMetadata AND summary80 IS :previousSummary
            AND isChaosEntry = 1 AND isDeleted = 0 AND archivedAt IS NULL AND distillStatus != 'PENDING'
    """)
    suspend fun repairLegacyChaosBody(id: String, previousTitle: String, previousContent: String,
        previousMetadata: String?, previousSummary: String?, title: String, content: String, hash: String, metadata: String?): Int

    @Query("""
        UPDATE notes SET distillStatus = 'NONE', distillError = NULL,
            title = CASE WHEN title IN ('$SHARE_PENDING_TITLE', '$LEGACY_SHARE_PENDING_TITLE') THEN :title ELSE title END
        WHERE id = :id AND isChaosEntry = 1 AND isDeleted = 0 AND archivedAt IS NULL AND distillStatus = 'PENDING'
    """)
    suspend fun cancelDistill(id: String, title: String): Int

    @Query("UPDATE notes SET distilledCollagePath = :path WHERE id = :id")
    suspend fun setDistilledCover(id: String, path: String?)

    @Query("""
        UPDATE notes SET content = :content, contentHash = :hash
        WHERE id = :id AND trim(content) = '' AND mediaType = 'VIDEO'
            AND distillStatus = 'DONE' AND isDeleted = 0 AND archivedAt IS NULL
    """)
    suspend fun recoverVideoBody(id: String, content: String, hash: String): Int

    @Query("""
        SELECT id, title, folderId, archivedAt, deletedAt FROM notes
        WHERE projectId IS :projectId AND isChaosEntry = 0 AND isDeleted = 0 ORDER BY pinned DESC, updatedAt DESC, id
    """)
    fun observeLibraryNoteRows(projectId: String?): Flow<List<LibraryNoteRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteDraftNote(id: String)

    @Query("SELECT * FROM notes WHERE archivedAt IS NOT NULL AND isDeleted = 0 ORDER BY archivedAt DESC")
    fun observeArchived(): Flow<List<NoteEntity>>

    @Query("UPDATE notes SET archivedAt = :time, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setArchived(id: String, time: Long?, updatedAt: Long)

    @Query("UPDATE notes SET folderId = :folderId, updatedAt = :time WHERE id = :id")
    suspend fun moveToFolder(id: String, folderId: String?, time: Long)

    @Query("UPDATE notes SET isDeleted = 1, deletedAt = :time WHERE id = :id AND isDeleted = 0")
    suspend fun softDelete(id: String, time: Long): Int

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun hardDelete(id: String)

    @Query("SELECT * FROM folders ORDER BY projectId, parentId, sort, name, id")
    fun observeFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE projectId IS :projectId ORDER BY parentId, sort, name, id")
    fun observeFolders(projectId: String?): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE projectId IS :projectId ORDER BY parentId, sort, name, id")
    suspend fun foldersForProject(projectId: String?): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE id = :id LIMIT 1")
    suspend fun getFolder(id: String): FolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: FolderEntity)

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun renameFolder(id: String, name: String)

    @Query("SELECT id FROM folders WHERE id = :id")
    suspend fun existingFolder(id: String): String?

    @Query("UPDATE notes SET folderId = NULL WHERE folderId = :id")
    suspend fun clearFolderFromNotes(id: String)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun deleteFolder(id: String)

    @Query("UPDATE folders SET archivedAt = :time WHERE id = :id")
    suspend fun archiveFolder(id: String, time: Long?)

    @Query("UPDATE folders SET parentId = :parentId WHERE id = :id")
    suspend fun setFolderParent(id: String, parentId: String?)

    @Query("UPDATE folders SET projectId = :projectId WHERE projectId = :fromProjectId")
    suspend fun moveFoldersToProject(fromProjectId: String, projectId: String?)

    @Query("UPDATE folders SET parentId = :newParentId WHERE parentId = :oldParentId")
    suspend fun promoteFolders(oldParentId: String, newParentId: String?)

    @Query("UPDATE notes SET folderId = :newFolderId WHERE folderId = :oldFolderId")
    suspend fun moveNotesFolder(oldFolderId: String, newFolderId: String?)

    @Query("SELECT COUNT(*) FROM notes WHERE folderId = :folderId")
    suspend fun countNotesInFolder(folderId: String): Int

    @Query("SELECT COUNT(*) FROM notes WHERE folderId = :folderId AND (archivedAt IS NOT NULL OR deletedAt IS NOT NULL)")
    suspend fun countHiddenNotesInFolder(folderId: String): Int

    @Query("SELECT COUNT(*) FROM folders WHERE parentId = :folderId")
    suspend fun countChildFolders(folderId: String): Int

    @Query("SELECT COUNT(*) FROM folders f JOIN folders a ON f.id = a.id WHERE f.parentId = :folderId AND a.archivedAt IS NOT NULL")
    suspend fun countDirectArchivedChildFolders(folderId: String): Int

    @Query("UPDATE tags SET archivedAt = :time WHERE id = :id")
    suspend fun archiveTag(id: String, time: Long?)

    @Query("SELECT * FROM tags ORDER BY name")
    fun observeTags(): Flow<List<TagEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTag(tag: TagEntity)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteTag(id: String)

    @Query("DELETE FROM note_tags WHERE tagId = :id")
    suspend fun clearTagFromNotes(id: String)

    @Query("SELECT * FROM note_tags")
    fun observeNoteTags(): Flow<List<NoteTagCrossRef>>

    @Query("SELECT * FROM note_tags WHERE noteId = :noteId")
    suspend fun tagRefs(noteId: String): List<NoteTagCrossRef>

    @Query("DELETE FROM note_tags WHERE noteId = :noteId")
    suspend fun clearTags(noteId: String)

    @Query("INSERT OR IGNORE INTO note_tags(noteId, tagId) SELECT :noteId, id FROM tags WHERE id = :tagId")
    suspend fun insertTagRef(noteId: String, tagId: String)

    @Query("$SCOPED_LINKS WHERE link.fromNoteId = :noteId")
    fun observeLinksFrom(noteId: String): Flow<List<NoteLinkEntity>>

    @Query("$SCOPED_LINKS WHERE ($SCOPED_LINK_TARGET) = :noteId AND source.isDeleted = 0")
    fun observeBacklinks(noteId: String): Flow<List<NoteLinkEntity>>

    @Query("$SCOPED_LINKS WHERE ($SCOPED_LINK_TARGET) = :noteId AND source.isDeleted = 0")
    suspend fun backlinks(noteId: String): List<NoteLinkEntity>

    @Query("DELETE FROM note_links WHERE fromNoteId = :noteId")
    suspend fun clearLinksFrom(noteId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLink(link: NoteLinkEntity)

    @Query("""
        UPDATE note_links SET toNoteId = :toNoteId WHERE toTitle = :title
            AND fromNoteId IN (SELECT id FROM notes WHERE projectId IS :projectId)
    """)
    suspend fun resolveLinks(title: String, toNoteId: String, projectId: String?)

    @Insert
    suspend fun insertRevision(revision: NoteRevisionEntity)

    @Query("SELECT * FROM note_revisions WHERE noteId = :noteId ORDER BY createdAt DESC")
    fun observeRevisions(noteId: String): Flow<List<NoteRevisionEntity>>

    @Query("SELECT * FROM note_revisions WHERE noteId = :noteId ORDER BY createdAt DESC")
    suspend fun revisions(noteId: String): List<NoteRevisionEntity>

    @Query("UPDATE note_revisions SET name = :name WHERE id = :revisionId AND noteId = :noteId AND kind = 'manual'")
    suspend fun renameManualRevision(noteId: String, revisionId: String, name: String): Int

    @Query("SELECT MAX(version) FROM note_revisions WHERE noteId = :noteId")
    suspend fun maxVersion(noteId: String): Int?

    @Query("SELECT * FROM notes WHERE isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeTrash(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE isDeleted = 1 AND deletedAt <= :cutoff")
    suspend fun trashBefore(cutoff: Long): List<NoteEntity>

    @Query("UPDATE notes SET isDeleted = 0, deletedAt = NULL WHERE id = :id AND isDeleted = 1 AND (:deletedAt IS NULL OR deletedAt = :deletedAt)")
    suspend fun restore(id: String, deletedAt: Long?)

    @Query("DELETE FROM note_revisions WHERE noteId = :id")
    suspend fun deleteRevisions(id: String)

    @Query("DELETE FROM note_tags WHERE noteId = :id")
    suspend fun deleteTagRefs(id: String)

    @Query("UPDATE note_links SET toNoteId = NULL WHERE toNoteId = :id")
    suspend fun clearLinkTarget(id: String)

    @Query("UPDATE notes SET projectId = :projectId, folderId = :folderId, updatedAt = :time WHERE id = :id")
    suspend fun moveToProject(id: String, projectId: String?, folderId: String?, time: Long)

    @Query("UPDATE notes SET projectId = :toProjectId, updatedAt = :time WHERE projectId = :fromProjectId")
    suspend fun moveAllToProject(fromProjectId: String, toProjectId: String?, time: Long)
}
