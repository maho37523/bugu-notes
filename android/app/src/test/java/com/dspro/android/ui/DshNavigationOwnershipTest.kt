package com.dspro.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** Guards against reintroducing parallel navigation locals in DshApp. */
class DshNavigationOwnershipTest {
    @Test
    fun dshAppDoesNotDeclareParallelNavStateLocals() {
        val dshApp = File("src/main/java/com/dspro/android/ui/DshApp.kt")
        check(dshApp.isFile) { "Missing ${dshApp.path}" }
        val text = dshApp.readText()
        val forbidden = listOf(
            "var screen by",
            "var chaosMode by",
            "var settingsBack by",
            "var connectionBack by",
            "var memoryBack by",
            "var libraryFolderId by",
            "var archiveFolderId by",
            "var folderNavigationJson by",
            "var folderNavigationScope by",
        )
        val hits = forbidden.filter { text.contains(it) }
        assertFalse("Parallel navigation locals must not return to DshApp: $hits", hits.isNotEmpty())
    }

    @Test
    fun folderScopeSnapshotRestoresAfterProjectSwitch() {
        val nav = DshNavState()
        nav.folders.libraryFolderId = "folder-global"
        nav.folders.onProjectScopeChanged("project-1")
        assertEquals("project:project-1", nav.folders.scopeKey)
        nav.folders.libraryFolderId = "folder-project"
        nav.folders.onProjectScopeChanged(null)
        assertEquals("global", nav.folders.scopeKey)
        assertEquals("folder-global", nav.folders.libraryFolderId)
    }
}