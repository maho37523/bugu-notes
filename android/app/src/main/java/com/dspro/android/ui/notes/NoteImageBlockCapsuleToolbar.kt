package com.dspro.android.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.AttachmentAlignment

@Composable
internal fun NoteImageBlockCapsuleToolbar(
    activeAlignment: AttachmentAlignment,
    onAlign: (AttachmentAlignment) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier
            .shadow(4.dp, RoundedCornerShape(999.dp))
            .height(38.dp),
        shape = RoundedCornerShape(999.dp),
        color = colors.surfaceContainerHigh.copy(alpha = 0.96f),
        border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.outline.copy(alpha = 0.25f)),
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            AlignmentIconButton(AttachmentAlignment.LEFT, activeAlignment, onAlign)
            AlignmentIconButton(AttachmentAlignment.CENTER, activeAlignment, onAlign)
            AlignmentIconButton(AttachmentAlignment.RIGHT, activeAlignment, onAlign)
            Box(
                Modifier
                    .padding(horizontal = 2.dp)
                    .width(1.dp)
                    .height(16.dp)
                    .background(colors.outline.copy(alpha = 0.22f)),
            )
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = "删除图片",
                    tint = colors.error.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun AlignmentIconButton(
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