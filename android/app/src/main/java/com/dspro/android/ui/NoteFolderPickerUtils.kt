package com.dspro.android.ui

import com.dspro.android.data.notes.FolderEntity

internal fun isRedundantUncategorizedFolderName(name: String): Boolean =
    name.trim() == UNCATEGORIZED_WORKSPACE_LABEL

internal fun buildNoteFolderPickerTargets(
    projectId: String?,
    projectLabel: String,
    folders: List<FolderEntity>,
    tree: WorkspaceFolderTree,
): List<MoveTarget> {
    val deduped = LinkedHashMap<Pair<String?, String?>, MoveTarget>()
    val rootLabel = if (projectId == null) UNCATEGORIZED_WORKSPACE_LABEL else "$projectLabel / 根目录"
    deduped[projectId to null] = MoveTarget(projectId, null, rootLabel)
    for (folder in folders) {
        if (!tree.contains(folder.id)) continue
        if (projectId == null && isRedundantUncategorizedFolderName(folder.name)) continue
        val key = projectId to folder.id
        if (key in deduped) continue
        val pathSegments = tree.path(folder.id).orEmpty().map { it.name }
            .filterNot { projectId == null && isRedundantUncategorizedFolderName(it) }
        val pathLabel = pathSegments.joinToString(" / ").ifBlank { folder.name }
        val label = if (projectId == null) pathLabel else "$projectLabel / $pathLabel"
        deduped[key] = MoveTarget(projectId, folder.id, label)
    }
    return deduped.values.toList()
}