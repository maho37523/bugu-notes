package com.dspro.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dspro.android.ui.settings.PlatformPassportEntry

enum class SettingsSectionOrder(val title: String) {
    APPEARANCE("外观与字体"),
    AI_CONNECTION("AI 模型与连接"),
    CREATION_AND_MEMORY("创作与记忆"),
    SESSIONS_AND_DATA("网页会话与数据备份"),
    ABOUT("关于"),
}

@Composable
fun PaperSettingsSectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
    )
}

@Composable
fun PaperSettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = PaperTokens.ShapeMd,
        color = scheme.surfaceContainerLow,
        border = cardBorder(scheme, selected = false),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
fun PaperSettingsGroupDivider() {
    val scheme = MaterialTheme.colorScheme
    HorizontalDivider(thickness = PaperTokens.Hairline, color = subtleBorderColor(scheme))
}

@Composable
fun PaperSettingsRow(
    title: String,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val pressSource = remember { MutableInteractionSource() }
    val rowModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 52.dp)
        .then(
            if (onClick != null) {
                Modifier
                    .paperPressable(interactionSource = pressSource)
                    .clickable(interactionSource = pressSource, indication = null, role = Role.Button, onClick = onClick)
            } else Modifier,
        )
        .padding(horizontal = PaperTokens.CardPadding, vertical = 10.dp)
    Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
        if (leadingIcon != null) {
            Icon(leadingIcon, null, Modifier.size(20.dp), tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null) {
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SettingsScreenBody(
    onCreationSettings: () -> Unit,
    onKnowledgeSettings: (() -> Unit)?,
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
    versionName: String,
    privacyDisclosure: String,
) {
    val c = Dsh.colors
    val sectionGap = PaperTokens.SectionGap
    Column(verticalArrangement = Arrangement.spacedBy(sectionGap)) {
        PaperSettingsSectionHeader(SettingsSectionOrder.APPEARANCE.title)
        SettingsAppearanceBlock(appearance, onThemeStyle, onDarkMode, onFontStyle)

        PaperSettingsSectionHeader(SettingsSectionOrder.AI_CONNECTION.title)
        PaperSettingsGroupCard {
            PaperSettingsRow(
                title = SettingsSectionOrder.AI_CONNECTION.title,
                subtitle = "能力槽位、API Key 与 ChatGPT 订阅",
                leadingIcon = Icons.Outlined.Key,
                onClick = onApi,
            )
        }

        PaperSettingsSectionHeader(SettingsSectionOrder.CREATION_AND_MEMORY.title)
        PaperSettingsGroupCard {
            PaperSettingsRow(
                title = "创作与列表",
                subtitle = "启动页面、保存位置、长按行为",
                leadingIcon = Icons.Outlined.Tune,
                onClick = onCreationSettings,
            )
            PaperSettingsGroupDivider()
            PaperSettingsRow(
                title = "在对话中使用记忆",
                subtitle = "全局记忆用于独立工作区，项目记忆用于所属项目",
                leadingIcon = Icons.Outlined.SmartToy,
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
                    )
                },
            )
            PaperSettingsGroupDivider()
            PaperSettingsRow(
                title = "全局记忆",
                subtitle = "用于独立工作区中的对话",
                leadingIcon = Icons.Outlined.AutoAwesome,
                onClick = onGlobalMemory,
            )
            if (inProject) {
                PaperSettingsGroupDivider()
                PaperSettingsRow(
                    title = "项目记忆",
                    subtitle = "仅用于当前项目",
                    leadingIcon = Icons.Outlined.AutoAwesome,
                    onClick = onMemory,
                )
                if (onKnowledgeSettings != null) {
                    PaperSettingsGroupDivider()
                    PaperSettingsRow(
                        title = "知识库",
                        subtitle = "关联目录与排除资料",
                        leadingIcon = Icons.Outlined.Folder,
                        onClick = onKnowledgeSettings,
                    )
                }
            }
        }

        PaperSettingsSectionHeader(SettingsSectionOrder.SESSIONS_AND_DATA.title)
        PaperSettingsGroupCard {
            PlatformPassportEntry()
            PaperSettingsGroupDivider()
            PaperSettingsRow(
                title = "导出完整备份",
                subtitle = "包含笔记、对话、记忆、附件与草稿",
                leadingIcon = Icons.Outlined.Archive,
                onClick = onBackupExport,
            )
            PaperSettingsGroupDivider()
            PaperSettingsRow(
                title = "导入备份",
                subtitle = "查看备份内容后，再确认替换当前数据",
                leadingIcon = Icons.Outlined.Description,
                onClick = onBackupImport,
            )
            PaperSettingsGroupDivider()
            PaperSettingsRow(
                title = "导入 Markdown 文件",
                subtitle = "保存到当前工作区和选中文件夹",
                leadingIcon = Icons.Outlined.Description,
                onClick = onMarkdownImport,
            )
        }

        PaperSettingsSectionHeader(SettingsSectionOrder.ABOUT.title)
        PaperSettingsGroupCard {
            PaperSettingsRow(
                title = "版本",
                subtitle = "$versionName · Android",
                leadingIcon = Icons.Outlined.Description,
                trailing = { Text("2026-11-05", style = MaterialTheme.typography.labelSmall, color = c.subtle) },
            )
            PaperSettingsGroupDivider()
            PaperSettingsRow(
                title = "隐私与数据",
                subtitle = privacyDisclosure,
                leadingIcon = Icons.Outlined.MoreHoriz,
                trailing = { Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = c.subtle) },
            )
        }

        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DshWordmark()
            Text("AI 笔记与对话", color = c.muted, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun SettingsAppearanceBlock(
    appearance: AppThemeConfig,
    onThemeStyle: (AppThemeStyle) -> Unit,
    onDarkMode: (AppDarkMode) -> Unit,
    onFontStyle: (AppFontStyle) -> Unit,
) {
    val dark = Dsh.dark
    val modes = AppDarkMode.entries
    val modeLabels = modes.map { it.label }
    val selectedModeIndex = modes.indexOf(appearance.darkMode).coerceAtLeast(0)
    PaperSegmentedControl(
        options = modeLabels,
        selectedIndex = selectedModeIndex,
        onSelected = { onDarkMode(modes[it]) },
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PaperTokens.CompactPadding)) {
        AppThemeStyle.entries.forEach { style ->
            val preview = style.palette(dark)
            val selected = appearance.style == style
            val pressSource = remember(style) { MutableInteractionSource() }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(PaperTokens.ShapeMd)
                    .paperPressable(interactionSource = pressSource)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onThemeStyle(style) }),
                color = preview.background,
                contentColor = preview.onSurface,
                shape = PaperTokens.ShapeMd,
                border = if (selected) {
                    BorderStroke(PaperTokens.FocusBorder, preview.primary)
                } else {
                    BorderStroke(PaperTokens.Hairline, preview.outlineVariant)
                },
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
    Spacer(Modifier.height(14.dp))
    Text("字体气质", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp))
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PaperTokens.CompactPadding)) {
        AppFontStyle.entries.forEach { style ->
            val selected = appearance.fontStyle == style
            val pressSource = remember(style) { MutableInteractionSource() }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(PaperTokens.ShapeMd)
                    .paperPressable(interactionSource = pressSource)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onFontStyle(style) }),
                color = scheme.surfaceContainer,
                shape = PaperTokens.ShapeMd,
                border = cardBorder(scheme, selected),
            ) {
                Column(
                    Modifier.heightIn(min = 94.dp).padding(horizontal = 6.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    Text(
                        "素笺 ·\n落笔生花",
                        fontFamily = style.titleFamily,
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )
                    Text(style.label, fontFamily = style.bodyFamily, style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center)
                }
            }
        }
    }
}