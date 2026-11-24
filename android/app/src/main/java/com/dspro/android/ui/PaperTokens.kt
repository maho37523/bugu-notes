package com.dspro.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

object PaperTokens {
    val ScreenPadding = 16.dp
    val SectionGap = 16.dp
    val CardGap = 10.dp
    val CardPadding = 14.dp
    val CompactPadding = 8.dp
    val RadiusXs = 6.dp
    val RadiusSm = 10.dp
    val RadiusMd = 14.dp
    val RadiusLg = 20.dp
    val ShapeXs = RoundedCornerShape(RadiusXs)
    val ShapeSm = RoundedCornerShape(RadiusSm)
    val ShapeMd = RoundedCornerShape(RadiusMd)
    val ShapeLg = RoundedCornerShape(RadiusLg)
    val SheetShape = RoundedCornerShape(topStart = RadiusLg, topEnd = RadiusLg)
    val NavigationDrawerShape = RoundedCornerShape(topEnd = RadiusLg, bottomEnd = RadiusLg)
    val PillShape = CircleShape
    val Divider = 0.5.dp
    val Hairline = 0.5.dp
    val FocusBorder = 1.25.dp
    fun topBarSegmentWidthDp(barInnerWidthDp: Float): Float =
        (barInnerWidthDp - 176f).coerceIn(108f, 152f)
}

@Stable fun Modifier.hairlineBorder(color: Color, shape: Shape) = border(PaperTokens.Hairline, color, shape)

@Stable fun Modifier.focusBorder(color: Color, shape: Shape) = border(PaperTokens.FocusBorder, color, shape)

@Stable fun hairlineStroke(color: Color) = BorderStroke(PaperTokens.Hairline, color)

@Stable fun subtleBorderColor(scheme: ColorScheme): Color = scheme.outlineVariant

@Stable
fun cardBorder(scheme: ColorScheme, selected: Boolean): BorderStroke =
    if (selected) BorderStroke(PaperTokens.FocusBorder, scheme.primary)
    else BorderStroke(PaperTokens.Hairline, subtleBorderColor(scheme))

@Stable
fun inlineCodeBg(scheme: ColorScheme): Color {
    val light = scheme.background.red * 0.2126f + scheme.background.green * 0.7152f + scheme.background.blue * 0.0722f > 0.5f
    return scheme.onSurface.copy(alpha = if (light) 0.075f else 0.13f)
}

@Stable fun inlineCodeFg(scheme: ColorScheme): Color = scheme.onSurface

@Stable fun codeBlockSurface(scheme: ColorScheme): Color = scheme.surfaceContainerLow