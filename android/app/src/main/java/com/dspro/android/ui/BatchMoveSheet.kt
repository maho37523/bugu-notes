package com.dspro.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.data.notes.ProjectEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatchMoveSheet(
    promote: Boolean,
    initialProject: String?,
    projects: List<ProjectEntity>,
    repository: NotesRepository,
    onDismiss: () -> Unit,
    onMove: suspend (String?, String?) -> Unit,
) {
    var project by remember { mutableStateOf(initialProject) }
    var showProjects by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val folders by remember(project) {
        val owner = project
        repository.observeFolders(owner)
    }.collectAsStateWithLifecycle(emptyList())
    val tree = remember(project, folders) { WorkspaceFolderTree(folders, project) }
    val projectLabel = projects.firstOrNull { it.id == project }?.name ?: UNCATEGORIZED_WORKSPACE_LABEL
    val moveTargets = remember(project, folders, tree, projectLabel) {
        normalizeMoveTargets(project, projectLabel, folders, tree)
    }
    fun move(folder: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                onMove(project, folder)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "移动失败，请检查所选条目与目标分组"
            } finally {
                busy = false
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = PaperTokens.SheetShape,
        containerColor = MaterialTheme.colorScheme.paperBackground,
    ) {
        Column(Modifier.fillMaxWidth().height((LocalConfiguration.current.screenHeightDp * 0.46f).dp).padding(horizontal = 20.dp)) {
            Text(if (promote) "移入笔记" else "移动分组", style = MaterialTheme.typography.titleMedium)
            if (promote) Box {
                TextButton({ showProjects = true }, enabled = !busy) {
                    Text(projects.firstOrNull { it.id == project }?.name ?: UNCATEGORIZED_WORKSPACE_LABEL)
                }
                DropdownMenu(showProjects, { showProjects = false }) {
                    DropdownMenuItem({ Text(UNCATEGORIZED_WORKSPACE_LABEL) }, { project = null; showProjects = false })
                    projects.filter { it.archivedAt == null }.forEach { row ->
                        DropdownMenuItem({ Text(row.name) }, { project = row.id; showProjects = false })
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            LazyColumn {
                items(moveTargets, key = { "${it.projectId}:${it.folderId}" }) { target ->
                    TextButton({ move(target.folderId) }, enabled = !busy) { Text(target.label) }
                }
            }
        }
    }
}
