package com.dspro.android.data.notes

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

 data class WorkspaceSearchResult(val kind: String, val title: String, val snippet: String, val noteId: String? = null, val sessionId: Long? = null, val messageId: Long? = null, val folderId: String? = null, val projectId: String? = null)

class WorkspaceSearchService(private val notes: NotesRepository, private val chats: ChatRepository) {
    fun search(workspaceId: String?, query: String, tagId: String? = null, folderId: String? = null): Flow<List<WorkspaceSearchResult>> {
        val q = query.trim()
        if (q.isEmpty()) return flowOf(emptyList())
        val noteFlow = when {
            tagId != null -> notes.searchWorkspaceTag(workspaceId, q, tagId, folderId)
            folderId != null -> notes.searchWorkspaceFolder(workspaceId, q, folderId)
            else -> notes.searchWorkspace(workspaceId, q)
        }
        val sessionFlow = if (tagId == null) chats.searchStandaloneSessions(workspaceId, q, folderId) else flowOf(emptyList<ChatSessionEntity>())
        val messageFlow = if (tagId == null) chats.searchStandaloneMessages(workspaceId, q, folderId) else flowOf(emptyList<ChatMessageSearchRow>())
        val folderFlow = if (tagId == null && folderId == null) combine(notes.observeFolders(workspaceId), notes.workspaceProjects) { folders, projects ->
            val project = projects.firstOrNull { it.id == workspaceId }
            if (workspaceId != null && (project == null || project.archivedAt != null)) emptyList()
            else folders.filter { it.name.contains(q, ignoreCase = true) && folderPath(it.id, workspaceId, folders) != null }.map { folder ->
                WorkspaceSearchResult("folder", folder.name, "${project?.name ?: "未分类"} / ${folderPath(folder.id, workspaceId, folders)}", folderId = folder.id, projectId = workspaceId)
            }
        } else flowOf(emptyList())
        return combine(noteFlow, sessionFlow, messageFlow, folderFlow) { foundNotes, sessions, messages, folders ->
            buildList {
                addAll(folders)
                foundNotes.forEach { add(WorkspaceSearchResult("note", it.title, it.content.take(180), noteId = it.id)) }
                sessions.forEach { add(WorkspaceSearchResult("chat", it.title, "会话", sessionId = it.id)) }
                messages.forEach { add(WorkspaceSearchResult("message", it.sessionTitle, it.text.take(180), sessionId = it.sessionId, messageId = it.id)) }
            }
        }
    }
    internal suspend fun findNotes(workspaceId: String?, query: String): List<NoteEntity> =
        notes.searchWorkspace(workspaceId, query).first().filter {
            it.title.contains(query, ignoreCase = true) || it.content.contains(query, ignoreCase = true)
        }

    suspend fun availableFolder(workspaceId: String?, id: String): Boolean {
        val project = workspaceId?.let { notes.getProject(it) }
        if (workspaceId != null && (project == null || project.archivedAt != null)) return false
        return folderPath(id, workspaceId, notes.observeFolders(workspaceId).first()) != null
    }
}

/** Reject missing/foreign/archived ancestors and cycles, not just the matching leaf. */
internal fun folderPath(id: String, workspaceId: String?, folders: List<FolderEntity>): String? {
    val byId = folders.associateBy { it.id }
    var cursor = byId[id] ?: return null
    val path = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    while (true) {
        if (!seen.add(cursor.id) || cursor.projectId != workspaceId || cursor.archivedAt != null) return null
        path.add(cursor.name)
        val parent = cursor.parentId ?: break
        cursor = byId[parent] ?: return null
    }
    return path.asReversed().joinToString(" / ")
}
