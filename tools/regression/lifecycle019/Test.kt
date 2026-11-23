package com.dspro.android.data.notes

import android.content.Context
import android.net.Uri
import androidx.sqlite.db.JdbcDatabase
import com.dspro.android.data.ChatMessage
import com.dspro.android.data.Role
import com.dspro.android.data.MsgStatus
import com.dspro.android.data.Source
import com.dspro.android.distill.UnifiedNotePayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

private fun verifyFolderScopeRules() {
    val collisionCandidate = "folder-v1-e9ca76675865f1bf44351c0996b19a538c2452414e13672083ff2c8e07ebbf15"
    val refs = listOf(
        FolderScopeReference("notes", "nA", "A", "D"),
        FolderScopeReference("chat_sessions", "20", "B", "D"),
        FolderScopeReference("temporary_chat_drafts", "global", null, "D"),
        FolderScopeReference("temporary_chat_drafts", "project:gone", "gone", "D"),
    )
    val plan = FolderScopeMigration.splitLegacy(
        folders = listOf(FolderScopeRecord("D", "Shared", 4, 99L), FolderScopeRecord(collisionCandidate, "Reserved", 7, null), FolderScopeRecord("E", "Empty", 8, null)),
        projectIds = setOf("A", "B"),
        references = refs,
    )
    val byId = plan.folders.associateBy { it.id }
    check(plan.folders.size == 5)
    check(byId.getValue("D").projectId == null && byId.getValue("D").archivedAt == 99L)
    check(byId.getValue("E").projectId == null)
    check(plan.referenceFolderIds.getValue(FolderScopeMigration.referenceKey("notes", "nA")) == "folder-v1-019d9946f75d20153ae5d206031c6edf5d8e9788180560576ea4bfad7ff4f7d4")
    check(plan.referenceFolderIds.getValue(FolderScopeMigration.referenceKey("chat_sessions", "20")) == "folder-v1-9251184c50b4bc9c4bc2dea098ba7102f920963673dfced7aa0148a04f5fb5e5")
    check(plan.referenceFolderIds.getValue(FolderScopeMigration.referenceKey("temporary_chat_drafts", "global")) == "D")
    check(plan.referenceFolderIds.getValue(FolderScopeMigration.referenceKey("temporary_chat_drafts", "project:gone")) == "D")

    val tree = listOf(
        ScopedFolderRecord("root", "Root", 1, null, "A"),
        ScopedFolderRecord("child", "Child", 1, null, "A", "root"),
        ScopedFolderRecord("sibling", "Sibling", 2, null, "A"),
    )
    check(FolderScopeMigration.visibleIds(tree, setOf("root")) == listOf("root", "child", "sibling"))
    check(FolderScopeMigration.visibleIds(tree, emptySet()) == listOf("root", "sibling"))
    FolderScopeMigration.validateScoped(tree, setOf("A", "B"), emptyList())
    check(runCatching {
        FolderScopeMigration.validateScoped(tree.map { if (it.id == "child") it.copy(parentId = "other") else it }, setOf("A", "B"), emptyList())
    }.isFailure)
    check(runCatching {
        FolderScopeMigration.validateScoped(tree.map { when (it.id) { "root" -> it.copy(parentId = "child"); "child" -> it.copy(parentId = "root"); else -> it } }, setOf("A", "B"), emptyList())
    }.isFailure)
}

private fun createSchema8ForFolderMigration(connection: java.sql.Connection, schemaPath: String) {
    val jdbc = androidx.sqlite.db.JdbcDatabase(connection)
    File(schemaPath).readText().split(';').map(String::trim).filter(String::isNotEmpty).forEach { sql ->
        if (sql.contains("CREATE TABLE IF NOT EXISTS `folders`")) return@forEach
        if (sql.contains("index_folders_projectId_parentId")) return@forEach
        jdbc.execSQL(sql)
    }
    jdbc.execSQL("CREATE TABLE folders (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, sort INTEGER NOT NULL, archivedAt INTEGER)")
}

private fun verifyRoomFolderMigration(schemaPath: String) {
    Class.forName("org.sqlite.JDBC")
    val connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    createSchema8ForFolderMigration(connection, schemaPath)
    val db = androidx.sqlite.db.JdbcDatabase(connection)
    db.execSQL("INSERT INTO projects(id,name,icon,color,instructions,memoryMode,archivedAt,createdAt,updatedAt) VALUES('A','A','📁',0,'','project_only',NULL,1,1)")
    db.execSQL("INSERT INTO projects(id,name,icon,color,instructions,memoryMode,archivedAt,createdAt,updatedAt) VALUES('B','B','📁',0,'','project_only',NULL,1,1)")
    db.execSQL("INSERT INTO folders(id,name,sort,archivedAt) VALUES('D','Shared',4,99)")
    db.execSQL("INSERT INTO folders(id,name,sort,archivedAt) VALUES('E','Empty',8,NULL)")
    db.execSQL("INSERT INTO notes(id,title,content,folderId,projectId,pinned,createdAt,updatedAt,deletedAt,archivedAt) VALUES('nA','A note','body','D','A',0,1,2,3,NULL)")
    db.execSQL("INSERT INTO chat_sessions(id,projectId,title,createdAt,updatedAt,archivedAt,titleManuallySet,folderId,deletedAt) VALUES(20,'B','B chat',1,2,4,1,'D',5)")
    db.execSQL("INSERT INTO temporary_chat_drafts(projectScope,projectId,folderId,text,updatedAt) VALUES('global',NULL,'D','global draft',3)")
    db.execSQL("INSERT INTO temporary_chat_drafts(projectScope,projectId,folderId,text,updatedAt) VALUES('project:gone','gone','D','orphan draft',4)")
    FolderScopeMigration.migrateLegacyDatabase(db)
    fun row(sql: String): List<String?> = connection.createStatement().use { statement ->
        statement.executeQuery(sql).use { rs -> check(rs.next()); (1..rs.metaData.columnCount).map { rs.getString(it) } }
    }
    val aFolder = row("SELECT folderId FROM notes WHERE id='nA'").single()
    val bFolder = row("SELECT folderId FROM chat_sessions WHERE id=20").single()
    check(aFolder == "folder-v1-e9ca76675865f1bf44351c0996b19a538c2452414e13672083ff2c8e07ebbf15")
    check(bFolder == "folder-v1-9251184c50b4bc9c4bc2dea098ba7102f920963673dfced7aa0148a04f5fb5e5")
    check(row("SELECT folderId FROM temporary_chat_drafts WHERE projectScope='global'").single() == "D")
    check(row("SELECT folderId FROM temporary_chat_drafts WHERE projectScope='project:gone'").single() == "D")
    check(row("SELECT projectId FROM folders WHERE id='D'").single() == null)
    check(row("SELECT projectId FROM folders WHERE id='$aFolder'").single() == "A")
    check(row("SELECT projectId FROM folders WHERE id='$bFolder'").single() == "B")
    check(row("SELECT projectId FROM folders WHERE id='E'").single() == null)
    check(row("SELECT deletedAt FROM notes WHERE id='nA'").single() == "3")
    check(row("SELECT archivedAt || ':' || deletedAt FROM chat_sessions WHERE id=20").single() == "4:5")
    check(row("SELECT text FROM temporary_chat_drafts WHERE projectScope='project:gone'").single() == "orphan draft")
    println("PASS: actual schema-8 migration splits shared/empty folders, remaps hidden content and retains orphan drafts")

    val invalid = DriverManager.getConnection("jdbc:sqlite::memory:")
    createSchema8ForFolderMigration(invalid, schemaPath)
    val invalidDb = androidx.sqlite.db.JdbcDatabase(invalid)
    invalidDb.execSQL("INSERT INTO folders(id,name,sort,archivedAt) VALUES('D','Shared',4,NULL)")
    invalidDb.execSQL("INSERT INTO notes(id,title,content,folderId,projectId,pinned,createdAt,updatedAt) VALUES('bad','Bad','body','D','missing',0,1,1)")
    invalidDb.execSQL("INSERT INTO temporary_chat_drafts(projectScope,folderId,text,updatedAt) VALUES('global','deleted-folder','preserve on rollback',7)")
    invalid.autoCommit = false
    check(runCatching { FolderScopeMigration.migrateLegacyDatabase(invalidDb) }.isFailure)
    invalid.rollback()
    invalid.autoCommit = true
    val folderColumns = invalidDb.query("PRAGMA table_info(folders)").let { cursor ->
        buildSet { cursor.use { while (it.moveToNext()) add(it.getString(1)) } }
    }
    check("projectId" !in folderColumns && invalidDb.query("SELECT id FROM folders").use { it.moveToNext() })
    check(invalidDb.query("SELECT folderId,text FROM temporary_chat_drafts").use {
        it.moveToNext() && it.getString(0) == "deleted-folder" && it.getString(1) == "preserve on rollback"
    })
    println("PASS: invalid project scope aborts migration and transaction rollback preserves the schema-8 folder table")
}

private fun verifyMissingDraftFolderMigration(schemaPath: String) {
    val connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    createSchema8ForFolderMigration(connection, schemaPath)
    val db = androidx.sqlite.db.JdbcDatabase(connection)
    db.execSQL("INSERT INTO projects(id,name,icon,color,instructions,memoryMode,createdAt,updatedAt) VALUES('A','A','folder',0,'','manual',1,1)")
    db.execSQL("INSERT INTO folders VALUES('D','Valid folder',0,NULL)")
    for ((scope, project) in listOf("global" to "NULL", "project:A" to "'A'", "project:gone" to "'gone'")) {
        db.execSQL("INSERT INTO temporary_chat_drafts(projectScope,projectId,folderId,text,quoteMessageId,quoteText,selectedNoteIdsJson,pendingAttachmentsJson,updatedAt) VALUES('$scope',$project,'deleted-folder','draft $scope',42,'quote','[\"n1\"]','[{\"id\":\"image\",\"localPath\":\"/synthetic/image.png\"}]',123)")
    }
    fun rows(sql: String) = connection.createStatement().use { statement ->
        statement.executeQuery(sql).use { rs -> buildList {
            while (rs.next()) add((1..rs.metaData.columnCount).map { rs.getString(it) })
        } }
    }
    val fields = "projectScope,projectId,text,quoteMessageId,quoteText,selectedNoteIdsJson,pendingAttachmentsJson,updatedAt"
    val before = rows("SELECT $fields FROM temporary_chat_drafts ORDER BY projectScope")
    connection.autoCommit = false
    FolderScopeMigration.migrateLegacyDatabase(db)
    connection.commit()
    check(rows("SELECT $fields FROM temporary_chat_drafts ORDER BY projectScope") == before)
    check(rows("SELECT folderId FROM temporary_chat_drafts").all { it.single() == null })
    check(rows("SELECT id,name FROM folders") == listOf(listOf("D", "Valid folder")))
    // Only the legacy SQL reader repairs stale draft navigation. Shared backup/v9 rules remain strict.
    val dangling = FolderScopeReference("temporary_chat_drafts", "global", null, "deleted-folder")
    check(runCatching { FolderScopeMigration.splitLegacy(emptyList(), emptySet(), listOf(dangling)) }.isFailure)
    check(runCatching { FolderScopeMigration.validateScoped(emptyList(), emptySet(), listOf(dangling)) }.isFailure)
    connection.close()
    println("PASS: legacy dangling draft folders detach to scope root without changing draft content, quotes, references or attachment JSON; backup/v9 validation remains strict")
}

