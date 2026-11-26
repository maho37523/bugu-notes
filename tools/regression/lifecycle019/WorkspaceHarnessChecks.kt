package com.dspro.android.data.notes

import androidx.sqlite.db.JdbcDatabase
import com.dspro.android.data.ChatMessage
import com.dspro.android.data.MsgStatus
import com.dspro.android.data.Role
import com.dspro.android.data.WorkspaceHarnessRequest
import com.dspro.android.data.InspirationScope
import com.dspro.android.data.parseWorkspaceCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.File
import java.sql.DriverManager

internal suspend fun verifyWorkspaceHarness(schema: String) {
    Class.forName("org.sqlite.JDBC")
    DriverManager.getConnection("jdbc:sqlite::memory:").use { sql ->
        val jdbc = JdbcDatabase(sql)
        File(schema).readText().split(';').filter { it.isNotBlank() }.forEach(jdbc::execSQL)
        val database = JdbcNotesHarness(Helper(jdbc))
        val notes = NotesRepository(database)
        val projects = ProjectsRepository(database)
        val chats = ChatRepository(database)
        val service = WorkspaceHarnessService(notes, WorkspaceSearchService(notes, chats), chats)
        val project = projects.create("Synthetic project")
        val root = notes.createFolder("Research", project.id)
        val child = notes.createFolder("Drafts", project.id, root.id)
        val archive = notes.createFolder("Hidden", project.id)
        val visible = notes.createNote(child.id, "Scope note", "exact needle " + "纸".repeat(7100), project.id)
        val hidden = notes.createNote(archive.id, "Hidden needle", "secret", project.id)
        val foreign = notes.createNote(title = "Unfiled needle", content = "separate workspace")
        notes.setFolderArchived(archive.id, true)
        notes.setTags(visible.id, listOf(notes.createTag("Synthetic tag").id))
        val request = WorkspaceHarnessRequest(project.id, "fixture-created-note")
        val session = chats.createSession(project.id, "Synthetic chat")
        val assistant = ChatMessage(900101, Role.ASSISTANT, "", "08:30", status = MsgStatus.THINKING, attemptId = "attempt")
        chats.appendGeneration(session.id, listOf(assistant))
        suspend fun tool(name: String, args: String, attempt: String = "attempt", selected: WorkspaceHarnessRequest = request): JSONObject =
            JSONObject(service.execute(selected, requireNotNull(parseWorkspaceCall("<harness_call>{\"tool\":\"$name\",\"args\":$args}</harness_call>")),
                session.id, assistant.id, attempt))

        val overview = JSONObject(service.overview(project.id))
        check(overview.getJSONArray("notes").getJSONObject(0).getString("noteId") == visible.id)
        check(overview.getJSONArray("notes").getJSONObject(0).getJSONArray("tags").getString(0) == "Synthetic tag")
        check(overview.getJSONArray("folders").getJSONObject(1).has("parentId"))
        check(hidden.id !in overview.toString() && foreign.id !in overview.toString())
        val searched = tool("search_workspace_notes", """{"query":"needle"}""")
        check(searched.optInt("match_count") == 1)
        val body = tool("read_note_content", """{"noteId":"${visible.id}"}""")
        check(body.getString("markdown").length == 6000 && body.optBoolean("truncated"))
        for (id in listOf(hidden.id, foreign.id)) check(tool("read_note_content", """{"noteId":"$id"}""").has("error"))
        check(tool("create_workspace_note", """{"title":"Synthetic","content":"Markdown","folderId":"${archive.id}"}""").has("error"))
        val args = """{"title":"Synthetic","content":"# Markdown","folderId":"${child.id}"}"""
        val created = tool("create_workspace_note", args).getString("noteId")
        check(created == request.creationId)
        check(tool("create_workspace_note", args).getString("noteId") == created)
        check(notes.notes.first().count { it.id == created } == 1)
        check(runCatching { tool("read_note_content", """{"noteId":"${visible.id}"}""", "stale") }.exceptionOrNull() is CancellationException)
        val deleted = notes.createNote(child.id, "Deleted needle", "removed fixture", project.id)
        val otherGroup = notes.createFolder("Other", project.id)
        val sibling = notes.createNote(otherGroup.id, "Sibling needle", "other fixture", project.id)
        notes.moveNoteToTrash(deleted.id)
        val grouped = request.copy(scope = InspirationScope.CurrentGroup(root.id))
        val global = request.copy(scope = InspirationScope.AllNotes)
        val unmounted = request.copy(scope = InspirationScope.None)
        check(service.accessibleNotes(grouped, listOf(visible.id, sibling.id, deleted.id, foreign.id)) == listOf(visible.id))
        check(service.accessibleNotes(global, listOf(visible.id, sibling.id, deleted.id, foreign.id)) == listOf(visible.id, sibling.id, foreign.id))
        check(service.accessibleNotes(unmounted, listOf(visible.id, foreign.id)).isEmpty())
        for (name in listOf("get_current_project_overview", "search_notes", "read_note_content")) {
            val value = when (name) {
                "search_notes" -> """{"query":"needle"}"""
                "read_note_content" -> """{"noteId":"${foreign.id}"}"""
                else -> "{}"
            }
            val groupResult = tool(name, value, selected = grouped)
            val allResult = tool(name, value, selected = global)
            check(foreign.id !in groupResult.toString() && sibling.id !in groupResult.toString())
            check(foreign.id in allResult.toString() && deleted.id !in allResult.toString())
            check(tool(name, value, selected = unmounted).has("error"))
        }
        check(tool("read_note_content", """{"noteId":"${deleted.id}"}""", selected = global).has("error"))
        check(chats.writeGeneration(session.id, "attempt", assistant.copy(text =
            "final <｜DSML｜calls><｜DSML｜invoke name=\"read_note_content\"></｜DSML｜invoke></｜DSML｜calls>",
            status = MsgStatus.DONE, attemptId = null)))
        check(chats.loadMessages(session.id).single().text == "final ")
        check(database.chatDao().message(session.id, assistant.id)?.text == "final ")
        val trace = chats.loadMessages(session.id).single().contextSnapshot
        check(WorkspaceActionTrace.decode(trace).map { it.kind }.take(3) == listOf("search", "read", "create"))
        check(ContextSnapshotService.decodeJson(requireNotNull(trace)).notes.isEmpty())
        println("PASS: workspace scope, archived ancestors, tags, 6000-unit read, transactional/idempotent creation and persisted action trace")
    }
}
