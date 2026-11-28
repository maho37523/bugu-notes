package com.dspro.android.ui

import com.dspro.android.data.notes.Wave2SqlFixture
import org.junit.Assert.*
import org.junit.Test

class MultiSelectBatchActionTest {
    @Test fun longPressEntryToggleAllInvertAndExit() {
        val visible = setOf("a", "b", "c")
        val activated = BatchSelection().enter("a")
        assertTrue(activated.active)
        assertEquals(setOf("a"), activated.ids)
        assertEquals(emptySet<String>(), activated.toggle("a").ids)
        assertEquals(visible, activated.toggleAll(visible).ids)
        assertEquals(emptySet<String>(), activated.toggleAll(visible).toggleAll(visible).ids)
        assertEquals(setOf("a", "c"), activated.toggleAll(visible).toggle("b").ids)
        assertEquals(emptySet<String>(), BatchSelection().ids)
        assertFalse(BatchSelection().active)
    }

    @Test fun batchMovePromoteAndTrashUseSelectedIdsAndPreserveUnselectedRows() {
        Wave2SqlFixture().use { db ->
            db.execute("""INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,isChaosEntry,distillStatus)
                VALUES ('a','A','',0,1,2,0,'NONE'), ('b','B','',0,1,2,1,'PENDING'),
                       ('c','C','',0,1,2,0,'NONE'), ('d','D','',0,1,2,1,'DONE')""")
            val notes = BatchSelection().enter("a").toggle("c")
            for (id in notes.ids) db.update("moveToFolder", "id" to id, "folderId" to "group", "time" to 3L)
            assertEquals("2", db.value("SELECT COUNT(*) FROM notes WHERE folderId='group'"))
            val blackHole = BatchSelection().enter("b").toggle("d")
            for (id in blackHole.ids) db.update("promoteChaosToFormal", "id" to id, "projectId" to "desk", "folderId" to "chosen")
            assertEquals(emptyList<String>(), db.ids("observeChaosEntries"))
            assertEquals("2", db.value("SELECT COUNT(*) FROM notes WHERE folderId='chosen' AND projectId='desk'"))
            assertEquals("NONE", db.value("SELECT distillStatus FROM notes WHERE id='b'"))
            for (id in notes.ids) db.update("softDelete", "id" to id, "time" to 4L)
            assertEquals(setOf("a", "c"), db.ids("observeTrash").toSet())
            assertEquals(setOf("b", "d"), db.ids("observeNotes").toSet())
        }
    }
}
