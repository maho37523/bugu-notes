package com.dspro.android.data.notes

import com.dspro.android.data.cleanInspirationTitle
import com.dspro.android.data.inspirationTitle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChatTitleAndScopeTest {
    @Test fun titleStripsPunctuationAndCapsUnicodeLengthAndFallsBackToQuestion() = runBlocking {
        assertEquals("怎样处理项目复盘记录的边", cleanInspirationTitle("《“怎样处理项目复盘记录的边界？”》"))
        assertEquals("整理旧笔记", inspirationTitle("怎么开始？", "从分类开始。") { _, _ -> Result.success("「整理旧笔记。」") })
        assertEquals("怎么开始", inspirationTitle("怎么开始？", "从分类开始。") { _, _ ->
            Result.failure(IllegalStateException("synthetic failure"))
        })
    }

    @Test fun roomSearchRespectsWorkspaceAndMembershipFiltersDeletedArchivedAndOtherFolders() {
        Wave2SqlFixture().use { db ->
            db.execute("""INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,projectId,folderId,isChaosEntry,isDeleted,deletedAt)
                VALUES ('here','目标','本文',0,1,2,'p','a',0,0,NULL),
                       ('sibling','目标','本文',0,1,2,'p','b',0,0,NULL),
                       ('other','目标','本文',0,1,2,'q',NULL,0,0,NULL),
                       ('deleted','目标','本文',0,1,2,'p','a',0,1,3),
                       ('inbox','目标','本文',0,1,2,NULL,NULL,1,0,NULL)""")
            val data = listOf(
                NoteEntity("here", "目标", "本文", "a", "p", createdAt = 1, updatedAt = 2),
                NoteEntity("sibling", "目标", "本文", "b", "p", createdAt = 1, updatedAt = 2),
                NoteEntity("other", "目标", "本文", projectId = "q", createdAt = 1, updatedAt = 2),
            )
            val all = db.ids("searchActiveNotes", "query" to "目标").toSet()
            val current = db.ids("searchWorkspace", "projectId" to "p", "query" to "目标").toSet()
            val folders = listOf(FolderEntity("a", "组一", projectId = "p"), FolderEntity("b", "组二", projectId = "p"))
            val group = WorkspaceNoteScope("p", "组一", folders, emptySet(), "a")
            val scopes = listOf(WorkspaceNoteScope("p", "项目", folders, emptySet()),
                WorkspaceNoteScope("q", "其他", emptyList(), emptySet()))
            fun ids(candidates: Set<String>, permitted: List<WorkspaceNoteScope>) =
                data.filter { row -> row.id in candidates && permitted.any { it.contains(row) } }.map { it.id }.toSet()
            assertEquals(setOf("here", "sibling", "other"), all)
            assertEquals(setOf("here"), ids(current, listOf(group)))
            assertEquals(all, ids(all, scopes))
            assertTrue(ids(all, emptyList()).isEmpty())
            val unfiled = WorkspaceNoteScope(null, "未分类", folders, emptySet(), rootFolder = null)
            val loose = NoteEntity("loose", "目标", "本文", createdAt = 1, updatedAt = 2)
            val inbox = NoteEntity("inbox", "目标", "本文", "b", createdAt = 1, updatedAt = 2)
            assertTrue(unfiled.contains(loose))
            assertFalse(unfiled.contains(inbox))
        }
    }
}
