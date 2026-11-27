package com.dspro.android.ui.notes

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dspro.android.data.notes.NoteTranscriptEntity
import com.dspro.android.data.notes.NoteTranscriptMeta
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.data.notes.TranscriptCodec
import com.dspro.android.data.notes.TranscriptWriteMode
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.DshIconButton
import com.dspro.android.ui.PaperTokens
import com.dspro.android.ui.paperAccentText
import com.dspro.android.ui.paperSecondaryText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranscriptSheet(
    noteId: String,
    meta: NoteTranscriptMeta,
    repository: NotesRepository,
    onDismiss: () -> Unit,
    onReorganize: (() -> Unit)?,
    persistBeforeWrite: suspend () -> Boolean,
    onWrittenToBody: (String) -> Unit,
) {
    val c = Dsh.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    @Suppress("ProduceStateDoesNotAssignValue")
    val entity by produceState<NoteTranscriptEntity?>(initialValue = null, noteId) {
        value = withContext(Dispatchers.IO) { repository.getTranscript(noteId) }
    }
    var query by remember { mutableStateOf("") }
    var matchIndex by remember { mutableIntStateOf(0) }
    var showWriteChoices by remember { mutableStateOf(false) }
    var showReplaceConfirm by remember { mutableStateOf(false) }
    val blocks = remember(entity) {
        entity?.let { TranscriptCodec.buildDisplayBlocks(it.rawText, it.segmentsJson) }.orEmpty()
    }
    val search = remember(blocks, query) { TranscriptCodec.findSearchMatches(blocks, query) }
    val listState = rememberLazyListState()
    LaunchedEffect(search.matches.size, query) { matchIndex = 0 }
    LaunchedEffect(matchIndex, search.matches) {
        val target = search.matches.getOrNull(matchIndex) ?: return@LaunchedEffect
        listState.animateScrollToItem(target.blockIndex)
    }

    fun metaSubtitle(): String {
        val parts = buildList {
            when (meta.sourceType) {
                "SUBTITLE" -> add("字幕")
                "ASR_CLOUD" -> add("云端转写")
                "ASR_LOCAL" -> add("本地转写")
                "MEDIA_IMPORT" -> add("媒体导入")
                else -> add(meta.sourceType)
            }
            meta.modelName?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (meta.durationMs > 0) add(TranscriptCodec.formatTimestamp(meta.durationMs))
            add("${meta.charCount} 字")
        }
        return parts.joinToString(" · ")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = PaperTokens.SheetShape,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("逐字稿", style = MaterialTheme.typography.titleMedium)
                    Text(metaSubtitle(), fontSize = 12.sp, color = c.muted, maxLines = 1)
                }
                DshIconButton(Icons.Outlined.Close, "关闭", onDismiss)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .weight(1f)
                        .background(c.muted.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onBackground),
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text("搜索逐字稿", color = c.muted, fontSize = 14.sp)
                        inner()
                    },
                )
                val total = search.total
                Text(
                    if (total == 0) "0/0" else "${matchIndex + 1}/$total",
                    modifier = Modifier.padding(horizontal = 8.dp),
                    fontSize = 12.sp,
                    color = c.muted,
                )
                IconButton(onClick = {
                    if (total > 0) matchIndex = (matchIndex - 1 + total) % total
                }, enabled = total > 0) {
                    Icon(Icons.Outlined.KeyboardArrowUp, null)
                }
                IconButton(onClick = {
                    if (total > 0) matchIndex = (matchIndex + 1) % total
                }, enabled = total > 0) {
                    Icon(Icons.Outlined.KeyboardArrowDown, null)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(blocks, key = { index, _ -> index }) { _, block ->
                    val highlights = search.matches.filter { it.blockIndex == block.blockIndex }
                    val active = highlights.getOrNull(matchIndex)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                val label = block.startMs?.let { TranscriptCodec.formatTimestamp(it) } ?: block.text.take(120)
                                clipboard.setText(AnnotatedString(block.text))
                                Toast.makeText(context, "已复制${if (block.startMs != null) " [$label]" else ""}", Toast.LENGTH_SHORT).show()
                            }
                            .padding(vertical = 4.dp),
                    ) {
                        block.startMs?.let {
                            Text(
                                "[${TranscriptCodec.formatTimestamp(it)}]",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = c.muted,
                            )
                        }
                        Text(
                            highlightedText(
                                block.text,
                                highlights,
                                active,
                                MaterialTheme.colorScheme.paperAccentText,
                                MaterialTheme.colorScheme.paperSecondaryText,
                            ),
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = {
                    val raw = entity?.rawText.orEmpty()
                    if (raw.isBlank()) return@TextButton
                    clipboard.setText(AnnotatedString(raw))
                    Toast.makeText(context, "已复制完整逐字稿", Toast.LENGTH_SHORT).show()
                }) { Text("复制", maxLines = 1) }
                TextButton(onClick = { showWriteChoices = true }) { Text("写入正文", maxLines = 1) }
                if (onReorganize != null) {
                    TextButton(onClick = { onDismiss(); onReorganize() }) { Text("重新整理", maxLines = 1) }
                }
            }
        }
    }

    if (showWriteChoices) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showWriteChoices = false },
            title = { Text("写入正文") },
            text = { Text("选择如何将逐字稿写入笔记正文。") },
            confirmButton = {
                TextButton(onClick = {
                    showWriteChoices = false
                    scope.launch {
                        val updated = withContext(Dispatchers.IO) {
                            TranscriptWriteBackSync.persistThenApply(
                                persistBeforeWrite,
                                repository,
                                noteId,
                                TranscriptWriteMode.Append,
                            )
                        }
                        if (updated != null) {
                            onWrittenToBody(updated.content)
                            Toast.makeText(context, "已追加到正文末尾", Toast.LENGTH_SHORT).show()
                        } else Toast.makeText(context, "写入失败", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("追加到末尾") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showWriteChoices = false
                    showReplaceConfirm = true
                }) { Text("覆盖正文") }
            },
        )
    }
    if (showReplaceConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showReplaceConfirm = false },
            title = { Text("覆盖当前正文？") },
            text = { Text("此操作将用纯净逐字稿替换当前正文，无法自动撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    showReplaceConfirm = false
                    scope.launch {
                        val updated = withContext(Dispatchers.IO) {
                            TranscriptWriteBackSync.persistThenApply(
                                persistBeforeWrite,
                                repository,
                                noteId,
                                TranscriptWriteMode.Replace,
                            )
                        }
                        if (updated != null) {
                            onWrittenToBody(updated.content)
                            Toast.makeText(context, "已覆盖正文", Toast.LENGTH_SHORT).show()
                        } else Toast.makeText(context, "写入失败", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("确认覆盖") }
            },
            dismissButton = {
                TextButton(onClick = { showReplaceConfirm = false }) { Text("取消") }
            },
        )
    }
}

