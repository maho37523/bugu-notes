package com.dspro.android.data.notes

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UnifiedRecycleBinTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun softDeleteHidesBothKindsAndRestorationKeepsTheirOriginsAndMedia() {
        Wave2SqlFixture().use { db ->
            seed(db)
            val media = files.newFile("retained.jpg")
            for (id in listOf("note", "black-hole")) db.update("softDelete", "id" to id, "time" to 5L)
            assertEquals(emptyList<String>(), db.ids("observeNotes"))
            assertEquals(emptyList<String>(), db.ids("observeChaosEntries"))
            assertEquals(emptyList<String>(), db.ids("searchActiveNotes", "query" to "样本"))
            assertEquals(setOf("note", "black-hole"), db.ids("observeTrash").toSet())
            assertTrue(media.exists())
            assertEquals(0, db.update("softDelete", "id" to "note", "time" to 7L))
            db.update("restore", "id" to "note", "deletedAt" to 7L)
            assertEquals(setOf("note", "black-hole"), db.ids("observeTrash").toSet())
            for (id in listOf("note", "black-hole")) db.update("restore", "id" to id, "deletedAt" to 5L)
            assertEquals(listOf("note"), db.ids("observeNotes"))
            assertEquals(listOf("black-hole"), db.ids("observeChaosEntries"))
            assertEquals("desk:folder:0", db.value("SELECT projectId || ':' || folderId || ':' || isChaosEntry FROM notes WHERE id='note'"))
            assertEquals("1", db.value("SELECT isChaosEntry FROM notes WHERE id='black-hole'"))
            assertTrue(media.exists())
        }
    }

    @Test fun expiresAtExactlyThirtyDaysAndClearsOwnedMedia() {
        Wave2SqlFixture().use { db ->
            seed(db)
            val now = TRASH_RETENTION_MS + 1000
            db.update("softDelete", "id" to "note", "time" to 1000L)
            db.update("softDelete", "id" to "black-hole", "time" to 1001L)
            val past = db.ids("trashBefore", "cutoff" to now - TRASH_RETENTION_MS)
            assertEquals(listOf("note"), past)
            val parent = files.newFolder("attachments")
            val image = parent.resolve("expired.jpg").apply { writeText("fixture") }
            val outside = files.newFile("unowned.jpg")
            db.update("hardDelete", "id" to past.single())
            deleteOwnedNoteMedia(files.root, image.path)
            deleteOwnedNoteMedia(files.root, outside.path)
            assertFalse(image.exists())
            assertTrue(outside.exists())
            assertNull(db.value("SELECT id FROM notes WHERE id='note'"))
            assertEquals(listOf("black-hole"), db.ids("observeTrash"))
        }
    }

    private fun seed(db: Wave2SqlFixture) {
        db.execute("""INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,projectId,folderId,isChaosEntry)
            VALUES ('note','样本笔记','旧正文',0,1,2,'desk','folder',0),
                   ('black-hole','样本黑洞','原始记录',0,1,2,NULL,NULL,1)""")
    }
}
