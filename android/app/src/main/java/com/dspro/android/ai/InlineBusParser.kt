package com.dspro.android.ai

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal object InlineBusParser {
    data class Calculation(val end: Int, val result: String)

    private const val NUMBER = """[0-9]{1,18}(?:\.[0-9]{1,12})?"""
    private val expression = Regex("""(?<![A-Za-z0-9_.:/+*×÷-])$NUMBER(?:[ \t]*[+*×÷/-][ \t]*$NUMBER){1,16}(?![A-Za-z0-9_.:/+*×÷-])""")
    private val operatorAndNumber = Regex("""([+*×÷/-])[ \t]*($NUMBER)""")
    private val date = Regex("""(?<![\d.])(\d{4})[-年](\d{1,2})[-月](\d{1,2})(?:日|号)?(?![\d.])""")
    private val relativeDate = Regex("今天|明天|后天")
    private val time = Regex("""(?<![\d:])([01]?\d|2[0-3])(?::([0-5]\d)|[点时](?:([0-5]?\d)分?)?)(?![\d:])""")

    fun calculation(line: String): Calculation? = expression.findAll(line).firstNotNullOfOrNull { match ->
        if (date.findAll(line).any { date -> date.range.first <= match.range.last && match.range.first <= date.range.last }) return@firstNotNullOfOrNull null
        val end = match.range.last + 1
        if (line.substring(end).trimStart().startsWith('=')) return@firstNotNullOfOrNull null
        runCatching {
            val math = MathContext.DECIMAL64
            var total = BigDecimal.ZERO
            var term = match.value.takeWhile { it.isDigit() || it == '.' }.toBigDecimal()
            operatorAndNumber.findAll(match.value).forEach { operation ->
                val value = operation.groupValues[2].toBigDecimal()
                when (operation.groupValues[1]) {
                    "+" -> { total = total.add(term, math); term = value }
                    "-" -> { total = total.add(term, math); term = value.negate() }
                    "*", "×" -> term = term.multiply(value, math)
                    "/", "÷" -> term = term.divide(value, math)
                }
            }
            Calculation(end, total.add(term, math).stripTrailingZeros().toPlainString())
        }.getOrNull()
    }

    fun calendarTime(text: String, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): Long? {
        val explicit = date.find(text)
        val relative = relativeDate.find(text)
        val clock = time.find(text)
        if (explicit == null && relative == null && clock == null) return null
        return runCatching {
            val day = if (explicit != null) {
                val (_, year, month, day) = explicit.groupValues
                LocalDate.of(year.toInt(), month.toInt(), day.toInt())
            } else today.plusDays(when (relative?.value) { "明天" -> 1; "后天" -> 2; else -> 0 })
            val start = if (clock == null) LocalTime.of(9, 0) else {
                val hours = clock.groupValues[1].toInt()
                val marker = text.substring(0, clock.range.first).takeLast(6)
                val hour = if (hours in 1..11 && ("下午" in marker || "晚上" in marker)) hours + 12 else hours
                val minute = clock.groupValues[2].ifEmpty { clock.groupValues[3].ifEmpty { "0" } }.toInt()
                LocalTime.of(hour, minute)
            }
            day.atTime(start).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()
    }
}
