package com.dspro.android.ui

import com.dspro.android.data.notes.FolderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteFolderPickerUtilsTest {
    @Test
    fun keepsSingleDefaultUncategorizedAtTop() {
        val folders = listOf(
            FolderEntity("f1", UNCATEGORIZED_WORKSPACE_LABEL, 0, null, null, null),
            FolderEntity("f2", " 未分类 ", 0, null, null, null),
            FolderEntity("f3", "未分类", 0, null, null, null),
            FolderEntity("child", "素材", 1, null, null, "f1"),
        )
        val tree = WorkspaceFolderTree(folders, null)
        val labels = buildNoteFolderPickerTargets(null, UNCATEGORIZED_WORKSPACE_LABEL, folders, tree).map { it.label }
        assertEquals(listOf(UNCATEGORIZED_WORKSPACE_LABEL, "素材"), labels)
        assertEquals(1, labels.count { it == UNCATEGORIZED_WORKSPACE_LABEL || it.startsWith("$UNCATEGORIZED_WORKSPACE_LABEL /") })
        assertTrue(labels.none { it == "未分类（分组）" })
    }

    @Test
    fun preservesNormalProjectFolders() {
        val folders = listOf(
            FolderEntity("f-a", "工作台", 0, null, "proj", null),
            FolderEntity("f-b", "收集", 1, null, "proj", "f-a"),
        )
        val tree = WorkspaceFolderTree(folders, "proj")
        val targets = buildNoteFolderPickerTargets("proj", "项目A", folders, tree)
        assertEquals("项目A / 根目录", targets.first().label)
        assertNull(targets.first().folderId)
        assertEquals("f-b", targets.last().folderId)
        assertEquals("项目A / 工作台 / 收集", targets.last().label)
    }
}