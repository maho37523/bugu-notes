package com.dspro.android.ui

import com.dspro.android.data.notes.FolderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveTargetNormalizationTest {
    @Test
    fun keepsSingleRootAndDedupesByProjectFolderPair() {
        val folders = listOf(
            FolderEntity("f-uncat", UNCATEGORIZED_WORKSPACE_LABEL, 0, null, "proj-a", null),
            FolderEntity("f-nested", "素材", 1, null, "proj-a", "f-uncat"),
            FolderEntity("f-nested", "素材", 1, null, "proj-a", "f-uncat"),
        )
        val tree = WorkspaceFolderTree(folders, "proj-a")
        val targets = normalizeMoveTargets("proj-a", "工作台", folders, tree)
        assertEquals("工作台 / 根目录", targets.first().label)
        assertEquals(3, targets.size)
        assertEquals(3, targets.map { it.projectId to it.folderId }.toSet().size)
        assertTrue(targets.any { it.folderId == "f-nested" && it.label == "工作台 / 未分类 / 素材" })
    }

    @Test
    fun filtersDuplicateUncategorizedFolders() {
        val folders = listOf(
            FolderEntity("root-name", UNCATEGORIZED_WORKSPACE_LABEL, 0, null, null, null),
            FolderEntity("dup", " 未分类 ", 0, null, null, null),
            FolderEntity("child", "收集", 1, null, null, "root-name"),
        )
        val tree = WorkspaceFolderTree(folders, null)
        val targets = normalizeMoveTargets(null, UNCATEGORIZED_WORKSPACE_LABEL, folders, tree)
        assertEquals(2, targets.size)
        assertEquals(UNCATEGORIZED_WORKSPACE_LABEL, targets.first().label)
        assertNull(targets.first().folderId)
        assertEquals("child", targets[1].folderId)
        assertEquals("收集", targets[1].label)
    }
}