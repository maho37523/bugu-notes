package com.dspro.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

enum class WorkspaceSidebarItem { Archive, Trash, Settings }

/** Navigation for the unified workspace; callers keep the selected type filter across sections. */
@Composable
fun WorkspaceSidebar(
    selected: WorkspaceSidebarItem?,
    visibleItems: Set<WorkspaceSidebarItem> = WorkspaceSidebarItem.entries.toSet(),
    dark: Boolean,
    onSelect: (WorkspaceSidebarItem) -> Unit,
    onToggleDark: () -> Unit,
    trashCount: Int = 0,
    modifier: Modifier = Modifier,
) {
    val c = Dsh.colors
    Column(modifier.fillMaxHeight().background(c.sidebar).padding(horizontal = PaperTokens.ScreenPadding)) {
        Spacer(Modifier.height(20.dp))
        DshWordmark(Modifier.padding(start = 6.dp))
        Spacer(Modifier.height(20.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            listOf(
                WorkspaceSidebarItem.Archive to (Icons.Outlined.Archive to "归档"),
                WorkspaceSidebarItem.Trash to (Icons.Outlined.DeleteOutline to "回收站  $trashCount"),
            ).filter { it.first in visibleItems }.forEach { (entry, pair) ->
                val (icon, label) = pair
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 2.dp).clip(PaperTokens.ShapeSm)
                    .background(if (selected == entry) c.navActive else androidx.compose.ui.graphics.Color.Transparent)
                    .selectable(selected = selected == entry, onClick = { onSelect(entry) })
                    .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(icon, null, Modifier.size(18.dp), tint = if (selected == entry) c.navActiveText else c.muted)
                    Text(label, color = if (selected == entry) c.navActiveText else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Spacer(Modifier.height(6.dp)); DshHairline()
        if (WorkspaceSidebarItem.Settings in visibleItems) Row(
            Modifier.fillMaxWidth().clip(PaperTokens.ShapeSm).clickable { onSelect(WorkspaceSidebarItem.Settings) }.padding(horizontal = PaperTokens.CompactPadding, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Settings, null, Modifier.size(17.dp), tint = c.subtle)
            Text("全局设置", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(start = 9.dp))
            IconButton(onClick = onToggleDark) {
                Icon(if (dark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode, "切换主题", Modifier.size(17.dp), tint = c.subtle)
            }
        }
    }
}