private data class AdvancedFixture(val sessionId: Long, val settings: String?, val pending: ChatMessage, val rule: NoteReminderEntity)

private suspend fun seedAdvancedFixture(notes: NotesRepository, chats: ChatRepository): AdvancedFixture {
 val generationChat=chats.createSession(null,"generation fixture")
 val otherChat=chats.createSession(null,"separate fixture")
 val settings=com.dspro.android.data.ConversationSettings(false,"current only",0.5).encode()
 chats.saveGenerationSettings(generationChat.id,settings)
 check(chats.loadSessions().single { it.id==otherChat.id }.generationSettings==null)
 val placeholder=ChatMessage(50100,Role.ASSISTANT,"","12:03",status=com.dspro.android.data.MsgStatus.THINKING,attemptId="attempt-fixture")
 chats.appendGeneration(generationChat.id,listOf(placeholder))
 check(runCatching { chats.appendGeneration(otherChat.id,listOf(placeholder)) }.isFailure)
 check(!chats.writeGeneration(generationChat.id,"other-attempt",placeholder))
 val partial=placeholder.copy(text="partial",status=com.dspro.android.data.MsgStatus.STREAMING)
 check(chats.writeGeneration(generationChat.id,"attempt-fixture",partial))
 check(chats.loadMessages(generationChat.id).single().text=="partial")
 check(chats.loadMessages(otherChat.id).isEmpty())
 val completed=partial.copy(text="complete",status=com.dspro.android.data.MsgStatus.DONE,attemptId=null,protocolTarget="fixture:kimi-k3",reasoning="reason")
 check(chats.writeGeneration(generationChat.id,"attempt-fixture",completed))
 check(!chats.writeGeneration(generationChat.id,"attempt-fixture",partial))
 val pending=placeholder.copy(id=50101,attemptId="interrupted-fixture",text="kept partial")
 chats.appendGeneration(generationChat.id,listOf(pending))
 val reminderNote=notes.createNote(title="reminder fixture")
 val rule=NoteReminderEntity("schedule-fixture",reminderNote.id,true,8*60+30,5,null,"Monday and Wednesday","revision-fixture")
 notes.saveReminder(rule)
 val utc=java.time.ZoneId.of("UTC")
 fun instant(value:String)=java.time.Instant.parse(value)
 check(nextReminder(rule,instant("2026-11-09T08:29:00Z"),utc)?.toInstant()==instant("2026-11-09T08:30:00Z"))
 check(nextReminder(rule,instant("2026-11-09T08:31:00Z"),utc)?.toInstant()==instant("2026-11-11T08:30:00Z"))
 val ny=java.time.ZoneId.of("America/New_York")
 val spring=rule.copy(weekdays=64,minuteOfDay=150)
 check(nextReminder(spring,instant("2026-03-08T06:00:00Z"),ny)?.toLocalDate().toString()=="2026-03-15")
 val autumn=rule.copy(weekdays=64,minuteOfDay=90)
 check(nextReminder(autumn,instant("2026-11-01T04:00:00Z"),ny)?.toInstant()==instant("2026-11-01T05:30:00Z"))
 check(nextReminder(autumn,instant("2026-11-01T05:31:00Z"),ny)?.toLocalDate().toString()=="2026-11-08")
 check(nextReminder(rule.copy(weekdays=0,date="2026-11-08"),instant("2026-11-09T08:31:00Z"),utc)==null)
 notes.archive(reminderNote.id)
 check(notes.reminder(rule.id)?.enabled==false)
 notes.unarchive(reminderNote.id)
 check(notes.reminder(rule.id)?.enabled==false)
 notes.saveReminder(rule)
 println("PASS: single-writer generation ownership, once-only terminal, scoped settings, local weekdays and DST")
 return AdvancedFixture(generationChat.id, settings, pending, rule)
}

private suspend fun checkAdvancedRestored(fixture: AdvancedFixture, notes: NotesRepository, chats: ChatRepository) {
 check(chats.loadSessions().single { it.id==fixture.sessionId }.generationSettings==fixture.settings)
 check(chats.loadMessages(fixture.sessionId).first { it.id==50100L }.protocolTarget=="fixture:kimi-k3")
 check(chats.loadMessages(fixture.sessionId).first { it.id==50101L }.let {
   it.status==com.dspro.android.data.MsgStatus.STOPPED && it.attemptId==null && it.text=="kept partial"
 })
 check(!chats.writeGeneration(fixture.sessionId,"interrupted-fixture",fixture.pending))
 check(notes.reminder(fixture.rule.id)==fixture.rule)
 println("PASS: current backup restores generation settings and alarm rules, clears active attempts and preserves partial replies")
}

