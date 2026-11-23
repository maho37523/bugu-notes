package com.dspro.android.data.notes

import androidx.room.withTransaction
import com.dspro.android.ai.ChaosDerived
import com.dspro.android.ai.contentDigest
import com.dspro.android.distill.NoteDistillTasks
import com.dspro.android.distill.GeneratedNoteText
import com.dspro.android.distill.UnifiedNotePayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.URI
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.UUID

internal const val SHARE_PENDING_TITLE = "正在解析分享…"
internal const val LEGACY_SHARE_PENDING_TITLE = "正在解析音画..."
internal const val TRASH_RETENTION_MS = 30L * 24 * 60 * 60 * 1000
internal const val NEEDS_FOREGROUND_EXTRACT = "NEEDS_FOREGROUND_EXTRACT"

/** Blocks wiping a non-empty note body unless the editor explicitly committed a user edit. */
internal fun shouldRejectBlankNoteOverwrite(existing: NoteEntity, incoming: String, userCommitted: Boolean): Boolean =
    existing.content.isNotBlank() && incoming.isBlank() && !userCommitted

internal fun chaosEntryTitle(content: String, mediaType: String, screenPreview: Boolean = false): String =
    content.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80) ?: when (mediaType) {
        "VIDEO" -> "视频"
        "AUDIO" -> "音频"
        "IMAGE" -> if (screenPreview) "侧边识屏" else "图片"
        else -> "随手记"
    }

data class FolderDeletionSummary(val noteCount: Int, val chatCount: Int, val childFolderCount: Int, val hiddenCount: Int)

class NotesRepository(private val database: NotesDatabase) {

    private val dao = database.notesDao()
    private val transcriptDao = database.transcriptDao()
    internal val distillTasks = NoteDistillTasks()
    private val trashLock = Mutex()
    private var mediaRoot: File? = null
    internal var cachedTranscriptLookup: (String) -> String? = { null }

    internal constructor(database: NotesDatabase, filesDir: File) : this(database) {
        mediaRoot = filesDir
    }

    val notes: Flow<List<NoteEntity>> = dao.observeNotes()
    internal val chaosEntries = dao.observeChaosEntries()

