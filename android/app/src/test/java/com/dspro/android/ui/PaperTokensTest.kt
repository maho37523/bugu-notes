package com.dspro.android.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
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
        assertEquals(0.5f, PaperTokens.Hairline.value, 0.001f)
        assertTrue(PaperTokens.Divider <= PaperTokens.Hairline)
        assertTrue(PaperTokens.Hairline < PaperTokens.FocusBorder)
        assertTrue(PaperTokens.Hairline < 1.dp)
    }

    @Test
    fun layoutBaselinesAreSane() {
        assertEquals(16f, PaperTokens.ScreenPadding.value, 0.001f)
        assertTrue(PaperTokens.CardGap.value > 0f)
    }

    @Test
    fun borderStrokesKeepHairlineAndFocusWidths() {
        val scheme = darkColorScheme()
        val relaxed = cardBorder(scheme, selected = false)
        val focused = cardBorder(scheme, selected = true)
        assertEquals(PaperTokens.Hairline, relaxed.width)
        assertEquals(PaperTokens.FocusBorder, focused.width)
    }

    @Test
    fun subtleBorderColorPreservesLowAlphaOutlineVariant() {
        val original = Color(0x1224221F)
        val scheme = lightColorScheme(outlineVariant = original)
        assertEquals(original, subtleBorderColor(scheme))
        assertTrue(subtleBorderColor(scheme).alpha <= 0.10f)
    }

    @Test
    fun inlineCodeTokensStaySubtleOnPaper() {
        val light = lightColorScheme()
        val dark = darkColorScheme()
        assertTrue(inlineCodeBg(light).alpha in 0.05f..0.12f)
        assertTrue(inlineCodeBg(dark).alpha in 0.10f..0.16f)
        assertEquals(light.onSurface, inlineCodeFg(light))
    }

    @Test
    fun topBarSegmentWidthClearsMenuAndActions() {
        fun sideInset(inner: Float, seg: Float) = (inner - seg) / 2f
        fun trailingGap(inner: Float, seg: Float) = inner - (inner + seg) / 2f

        val seg288 = PaperTokens.topBarSegmentWidthDp(288f)
        assertTrue(sideInset(288f, seg288) >= 40f)
        assertTrue(trailingGap(288f, seg288) >= 84f)

        val seg328 = PaperTokens.topBarSegmentWidthDp(328f)
        assertTrue(sideInset(328f, seg328) >= 84f)
        assertTrue(trailingGap(328f, seg328) >= 84f)

        val seg380 = PaperTokens.topBarSegmentWidthDp(380f)
        assertTrue(sideInset(380f, seg380) >= 84f)
        assertTrue(trailingGap(380f, seg380) >= 84f)
    }
}