private suspend fun verifyBackupRoundTrips(
 root: File, attachment: File, draft: ChatDraft, committedId: Long,
 connection: java.sql.Connection, jdbc: JdbcDatabase, database: NotesDatabase,
 notes: NotesRepository, chats: ChatRepository,
) {
 fun count(table:String)=connection.createStatement().use { it.executeQuery("SELECT COUNT(*) FROM `$table`").use { rs -> rs.next();rs.getInt(1) } }
 val imageSnapshot=ContextSnapshotService(notes).encode(ContextSnapshot(emptyList(),imagePath=attachment.absolutePath,imageMime="image/png",imageName="photo.png"))
 connection.prepareStatement("UPDATE chat_messages SET contextSnapshot=? WHERE id=101").use { it.setString(1,imageSnapshot);it.executeUpdate() }
 chats.saveTemporaryDraft(null,draft.copy(folderId=null))
 val backup=BackupService(Context(root),database)
 val archive=File(root,"new.zip")
 backup.exportTo(Uri(archive.absolutePath))
 val manifest=ZipInputStream(archive.inputStream()).use { zip ->
  var text="";while(true) { val entry=zip.nextEntry?:break;if(entry.name=="manifest.json") text=String(zip.readBytes()) };text
 }
 check(JSONObject(manifest).getJSONObject("data").getJSONArray("temporary_chat_drafts").length()==1)
 chats.clearTemporaryDraft(null)

 // A real SQL error after restore has deleted/reinserted rows must roll back
 // the whole database and discard staged files without touching old files.
 val beforeCounts=JSONObject(manifest).getJSONObject("data").keys().asSequence().associateWith { count(it) }
 val beforeNote=notes.getNote("named")
 val beforeMessages=chats.loadMessages(committedId)
 val attachmentsDir=File(root,"attachments")
 fun attachmentBytes()=attachmentsDir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(attachmentsDir).path to it.readBytes().toList() }
 val beforeAttachments=attachmentBytes()
 jdbc.execSQL("CREATE TRIGGER reject_restore BEFORE INSERT ON chat_messages BEGIN SELECT RAISE(ABORT,'forced restore failure'); END")
 val restoreFailure=runCatching { backup.restore(Uri(archive.absolutePath)) }.exceptionOrNull()
 jdbc.execSQL("DROP TRIGGER reject_restore")
 check(restoreFailure!=null && generateSequence(restoreFailure) { it.cause }.any { it.message?.contains("forced restore failure")==true }) { "unexpected restore failure: ${generateSequence(restoreFailure) { it.cause }.map { it.message }.toList()}" }
 check(beforeCounts.all { (table, expected) -> count(table)==expected })
 check(notes.getNote("named")==beforeNote && chats.loadMessages(committedId)==beforeMessages)
 check(chats.getTemporaryDraft(null)==null && attachmentBytes()==beforeAttachments)
 println("PASS: forced restore SQL failure rolls back all table counts, preserves records and old attachments, and removes staged files")

 backup.restore(Uri(archive.absolutePath))
 check(chats.loadMessages(committedId).first{it.id==102L}.let { it.sources.single().url=="https://example.org/a" && it.queries==listOf("测试问题") })
 val restored=chats.getTemporaryDraft(null)!!
 check(restored.text==draft.text && File(restored.pendingAttachments.single().localPath).readBytes().contentEquals(byteArrayOf(1,3,5,7)))
 val restoredSnapshot=chats.loadMessages(committedId).first{it.id==101L}.contextSnapshot!!
 check(File(ContextSnapshotService.decodeJson(restoredSnapshot).imagePath!!).isFile)

 // Version9 is already scoped: add knowledge defaults without re-running legacy folder splitting.
 val v9Root=JSONObject(manifest).put("databaseVersion",9)
 val v9Projects=v9Root.getJSONObject("data").getJSONArray("projects")
 for (i in 0 until v9Projects.length()) { v9Projects.getJSONObject(i).remove("knowledgeFolderId"); v9Projects.getJSONObject(i).remove("knowledgeExcludedIdsJson") }
 val v9Archive=File(root,"v9-scoped.zip")
 ZipOutputStream(v9Archive.outputStream()).use { out -> ZipInputStream(archive.inputStream()).use { input -> while(true) { val e=input.nextEntry?:break;out.putNextEntry(ZipEntry(e.name));out.write(if(e.name=="manifest.json")v9Root.toString().toByteArray() else input.readBytes());out.closeEntry() } } }
 backup.restore(Uri(v9Archive.absolutePath))
 check(database.projectsDao().observeProjects().first().all { it.knowledgeFolderId==null && it.knowledgeExcludedIdsJson=="[]" })
 check(chats.getTemporaryDraft(null)?.text==draft.text)
 check(File(chats.getTemporaryDraft(null)!!.pendingAttachments.single().localPath).readBytes().contentEquals(byteArrayOf(1,3,5,7)))
 val invalidKnowledge=JSONObject(manifest)
 invalidKnowledge.getJSONObject("data").getJSONArray("projects").getJSONObject(0).put("knowledgeFolderId","nonexistent-knowledge-folder")
 val invalidKnowledgeArchive=File(root,"invalid-knowledge.zip")
 ZipOutputStream(invalidKnowledgeArchive.outputStream()).use { out -> ZipInputStream(archive.inputStream()).use { input -> while(true) { val e=input.nextEntry?:break;out.putNextEntry(ZipEntry(e.name));out.write(if(e.name=="manifest.json")invalidKnowledge.toString().toByteArray() else input.readBytes());out.closeEntry() } } }
 val beforeInvalidNote=notes.getNote("named")
 val beforeInvalidBytes=attachmentBytes()
 check(runCatching { backup.restore(Uri(invalidKnowledgeArchive.absolutePath)) }.isFailure)
 check(notes.getNote("named")==beforeInvalidNote && attachmentBytes()==beforeInvalidBytes)
 println("PASS: schema9 scoped backup defaults knowledge without legacy re-splitting; invalid knowledge association aborts without changing records or files")

 // A schema-8 archive has legacy shared folders, with no projectId/parentId
 // columns. Exercise the real ZIP reader, conversion, relation validation,
 // attachment staging, and database restore using synthetic records only.
 val v8Root=JSONObject(manifest).put("databaseVersion",8)
 val v8Data=v8Root.getJSONObject("data")
 val v8Projects=v8Data.getJSONArray("projects")
 fun projectRow(id:String)=JSONObject().put("id",id).put("name",id).put("icon","📁").put("color",0)
  .put("instructions","").put("memoryMode","project_only").put("archivedAt",JSONObject.NULL)
  .put("createdAt",1).put("updatedAt",1)
 v8Projects.put(projectRow("legacy-A"));v8Projects.put(projectRow("legacy-B"))
 v8Data.put("folders",JSONArray())
 val v8Folders=v8Data.getJSONArray("folders")
 v8Folders.put(JSONObject().put("id","legacy-shared").put("name","旧共享目录").put("sort",4).put("archivedAt",99))
 for (i in 0 until v8Data.getJSONArray("notes").length()) v8Data.getJSONArray("notes").getJSONObject(i).put("folderId",JSONObject.NULL)
 for (i in 0 until v8Data.getJSONArray("chat_sessions").length()) v8Data.getJSONArray("chat_sessions").getJSONObject(i).put("folderId",JSONObject.NULL)
 for (i in 0 until v8Data.getJSONArray("temporary_chat_drafts").length()) v8Data.getJSONArray("temporary_chat_drafts").getJSONObject(i).put("folderId",JSONObject.NULL)
 // Make an archived note, an archived chat, a global draft, and a project
 // draft all reference the same legacy folder from different scopes.
 val archivedNoteRow=(0 until v8Data.getJSONArray("notes").length()).map { v8Data.getJSONArray("notes").getJSONObject(it) }
  .first { it.getString("id")=="named" }
 archivedNoteRow.put("projectId","legacy-A").put("folderId","legacy-shared").put("archivedAt",77)
 val archivedChatRow=(0 until v8Data.getJSONArray("chat_sessions").length()).map { v8Data.getJSONArray("chat_sessions").getJSONObject(it) }
  .first { it.optLong("id")==committedId }
 archivedChatRow.put("projectId","legacy-B").put("folderId","legacy-shared").put("archivedAt",88)
 val globalDraftRow=v8Data.getJSONArray("temporary_chat_drafts").getJSONObject(0).put("folderId","legacy-shared")
 val projectDraftRow=JSONObject(globalDraftRow.toString()).put("projectScope","project:legacy-A").put("projectId","legacy-A")
  .put("text","legacy project draft").put("folderId","legacy-shared")
 v8Data.getJSONArray("temporary_chat_drafts").put(projectDraftRow)
 val v8Archive=File(root,"v8-shared-folders.zip")
 ZipOutputStream(v8Archive.outputStream()).use { out -> ZipInputStream(archive.inputStream()).use { input -> while(true) { val e=input.nextEntry?:break;out.putNextEntry(ZipEntry(e.name));out.write(if(e.name=="manifest.json")v8Root.toString().toByteArray() else input.readBytes());out.closeEntry() } } }
 backup.restore(Uri(v8Archive.absolutePath))
 val convertedFolders=connection.createStatement().use { statement -> statement.executeQuery("SELECT id,projectId,archivedAt FROM folders").use { rs -> buildList { while(rs.next()) add(Triple(rs.getString(1),rs.getString(2),rs.getString(3))) } } }
 check(convertedFolders.size==3 && convertedFolders.any { it.first=="legacy-shared" && it.second==null && it.third=="99" })
 val projectAFolder=convertedFolders.single { it.second=="legacy-A" }.first
 val projectBFolder=convertedFolders.single { it.second=="legacy-B" }.first
 check(projectAFolder.startsWith("folder-v1-") && projectBFolder.startsWith("folder-v1-") && projectAFolder!=projectBFolder)
 check(notes.getNote("named")?.let { it.projectId=="legacy-A" && it.folderId==projectAFolder && it.archivedAt==77L }==true)
 check(chats.loadSessions().first { it.id==committedId }.let { it.projectId=="legacy-B" && it.folderId==projectBFolder && it.archived })
 check(connection.createStatement().use { it.executeQuery("SELECT archivedAt FROM chat_sessions WHERE id=${committedId}").use { rs -> rs.next();rs.getLong(1)==88L } })
 check(chats.getTemporaryDraft(null)?.folderId=="legacy-shared")
 check(chats.getTemporaryDraft("legacy-A")?.let { it.folderId==projectAFolder && it.text=="legacy project draft" }==true)
 println("PASS: actual schema-8 ZIP restore splits shared folders across global/project scopes and preserves archived records and drafts")

 val v7Root=JSONObject(manifest).put("databaseVersion",7)
 val v7Messages=v7Root.getJSONObject("data").getJSONArray("chat_messages")
 for (i in 0 until v7Messages.length()) { val row=v7Messages.getJSONObject(i);row.remove("sourcesJson");row.remove("queriesJson") }
 val v7Archive=File(root,"v7-v020.zip")
 ZipOutputStream(v7Archive.outputStream()).use { out -> ZipInputStream(archive.inputStream()).use { input -> while(true) { val e=input.nextEntry?:break;out.putNextEntry(ZipEntry(e.name));out.write(if(e.name=="manifest.json")v7Root.toString().toByteArray() else input.readBytes());out.closeEntry() } } }
 backup.restore(Uri(v7Archive.absolutePath))
 check(chats.loadMessages(committedId).first{it.id==102L}.let { it.sources.isEmpty() && it.queries.isEmpty() })
 // The v6 archive is generated by stripping only fields/table absent from an actual new export.
 val oldRoot=JSONObject(manifest).put("databaseVersion",6)
 val oldData=oldRoot.getJSONObject("data");oldData.remove("temporary_chat_drafts")
 for (i in 0 until oldData.getJSONArray("notes").length()) oldData.getJSONArray("notes").getJSONObject(i).remove("archivedAt")
 for (i in 0 until oldData.getJSONArray("chat_sessions").length()) { val item=oldData.getJSONArray("chat_sessions").getJSONObject(i);item.remove("folderId");item.remove("deletedAt") }
 val oldArchive=File(root,"v6.zip")
 ZipOutputStream(oldArchive.outputStream()).use { out -> ZipInputStream(archive.inputStream()).use { input -> while(true) { val e=input.nextEntry?:break;out.putNextEntry(ZipEntry(e.name));out.write(if(e.name=="manifest.json")oldRoot.toString().toByteArray() else input.readBytes());out.closeEntry() } } }
 check(backup.inspect(Uri(oldArchive.absolutePath)).counts["temporary_chat_drafts"]==0)
 backup.restore(Uri(oldArchive.absolutePath))
 check(chats.getTemporaryDraft(null)==null && count("chat_sessions")==2)
 check(notes.getNote("named")?.title=="主动命名")
 println("PASS: current backup roundtrip remaps temporary/image paths and synthetic schema9/8/7/6 backups restore compatibly")
 chats.trash(listOf(committedId));chats.permanentlyDelete(listOf(committedId));check(chats.loadSessions().none{it.id==committedId});check(chats.loadMessages(committedId).isEmpty())

 val advanced=seedAdvancedFixture(notes,chats)
 val advancedArchive=File(root,"advanced.zip")
 backup.exportTo(Uri(advancedArchive.absolutePath))
 backup.restore(Uri(advancedArchive.absolutePath))
 checkAdvancedRestored(advanced,notes,chats)
 val v10Archive=File(root,"v10-before-generation.zip")
 ZipOutputStream(v10Archive.outputStream()).use { out ->
   ZipInputStream(advancedArchive.inputStream()).use { input ->
     while (true) {
       val entry=input.nextEntry ?: break
       out.putNextEntry(ZipEntry(entry.name))
       if (entry.name == "manifest.json") {
         val legacy=JSONObject(input.readBytes().toString(Charsets.UTF_8)).put("databaseVersion",10)
         val data=legacy.getJSONObject("data")
         data.remove("note_reminders")
         val sessions=data.getJSONArray("chat_sessions")
         for (i in 0 until sessions.length()) sessions.getJSONObject(i).remove("generationSettings")
         val messages=data.getJSONArray("chat_messages")
         for (i in 0 until messages.length()) {
           val row=messages.getJSONObject(i)
           listOf("protocolTarget","attemptId","failureReason").forEach(row::remove)
         }
         out.write(legacy.toString().toByteArray())
       } else out.write(input.readBytes())
       out.closeEntry()
     }
   }
 }
 backup.restore(Uri(v10Archive.absolutePath))
 check(notes.reminderRules().isEmpty())
 check(chats.loadSessions().single { it.id==advanced.sessionId }.generationSettings==null)
 check(chats.loadMessages(advanced.sessionId).first { it.id==50100L }.protocolTarget==null)
 println("PASS: v10 ZIP keeps data and supplies empty new metadata and reminders")
}

