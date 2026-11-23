package com.dspro.android.data.notes

import org.json.JSONObject
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

internal class Wave2SqlFixture : AutoCloseable {
    private val connection: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")
    private val source = File("src/main/java/com/dspro/android/data/notes/NotesDao.kt").readText()

    init {
        val schema = JSONObject(File("schemas/com.dspro.android.data.notes.NotesDatabase/16.json").readText())
            .getJSONObject("database").getJSONArray("entities")
        for (index in 0 until schema.length()) {
            val table = schema.getJSONObject(index)
            execute(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
        }
    }

    private fun statement(method: String, bindings: Map<String, Any?>): java.sql.PreparedStatement {
        val query = source.substringBefore("fun $method(").substringAfterLast("@Query(")
            .substringBeforeLast(")").trim().trim('"').trim()
        val args = mutableListOf<Any?>()
        val sql = Regex(""":(\w+)""").replace(query) {
            args += bindings.getValue(it.groupValues[1])
            "?"
        }.replace("\$NEEDS_FOREGROUND_EXTRACT", NEEDS_FOREGROUND_EXTRACT)
        return connection.prepareStatement(sql).also { s ->
            args.forEachIndexed { index, value -> s.setObject(index + 1, value) }
        }
    }

    fun update(method: String, vararg args: Pair<String, Any?>): Int = statement(method, args.toMap()).use { it.executeUpdate() }

    fun ids(method: String, vararg args: Pair<String, Any?>): List<String> =
        statement(method, args.toMap()).use { s ->
            s.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString("id")) } }
        }

    fun execute(sql: String) { connection.createStatement().use { it.execute(sql) } }

    fun value(sql: String): String? = connection.createStatement().use { s ->
        s.executeQuery(sql).use { if (it.next()) it.getString(1) else null }
    }

    override fun close() = connection.close()
}