    internal fun observeChaosCards() = chaosEntries.map { rows ->
        rows.map { row ->
            repairLegacyBody(row).chaosCard()
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    internal suspend fun createChaosEntry(id: String, content: String, mediaType: String, uri: String?, previewPath: String? = null, titleOverride: String? = null) {
        val now = System.currentTimeMillis()
        dao.upsert(chaosCapture(id, content, mediaType, uri, previewPath, titleOverride, now))
    }

    internal suspend fun saveUnifiedDistill(
        expected: NoteEntity, payload: UnifiedNotePayload, hash: String, derivedJson: String,
    ): Boolean {
        var obsoleteCover: String? = null
        val saved = database.withTransaction {
            val row = dao.getNote(expected.id) ?: return@withTransaction false
            if (dao.saveMediaDistill(expected.id, expected.title, expected.content, payload.title, payload.content,
                    hash, payload.summary, ChaosDerived.withSourceUrl(derivedJson, payload.sourceUrl) ?: derivedJson, System.currentTimeMillis()) != 1) return@withTransaction false
            if (row.distilledCollagePath != payload.coverImagePath) {
                dao.setDistilledCover(expected.id, payload.coverImagePath)
                obsoleteCover = row.distilledCollagePath?.takeUnless {
                    dao.hasMediaReference(it, null) || database.attachmentDao().hasFileReference(it)
                }
            }
            true
        }
        obsoleteCover?.let { runCatching { deletePrivateMedia(it) } }
        return saved
    }

    internal suspend fun promoteChaosToFormal(id: String, projectId: String?) =
        promoteChaosToFormal(listOf(id), projectId, null)

    internal suspend fun promoteChaosToFormal(ids: Collection<String>, projectId: String?, folderId: String?) =
        distillTasks.stopAll(ids) {
            database.withTransaction {
                database.requireActiveMoveDestination(projectId, folderId)
                for (id in ids.distinct()) {
                    check(dao.promoteChaosToFormal(id, projectId, folderId) == 1) { "记录已移入笔记或不存在" }
                    val note = requireNotNull(dao.getNote(id))
                    database.chatDao().moveSessionsBoundToNote(id, note.projectId, note.folderId)
                    dao.resolveLinks(note.title, note.id, note.projectId)
                    refreshLinks(note)
                }
            }
        }

    val folders: Flow<List<FolderEntity>> = dao.observeFolders()
    val tags: Flow<List<TagEntity>> = dao.observeTags()
    val workspaceProjects: Flow<List<ProjectEntity>> = database.projectsDao().observeProjects()
    val noteTags: Flow<List<NoteTagCrossRef>> = dao.observeNoteTags()
    val archivedNotes: Flow<List<NoteEntity>> = dao.observeArchived()
    fun observeFolders(projectId: String?): Flow<List<FolderEntity>> = dao.observeFolders(projectId)
    suspend fun getProject(id: String): ProjectEntity? = database.projectsDao().getProject(id)
    suspend fun getFolder(id: String): FolderEntity? = dao.getFolder(id)

    fun observeLibraryNoteRows(projectId: String?) = dao.observeLibraryNoteRows(projectId)

    fun observeNote(id: String): Flow<NoteEntity?> = dao.observeNote(id).map { it?.let { repairLegacyBody(it) } }.distinctUntilChanged().flowOn(Dispatchers.Default)
    fun observeTranscriptMeta(noteId: String): Flow<NoteTranscriptMeta?> = transcriptDao.observeMeta(noteId)

    suspend fun getTranscript(noteId: String): NoteTranscriptEntity? = transcriptDao.getByNoteId(noteId)

    suspend fun loadPersistedTranscriptText(noteId: String): String? = getTranscript(noteId)?.rawText?.takeIf { it.isNotBlank() }

    internal suspend fun persistTranscriptCapture(capture: TranscriptCapture) = database.withTransaction {
        val existing = transcriptDao.getByNoteId(capture.noteId)
        transcriptDao.upsert(TranscriptPersistence.toEntity(capture, existing))
    }

    internal fun transcriptBackfillCapture(noteId: String, cachedText: String?): TranscriptCapture? =
        TranscriptCacheBackfill.capture(noteId, cachedText)

    suspend fun backfillTranscriptFromCache(noteId: String): Boolean {
        if (transcriptDao.getByNoteId(noteId) != null) return true
        val capture = transcriptBackfillCapture(noteId, cachedTranscriptLookup(noteId)) ?: return false
        persistTranscriptCapture(capture)
        return true
    }

    suspend fun applyTranscriptToBody(
        noteId: String,
        mode: TranscriptWriteMode,
        userCommitted: Boolean = true,
    ): NoteEntity? = database.withTransaction {
        val transcript = transcriptDao.getByNoteId(noteId)?.rawText ?: return@withTransaction null
        val note = dao.getNote(noteId)?.takeIf { it.deletedAt == null } ?: return@withTransaction null
        val merged = TranscriptWriteBackPolicy.merge(note.content, transcript, mode) ?: return@withTransaction null
        if (TranscriptWriteBackPolicy.shouldBlockReplace(note.content, transcript) && mode == TranscriptWriteMode.Replace) {
            return@withTransaction null
        }
        if (shouldRejectBlankNoteOverwrite(note, merged, userCommitted)) return@withTransaction note
        val updated = note.copy(content = merged, updatedAt = System.currentTimeMillis())
        dao.upsert(updated)
        refreshLinks(updated)
        updated
    }
    fun search(query: String): Flow<List<NoteEntity>> = dao.search(query)
    internal suspend fun searchActiveNotes(query: String) = dao.searchActiveNotes(query)
    fun searchWorkspace(projectId: String?, query: String): Flow<List<NoteEntity>> = dao.searchWorkspace(projectId, query)
    fun searchWorkspaceTag(projectId: String?, query: String, tagId: String, folderId: String?): Flow<List<NoteEntity>> = dao.searchWorkspaceTag(projectId, query, tagId, folderId)
    fun searchWorkspaceFolder(projectId: String?, query: String, folderId: String?): Flow<List<NoteEntity>> = dao.searchWorkspaceFolder(projectId, query, folderId)

    suspend fun importMarkdown(title: String, content: String, projectId: String?, folderId: String?): NoteEntity = database.withTransaction {
        requireScope(projectId, folderId, requireActiveFolder = true)
        val now = System.currentTimeMillis()
        val note = NoteEntity(UUID.randomUUID().toString(), title.trim().ifBlank { "无标题笔记" }, content,
            folderId, projectId, createdAt = now, updatedAt = now)
        dao.upsert(note)
        refreshLinks(note)
        note
    }
    fun observeRevisions(noteId: String): Flow<List<NoteRevisionEntity>> = dao.observeRevisions(noteId)
    fun observeBacklinks(noteId: String): Flow<List<NoteLinkEntity>> = dao.observeBacklinks(noteId)
    fun observeLinksFrom(noteId: String): Flow<List<NoteLinkEntity>> = dao.observeLinksFrom(noteId)

    internal val reminders = dao.observeReminders()
    internal suspend fun reminderRules() = dao.reminders()
    internal suspend fun reminder(id: String) = dao.reminder(id)

    internal suspend fun reminderNoteActive(noteId: String): Boolean {
        val note = dao.getNote(noteId) ?: return false
        if (note.deletedAt != null || note.archivedAt != null) return false
        note.projectId?.let { id ->
            val project = database.projectsDao().getProject(id) ?: return false
            if (project.archivedAt != null) return false
        }
        val seen = mutableSetOf<String>()
        var parent = note.folderId
        while (parent != null) {
            if (!seen.add(parent)) return false
            val folder = dao.getFolder(parent) ?: return false
            if (folder.archivedAt != null || folder.projectId != note.projectId) return false
            parent = folder.parentId
        }
        return true
    }

    internal suspend fun saveReminder(rule: NoteReminderEntity) = database.withTransaction {
        validateReminder(rule)
        require(!rule.enabled || reminderNoteActive(rule.noteId)) { "笔记已归档、删除或不可用" }
        val prior = dao.reminder(rule.id)
        require(prior == null || prior.noteId == rule.noteId)
        dao.saveReminder(rule)
    }

    internal suspend fun deleteReminder(id: String, noteId: String) = dao.deleteReminder(id, noteId)

    internal suspend fun disableReminderOccurrence(id: String, revision: String) =
        dao.disableReminderOccurrence(id, revision)

    suspend fun getNote(id: String): NoteEntity? = dao.getNote(id)?.let { repairLegacyBody(it) }

    private suspend fun repairLegacyBody(row: NoteEntity): NoteEntity {
        val fixed = recoveredChaosBody(row) ?: return row
        return if (dao.repairLegacyChaosBody(row.id, row.title, row.content, row.derivedJson, row.summary80,
                fixed.title, fixed.content, requireNotNull(fixed.contentHash), fixed.derivedJson) == 1) fixed
        else dao.getNote(row.id) ?: row
    }

    internal suspend fun recoverVideoBody(id: String, body: String) = database.withTransaction {
        val cleaned = GeneratedNoteText.cleanGeneratedBody(UnifiedNotePayload.withoutInferenceImages(body))
        if (cleaned.isNotBlank() && dao.recoverVideoBody(id, cleaned, contentDigest(cleaned)) == 1) {
            dao.getNote(id)?.let { refreshLinks(it) }
        }
    }

    internal suspend fun <T> workspaceTransaction(action: suspend () -> T): T =
        database.withTransaction { action() }

    internal suspend fun createWorkspaceNote(id: String, projectId: String?, folderId: String?, title: String, body: String): NoteEntity =
        database.withTransaction {
            database.requireActiveMoveDestination(projectId, folderId)
            val original = dao.getNote(id)
            if (original != null) {
                require(original.projectId == projectId && reminderNoteActive(id)) { "此前创建的笔记已不在当前活动工作区" }
                original
            } else fileReply(id, projectId, folderId, title, body).also {
                dao.resolveLinks(it.title, it.id, it.projectId)
            }
        }

    /** The same token cannot create a second note or append the same reply twice. */
    suspend fun fileReply(token: String, projectId: String?, folderId: String?, title: String, body: String,
                          expected: NoteEntity? = null, insertAt: Int? = null): NoteEntity = database.withTransaction {
        require(body.isNotBlank()) { "回答没有可保存的正文" }
        requireScope(projectId, folderId, requireActiveFolder = true)
        val now = System.currentTimeMillis()
        if (expected == null) {
            dao.getNote(token)?.let { return@withTransaction it }
            val note = NoteEntity(token, title.trim().ifBlank { "对话摘录" }, body, folderId, projectId, createdAt = now, updatedAt = now)
            dao.upsert(note)
            refreshLinks(note)
            return@withTransaction note
        }
        val current = requireNotNull(dao.getNote(expected.id)) { "目标笔记已不存在" }
        require(current.projectId == projectId && current.folderId == folderId && current.deletedAt == null && current.archivedAt == null) { "目标笔记已不可编辑" }
        val revisions = dao.revisions(current.id)
        if (revisions.any { it.id == token }) return@withTransaction current
        check(current == expected) { "目标笔记已变化，请重新预览" }
        val at = insertAt ?: current.content.length
        require(at in 0..current.content.length) { "原选区已变化" }
        val before = current.content.substring(0, at)
        val after = current.content.substring(at)
        val merged = listOf(before, body, after).filter { it.isNotEmpty() }.joinToString("\n\n")
        dao.insertRevision(NoteRevisionEntity(token, current.id, current.content, now, "加入对话回答前",
            name = "加入回答前", version = (dao.maxVersion(current.id) ?: 0) + 1, kind = "manual"))
        val updated = current.copy(content = merged, updatedAt = now)
        dao.upsert(updated)
        refreshLinks(updated)
        updated
    }

    suspend fun upsertNewNoteDraft(id: String, title: String, content: String, folderId: String?, projectId: String?, pinned: Boolean, titleEdited: Boolean, keepForCollaboration: Boolean = false): NoteEntity? = database.withTransaction {
        val existing = dao.getNote(id)
        if (existing?.isDeleted == true) return@withTransaction null
        val cleanTitle = title.trim()
        val retainedHistory = existing != null && (dao.revisions(id).isNotEmpty() || noteAttachments(id).first().isNotEmpty())
        if (content.isBlank() && !(titleEdited && cleanTitle.isNotBlank()) && !retainedHistory &&
            !keepForCollaboration && !database.chatDao().hasSessionsBoundToNote(id)) {
            dao.deleteRevisions(id)
            dao.deleteTagRefs(id)
            dao.clearLinksFrom(id)
            dao.clearLinkTarget(id)
            dao.deleteDraftNote(id)
            return@withTransaction null
        }
        requireScope(projectId, folderId, requireActiveFolder = true)
        val now = System.currentTimeMillis()
        val note = NoteEntity(id, cleanTitle.ifBlank { "无标题笔记" }, content,
            folderId, projectId, pinned,
            existing?.createdAt ?: now, now, existing?.deletedAt, existing?.archivedAt)
        dao.upsert(note)
        if (existing != null && (existing.folderId != folderId || existing.projectId != projectId)) {
            database.chatDao().moveSessionsBoundToNote(id, projectId, folderId)
        }
        dao.resolveLinks(note.title, note.id, note.projectId)
        refreshLinks(note)
        note
    }

    suspend fun createNote(
        folderId: String? = null,
        title: String = "无标题笔记",
        content: String = "",
        projectId: String? = null,
    ): NoteEntity = database.withTransaction {
        requireScope(projectId, folderId, requireActiveFolder = true)
        val now = System.currentTimeMillis()
        val note = NoteEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            content = content,
            folderId = folderId,
            projectId = projectId,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsert(note)
        dao.resolveLinks(note.title, note.id, note.projectId)
        refreshLinks(note)
        note
    }

    suspend fun updateNote(
        id: String,
        title: String,
        content: String,
        folderId: String?,
        pinned: Boolean,
        previousEditorText: Pair<String, String>? = null,
        userCommitted: Boolean = false,
    ): NoteEntity? = database.withTransaction {
        val existing = dao.getNote(id)?.takeIf { it.deletedAt == null } ?: return@withTransaction null
        if (shouldRejectBlankNoteOverwrite(existing, content, userCommitted)) return@withTransaction existing
        requireScope(existing.projectId, folderId, requireActiveFolder = folderId != existing.folderId)
        val note = existing.copy(
            title = if (title == previousEditorText?.first) existing.title else title.ifBlank { "无标题笔记" },
            content = if (content == previousEditorText?.second) existing.content else content,
            folderId = folderId,
            pinned = pinned,
        )
        if (note == existing) return@withTransaction existing
        val updated = note.copy(updatedAt = System.currentTimeMillis())
        dao.upsert(updated)
        if (folderId != existing.folderId) database.chatDao().moveSessionsBoundToNote(id, note.projectId, folderId)
        if (note.content != existing.content) refreshLinks(note)
        updated
    }

    suspend fun moveNoteToTrash(id: String) { moveNotesToTrash(listOf(id)) }

    /** Returns the exact deletion receipt, so an old Snackbar cannot undo a newer deletion. */
    internal suspend fun moveNotesToTrash(ids: Collection<String>, now: Long = System.currentTimeMillis()): Map<String, Long> =
        trashLock.withLock {
            distillTasks.stopAll(ids) {
                database.withTransaction {
                    buildMap {
                        for (id in ids.distinct()) {
                            val note = dao.getNote(id) ?: continue
                            if (note.isDeleted) continue
                            if (note.isChaosEntry) dao.cancelDistill(id, note.pendingCaptureTitle())
                            if (dao.softDelete(id, now) == 1) put(id, now)
                        }
                    }
                }
            }
        }

    suspend fun restoreNote(id: String) = restoreNotes(listOf(id))

    internal suspend fun restoreNotes(ids: Collection<String>, receipt: Map<String, Long>? = null) = trashLock.withLock {
        database.withTransaction { ids.distinct().forEach { dao.restore(it, receipt?.getValue(it)) } }
    }

    private suspend fun purgeNote(id: String, cutoff: Long = Long.MAX_VALUE) = distillTasks.stop(id) {
        withContext(Dispatchers.IO) {
            val paths = database.withTransaction {
                val note = dao.getNote(id)?.takeIf { it.isDeleted && (it.deletedAt ?: Long.MAX_VALUE) <= cutoff }
                    ?: return@withTransaction emptyList()
                val attachments = database.attachmentDao()
                val rows = attachments.observe("note", id).first()
                rows.forEach { attachments.delete(it.id) }
                removeNoteRows(id)
                val removedCounts = AttachmentReferenceIndex.countsInText(note.content)
                val remainingIdCounts = AttachmentReferenceIndex.noteAttachmentIdCounts(database).toMutableMap()
                removedCounts.forEach { (id, count) ->
                    remainingIdCounts[id] = (remainingIdCounts[id] ?: 0) - count
                }
                val candidates = (rows.map { it.localPath } + note.distilledCollagePath).filterNotNull()
                    .filter(String::isNotBlank).distinct()
                val referenced = if (candidates.any { path ->
                        mediaRoot?.let { File(path).toPath().startsWith(File(it, "attachments").toPath()) } == true
                    }) attachmentReferences(database).mapTo(HashSet()) { it.path } else emptySet()
                buildList {
                    rows.forEach { row ->
                        if ((remainingIdCounts[row.id] ?: 0) <= 0) {
                            val path = row.localPath
                            if (path.isNotBlank() && !attachments.hasFileReference(path)) add(path)
                        }
                    }
                    candidates.forEach { path ->
                        if (path !in referenced && !dao.hasMediaReference(path, null) &&
                            !attachments.hasFileReference(path)) add(path)
                    }
                    note.localMediaUri?.let { uri ->
                        if (!dao.hasMediaReference(null, uri) && uri.startsWith("file:")) {
                            runCatching { File(URI(uri)).path }.getOrNull()?.let(::add)
                        }
                    }
                }
            }
            paths.forEach(::deletePrivateMedia)
        }
    }

    suspend fun permanentlyDelete(id: String) = permanentlyDeleteNotes(listOf(id))

    internal suspend fun permanentlyDeleteNotes(ids: Collection<String>) = trashLock.withLock {
        ids.distinct().forEach { purgeNote(it) }
    }


    private fun deletePrivateMedia(path: String) {
        mediaRoot?.let { deleteOwnedNoteMedia(it, path) }
    }

    private suspend fun removeNoteRows(id: String) {
        val chats = database.chatDao()
        chats.sessionIdsBoundToNote(id).forEach { sessionId ->
            chats.clearMessages(sessionId)
            chats.clearDraft(sessionId)
            chats.deleteSession(sessionId)
        }
        dao.deleteNoteReminders(id)
        dao.deleteRevisions(id)
        dao.deleteTagRefs(id)
        dao.clearLinksFrom(id)
        dao.clearLinkTarget(id)
        transcriptDao.deleteByNoteId(id)
        dao.hardDelete(id)
    }

    fun observeTrash(): Flow<List<NoteEntity>> = dao.observeTrash()

    suspend fun moveToProject(id: String, projectId: String?) {
        database.withTransaction {
            requireProject(projectId)
            val note = dao.getNote(id) ?: return@withTransaction
            dao.moveToProject(id, projectId, null, System.currentTimeMillis())
            database.chatDao().moveSessionsBoundToNote(id, projectId, null)
        }
    }

    suspend fun saveVersion(noteId: String, content: String, name: String, kind: String = "manual"): NoteRevisionEntity = database.withTransaction {
        check(dao.getNote(noteId)?.let { it.deletedAt == null } == true) { "笔记不存在或已删除" }
        val next = (dao.maxVersion(noteId) ?: 0) + 1
        val revision = NoteRevisionEntity(
            id = UUID.randomUUID().toString(),
            noteId = noteId,
            content = content,
            createdAt = System.currentTimeMillis(),
            reason = if (kind == "manual") "手动保存" else "自动检查点",
            name = name,
            version = next,
            kind = kind,
        )
        dao.insertRevision(revision)
        revision
    }

    suspend fun renameVersion(noteId: String, revisionId: String, name: String) {
        require(name.trim().isNotEmpty()) { "版本名称不能为空" }
        check(dao.renameManualRevision(noteId, revisionId, name.trim().take(200)) == 1) { "版本不存在" }
    }

    suspend fun revisions(noteId: String): List<NoteRevisionEntity> = dao.revisions(noteId)

    fun noteAttachments(noteId: String): Flow<List<AttachmentEntity>> = database.attachmentDao().observe("note", noteId)
    suspend fun addNoteAttachment(attachment: AttachmentEntity) {
        require(attachment.ownerType == "note")
        require(attachment.localPath.isNotBlank() && java.io.File(attachment.localPath).isFile) { "附件副本不存在" }
        database.withTransaction {
            database.attachmentDao().upsert(attachment)
            prepareAttachmentAdmission(database, listOf(attachment))
            if (dao.getNote(attachment.ownerId) == null) AttachmentTransfers.reserve(database, attachment)
        }
    }

    internal suspend fun attachmentImportAllowance(): Long = database.withTransaction {
        val current = prepareAttachmentAdmission(database)
        require(current.files.size < BackupZipCodec.MAX_ENTRIES) { "附件文件数量已达 10,000 个" }
        minOf(BackupZipCodec.MAX_ENTRY_BYTES.toLong(), BackupZipCodec.MAX_ATTACHMENT_BYTES - current.files.values.sumOf { it.length() })
    }

    /** Only used for an import that never inserted its reference into the document. */
    internal suspend fun discardPendingNoteAttachment(attachment: AttachmentEntity): Boolean = database.withTransaction {
        val attachments = database.attachmentDao()
        attachments.delete(attachment.id)
        AttachmentTransfers.release(database, attachment.id)
        !attachments.hasFileReference(attachment.localPath)
    }

    suspend fun pruneNoteAttachmentsNotInContent(noteId: String, content: String) = database.withTransaction {
        val referenced = AttachmentReferenceIndex.countsInText(content).keys
        val attachments = database.attachmentDao()
        noteAttachments(noteId).first().forEach { row ->
            if (row.id !in referenced) {
                attachments.delete(row.id)
                AttachmentTransfers.release(database, row.id)
            }
        }
    }

    /** Copy references as well as all history. Shared immutable files are retained, never moved. */
    suspend fun copyNote(id: String): NoteEntity = database.withTransaction {
        val original = requireNotNull(dao.getNote(id)) { "笔记不存在" }
        val now = System.currentTimeMillis()
        val newId = UUID.randomUUID().toString()
        val attachments = noteAttachments(id).first()
        val mapping = attachments.associate { it.id to UUID.randomUUID().toString() }
        fun rewrite(text: String): String = NoteAttachmentMarkdown.rewrite(text) { reference ->
            mapping[reference.id]?.let {
                reference.markdown("attachment:$it", reference.widthPercent, reference.alignment)
            }
        }
        val copied = original.copy(id = newId, title = original.title + "（副本）", content = rewrite(original.content), createdAt = now, updatedAt = now, deletedAt = null, isDeleted = false)
        dao.upsert(copied)
        attachments.forEach { database.attachmentDao().upsert(it.copy(id = mapping.getValue(it.id), ownerId = newId)) }
        dao.revisions(id).forEach { dao.insertRevision(it.copy(id = UUID.randomUUID().toString(), noteId = newId, content = rewrite(it.content))) }
        dao.tagRefs(id).forEach { dao.insertTagRef(newId, it.tagId) }
        refreshLinks(copied)
        copied
    }

    suspend fun cleanupTrash(days: Int = 30, now: Long = System.currentTimeMillis()) = trashLock.withLock {
        val cutoff = now - days * (TRASH_RETENTION_MS / 30)
        dao.trashBefore(cutoff).forEach { purgeNote(it.id, cutoff) }
    }

    suspend fun setTags(noteId: String, tagIds: List<String>) {
        database.withTransaction {
            if (dao.getNote(noteId) == null) return@withTransaction
            dao.clearTags(noteId)
            tagIds.forEach { dao.insertTagRef(noteId, it) }
        }
    }

    suspend fun setFolderArchived(id: String, archived: Boolean) = database.withTransaction {
        requireNotNull(dao.getFolder(id)) { "文件夹不存在" }
        dao.archiveFolder(id, if (archived) System.currentTimeMillis() else null)
    }

    suspend fun setTagArchived(id: String, archived: Boolean) =
        dao.archiveTag(id, if (archived) System.currentTimeMillis() else null)

    suspend fun deleteFolder(id: String) {
        database.withTransaction {
            val folder = requireNotNull(dao.getFolder(id)) { "文件夹不存在" }
            folder.projectId?.let { projectId ->
                val project = database.projectsDao().getProject(projectId)
                var linked = project?.knowledgeFolderId?.let { dao.getFolder(it) }
                val seen = mutableSetOf<String>()
                while (linked != null && seen.add(linked.id)) {
                    if (linked.id == id) {
                        database.projectsDao().upsert(requireNotNull(project).copy(knowledgeFolderId = null, knowledgeExcludedIdsJson = "[]"))
                        break
                    }
                    linked = linked.parentId?.let { dao.getFolder(it) }
                }
            }
            dao.moveNotesFolder(id, folder.parentId)
            database.chatDao().moveSessionFolder(id, folder.parentId)
            database.chatDao().moveTemporaryDraftFolder(id, folder.parentId)
            dao.promoteFolders(id, folder.parentId)
            dao.deleteFolder(id)
        }
    }

    suspend fun folderDeletionSummary(id: String): FolderDeletionSummary {
        requireNotNull(dao.getFolder(id)) { "文件夹不存在" }
        val chatDao = database.chatDao()
        return FolderDeletionSummary(
            noteCount = dao.countNotesInFolder(id),
            chatCount = chatDao.countAllSessionsInFolder(id),
            childFolderCount = dao.countChildFolders(id),
            hiddenCount = dao.countHiddenNotesInFolder(id) + chatDao.countHiddenSessionsInFolder(id),
        )
    }

    suspend fun renameFolder(id: String, name: String) {
        requireNotNull(dao.getFolder(id)) { "文件夹不存在" }
        dao.renameFolder(id, name.trim().ifBlank { "新文件夹" })
    }
    suspend fun validateMoveDestination(projectId: String?, folderId: String?) = database.withTransaction {
        database.requireActiveMoveDestination(projectId, folderId)
    }

    suspend fun moveToFolder(id: String, folderId: String?) = database.withTransaction {
        val note = requireNotNull(dao.getNote(id)) { "笔记不存在" }
        require(note.deletedAt == null && note.archivedAt == null) { "笔记已归档或删除" }
        database.requireActiveMoveDestination(note.projectId, folderId)
        dao.moveToFolder(id, folderId, System.currentTimeMillis())
        database.chatDao().moveSessionsBoundToNote(id, note.projectId, folderId)
    }

    internal suspend fun moveNotesToFolder(ids: Collection<String>, folderId: String?) = database.withTransaction {
        ids.distinct().forEach { moveToFolder(it, folderId) }
    }

    suspend fun moveFolder(id: String, parentId: String?) = database.withTransaction {
        val folder = requireNotNull(dao.getFolder(id)) { "文件夹不存在" }
        require(!isEffectivelyArchived(folder.id)) { "文件夹已归档" }
        database.requireActiveMoveDestination(folder.projectId, parentId, excludedFolderId = id)
        dao.setFolderParent(id, parentId)
    }
    fun observeArchived(): Flow<List<NoteEntity>> = dao.observeArchived()
    suspend fun archive(id: String) = database.withTransaction {
        dao.disableNoteReminders(id)
        val now = System.currentTimeMillis()
        dao.setArchived(id, now, now)
    }
    suspend fun unarchive(id: String) = dao.setArchived(id, null, System.currentTimeMillis())

    suspend fun deleteTag(id: String) {
        database.withTransaction {
            dao.clearTagFromNotes(id)
            dao.deleteTag(id)
        }
    }

    suspend fun createFolder(name: String, projectId: String? = null, parentId: String? = null): FolderEntity = database.withTransaction {
        requireScope(projectId, parentId, requireActiveFolder = true)
        val folder = FolderEntity(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "新文件夹" },
            sort = (System.currentTimeMillis() % 100000).toInt(),
            projectId = projectId,
            parentId = parentId,
        )
        dao.upsertFolder(folder)
        folder
    }

    suspend fun createTag(name: String): TagEntity {
        val tag = TagEntity(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "新标签" },
            color = (0..5).random(),
        )
        dao.upsertTag(tag)
        return tag
    }

