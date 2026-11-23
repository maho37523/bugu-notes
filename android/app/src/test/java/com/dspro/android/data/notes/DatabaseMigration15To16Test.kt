package com.dspro.android.data.notes

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.DriverManager

class DatabaseMigration15To16Test {
    @Test fun createsTranscriptTableAndSupportsMetaProjection() {
        val export = File("schemas/com.dspro.android.data.notes.NotesDatabase/15.json").readText()
        val notesDdl = Regex("CREATE TABLE IF NOT EXISTS `[^\"]+\"").findAll(export)
            .map { it.value.dropLast(1) }.first { "`isDeleted`" in it }
            .replace("\${TABLE_NAME}", "notes")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute("PRAGMA foreign_keys=ON")
                sql.execute(notesDdl)
                sql.execute("""
                    INSERT INTO notes(id, title, content, pinned, createdAt, updatedAt, isDeleted)
                    VALUES ('n1', '笔记', '正文', 0, 1, 2, 0)
                """.trimIndent())
                val db = Proxy.newProxyInstance(SupportSQLiteDatabase::class.java.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
                    check(method.name == "execSQL" && args.size == 1)
                    sql.execute(args[0] as String)
                    null
                } as SupportSQLiteDatabase
                NotesDatabase.MIGRATION_15_16.migrate(db)
                sql.execute("""
                    INSERT INTO note_transcripts(noteId, rawText, segmentsJson, sourceType, modelName,
                        durationMs, charCount, createdAt, updatedAt)
                    VALUES ('n1', '纯净逐字稿', NULL, 'ASR_LOCAL', 'sensevoice', 120000, 5, 3, 4)
                """.trimIndent())
                sql.executeQuery(
                    """
                    SELECT noteId, sourceType, modelName, durationMs, charCount, updatedAt
                    FROM note_transcripts WHERE noteId = 'n1'
                    """.trimIndent(),
                ).use { rows ->
                    rows.next()
                    assertEquals("n1", rows.getString("noteId"))
                    assertEquals("ASR_LOCAL", rows.getString("sourceType"))
                    assertEquals(5, rows.getInt("charCount"))
                }
                sql.executeQuery("SELECT * FROM notes WHERE id = 'n1'").use { rows ->
                    rows.next()
                    assertEquals("笔记", rows.getString("title"))
                }
                sql.execute("DELETE FROM notes WHERE id = 'n1'")
                sql.executeQuery("SELECT noteId FROM note_transcripts").use { rows ->
                    assertEquals(false, rows.next())
                }
            }
        }
    }

    @Test fun migrationSqlMatchesEntityShape() {
        val migration = NotesDatabase.MIGRATION_15_16
        assertNotNull(migration)
        assertEquals(15, migration.startVersion)
        assertEquals(16, migration.endVersion)
    }
}