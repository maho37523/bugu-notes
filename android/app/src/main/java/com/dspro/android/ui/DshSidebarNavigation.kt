package com.dspro.android.ui

import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

internal fun shouldSkipSidebarDraftWait(
    item: WorkspaceSidebarItem,
    screen: Screen,
    newNoteDraft: com.dspro.android.data.notes.NoteEntity?,
    draftReady: Boolean,
    workspaceBusy: Boolean,
    backupBusy: Boolean,
    validatingNoteDraft: Boolean,
): Boolean {
    if (item != WorkspaceSidebarItem.Settings) return false
    if (screen !in setOf(Screen.Library, Screen.Archive, Screen.Trash) || newNoteDraft != null) return false
    return draftReady && !workspaceBusy && !backupBusy && !validatingNoteDraft
}

@Composable
internal fun OverlayDrawerSnapEffect(overlayCoveringWorkspace: Boolean, drawerState: DrawerState) {
    LaunchedEffect(overlayCoveringWorkspace) {
        if (overlayCoveringWorkspace && drawerState.isOpen) drawerState.snapTo(DrawerValue.Closed)
    }
}

internal fun handleWorkspaceSidebarItem(navState: DshNavState, item: WorkspaceSidebarItem) {
    navState.applySidebarItem(item)
}