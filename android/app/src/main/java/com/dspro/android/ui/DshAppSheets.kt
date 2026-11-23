package com.dspro.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dspro.android.data.ChatMessage
import com.dspro.android.data.Source

@Composable
internal fun AttachSheet(
    onNotes: () -> Unit,
    onReviewSources: () -> Unit,
    onConversationSettings: () -> Unit,
    onCancelImport: (() -> Unit)?,
    onImage: () -> Unit,
    onFile: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
        Text("资料与附件", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.titleMedium)
        ListItem(
            headlineContent = { Text("引用笔记") },
            leadingContent = { Icon(Icons.Outlined.AlternateEmail, null) },
            modifier = Modifier.clickable(onClick = onNotes),
        )
        ListItem(
            headlineContent = { Text("相册图片") },
            leadingContent = { Icon(Icons.Outlined.Image, null) },
            modifier = Modifier.clickable(onClick = onImage),
        )
        ListItem(
            headlineContent = { Text("本地附件") },
            supportingContent = { Text("PDF、文本或 Markdown") },
            leadingContent = { Icon(Icons.Outlined.PictureAsPdf, null) },
            modifier = Modifier.clickable(onClick = onFile),
        )
        HorizontalDivider(color = Dsh.colors.hairline)
        ListItem(
            headlineContent = { Text("本次使用资料") },
            modifier = Modifier.clickable(onClick = onReviewSources),
        )
        ListItem(
            headlineContent = { Text("对话设置") },
            modifier = Modifier.clickable(onClick = onConversationSettings),
        )
        if (onCancelImport != null) {
            TextButton(onClick = onCancelImport) { Text("取消正在处理的附件") }
        }
    }
}

@Composable
internal fun SourcesSheet(message: ChatMessage?, onOpen: (Source) -> Unit) {
    val c = Dsh.colors
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
        Text("来源 · ${message?.sources?.size ?: 0}", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(3.dp))
        Text("来自 DeepSeek Search API 的实际网页结果", color = c.muted, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
        message?.sources?.forEach { source ->
            SourceRow(source) { onOpen(source) }
        }
    }
}

@Composable
internal fun MoreSheet(
    onRename: () -> Unit,
    onCopyAll: () -> Unit,
    onArchive: () -> Unit,
    onArchiveAll: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = Dsh.colors
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
        Text("更多", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        MoreRow(Icons.Outlined.ContentCopy, "复制整段对话", onCopyAll)
        MoreRow(Icons.Outlined.Description, "重命名对话", onRename)
        MoreRow(Icons.Outlined.Archive, "归档对话", onArchive)
        MoreRow(Icons.Outlined.Folder, "移动对话", onMove)
        MoreRow(Icons.Outlined.Archive, "归档当前范围全部对话", onArchiveAll)
        MoreRow(Icons.Outlined.DeleteOutline, "移入回收站", onDelete, danger = true)
    }
}

@Composable
internal fun MoreRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    val c = Dsh.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = if (danger) MaterialTheme.colorScheme.error else c.muted)
        Spacer(Modifier.width(10.dp))
        Text(title, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp)
    }
}


