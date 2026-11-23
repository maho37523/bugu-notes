package com.dspro.android.background

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.dspro.android.DsApplication
import com.dspro.android.data.notes.NoteReminderEntity
import com.dspro.android.data.notes.NotesRepository
import com.dspro.android.data.notes.nextReminder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal class NoteReminderScheduler(private val context: Context, private val notes: NotesRepository) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val prefs = context.getSharedPreferences("ds_reminder_schedule", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow<Map<String, Long>>(emptyMap())
    val scheduled = current.asStateFlow()
    val rules = notes.reminders
    private var watching = false

    fun start() {
        if (watching) return
        watching = true
        AppNotifications.prepare(context)
        scope.launch { runCatching { reconcile(force = true) } }
        scope.launch {
            combine(notes.reminders, notes.folders, notes.workspaceProjects) { _, _, _ -> Unit }
                .collect { runCatching { reconcile() } }
        }
    }

    fun canSchedule(): Boolean = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    suspend fun save(rule: NoteReminderEntity) = mutex.withLock {
        val updated = rule.copy(revision = java.util.UUID.randomUUID().toString())
        if (updated.enabled && updated.date != null) {
            require(nextReminder(updated, Instant.now(), ZoneId.systemDefault()) != null) { "请选择未来可用的当地时间" }
        }
        notes.saveReminder(updated)
        cancel(updated.id)
        prefs.edit().remove(lastKey(updated.id)).apply()
        syncLocked()
    }

    suspend fun delete(rule: NoteReminderEntity) = mutex.withLock {
        notes.deleteReminder(rule.id, rule.noteId)
        cancel(rule.id)
        prefs.edit().remove(lastKey(rule.id)).apply()
        syncLocked()
    }

    suspend fun reconcile(force: Boolean = false) = mutex.withLock { syncLocked(force) }

    suspend fun <T> replaceData(action: suspend () -> T): T = mutex.withLock {
        knownSchedules().forEach { cancel(it) }
        try {
            val result = action()
            prefs.edit().clear().apply()
            result
        } finally { withContext(NonCancellable) { runCatching { syncLocked(force = true) } } }
    }

    private fun scheduleKey(id: String) = "scheduled:$id"
    private fun lastKey(id: String) = "last:$id"

    private fun knownSchedules(): List<String> = prefs.all.keys.filter { it.startsWith("scheduled:") }.map { it.removePrefix("scheduled:") }

    private fun pending(id: String, token: String, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 0,
            Intent(context, NoteReminderReceiver::class.java).setAction(NoteReminderReceiver.FIRE)
                .setData(Uri.Builder().scheme("bugu").authority("alarm").appendPath(id).appendPath(token).build()),
            PendingIntent.FLAG_IMMUTABLE or flags)

    private fun cancel(id: String) {
        prefs.getString(scheduleKey(id), null)?.let { token ->
            pending(id, token, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
        }
        prefs.edit().remove(scheduleKey(id)).apply()
    }

    private fun lastDate(rule: NoteReminderEntity): LocalDate? =
        prefs.getString(lastKey(rule.id), null)?.takeIf { it.substringBefore('|') == rule.revision }
            ?.substringAfter('|')?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private suspend fun syncLocked(force: Boolean = false) {
        val live = notes.reminderRules()
        val liveIds = live.map { it.id }.toSet()
        knownSchedules().filterNot { it in liveIds }.forEach { cancel(it) }
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val next = linkedMapOf<String, Long>()
        for (rule in live) {
            val active = rule.enabled && notes.reminderNoteActive(rule.noteId)
            if (rule.enabled && !active) notes.disableReminderOccurrence(rule.id, rule.revision)
            val at = if (active && canSchedule()) nextReminder(rule, now, zone, lastDate(rule))?.toInstant()?.toEpochMilli() else null
            if (at == null) {
                cancel(rule.id)
                continue
            }
            val old = prefs.getString(scheduleKey(rule.id), null)
            val same = old != null && old.substringBefore('|') == rule.revision && old.substringAfterLast('|').toLongOrNull() == at
            if (!same || force || old?.let { pending(rule.id, it, PendingIntent.FLAG_NO_CREATE) } == null) {
                cancel(rule.id)
                val token = "${rule.revision}|${java.util.UUID.randomUUID()}|$at"
                val registered = runCatching {
                    val intent = checkNotNull(pending(rule.id, token, PendingIntent.FLAG_UPDATE_CURRENT))
                    if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) error("精确提醒权限不可用")
                    @Suppress("MissingPermission")
                    alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
                    prefs.edit().putString(scheduleKey(rule.id), token).commit()
                }.getOrDefault(false)
                if (!registered) continue
            }
            next[rule.id] = at
        }
        current.value = next
    }

    suspend fun fire(id: String, token: String) = mutex.withLock {
        AppNotifications.prepare(context)
        if (prefs.getString(scheduleKey(id), null) != token) return@withLock
        val at = token.substringAfterLast('|').toLongOrNull() ?: return@withLock
        val now = Instant.now()
        if (now.toEpochMilli() < at) return@withLock
        val rule = notes.reminder(id)
        val zone = ZoneId.systemDefault()
        val local = Instant.ofEpochMilli(at).atZone(zone)
        val day = local.toLocalDate()
        cancel(id)
        if (rule != null && rule.enabled && rule.revision == token.substringBefore('|') && notes.reminderNoteActive(rule.noteId) &&
            local.hour * 60 + local.minute == rule.minuteOfDay && day == now.atZone(zone).toLocalDate() &&
            lastDate(rule) != day &&
            (rule.date == day.toString() || rule.date == null && (rule.weekdays and (1 shl (day.dayOfWeek.value - 1))) != 0)) {
            val consumed = prefs.edit().putString(lastKey(rule.id), "${rule.revision}|$day").commit()
            if (consumed) {
                if (rule.date != null) notes.disableReminderOccurrence(rule.id, rule.revision)
                val notification = AppNotifications.builder(context, AppNotifications.REMINDERS)
                    .setContentTitle(context.getString(com.dspro.android.R.string.notification_reminders)).setContentText(rule.text).setAutoCancel(true)
                    .setContentIntent(AppNotifications.open(context, "note", rule.noteId)).build()
                AppNotifications.post(context, AppNotifications.REMINDERS, "reminder:$id", notification)
            }
        }
        syncLocked()
    }
}

class NoteReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        val scheduler = (context.applicationContext as DsApplication).container.noteReminders
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                if (intent.action == FIRE) {
                    val parts = intent.data?.pathSegments.orEmpty()
                    if (parts.size == 2) scheduler.fire(parts[0], parts[1])
                } else if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                        Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)) {
                    scheduler.reconcile(force = true)
                }
            } catch (_: Exception) {
                // The next startup or system reconciliation can retry a failed schedule.
            } finally { result.finish() }
        }
    }

    companion object { internal const val FIRE = "com.dspro.android.NOTE_REMINDER" }
}