private fun highlightedText(
    text: String,
    ranges: List<com.dspro.android.data.notes.TranscriptSearchMatch>,
    active: com.dspro.android.data.notes.TranscriptSearchMatch?,
    accent: androidx.compose.ui.graphics.Color,
    secondary: androidx.compose.ui.graphics.Color,
): AnnotatedString = buildAnnotatedString {
    if (ranges.isEmpty()) {
        append(text)
        return@buildAnnotatedString
    }
  var cursor = 0
    val sorted = ranges.sortedBy { it.start }
    for (range in sorted) {
        val start = range.start.coerceIn(0, text.length)
        val end = range.end.coerceIn(start, text.length)
        if (start > cursor) append(text.substring(cursor, start))
        val style = if (range == active) {
            SpanStyle(background = accent.copy(alpha = 0.35f))
        } else {
            SpanStyle(background = secondary.copy(alpha = 0.25f))
        }
        withStyle(style) { append(text.substring(start, end)) }
        cursor = end
    }
    if (cursor < text.length) append(text.substring(cursor))
}

internal fun transcriptMetaLabel(meta: NoteTranscriptMeta): String {
    val duration = meta.durationMs.takeIf { it > 0 }?.let { TranscriptCodec.formatTimestamp(it) }
    return buildString { append("逐字稿"); duration?.let { append(" · ").append(it) } }
}