package com.dspro.android.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperTokensTest {
    @Test
    fun cornerRadiiIncreaseMonotonically() {
        assertTrue(PaperTokens.RadiusXs < PaperTokens.RadiusSm)
        assertTrue(PaperTokens.RadiusSm < PaperTokens.RadiusMd)
        assertTrue(PaperTokens.RadiusMd < PaperTokens.RadiusLg)
    }

    @Test
    fun strokeWidthsStayWithinPaperScale() {
        assertTrue(PaperTokens.Divider <= PaperTokens.Hairline)
        assertTrue(PaperTokens.Hairline < PaperTokens.FocusBorder)
        assertTrue(PaperTokens.Hairline < 1.dp)
    }

    @Test
    fun layoutBaselinesAreSane() {
        assertEquals(16f, PaperTokens.ScreenPadding.value, 0.001f)
        assertTrue(PaperTokens.CardGap.value > 0f)
    }
}