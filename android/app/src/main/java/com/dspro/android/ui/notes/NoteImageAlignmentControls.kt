package com.dspro.android.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.AttachmentAlignment

internal fun AttachmentAlignment.semanticAlignLabel(): String = when (this) {
    AttachmentAlignment.LEFT -> "图片左对齐"
    AttachmentAlignment.CENTER -> "图片居中"
    AttachmentAlignment.RIGHT -> "图片右对齐"
}

@Composable
internal fun NoteImageCapsuleAlignButton(
    align: AttachmentAlignment,
    active: AttachmentAlignment,
    onAlign: (AttachmentAlignment) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val chosen = active == align
    val tint = if (chosen) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.72f)
    val indent = when (align) {
        AttachmentAlignment.LEFT -> 0.dp
        AttachmentAlignment.CENTER -> 3.dp
        AttachmentAlignment.RIGHT -> 6.dp
    }
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(if (chosen) colors.primary.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
            .semantics { contentDescription = align.semanticAlignLabel() }
            .clickable { onAlign(align) },
        contentAlignment = Alignment.Center,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.offset(x = indent).width(12.dp).height(1.5.dp).background(tint))
            Box(Modifier.offset(x = indent).width(12.dp).height(1.5.dp).background(tint.copy(alpha = 0.75f)))
            Box(Modifier.offset(x = indent).width(12.dp).height(1.5.dp).background(tint.copy(alpha = 0.55f)))
        }
    }
}

@Composable
internal fun NoteImageAlignTextButton(
    label: String,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    val emphasis = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    TextButton(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = "图片$label 对齐" },
    ) {
        Text(
            label,
            maxLines = 1,
            softWrap = false,
            color = if (chosen) emphasis else muted,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}