    suspend fun addRevision(noteId: String, content: String, reason: String) {
        dao.insertRevision(
            NoteRevisionEntity(
                id = UUID.randomUUID().toString(),
                noteId = noteId,
                content = content,
                createdAt = System.currentTimeMillis(),
                reason = reason,
            )
        )
    }

    suspend fun findInProject(title: String, projectId: String?): NoteEntity? =
        dao.findInProject(title.trim(), projectId)

    suspend fun findOrCreateByTitle(title: String, projectId: String? = null): NoteEntity {
        val clean = title.trim()
        findInProject(clean, projectId)?.let { return it }
        return createNote(title = clean, content = "# $clean\n\n", projectId = projectId)
    }

    suspend fun backlinks(noteId: String): List<NoteLinkEntity> = dao.backlinks(noteId)

    suspend fun tagIds(noteId: String): List<String> = dao.tagRefs(noteId).map { it.tagId }

    suspend fun backlinkNotes(noteId: String): List<NoteEntity> =
        dao.backlinks(noteId).mapNotNull { dao.getNote(it.fromNoteId) }

    private suspend fun requireProject(projectId: String?) {
        require(projectId == null || database.projectsDao().getProject(projectId) != null) { "项目不存在，请重新选择" }
    }

    private suspend fun requireScope(projectId: String?, folderId: String?, requireActiveFolder: Boolean) {
        requireProject(projectId)
        val folder = folderId?.let { requireNotNull(dao.getFolder(it)) { "文件夹不存在，请重新选择" } }
        require(folder == null || folder.projectId == projectId) { "文件夹不属于当前项目，请重新选择" }
        require(!requireActiveFolder || folder == null || !isEffectivelyArchived(folder.id)) { "文件夹已归档，请选择其他位置" }
    }

