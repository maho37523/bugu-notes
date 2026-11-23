package com.dspro.android.ui.notes

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dspro.android.background.AppNotifications
import com.dspro.android.background.NoteReminderScheduler
import com.dspro.android.data.notes.NoteReminderEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val nextFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoteRemindersDialog(noteId: String, scheduler: NoteReminderScheduler, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val rules by scheduler.rules.collectAsStateWithLifecycle(initialValue = emptyList())
    val scheduled by scheduler.scheduled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var exact by remember { mutableStateOf(scheduler.canSchedule()) }
    var notifications by remember { mutableStateOf(AppNotifications.enabled(context, AppNotifications.REMINDERS)) }
    var edit by remember { mutableStateOf<NoteReminderEntity?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "提醒操作失败，请重试" }
            finally { busy = false }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        exact = scheduler.canSchedule()
        notifications = AppNotifications.enabled(context, AppNotifications.REMINDERS)
        scope.launch { runCatching { scheduler.reconcile(force = true) } }
    }
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifications = AppNotifications.enabled(context, AppNotifications.REMINDERS)
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("笔记闹钟") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!exact) {
                    Text("精确提醒权限未开启，闹钟未排期。")
                    if (Build.VERSION.SDK_INT >= 31) TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) }
                            .onFailure { error = "无法打开精确提醒权限设置" }
                    }) { Text("开启精确提醒权限") }
                }
                if (!notifications) {
                    Text("通知或笔记闹钟渠道已关闭，提醒无法送达。")
                    TextButton(onClick = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else runCatching {
                            context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                .putExtra(Settings.EXTRA_CHANNEL_ID, AppNotifications.REMINDERS))
                        }.onFailure { error = "无法打开通知设置" }
                    }) { Text("管理提醒通知") }
                }
                if (edit == null) {
                    val noteRules = rules.filter { it.noteId == noteId }
                    if (noteRules.isEmpty()) Text("还没有提醒")
                    noteRules.forEach { rule ->
                        key(rule.id) {
                            HorizontalDivider()
                            Text(rule.text)
                            val time = LocalTime.of(rule.minuteOfDay / 60, rule.minuteOfDay % 60).format(timeFormat)
                            val days = weekdays.filterIndexed { index, _ -> rule.weekdays and (1 shl index) != 0 }
                            Text("$time  ${rule.date ?: "每周 " + days.joinToString("、")}")
                            val at = scheduled[rule.id]
                            Text(when {
                                !rule.enabled -> "已停用"
                                at == null -> "未排期"
                                else -> "下次 ${Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(nextFormat)}"
                            }, style = MaterialTheme.typography.bodySmall)
                            Row {
                                TextButton(enabled = !busy, onClick = { edit = rule; error = null }) { Text("修改") }
                                TextButton(enabled = !busy, onClick = { run { scheduler.save(rule.copy(enabled = !rule.enabled)) } }) {
                                    Text(if (rule.enabled) "停用" else "启用")
                                }
                                TextButton(enabled = !busy, onClick = { run { scheduler.delete(rule) } }) { Text("删除") }
                            }
                        }
                    }
                } else {
                    val rule = edit ?: return@Column
                    OutlinedTextField(rule.text, { edit = rule.copy(text = it.take(240)) }, label = { Text("提醒内容") }, minLines = 2)
                    Row {
                        FilterChip(rule.date != null, { edit = rule.copy(date = LocalDate.now().toString(), weekdays = 0) }, label = { Text("单次") })
                        Spacer(Modifier.width(8.dp))
                        FilterChip(rule.date == null, { edit = rule.copy(date = null, weekdays = if (rule.weekdays == 0) 1 else rule.weekdays) }, label = { Text("每周重复") })
                    }
                    TextButton(onClick = {
                        TimePickerDialog(context, { _, hour, minute -> edit = edit?.copy(minuteOfDay = hour * 60 + minute) },
                            rule.minuteOfDay / 60, rule.minuteOfDay % 60, true).show()
                    }) { Text("时间 ${LocalTime.of(rule.minuteOfDay / 60, rule.minuteOfDay % 60).format(timeFormat)}") }
                    if (rule.date != null) TextButton(onClick = {
                        val date = LocalDate.parse(rule.date)
                        DatePickerDialog(context, { _, year, month, day ->
                            edit = edit?.copy(date = LocalDate.of(year, month + 1, day).toString())
                        }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                    }) { Text("日期 ${rule.date}") }
                    else FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        weekdays.forEachIndexed { index, label ->
                            val bit = 1 shl index
                            FilterChip(rule.weekdays and bit != 0, {
                                val days = rule.weekdays xor bit
                                if (days != 0) edit = rule.copy(weekdays = days)
                            }, label = { Text("周$label") })
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            val rule = edit
            if (rule == null) TextButton(enabled = !busy, onClick = {
                val tomorrow = LocalDate.now().plusDays(1)
                edit = NoteReminderEntity(UUID.randomUUID().toString(), noteId, true, 8 * 60 + 30, 0, tomorrow.toString(), "", "")
            }) { Text("新增提醒") }
            else TextButton(enabled = !busy && rule.text.isNotBlank(), onClick = {
                run { scheduler.save(rule.copy(text = rule.text.trim())); edit = null }
            }) { Text("保存提醒") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = {
            if (edit != null) { edit = null; error = null } else onDismiss()
        }) { Text(if (edit == null) "关闭" else "取消") } },
    )
}