private suspend fun verifyQualityClosureContent(notes: NotesRepository, chats: ChatRepository, jdbc: JdbcDatabase, database: NotesDatabase) {
 val discussionNote = notes.createNote(title = "Discussion note", content = "原正文")
 val discussionChat = chats.createSession(null, "Existing discussion")
 val priorDiscussion = ChatDraft(discussionChat.id, "原有输入", quoteText = "原有片段")
 chats.saveDraft(priorDiscussion)
 repeat(2) { chats.addDiscussionNote(null, discussionNote.id, discussionChat.id, null, null, false) }
 check(chats.getDraft(discussionChat.id) == priorDiscussion.copy(selectedNoteIds = listOf(discussionNote.id)))
 check(runCatching { chats.addDiscussionNote(null, discussionNote.id, discussionChat.id, priorDiscussion, "另选片段", true) }.isFailure)
 val expectedDiscussion = chats.getDraft(discussionChat.id)
 chats.addDiscussionNote(null, discussionNote.id, discussionChat.id, expectedDiscussion, "另选片段", true)
 check(chats.getDraft(discussionChat.id)?.quoteText == "另选片段" && chats.loadMessages(discussionChat.id).isEmpty())
 val freshDiscussion = chats.addDiscussionNote(null, discussionNote.id, null, null, null, false)
 check(chats.getDraft(freshDiscussion.id)?.selectedNoteIds == listOf(discussionNote.id) && chats.loadMessages(freshDiscussion.id).isEmpty())
 check(contextPrefix("a😀b", 2) == "a")
 check(contextPrefix("ae\u0301b", 2) == "a")

 val filed = notes.fileReply("fixture-new-reply", null, null, "Output", "回答正文")
 check(notes.fileReply("fixture-new-reply", null, null, "Output", "回答正文").id == filed.id)
 val withReply = notes.fileReply("fixture-append-reply", null, null, "", "追加回答", discussionNote)
 check(notes.fileReply("fixture-append-reply", null, null, "", "追加回答", discussionNote) == withReply)
 check(withReply.content == "原正文\n\n追加回答" && notes.revisions(discussionNote.id).single().content == "原正文")
 check(runCatching { notes.fileReply("fixture-stale-reply", null, null, "", "冲突", discussionNote) }.isFailure)
 check(notes.getNote(discussionNote.id) == withReply)
 jdbc.execSQL("CREATE TRIGGER reject_filed_reply BEFORE INSERT ON notes WHEN NEW.id='${discussionNote.id}' BEGIN SELECT RAISE(ABORT,'fixture'); END")
 check(runCatching { notes.fileReply("fixture-failed-reply", null, null, "", "失败", withReply) }.isFailure)
 check(notes.getNote(discussionNote.id) == withReply && notes.revisions(discussionNote.id).size == 1)
 jdbc.execSQL("DROP TRIGGER reject_filed_reply")

 val oldFolder = notes.createFolder("Previous draft")
 val nextFolder = notes.createFolder("Next draft")
 val root = Files.createTempDirectory("quality-closure-draft-").toFile()
 val source = File(root, "attachments/old-draft.txt").apply { parentFile.mkdirs(); writeText("保留附件原件") }
 val sourceBytes = source.readBytes()
 val attachment = DraftAttachment("retained-draft-file", source.name, "text/plain", source.absolutePath, source.length(), "保留附件原件")
 val oldSettings = com.dspro.android.data.ConversationSettings(false, "只用于保留的草稿", 0.5).encode()
 val previousTemporary = ChatDraft(0L, "未发送内容", quoteText = "草稿片段", selectedNoteIds = listOf(discussionNote.id), pendingAttachments = listOf(attachment), folderId = oldFolder.id)
 chats.saveTemporaryDraft(null, previousTemporary)
 jdbc.execSQL("CREATE TRIGGER reject_new_temporary BEFORE INSERT ON temporary_chat_drafts BEGIN SELECT RAISE(ABORT,'fixture'); END")
 check(runCatching { chats.startAnotherDraft(null, nextFolder.id, previousTemporary, "保留的草稿", oldSettings) }.isFailure)
 check(chats.getTemporaryDraft(null) == previousTemporary && chats.loadSessions().none { it.title == "保留的草稿" })
 jdbc.execSQL("DROP TRIGGER reject_new_temporary")
 val preserved = requireNotNull(chats.startAnotherDraft(null, nextFolder.id, previousTemporary, "保留的草稿", oldSettings))
 check(chats.getDraft(preserved.id) == previousTemporary.copy(sessionId = preserved.id, folderId = null) && chats.loadMessages(preserved.id).isEmpty())
 check(chats.findSession(preserved.id)?.let { it.folderId == oldFolder.id && it.generationSettings == oldSettings } == true)
 check(chats.getTemporaryDraft(null)?.folderId == nextFolder.id)
 check(runCatching { chats.startAnotherDraft(null, nextFolder.id, previousTemporary, "保留的草稿", null) }.isFailure)
 val retained = requireNotNull(chats.getDraft(preserved.id))
 val backup = BackupService(Context(root), database)
 val archive = Uri(File(root, "preserved.zip").absolutePath)
 backup.exportTo(archive)
 check(backup.inspect(archive).attachmentCount == 1 && chats.getDraft(preserved.id) == retained)
 chats.permanentlyDelete(listOf(preserved.id))
 backup.restore(archive)
 val restored = requireNotNull(chats.getDraft(preserved.id))
 val restoredAttachment = restored.pendingAttachments.single()
 check(restored == retained.copy(pendingAttachments = listOf(attachment.copy(localPath = restoredAttachment.localPath))))
 check(File(restoredAttachment.localPath).readBytes().contentEquals(sourceBytes))
 check(chats.findSession(preserved.id)?.let { it.folderId == oldFolder.id && it.generationSettings == oldSettings } == true)
 check(chats.loadMessages(preserved.id).isEmpty() && chats.getTemporaryDraft(null)?.folderId == nextFolder.id)
 chats.clearTemporaryDraft(null)
 chats.permanentlyDelete(listOf(preserved.id, discussionChat.id, freshDiscussion.id))
 notes.removeFixtureNote(filed.id)
 notes.removeFixtureNote(discussionNote.id)
 notes.deleteFolder(oldFolder.id)
 notes.deleteFolder(nextFolder.id)
 root.deleteRecursively()
 println("PASS: discussion merges drafts without messages, Unicode bounds, reply idempotence and rollback, preserved draft and new position commit atomically and survive ZIP restore")
}

private suspend fun verifyUnifiedVideoDeletion(schemaPath: String) = coroutineScope {
    val root = Files.createTempDirectory("unified-video-").toFile()
    try {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            val db = JdbcDatabase(connection)
            File(schemaPath).readText().split(';').map(String::trim).filter(String::isNotEmpty).forEach(db::execSQL)
            val database = NotesDatabase(Helper(db))
            val notes = NotesRepository(database, root)
            val covers = File(root, "collages").apply { mkdir() }
            val frame = File(covers, "cover_fixture.jpg").apply { writeText("synthetic frame") }
            val files = File(root, "chaos-media").apply { mkdir() }
            val original = File(files, "video.media").apply { writeText("synthetic original") }
            notes.createChaosEntry("video", "", "VIDEO", original.toURI().toString())
            val captured = requireNotNull(notes.getNote("video"))
            val payload = UnifiedNotePayload("完整视频标题", "这是完整导语。半句", "完整的视频正文", frame.path)
            check(notes.saveUnifiedDistill(captured, payload, "fixture-hash", "{}"))
            check(!notes.saveUnifiedDistill(captured, payload, "duplicate", "{}"))
            check(notes.getNote("video")?.let {
                it.distilledCollagePath == frame.path && it.content == payload.content &&
                    it.summary80 == "这是完整导语。" && it.distillStatus == "DONE"
            } == true)
            val backup = BackupService(Context(root), database)
            val archive = Uri(File(root, "single-frame.zip").path)
            check(backup.exportTo(archive).attachmentCount == 1)
            val running = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val task = launch {
                check(!notes.distillTasks.run("video") {
                    try {
                        running.complete(Unit)
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                })
            }
            running.await()
            val receipt = notes.moveNotesToTrash(listOf("video"), now = 1000)
            task.join()
            check(cancelled.isCompleted)
            check(notes.observeNote("video").first() == null && notes.observeTrash().first().single().isChaosEntry)
            check(frame.exists() && original.exists())
            notes.restoreNotes(receipt.keys, receipt)
            check(notes.observeNote("video").first()?.isChaosEntry == true)
            notes.moveNotesToTrash(listOf("video"), now = 1001)
            notes.cleanupTrash(now = 1000 + TRASH_RETENTION_MS)
            check(notes.getNote("video") != null && frame.exists())
            notes.cleanupTrash(now = 1001 + TRASH_RETENTION_MS)
            check(notes.getNote("video") == null && notes.observeTrash().first().isEmpty())
            check(!frame.exists() && !original.exists())

            backup.restore(archive)
            val restored = requireNotNull(notes.getNote("video"))
            val restoredPath = requireNotNull(UnifiedNotePayload.storedCoverPath(restored.distilledCollagePath, "VIDEO"))
            check(File(restoredPath).readText() == "synthetic frame" && restored.content == payload.content)
            notes.promoteChaosToFormal("video", null)
            val copy = notes.copyNote("video")
            notes.moveNoteToTrash("video")
            notes.permanentlyDelete("video")
            check(File(restoredPath).exists())
            notes.moveNoteToTrash(copy.id)
            notes.permanentlyDelete(copy.id)
            check(!File(restoredPath).exists())
        }
    } finally {
        root.deleteRecursively()
    }
    println("PASS: local video body and single-frame ZIP round trip, cancellation and deletion, shared cover ownership")
}

