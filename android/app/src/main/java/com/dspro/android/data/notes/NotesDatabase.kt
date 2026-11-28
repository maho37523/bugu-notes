package com.dspro.android.data.notes

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        NoteEntity::class,
        FolderEntity::class,
        TagEntity::class,
        NoteTagCrossRef::class,
        NoteLinkEntity::class,
        NoteRevisionEntity::class,
        ProjectEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        MemoryEntity::class,
        AttachmentEntity::class,
        ChatDraftEntity::class,
        TemporaryChatDraftEntity::class,
        NoteReminderEntity::class,
        NoteTranscriptEntity::class,
    ],
    version = 16,
    exportSchema = true,
)
abstract class NotesDatabase : RoomDatabase() {
    abstract fun notesDao(): NotesDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun projectsDao(): ProjectsDao
    abstract fun chatDao(): ChatDao
    abstract fun memoryDao(): MemoryDao
    abstract fun attachmentDao(): AttachmentDao

    companion object {
        const val SCHEMA_VERSION = 16
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN projectId TEXT")
                db.execSQL("UPDATE notes SET projectId = 'inbox'")
                db.execSQL("ALTER TABLE note_revisions ADD COLUMN name TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE note_revisions ADD COLUMN version INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE note_revisions ADD COLUMN kind TEXT NOT NULL DEFAULT 'auto'")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS projects (" +
                        "id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, icon TEXT NOT NULL, " +
                        "color INTEGER NOT NULL, instructions TEXT NOT NULL, memoryMode TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS chat_sessions (" +
                        "id INTEGER NOT NULL PRIMARY KEY, projectId TEXT, title TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, archivedAt INTEGER)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS chat_messages (" +
                        "id INTEGER NOT NULL PRIMARY KEY, sessionId INTEGER NOT NULL, role TEXT NOT NULL, " +
                        "text TEXT NOT NULL, reasoning TEXT, status TEXT NOT NULL, time TEXT NOT NULL, " +
                        "attachment TEXT, noteRef TEXT, quoteMessageId INTEGER, createdAt INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_chat_messages_sessionId ON chat_messages(sessionId)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS memories (" +
                        "id TEXT NOT NULL PRIMARY KEY, projectId TEXT, content TEXT NOT NULL, " +
                        "sourceType TEXT NOT NULL, sourceId TEXT, createdAt INTEGER NOT NULL, enabled INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_memories_projectId ON memories(projectId)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS attachments (" +
                        "id TEXT NOT NULL PRIMARY KEY, ownerType TEXT NOT NULL, ownerId TEXT NOT NULL, " +
                        "name TEXT NOT NULL, mime TEXT NOT NULL, localPath TEXT NOT NULL, size INTEGER NOT NULL, " +
                        "textContent TEXT, createdAt INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_attachments_ownerId ON attachments(ownerId)")
                val now = System.currentTimeMillis()
                db.execSQL(
                    "INSERT OR IGNORE INTO projects (id, name, icon, color, instructions, memoryMode, createdAt, updatedAt) " +
                        "VALUES ('inbox', '收件箱', '📥', 0, '', 'project_only', $now, $now)"
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN quoteText TEXT")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("projects", "folders", "tags")) {
                    db.execSQL("ALTER TABLE $table ADD COLUMN archivedAt INTEGER")
                }
                for (table in listOf("notes", "chat_sessions", "memories")) {
                    db.execSQL("UPDATE $table SET projectId = NULL WHERE projectId = 'inbox'")
                }
                db.execSQL("DELETE FROM projects WHERE id = 'inbox'")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN titleManuallySet INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN contextSnapshot TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS chat_drafts (sessionId INTEGER NOT NULL PRIMARY KEY, text TEXT NOT NULL, quoteMessageId INTEGER, quoteText TEXT, selectedNoteIdsJson TEXT NOT NULL DEFAULT '[]', pendingAttachmentsJson TEXT NOT NULL DEFAULT '[]', updatedAt INTEGER NOT NULL)")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN archivedAt INTEGER")
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN folderId TEXT")
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN deletedAt INTEGER")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_notes_archivedAt ON notes(archivedAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS temporary_chat_drafts (projectScope TEXT NOT NULL PRIMARY KEY, projectId TEXT, folderId TEXT, text TEXT NOT NULL, quoteMessageId INTEGER, quoteText TEXT, selectedNoteIdsJson TEXT NOT NULL DEFAULT '[]', pendingAttachmentsJson TEXT NOT NULL DEFAULT '[]', updatedAt INTEGER NOT NULL)")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN sourcesJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN queriesJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                FolderScopeMigration.migrateLegacyDatabase(db)
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN generationSettings TEXT")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN protocolTarget TEXT")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN attemptId TEXT")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN failureReason TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS note_reminders (id TEXT NOT NULL PRIMARY KEY, noteId TEXT NOT NULL, enabled INTEGER NOT NULL, minuteOfDay INTEGER NOT NULL, weekdays INTEGER NOT NULL, date TEXT, text TEXT NOT NULL, revision TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_note_reminders_noteId ON note_reminders(noteId)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE projects ADD COLUMN knowledgeFolderId TEXT")
                db.execSQL("ALTER TABLE projects ADD COLUMN knowledgeExcludedIdsJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN boundNoteId TEXT DEFAULT NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_chat_sessions_boundNoteId ON chat_sessions(boundNoteId)")
                bindLegacyNoteCollaborations(db)
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN isChaosEntry INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE notes ADD COLUMN mediaType TEXT NOT NULL DEFAULT 'TEXT'")
                db.execSQL("ALTER TABLE notes ADD COLUMN localMediaUri TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN distilledCollagePath TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN summary80 TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN derivedJson TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN contentHash TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN distillStatus TEXT NOT NULL DEFAULT 'NONE'")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN distillError TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE notes SET isDeleted = 1 WHERE deletedAt IS NOT NULL")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `note_transcripts` (
                        `noteId` TEXT NOT NULL,
                        `rawText` TEXT NOT NULL,
                        `segmentsJson` TEXT,
                        `sourceType` TEXT NOT NULL,
                        `modelName` TEXT,
                        `durationMs` INTEGER NOT NULL,
                        `charCount` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`noteId`),
                        FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_transcripts_noteId` ON `note_transcripts` (`noteId`)")
            }
        }

        fun create(context: Context): NotesDatabase =
            Room.databaseBuilder(context, NotesDatabase::class.java, "dsh_notes.db")
                .addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                    MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
                    MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
                )
                .build()
    }
}
