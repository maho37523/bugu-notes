package com.dspro.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.animation.AnimatedContent
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun MainShell(
    drawerState: DrawerState,
    selectionActive: Boolean,
    sidebar: @Composable () -> Unit,
    content: @Composable (openDrawer: () -> Unit) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Dsh.colors.sidebar,
                drawerShape = PaperTokens.NavigationDrawerShape,
                modifier = Modifier.fillMaxWidth(0.86f).widthIn(max = 320.dp),
            ) { sidebar() }
        },
        gesturesEnabled = drawerState.isOpen && !selectionActive,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.paperBackground),
    ) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))) {
            content {
                if (!selectionActive) {
                    keyboard?.hide()
                    focus.clearFocus()
                    scope.launch { drawerState.open() }
                }
            }
        }
    }
}

@Composable
internal fun SelectionTopBar(
    selection: BatchSelection,
    visibleNotes: Set<String>,
    visibleChats: Set<Long>,
    onCancel: () -> Unit,
    onToggleAll: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val buttonColors = ButtonDefaults.textButtonColors(contentColor = colors.paperAccentText)
    val hasVisible = visibleNotes.isNotEmpty() || visibleChats.isNotEmpty()
    Column(Modifier.fillMaxWidth().background(colors.paperBackground)) {
        Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = PaperTokens.ScreenPadding)) {
            TextButton(onClick = onCancel, colors = buttonColors, modifier = Modifier.align(Alignment.CenterStart)) {
                Text("取消")
            }
            Text("已选 ${selection.totalCount} 项", Modifier.align(Alignment.Center), maxLines = 1)
            TextButton(onClick = onToggleAll, enabled = hasVisible, colors = buttonColors,
                modifier = Modifier.align(Alignment.CenterEnd)) {
                Text(if (selection.allSelected(visibleNotes, visibleChats)) "取消全选" else "全选")
            }
        }
        PaperDivider()
    }
}

@Composable
internal fun MainTopBar(
    blackHole: Boolean,
    onModeChange: (Boolean) -> Unit,
    onOpenDrawer: () -> Unit,
    onSearch: () -> Unit,
    selection: BatchSelection,
    visibleNotes: Set<String>,
    visibleChats: Set<Long> = emptySet(),
    onCancel: () -> Unit,
    onToggleAll: () -> Unit,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberPaperMotionTokens()
    BoxWithConstraints(Modifier.fillMaxWidth().height(56.dp)
        .background(colors.paperBackground).padding(horizontal = PaperTokens.ScreenPadding)) {
        AnimatedContent(
            targetState = selection.active,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = { motion.crossfadeTransform() },
            label = "mainTopBar",
        ) { batchMode ->
            if (batchMode) {
                val buttonColors = ButtonDefaults.textButtonColors(contentColor = colors.paperAccentText)
                val hasVisible = visibleNotes.isNotEmpty() || visibleChats.isNotEmpty()
                Box(Modifier.fillMaxSize()) {
                    TextButton(onClick = onCancel, colors = buttonColors, modifier = Modifier.align(Alignment.CenterStart)) {
                        Text("取消")
                    }
                    Text("已选 ${selection.totalCount} 项", Modifier.align(Alignment.Center), maxLines = 1)
                    TextButton(onClick = onToggleAll, enabled = hasVisible, colors = buttonColors,
                        modifier = Modifier.align(Alignment.CenterEnd)) {
                        Text(if (selection.allSelected(visibleNotes, visibleChats)) "取消全选" else "全选")
                    }
                }
            } else {
                val innerWidthDp = (maxWidth - PaperTokens.ScreenPadding * 2).value
                val segmentWidth = PaperTokens.topBarSegmentWidthDp(innerWidthDp)
                Box(Modifier.fillMaxSize()) {
                    DshIconButton(Icons.Outlined.Menu, "打开侧边栏", onOpenDrawer,
                        modifier = Modifier.align(Alignment.CenterStart), size = 40.dp, iconSize = 22.dp,
                        tint = colors.paperSecondaryText, paperPress = true)
                    PaperSegmentedControl(
                        options = listOf("笔记", "黑洞"),
                        selectedIndex = if (blackHole) 1 else 0,
                        onSelected = { index -> onModeChange(index == 1) },
                        modifier = Modifier.align(Alignment.Center).width(segmentWidth.dp),
                        height = 36.dp,
                    )
                    Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                        DshIconButton(Icons.Outlined.Search, "搜索当前工作区", onSearch, size = 40.dp, iconSize = 22.dp,
                            tint = colors.paperSecondaryText, paperPress = true)
                        DshIconButton(Icons.Outlined.CheckBox, "多选", onSelect, size = 40.dp, iconSize = 22.dp,
                            tint = colors.paperSecondaryText, paperPress = true)
                    }
                }
            }
        }
    }
    PaperDivider()
}

@Composable
internal fun WorkspaceToolTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    action: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).background(colors.paperBackground).padding(horizontal = PaperTokens.ScreenPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DshIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "返回笔记主页", onBack, size = 48.dp,
                tint = colors.paperSecondaryText)
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            action()
        }
        PaperDivider()
    }
}

internal const val UNCATEGORIZED_WORKSPACE_LABEL = "未分类"
