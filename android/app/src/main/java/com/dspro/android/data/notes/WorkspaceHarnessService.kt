package com.dspro.android.data.notes

import com.dspro.android.data.InspirationScope
import com.dspro.android.data.WorkspaceCall
import com.dspro.android.data.WorkspaceHarnessRequest
import com.dspro.android.data.WorkspaceTool
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

internal data class WorkspaceNoteLink(val id: String, val title: String)
internal data class WorkspaceAction(val kind: String, val label: String, val notes: List<WorkspaceNoteLink>)
internal data class WorkspaceToolResult(val json: JSONObject, val action: WorkspaceAction? = null)

internal data class WorkspaceNoteScope(
    val id: String?, val name: String, val folders: List<FolderEntity>, val excluded: Set<String>,
    val rootFolder: String? = null,
) {
    private val byId = folders.associateBy { it.id }
    fun available(id: String?): Boolean {
        var cursor = id
        var withinRoot = rootFolder == null
        val seen = mutableSetOf<String>()
        while (cursor != null) {
            if (!seen.add(cursor) || cursor in excluded) return false
            if (cursor == rootFolder) withinRoot = true
            val folder = byId[cursor] ?: return false
            if (folder.archivedAt != null || folder.projectId != this.id) return false
            cursor = folder.parentId
        }
        return withinRoot
    }

    val uncategorizedOnly get() = id == null && rootFolder == null

    fun contains(note: NoteEntity) =
        note.projectId == id && !note.isChaosEntry && !note.isDeleted && note.archivedAt == null &&
            note.id !in excluded &&
            if (uncategorizedOnly) note.folderId == null else available(note.folderId)
}

