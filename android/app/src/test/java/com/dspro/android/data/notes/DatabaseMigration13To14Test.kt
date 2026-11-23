package com.dspro.android.data.notes

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.DriverManager

class DatabaseMigration13To14Test {
    @Test fun addsNullableErrorAndKeepsEveryOldNoteField() {
        val export = File("schemas/com.dspro.android.data.notes.NotesDatabase/13.json").readText()
        val oldDdl = Regex("CREATE TABLE IF NOT EXISTS `[^\"]+\"").findAll(export)
            .map { it.value.dropLast(1) }.first { "`distillStatus`" in it }
            .replace("\${TABLE_NAME}", "notes")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute(oldDdl)
                sql.execute("""
                    INSERT INTO notes(id, title, content, pinned, createdAt, updatedAt, isChaosEntry, mediaType,
                        localMediaUri, distilledCollagePath, summary80, derivedJson, contentHash, distillStatus)
                    VALUES ('formal', '旧笔记', '正文', 1, 1, 2, 0, 'TEXT', NULL, NULL, NULL, NULL, NULL, 'NONE'),
                           ('chaos', '旧混沌', '原始分享', 0, 3, 4, 1, 'VIDEO', 'content://fixture/a', 'preview.jpg',
                            '保留摘要', '{}', 'hash', 'DONE')
                """.trimIndent())
                fun records(migrated: Boolean) = sql.executeQuery("SELECT * FROM notes ORDER BY id").use { rows ->
                    val columns = rows.metaData.columnCount - if (migrated) 1 else 0
                    buildList {
                        while (rows.next()) {
                            if (migrated) assertNull(rows.getString("distillError"))
                            add((1..columns).map { rows.getObject(it) })
                        }
                    }
                }
                val original = records(false)
                val db = Proxy.newProxyInstance(SupportSQLiteDatabase::class.java.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
                    check(method.name == "execSQL" && args.size == 1)
                    sql.execute(args[0] as String)
                    null
                } as SupportSQLiteDatabase
                NotesDatabase.MIGRATION_13_14.migrate(db)
                assertEquals(original, records(true))
                sql.execute("UPDATE notes SET distillStatus='FAILED', distillError='HTTP 429:限流' WHERE id='chaos'")
                sql.executeQuery("SELECT distillError FROM notes WHERE id='chaos'").use { rows ->
                    rows.next()
                    assertEquals("HTTP 429:限流", rows.getString(1))
                }
            }
        }
    }
}
