package com.dspro.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShortText
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.TagEntity
import com.dspro.android.data.notes.WorkspaceSearchResult

@Composable
fun WorkspaceSearchScreen(
    query: String,
    listState: LazyListState,
    onQueryChange: (String) -> Unit,
    results: List<WorkspaceSearchResult>,
    tags: List<TagEntity>,
    selectedTag: String?,
    selectedType: String?,
    scopeName: String,
    onTag: (String?) -> Unit,
    onType: (String?) -> Unit,
    onOpen: (WorkspaceSearchResult) -> Unit,
    onBack: () -> Unit,
) {
    val c = Dsh.colors
    val visibleResults = results.filter {
        (selectedType == null || (selectedType == "note" && it.kind == "note") || (selectedType == "chat" && it.kind in setOf("chat", "message")) || (selectedType == "folder" && it.kind == "folder")) &&
            (selectedTag == null || it.kind == "note")
    }
    Column(Modifier.fillMaxSize()) {
        SimpleTopBar("搜索", onBack = onBack)
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
            singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(19.dp), tint = c.muted) },
            placeholder = { Text("搜索笔记、对话和文件夹") },
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = c.surface,
                focusedContainerColor = c.surface,
                unfocusedBorderColor = c.hairlineStrong,
            ),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            listOf(null to "全部", "note" to "笔记", "chat" to "对话", "folder" to "文件夹").forEach { (key, label) ->
                PaperUnderlineTab(label, selectedType == key, { onType(key) })
            }
        }
        DshHairline(Modifier.padding(horizontal = 18.dp))
        if ((tags.isNotEmpty() || selectedTag != null) && selectedType != "chat" && selectedType != "folder") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
                TextButton(onClick = { onTag(null) }) { Text(if (selectedTag == null) "✓ 全部标签" else "全部标签") }
                tags.forEach { tag -> TextButton(onClick = { onTag(if (selectedTag == tag.id) null else tag.id) }) { Text(if (selectedTag == tag.id) "✓ ${tag.name}" else tag.name) } }
            }
        }
        Text("范围：$scopeName${if (selectedTag != null) " · 标签仅筛选笔记" else ""}", color = c.subtle,
            style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
        if (query.isNotBlank() && visibleResults.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("当前范围没有匹配结果", color = c.muted, style = MaterialTheme.typography.bodyMedium) }
        } else if (query.isNotBlank()) {
            LazyColumn(state = listState, contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
                items(visibleResults, key = { "${it.kind}:${it.noteId}:${it.sessionId}:${it.messageId}:${it.folderId}" }) { result ->
                    val (icon, kind) = when (result.kind) {
                        "note" -> Icons.Outlined.Description to "笔记"
                        "message" -> Icons.AutoMirrored.Outlined.ShortText to "消息"
                        "folder" -> Icons.Outlined.Folder to "文件夹"
                        else -> Icons.Outlined.ChatBubbleOutline to "对话"
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                        .clickable { onOpen(result) }.padding(horizontal = 4.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(icon, kind, Modifier.padding(top = 2.dp).size(18.dp), tint = c.subtle)
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(result.title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (result.snippet.isNotBlank()) Text(result.snippet, color = c.muted,
                                style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    DshHairline(Modifier.padding(start = 32.dp))
                }
            }
        }
    }
}
