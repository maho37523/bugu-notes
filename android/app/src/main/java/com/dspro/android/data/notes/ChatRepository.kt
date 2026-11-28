package com.dspro.android.data.notes

import androidx.room.withTransaction
import com.dspro.android.data.ChatMessage
import com.dspro.android.data.MsgStatus
import com.dspro.android.data.Role
import com.dspro.android.data.Session
import com.dspro.android.data.Source
import com.dspro.android.data.NEW_INSPIRATION_TITLE
import com.dspro.android.data.sanitizeAgentText
import com.dspro.android.data.timestampTitle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

data class DraftAttachment(val id: String, val name: String, val mime: String, val localPath: String, val size: Long, val textContent: String? = null)
data class ChatDraft(val sessionId: Long, val text: String = "", val quoteMessageId: Long? = null, val quoteText: String? = null, val selectedNoteIds: List<String> = emptyList(), val pendingAttachments: List<DraftAttachment> = emptyList(), val folderId: String? = null)

internal fun ChatDraft.hasUnsentContent() = text.isNotBlank() || !quoteText.isNullOrBlank() || quoteMessageId != null || selectedNoteIds.isNotEmpty() || pendingAttachments.isNotEmpty()

/** Titles are fixed when created. Locale/zone changes never rewrite stored titles. */
fun conversationTimeTitle(time: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
        .format(java.time.Instant.ofEpochMilli(time).atZone(zone))

class ChatRepository(private val database: NotesDatabase) {
    private val dao = database.chatDao()

    val activeSessions: Flow<List<Session>> = dao.observeSessions().map { list -> list.map(::toDomain) }
    val archivedSessions: Flow<List<Session>> = dao.observeArchived().map { list -> list.map(::toDomain) }
    val trashedSessions: Flow<List<Session>> = dao.observeTrash().map { list -> list.map(::toDomain) }

    fun messages(sessionId: Long): Flow<List<ChatMessage>> =
        dao.observeMessages(sessionId).map { list -> list.map(::toDomain) }

    fun searchStandaloneSessions(projectId: String?, query: String, folderId: String? = null) = dao.searchSessions(projectId, query, folderId)
    fun searchStandaloneMessages(projectId: String?, query: String, folderId: String? = null) = dao.searchMessages(projectId, query, folderId)

    fun observeDraft(sessionId: Long): Flow<ChatDraft?> = dao.observeDraft(sessionId).map { it?.toDomainDraft() }
    suspend fun getDraft(sessionId: Long): ChatDraft? = dao.getDraft(sessionId)?.toDomainDraft()
    suspend fun saveDraft(draft: ChatDraft) {
        database.withTransaction {
            val session = requireNotNull(dao.getSession(draft.sessionId)) { "对话已不存在，草稿未保存" }
            check(session.archivedAt == null && session.deletedAt == null) { "对话已归档或删除，草稿未保存" }
            val previous = getDraft(draft.sessionId)?.pendingAttachments.orEmpty()
            dao.upsertDraft(ChatDraftEntity(draft.sessionId, draft.text, draft.quoteMessageId, draft.quoteText,
                JSONArray(draft.selectedNoteIds.distinct()).toString(), encodeAttachments(draft.pendingAttachments), System.currentTimeMillis()))
            validateNewAttachments(previous, draft.pendingAttachments)
        }
    }
    private fun validateNewAttachments(previous: List<DraftAttachment>, incoming: List<DraftAttachment>) {
        // Existing legacy attachments remain editable/removable even if already over budget.
        // New or changed attachments must leave the entire projected backup valid.
        val added = incoming.filter { it !in previous }
        added.forEach { item ->
            val file = java.io.File(item.localPath)
            require(item.localPath.isNotBlank() && file.isFile && file.length() <= BackupZipCodec.MAX_ENTRY_BYTES) {
                "附件副本不存在或超过 25 MiB，草稿未保存"
            }
        }
        if (added.isNotEmpty()) prepareAttachmentAdmission(database)
    }

    suspend fun clearDraft(sessionId: Long) = dao.clearDraft(sessionId)

    private fun scope(projectId: String?) = projectId?.let { "project:$it" } ?: "global"
    suspend fun getTemporaryDraft(projectId: String?): ChatDraft? = (dao.getTemporaryDraft(scope(projectId))
        ?: if (projectId == null) dao.getOrphanTemporaryDraft() else null)?.let {
        ChatDraft(0L, it.text, it.quoteMessageId, it.quoteText, decodeStrings(it.selectedNoteIdsJson), decodeAttachments(it.pendingAttachmentsJson), it.folderId)
    }
    suspend fun saveTemporaryDraft(projectId: String?, draft: ChatDraft) {
        database.withTransaction {
            val previous = getTemporaryDraft(projectId)?.pendingAttachments.orEmpty()
            val globalScope = scope(projectId)
            requireScope(projectId, draft.folderId, requireActiveFolder = draft.folderId != null)
            if (projectId == null && dao.getTemporaryDraft(globalScope) == null) {
                val orphan = dao.getOrphanTemporaryDraft()
                if (orphan != null) {
                    require(orphan.text.isBlank() && orphan.quoteText.isNullOrBlank() &&
                        decodeStrings(orphan.selectedNoteIdsJson).isEmpty() && decodeAttachments(orphan.pendingAttachmentsJson).isEmpty()) {
                        "存在未处理的项目草稿，不能覆盖全局草稿"
                    }
                    dao.clearTemporaryDraft(orphan.projectScope)
                }
            }
            dao.upsertTemporaryDraft(TemporaryChatDraftEntity(globalScope, projectId, draft.folderId, draft.text,
                draft.quoteMessageId, draft.quoteText, JSONArray(draft.selectedNoteIds.distinct()).toString(), encodeAttachments(draft.pendingAttachments), System.currentTimeMillis()))
            validateNewAttachments(previous, draft.pendingAttachments)
        }
    }
    suspend fun clearTemporaryDraft(projectId: String?) = database.withTransaction {
        val key = scope(projectId)
        if (dao.getTemporaryDraft(key) != null) dao.clearTemporaryDraft(key)
        else if (projectId == null) dao.getOrphanTemporaryDraft()?.let { dao.clearTemporaryDraft(it.projectScope) }
    }

    suspend fun startAnotherDraft(projectId: String?, folderId: String?, previous: ChatDraft?, oldTitle: String,
                                  oldSettings: String?): Session? = database.withTransaction {
        requireScope(projectId, folderId, requireActiveFolder = true)
        require(projectId == null || database.projectsDao().getProject(projectId)?.archivedAt == null) { "目标项目已归档" }
        val current = getTemporaryDraft(projectId)
        check(previous == current) { "原草稿已变化，请重新确认" }
        val preserved = if (current?.hasUnsentContent() == true) {
            val session = createSession(projectId, oldTitle, current.folderId)
            if (!oldSettings.isNullOrBlank()) saveGenerationSettings(session.id, oldSettings)
            // This moves existing references; it cannot increase the number or size of reachable files.
            dao.upsertDraft(ChatDraftEntity(session.id, current.text, current.quoteMessageId, current.quoteText,
                JSONArray(current.selectedNoteIds).toString(), encodeAttachments(current.pendingAttachments), System.currentTimeMillis()))
            session
        } else null
        clearTemporaryDraft(projectId)
        saveTemporaryDraft(projectId, ChatDraft(0L, folderId = folderId))
        preserved
    }

    suspend fun commitTemporaryChat(projectId: String?, folderId: String?, title: String, messages: List<ChatMessage>, settings: String? = null): Session = database.withTransaction {
        require(messages.isNotEmpty()) { "Cannot commit an empty conversation" }
        requireScope(projectId, folderId, requireActiveFolder = folderId != null)
        val now = System.currentTimeMillis()
        var id = now * 1000 + (0..999).random()
        while (dao.getSession(id) != null) id++
        val cleanTitle = title.trim().ifBlank { "新会话" }.take(80)
        dao.upsertSession(ChatSessionEntity(id, projectId, cleanTitle, now, now, folderId = folderId, generationSettings = settings))
        messages.forEachIndexed { index, message -> dao.insertMessage(toEntity(message, id, now + index)) }
        clearTemporaryDraft(projectId)
        Session(id, cleanTitle, "刚刚", messages, projectId, folderId = folderId, updatedAt = now, generationSettings = settings)
    }

    suspend fun getLatestSessionByBoundNoteId(noteId: String): Session? =
        dao.getLatestSessionByBoundNoteId(noteId)?.let { toDomain(it) }

    suspend fun getOrCreateNoteCollaborationSession(
        noteId: String?, projectId: String?, folderId: String?, noteTitle: String,
    ): Session = database.withTransaction {
        val note = requireCollaborationNote(requireNotNull(noteId) { "请先保存笔记" }, projectId, folderId)
        getLatestSessionByBoundNoteId(note.id) ?: createBoundSession(note, noteTitle)
    }

    suspend fun commitEditorChat(
        note: NoteEntity, isNewDraft: Boolean, expectedSessionId: Long, messages: List<ChatMessage>,
    ): Session = database.withTransaction {
        require(messages.isNotEmpty()) { "Cannot commit an empty conversation" }
        if (isNewDraft && database.notesDao().getNote(note.id) == null) {
            NotesRepository(database).upsertNewNoteDraft(
                note.id, note.title, note.content, note.folderId, note.projectId, note.pinned,
                titleEdited = false, keepForCollaboration = true,
            )
        }
        val latest = getLatestSessionByBoundNoteId(note.id)
        check((latest?.id ?: 0L) == expectedSessionId) { "协作话题已变化，请重新打开抽屉" }
        val session = getOrCreateNoteCollaborationSession(note.id, note.projectId, note.folderId, note.title)
        appendGeneration(session.id, messages)
        session
    }

    suspend fun resetNoteCollaboration(noteId: String, expectedSessionId: Long): Session = database.withTransaction {
        val stored = requireNotNull(database.notesDao().getNote(noteId)) { "笔记已不存在" }
        val note = requireCollaborationNote(noteId, stored.projectId, stored.folderId)
        check(dao.getLatestSessionByBoundNoteId(noteId)?.id == expectedSessionId) { "协作话题已变化，请重新打开抽屉" }
        dao.trash(expectedSessionId, System.currentTimeMillis())
        createBoundSession(note, note.title)
    }

    private suspend fun requireCollaborationNote(noteId: String, projectId: String?, folderId: String?): NoteEntity {
        val note = requireNotNull(database.notesDao().getNote(noteId)) { "笔记已不存在" }
        require(note.projectId == projectId && note.folderId == folderId && note.deletedAt == null && note.archivedAt == null) {
            "笔记位置已变化或不可编辑"
        }
        requireScope(projectId, folderId, requireActiveFolder = true)
        return note
    }

    private suspend fun createBoundSession(note: NoteEntity, title: String): Session {
        val session = createSession(note.projectId, noteCollaborationTitle(title), note.folderId)
        dao.bindSessionToNote(session.id, note.id)
        return session.copy(boundNoteId = note.id)
    }

    private fun decodeStrings(json: String): List<String> = runCatching { JSONArray(json).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
    private fun ChatDraftEntity.toDomainDraft(): ChatDraft = ChatDraft(sessionId, text, quoteMessageId, quoteText,
        decodeStrings(selectedNoteIdsJson),
        decodeAttachments(pendingAttachmentsJson))
    private fun encodeAttachments(items: List<DraftAttachment>) = JSONArray().apply {
        items.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("mime", it.mime).put("localPath", it.localPath).put("size", it.size).put("textContent", it.textContent)) }
    }.toString()
    private fun decodeAttachments(json: String): List<DraftAttachment> = runCatching {
        val array = JSONArray(json)
        (0 until array.length()).map { i -> array.getJSONObject(i).let { DraftAttachment(it.optString("id"), it.optString("name"), it.optString("mime"), it.optString("localPath"), it.optLong("size"), if (it.isNull("textContent")) null else it.optString("textContent")) } }
    }.getOrDefault(emptyList())

    suspend fun loadSessions(includeArchived: Boolean = true): List<Session> {
        val sessions = dao.allSessions()
        return sessions.map { entity ->
            toDomain(entity, dao.messages(entity.id).map(::toDomain))
        }
    }

    suspend fun loadMessages(sessionId: Long): List<ChatMessage> =
        dao.messages(sessionId).map(::toDomain)

    suspend fun findSession(sessionId: Long): Session? = dao.getSession(sessionId)?.let { toDomain(it) }

    suspend fun hasMessage(sessionId: Long, messageId: Long): Boolean = dao.message(sessionId, messageId) != null

    /** A note is selected by ID, just as in the chat picker. Selecting it sends no message. */
    suspend fun addDiscussionNote(
        projectId: String?, noteId: String, targetId: Long?, expectedDraft: ChatDraft?, excerpt: String?,
        replaceExcerpt: Boolean,
    ): Session = database.withTransaction {
        val note = requireNotNull(database.notesDao().getNote(noteId)) { "原笔记已不存在" }
        require(note.projectId == projectId && note.archivedAt == null && note.deletedAt == null) { "原笔记已无法引用" }
        val target = if (targetId == null) createSession(projectId, "讨论 · ${note.title}".take(80), note.folderId)
            else requireNotNull(findSession(targetId)?.takeIf { it.projectId == projectId && !it.archived && !it.deleted && it.boundNoteId == null }) { "目标对话已不可用" }
        val existing = getDraft(target.id)
        val draft = existing ?: ChatDraft(target.id)
        val updated = if (excerpt == null) {
            val selected = (draft.selectedNoteIds + note.id).distinct()
            require(selected.size <= ContextSnapshotService.MAX_NOTES) { "目标草稿已引用 8 篇笔记" }
            draft.copy(selectedNoteIds = selected)
        } else {
            require(draft.quoteText.isNullOrBlank() || replaceExcerpt && existing == expectedDraft) { "已有引用片段已变化，请重新确认" }
            draft.copy(quoteMessageId = null, quoteText = contextPrefix(excerpt, 4000))
        }
        saveDraft(updated)
        target
    }

    suspend fun saveSession(session: Session) {
        database.withTransaction {
            val existing = dao.getSession(session.id) ?: return@withTransaction
            val now = System.currentTimeMillis()
            dao.upsertSession(existing.copy(updatedAt = now))
            dao.clearMessages(session.id)
            session.messages.forEachIndexed { index, message ->
                dao.upsertMessage(toEntity(message, session.id, now + index))
            }
        }
    }

    suspend fun saveGenerationSettings(sessionId: Long, settings: String?) {
        check(dao.saveGenerationSettings(sessionId, settings) == 1) { "对话已不可用" }
    }

    suspend fun interruptOrphanedGenerations() = dao.interruptOrphanedGenerations()

    suspend fun appendGeneration(sessionId: Long, newMessages: List<ChatMessage>, clearDraftOnCommit: Boolean = false) = database.withTransaction {
        val session = requireNotNull(dao.getSession(sessionId)) { "对话已不存在" }
        check(session.archivedAt == null && session.deletedAt == null) { "对话已归档或删除" }
        val now = System.currentTimeMillis()
        newMessages.forEachIndexed { index, message ->
            dao.insertMessage(toEntity(message, sessionId, now + index))
        }
        dao.touchSession(sessionId, now)
        if (clearDraftOnCommit) dao.clearDraft(sessionId)
    }

    suspend fun writeGeneration(sessionId: Long, attemptId: String, message: ChatMessage): Boolean = database.withTransaction {
        val session = dao.getSession(sessionId) ?: return@withTransaction false
        if (session.deletedAt != null || session.archivedAt != null) return@withTransaction false
        val current = dao.message(sessionId, message.id) ?: return@withTransaction false
        if (current.attemptId != attemptId || current.status !in setOf("thinking", "streaming")) return@withTransaction false
        dao.upsertMessage(toEntity(message.copy(contextSnapshot = message.contextSnapshot ?: current.contextSnapshot), sessionId, current.createdAt))
        true
    }

    internal suspend fun requireWorkspaceGeneration(sessionId: Long, projectId: String?, messageId: Long, attemptId: String) {
        val session = dao.getSession(sessionId)
        if (projectId != null && database.projectsDao().getProject(projectId)?.let { it.archivedAt == null } != true) {
            throw kotlinx.coroutines.CancellationException("Workspace project no longer active")
        }
        val message = dao.message(sessionId, messageId)
        if (session == null || session.projectId != projectId || session.boundNoteId != null ||
            session.archivedAt != null || session.deletedAt != null ||
            message?.attemptId != attemptId || message.status !in setOf("thinking", "streaming")) {
            throw kotlinx.coroutines.CancellationException("Workspace attempt lost ownership")
        }
    }

    internal suspend fun recordWorkspaceAction(sessionId: Long, attemptId: String, messageId: Long, action: WorkspaceAction) {
        val saved = requireNotNull(dao.message(sessionId, messageId))
        if (saved.attemptId != attemptId || saved.status !in setOf("thinking", "streaming")) {
            throw kotlinx.coroutines.CancellationException("Workspace attempt lost ownership")
        }
        val actions = (WorkspaceActionTrace.decode(saved.contextSnapshot) + action).distinct()
        dao.upsertMessage(saved.copy(contextSnapshot = WorkspaceActionTrace.encode(actions)))
    }

    suspend fun renameSession(sessionId: Long, title: String): Boolean {
        val clean = title.trim().take(80)
        if (clean.isBlank()) return false
        return dao.renameSession(sessionId, clean, System.currentTimeMillis()) > 0
    }

    suspend fun setAutomaticTitle(sessionId: Long, title: String): Boolean {
        val clean = title.trim().take(80)
        if (clean.isBlank()) return false
        return dao.setAutoTitle(sessionId, clean, System.currentTimeMillis()) > 0
    }

    internal suspend fun inspirationTitleInput(sessionId: Long, replyId: Long): Pair<String, String>? {
        val session = dao.getSession(sessionId) ?: return null
        if (session.titleManuallySet || session.boundNoteId != null || session.archivedAt != null || session.deletedAt != null ||
            session.title != NEW_INSPIRATION_TITLE && !timestampTitle.matches(session.title)) return null
        val thread = dao.messages(sessionId)
        val firstAnswer = thread.firstOrNull { it.role == "assistant" && it.status == "done" && sanitizeAgentText(it.text).isNotBlank() }
        if (firstAnswer?.id != replyId) return null
        val question = thread.firstOrNull { it.role == "user" && it.text.isNotBlank() }?.text ?: return null
        return session.title to question
    }

    internal suspend fun replaceInspirationTitle(sessionId: Long, previous: String, title: String) =
        dao.replaceAutomaticTitle(sessionId, previous, title)

    suspend fun createSession(projectId: String?, title: String? = null, folderId: String? = null): Session = database.withTransaction {
        requireScope(projectId, folderId, requireActiveFolder = folderId != null)
        val now = System.currentTimeMillis()
        var id = now * 1000 + (0..999).random()
        while (dao.getSession(id) != null) id++
        val fixedTitle = title ?: conversationTimeTitle(now)
        val targetFolder = folderId
        val session = Session(
            id = id,
            title = fixedTitle,
            updated = "刚刚",
            messages = emptyList(),
            projectId = projectId,
            folderId = targetFolder,
        )
        dao.upsertSession(
            ChatSessionEntity(
                id = id,
                projectId = projectId,
                title = fixedTitle,
                createdAt = now,
                updatedAt = now,
                folderId = targetFolder,
            )
        )
        session
    }

    suspend fun archive(sessionId: Long) {
        dao.archive(sessionId, System.currentTimeMillis())
    }

    suspend fun unarchive(sessionId: Long) {
        dao.unarchive(sessionId, System.currentTimeMillis())
    }

    suspend fun trash(ids: Collection<Long>) { val now = System.currentTimeMillis(); database.withTransaction { ids.distinct().forEach { dao.trash(it, now) } } }
    suspend fun restore(id: Long) = dao.restore(id, System.currentTimeMillis())
    suspend fun permanentlyDelete(ids: Collection<Long>) = database.withTransaction { ids.distinct().forEach { dao.clearMessages(it); dao.clearDraft(it); dao.deleteSession(it) } }
    suspend fun moveToFolder(id: Long, folderId: String?) = database.withTransaction {
        val session = requireNotNull(dao.getSession(id)) { "对话不存在" }
        require(session.deletedAt == null && session.archivedAt == null) { "对话已归档或删除" }
        database.requireActiveMoveDestination(session.projectId, folderId)
        dao.moveToFolder(id, folderId, System.currentTimeMillis())
    }
    fun observeTrash(): Flow<List<Session>> = dao.observeTrash().map { rows -> rows.map(::toDomain) }
    fun observeArchived(): Flow<List<Session>> = dao.observeArchived().map { rows -> rows.map(::toDomain) }

    suspend fun archiveAll(projectId: String?) {
        dao.archiveAllInProject(projectId, System.currentTimeMillis())
    }

    suspend fun move(id: Long, projectId: String?) = database.withTransaction {
        requireScope(projectId, null, requireActiveFolder = false)
        dao.moveSession(id, projectId, null, System.currentTimeMillis())
    }

    suspend fun delete(sessionIds: Collection<Long>, createReplacement: Boolean, replacementProjectId: String?): Session? =
        database.withTransaction {
            sessionIds.forEach { id ->
                dao.clearMessages(id)
                dao.clearDraft(id)
                dao.deleteSession(id)
            }
            if (createReplacement) createSession(replacementProjectId) else null
        }

    private suspend fun requireScope(projectId: String?, folderId: String?, requireActiveFolder: Boolean) {
        require(projectId == null || database.projectsDao().getProject(projectId) != null) { "项目不存在，请重新选择" }
        val folder = folderId?.let { requireNotNull(database.notesDao().getFolder(it)) { "文件夹不存在，请重新选择" } }
        require(folder == null || folder.projectId == projectId) { "文件夹不属于当前项目，请重新选择" }
        if (requireActiveFolder && folder != null) {
            var cursor: FolderEntity? = folder
            val visited = mutableSetOf<String>()
            while (cursor != null) {
                require(visited.add(cursor.id)) { "文件夹树存在循环" }
                require(cursor.archivedAt == null) { "文件夹已归档，请选择其他位置" }
                cursor = cursor.parentId?.let { database.notesDao().getFolder(it) }
            }
        }
    }

    private fun toDomain(entity: ChatSessionEntity, messages: List<ChatMessage> = emptyList()): Session =
        Session(
            id = entity.id,
            title = entity.title,
            updated = "刚刚",
            messages = messages,
            projectId = entity.projectId,
            archived = entity.archivedAt != null,
            folderId = entity.folderId,
            deleted = entity.deletedAt != null,
            updatedAt = entity.updatedAt,
            generationSettings = entity.generationSettings,
            boundNoteId = entity.boundNoteId,
        )

    private fun toDomain(entity: ChatMessageEntity): ChatMessage =
        ChatMessage(
            id = entity.id,
            role = if (entity.role == "user") Role.USER else Role.ASSISTANT,
            text = if (entity.role == "assistant") sanitizeAgentText(entity.text) else entity.text,
            time = entity.time,
            reasoning = entity.reasoning?.let(::sanitizeAgentText),
            sources = runCatching {
                val rows = JSONArray(entity.sourcesJson)
                (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
                    Source(row.optString("title"), row.optString("site"), row.optString("date"), row.optString("snippet"), row.optString("url"))
                } }
            }.getOrDefault(emptyList()),
            queries = runCatching { val rows = JSONArray(entity.queriesJson); (0 until rows.length()).map { rows.optString(it) } }.getOrDefault(emptyList()),
            status = runCatching { MsgStatus.valueOf(entity.status.uppercase()) }.getOrDefault(MsgStatus.DONE),
            attachment = entity.attachment,
            noteRef = entity.noteRef,
            quoteMessageId = entity.quoteMessageId,
            quoteText = entity.quoteText,
            contextSnapshot = entity.contextSnapshot,
            liked = null,
            protocolTarget = entity.protocolTarget,
            attemptId = entity.attemptId,
            error = entity.failureReason,
        )

    private fun toEntity(message: ChatMessage, sessionId: Long, createdAt: Long): ChatMessageEntity =
        ChatMessageEntity(
            id = message.id,
            sessionId = sessionId,
            role = if (message.role == Role.USER) "user" else "assistant",
            text = if (message.role == Role.ASSISTANT) sanitizeAgentText(message.text) else message.text,
            reasoning = message.reasoning?.let(::sanitizeAgentText),
            status = message.status.name.lowercase(),
            time = message.time,
            attachment = message.attachment,
            noteRef = message.noteRef,
            quoteMessageId = message.quoteMessageId,
            quoteText = message.quoteText,
            contextSnapshot = message.contextSnapshot,
            sourcesJson = JSONArray().apply { message.sources.forEach { source ->
                put(JSONObject().put("title", source.title).put("site", source.site).put("date", source.date).put("snippet", source.snippet).put("url", source.url))
            } }.toString(),
            queriesJson = JSONArray(message.queries).toString(),
            createdAt = createdAt,
            protocolTarget = message.protocolTarget,
            attemptId = message.attemptId,
            failureReason = message.error,
        )
}
