package com.dspro.android.ui.notes

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.*
import kotlinx.coroutines.launch

@Composable
internal fun KnowledgeSettings(project: ProjectEntity, notes: NotesRepository, projects: ProjectsRepository, onDismiss: () -> Unit) {
    val folders by remember(project.id) { notes.observeFolders(project.id) }.collectAsState(initial = emptyList())
    val rows by notes.notes.collectAsState(initial = emptyList())
    var selected by remember(project.id) { mutableStateOf(project.knowledgeFolderId) }
    var exclusions by remember(project.id) { mutableStateOf(org.json.JSONArray(project.knowledgeExcludedIdsJson).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }) }
    var error by remember { mutableStateOf<String?>(null) }
    fun path(id: String?): String {
        val result = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var cursor = folders.firstOrNull { it.id == id }
        while (cursor != null && seen.add(cursor.id)) {
            result.add(cursor.name)
            cursor = folders.firstOrNull { it.id == cursor?.parentId }
        }
        return result.asReversed().joinToString(" / ")
    }
    fun inKnowledge(id: String?): Boolean {
        val seen = mutableSetOf<String>()
        var current = id
        while (current != null && seen.add(current)) {
            if (current == selected) return true
            current = folders.firstOrNull { it.id == current }?.parentId
        }
        return false
    }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("${project.name} · 知识库") }, text = {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            Text("选择知识库目录，包含全部子目录。解除关联只停止提供资料，不删除文件夹或内容。删除文件夹在资源管理器中单独操作。")
            FilterChip(selected == null, { selected = null }, label = { Text("解除知识库关联") })
            folders.filter { it.archivedAt == null }.sortedBy { path(it.id) }.forEach { folder ->
                FilterChip(selected == folder.id, { selected = folder.id }, label = { Text(path(folder.id)) })
            }
            HorizontalDivider()
            Text("排除资料（勾选即排除，文件夹含子目录）")
            val candidates = if (selected == null) emptyList() else
                folders.filter { it.id != selected && inKnowledge(it.id) }.map { it.id to "目录 · ${path(it.id)}" } +
                rows.filter { it.projectId == project.id && it.deletedAt == null && inKnowledge(it.folderId) }.map { it.id to "笔记 · ${path(it.folderId)} / ${it.title}" }
            if (selected == null) Text("关联目录后可选择需要排除的资料")
            candidates.forEach { (id, label) ->
                Row {
                    Checkbox(id in exclusions, { excluded -> exclusions = if (excluded) exclusions + id else exclusions - id })
                    Text(label, modifier = Modifier.padding(top = 12.dp))
                }
            }
            Text("目录清单与读取正文分开；每次最多8篇，总正文12000字符，超出内容会注明未读取或截断。附件不会因关联目录而自动解析。", style = MaterialTheme.typography.bodySmall)
            if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(onClick = { scope.launch {
        runCatching { projects.setKnowledge(project.id, selected, exclusions) }.onSuccess { onDismiss() }.onFailure { error = it.message ?: "关联未保存" }
    } }) { Text("保存关联与排除") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
