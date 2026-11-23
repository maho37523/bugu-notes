package com.dspro.android.data.notes

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

internal fun validateReminder(rule: NoteReminderEntity) {
    require(rule.text.isNotBlank() && rule.text.length <= 240) { "请输入 1–240 字的提醒内容" }
    require(rule.minuteOfDay in 0..1439 && rule.weekdays in 0..127)
    require((rule.weekdays == 0) == (rule.date != null)) { "请选择单次日期或至少一天重复星期" }
    rule.date?.let(LocalDate::parse)
}

internal fun nextReminder(rule: NoteReminderEntity, now: Instant, zone: ZoneId, lastDate: LocalDate? = null): ZonedDateTime? {
    if (!rule.enabled) return null
    val time = LocalTime.of(rule.minuteOfDay / 60, rule.minuteOfDay % 60)
    val today = now.atZone(zone).toLocalDate()
    val days = rule.date?.let { sequenceOf(LocalDate.parse(it)) }
        ?: (0L..14L).asSequence().map(today::plusDays)
            .filter { day -> (rule.weekdays and (1 shl (day.dayOfWeek.value - 1))) != 0 }
    return days.filter { it != lastDate }.mapNotNull { date ->
        val local = date.atTime(time)
        val offset = zone.rules.getValidOffsets(local).firstOrNull() ?: return@mapNotNull null
        ZonedDateTime.ofStrict(local, offset, zone)
    }.firstOrNull { it.toInstant() > now }
}
