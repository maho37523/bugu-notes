package com.dspro.android.ui.notes

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.NoteRevisionEntity
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.DshSheetShape
import com.dspro.android.ui.paperSecondaryText
import com.dspro.android.ui.MoveLocationDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun VersionRow(revision: NoteRevisionEntity, enabled: Boolean, onRename: () -> Unit, onRestore: () -> Unit) {
    val c = Dsh.colors
    Surface(
        color = c.background,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                "v${revision.version} · ${revision.name.ifBlank { revision.reason }}",
                color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
            Text(relativeTime(revision.createdAt), color = c.subtle, fontSize = 11.sp)
            Row(Modifier.align(Alignment.End)) {
                TextButton(enabled = enabled, onClick = onRename) { Text("重命名") }
                TextButton(enabled = enabled, onClick = onRestore) { Text("恢复") }
            }
        }
    }
}


internal fun relativeTime(time: Long): String {
    val diff = System.currentTimeMillis() - time
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        else -> java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(time))
    }
}


internal enum class EditorFocusTarget { TITLE, BODY }

@Composable
internal fun NoteTitleField(
    title: String, isEditing: Boolean, focusTitle: Boolean, onFocusApplied: () -> Unit,
    onEdit: () -> Unit, onChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit = {},
) {
    val overlaySettled = com.dspro.android.ui.LocalOverlayTransitionSettled.current; val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.titleLarge.copy(color = colors.onBackground)
    val keyboard = LocalSoftwareKeyboardController.current
    val requester = remember { FocusRequester() }
    var value by remember { mutableStateOf(TextFieldValue(title)) }
    val field = if (value.text == title) value else TextFieldValue(title,
        TextRange(value.selection.start.coerceAtMost(title.length), value.selection.end.coerceAtMost(title.length)))
    val modifier = Modifier.fillMaxWidth()
        .padding(horizontal = EditorHorizontalPaddingDp.dp).padding(top = 6.dp)
    if (isEditing) {
        BasicTextField(
            value = field, onValueChange = { value = it; onChange(it.text) },
            textStyle = style, cursorBrush = androidx.compose.ui.graphics.SolidColor(Dsh.colors.primary),
            maxLines = 4,
            modifier = modifier
                .focusRequester(requester)
                .onFocusChanged { onFocusChange(it.isFocused) },
            decorationBox = { inner ->
                Box {
                    if (title.isBlank()) Text("无标题笔记", color = colors.paperSecondaryText, style = style)
                    inner()
                }
            },
        )
        LaunchedEffect(overlaySettled, focusTitle) {
            if (overlaySettled && focusTitle) {
                requester.requestFocus()
                keyboard?.show()
                onFocusApplied()
            }
        }
    } else {
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        val activate by rememberUpdatedState<(Int) -> Unit> { offset ->
            value = TextFieldValue(title, TextRange(offset.coerceIn(0, title.length)))
            onEdit()
        }
        Text(title.ifBlank { "无标题笔记" },
            modifier.pointerInput(title) {
                detectTapGestures(onTap = { activate(layout?.getOffsetForPosition(it) ?: 0) })
            }.semantics { onClick("编辑标题") { activate(title.length); true } },
            color = if (title.isBlank()) colors.paperSecondaryText else colors.onBackground,
            style = style, maxLines = 4, overflow = TextOverflow.Ellipsis, onTextLayout = { layout = it })
    }
}

@Composable
internal fun EditorMoveLocationDialog(
    repository: NotesRepository,
    projectId: String?,
    folderId: String?,
    isDraft: Boolean,
    onDismiss: () -> Unit,
    onMove: suspend (String?, String?) -> Unit,
) {
    var targetProject by remember(projectId) { mutableStateOf(projectId) }
    val folders by remember(targetProject) { repository.observeFolders(targetProject) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    MoveLocationDialog(
        folders, targetProject, folderId.takeIf { targetProject == projectId },
        onDismiss = onDismiss,
        onMove = { destination -> onMove(targetProject, destination) },
        header = if (!isDraft) null else ({
            val projects by repository.workspaceProjects.collectAsStateWithLifecycle(initialValue = emptyList())
            var chooseProject by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { chooseProject = true }) {
                    Text(projects.firstOrNull { it.id == targetProject }?.name ?: "未分类项目")
                }
                DropdownMenu(chooseProject, { chooseProject = false }) {
                    DropdownMenuItem(text = { Text(com.dspro.android.ui.UNCATEGORIZED_WORKSPACE_LABEL) }, onClick = { targetProject = null; chooseProject = false })
                    projects.filter { it.archivedAt == null }.forEach { project ->
                        DropdownMenuItem(text = { Text(project.name) }, onClick = { targetProject = project.id; chooseProject = false })
                    }
                }
            }
        }),
    )
}
