package com.dspro.android.data.notes

import com.dspro.android.distill.UnifiedNotePayload
import android.database.Cursor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The same projected archive is used by admission and export, including drafts and image snapshots. */
internal data class BackupPayload(val manifest: ByteArray, val files: Map<String, File>, val counts: Map<String, Int>)

internal val backupTables = listOf(
    "notes", "folders", "tags", "note_tags", "note_links", "note_revisions", "projects", "chat_sessions",
    "chat_messages", "memories", "attachments", "chat_drafts", "temporary_chat_drafts", "note_reminders",
    "note_transcripts",
)

/** Call within the database transaction so acceptance and capacity cannot race. */
internal fun prepareBackupPayload(database: NotesDatabase, attachmentDir: File? = null, extraAttachments: List<AttachmentEntity> = emptyList()): BackupPayload {
    val tables = backupTables
    val db = database.openHelper.readableDatabase
    val root = JSONObject().put("format", "dspro-user-backup").put("version", 1).put("databaseVersion", NotesDatabase.SCHEMA_VERSION)
    val data = JSONObject()
    val counts = linkedMapOf<String, Int>()
    tables.forEach { table ->
        val rows = JSONArray()
        val query = if (table == "attachments") {
            "SELECT * FROM attachments WHERE ownerType != 'note' OR EXISTS (SELECT 1 FROM notes WHERE notes.id = attachments.ownerId)"
        } else "SELECT * FROM `$table`"
        db.query(query).use { cursor ->
            while (cursor.moveToNext()) {
                val row = cursor.toJson()
                if (table == "chat_messages") sanitizeBackupGenerationState(row)
                rows.put(row)
            }
        }
        data.put(table, rows); counts[table] = rows.length()
    }
    root.put("data", data)
    val attachmentFiles = linkedMapOf<String, File>()
    val paths = linkedMapOf<File, String>()
    var totalFileBytes = 0L
    fun archivePath(rawPath: String, isPreview: Boolean = false): String? {
        if (rawPath.isBlank()) return null
        val file = File(rawPath).canonicalFile
        val inAttachments = attachmentDir == null || file.toPath().startsWith(attachmentDir.canonicalFile.toPath())
        val inCollages = attachmentDir?.parentFile?.let { file.toPath().startsWith(File(it, "collages").canonicalFile.toPath()) } == true
        require((inAttachments || isPreview && inCollages) && file.isFile) {
            "附件副本不存在或不在私有附件目录"
        }
        return paths.getOrPut(file) {
            require(attachmentFiles.size < BackupZipCodec.MAX_ENTRIES) { "附件文件数量超过 10,000 个" }
            val size = file.length()
            require(size <= BackupZipCodec.MAX_ENTRY_BYTES && totalFileBytes + size <= BackupZipCodec.MAX_ATTACHMENT_BYTES) { "附件超过备份容量：单文件 25 MiB、合计 100 MiB" }
            totalFileBytes += size
            val name = "files/f${attachmentFiles.size.toString().padStart(6, '0')}.bin"
            attachmentFiles[name] = file
            name
        }
    }
    val attachments = data.getJSONArray("attachments")
    extraAttachments.forEach { row ->
        if ((0 until attachments.length()).none { attachments.getJSONObject(it).getString("id") == row.id }) {
            attachments.put(JSONObject().put("id", row.id).put("ownerType", row.ownerType).put("ownerId", row.ownerId)
                .put("name", row.name).put("mime", row.mime).put("localPath", row.localPath).put("size", row.size)
                .put("textContent", row.textContent).put("createdAt", row.createdAt))
        }
    }
    for (i in 0 until attachments.length()) {
        val row = attachments.getJSONObject(i)
        row.put("archivePath", archivePath(row.optString("localPath")) ?: JSONObject.NULL)
        row.remove("localPath")
    }
    val notes = data.getJSONArray("notes")
    for (i in 0 until notes.length()) {
        val row = notes.getJSONObject(i)
        if (row.optString("distillStatus") == NEEDS_FOREGROUND_EXTRACT) {
            row.put("distillStatus", "FAILED").put("foregroundExtractRequired", true)
                .put("distillError", "平台触发验证，请打开原链接")
        }
        row.remove("localMediaUri")
        val path = row.optNullableString("distilledCollagePath")
        row.remove("distilledCollagePath")
        // Keep the legacy preview reference for old readers and mark verified single frames.
        val type = row.optString("mediaType")
        if (type == "AUDIO") row.put("mediaType", "TEXT").put("audioCapture", true)
        if (path != null && File(path).isFile) {
            val singleFrame = UnifiedNotePayload.storedCoverPath(path, type) != null &&
                File(path).name.startsWith("cover_")
            if (type in setOf("IMAGE", "VIDEO")) {
                row.put("mediaPreviewArchivePath", archivePath(path, isPreview = true))
            }
            if (singleFrame) row.put("singleFrameCoverArchivePath", archivePath(path, isPreview = true))
        }
    }
    rewriteDraftAttachmentPaths(data.getJSONArray("chat_drafts")) { archivePath(it) }
    rewriteDraftAttachmentPaths(data.getJSONArray("temporary_chat_drafts")) { archivePath(it) }
    val messages = data.getJSONArray("chat_messages")
    for (i in 0 until messages.length()) {
        val message = messages.getJSONObject(i)
        val rawSnapshot = message.optNullableString("contextSnapshot") ?: continue
        ContextSnapshotService.decodeJson(rawSnapshot)
        val snapshot = JSONObject(rawSnapshot)
        val rawPath = snapshot.optNullableString("imagePath")
        if (rawPath != null) {
            snapshot.put("imagePath", requireNotNull(archivePath(rawPath)))
            message.put("contextSnapshot", snapshot.toString())
        }
    }
    val manifest = root.toString().toByteArray(Charsets.UTF_8)
    BackupZipCodec.validate(manifest, attachmentFiles)
    return BackupPayload(manifest, attachmentFiles, counts)
}

internal fun sanitizeBackupGenerationState(row: JSONObject) {
    row.remove("attemptId")
    if (row.optString("status") in setOf("thinking", "streaming")) {
        row.put("status", "stopped").put("failureReason", "生成已中断，请手动重新生成")
        row.remove("protocolTarget")
    }
}

private fun rewriteDraftAttachmentPaths(rows: JSONArray, archivePath: (String) -> String?) {
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        val list = JSONArray(row.optString("pendingAttachmentsJson", "[]"))
        for (j in 0 until list.length()) {
            val item = list.getJSONObject(j)
            item.put("archivePath", archivePath(item.optString("localPath")) ?: JSONObject.NULL)
            item.remove("localPath")
        }
        row.put("pendingAttachmentsJson", list.toString())
    }
}

private fun Cursor.toJson(): JSONObject = JSONObject().also { row ->
    for (i in 0 until columnCount) if (!isNull(i)) row.put(getColumnName(i), when (getType(i)) {
        Cursor.FIELD_TYPE_INTEGER -> getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> getDouble(i)
        Cursor.FIELD_TYPE_BLOB -> android.util.Base64.encodeToString(getBlob(i), android.util.Base64.NO_WRAP)
        else -> getString(i)
    }) else row.put(getColumnName(i), JSONObject.NULL)
}
private fun JSONObject.optNullableString(key: String): String? = opt(key)?.takeUnless { it == JSONObject.NULL }?.toString()
