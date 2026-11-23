package com.dspro.android.data.notes

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class AttachmentReference(
    val table: String, val key: String, val label: String, val name: String, val path: String,
    val draftJson: String? = null,
) {
    val canRemoveDraftReference get() = draftJson != null
}
internal data class AttachmentPreservation(val reference: AttachmentReference, val uri: Uri, val sha256: String, val bytes: Long)

/** Recovery never deletes the private original; removal is an explicit compare-and-set of one draft reference. */
internal class AttachmentRecovery(private val context: Context, private val database: NotesDatabase) {
    suspend fun references(): List<AttachmentReference> = withContext(Dispatchers.IO) {
        database.withTransaction { attachmentReferences(database) }
    }

    private fun source(reference: AttachmentReference): File {
        val root = AttachmentPaths.attachmentsRoot(context.filesDir).canonicalFile
        val resolved = AttachmentPaths.resolveOwnedFile(context.filesDir, reference.key, reference.path)
            ?: throw IllegalStateException("原附件不存在，不能保全或移除引用")
        require(resolved.canonicalFile.toPath().startsWith(root.toPath()) && resolved.isFile) {
            "原附件不在私有目录，不能保全或移除引用"
        }
        return resolved
    }

    suspend fun preserve(reference: AttachmentReference, destination: Uri): AttachmentPreservation = withContext(Dispatchers.IO) {
        val file = source(reference)
        val originalHash = file.inputStream().use(::digest)
        checkNotNull(context.contentResolver.openOutputStream(destination, "wt")).use { output ->
            file.inputStream().use { it.copyTo(output) }
        }
        val copiedHash = checkNotNull(context.contentResolver.openInputStream(destination)).use(::digest)
        require(originalHash == copiedHash && originalHash == file.inputStream().use(::digest)) { "导出校验未通过，原附件和引用均已保留" }
        AttachmentPreservation(reference, destination, originalHash.first, originalHash.second)
    }

    suspend fun removePreservedDraftReference(proof: AttachmentPreservation) = withContext(Dispatchers.IO) {
        val reference = proof.reference
        require(reference.canRemoveDraftReference)
        val expected = proof.sha256 to proof.bytes
        require(source(reference).inputStream().use(::digest) == expected &&
            checkNotNull(context.contentResolver.openInputStream(proof.uri)).use(::digest) == expected) { "原件或导出文件已变化，未移除引用" }
        database.withTransaction {
            val rows = JSONArray(reference.draftJson!!)
            val retained = JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.optString("localPath") != reference.path) retained.put(row)
            }
            require(retained.length() < rows.length())
            val keyColumn = when (reference.table) {
                "chat_drafts" -> "sessionId"
                "temporary_chat_drafts" -> "projectScope"
                else -> error("只允许显式处理草稿引用")
            }
            val statement = database.openHelper.writableDatabase.compileStatement(
                "UPDATE ${reference.table} SET pendingAttachmentsJson = ? WHERE $keyColumn = ? AND pendingAttachmentsJson = ?")
            try {
                statement.bindString(1, retained.toString())
                statement.bindString(2, reference.key)
                statement.bindString(3, reference.draftJson)
                check(statement.executeUpdateDelete() == 1) { "草稿已变化，未移除引用，请重新检查" }
            } finally { statement.close() }
        }
    }

    private fun digest(input: java.io.InputStream): Pair<String, Long> {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        var bytes = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n); bytes += n
        }
        return hash.digest().joinToString("") { "%02x".format(it) } to bytes
    }
}

internal fun attachmentReferences(database: NotesDatabase): List<AttachmentReference> = buildList {
    val db = database.openHelper.readableDatabase
    for (table in listOf("chat_drafts", "temporary_chat_drafts")) {
        val sql = if (table == "chat_drafts")
            "SELECT d.sessionId, d.pendingAttachmentsJson, COALESCE(p.name,'未分类') || ' / ' || s.title FROM chat_drafts d JOIN chat_sessions s ON s.id=d.sessionId LEFT JOIN projects p ON p.id=s.projectId"
        else "SELECT d.projectScope, d.pendingAttachmentsJson, COALESCE(p.name,'未分类') || ' / 未发送草稿' FROM temporary_chat_drafts d LEFT JOIN projects p ON p.id=d.projectId"
        db.query(sql).use { cursor ->
            while (cursor.moveToNext()) {
                val json = cursor.getString(1)
                val rows = JSONArray(json)
                for (i in 0 until rows.length()) rows.getJSONObject(i).let {
                    add(AttachmentReference(table, cursor.getString(0), cursor.getString(2), it.optString("name"), it.optString("localPath"), json))
                }
            }
        }
    }
    db.query("SELECT a.id,a.name,a.localPath,COALESCE(p.name,'未分类') || ' / ' || COALESCE(n.title,'附件记录') FROM attachments a LEFT JOIN notes n ON n.id=a.ownerId LEFT JOIN projects p ON p.id=n.projectId WHERE a.ownerType != 'note' OR n.id IS NOT NULL").use { cursor ->
        while (cursor.moveToNext()) add(AttachmentReference("attachments", cursor.getString(0), cursor.getString(3), cursor.getString(1), cursor.getString(2)))
    }
    db.query("SELECT m.id,m.contextSnapshot,COALESCE(p.name,'未分类') || ' / ' || s.title FROM chat_messages m JOIN chat_sessions s ON s.id=m.sessionId LEFT JOIN projects p ON p.id=s.projectId WHERE m.contextSnapshot IS NOT NULL").use { cursor ->
        while (cursor.moveToNext()) {
            val snapshot = JSONObject(cursor.getString(1))
            if (!snapshot.isNull("imagePath") && snapshot.optString("imagePath").isNotBlank())
                add(AttachmentReference("chat_messages", cursor.getString(0), cursor.getString(2) + " / 消息图片", "图片", snapshot.getString("imagePath")))
        }
    }
}
