package com.dspro.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun SimpleTopBar(
    title: String,
    onBack: (() -> Unit)?,
    onMenu: (() -> Unit)? = null,
    action: @Composable () -> Unit = {},
) {
    Column {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = PaperTokens.ScreenPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onMenu != null) {
                DshIconButton(Icons.Outlined.Menu, "菜单", onMenu, size = 32.dp, iconSize = 20.dp)
            } else if (onBack != null) {
                DshIconButton(Icons.Outlined.ChevronLeft, "返回", onBack, size = 32.dp, iconSize = 19.dp)
            }
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            action()
        }
        DshHairline()
    }
}

@Composable
internal fun SettingsScreen(
    onCreationSettings: () -> Unit,
    onKnowledgeSettings: (() -> Unit)? = null,
    appearance: AppThemeConfig,
    onThemeStyle: (AppThemeStyle) -> Unit,
    onDarkMode: (AppDarkMode) -> Unit,
    onFontStyle: (AppFontStyle) -> Unit,
    memory: Boolean,
    onToggleMemory: () -> Unit,
    onMemory: () -> Unit,
    onGlobalMemory: () -> Unit,
    inProject: Boolean,
    onApi: () -> Unit,
    onBackupExport: () -> Unit,
    onBackupImport: () -> Unit,
    onMarkdownImport: () -> Unit,
    onArchived: () -> Unit,
    onTrash: () -> Unit,
    versionName: String,
    privacyDisclosure: String,
    onBack: () -> Unit,
    onMenu: (() -> Unit)?,
) {
    val c = Dsh.colors
    Column(Modifier.fillMaxSize().background(c.main)) {
        SimpleTopBar("设置", onBack = onBack, onMenu = onMenu)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 780.dp).fillMaxWidth(),
                state = rememberLazyListState(),
                contentPadding = PaddingValues(PaperTokens.ScreenPadding),
            ) {
                item {
                    SettingsScreenBody(
                        onCreationSettings = onCreationSettings,
                        onKnowledgeSettings = onKnowledgeSettings,
                        appearance = appearance,
                        onThemeStyle = onThemeStyle,
                        onDarkMode = onDarkMode,
                        onFontStyle = onFontStyle,
                        memory = memory,
                        onToggleMemory = onToggleMemory,
                        onMemory = onMemory,
                        onGlobalMemory = onGlobalMemory,
                        inProject = inProject,
                        onApi = onApi,
                        onBackupExport = onBackupExport,
                        onBackupImport = onBackupImport,
                        onMarkdownImport = onMarkdownImport,
                        versionName = versionName,
                        privacyDisclosure = privacyDisclosure,
                    )
                }
            }
        }
    }
}