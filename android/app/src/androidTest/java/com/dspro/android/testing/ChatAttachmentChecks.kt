package com.dspro.android.testing

import android.app.Instrumentation
import android.content.ContextWrapper
import androidx.core.content.FileProvider
import androidx.room.Room
import com.dspro.android.data.notes.*
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.sync.withLock

/** Real resolver, Room, bounded extraction and cleanup; only private synthetic files and in-memory DB. */
internal object ChatAttachmentChecks {
    fun run(runner: Instrumentation) = runBlocking {
        val context = runner.targetContext
        val id = "chat-attachment-${UUID.randomUUID()}"
        val root = File(context.cacheDir, id).apply { mkdirs() }
        val shared = File(context.filesDir, "attachments/$id").apply { mkdirs() }
        val fixture = object : ContextWrapper(context) { override fun getFilesDir() = root }
        val database = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java).build()
        val chats = ChatRepository(database)
        val notes = NotesRepository(database)
        val imports = ChatAttachmentFiles(fixture, notes)
        val operations = AttachmentOperations()
        val owner = AttachmentOwner(null, 0, 1)
        var displayed: ChatAttachment? = null
        suspend fun choose(source: File, operation: AttachmentOperation = operations.begin(owner), reject: Boolean = false) {
            imports.import(FileProvider.getUriForFile(context, "${context.packageName}.attachments", source),
                { operations.isCurrent(operation) }) { attachment ->
                if (reject) error("synthetic draft failure")
                if (!operations.isCurrent(operation)) false
                else {
                    chats.saveTemporaryDraft(null, ChatDraft(0, "original input", quoteText = "original quote",
                        pendingAttachments = listOf(DraftAttachment("fixture", attachment.name, attachment.mime,
                            attachment.path, File(attachment.path).length(), attachment.text))))
                    displayed = attachment
                    true
                }
            }
        }
        fun copies() = File(root, "attachments").listFiles().orEmpty().toList()
        try {
            val first = File(shared, "first.txt").apply { writeText("a".repeat(11_999) + "😀ending") }
            choose(first)
            val original = displayed!!
            check(original.text!!.length == 11_999 && copies().size == 1)
            val before = chats.getTemporaryDraft(null)
            val other = File(shared, "other.txt").apply { writeText("new attachment") }
            check(runCatching { choose(other, reject = true) }.isFailure)
            check(displayed == original && chats.getTemporaryDraft(null) == before && copies().size == 1)
            database.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_chat_attachment BEFORE INSERT ON temporary_chat_drafts BEGIN SELECT RAISE(ABORT,'synthetic persistence failure'); END")
            check(runCatching { choose(other) }.isFailure)
            check(displayed == original && chats.getTemporaryDraft(null) == before && copies().size == 1)
            database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_chat_attachment")
            val stale = operations.begin(owner)
            operations.begin(owner.copy(projectId = "B", draftGeneration = 2))
            choose(other, stale)
            check(displayed == original && chats.getTemporaryDraft(null) == before && copies().size == 1)
            // Keep an import queued while selections switch and then cancel. Neither result may replace the original.
            coroutineScope {
                val held = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val reservation = launch { AttachmentTransfers.admission.withLock { held.complete(Unit); release.await() } }
                held.await()
                val firstOperation = operations.begin(owner)
                val firstImport = launch { choose(other, firstOperation) }
                val secondOperation = operations.begin(owner)
                val secondImport = launch { choose(other, secondOperation) }
                operations.invalidate()
                secondImport.cancelAndJoin()
                release.complete(Unit)
                firstImport.join(); reservation.join()
            }
            check(displayed == original && chats.getTemporaryDraft(null) == before && copies().size == 1)
            val oversized = File(shared, "oversized.txt").apply { RandomAccessFile(this, "rw").use { it.setLength(26L * 1024 * 1024) } }
            check(runCatching { choose(oversized) }.isFailure)
            val badPdf = File(shared, "bad.pdf").apply { writeText("not a PDF") }
            check(runCatching { choose(badPdf) }.isFailure)
            check(displayed == original && chats.getTemporaryDraft(null) == before && copies().size == 1)
            val boundary = File(shared, "boundary.txt").apply {
                RandomAccessFile(this, "rw").use { it.setLength(25L * 1024 * 1024) }
            }
            choose(boundary)
            check(File(displayed!!.path).length() == 25L * 1024 * 1024)
            val backup = BackupService(fixture, database)
            val archive = File(shared, "backup.zip")
            val archiveUri = FileProvider.getUriForFile(context, "${context.packageName}.attachments", archive)
            backup.exportTo(archiveUri)
            check(backup.inspect(archiveUri).attachmentCount == 1)
            backup.restore(archiveUri)
            check(chats.getTemporaryDraft(null)!!.let {
                it.text == "original input" && it.quoteText == "original quote" &&
                    File(it.pendingAttachments.single().localPath).length() == 25L * 1024 * 1024
            })
            check(first.readText().endsWith("😀ending") && oversized.length() == 26L * 1024 * 1024)
        } finally { database.close(); root.deleteRecursively(); shared.deleteRecursively() }
    }
}
