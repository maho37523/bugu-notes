package com.dspro.android.data.notes

import androidx.sqlite.db.JdbcDatabase
import java.io.File
import java.sql.DriverManager

/** Synthetic starting points, derived from current DDL and the complete production migration chain. */
internal fun verifyEveryMigrationStart(schema: String) {
    val createStatements = File(schema).readText().split(';').map(String::trim).filter(String::isNotEmpty)
    val schemaVersion = REGRESSION_SCHEMA_VERSION
    val currentTables = listOf(
        "notes", "folders", "tags", "note_tags", "note_links", "note_revisions", "projects",
        "chat_sessions", "chat_messages", "chat_drafts", "temporary_chat_drafts", "memories", "attachments",
        "note_reminders", "note_transcripts",
    )
    fun structure(database: JdbcDatabase): Map<String, List<List<String>>> = currentTables.associateWith { table ->
        database.query("PRAGMA table_info(`$table`)").use { rows ->
            buildList { while (rows.moveToNext()) add((1..5).map(rows::getString)) }.sortedBy { it.first() }
        }
    }
    val expected = DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
        val db = JdbcDatabase(connection)
        createStatements.forEach(db::execSQL)
        structure(db)
    }
    for (start in 1 until schemaVersion) DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
        val db = JdbcDatabase(connection)
        createStatements.forEach(db::execSQL)
        currentTables.drop(6).forEach { db.execSQL("DROP TABLE `$it`") }
        db.execSQL("DROP INDEX IF EXISTS index_notes_archivedAt")
        db.execSQL("DROP INDEX IF EXISTS index_folders_projectId_parentId")
        val addedLater = mapOf("notes" to listOf("projectId", "archivedAt", "isChaosEntry", "mediaType", "localMediaUri",
            "distilledCollagePath", "summary80", "derivedJson", "contentHash", "distillStatus", "distillError", "isDeleted"), "folders" to listOf("projectId", "parentId", "archivedAt"),
            "tags" to listOf("archivedAt"), "note_revisions" to listOf("name", "version", "kind"))
        addedLater.forEach { (table, fields) -> fields.forEach { db.execSQL("ALTER TABLE `$table` DROP COLUMN `$it`") } }
        db.execSQL("INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt) VALUES('chain-note','chain title','chain content',0,1,2)")
        db.execSQL("INSERT INTO note_revisions(id,noteId,content,createdAt,reason) VALUES('chain-revision','chain-note','chain revision',1,'fixture')")
        migrateForRegression(db, 1, start)
        if (start >= 2) {
            db.execSQL("INSERT INTO chat_sessions(id,title,createdAt,updatedAt) VALUES(11,'chain conversation',1,2)")
            db.execSQL("INSERT INTO chat_messages(id,sessionId,role,text,status,time,createdAt) VALUES(21,11,'user','chain message','done','12:00',2)")
        }
        if (start >= 6) db.execSQL("INSERT INTO chat_drafts(sessionId,text,updatedAt) VALUES(11,'chain draft',3)")
        if (start == 11) seedLegacyCollaborations(db)
        migrateForRegression(db, start, schemaVersion)
        val actual = structure(db)
        check(actual == expected) { "Schema $start mismatch: ${currentTables.filter { expected[it] != actual[it] }.associateWith { listOf(expected[it], actual[it]) }}" }
        fun value(query: String) = db.query(query).use { rows -> check(rows.moveToNext()); rows.getString(0) }
        check(value("SELECT content FROM notes WHERE id='chain-note'") == "chain content")
        check(value("SELECT isChaosEntry || ':' || mediaType || ':' || distillStatus FROM notes WHERE id='chain-note'") == "0:TEXT:NONE")
        check(value("SELECT content FROM note_revisions WHERE id='chain-revision'") == "chain revision")
        if (start >= 2) check(value("SELECT text FROM chat_messages WHERE id=21") == "chain message")
        if (start >= 6) check(value("SELECT text FROM chat_drafts WHERE sessionId=11") == "chain draft")
        if (start == 11) {
            check(value("SELECT boundNoteId FROM chat_sessions WHERE id=31") == "chain-note")
            check(value("SELECT boundNoteId FROM chat_sessions WHERE id=32 AND deletedAt IS NOT NULL") == "chain-note")
            check(value("SELECT COUNT(*) FROM chat_messages WHERE sessionId=31") == "2")
            check(value("SELECT boundNoteId IS NULL FROM chat_sessions WHERE id=33") == "1")
            check(value("SELECT boundNoteId IS NULL FROM chat_sessions WHERE id=34") == "1")
            check(value("SELECT boundNoteId IS NULL FROM chat_sessions WHERE id=11") == "1")
        }
        check(value("PRAGMA integrity_check") == "ok")
    }
    println(
        "PASS: all synthetic starting versions use production migrations through schema $schemaVersion " +
            "and retain seeded records, including recovered editor threads",
    )
}

private fun seedLegacyCollaborations(db: JdbcDatabase) {
    val captured = """{"version":1,"notes":[{"id":"chain-note","title":"chain title","source":"note"}]}"""
    db.execSQL("INSERT INTO chat_sessions(id,title,createdAt,updatedAt) VALUES(31,'AI 协作 · chain title',3,5),(32,'AI 协作 · chain title',2,4),(34,'AI 协作 · chain title',3,6)")
    db.execSQL("INSERT INTO chat_sessions(id,title,createdAt,updatedAt,titleManuallySet) VALUES(33,'AI 协作 · chain title',3,6,1)")
    db.execSQL("INSERT INTO chat_messages(id,sessionId,role,text,status,time,createdAt,contextSnapshot) VALUES(41,31,'user','newer','done','12:00',3,'$captured'),(42,32,'user','older','done','12:00',2,'$captured'),(43,33,'user','independent','done','12:00',3,'$captured'),(44,34,'user','no provenance','done','12:00',3,NULL)")
}
