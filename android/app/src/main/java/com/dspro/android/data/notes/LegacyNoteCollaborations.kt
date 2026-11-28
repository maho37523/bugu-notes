package com.dspro.android.data.notes

import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONObject

private data class LegacyCollaboration(val sessionId: Long, val noteId: String, val wasActive: Boolean)

internal fun noteCollaborationTitle(noteTitle: String): String = "AI 协作 · $noteTitle".trim().take(80)

/** The old editor stored the note ID in its first request, even when sending only a selection. */
internal fun bindLegacyNoteCollaborations(db: SupportSQLiteDatabase) {
    val legacy = db.query("""
        SELECT s.id, s.title, s.archivedAt, s.deletedAt, m.contextSnapshot
        FROM chat_sessions s JOIN chat_messages m ON m.id = (
            SELECT id FROM chat_messages WHERE sessionId = s.id AND role = 'user' ORDER BY createdAt, id LIMIT 1
        )
        WHERE s.boundNoteId IS NULL AND s.titleManuallySet = 0 AND s.title LIKE 'AI 协作 · %'
            AND NOT EXISTS (SELECT 1 FROM chat_drafts d WHERE d.sessionId = s.id)
        ORDER BY s.updatedAt DESC, s.id DESC
    """.trimIndent()).use { rows ->
        buildList {
            while (rows.moveToNext()) {
                if (rows.isNull(4)) continue
                val snapshot = runCatching { JSONObject(rows.getString(4)) }.getOrNull() ?: continue
                val notes = snapshot.optJSONArray("notes") ?: continue
                val note = notes.optJSONObject(0) ?: continue
                if (snapshot.optInt("version") != 1 || notes.length() != 1 || note.optString("source") != "note" ||
                    rows.getString(1) != noteCollaborationTitle(note.optString("title"))) continue
                add(LegacyCollaboration(rows.getLong(0), note.optString("id"), rows.isNull(2) && rows.isNull(3)))
            }
        }
    }
    if (legacy.isEmpty()) return
    val latest = mutableMapOf<String, Long>()
    db.compileStatement("""
        UPDATE chat_sessions SET boundNoteId = ?,
            projectId = (SELECT projectId FROM notes WHERE id = ?),
            folderId = (SELECT folderId FROM notes WHERE id = ?),
            deletedAt = COALESCE(deletedAt, archivedAt, ?)
        WHERE id = ? AND EXISTS (SELECT 1 FROM notes WHERE id = ?)
    """.trimIndent()).use { bind ->
        db.compileStatement("UPDATE chat_messages SET sessionId = ? WHERE sessionId = ?").use { moveMessages ->
            legacy.forEach { row ->
                val previous = latest[row.noteId]
                bind.bindString(1, row.noteId)
                bind.bindString(2, row.noteId)
                bind.bindString(3, row.noteId)
                if (row.wasActive && previous != null) bind.bindLong(4, System.currentTimeMillis()) else bind.bindNull(4)
                bind.bindLong(5, row.sessionId)
                bind.bindString(6, row.noteId)
                if (bind.executeUpdateDelete() == 1 && row.wasActive) {
                    if (previous == null) latest[row.noteId] = row.sessionId
                    else {
                        moveMessages.bindLong(1, previous)
                        moveMessages.bindLong(2, row.sessionId)
                        moveMessages.executeUpdateDelete()
                    }
                }
            }
        }
    }
}
