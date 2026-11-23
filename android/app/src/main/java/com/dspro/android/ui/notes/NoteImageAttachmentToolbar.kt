package com.dspro.android.ui.notes

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.ImageLayoutMath
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.NoteAttachmentMarkdown

internal data class ImageSpanSelection(val start: Int, val source: String, val revision: Int)

@Composable
internal fun NoteImageAttachmentToolbar(
    selection: ImageSpanSelection,
    document: NoteDocument,
    row: AttachmentEntity?,
    onDismiss: () -> Unit,
    onReplace: () -> Unit,
    onPreview: () -> Unit,
    onExport: () -> Unit,
    onDetached: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val liveReference = remember(document.markdown, selection.start) {
        NoteAttachmentMarkdown.references(document.markdown).firstOrNull { reference ->
            selection.start in reference.start until reference.end
        } ?: NoteAttachmentMarkdown.references(document.markdown).minByOrNull { reference ->
            kotlin.math.abs(reference.start - selection.start)
        }
    }
    val spanStart = liveReference?.start ?: selection.start
    val spanSource = liveReference?.let { document.markdown.substring(it.start, it.end) } ?: selection.source
    val revision = document.revision
    val widthPercent = liveReference?.widthPercent ?: 100
    val bias = liveReference?.resolvedHorizontalBias() ?: 0f
    val canAlign = widthPercent < 100
    val colors = MaterialTheme.colorScheme
    val emphasis = colors.primary
    val muted = colors.onSurfaceVariant
    Surface(
        modifier,
        shape = MaterialTheme.shapes.small,
        color = colors.surfaceContainerHigh,
        tonalElevation = 2.dp,
    ) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (canAlign) {
                listOf(
                    AttachmentAlignment.LEFT to "左",
                    AttachmentAlignment.CENTER to "中",
                    AttachmentAlignment.RIGHT to "右",
                ).forEach { (option, label) ->
                    val chosen = kotlin.math.abs(bias - ImageLayoutMath.alignmentToBias(option)) <= ImageLayoutMath.SNAP_THRESHOLD
                    TextButton(onClick = {
                        document.setImageAlignment(spanStart, spanSource, option, revision)
                    }) {
                        Text(
                            label,
                            maxLines = 1,
                            softWrap = false,
                            color = if (chosen) emphasis else muted,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            TextButton(onClick = onPreview) {
                Text("预览", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = {
                document.moveAttachmentBlock(spanStart, spanSource, up = true, revision)
            }) {
                Text("上移", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = {
                document.moveAttachmentBlock(spanStart, spanSource, up = false, revision)
            }) {
                Text("下移", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
            }
            if (row != null) {
                TextButton(onClick = onReplace) {
                    Text("替换", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onExport) {
                    Text("保存", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
                }
            }
            TextButton(onClick = {
                if (document.detachAttachment(spanStart, spanSource, revision)) {
                    onDismiss()
                    onDetached()
                }
            }) {
                Text("移出", maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}