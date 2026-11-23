package com.dspro.android.data.notes

import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex

/** Serial admission holds capacity until the copy is either committed or discarded. */
internal object AttachmentTransfers {
    val admission = Mutex()
    // A new note may not have been saved yet. Reserve its accepted file until the owner exists.
    private val pendingNotes = java.util.WeakHashMap<NotesDatabase, MutableMap<String, AttachmentEntity>>()
    @Synchronized fun reserve(database: NotesDatabase, row: AttachmentEntity) {
        pendingNotes.getOrPut(database) { mutableMapOf() }[row.id] = row
    }
    @Synchronized fun release(database: NotesDatabase, id: String) { pendingNotes[database]?.remove(id) }
    @Synchronized fun clearReservations(database: NotesDatabase) { pendingNotes.remove(database) }
    @Synchronized fun pending(database: NotesDatabase): List<AttachmentEntity> {
        val rows = pendingNotes[database] ?: return emptyList()
        val persistedOwners = mutableSetOf<String>()
        database.openHelper.readableDatabase.query("SELECT id FROM notes").use { cursor ->
            while (cursor.moveToNext()) persistedOwners.add(cursor.getString(0))
        }
        rows.values.removeAll { it.ownerId in persistedOwners }
        return rows.values.toList()
    }
}

internal class AttachmentOperationExpired : CancellationException("附件选择已失效")

internal fun prepareAttachmentAdmission(database: NotesDatabase, extra: List<AttachmentEntity> = emptyList()): BackupPayload =
    prepareBackupPayload(database, extraAttachments = AttachmentTransfers.pending(database) + extra)

internal data class AttachmentOwner(val projectId: String?, val sessionId: Long, val draftGeneration: Int)
internal data class AttachmentOperation(val owner: AttachmentOwner, val sequence: Long)

/** Invalidating is synchronous, including before opening a replacement picker. */
internal class AttachmentOperations {
    private val sequence = AtomicLong()
    fun begin(owner: AttachmentOwner) = AttachmentOperation(owner, sequence.incrementAndGet())
    fun invalidate() { sequence.incrementAndGet() }
    fun isCurrent(operation: AttachmentOperation) = operation.sequence == sequence.get()
}

/** Unknown/misreported lengths are limited by actual bytes; cancellation closes a blocked stream. */
internal suspend fun copyAttachment(
    input: InputStream,
    target: File,
    allowance: Long,
    isCurrent: () -> Boolean = { true },
): Long = coroutineScope {
    try {
        async(Dispatchers.IO) {
            var total = 0L
            target.outputStream().use { output ->
                val buffer = ByteArray(8192)
                while (true) {
                    ensureActive()
                    if (!isCurrent()) throw AttachmentOperationExpired()
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), allowance - total + 1).toInt())
                    if (count < 0) break
                    total += count
                    require(total <= allowance) { "附件超过可用备份容量（单文件最多 25 MiB，合计 100 MiB）" }
                    output.write(buffer, 0, count)
                }
            }
            total
        }.await()
    } finally {
        // Runs before coroutineScope waits for its worker on cancellation.
        input.close()
    }
}

/** Read only the accepted prefix; never load an entire text file to truncate it. */
internal fun readAttachmentText(file: File, limit: Int = 12_000): String = file.reader(Charsets.UTF_8).use { reader ->
    val buffer = CharArray(limit + 1)
    var count = 0
    while (count < buffer.size) {
        val n = reader.read(buffer, count, buffer.size - count)
        if (n < 0) break
        count += n
    }
    var end = minOf(count, limit)
    if (end > 0 && Character.isHighSurrogate(buffer[end - 1])) end--
    String(buffer, 0, end)
}
