package com.dspro.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoveToInbox
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

internal data class BatchSelection(
    val active: Boolean = false,
    val noteIds: Set<String> = emptySet(),
    val chatIds: Set<Long> = emptySet(),
) {
    val ids: Set<String> get() = noteIds
    val totalCount: Int get() = noteIds.size + chatIds.size
    val isEmpty: Boolean get() = totalCount == 0

    fun enter(noteId: String? = null, chatId: Long? = null) =
        BatchSelection(true, setOfNotNull(noteId), setOfNotNull(chatId))

    fun exit() = BatchSelection()

    fun toggleNote(id: String) =
        if (active) copy(noteIds = if (id in noteIds) noteIds - id else noteIds + id) else this

    fun toggleChat(id: Long) =
        if (active) copy(chatIds = if (id in chatIds) chatIds - id else chatIds + id) else this

    fun toggle(id: String) = toggleNote(id)

    fun allSelected(visibleNotes: Set<String>, visibleChats: Set<Long> = emptySet()): Boolean =
        active && (visibleNotes.isNotEmpty() || visibleChats.isNotEmpty()) &&
            noteIds.containsAll(visibleNotes) && chatIds.containsAll(visibleChats)

    fun toggleAll(visibleNotes: Set<String>, visibleChats: Set<Long> = emptySet()): BatchSelection {
        if (!active) return this
        return if (allSelected(visibleNotes, visibleChats)) {
            copy(noteIds = emptySet(), chatIds = emptySet())
        } else {
            copy(noteIds = visibleNotes, chatIds = visibleChats)
        }
    }

    fun retainVisible(visibleNotes: Set<String>, visibleChats: Set<Long> = emptySet()) =
        copy(noteIds = noteIds intersect visibleNotes, chatIds = chatIds intersect visibleChats)
}

@Composable
internal fun PaperDivider(modifier: Modifier = Modifier) = HorizontalDivider(
    modifier, thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant,
)

@Composable
internal fun SelectionBadge(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberPaperMotionTokens()
    val surfaceColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.paperBackground,
        animationSpec = motion.colorSpec(PaperMotionPolicy.MICRO_MS),
        label = "selectionBadgeFill",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.outline,
        animationSpec = motion.colorSpec(PaperMotionPolicy.MICRO_MS),
        label = "selectionBadgeBorder",
    )
    val microTween = motion.floatSpec(PaperMotionPolicy.MICRO_MS)
    val checkEnter = fadeIn(microTween) + scaleIn(microTween, initialScale = 0.92f)
    val checkExit = fadeOut(microTween) + scaleOut(microTween, targetScale = 0.92f)
    Surface(
        modifier.size(22.dp), shape = CircleShape,
        color = surfaceColor,
        contentColor = colors.onPrimary,
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
    ) {
        Box(contentAlignment = Alignment.Center) {
            AnimatedVisibility(selected, enter = checkEnter, exit = checkExit) {
                Icon(Icons.Outlined.Check, "已选中", Modifier.size(16.dp))
            }
        }
    }
}

@Composable
internal fun BatchArchiveActions(
    enabled: Boolean,
    onUnarchive: () -> Unit,
    onTrash: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.paperBackground)) {
        PaperDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BatchAction("取消归档", Icons.Outlined.Restore, enabled, colors.paperAccentText, onUnarchive)
            BatchAction("移入回收站", Icons.Outlined.DeleteOutline, enabled, colors.error, onTrash)
        }
    }
}

@Composable
internal fun BatchActions(
    enabled: Boolean,
    onMove: () -> Unit,
    onTrash: () -> Unit,
    onReorganize: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.paperBackground)) {
        PaperDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            BatchAction(if (onReorganize == null) "移动分组" else "移入笔记",
                if (onReorganize == null) Icons.Outlined.FolderOpen else Icons.Outlined.MoveToInbox,
                enabled, colors.paperAccentText, onMove)
            onReorganize?.let { BatchAction("重新整理", Icons.Outlined.AutoAwesome, enabled, colors.paperAccentText, it) }
            BatchAction("移入回收站", Icons.Outlined.DeleteOutline, enabled, colors.error, onTrash)
        }
    }
}

@Composable
private fun RowScope.BatchAction(
    label: String, icon: ImageVector, enabled: Boolean, color: Color, onClick: () -> Unit,
) {
    val pressSource = remember { MutableInteractionSource() }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = pressSource,
        modifier = Modifier.weight(1f).paperPressable(
            enabled = enabled,
            interactionSource = pressSource,
            hapticOnRelease = enabled && label == "移入回收站",
        ),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = color,
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

internal val ColorScheme.paperBackground: Color get() = background
