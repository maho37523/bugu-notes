package com.dspro.android.ui

import com.dspro.android.data.notes.FolderEntity

internal data class MoveTarget(val projectId: String?, val folderId: String?, val label: String)

internal fun normalizeMoveTargets(
    projectId: String?,
    projectLabel: String,
    folders: List<FolderEntity>,
    tree: WorkspaceFolderTree,
): List<MoveTarget> = buildNoteFolderPickerTargets(projectId, projectLabel, folders, tree)