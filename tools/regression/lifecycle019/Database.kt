package com.dspro.android.data.notes
import androidx.sqlite.db.JdbcDatabase

class JdbcNotesHarness(val openHelper: Helper) {
    private val notes = daoAdapter(NotesDao::class.java, openHelper.jdbc.connection)
    private val chats = daoAdapter(ChatDao::class.java, openHelper.jdbc.connection)
    private val projects = daoAdapter(ProjectsDao::class.java, openHelper.jdbc.connection)
    private val attachments = daoAdapter(AttachmentDao::class.java, openHelper.jdbc.connection)
    private val memories = daoAdapter(MemoryDao::class.java, openHelper.jdbc.connection)
    private val transcripts = daoAdapter(TranscriptDao::class.java, openHelper.jdbc.connection)
    fun notesDao() = notes
    fun chatDao() = chats
    fun projectsDao() = projects
    fun attachmentDao() = attachments
    fun memoryDao() = memories
    fun transcriptDao() = transcripts
}

class Helper(val jdbc: JdbcDatabase) {
    val readableDatabase get() = jdbc
    val writableDatabase get() = jdbc
}