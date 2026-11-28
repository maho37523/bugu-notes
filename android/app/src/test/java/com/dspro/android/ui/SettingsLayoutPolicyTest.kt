package com.dspro.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLayoutPolicyTest {
    private val bannedPhrases = listOf(
        "平台通行证", "案头", "混沌", "转正", "提纯", "未分组",
    )

    @Test
    fun settingsSectionOrderHasFiveUniqueSections() {
        val entries = SettingsSectionOrder.entries
        assertEquals(5, entries.size)
        assertEquals(entries.size, entries.map { it.name }.toSet().size)
    }

    @Test
    fun appearanceAndAiConnectionPrecedeSessionsAndAboutIsLast() {
        val order = SettingsSectionOrder.entries
        val appearance = order.indexOf(SettingsSectionOrder.APPEARANCE)
        val ai = order.indexOf(SettingsSectionOrder.AI_CONNECTION)
        val sessions = order.indexOf(SettingsSectionOrder.SESSIONS_AND_DATA)
        val about = order.indexOf(SettingsSectionOrder.ABOUT)
        assertTrue(appearance < sessions)
        assertTrue(ai < sessions)
        assertEquals(order.lastIndex, about)
    }

    @Test
    fun sectionTitlesAvoidRetiredPhrases() {
        SettingsSectionOrder.entries.forEach { section ->
            bannedPhrases.forEach { phrase ->
                assertTrue(
                    "「${section.title}」不应包含「$phrase」",
                    !section.title.contains(phrase),
                )
            }
        }
    }
}