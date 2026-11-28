package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceScopeIsolationTest {
  private val folders = listOf(
    FolderEntity("fa", "组 A", projectId = null),
    FolderEntity("fb", "组 B", projectId = null),
  )

  private val unfiled = WorkspaceNoteScope(null, "未分类", folders, emptySet(), rootFolder = null)
  private val groupA = WorkspaceNoteScope(null, "组 A", folders, emptySet(), rootFolder = "fa")

  private val unfiledNote = NoteEntity("u", "未分类", "本文", createdAt = 1, updatedAt = 2)
  private val folderNote = NoteEntity("f", "文件夹", "本文", folderId = "fa", createdAt = 1, updatedAt = 2)
  private val projectNote = NoteEntity("p", "项目", "本文", projectId = "proj", createdAt = 1, updatedAt = 2)
  private val chaosNote = unfiledNote.copy(id = "c", isChaosEntry = true)
  private val trashNote = unfiledNote.copy(id = "t", isDeleted = true, deletedAt = 3)
  private val archivedNote = unfiledNote.copy(id = "a", archivedAt = 4)

  @Test fun uncategorizedOnlyMatchesLooseNotes() {
    assertTrue(unfiled.uncategorizedOnly)
    assertTrue(unfiled.contains(unfiledNote))
    assertFalse(unfiled.contains(folderNote))
    assertFalse(unfiled.contains(projectNote))
    assertFalse(unfiled.contains(chaosNote))
    assertFalse(unfiled.contains(trashNote))
    assertFalse(unfiled.contains(archivedNote))
  }

  @Test fun folderScopeRejectsSiblingUnfiled() {
    assertTrue(groupA.contains(folderNote))
    assertFalse(groupA.contains(unfiledNote))
    assertFalse(groupA.contains(NoteEntity("s", "兄弟", "本文", folderId = "fb", createdAt = 1, updatedAt = 2)))
    assertTrue(groupA.available("fa"))
    assertFalse(groupA.available("fb"))
  }

  @Test fun uncategorizedOverviewFoldersEmpty() {
    val exposed = if (unfiled.uncategorizedOnly) emptyList() else folders.filter { unfiled.available(it.id) }
    assertTrue(exposed.isEmpty())
  }

  @Test fun sqlSearchStillBroadButContainsFiltersFolders() = Wave2SqlFixture().use { db ->
    db.execute(
      """INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,projectId,folderId,isChaosEntry,isDeleted,deletedAt,archivedAt)
        VALUES ('u','目标','本文',0,1,2,NULL,NULL,0,0,NULL,NULL),
               ('f','目标','本文',0,1,2,NULL,'fa',0,0,NULL,NULL),
               ('o','目标','本文',0,1,2,'proj',NULL,0,0,NULL,NULL),
               ('c','目标','本文',0,1,2,NULL,NULL,1,0,NULL,NULL),
               ('t','目标','本文',0,1,2,NULL,NULL,0,1,3,NULL)""",
    )
    val data = listOf(unfiledNote, folderNote, projectNote, chaosNote, trashNote)
    val candidates = db.ids("searchWorkspace", "projectId" to null, "query" to "目标").toSet()
    fun permitted(ids: Set<String>) = data.filter { it.id in ids && unfiled.contains(it) }.map { it.id }.toSet()
    assertEquals(setOf("u", "f"), candidates)
    assertEquals(setOf("u"), permitted(candidates))
  }
}