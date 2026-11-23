package com.dspro.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dspro.android.ui.settings.PlatformPassportEntry

@Composable
fun SimpleTopBar(
    title: String,
    onBack: (() -> Unit)?,
    onMenu: (() -> Unit)? = null,
    action: @Composable () -> Unit = {},
) {
    val c = Dsh.colors
    Column {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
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
                fontSize = 15.sp,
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
    asrModels: com.dspro.android.media.asr.AsrModelManager,
    asrStore: com.dspro.android.data.ApiConfigStore,
    cloudAsr: com.dspro.android.media.asr.CloudAsrEngine,
    showAsrModels: Boolean,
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
                state = rememberLazyListState(if (showAsrModels) 2 else 0),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp),
            ) {
                item {
                    PlatformPassportEntry()
                    Spacer(Modifier.height(18.dp))
                }
                item {
                    AppearanceSettings(appearance, onThemeStyle, onDarkMode, onFontStyle)
                    Spacer(Modifier.height(18.dp))
                }
                item(key = "offline-asr-models") {
                    AsrSettingsPanel(asrStore, cloudAsr, asrModels)
                    Spacer(Modifier.height(18.dp))
                }
                item {
                    TextButton(onClick = onCreationSettings) { Text("创作与列表：启动页面、保存位置、长按行为") }
                    Spacer(Modifier.height(18.dp))
                    SectionLabel("记忆")
                    SettingsGroup {
                        SettingsRow(
                            icon = Icons.Outlined.SmartToy,
                            title = "在对话中使用记忆",
                            subtitle = "全局记忆用于未分类，项目记忆用于所属项目",
                            trailing = {
                                Switch(
                                    checked = memory,
                                    onCheckedChange = { onToggleMemory() },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = c.onPrimary,
                                        checkedTrackColor = c.accent,
                                        uncheckedThumbColor = c.subtle,
                                        uncheckedTrackColor = c.chipBg,
                                        uncheckedBorderColor = c.hairlineStrong,
                                    ),
                                    modifier = Modifier.height(24.dp),
                                )
                            },
                        )
                        SettingsRow(
                            icon = Icons.Outlined.AutoAwesome,
                            title = "全局记忆",
                            subtitle = "用于未分类中的对话",
                            trailing = { Icon(Icons.Outlined.ChevronRight, null, Modifier.size(13.dp), tint = c.subtle) },
                            onClick = onGlobalMemory,
                        )

                    }
                    Spacer(Modifier.height(16.dp))
                    if (inProject) {
                        SectionLabel("当前项目")
                        SettingsGroup {
                        if (inProject) SettingsRow(
                            icon = Icons.Outlined.AutoAwesome,
                            title = "项目记忆",
                            subtitle = "仅用于当前项目",
                            onClick = onMemory,
                        )
                            if (onKnowledgeSettings != null) SettingsRow(Icons.Outlined.Folder, "知识库", "关联目录与排除资料", onClick = onKnowledgeSettings)
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    SectionLabel("AI 模型与连接")
                    SettingsGroup {
                        SettingsRow(
                            icon = Icons.Outlined.Key,
                            title = "AI 模型与连接",
                            subtitle = "能力槽位、API Key 与 ChatGPT 订阅",
                            trailing = { Icon(Icons.Outlined.ChevronRight, null, Modifier.size(13.dp), tint = c.subtle) },
                            onClick = onApi,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    SectionLabel("内容与备份")
                    SettingsGroup {
                        SettingsRow(Icons.Outlined.Archive, "导出完整备份", "包含笔记、对话、记忆、附件与草稿", onClick = onBackupExport)
                        SettingsRow(Icons.Outlined.Description, "导入备份", "查看备份内容后，再确认替换当前数据", onClick = onBackupImport)
                        SettingsRow(Icons.Outlined.Description, "导入 Markdown 文件", "保存到当前工作区和选中文件夹", onClick = onMarkdownImport)
                    }
                    Spacer(Modifier.height(16.dp))
                    SectionLabel("关于")
                    SettingsGroup {
                        SettingsRow(icon = Icons.Outlined.Description, title = "版本", subtitle = "$versionName · Android", trailing = {
                            Text("2026-11-05", color = c.subtle, fontSize = 9.5.sp)
                        })
                        SettingsRow(icon = Icons.Outlined.MoreHoriz, title = "隐私与数据", subtitle = privacyDisclosure, trailing = {
                            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(13.dp), tint = c.subtle)
                        })
                    }
                    Spacer(Modifier.height(24.dp))
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DshWordmark()
                        Text("AI 笔记与对话", color = c.muted, style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        color = Dsh.colors.subtle,
        fontSize = 9.sp,
        letterSpacing = 0.7.sp,
        modifier = Modifier.padding(start = 3.dp, bottom = 6.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceSettings(
    appearance: AppThemeConfig,
    onThemeStyle: (AppThemeStyle) -> Unit,
    onDarkMode: (AppDarkMode) -> Unit,
    onFontStyle: (AppFontStyle) -> Unit,
) {
    val dark = Dsh.dark
    val modes = AppDarkMode.entries
    SectionLabel("外观与主题")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        modes.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = appearance.darkMode == mode,
                onClick = { onDarkMode(mode) },
                shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                icon = {},
            ) {
                Text(mode.label, textAlign = TextAlign.Center)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppThemeStyle.entries.forEach { style ->
            val preview = style.palette(dark)
            val selected = appearance.style == style
            val shape = RoundedCornerShape(12.dp)
            Surface(
                modifier = Modifier.weight(1f).clip(shape).selectable(
                    selected = selected,
                    role = Role.RadioButton,
                    onClick = { onThemeStyle(style) },
                ),
                color = preview.background,
                contentColor = preview.onSurface,
                shape = shape,
                border = BorderStroke(
                    if (selected) 2.dp else 1.dp,
                    if (selected) preview.primary else preview.outlineVariant,
                ),
            ) {
                Column(
                    Modifier.heightIn(min = 76.dp).padding(horizontal = 4.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically),
                ) {
                    Box(Modifier.size(12.dp).background(preview.primary, CircleShape))
                    Text(style.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    SectionLabel("字体气质")
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppFontStyle.entries.forEach { style ->
            val selected = appearance.fontStyle == style
            Surface(
                modifier = Modifier.weight(1f).clip(shape).selectable(selected, role = Role.RadioButton) {
                    onFontStyle(style)
                },
                color = colors.surfaceContainer,
                shape = shape,
                border = BorderStroke(if (selected) 2.dp else 1.dp,
                    if (selected) colors.primary else colors.outlineVariant),
            ) {
                Column(
                    Modifier.heightIn(min = 94.dp).padding(horizontal = 6.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    Text("素笺 ·\n落笔生花", fontFamily = style.titleFamily, fontSize = 16.sp,
                        lineHeight = 22.sp, textAlign = TextAlign.Center)
                    Text(style.label, fontFamily = style.bodyFamily, style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    val c = Dsh.colors
    Surface(
        color = c.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, c.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    trailing: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null,
) {
    val c = Dsh.colors
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = c.muted)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp)
            if (subtitle != null) {
                Text(subtitle, color = c.subtle, fontSize = 9.5.sp, lineHeight = 14.sp)
            }
        }
        trailing()
    }
}
