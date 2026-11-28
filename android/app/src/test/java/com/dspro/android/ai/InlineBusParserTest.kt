package com.dspro.android.ai

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class InlineBusParserTest {
    @Test fun calculatesDecimalAndOperatorPrecedence() {
        assertEquals("185", InlineBusParser.calculation("合计 45 + 28 + 112")?.result)
        assertEquals("59.7", InlineBusParser.calculation("19.9 * 3")?.result)
        assertEquals("11", InlineBusParser.calculation("1 + 2 * 5")?.result)
        assertNull(InlineBusParser.calculation("1 / 0"))
    }

    @Test fun skipsVersionsDatesTimesAndCompletedExpressions() {
        listOf("v0.7.0", "2026-11-20", "10:30", "45 + 28 + 112 = 185", "版本 1.2.3-rc4").forEach {
            assertNull(it, InlineBusParser.calculation(it))
        }
        assertEquals("7", InlineBusParser.calculation("2026-11-20 支出 3 + 4")?.result)
    }

    @Test fun parsesAnExplicitCalendarDateAndTime() {
        val zone = ZoneId.of("Asia/Shanghai")
        val first = LocalDate.of(2026, 11, 19)
        val expected = Instant.parse("2026-11-20T07:30:00Z").toEpochMilli()
        assertEquals(expected, InlineBusParser.calendarTime("明天下午 3:30 开会", zone, first))
        assertEquals(expected, InlineBusParser.calendarTime("2026-11-20 15:30 开会", zone, first))
        assertNull(InlineBusParser.calendarTime("v0.7.0", zone, first))
    }
}
