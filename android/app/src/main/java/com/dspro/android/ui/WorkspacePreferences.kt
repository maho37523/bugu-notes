package com.dspro.android.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dspro.android.data.ConversationSettings
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.data.notes.NoteExcerptSource
import org.json.JSONObject
import java.security.MessageDigest
import com.dspro.android.data.notes.ProjectEntity
import kotlinx.coroutines.flow.first

internal enum class StartupPage(val label: String) { Library("目录"), Editor("编辑"), Chat("对话") }

internal data class CreationPreferences(
    val startupPage: StartupPage = StartupPage.Library,
    val projectId: String? = null,
    val folderId: String? = null,
    val previewOnLongPress: Boolean = false,
)

internal class WorkspacePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("ds_creation", Context.MODE_PRIVATE)
    private fun recentNoteKey(projectId: String?) = "recent_note:${projectId?.let { "project:$it" } ?: "global"}"
    fun recentNote(projectId: String?): String? = prefs.getString(recentNoteKey(projectId), null)
    fun rememberNote(projectId: String?, noteId: String) {
        prefs.edit().putString(recentNoteKey(projectId), noteId).apply()
    }
    fun clearRecentNotes() {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("recent_note:") }.forEach(edit::remove)
        edit.apply()
    }

    fun draftTitle(projectId: String?): String {
        val key = "draft_time:${projectId ?: "global"}"
        prefs.getString(key, null)?.let { return it }
        val title = com.dspro.android.data.notes.conversationTimeTitle()
        check(prefs.edit().putString(key, title).commit()) { "无法保存草稿创建时间，请重试" }
        return title
    }
    fun clearAllDraftTimes() {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("draft_time:") }.forEach(edit::remove)
        edit.apply()
    }
    fun clearDraftTime(projectId: String?) { prefs.edit().remove("draft_time:${projectId ?: "global"}").apply() }
    private fun temporarySettingsKey(projectId: String?) = "draft_settings:${projectId?.let { "project:$it" } ?: "global"}"
    fun temporarySettings(projectId: String?): ConversationSettings = runCatching {
        ConversationSettings.decode(prefs.getString(temporarySettingsKey(projectId), null))
    }.getOrDefault(ConversationSettings())
    fun saveTemporarySettings(projectId: String?, settings: ConversationSettings): Boolean =
        prefs.edit().putString(temporarySettingsKey(projectId), settings.encode()).commit()
    fun clearTemporarySettings(projectId: String?) { prefs.edit().remove(temporarySettingsKey(projectId)).apply() }
    fun clearAllTemporarySettings() {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("draft_settings:") }.forEach(edit::remove)
        edit.apply()
    }
    private fun quoteSignature(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }
    fun rememberExcerpt(id: Long, quote: String, source: NoteExcerptSource) {
        if (id == 0L) return
        val value = JSONObject().put("signature", quoteSignature(quote)).put("noteId", source.noteId).put("title", source.title)
        prefs.edit().putString("excerpt:$id", value.toString()).apply()
    }
    fun excerpt(id: Long, quote: String?): NoteExcerptSource? = runCatching {
        val value = JSONObject(prefs.getString("excerpt:$id", null) ?: return null)
        if (quote == null || value.getString("signature") != quoteSignature(quote)) null
        else NoteExcerptSource(value.getString("noteId"), value.getString("title"))
    }.getOrNull()
    fun forgetExcerpt(id: Long) { prefs.edit().remove("excerpt:$id").apply() }
    fun forgetAllExcerpts() {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("excerpt:") }.forEach(edit::remove)
        edit.apply()
    }
    fun memoryEnabled() = prefs.getBoolean("memory_enabled", true)
    fun setMemoryEnabled(enabled: Boolean) { prefs.edit().putBoolean("memory_enabled", enabled).apply() }
    fun load(): CreationPreferences {
        val savedPage = prefs.getString("startup_page", null)
        val page = StartupPage.entries.firstOrNull { it.name == savedPage }
            ?: if (prefs.getBoolean("start_chat", false)) StartupPage.Chat else StartupPage.Library
        return CreationPreferences(page, prefs.getString("project", null),
            prefs.getString("folder", null), prefs.getBoolean("preview", false))
    }
    fun save(value: CreationPreferences) {
        prefs.edit().putString("startup_page", value.startupPage.name).putString("project", value.projectId)
            .putString("folder", value.folderId).putBoolean("preview", value.previewOnLongPress).apply()
    }
}

@Composable
internal fun CreationSettingsDialog(
    initial: CreationPreferences, projects: List<ProjectEntity>, repository: NotesRepository,
    onSave: (CreationPreferences) -> Unit, onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    val folders by remember(value.projectId) { repository.observeFolders(value.projectId) }.collectAsState(initial = emptyList())
    fun active(id: String): Boolean {
        var row = folders.firstOrNull { it.id == id }
        val seen = mutableSetOf<String>()
        while (row != null) {
            if (!seen.add(row.id) || row.archivedAt != null) return false
            row = row.parentId?.let { parent -> folders.firstOrNull { it.id == parent } }
        }
        return true
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("创作与列表") }, text = {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            Text("启动默认页面")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StartupPage.entries.forEach { page ->
                    FilterChip(value.startupPage == page, { value = value.copy(startupPage = page) }, label = { Text(page.label) })
                }
            }
            Text("长按内容")
            Row { FilterChip(!value.previewOnLongPress, { value = value.copy(previewOnLongPress = false) }, label = { Text("操作菜单") })
                Spacer(Modifier.width(8.dp)); FilterChip(value.previewOnLongPress, { value = value.copy(previewOnLongPress = true) }, label = { Text("内容预览") }) }
            Text("主界面新建内容的默认保存位置")
            Text("目录内新建使用当前位置。主界面的默认位置失效时，新建前会请你确认根目录或取消。", style = MaterialTheme.typography.bodySmall)
            FilterChip(value.projectId == null, { value = value.copy(projectId = null, folderId = null) }, label = { Text("未分类项目") })
            projects.filter { it.archivedAt == null }.forEach { project ->
                FilterChip(value.projectId == project.id, { value = value.copy(projectId = project.id, folderId = null) }, label = { Text(project.name) })
            }
            HorizontalDivider()
            FilterChip(value.folderId == null, { value = value.copy(folderId = null) }, label = { Text("根目录") })
            folders.filter { active(it.id) }.forEach { folder ->
                val path = generateSequence(folder) { row -> folders.firstOrNull { it.id == row.parentId } }.toList().asReversed().joinToString(" / ") { it.name }
                FilterChip(value.folderId == folder.id, { value = value.copy(folderId = folder.id) }, label = { Text(path) })
            }
        }
    }, confirmButton = { TextButton(onClick = { onSave(value) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