private suspend fun verifyChaosCaptureAndBackup(schemaPath: String) {
    val root = Files.createTempDirectory("chaos-backup-").toFile()
    try {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            val db = JdbcDatabase(connection)
            File(schemaPath).readText().split(';').map(String::trim).filter(String::isNotEmpty).forEach(db::execSQL)
            val database = NotesDatabase(Helper(db))
            val notes = NotesRepository(database)
            val dao = database.notesDao()
            val previews = File(root, "collages").apply { mkdir() }
            val collage = File(previews, "synthetic.jpg").apply { writeText("synthetic collage") }
            notes.createChaosEntry("chaos", "capture", "VIDEO", "content://example.invalid/source")
            check(notes.chaosEntries.first().single().id == "chaos")
            check(notes.observeNote("chaos").first()?.isChaosEntry == true)
            check(notes.notes.first().isEmpty() && notes.search("capture").first().isEmpty())
            check(dao.setChaosPreview("chaos", "content://example.invalid/source", collage.path) == 1)
            check(dao.setDistillStatus("chaos", "FAILED", "HTTP 429:限流") == 1)
            check(dao.saveDerived("chaos", "wrong body", "hash", "summary", "{}", true) == 0)
            check(dao.saveDerived("chaos", "capture", "hash", "summary", "{}", true) == 1)
            check(dao.setDistillStatus("chaos", "FAILED", "过期失败") == 0)
            notes.createChaosEntry("short", "东风", "TEXT", null)
            check(dao.setDistillStatus("short", "SKIPPED") == 1)
            notes.createChaosEntry("failed", "长网址原文", "LINK", null)
            check(dao.setDistillStatus("failed", "FAILED", "网络超时，请检查代理或节点") == 1)
            val linkCollage = File(previews, "link.jpg").apply { writeText("social collage") }
            val videoUrl = "https://b23.tv/fixture"
            // Historical v14 row before source metadata was populated.
            dao.upsert(NoteEntity("social", videoUrl, videoUrl, mediaType = "LINK", createdAt = 2,
                updatedAt = 2, isChaosEntry = true, distillStatus = "PENDING"))
            check(dao.setChaosLinkPreview("social", "stale text", linkCollage.path) == 0)
            check(dao.setChaosLinkPreview("social", videoUrl, linkCollage.path) == 1)
            check(dao.getNote("social")?.distilledCollagePath == linkCollage.path)
            check(dao.saveDerived("social", videoUrl, "hash", "链接提纯", "{}", true) == 1)
            val healedCard = notes.observeChaosCards().first().single { it.id == "social" }
            check(healedCard.previewText == "链接提纯" && healedCard.sourceUrl == videoUrl)
            check(dao.getNote("social")?.let { it.content == healedCard.previewText && it.sourceUrl == videoUrl } == true)
            val originalSource = "https://b23.tv/deep"
            val compiled = "## 核心结论\n\n合成结论"
            notes.createChaosEntry("deep", "合成分享 $originalSource", "LINK", null, titleOverride = SHARE_PENDING_TITLE)
            val pending = requireNotNull(dao.getNote("deep"))
            check(pending.title == SHARE_PENDING_TITLE && pending.distillStatus == "PENDING")
            check(pending.content == "合成分享" && pending.sourceUrl == originalSource)
            val compiledPayload = UnifiedNotePayload("合成标题", "合成结论。", compiled, null, originalSource)
            check(!notes.saveUnifiedDistill(pending.copy(title = "过期标题"), compiledPayload, "digest", "{}"))
            check(!notes.saveUnifiedDistill(pending.copy(content = "过期正文"), compiledPayload, "digest", "{}"))
            check(notes.saveUnifiedDistill(pending, compiledPayload, "digest", "{}"))
            check(dao.setDistillStatus("deep", "FAILED", "迟到的失败") == 0)
            val cancelUrl = "https://example.invalid/cancel"
            notes.createChaosEntry("cancel", cancelUrl, "LINK", null)
            check(dao.cancelDistill("cancel", "链接笔记") == 1)
            check("cancel" !in dao.pendingDistillIds())
            check(dao.setDistillStatus("cancel", "FAILED", "后台迟到的失败") == 0)
            check(dao.getNote("cancel")?.let { it.distillStatus == "NONE" && it.sourceUrl == cancelUrl } == true)
            check(dao.prepareDistillRetry("cancel", false) == 1 && "cancel" in dao.pendingDistillIds())
            notes.createChaosEntry("shared-short", "共享短文", "TEXT", null, titleOverride = SHARE_PENDING_TITLE)
            check(dao.setDistillStatus("shared-short", "SKIPPED", sharedTitle = "共享短文") == 1)
            check(dao.getNote("shared-short")?.title == "共享短文")
            notes.createChaosEntry("legacy-share", "旧版共享", "TEXT", null, titleOverride = LEGACY_SHARE_PENDING_TITLE)
            check(dao.setDistillStatus("legacy-share", "SKIPPED", sharedTitle = "旧版共享") == 1)
            check(dao.getNote("legacy-share")?.title == "旧版共享")
            val socialUrl = "https://www.xiaohongshu.com/explore/fixture"
            notes.createChaosEntry("foreground", socialUrl, "LINK", null)
            check(dao.setDistillStatus("foreground", NEEDS_FOREGROUND_EXTRACT) == 1)
            val audioContent = "合成录音的正文。"
            val audioSource = "content://fixture.invalid/private-recording"
            notes.createChaosEntry("audio", "", "AUDIO", audioSource)
            val audio = requireNotNull(dao.getNote("audio"))
            check(notes.saveUnifiedDistill(audio, UnifiedNotePayload("录音摘录", null, audioContent, null, null), "digest", "{}"))
            val backups = BackupService(Context(root), database)
            val zip = File(root, "chaos.zip")
            val uri = Uri(zip.path)
            backups.exportTo(uri)
            java.util.zip.ZipFile(zip).use { archive ->
                val manifest = archive.getInputStream(archive.getEntry("manifest.json")).bufferedReader().use { it.readText() }
                check("\"foregroundExtractRequired\":true" in manifest)
                check(NEEDS_FOREGROUND_EXTRACT !in manifest)
                val exportedAudio = JSONObject(manifest).getJSONObject("data").getJSONArray("notes").let { all ->
                    (0 until all.length()).map(all::getJSONObject).single { it.getString("id") == "audio" }
                }
                check(exportedAudio.getString("mediaType") == "TEXT" && exportedAudio.optBoolean("audioCapture"))
                check(exportedAudio.getString("content") == audioContent && audioSource !in manifest)
            }
            backups.restore(uri)
            check(dao.getNote("foreground")?.let {
                it.distillStatus == NEEDS_FOREGROUND_EXTRACT && it.content.isEmpty() && it.sourceUrl == socialUrl && it.distillError == null
            } == true)
            check(dao.getNote("deep")?.let {
                it.title == "合成标题" && it.content == compiled && it.contentHash == "digest" &&
                    it.summary80 == "合成结论。" && it.sourceUrl == originalSource && it.distillStatus == "DONE"
            } == true)
            check(dao.getNote("audio")?.let {
                it.mediaType == "AUDIO" && it.content == audioContent && it.localMediaUri == null
            } == true)
            val restored = notes.chaosEntries.first().single { it.id == "chaos" }
            check(restored.localMediaUri == null && restored.summary80 == "summary" && restored.distillStatus == "DONE" && restored.distillError == null)
            check(dao.getNote("short")?.let { it.distillStatus == "SKIPPED" && it.distillError == null } == true)
            check(dao.getNote("failed")?.let { it.distillStatus == "FAILED" && it.distillError == "网络超时，请检查代理或节点" } == true)
            check(dao.setDistillStatus("failed", "PENDING") == 1)
            check(dao.getNote("failed")?.distillError == null)
            check(File(requireNotNull(restored.distilledCollagePath)).readText() == "synthetic collage")
            // Older readers only accept archived previews on local IMAGE/VIDEO entries.
            check(dao.getNote("social")?.let {
                it.mediaType == "LINK" && it.content == "链接提纯" && it.summary80 == "链接提纯" && it.sourceUrl == videoUrl &&
                    it.distillStatus == "DONE" && it.distilledCollagePath == null
            } == true)
            notes.promoteChaosToFormal("chaos", null)
            check(notes.chaosEntries.first().none { it.id == "chaos" })
            check(notes.observeNote("chaos").first()?.isChaosEntry == false)
            check(notes.notes.first().single().id == "chaos")
            check(notes.search("capture").first().single().content == "capture")
            // Re-export after remapping the preview to the restore staging directory.
            check(backups.exportTo(uri).attachmentCount == 1)

            notes.createChaosEntry("copying", "共享媒体", "VIDEO", null)
            val collaboration = ChatRepository(database).getOrCreateNoteCollaborationSession("copying", null, null, "共享媒体")
            database.projectsDao().upsert(ProjectEntity("desk", "正式项目", createdAt = 1, updatedAt = 1))
            notes.promoteChaosToFormal("copying", "desk")
            check(dao.setChaosMedia("copying", "content://fixture/late-copy") == 1)
            check(dao.getNote("copying")?.let {
                !it.isChaosEntry && it.distillStatus == "NONE" && it.localMediaUri == "content://fixture/late-copy"
            } == true)
            check(ChatRepository(database).getLatestSessionByBoundNoteId("copying")?.let {
                it.id == collaboration.id && it.projectId == "desk"
            } == true)

            suspend fun trainingNote(id: String, title: String, body: String, time: Long, project: String? = null) {
                dao.upsert(NoteEntity(id, title, body, projectId = project, createdAt = time, updatedAt = time))
            }
            val history = "😀".repeat(150)
            trainingNote("current", "面拉", "当前笔记", 100, "desk")
            trainingNote("other-project", "面拉", "另一项目", 90)
            trainingNote("archived", "面拉", "已归档内容", 80, "desk")
            dao.setArchived("archived", 81, 81)
            trainingNote("older", "面拉", "先前内容", 10, "desk")
            trainingNote("latest", "训练复盘", "面拉 $history", 20, "desk")
            check(dao.ghostHistory("current", "desk", "面拉", "面拉") == "面拉 " + "😀".repeat(147))
            check(dao.ghostHistory("current", "desk", "面拉", "") == "先前内容")
            check(dao.ghostHistory("current", null, "面拉", "") == "另一项目")
            check(dao.ghostHistory("current", "desk", "%", "_") == null)
        }
    } finally {
        root.deleteRecursively()
    }
    println("PASS: chaos isolation, guarded derived writes, error and skipped state backup/restore, preview and same-record promotion")
}

