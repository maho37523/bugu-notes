package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AttachmentLifecycleRefCountTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun softDeleteKeepsFilesUntilHardDelete() {
        Wave2SqlFixture().use { db ->
            val parent = files.newFolder("attachments").resolve("shared").apply { mkdirs() }
            val image = parent.resolve("shared.png").apply { writeText("img") }
            db.execute(
                """INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt)
                   VALUES ('n1','A','![a](attachment:shared)',0,1,1)""",
            )
            db.execute(
                """INSERT INTO attachments(id,ownerType,ownerId,name,mime,localPath,size,createdAt)
                   VALUES ('shared','note','n1','shared.png','image/png','${image.path.replace("'", "''")}',4,1)""",
            )
            db.update("softDelete", "id" to "n1", "time" to 9L)
            assertTrue(image.exists())
            db.update("restore", "id" to "n1", "deletedAt" to 9L)
            assertTrue(image.exists())
        }
    }

    @Test
    fun sharedAttachmentIdSurvivesSingleNotePurge() {
        val image = files.newFolder("media").resolve("shared.png").apply { writeText("payload") }
        val path = image.absolutePath.replace("'", "''")
        Wave2SqlFixture().use { db ->
            db.execute(
                """INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,deletedAt,isDeleted)
                   VALUES ('n1','A','![a](attachment:shared)',0,1,1,10,1),
                          ('n2','B','![a](attachment:shared)',0,1,1,NULL,0)""",
            )
            db.execute(
                """INSERT INTO attachments(id,ownerType,ownerId,name,mime,localPath,size,createdAt)
                   VALUES ('shared','note','n1','shared.png','image/png','$path',4,1)""",
            )
            val counts = mutableMapOf<String, Int>()
            db.value("SELECT content FROM notes WHERE id='n1'")?.let { AttachmentReferenceIndex.countsInText(it, counts) }
            db.value("SELECT content FROM notes WHERE id='n2'")?.let { AttachmentReferenceIndex.countsInText(it, counts) }
            assertEquals(2, counts["shared"])
            db.execute("DELETE FROM attachments WHERE ownerId='n1'")
            db.execute("DELETE FROM notes WHERE id='n1'")
            val remaining = AttachmentReferenceIndex.countsInText(
                db.value("SELECT content FROM notes WHERE id='n2'").orEmpty(),
            )
            assertEquals(1, remaining["shared"])
            assertTrue(image.exists())
        }
    }

    @Test
    fun zeroRefCountAllowsPhysicalCleanup() {
        Wave2SqlFixture().use { db ->
            val file = files.newFile("orphan.png")
            val path = file.absolutePath.replace("'", "''")
            db.execute(
                """INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,deletedAt,isDeleted)
                   VALUES ('n1','A','正文',0,1,1,10,1)""",
            )
            db.execute(
                """INSERT INTO attachments(id,ownerType,ownerId,name,mime,localPath,size,createdAt)
                   VALUES ('orphan','note','n1','orphan.png','image/png','$path',4,1)""",
            )
            val counts = mutableMapOf<String, Int>()
            db.value("SELECT content FROM notes WHERE id='n1'")?.let { AttachmentReferenceIndex.countsInText(it, counts) }
            assertEquals(0, counts.getOrDefault("orphan", 0))
            assertTrue(file.exists())
        }
    }
}