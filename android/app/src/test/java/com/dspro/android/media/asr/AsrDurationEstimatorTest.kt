package com.dspro.android.media.asr

import org.junit.Assert.*
import org.junit.Test

class AsrDurationEstimatorTest {
    @Test fun staticBaselinesMatchProviderFamilies() {
        assertEquals(15..40, AsrDurationEstimator.baselineSecPerHour(CloudAsrPreset.GROQ, "whisper-large-v3-turbo"))
        assertEquals(30..75, AsrDurationEstimator.baselineSecPerHour(CloudAsrPreset.SILICONFLOW, "FunAudioLLM/SenseVoiceSmall"))
        assertEquals(240..600, AsrDurationEstimator.baselineSecPerHour(CloudAsrPreset.SILICONFLOW, "", localOffline = true))
    }

    @Test fun emaConvergesWithAlphaAndIgnoresBadSamples() {
        val first = AsrDurationEstimator.updateEma(null, 60_000, 20_000)
        assertNotNull(first)
        assertEquals(1, first!!.sampleCount)
        assertEquals(1200.0, first.secPerHour, 0.01)

        val shortIgnored = AsrDurationEstimator.updateEma(first, 5_000, 1_000)
        assertEquals(first, shortIgnored)

        val second = AsrDurationEstimator.updateEma(first, 60_000, 30_000)!!
        assertEquals(2, second.sampleCount)
        val expected = 0.35 * 1800.0 + 0.65 * 1200.0
        assertEquals(expected, second.secPerHour, 0.01)
    }

    @Test fun formattersRenderMinutesWhenNeeded() {
        assertTrue(AsrDurationEstimator.formatSecPerHour(90.0).contains("分钟"))
        assertTrue(AsrDurationEstimator.settingsHint(CloudAsrPreset.GROQ, "m", AsrEmaState(42.0, 2)).contains("本机实测"))
    }
}