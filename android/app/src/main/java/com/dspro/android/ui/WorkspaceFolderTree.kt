package com.dspro.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.FolderEntity
import com.dspro.android.data.notes.FolderScopeMigration
import com.dspro.android.data.notes.ScopedFolderRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class WorkspaceFolderTree(folders: List<FolderEntity>, projectId: String?, excluded: String? = null) {
    private val byId = folders.filter { it.projectId == projectId }.associateBy { it.id }
    val active = byId.values.filter { folder ->
        path(folder.id)?.none { it.archivedAt != null || it.id == excluded } == true
    }
    private val activeById = active.associateBy { it.id }
    val children = active.groupBy { it.parentId }
    private val records = active.map { ScopedFolderRecord(it.id, it.name, it.sort, it.archivedAt, it.projectId, it.parentId) }

    fun path(id: String): List<FolderEntity>? {
        val ancestors = mutableListOf<FolderEntity>()
        val visited = mutableSetOf<String>()
        var next: String? = id
        while (next != null) {
            if (!visited.add(next)) return null
            val row = byId[next] ?: return null
            ancestors.add(row)
            next = row.parentId
        }
        return ancestors.asReversed()
    }

    fun visible(expanded: Set<String>): List<FolderEntity> =
        FolderScopeMigration.visibleIds(records, expanded).mapNotNull(activeById::get)

    fun contains(id: String): Boolean = id in activeById
}

@Composable
internal fun MoveLocationDialog(
    folders: List<FolderEntity>,
    projectId: String?,
    initialFolderId: String?,
    onDismiss: () -> Unit,
    onMove: suspend (String?) -> Unit,
    excludedFolderId: String? = null,
    header: @Composable (() -> Unit)? = null,
) {
    val tree = remember(folders, projectId, excludedFolderId) { WorkspaceFolderTree(folders, projectId, excludedFolderId) }
    var selected by remember(projectId, initialFolderId) { mutableStateOf(initialFolderId) }
    var expanded by remember(projectId, initialFolderId) { mutableStateOf<Set<String>>(emptySet()) }
    var openedInitialPath by remember(projectId, initialFolderId) { mutableStateOf(false) }
    LaunchedEffect(tree, initialFolderId) {
        if (!openedInitialPath && initialFolderId != null) {
            tree.path(initialFolderId)?.let { path ->
                expanded = expanded + path.dropLast(1).map { it.id }
                openedInitialPath = true
            }
        }
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember(projectId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val available = selected?.let(tree::contains) ?: true
    val path = selected?.let { tree.path(it)?.joinToString(" / ") { row -> row.name } }
    fun choose(id: String?) { selected = id; error = null }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("移动位置") },
        text = {
            Column {
                if (!busy) header?.invoke()
                Text(if (available) "目标：根目录" + (path?.let { " / $it" } ?: "") else "所选文件夹已不可用，请重新选择")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { choose(null) }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected == null, { choose(null) }, enabled = !busy)
                            Text("根目录")
                        }
                    }
                    items(tree.visible(expanded), key = { it.id }) { folder ->
                        val depth = tree.path(folder.id).orEmpty().size - 1
                        Row(Modifier.fillMaxWidth().padding(start = (depth.coerceIn(0, 8) * 12).dp)
                            .clickable(enabled = !busy) { choose(folder.id) }, verticalAlignment = Alignment.CenterVertically) {
                            val hasChildren = !tree.children[folder.id].isNullOrEmpty()
                            if (hasChildren) IconButton(onClick = {
                                expanded = if (folder.id in expanded) expanded - folder.id else expanded + folder.id
                            }, enabled = !busy) {
                                val open = folder.id in expanded
                                Icon(if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, if (open) "折叠 ${folder.name}" else "展开 ${folder.name}")
                            } else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Folder, null, modifier = Modifier.size(18.dp))
                            }
                            RadioButton(selected == folder.id, null, modifier = Modifier.padding(end = 8.dp), enabled = !busy)
                            Text(folder.name)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (busy) return@TextButton
                val destination = selected
                busy = true
                error = null
                scope.launch {
                    try {
                        onMove(destination)
                        onDismiss()
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        error = failure.message ?: "移动失败，请重试"
                    } finally {
                        busy = false
                    }
                }
            }, enabled = !busy && available) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}
