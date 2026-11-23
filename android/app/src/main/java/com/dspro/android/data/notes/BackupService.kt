package com.dspro.android.data.notes

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.Dispatchers
import com.dspro.android.data.ConversationSettings
import kotlinx.coroutines.withContext
import java.util.UUID

 data class BackupSummary(val version: Int, val counts: Map<String, Int>, val attachmentCount: Int = 0)

/** Full local user data archive. API configuration lives in secure preferences and is intentionally excluded. */
class BackupService(private val context: Context, private val database: NotesDatabase) {
    private val tables = backupTables

    suspend fun exportTo(uri: Uri): BackupSummary = withContext(Dispatchers.IO) {
      database.withTransaction {
        val payload = prepareBackupPayload(database, File(context.filesDir, "attachments"))
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open backup destination")
        BackupZipCodec.write(output, payload.manifest, payload.files)
        BackupSummary(1, payload.counts, payload.files.size)
      }
    }

    suspend fun inspect(uri: Uri): BackupSummary = withContext(Dispatchers.IO) { readArchive(uri).let { (root, files) -> summary(root).copy(attachmentCount = files.size) } }

    suspend fun restore(uri: Uri): BackupSummary = withContext(Dispatchers.IO) {
        val (root, files) = readArchive(uri)
        val summary = summary(root).copy(attachmentCount = files.size)
        val db = database.openHelper.writableDatabase
        val attachmentDir = File(context.filesDir, "attachments").apply { mkdirs() }
        val incomingDir = File(attachmentDir, ".restore-${UUID.randomUUID()}").apply { mkdirs() }
        val data = root.getJSONObject("data")
        val notes = data.getJSONArray("notes")
        val covers = (0 until notes.length()).mapNotNull { index ->
            notes.getJSONObject(index).optNullableString("singleFrameCoverArchivePath")
        }.toSet()
        val staged = mutableMapOf<String, File>()
        try {
            files.forEach { (archivePath, bytes) ->
                val id = archivePath.substringAfter("files/").removeSuffix(".bin")
                require(id.matches(Regex("f[0-9]{6}")))
                val stage = File(incomingDir, if (archivePath in covers) "cover_$id.bin" else "$id.bin")
                stage.writeBytes(bytes); staged[archivePath] = stage
            }
            database.withTransaction {
                tables.asReversed().forEach { db.execSQL("DELETE FROM `$it`") }
                tables.forEach { table ->
                    val rows = data.getJSONArray(table)
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        if (table == "chat_messages") sanitizeBackupGenerationState(row)
                        val columns = db.query("PRAGMA table_info(`$table`)").use { c -> buildSet { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) } }
                        val values = ContentValues()
                        row.keys().forEach { key -> if (key in columns) putJson(values, key, row.opt(key)) }
                        if (table == "notes") {
                            values.putNull("localMediaUri")
                            if (row.optBoolean("audioCapture")) values.put("mediaType", "AUDIO")
                            val legacyPreview = row.optNullableString("mediaPreviewArchivePath")
                            val singleFrame = row.optNullableString("singleFrameCoverArchivePath")
                            val preview = (singleFrame ?: legacyPreview)?.let(staged::getValue)
                            if (preview == null) values.putNull("distilledCollagePath")
                            else values.put("distilledCollagePath", preview.absolutePath)
                            if (row.optString("distillStatus") == "PENDING") {
                                values.put("distillStatus", "FAILED")
                                values.put("distillError", "整理已中断，请重试")
                            }
                            if (row.optBoolean("foregroundExtractRequired")) {
                                values.put("distillStatus", NEEDS_FOREGROUND_EXTRACT)
                                values.putNull("distillError")
                            }
                        }
                        if (table == "attachments") {
                            val archivePath = row.optNullableString("archivePath")
                            values.put("localPath", archivePath?.let(staged::getValue)?.absolutePath.orEmpty())
                        }
                        if (table == "chat_drafts" || table == "temporary_chat_drafts") {
                            val list = JSONArray(row.optString("pendingAttachmentsJson", "[]"))
                            for (j in 0 until list.length()) {
                                val item = list.getJSONObject(j)
                                val archivePath = item.optNullableString("archivePath")
                                item.put("localPath", archivePath?.let(staged::getValue)?.absolutePath.orEmpty())
                                item.remove("archivePath")
                            }
                            values.put("pendingAttachmentsJson", list.toString())
                        }
                        if (table == "chat_messages") {
                            val rawSnapshot = row.optNullableString("contextSnapshot")
                            if (rawSnapshot != null) {
                                ContextSnapshotService.decodeJson(rawSnapshot)
                                val snapshot = JSONObject(rawSnapshot)
                                val archivePath = snapshot.optNullableString("imagePath")
                                if (archivePath != null) snapshot.put("imagePath", staged.getValue(archivePath).absolutePath)
                                values.put("contextSnapshot", snapshot.toString())
                            }
                        }
                        check(db.insert(table, 0, values) >= 0) { "Could not restore $table record" }
                    }
                }
                if (root.optInt("databaseVersion") == 11) bindLegacyNoteCollaborations(db)
                staged.values.forEach { check(it.isFile) { "Could not stage attachment" } }
            }
        } catch (e: Exception) {
            incomingDir.deleteRecursively()
            throw e
        }
        // The DB now points at incomingDir. Cleanup is best-effort and must never roll back/delete committed files.
        AttachmentTransfers.clearReservations(database)
        runCatching { attachmentDir.listFiles()?.filter { it != incomingDir }?.forEach { it.deleteRecursively() } }
        summary
    }

    private fun readArchive(uri: Uri): Pair<JSONObject, Map<String, ByteArray>> {
        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open backup file")
        val entries = BackupZipCodec.read(input)
        val manifest = entries["manifest.json"] ?: error("Backup manifest missing")
        val root = JSONObject(String(manifest, Charsets.UTF_8))
        require(root.optString("format") == "dspro-user-backup" && root.optInt("version") == 1 && root.optInt("databaseVersion") in 6..NotesDatabase.SCHEMA_VERSION) { "Unsupported backup format or database version" }
        val data = root.getJSONObject("data")
        val databaseVersion = root.optInt("databaseVersion")
        if (databaseVersion == 6) {
            data.put("temporary_chat_drafts", JSONArray())
            val notes = data.getJSONArray("notes")
            for (i in 0 until notes.length()) notes.getJSONObject(i).put("archivedAt", JSONObject.NULL)
            val sessions = data.getJSONArray("chat_sessions")
            for (i in 0 until sessions.length()) sessions.getJSONObject(i).apply {
                put("folderId", JSONObject.NULL)
                put("deletedAt", JSONObject.NULL)
            }
        }
        if (databaseVersion < 11) data.put("note_reminders", JSONArray())
        tables.forEach { table -> require(data.opt(table) is JSONArray && data.getJSONArray(table).length() <= 200000) { "Invalid $table records" } }
        val allowed = tables.toSet()
        require(data.keys().asSequence().all { it in allowed }) { "Unexpected data table" }
        if (databaseVersion < 9) normalizeLegacyFolders(data)
        if (databaseVersion < 10) {
            val projects = data.getJSONArray("projects")
            for (i in 0 until projects.length()) projects.getJSONObject(i).put("knowledgeFolderId", JSONObject.NULL).put("knowledgeExcludedIdsJson", "[]")
        }
        val sessions = data.getJSONArray("chat_sessions")
        for (i in 0 until sessions.length()) ConversationSettings.decode(sessions.getJSONObject(i).optNullableString("generationSettings"))
        val reminders = data.getJSONArray("note_reminders")
        val noteIds = data.getJSONArray("notes").let { notes ->
            (0 until notes.length()).map { notes.getJSONObject(it).getString("id") }.toSet()
        }
        val activeCollaborationNotes = mutableSetOf<String>()
        for (i in 0 until sessions.length()) {
            val row = sessions.getJSONObject(i)
            if (databaseVersion < 12) row.remove("boundNoteId")
            val noteId = row.optNullableString("boundNoteId") ?: continue
            require(noteId in noteIds) { "协作对话引用的笔记不存在" }
            require(row.optNullableString("deletedAt") != null || activeCollaborationNotes.add(noteId)) {
                "同一笔记有多个活动协作话题"
            }
        }
        val reminderIds = mutableSetOf<String>()
        for (i in 0 until reminders.length()) {
            val row = reminders.getJSONObject(i)
            val id = row.getString("id")
            val days = row.optInt("weekdays", -1)
            val date = row.optNullableString("date")
            require(id.isNotBlank() && id.length <= 80 && reminderIds.add(id) && row.getString("noteId") in noteIds)
            require(row.getString("revision").length in 1..80 && row.getString("text").length in 1..240)
            require(row.optInt("enabled", -1) in 0..1 && row.optInt("minuteOfDay", -1) in 0..1439 && days in 0..127)
            require((days == 0) == (date != null))
            if (date != null) java.time.LocalDate.parse(date)
        }
        validateRelations(data)
        val noteRows = data.getJSONArray("notes")
        for (i in 0 until noteRows.length()) {
            val row = noteRows.getJSONObject(i)
            val deleted = if (row.optNullableString("deletedAt") != null) 1 else 0
            if (databaseVersion < 15) row.put("isDeleted", deleted)
            else require(row.optInt("isDeleted", -1) == deleted) { "回收站标记与删除时间不一致" }
            if (databaseVersion < 14) row.remove("distillError")
            if (databaseVersion < 13) {
                listOf("localMediaUri", "distilledCollagePath", "mediaPreviewArchivePath", "isChaosEntry", "mediaType",
                    "summary80", "derivedJson", "contentHash", "distillStatus", "foregroundExtractRequired", "singleFrameCoverArchivePath").forEach { row.remove(it) }
                continue
            }
            require(row.optInt("isChaosEntry", 0) in 0..1 && row.optString("mediaType", "TEXT") in setOf("TEXT", "IMAGE", "VIDEO", "LINK"))
            if (row.has("audioCapture")) {
                require(databaseVersion >= 15 && row.opt("audioCapture") == true && row.optString("mediaType") == "TEXT")
            }
            val status = row.optString("distillStatus", "NONE")
            require(status in setOf("NONE", "PENDING", "DONE", "FAILED") || databaseVersion >= 14 && status == "SKIPPED")
            if (row.has("foregroundExtractRequired")) {
                require(databaseVersion >= 14 && row.opt("foregroundExtractRequired") == true &&
                    status == "FAILED" && row.optInt("isChaosEntry") == 1 && row.optString("mediaType") in setOf("TEXT", "LINK"))
            }
            row.optNullableString("distillError")?.let { require(it.codePointCount(0, it.length) <= 36) }
            row.optNullableString("singleFrameCoverArchivePath")?.let { path ->
                require(path.matches(Regex("files/f[0-9]{6}\\.bin")) && path in entries) { "单帧封面数据缺失" }
            }
            row.optNullableString("mediaPreviewArchivePath")?.let { path ->
                require(row.optString("mediaType") in setOf("IMAGE", "VIDEO") &&
                    path.matches(Regex("files/f[0-9]{6}\\.bin")) && path in entries) { "媒体预览数据缺失" }
            }
        }
        val archivePaths = data.getJSONArray("attachments")
        for (i in 0 until archivePaths.length()) {
            val row = archivePaths.getJSONObject(i)
            row.optNullableString("archivePath")?.let { path ->
                require(path.matches(Regex("files/f[0-9]{6}\\.bin")) && path in entries) { "Attachment data is missing" }
            }
        }
        val drafts = data.getJSONArray("chat_drafts")
        for (i in 0 until drafts.length()) {
            val list = JSONArray(drafts.getJSONObject(i).optString("pendingAttachmentsJson", "[]"))
            for (j in 0 until list.length()) list.getJSONObject(j).optNullableString("archivePath")?.let { path ->
                require(path.matches(Regex("files/f[0-9]{6}\\.bin")) && path in entries) { "Draft attachment data is missing" }
            }
        }
        val temporaryDrafts = data.getJSONArray("temporary_chat_drafts")
        for (i in 0 until temporaryDrafts.length()) {
            val list = JSONArray(temporaryDrafts.getJSONObject(i).optString("pendingAttachmentsJson", "[]"))
            for (j in 0 until list.length()) list.getJSONObject(j).optNullableString("archivePath")?.let { path ->
                require(path.matches(Regex("files/f[0-9]{6}\\.bin")) && path in entries) { "Temporary draft attachment data is missing" }
            }
        }
        val messages = data.getJSONArray("chat_messages")
        for (i in 0 until messages.length()) {
            val rawSnapshot = messages.getJSONObject(i).optNullableString("contextSnapshot") ?: continue
            val path = ContextSnapshotService.decodeJson(rawSnapshot).imagePath ?: continue
            require(path.matches(Regex("files/f[0-9]{6}\\.bin")) && path in entries) { "Request image snapshot data is missing" }
        }
        return root to entries.filterKeys { it.startsWith("files/") }
    }

    private fun summary(root: JSONObject): BackupSummary {
        val data = root.getJSONObject("data")
        return BackupSummary(1, tables.associateWith { data.getJSONArray(it).length() }, data.getJSONArray("attachments").length())
    }

    private fun validateRelations(data: JSONObject) {
        fun ids(table: String, field: String): Set<String> {
            val rows = data.getJSONArray(table)
            val values = (0 until rows.length()).map { rows.getJSONObject(it).get(field).toString() }
            require(values.distinct().size == values.size) { "Duplicate $table keys" }
            return values.toSet()
        }
        fun nullable(row: JSONObject, key: String): String? = row.optNullableString(key)
        fun checkRefs(table: String, key: String, valid: Set<String>) {
            val rows = data.getJSONArray(table)
            for (i in 0 until rows.length()) {
                val id = nullable(rows.getJSONObject(i), key)
                require(id == null || id in valid) { "Invalid $table.$key reference" }
            }
        }
        val projectIds = ids("projects", "id")
        val folderRows = data.getJSONArray("folders")
        val folders = (0 until folderRows.length()).map { index -> folderRows.getJSONObject(index).let { row ->
            ScopedFolderRecord(
                id = row.getString("id"),
                name = row.getString("name"),
                sort = row.optInt("sort"),
                archivedAt = row.optNullableString("archivedAt")?.toLong(),
                projectId = row.optNullableString("projectId"),
                parentId = row.optNullableString("parentId"),
            )
        } }
        val projectRows = data.getJSONArray("projects")
        for (i in 0 until projectRows.length()) {
            val project = projectRows.getJSONObject(i)
            val linked = project.optNullableString("knowledgeFolderId")
            require(linked == null || folders.any { it.id == linked && it.projectId == project.getString("id") }) { "Invalid knowledge folder association" }
            val excluded = JSONArray(project.optString("knowledgeExcludedIdsJson", "[]"))
            require(excluded.length() <= 200000) { "Too many knowledge exclusions" }
        }
        val tagIds = ids("tags", "id")
        val noteIds = ids("notes", "id")
        val sessionIds = ids("chat_sessions", "id")
        ids("temporary_chat_drafts", "projectScope")
        checkRefs("notes", "projectId", projectIds)
        checkRefs("chat_sessions", "projectId", projectIds)
        checkRefs("memories", "projectId", projectIds)
        checkRefs("note_revisions", "noteId", noteIds)
        checkRefs("note_links", "fromNoteId", noteIds)
        checkRefs("note_links", "toNoteId", noteIds)
        checkRefs("chat_messages", "sessionId", sessionIds)
        checkRefs("chat_drafts", "sessionId", sessionIds)
        val folderReferences = mutableListOf<FolderScopeReference>()
        fun collectFolderReferences(table: String, idField: String, projectField: String, rows: JSONArray = data.getJSONArray(table)) {
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                folderReferences += FolderScopeReference(
                    table = table,
                    rowId = row.get(idField).toString(),
                    projectId = row.optNullableString(projectField),
                    folderId = row.optNullableString("folderId"),
                )
            }
        }
        collectFolderReferences("notes", "id", "projectId")
        collectFolderReferences("chat_sessions", "id", "projectId")
        collectFolderReferences("temporary_chat_drafts", "projectScope", "projectId")
        FolderScopeMigration.validateScoped(folders, projectIds, folderReferences)
        checkRefs("note_tags", "noteId", noteIds)
        checkRefs("note_tags", "tagId", tagIds)
        val cross = data.getJSONArray("note_tags")
        val pairs = (0 until cross.length()).map { "${cross.getJSONObject(it).getString("noteId")}\u0000${cross.getJSONObject(it).getString("tagId")}" }
        require(pairs.distinct().size == pairs.size) { "Duplicate note tag references" }
        val drafts = data.getJSONArray("chat_drafts")
        for (i in 0 until drafts.length()) {
            val draft = drafts.getJSONObject(i)
            val noteIdsJson = JSONArray(draft.optString("selectedNoteIdsJson", "[]"))
            require(noteIdsJson.length() <= ContextSnapshotService.MAX_NOTES) { "Too many draft note references" }
            val pending = JSONArray(draft.optString("pendingAttachmentsJson", "[]"))
            require(pending.length() <= 8) { "Too many draft attachments" }
        }
        val temporary = data.getJSONArray("temporary_chat_drafts")
        for (i in 0 until temporary.length()) {
            val draft = temporary.getJSONObject(i)
            val expectedScope = draft.optNullableString("projectId")?.let { "project:$it" } ?: "global"
            require(draft.optString("projectScope") == expectedScope) { "Invalid temporary draft project scope" }
            require(JSONArray(draft.optString("selectedNoteIdsJson", "[]")).length() <= ContextSnapshotService.MAX_NOTES) { "Too many draft note references" }
            require(JSONArray(draft.optString("pendingAttachmentsJson", "[]")).length() <= 8) { "Too many draft attachments" }
        }
    }

    private fun normalizeLegacyFolders(data: JSONObject) {
        fun rows(table: String) = data.getJSONArray(table)
        fun stringOrNull(row: JSONObject, key: String) = row.optNullableString(key)
        val projects = rows("projects")
        val projectIds = (0 until projects.length()).mapTo(mutableSetOf()) { projects.getJSONObject(it).getString("id") }
        val folderRows = rows("folders")
        val folders = (0 until folderRows.length()).map { index -> folderRows.getJSONObject(index).let { row ->
            FolderScopeRecord(row.getString("id"), row.getString("name"), row.optInt("sort"), stringOrNull(row, "archivedAt")?.toLong())
        } }
        val references = mutableListOf<FolderScopeReference>()
        fun collect(table: String, idField: String, projectField: String) {
            val values = rows(table)
            for (i in 0 until values.length()) {
                val row = values.getJSONObject(i)
                references += FolderScopeReference(table, row.get(idField).toString(), stringOrNull(row, projectField), stringOrNull(row, "folderId"))
            }
        }
        collect("notes", "id", "projectId")
        collect("chat_sessions", "id", "projectId")
        collect("temporary_chat_drafts", "projectScope", "projectId")
        val plan = FolderScopeMigration.splitLegacy(folders, projectIds, references)
        val normalized = JSONArray()
        plan.folders.forEach { folder -> normalized.put(JSONObject()
            .put("id", folder.id)
            .put("name", folder.name)
            .put("sort", folder.sort)
            .put("archivedAt", folder.archivedAt ?: JSONObject.NULL)
            .put("projectId", folder.projectId ?: JSONObject.NULL)
            .put("parentId", JSONObject.NULL))
        }
        data.put("folders", normalized)
        listOf("notes", "chat_sessions", "temporary_chat_drafts").forEach { table ->
            val idField = if (table == "temporary_chat_drafts") "projectScope" else "id"
            val tableRows = rows(table)
            for (i in 0 until tableRows.length()) {
                val row = tableRows.getJSONObject(i)
                val key = FolderScopeMigration.referenceKey(table, row.get(idField).toString())
                if (key in plan.referenceFolderIds) row.put("folderId", plan.referenceFolderIds[key] ?: JSONObject.NULL)
            }
        }
    }
    private fun putJson(values: ContentValues, key: String, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> values.putNull(key)
            is Boolean -> values.put(key, if (value) 1 else 0)
            is Int -> values.put(key, value)
            is Long -> values.put(key, value)
            is Double -> values.put(key, value)
            else -> values.put(key, value.toString())
        }
    }
    private fun JSONObject.optNullableString(key: String): String? = opt(key)?.takeUnless { it == JSONObject.NULL }?.toString()
}
