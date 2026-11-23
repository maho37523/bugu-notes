package com.dspro.android.data.notes

import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.lang.reflect.Proxy
import java.sql.DriverManager
import org.junit.Assert.*
import org.junit.Test

class DatabaseMigration12To13Test {
    @Test fun productionMigrationKeepsExistingNoteAndDefaultsNewColumns() {
        val export = File("schemas/com.dspro.android.data.notes.NotesDatabase/12.json").readText()
        val oldDdl = Regex("CREATE TABLE IF NOT EXISTS `[^\"]+\"").findAll(export)
            .map { it.value.dropLast(1) }.first { "pinned" in it }
            .replace("\${TABLE_NAME}", "notes")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { sql ->
                sql.execute(oldDdl)
                sql.execute("INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt) VALUES('old','标题','保留正文',0,1,2)")
                val db = Proxy.newProxyInstance(SupportSQLiteDatabase::class.java.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
                    check(method.name == "execSQL" && args.size == 1)
                    sql.execute(args[0] as String)
                    null
                } as SupportSQLiteDatabase
                NotesDatabase.MIGRATION_12_13.migrate(db)
                sql.executeQuery("SELECT * FROM notes").use {
                    assertTrue(it.next())
                    assertEquals("old", it.getString("id"))
                    assertEquals("保留正文", it.getString("content"))
                    assertFalse(it.getBoolean("isChaosEntry"))
                    assertEquals("TEXT", it.getString("mediaType"))
                    assertNull(it.getString("localMediaUri"))
                    assertNull(it.getString("distilledCollagePath"))
                    assertNull(it.getString("summary80"))
                    assertNull(it.getString("derivedJson"))
                    assertNull(it.getString("contentHash"))
                    assertEquals("NONE", it.getString("distillStatus"))
                    assertFalse(it.next())
                }
            }
        }
    }
}