fun main(args:Array<String>) = runBlocking {
 verifyEveryMigrationStart(args.single())
 verifyNoteCollaboration(args.single())
 verifyWorkspaceHarness(args.single())
 verifyAttachmentCapacity(args[0])
 verifyChaosCaptureAndBackup(args[0])
 verifyUnifiedVideoDeletion(args[0])
 verifyBoundedAttachmentCopy()
 verifyFolderScopeRules()
 println("PASS: deterministic folder split reserves legacy IDs, retains global IDs, and preserves orphan draft folder scope")
 verifyRoomFolderMigration(args.single())
 verifyMissingDraftFolderMigration(args.single())
 Class.forName("org.sqlite.JDBC")
 val connection=DriverManager.getConnection("jdbc:sqlite::memory:")
 val jdbc=JdbcDatabase(connection)
 File(args.single()).readText().split(';').filter { it.isNotBlank() }.forEach { jdbc.execSQL(it) }
 val database=NotesDatabase(Helper(jdbc))
 val notes=NotesRepository(database)
 val chats=ChatRepository(database)
 fun count(table:String)=connection.createStatement().use { it.executeQuery("SELECT COUNT(*) FROM `$table`").use { rs -> rs.next();rs.getInt(1) } }
 val sendFixture = chats.createSession(null, "draft transaction fixture")
 val pendingSend = ChatDraft(sendFixture.id, "unsent", quoteText = "retain quote")
 val sent = ChatMessage(479, Role.USER, "unsent", "12:00")
 chats.saveDraft(pendingSend)
 jdbc.execSQL("CREATE TRIGGER reject_sent_draft_delete BEFORE DELETE ON chat_drafts BEGIN SELECT RAISE(ABORT,'fixture'); END")
 check(runCatching { chats.appendGeneration(sendFixture.id, listOf(sent), clearDraftOnCommit = true) }.isFailure)
 check(chats.getDraft(sendFixture.id) == pendingSend && chats.loadMessages(sendFixture.id).isEmpty())
 jdbc.execSQL("DROP TRIGGER reject_sent_draft_delete")
 chats.appendGeneration(sendFixture.id, listOf(sent), clearDraftOnCommit = true)
 check(chats.getDraft(sendFixture.id) == null && chats.loadMessages(sendFixture.id).single().text == "unsent")
 chats.permanentlyDelete(listOf(sendFixture.id))
 println("PASS: sent messages and consumed existing draft commit or roll back together")

 verifyQualityClosureContent(notes, chats, jdbc, database)
 // v0.6.2: fixed local-time names and independent identity, never reply-driven renaming.
 check(conversationTimeTitle(0, java.time.ZoneId.of("UTC")) == "1970-01-01 00:00:00")
 check(conversationTimeTitle(0, java.time.ZoneId.of("Asia/Shanghai")) == "1970-01-01 08:00:00")
 val timeChat = chats.createSession(null)
 check(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}").matches(timeChat.title))
 val sameTimeA = chats.createSession(null, "2026-11-08 00:00:00")
 val sameTimeB = chats.createSession(null, "2026-11-08 00:00:00")
 check(sameTimeA.id != sameTimeB.id && sameTimeA.title == sameTimeB.title)
 chats.saveSession(timeChat.copy(title="should not rename"))
 check(chats.loadSessions().first { it.id == timeChat.id }.title == timeChat.title)
 chats.renameSession(timeChat.id, "手改标题")
 chats.saveSession(timeChat.copy(title="ignored reply title"))
 check(chats.loadSessions().first { it.id == timeChat.id }.title == "手改标题")
 chats.delete(listOf(timeChat.id, sameTimeA.id, sameTimeB.id), false, null)
 println("PASS: fixed timezone title, same-second independent IDs, replies preserve time/manual names")
 val folder=notes.createFolder("共同文件夹")
 val newId="new-note"
 check(notes.upsertNewNoteDraft(newId,"","",folder.id,null,false,false)==null)
 check(count("notes")==0)
 notes.setTags(newId,listOf("missing"));check(count("note_tags")==0)
 val saved=notes.upsertNewNoteDraft(newId,"","第一行\n第二行",folder.id,null,false,false)!!
 check(saved.content=="第一行\n第二行" && saved.folderId==folder.id)
 notes.saveVersion(newId,saved.content,"first")
 check(count("note_revisions")==1)
 check(notes.upsertNewNoteDraft(newId,"自动标题"," \n ",folder.id,null,false,false)!=null)
 check(count("notes")==1 && count("note_revisions")==1)
 val revisionToRename=notes.revisions(newId).single()
 notes.renameVersion(newId,revisionToRename.id,"正式名称")
 check(notes.revisions(newId).single().name=="正式名称")
 notes.removeFixtureNote(newId)
 check(count("notes")==0 && count("note_revisions")==0 && count("note_links")==0)
 notes.upsertNewNoteDraft("named","主动命名","",null,null,false,true)
 check(notes.getNote("named")?.title=="主动命名")
 val existing=notes.createNote(title="旧笔记",content="old")
 notes.updateNote(existing.id,"旧笔记","",null,false)
 check(notes.getNote(existing.id)!=null)

 // Folder scope is enforced at repository boundaries, and deleting a parent
 // promotes direct content and children without changing project ownership.
 database.projectsDao().upsert(ProjectEntity("scope-A","A",createdAt=1,updatedAt=1))
 database.projectsDao().upsert(ProjectEntity("scope-B","B",createdAt=1,updatedAt=1))
 val scopeA=notes.createFolder("A root",projectId="scope-A")
 val scopeB=notes.createFolder("B root",projectId="scope-B")
 val scopeChild=notes.createFolder("A child",projectId="scope-A",parentId=scopeA.id)
 check(runCatching { notes.createNote(title="invalid",folderId=scopeB.id,projectId="scope-A") }.isFailure)
 check(runCatching { notes.moveFolder(scopeA.id,scopeB.id) }.isFailure)
 check(runCatching { notes.moveFolder(scopeA.id,scopeChild.id) }.isFailure)
 check(runCatching { notes.moveFolder(scopeA.id,scopeA.id) }.isFailure)
 check(runCatching { notes.validateMoveDestination(null,"missing-target") }.isFailure)
 notes.setFolderArchived(scopeA.id,true)
 check(runCatching { notes.validateMoveDestination(scopeA.projectId,scopeChild.id) }.isFailure)
 notes.setFolderArchived(scopeA.id,false)
 notes.validateMoveDestination(scopeA.projectId,scopeChild.id)

 check(runCatching { chats.createSession("scope-A",folderId=scopeB.id) }.isFailure)
 val moveNote=notes.createNote(title="move fixture",projectId="scope-A")
 val moveChat=chats.createSession("scope-A")
 check(runCatching { notes.moveToFolder(moveNote.id,scopeB.id) }.isFailure)
 check(runCatching { chats.moveToFolder(moveChat.id,scopeB.id) }.isFailure)
 check(notes.getNote(moveNote.id)?.folderId==null)
 check(chats.loadSessions().single { it.id==moveChat.id }.folderId==null)
 notes.moveToFolder(moveNote.id,scopeChild.id)
 chats.moveToFolder(moveChat.id,scopeChild.id)
 check(notes.getNote(moveNote.id)?.folderId==scopeChild.id)
 check(chats.loadSessions().single { it.id==moveChat.id }.folderId==scopeChild.id)
 notes.moveToFolder(moveNote.id,null)
 chats.moveToFolder(moveChat.id,null)
 notes.removeFixtureNote(moveNote.id)
 chats.permanentlyDelete(listOf(moveChat.id))
 println("PASS: note and conversation moves revalidate same-project scope and preserve root after rejection")

 val directScoped=notes.createNote(title="direct",folderId=scopeA.id,projectId="scope-A")
 val childScoped=notes.createNote(title="child",folderId=scopeChild.id,projectId="scope-A")
 notes.deleteFolder(scopeA.id)
 check(notes.getNote(directScoped.id)?.let { it.projectId=="scope-A" && it.folderId==null }==true)
 check(notes.getNote(childScoped.id)?.let { it.projectId=="scope-A" && it.folderId==scopeChild.id }==true)
 check(notes.getFolder(scopeChild.id)?.let { it.projectId=="scope-A" && it.parentId==null }==true)
 println("PASS: repository rejects cross-project folders/cycles and deletion promotes direct content and child folders")

 println("PASS: actual note repository discards untouched blank drafts, retains history on clearing, renames manual versions, and preserves named/existing empty notes")

 val root=Files.createTempDirectory("dspro019-data").toFile()
 val attachment=File(root,"attachments/photo.png").apply { parentFile.mkdirs();writeBytes(byteArrayOf(1,3,5,7)) }
 val draft=ChatDraft(0L,"还没发送",quoteText="引用",selectedNoteIds=listOf("named"),pendingAttachments=listOf(DraftAttachment("img","photo.png","image/png",attachment.absolutePath,4)),folderId=folder.id)
 chats.saveTemporaryDraft(null,draft)
 check(count("chat_sessions")==0 && chats.getTemporaryDraft(null)==draft)
 database.projectsDao().upsert(ProjectEntity("p","Project",createdAt=1,updatedAt=1))
 val projectFolder=notes.createFolder("项目目录",projectId="p")
 chats.saveTemporaryDraft("p",draft.copy(text="独立项目草稿",selectedNoteIds=emptyList(),folderId=projectFolder.id))
 check(chats.getTemporaryDraft(null)?.text=="还没发送" && chats.getTemporaryDraft("p")?.text=="独立项目草稿")

 val deletingProject=ProjectEntity("delete-project","待删项目",createdAt=1,updatedAt=1)
 database.projectsDao().upsert(deletingProject)
 val deleteRoot=notes.createFolder("待删根",projectId=deletingProject.id)
 val deleteChild=notes.createFolder("待删子目录",projectId=deletingProject.id,parentId=deleteRoot.id)
 val deleteNote=notes.createNote(title="待迁移笔记",folderId=deleteChild.id,projectId=deletingProject.id)
 val deleteChat=chats.createSession(deletingProject.id,"待迁移对话",deleteChild.id)
 database.memoryDao().upsert(MemoryEntity("delete-memory",deletingProject.id,"合成记忆",createdAt=1))
 chats.saveTemporaryDraft(deletingProject.id,ChatDraft(0,"未发送",folderId=deleteChild.id))
 val projectRepository=ProjectsRepository(database)
 check(runCatching { projectRepository.delete(deletingProject.id) }.isFailure)
 check(projectRepository.get(deletingProject.id)!=null && notes.getNote(deleteNote.id)?.projectId==deletingProject.id)
 check(chats.getTemporaryDraft(deletingProject.id)?.text=="未发送")
 chats.clearTemporaryDraft(deletingProject.id)
 chats.saveTemporaryDraft(deletingProject.id,ChatDraft(0,folderId=deleteChild.id))
 projectRepository.delete(deletingProject.id)
 check(projectRepository.get(deletingProject.id)==null)
 check(notes.getNote(deleteNote.id)?.let { it.projectId==null && it.folderId==deleteChild.id }==true)
 check(chats.loadSessions().first { it.id==deleteChat.id }.let { it.projectId==null && it.folderId==deleteChild.id })
 check(notes.getFolder(deleteRoot.id)?.let { it.projectId==null && it.parentId==null }==true)
 check(notes.getFolder(deleteChild.id)?.let { it.projectId==null && it.parentId==deleteRoot.id }==true)
 check(chats.getTemporaryDraft(deletingProject.id)==null && database.memoryDao().activeForProject(deletingProject.id).isEmpty())
 println("PASS: project deletion blocks content drafts, clears empty drafts, moves content and folder trees global, and deletes project memories")
 chats.permanentlyDelete(listOf(deleteChat.id))
 notes.deleteFolder(deleteRoot.id)
 notes.moveNoteToTrash(deleteNote.id)
 notes.permanentlyDelete(deleteNote.id)

 // Synthetic knowledge scope, stable IDs, exclusions, immutable retry snapshots, and memory scope.
 val projectsRepo = ProjectsRepository(database)
 val knowledgeProject = projectsRepo.create("知识库合成项目")
 val knowledgeFolder = requireNotNull(knowledgeProject.knowledgeFolderId)
 notes.renameFolder(knowledgeFolder,"知识库重命名")
 check(projectsRepo.get(knowledgeProject.id)?.knowledgeFolderId==knowledgeFolder)
 val knowledgeParent=notes.createFolder("知识库父目录",knowledgeProject.id)
 notes.moveFolder(knowledgeFolder,knowledgeParent.id)
 notes.deleteFolder(knowledgeParent.id)
 check(projectsRepo.get(knowledgeProject.id)?.knowledgeFolderId==null)
 check(notes.getFolder(knowledgeFolder)!=null)
 projectsRepo.setKnowledge(knowledgeProject.id,knowledgeFolder,emptySet())
 val childKnowledge = notes.createFolder("资料", knowledgeProject.id, knowledgeFolder)
 val knowledgeNote = notes.createNote(title="来源", content="原始知识正文", folderId=childKnowledge.id, projectId=knowledgeProject.id)
 val otherNote = notes.createNote(title="不在知识库", content="不应读取", projectId=knowledgeProject.id)
 val service = ContextSnapshotService(notes)
 val frozen = service.build(knowledgeProject.id, emptyList())
 check(frozen.notes.single().id==knowledgeNote.id && frozen.knowledgeManifest!!.contains("已读取"))
 notes.updateNote(knowledgeNote.id,"改名后","更新正文",childKnowledge.id,false)
 check(service.decode(service.encode(frozen)).notes.single().content=="原始知识正文")
 val selectedMarkdown = "**尚未保存的选区😀**"
 val editorSnapshot = service.build(knowledgeProject.id, emptyList(), includeKnowledge = false,
     capturedNote = knowledgeNote.copy(content = selectedMarkdown))
 val restoredEditorSnapshot = service.decode(service.encode(editorSnapshot))
 check(restoredEditorSnapshot.notes.single().content == selectedMarkdown && restoredEditorSnapshot.knowledgeManifest == null)
 check(notes.getNote(knowledgeNote.id)?.content == "更新正文")
 val longCapture = "字".repeat(ContextSnapshotService.PER_NOTE_CAP) + "😀"
 val cappedCapture = service.build(knowledgeProject.id, emptyList(), includeKnowledge = false,
     capturedNote = knowledgeNote.copy(content = longCapture)).notes.single()
 check(cappedCapture.truncated && cappedCapture.originalLength == longCapture.length &&
     cappedCapture.content.length == ContextSnapshotService.PER_NOTE_CAP)
 projectsRepo.setKnowledge(knowledgeProject.id,knowledgeFolder,setOf(childKnowledge.id))
 check(service.build(knowledgeProject.id,emptyList()).notes.isEmpty())
 projectsRepo.setKnowledge(knowledgeProject.id,knowledgeFolder,emptySet())
 notes.deleteFolder(knowledgeFolder)
 check(projectsRepo.get(knowledgeProject.id)?.knowledgeFolderId==null)
 check(service.build(knowledgeProject.id,emptyList()).knowledgeManifest==null)
 val memoryRepo=MemoryRepository(database)
 val globalMemory=memoryRepo.add(null,"GLOBAL_SYNTHETIC")
 val projectMemory=memoryRepo.add(knowledgeProject.id,"PROJECT_SYNTHETIC")
 check(memoryRepo.active(null).map{it.id}==listOf(globalMemory.id))
 check(memoryRepo.active(knowledgeProject.id).map{it.id}==listOf(projectMemory.id))
 memoryRepo.setEnabled(projectMemory.id,false)
 check(memoryRepo.active(knowledgeProject.id).isEmpty())
 memoryRepo.delete(globalMemory.id)
 projectsRepo.delete(knowledgeProject.id)
 notes.removeFixtureNote(knowledgeNote.id); notes.removeFixtureNote(otherNote.id)
 notes.deleteFolder(childKnowledge.id)
 println("PASS: new project auto-association, descendants, exclusions, fixed knowledge retry text, unlink on deletion without recreation, global/project enabled memory isolation")

 val ownedNote=notes.createNote(title="附件版本",content="![img {bugu-width=60%}](attachment:owned-a)")
 notes.addNoteAttachment(AttachmentEntity("owned-a","note",ownedNote.id,"photo.png","image/png",attachment.absolutePath,4,createdAt=1))
 notes.saveVersion(ownedNote.id,ownedNote.content,"正式","manual")
 notes.updateNote(ownedNote.id,"附件版本","已移除当前引用",null,false)
 check(notes.noteAttachments(ownedNote.id).first().single().localPath==attachment.absolutePath && attachment.isFile)
 val copy=notes.copyNote(ownedNote.id)
 val copyAttachment=notes.noteAttachments(copy.id).first().single()
 check(copyAttachment.id!="owned-a" && copyAttachment.localPath==attachment.absolutePath)
 check(notes.revisions(copy.id).single().content == "![img {bugu-width=60%}](attachment:${copyAttachment.id})")
 notes.removeFixtureNote(ownedNote.id)
 check(attachment.isFile && notes.noteAttachments(copy.id).first().isNotEmpty())
 println("PASS: current removal and original deletion retain version/copy attachment bytes; copied history rewrites stable IDs")
 val orphanFiles = (1..5).map { index ->
     val file = File(attachment.parentFile, "orphan-$index.bin")
     java.io.RandomAccessFile(file, "rw").use { it.setLength(22L * 1024 * 1024) }
     val owner = notes.createNote(title = "Deleted attachment owner $index")
     notes.addNoteAttachment(AttachmentEntity("orphan-$index", "note", owner.id, file.name, "application/octet-stream", file.absolutePath, file.length(), createdAt = 1))
     notes.removeFixtureNote(owner.id)
     file
 }
 val reachableBackup = BackupService(Context(root), database)
 val reachableUri = Uri(File(root, "reachable-attachments.zip").absolutePath)
 try {
     reachableBackup.exportTo(reachableUri)
     val summary = reachableBackup.inspect(reachableUri)
     check(summary.attachmentCount == 1 && summary.counts.getValue("attachments") == 1)
     check(orphanFiles.all { it.length() == 22L * 1024 * 1024 })
     check(attachment.readBytes().contentEquals(byteArrayOf(1, 3, 5, 7)))
 } finally {
     orphanFiles.forEach { it.delete() }
 }
 println("PASS: unowned attachment rows and 110 MiB of files are excluded; shared and versioned bytes remain in backup")
 notes.removeFixtureNote(copy.id)

 val linkProjectA = projectsRepo.create("Links A")
 val linkProjectB = projectsRepo.create("Links B")
 val linkSource = notes.createNote(title = "Link source", content = "[[Scoped title]]", projectId = linkProjectA.id)
 val linkTargetA = notes.createNote(title = "Scoped title", projectId = linkProjectA.id)
 val linkTargetB = notes.createNote(title = "Scoped title", projectId = linkProjectB.id)
 check(notes.observeLinksFrom(linkSource.id).first().single().toNoteId == linkTargetA.id)
 check(notes.backlinks(linkTargetA.id).single().fromNoteId == linkSource.id)
 check(notes.backlinks(linkTargetB.id).isEmpty())
 connection.prepareStatement("UPDATE note_links SET toNoteId=? WHERE fromNoteId=?").use {
     it.setString(1, linkTargetB.id); it.setString(2, linkSource.id); it.executeUpdate()
 }
 check(notes.observeLinksFrom(linkSource.id).first().single().toNoteId == linkTargetA.id)
 notes.moveToProject(linkSource.id, linkProjectB.id)
 check(notes.observeBacklinks(linkTargetA.id).first().isEmpty())
 check(notes.backlinks(linkTargetB.id).single().fromNoteId == linkSource.id)
 notes.removeFixtureNote(linkTargetB.id)
 check(notes.observeLinksFrom(linkSource.id).first().single().toNoteId == null)
 val newTargetB = notes.importMarkdown("Scoped title", "Replacement", linkProjectB.id, null)
 check(notes.observeLinksFrom(linkSource.id).first().single().toNoteId == newTargetB.id)
 println("PASS: wiki links resolve within the source project, including legacy rows, moves, deletion and replacement")

 val firstMessages=listOf(ChatMessage(101,Role.USER,"首条消息","12:00"),ChatMessage(102,Role.ASSISTANT,"回答","12:00",sources=listOf(Source("真实网页","example.org","","摘要","https://example.org/a")),queries=listOf("测试问题")))
 check(runCatching{chats.commitTemporaryChat(null,folder.id,"title",emptyList())}.isFailure)
 jdbc.execSQL("CREATE TRIGGER reject_assistant BEFORE INSERT ON chat_messages WHEN NEW.role='assistant' BEGIN SELECT RAISE(ABORT,'forced failure'); END")
 check(runCatching{chats.commitTemporaryChat(null,folder.id,"title",firstMessages)}.isFailure)
 check(count("chat_sessions")==0 && count("chat_messages")==0 && chats.getTemporaryDraft(null)?.text==draft.text)
 jdbc.execSQL("DROP TRIGGER reject_assistant")
 val committed=chats.commitTemporaryChat(null,folder.id,"真实对话",firstMessages)
 check(chats.loadMessages(committed.id).first{it.id==102L}.sources.single().url=="https://example.org/a")
 val failedAnswer=firstMessages[1].copy(text="部分回答",status=MsgStatus.STOPPED,error="合成错误")
 chats.saveSession(committed.copy(messages=listOf(firstMessages[0],failedAnswer)))
 val reloadedFailed=chats.loadMessages(committed.id).first{it.id==102L}
 check(reloadedFailed.text=="部分回答" && reloadedFailed.status==MsgStatus.STOPPED && reloadedFailed.error=="合成错误")
 chats.saveSession(committed)
 check(count("chat_sessions")==1 && count("chat_messages")==2 && chats.getTemporaryDraft(null)==null)
 check(committed.folderId==folder.id && chats.loadSessions().single().folderId==folder.id)
 println("PASS: actual chat repository keeps unsent drafts outside sessions, isolates scopes, rolls back failed first send, and commits once atomically")

 val inFolder=notes.createNote(title="Folder note",content="body",folderId=folder.id)
 val search=WorkspaceSearchService(notes,chats)
 check(search.search(null,"真实",folderId=folder.id).first().any{it.kind=="chat" && it.sessionId==committed.id})
 check(search.search(null,"首条",folderId=folder.id).first().any{it.kind=="message" && it.messageId==101L})
 check(search.search(null,"真实",folderId="other").first().isEmpty())
 check(search.search(null,"真实",tagId="tag",folderId=folder.id).first().isEmpty())
 val searchProject = ProjectsRepository(database).create("search-project")
 val searchParent = notes.createFolder("search-parent", searchProject.id)
 val searchChild = notes.createFolder("search-match", searchProject.id, searchParent.id)
 val searchTwin = notes.createFolder("search-match", searchProject.id)
 val foreignMatch = notes.createFolder("search-match")
 val foundFolders = search.search(searchProject.id,"search-match").first().filter { it.kind == "folder" }
 check(foundFolders.map { it.folderId }.toSet() == setOf(searchChild.id, searchTwin.id))
 check(foundFolders.first { it.folderId == searchChild.id }.snippet.contains("search-parent / search-match"))
 check(search.search(searchProject.id,"search-match",tagId="tag").first().none { it.kind == "folder" })
 check(search.search(searchProject.id,"").first().isEmpty())
 check(search.search(searchProject.id,"%_'[]").first().none { it.kind == "folder" })
 check(search.availableFolder(searchProject.id, searchChild.id))
 check(!search.availableFolder(null, searchChild.id))
 notes.setFolderArchived(searchParent.id, true)
 check(!search.availableFolder(searchProject.id, searchChild.id))
 check(search.search(searchProject.id,"search-match").first().none { it.folderId == searchChild.id })
 notes.setFolderArchived(searchParent.id, false)
 notes.deleteFolder(searchChild.id)
 check(!search.availableFolder(searchProject.id, searchChild.id))
 check(search.search(null,"search-match").first().any { it.folderId == foreignMatch.id })
 val missingParent = FolderEntity("missing-parent-leaf", "leaf", projectId = searchProject.id, parentId="absent")
 check(folderPath(missingParent.id, searchProject.id, listOf(missingParent)) == null)
 val cycle = listOf(missingParent.copy(id="a",parentId="b"),missingParent.copy(id="b",parentId="a"))
 check(folderPath("a",searchProject.id,cycle) == null)
 println("PASS: folder search has full paths, scope/tag isolation, archived ancestors, deletion and broken-tree rejection")
 println("PASS: real workspace search filters conversation titles/messages by shared folder and limits tag search to notes")
 val originalNote = notes.getNote(inFolder.id)!!
 notes.archive(inFolder.id);check(notes.archivedNotes.first().any{it.id==inFolder.id});check(notes.notes.first().none{it.id==inFolder.id})
 notes.unarchive(inFolder.id)
 val restoredArchive = notes.getNote(inFolder.id)!!
 check(restoredArchive.archivedAt == null && restoredArchive.updatedAt >= originalNote.updatedAt)
 check(restoredArchive.content == originalNote.content && restoredArchive.folderId == originalNote.folderId && restoredArchive.projectId == originalNote.projectId)
 notes.archive(inFolder.id)
 chats.archive(committed.id);check(chats.archivedSessions.first().any{it.id==committed.id})
 chats.trash(listOf(committed.id));check(chats.archivedSessions.first().none{it.id==committed.id});check(chats.trashedSessions.first().single().id==committed.id)
 chats.restore(committed.id);check(chats.loadSessions().single().folderId==folder.id)
 notes.deleteFolder(folder.id)
 check(notes.getNote(inFolder.id)?.folderId==null && chats.loadSessions().single().folderId==null && chats.getTemporaryDraft("p")?.folderId==projectFolder.id)
 notes.moveNoteToTrash(inFolder.id);check(notes.observeTrash().first().any{it.id==inFolder.id});notes.restoreNote(inFolder.id);check(notes.getNote(inFolder.id)?.deletedAt==null)
 println("PASS: shared folder deletion retains notes/chats/drafts; archive/trash/restore preserve real records")

 // Orphan project drafts are recovered one at a time without recreating empty conversations.
 database.notesDao().moveFoldersToProject("p",null)
 database.projectsDao().delete("p")
 check(chats.getTemporaryDraft(null)?.text=="独立项目草稿")
 chats.commitTemporaryChat(null,null,"恢复草稿",listOf(ChatMessage(103,Role.USER,"恢复后发送","12:01")))
 check(chats.getTemporaryDraft(null)==null)

 verifyBackupRoundTrips(root,attachment,draft,committed.id,connection,jdbc,database,notes,chats)
 root.deleteRecursively();connection.close()
}

