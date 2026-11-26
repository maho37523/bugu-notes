package com.dspro.android.data.notes

import android.content.Context
import android.net.Uri
import androidx.sqlite.db.JdbcDatabase
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.sql.DriverManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

internal suspend fun verifyAttachmentCapacity(schema: String) {
    val root = Files.createTempDirectory("attachment-capacity-").toFile()
    val connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    val sql = JdbcDatabase(connection)
    File(schema).readText().split(';').map(String::trim).filter(String::isNotEmpty).forEach(sql::execSQL)
    val database = JdbcNotesHarness(Helper(sql))
    val chats = ChatRepository(database)
    val notes = NotesRepository(database)
    val backups = BackupService(Context(root), database)
    val limit = BackupZipCodec.MAX_ENTRY_BYTES.toLong()
    fun file(name: String, size: Long) = File(root, "attachments/$name").apply {
        parentFile.mkdirs()
        RandomAccessFile(this, "rw").use { handle ->
            handle.setLength(size)
            if (size > 0) { handle.seek(size - 1); handle.write(name.hashCode() and 255) }
        }
    }
    fun hash(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    fun draft(file: File) = ChatDraft(0, "preserve text", quoteText = "preserve quote",
        pendingAttachments = listOf(DraftAttachment(file.name, file.name, "text/plain", file.path, file.length())))
    try {
        for (size in listOf(limit - 1, limit, limit + 1, 26L * 1024 * 1024)) {
            val source = file("boundary-$size", size)
            val previous = chats.getTemporaryDraft(null)
            val result = runCatching { chats.saveTemporaryDraft(null, draft(source)) }
            if (size <= limit) {
                result.getOrThrow()
                val archive = Uri(File(root, "boundary.zip").path)
                val expectedHash = hash(source)
                backups.exportTo(archive)
                check(backups.inspect(archive).attachmentCount == 1)
                backups.restore(archive)
                val restored = chats.getTemporaryDraft(null)!!
                check(restored.text == "preserve text" && restored.quoteText == "preserve quote")
                check(File(restored.pendingAttachments.single().localPath).length() == size)
                check(hash(File(restored.pendingAttachments.single().localPath)) == expectedHash)
            } else {
                check(result.isFailure) { "Oversized attachment was accepted: $size" }
                check(chats.getTemporaryDraft(null) == previous) { "Rejected attachment replaced original draft" }
            }
        }
        chats.clearTemporaryDraft(null)
        val accepted = (1..4).map { i ->
            val source = file("budget-$i", limit)
            val session = chats.createSession(null)
            chats.saveDraft(draft(source).copy(sessionId = session.id))
            session
        }
        check(notes.attachmentImportAllowance() == 0L)
        val duplicate = chats.createSession(null)
        chats.saveDraft(chats.getDraft(accepted.first().id)!!.copy(sessionId = duplicate.id))
        check(prepareBackupPayload(database).files.size == 4) { "Shared files were double-counted" }
        val rejected = chats.createSession(null)
        check(runCatching { chats.saveDraft(draft(file("one-extra-byte", 1)).copy(sessionId = rejected.id)) }.isFailure)
        check(chats.getDraft(rejected.id) == null)
        val archive = Uri(File(root, "total.zip").path)
        val expectedHashes = prepareBackupPayload(database).files.values.map(::hash).sorted()
        backups.exportTo(archive)
        check(backups.inspect(archive).attachmentCount == 4)
        backups.restore(archive)
        check(prepareBackupPayload(database).files.values.sumOf { it.length() } == BackupZipCodec.MAX_ATTACHMENT_BYTES)
        check(prepareBackupPayload(database).files.values.map(::hash).sorted() == expectedHashes)
        chats.permanentlyDelete(accepted.map { it.id } + duplicate.id + rejected.id)

        // Pre-existing over-limit state is preserved and can be repaired, never silently dropped.
        val legacy = file("legacy-26MiB", 26L * 1024 * 1024)
        val json = org.json.JSONArray().put(org.json.JSONObject().put("id", "legacy").put("name", "legacy")
            .put("mime", "text/plain").put("localPath", legacy.path).put("size", legacy.length())).toString()
        sql.execSQL("INSERT INTO temporary_chat_drafts(projectScope,text,pendingAttachmentsJson,updatedAt) VALUES('global','legacy text','${json.replace("'", "''")}',1)")
        val old = chats.getTemporaryDraft(null)!!
        chats.saveTemporaryDraft(null, old.copy(text = "legacy text edited"))
        check(runCatching { backups.exportTo(archive) }.isFailure && legacy.exists())
        val recovery = AttachmentRecovery(Context(root), database)
        val reference = recovery.references().single()
        val beforeRecovery = chats.getTemporaryDraft(null)!!
        check(reference.label.contains("未发送草稿"))
        check(runCatching { recovery.preserve(reference, Uri(File(root, "missing/export.bin").path)) }.isFailure)
        check(chats.getTemporaryDraft(null) == beforeRecovery && legacy.exists())
        val exported = File(root, "preserved.bin")
        val proof = recovery.preserve(reference, Uri(exported.path))
        check(proof.bytes == legacy.length() && proof.sha256.length == 64)
        exported.appendBytes(byteArrayOf(1))
        check(runCatching { recovery.removePreservedDraftReference(proof) }.isFailure)
        check(chats.getTemporaryDraft(null) == beforeRecovery && legacy.exists())
        val validProof = recovery.preserve(reference, Uri(exported.path))
        sql.execSQL("CREATE TRIGGER reject_recovery BEFORE UPDATE ON temporary_chat_drafts BEGIN SELECT RAISE(ABORT,'fixture'); END")
        check(runCatching { recovery.removePreservedDraftReference(validProof) }.isFailure)
        check(chats.getTemporaryDraft(null) == beforeRecovery)
        sql.execSQL("DROP TRIGGER reject_recovery")
        recovery.removePreservedDraftReference(validProof)
        check(chats.getTemporaryDraft(null) == beforeRecovery.copy(pendingAttachments = emptyList()))
        check(legacy.length() == 26L * 1024 * 1024)
        backups.exportTo(archive)
        backups.inspect(archive)
        // The original remains until a separately authorized restore/cleanup operation.
        check(legacy.exists())
        backups.restore(archive)
        check(chats.getTemporaryDraft(null)!!.text == "legacy text edited")
        println("PASS: legacy preservation checksum, failed/cancelled export, tampering and SQL failure retain originals; explicit removal restores backupability")
        check(runCatching { chats.saveDraft(ChatDraft(Long.MAX_VALUE, "must not disappear")) }.isFailure)

        // Count and manifest boundaries use the production writer's preflight.
        val empty = file("empty", 0)
        val tenThousand = (0 until BackupZipCodec.MAX_ENTRIES).associate { "files/f${it.toString().padStart(6, '0')}.bin" to empty }
        BackupZipCodec.validate(ByteArray(BackupZipCodec.MAX_ENTRY_BYTES), tenThousand)
        check(runCatching { BackupZipCodec.validate(ByteArray(BackupZipCodec.MAX_ENTRY_BYTES + 1), tenThousand) }.isFailure)
        check(runCatching { BackupZipCodec.validate(byteArrayOf(), tenThousand + ("files/f010000.bin" to empty)) }.isFailure)
        println("PASS: attachment 25 MiB boundaries, atomic rejection, 100 MiB budget, shared dedup, manifest/count, legacy preservation and backup round trips")
    } finally { connection.close(); root.deleteRecursively() }
}

internal suspend fun verifyBoundedAttachmentCopy() = coroutineScope {
    val root = Files.createTempDirectory("attachment-copy-").toFile()
    try {
        for (size in listOf(0, 7, 8, 9, 32)) {
            var read = 0
            var closed = false
            val input = object : InputStream() {
                override fun read(): Int = if (read++ < size) 65 else -1
                override fun close() { closed = true }
            }
            val result = runCatching { copyAttachment(input, File(root, "copy"), 8) }
            check(result.isSuccess == (size <= 8))
            check(closed && read <= 10) { "Stream was not bounded/closed" }
        }
        val started = CompletableDeferred<Unit>()
        val monitor = Object()
        var closed = false
        val blocked = object : InputStream() {
            override fun read(): Int = synchronized(monitor) {
                started.complete(Unit)
                while (!closed) monitor.wait()
                -1
            }
            override fun close() = synchronized(monitor) { closed = true; monitor.notifyAll() }
        }
        val job = launch { copyAttachment(blocked, File(root, "blocked"), 8) }
        started.await()
        withTimeout(3_000) { job.cancelAndJoin() }
        check(closed)
        val unicode = File(root, "unicode").apply { writeText("a".repeat(11_999) + "😀尾部") }
        check(readAttachmentText(unicode).length == 11_999)
        val owner = AttachmentOwner("A", 10, 1)
        val operations = AttachmentOperations()
        val first = operations.begin(owner)
        val second = operations.begin(owner)
        check(!operations.isCurrent(first) && operations.isCurrent(second))
        operations.invalidate() // cancel later selection, switch, restore or destroy
        check(!operations.isCurrent(first) && !operations.isCurrent(second))
        val third = operations.begin(owner.copy(projectId = "B", draftGeneration = 2))
        check(operations.isCurrent(third) && third.owner != first.owner)
        println("PASS: actual byte limits, unknown length, blocked-stream cancellation, bounded Unicode text and stale operation invalidation")
    } finally { root.deleteRecursively() }
}
