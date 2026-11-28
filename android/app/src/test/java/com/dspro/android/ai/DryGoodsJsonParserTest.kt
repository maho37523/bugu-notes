package com.dspro.android.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class DryGoodsJsonParserTest {
    @Test fun parsesAllFieldsAndRoundTripsPoints() {
        val json = """
            {"s":"水粉比 16:1","points":["  称 20 克咖啡粉  ","注入 320 毫升热水","记录萃取耗时"],
            "tags":["手冲","咖啡","配方","过滤"],"todos":["预热滤杯"],"send":"用 20 克粉和 320 毫升水。"}
        """.trimIndent()
        val parsed = ChaosDerived.parse("```json\n$json\n```")

        assertEquals("水粉比 16:1", parsed.summary)
        assertEquals(listOf("称 20 克咖啡粉", "注入 320 毫升热水", "记录萃取耗时"), parsed.points)
        assertEquals(listOf("手冲", "咖啡", "配方"), parsed.tags)
        assertEquals(listOf("预热滤杯"), parsed.todos)
        assertEquals("用 20 克粉和 320 毫升水。", parsed.send)
        assertEquals(parsed, ChaosDerived.parse(parsed.encode()))
    }

    @Test fun historicalRowsWithoutPointsHaveAnEmptyList() {
        val old = """{"s":"原摘要","tags":["历史"],"todos":[],"send":"原对外版"}"""
        val parsed = requireNotNull(ChaosDerived.cached(old))

        assertEquals(emptyList<String>(), parsed.points)
        assertEquals("原摘要", parsed.summary)
        assertEquals(listOf("历史"), parsed.tags)
        assertEquals(emptyList<String>(), parsed.todos)
        assertEquals("原对外版", parsed.send)
    }
}