private suspend fun verifyNoteCollaboration(schema: String) {
    val statements = File(schema).readText().split(';').filter { it.isNotBlank() }
    val root = Files.createTempDirectory("note-collaboration-backup-").toFile()
    try {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            val jdbc = JdbcDatabase(connection)
            statements.forEach(jdbc::execSQL)
            val database = NotesDatabase(Helper(jdbc))
            val notes = NotesRepository(database)
            val chats = ChatRepository(database)
            val folder = notes.createFolder("collaboration folder")
            database.projectsDao().upsert(ProjectEntity("p", "Project", createdAt = 1, updatedAt = 1))
            val projectFolder = notes.createFolder("destination", projectId = "p")
            val draft = ChatDraft(0L, "independent draft", folderId = folder.id)
            chats.saveTemporaryDraft(null, draft)
            val firstMessages = listOf(
                ChatMessage(7101L, Role.USER, "internal collaboration match", "12:00"),
                ChatMessage(7102L, Role.ASSISTANT, "internal collaboration reply", "12:00"),
            )
            jdbc.execSQL("CREATE TRIGGER reject_assistant BEFORE INSERT ON chat_messages WHEN NEW.role='assistant' BEGIN SELECT RAISE(ABORT,'forced failure'); END")
            val blankEditor = NoteEntity("blank-collaboration", "无标题笔记", "", folder.id, createdAt = 1, updatedAt = 1)
            check(runCatching { chats.commitEditorChat(blankEditor, true, 0L, firstMessages) }.isFailure)
            check(notes.getNote(blankEditor.id) == null && chats.getLatestSessionByBoundNoteId(blankEditor.id) == null)
            check(database.chatDao().sessionIdsBoundToNote(blankEditor.id).isEmpty() && chats.getTemporaryDraft(null) == draft)
            jdbc.execSQL("DROP TRIGGER reject_assistant")
            val editorChat = chats.commitEditorChat(blankEditor, true, 0L, firstMessages)
            check(editorChat.boundNoteId == blankEditor.id && notes.getNote(blankEditor.id)?.content == "")
            check(notes.upsertNewNoteDraft(blankEditor.id, blankEditor.title, "", folder.id, null, false, false) != null)
            val reopened = ChatRepository(database)
            check(reopened.getLatestSessionByBoundNoteId(blankEditor.id)?.id == editorChat.id)
            check(reopened.getOrCreateNoteCollaborationSession(blankEditor.id, null, folder.id, "renamed").id == editorChat.id)
            check(reopened.loadMessages(editorChat.id).map { it.text } == firstMessages.map { it.text })
            check(chats.getTemporaryDraft(null)?.text == draft.text)
            check(chats.loadSessions().isEmpty() && chats.activeSessions.first().isEmpty())
            val workspaceSearch = WorkspaceSearchService(notes, chats)
            check(workspaceSearch.search(null, "AI 协作").first().isEmpty())
            check(workspaceSearch.search(null, "internal collaboration match", folderId = folder.id).first().isEmpty())
            check(notes.folderDeletionSummary(folder.id).chatCount == 0)
            val generating = ChatMessage(7103L, Role.ASSISTANT, "", "12:01", status = MsgStatus.THINKING, attemptId = "editor-attempt")
            chats.commitEditorChat(blankEditor, false, editorChat.id, listOf(generating))
            check(reopened.writeGeneration(editorChat.id, "editor-attempt", generating.copy(status = MsgStatus.STREAMING, text = "partial")))
            val nextTopic = reopened.resetNoteCollaboration(blankEditor.id, editorChat.id)
            check(nextTopic.id != editorChat.id && reopened.getLatestSessionByBoundNoteId(blankEditor.id)?.id == nextTopic.id)
            check(reopened.loadMessages(nextTopic.id).isEmpty() && reopened.loadMessages(editorChat.id).size == 3)
            check(!reopened.writeGeneration(editorChat.id, "editor-attempt", generating.copy(status = MsgStatus.DONE)))
            check(runCatching { reopened.resetNoteCollaboration(blankEditor.id, editorChat.id) }.isFailure)
            check(reopened.trashedSessions.first().isEmpty() && reopened.archivedSessions.first().isEmpty())
            notes.moveToProject(blankEditor.id, "p")
            notes.moveToFolder(blankEditor.id, projectFolder.id)
            check(reopened.findSession(nextTopic.id)?.let { it.projectId == "p" && it.folderId == projectFolder.id } == true)
            val collaborationArchive = Uri(File(root, "collaboration.zip").absolutePath)
            BackupService(Context(root), database).exportTo(collaborationArchive)
            DriverManager.getConnection("jdbc:sqlite::memory:").use { restored ->
                val restoredSqlite = JdbcDatabase(restored)
                statements.forEach(restoredSqlite::execSQL)
                val restoredDatabase = NotesDatabase(Helper(restoredSqlite))
                val restoredContext = Context(File(root, "collaboration-restore").apply { mkdirs() })
                BackupService(restoredContext, restoredDatabase).restore(collaborationArchive)
                val restoredChats = ChatRepository(restoredDatabase)
                check(restoredChats.getLatestSessionByBoundNoteId(blankEditor.id)?.id == nextTopic.id)
                check(restoredChats.findSession(editorChat.id)?.deleted == true && restoredChats.loadMessages(editorChat.id).size == 3)
            }
            notes.moveNoteToTrash(blankEditor.id)
            notes.restoreNote(blankEditor.id)
            check(reopened.getLatestSessionByBoundNoteId(blankEditor.id)?.id == nextTopic.id)
            notes.permanentlyDelete(blankEditor.id)
            check(notes.getNote(blankEditor.id) != null)
            notes.moveNoteToTrash(blankEditor.id)
            notes.permanentlyDelete(blankEditor.id)
            check(chats.findSession(editorChat.id) == null && chats.findSession(nextTopic.id) == null && chats.loadMessages(editorChat.id).isEmpty())
            check(notes.getNote(blankEditor.id) == null)
            println("PASS: blank editor send rolls back cleanly; note keeps one active topic, background updates, private search and list behavior, backup restores bindings, and note deletion clears all topics")
        }
    } finally {
        root.deleteRecursively()
    }
}

private suspend fun NotesRepository.removeFixtureNote(id: String) {
    moveNoteToTrash(id)
    permanentlyDelete(id)
}