internal class WorkspaceHarnessService(
    private val notes: NotesRepository,
    private val search: WorkspaceSearchService,
    private val chats: ChatRepository,
) {
    private suspend fun activeScope(projectId: String?, rootFolder: String? = null): WorkspaceNoteScope {
        val project = projectId?.let { id ->
            requireNotNull(notes.getProject(id)?.takeIf { it.archivedAt == null }) { "当前项目已归档或不存在" }
        }
        val excluded = JSONArray(project?.knowledgeExcludedIdsJson ?: "[]")
        val folders = notes.observeFolders(projectId).first()
        return WorkspaceNoteScope(projectId, folders.firstOrNull { it.id == rootFolder }?.name ?: project?.name ?: "未分类",
            folders, (0 until excluded.length()).map { excluded.getString(it) }.toSet(), rootFolder)
    }

    private suspend fun scopes(request: WorkspaceHarnessRequest): List<WorkspaceNoteScope> = when (val selection = request.scope) {
        InspirationScope.None -> emptyList()
        InspirationScope.AllNotes -> listOf(activeScope(null)) +
            notes.workspaceProjects.first().filter { it.archivedAt == null }.map { activeScope(it.id) }
        is InspirationScope.CurrentGroup -> listOf(activeScope(request.projectId, selection.folderId))
    }

    private suspend fun find(scopes: List<WorkspaceNoteScope>, query: String): List<NoteEntity> {
        if (scopes.isEmpty()) return emptyList()
        val byProject = scopes.associateBy { it.id }
        val candidates = if (scopes.size == 1) search.findNotes(scopes.single().id, query)
            else notes.searchActiveNotes(query)
        return candidates.filter {
            byProject[it.projectId]?.contains(it) == true &&
                (it.title.contains(query, ignoreCase = true) || it.content.contains(query, ignoreCase = true))
        }
    }

    internal suspend fun accessibleNotes(request: WorkspaceHarnessRequest, ids: Collection<String>): List<String> =
        notes.workspaceTransaction {
            val byProject = scopes(request).associateBy { it.id }
            ids.filter { id -> notes.getNote(id)?.let { byProject[it.projectId]?.contains(it) } == true }
        }

    suspend fun overview(projectId: String?): String = overview(listOf(activeScope(projectId)), 0).json.toString()

    suspend fun execute(
        request: WorkspaceHarnessRequest,
        call: WorkspaceCall,
        sessionId: Long,
        messageId: Long,
        attemptId: String,
    ): String = try {
        notes.workspaceTransaction {
            chats.requireWorkspaceGeneration(sessionId, request.projectId, messageId, attemptId)
            val scopes = scopes(request)
            require(scopes.isNotEmpty()) { "本次对话不挂载笔记" }
            val result = when (call.tool) {
                WorkspaceTool.Overview -> overview(scopes, call.page())
                WorkspaceTool.Search -> search(scopes, call.text("query", 240).trim(), call.page())
                WorkspaceTool.Read -> read(scopes, call.text("noteId", 240))
                WorkspaceTool.Create -> {
                    val scope = scopes.singleOrNull() ?: activeScope(request.projectId)
                    val title = call.text("title", 160).trim()
                    val content = call.text("content", 20_000)
                    val folder = call.args.opt("folderId").let { value ->
                        if (value == null || value == JSONObject.NULL) scope.rootFolder else call.text("folderId", 240)
                    }
                    require(scope.available(folder)) { "目标文件夹不可用" }
                    val note = notes.createWorkspaceNote(request.creationId, scope.id, folder, title, content)
                    require(scope.contains(note)) { "此前创建的笔记已不可用" }
                    WorkspaceToolResult(JSONObject().put("noteId", note.id).put("title", contextPrefix(note.title, 160)),
                        WorkspaceAction("create", "已创建笔记《${contextPrefix(note.title, 80)}》", listOf(link(note))))
                }
            }
            result.action?.let { chats.recordWorkspaceAction(sessionId, attemptId, messageId, it) }
            result.json.toString()
        }
    } catch (_: IllegalArgumentException) {
        JSONObject().put("error", "参数无效，或资料不在当前授权的活动工作区").toString()
    }

    suspend fun fallbackSummaries(
        request: WorkspaceHarnessRequest, sessionId: Long, messageId: Long, attemptId: String,
    ): String = notes.workspaceTransaction {
        chats.requireWorkspaceGeneration(sessionId, request.projectId, messageId, attemptId)
        val recent = find(scopes(request), "").sortedByDescending { it.updatedAt }.take(5)
        if (recent.isNotEmpty()) chats.recordWorkspaceAction(sessionId, attemptId, messageId,
            WorkspaceAction("summary", "已查阅近期笔记", recent.map(::link)))
        JSONArray().apply { recent.forEach { put(summary(it)) } }.toString()
    }

    private suspend fun overview(scopes: List<WorkspaceNoteScope>, page: Int): WorkspaceToolResult {
        val folders = scopes.flatMap { scope ->
            if (scope.uncategorizedOnly) emptyList() else scope.folders.filter { scope.available(it.id) }
        }
        val active = find(scopes, "")
        val recent = active.sortedByDescending { it.updatedAt }
        val folderStart = page * 32
        val noteStart = page * 16
        val batch = recent.drop(noteStart).take(16)
        val tags = tagNames(batch)
        val json = JSONObject().put("workspace", contextPrefix(scopes.singleOrNull()?.name ?: "全部笔记", 120))
            .put("folder_count", folders.size).put("note_count", recent.size)
            .put("folders", JSONArray().apply {
                folders.drop(folderStart).take(32).forEach {
                    put(JSONObject().put("folderId", it.id).put("name", contextPrefix(it.name, 120))
                        .put("parentId", it.parentId ?: JSONObject.NULL))
                }
            }).put("notes", JSONArray().apply {
                for (note in batch) put(summary(note).put("tags", tags[note.id] ?: JSONArray()))
            })
        if (folderStart + 32 < folders.size || noteStart + 16 < recent.size) json.put("next_page", page + 1)
        return WorkspaceToolResult(json, WorkspaceAction("overview", "已查看工作区目录 · ${recent.size} 篇活动笔记",
            batch.map(::link)))
    }

    private suspend fun search(scopes: List<WorkspaceNoteScope>, query: String, page: Int): WorkspaceToolResult {
        val found = find(scopes, query)
        val start = page * 16
        val batch = found.drop(start).take(16)
        val tags = tagNames(batch)
        val json = JSONObject().put("match_count", found.size).put("notes", JSONArray().apply {
            for (note in batch) put(summary(note).put("tags", tags[note.id] ?: JSONArray()))
        })
        if (start + 16 < found.size) json.put("next_page", page + 1)
        return WorkspaceToolResult(json, WorkspaceAction("search", "已检索工作区 · ${found.size} 篇匹配", batch.map(::link)))
    }

    private suspend fun read(scopes: List<WorkspaceNoteScope>, id: String): WorkspaceToolResult {
        val note = requireNotNull(notes.getNote(id)?.takeIf { note -> scopes.any { it.contains(note) } })
        val content = contextPrefix(note.content, 6000)
        return WorkspaceToolResult(JSONObject().put("noteId", id).put("title", contextPrefix(note.title, 160))
            .put("tags", tagNames(listOf(note))[id] ?: JSONArray()).put("markdown", content)
            .put("truncated", content.length < note.content.length).put("original_length", note.content.length),
            WorkspaceAction("read", "已读取笔记《${contextPrefix(note.title, 80)}》", listOf(link(note))))
    }

    private suspend fun tagNames(batch: List<NoteEntity>): Map<String, JSONArray> {
        if (batch.isEmpty()) return emptyMap()
        val names = notes.tags.first().filter { it.archivedAt == null }.associate { it.id to contextPrefix(it.name, 80) }
        return batch.associate { note -> note.id to JSONArray(notes.tagIds(note.id).mapNotNull(names::get).take(32)) }
    }

    private fun summary(note: NoteEntity) = JSONObject()
        .put("noteId", note.id).put("title", contextPrefix(note.title, 160)).put("folderId", note.folderId ?: JSONObject.NULL)
        .put("character_count", note.content.codePointCount(0, note.content.length))
        .put("updatedAt", note.updatedAt).put("summary", contextPrefix(note.content, 150))

    private fun link(note: NoteEntity) = WorkspaceNoteLink(note.id, contextPrefix(note.title, 160))
}

/** Extends the existing v1 message snapshot with display metadata only. */
internal object WorkspaceActionTrace {
    fun encode(actions: List<WorkspaceAction>): String = JSONObject()
        .put("version", 1).put("notes", JSONArray()).put("workspaceActions", JSONArray().apply {
            for (action in actions) put(JSONObject().put("kind", action.kind).put("label", action.label)
                .put("notes", JSONArray().apply {
                    for (note in action.notes) put(JSONObject().put("id", note.id).put("title", note.title))
                }))
        }).toString()

    fun decode(raw: String?): List<WorkspaceAction> = runCatching {
        val array = raw?.let { JSONObject(it).optJSONArray("workspaceActions") } ?: return emptyList()
        (0 until array.length().coerceAtMost(com.dspro.android.data.MAX_TOOL_STEPS + 1)).map { index ->
            val row = array.getJSONObject(index)
            val notes = row.getJSONArray("notes")
            WorkspaceAction(row.getString("kind"), contextPrefix(row.getString("label"), 180),
                (0 until notes.length().coerceAtMost(16)).map { item ->
                    val note = notes.getJSONObject(item)
                    WorkspaceNoteLink(note.getString("id"), contextPrefix(note.getString("title"), 160))
                })
        }
    }.getOrDefault(emptyList())
}