    private suspend fun isEffectivelyArchived(folderId: String): Boolean {
        var cursor = dao.getFolder(folderId)
        val visited = mutableSetOf<String>()
        while (cursor != null) {
            require(visited.add(cursor.id)) { "文件夹树存在循环" }
            if (cursor.archivedAt != null) return true
            cursor = cursor.parentId?.let { dao.getFolder(it) }
        }
        return false
    }

    private suspend fun refreshLinks(note: NoteEntity) {
        dao.clearLinksFrom(note.id)
        if (note.isChaosEntry) return
        extractWikiLinks(note.content).distinct().forEach { title ->
            val target = dao.findInProject(title, note.projectId)
            dao.insertLink(
                NoteLinkEntity(
                    fromNoteId = note.id,
                    toTitle = title,
                    toNoteId = target?.id,
                )
            )
        }
    }

    private fun extractWikiLinks(content: String): List<String> =
        Regex("\\[\\[([^\\]]+)]](?!\\()").findAll(content).map { it.groupValues[1].trim() }.toList()
}


internal suspend fun NotesDatabase.requireActiveMoveDestination(projectId: String?, folderId: String?, excludedFolderId: String? = null) {
    if (projectId != null) {
        val project = requireNotNull(projectsDao().getProject(projectId)) { "项目不存在，请重新选择" }
        require(project.archivedAt == null) { "项目已归档，请重新选择" }
    }
    val visited = mutableSetOf<String>()
    var next = folderId
    while (next != null) {
        require(next != excludedFolderId) { "不能移动到自身或自己的子文件夹" }
        require(visited.add(next)) { "文件夹树存在循环" }
        val row = requireNotNull(notesDao().getFolder(next)) { "目标文件夹不存在，请重新选择" }
        require(row.projectId == projectId) { "文件夹不属于当前项目，请重新选择" }
        require(row.archivedAt == null) { "文件夹已归档，请选择其他位置" }
        next = row.parentId
    }
}


internal fun deleteOwnedNoteMedia(root: File, path: String) {
    val file = File(path).canonicalFile
    val allowed = listOf("attachments", "collages", "chaos-media").any {
        file.toPath().startsWith(File(root, it).canonicalFile.toPath())
    }
    if (allowed && file.isFile) check(file.delete() || !file.exists()) { "本地媒体清理失败" }
}
