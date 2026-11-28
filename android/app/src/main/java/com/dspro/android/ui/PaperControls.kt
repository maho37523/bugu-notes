package com.dspro.android.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dspro.android.data.Session
import com.dspro.android.data.notes.FolderEntity
import com.dspro.android.data.notes.LibraryNoteRow
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.distill.UnifiedNotePayload
import com.dspro.android.media.CapturedMedia
import com.dspro.android.ui.chaos.ChaosCardAction
import com.dspro.android.ui.chaos.ChaosFailureActionPlan
import com.dspro.android.ui.localThumbnail
import java.util.Locale

@Composable
internal fun PaperSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 36.dp,
) {
    require(options.size in 2..3) { "PaperSegmentedControl supports 2–3 options" }
    val scheme = MaterialTheme.colorScheme
    val motion = rememberPaperMotionTokens()
    val borderColor = subtleBorderColor(scheme)
    val trackBorder = BorderStroke(PaperTokens.Hairline, borderColor)
    val sliderShape = RoundedCornerShape(height / 2)
    val sliderFill = if (scheme.background.luminance() < 0.5f) scheme.surfaceContainerHigh else scheme.surface
    val animMs = motion.durationMs(PaperMotionPolicy.FAST_MS)
    BoxWithConstraints(
        modifier
            .height(height)
            .widthIn(min = 108.dp)
            .clip(PaperTokens.PillShape)
            .background(scheme.surfaceContainer)
            .border(trackBorder, PaperTokens.PillShape)
            .selectableGroup()
            .semantics { contentDescription = options.joinToString("，") },
    ) {
        val segmentWidth = maxWidth / options.size
        val slotWidthPx = with(LocalDensity.current) { segmentWidth.toPx() }
        val animatedIndex = remember { Animatable(selectedIndex.toFloat()) }
        LaunchedEffect(selectedIndex, animMs) {
            animatedIndex.animateTo(selectedIndex.toFloat(), tween(animMs, easing = PaperEaseOut))
        }
        Box(
            Modifier
                .graphicsLayer { translationX = animatedIndex.value * slotWidthPx }
                .width(segmentWidth)
                .fillMaxHeight()
                .padding(3.dp)
                .clip(sliderShape)
                .background(sliderFill)
                .border(BorderStroke(PaperTokens.Hairline, borderColor), sliderShape),
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val pressSource = remember(index) { MutableInteractionSource() }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .paperPressable(interactionSource = pressSource)
                        .clickable(
                            interactionSource = pressSource,
                            indication = ripple(bounded = true),
                            role = Role.Tab,
                            onClick = { if (!selected) onSelected(index) },
                        )
                        .semantics {
                            role = Role.Tab
                            this.selected = selected
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        maxLines = 1,
                        softWrap = false,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) scheme.onSurface else scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LibraryWorkspaceHeader(
    notebookLabel: String,
    onSelectNotebook: () -> Unit,
    filter: ContentFilter,
    onFilter: (ContentFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .padding(horizontal = PaperTokens.ScreenPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier
                    .weight(1f, fill = false)
                    .clip(PaperTokens.ShapeXs)
                    .clickable(onClick = onSelectNotebook)
                    .padding(end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    notebookLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.paperAccentText,
                )
                Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = scheme.paperAccentText)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ContentFilter.entries.forEach { item ->
                    val label = when (item) {
                        ContentFilter.All -> "全部"
                        ContentFilter.Notes -> "笔记"
                        ContentFilter.Chats -> "对话"
                    }
                    val selected = filter == item
                    val capsule = PaperTokens.PillShape
                    val pressSource = remember(item) { MutableInteractionSource() }
                    Box(
                        Modifier
                            .clip(capsule)
                            .then(
                                if (selected) {
                                    Modifier.background(scheme.secondaryContainer.copy(alpha = 0.55f))
                                } else {
                                    Modifier
                                },
                            )
                            .paperPressable(interactionSource = pressSource)
                            .clickable(interactionSource = pressSource, indication = ripple(bounded = true), role = Role.Tab, onClick = { onFilter(item) })
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            label,
                            maxLines = 1,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) scheme.paperAccentText else scheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        PaperSubtleDivider(Modifier.padding(horizontal = PaperTokens.ScreenPadding))
    }
}

@Composable
internal fun PaperSubtleDivider(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    HorizontalDivider(modifier, thickness = PaperTokens.Divider, color = subtleBorderColor(scheme))
}

@Composable
internal fun LibraryCreationFabRow(
    creationEnabled: Boolean,
    onNewChat: () -> Unit,
    onNewNote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val border = subtleBorderColor(scheme)
    Row(
        modifier.navigationBarsPadding().then(modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val inspirationSource = remember { MutableInteractionSource() }
        Row(
            Modifier
                .height(48.dp)
                .clip(PaperTokens.PillShape)
                .background(scheme.surfaceContainerHigh)
                .hairlineBorder(border, PaperTokens.PillShape)
                .paperPressable(enabled = creationEnabled, interactionSource = inspirationSource)
                .clickable(
                    enabled = creationEnabled,
                    interactionSource = inspirationSource,
                    indication = ripple(bounded = true),
                    role = Role.Button,
                    onClick = onNewChat,
                )
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp), tint = scheme.primary)
            Text("灵感", maxLines = 1, style = MaterialTheme.typography.labelLarge, color = scheme.primary)
        }
        val createSource = remember { MutableInteractionSource() }
        Button(
            onClick = onNewNote,
            enabled = creationEnabled,
            interactionSource = createSource,
            modifier = Modifier
                .height(48.dp)
                .paperPressable(enabled = creationEnabled, interactionSource = createSource),
            contentPadding = PaddingValues(horizontal = 18.dp),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp, pressedElevation = 1.dp),
        ) {
            Icon(Icons.Outlined.Add, null, Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("新建", maxLines = 1)
        }
    }
}

@Composable
internal fun ChaosFailureActionBar(
    plan: ChaosFailureActionPlan,
    overflowExtras: List<ChaosCardAction> = emptyList(),
    onAction: (ChaosCardAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val overflow = (plan.overflow + overflowExtras).distinct()
    var menuOpen by remember(plan, overflow) { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ChaosCompactAction(plan.primary.label, emphasized = true) { onAction(plan.primary) }
        plan.secondary?.let { secondary ->
            ChaosCompactAction(secondary.label, emphasized = false) { onAction(secondary) }
        }
        Spacer(Modifier.weight(1f))
        if (overflow.isNotEmpty()) {
            Box {
                DshIconButton(
                    Icons.Outlined.MoreHoriz,
                    "更多操作",
                    onClick = { menuOpen = true },
                    size = 28.dp,
                    iconSize = 18.dp,
                    tint = MaterialTheme.colorScheme.paperSecondaryText,
                    paperPress = true,
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    overflow.forEach { action ->
                        DropdownMenuItem(
                            text = { Text(action.label) },
                            onClick = {
                                menuOpen = false
                                onAction(action)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChaosCompactAction(
    label: String,
    emphasized: Boolean,
    click: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .heightIn(min = 28.dp)
            .clip(PaperTokens.PillShape)
            .background(if (emphasized) scheme.secondaryContainer else scheme.surfaceContainerHigh)
            .hairlineBorder(subtleBorderColor(scheme), PaperTokens.PillShape)
            .paperPressable(interactionSource = source)
            .clickable(interactionSource = source, indication = ripple(bounded = true), role = Role.Button, onClick = click)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            maxLines = 1,
            style = MaterialTheme.typography.labelMedium,
            color = if (emphasized) scheme.onSecondaryContainer else scheme.paperAccentText,
        )
    }
}

@Composable
fun PaperScopePill(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val pressSource = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .height(30.dp)
            .paperPressable(enabled = enabled, interactionSource = pressSource)
            .clickable(
                enabled = enabled,
                interactionSource = pressSource,
                indication = ripple(bounded = true),
                role = Role.Button,
                onClick = onClick,
            ),
        shape = PaperTokens.PillShape,
        color = scheme.surfaceContainerLow,
        border = cardBorder(scheme, selected = false),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = scheme.onSurfaceVariant)
        }
    }
}