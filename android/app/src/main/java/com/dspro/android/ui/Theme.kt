package com.dspro.android.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontStyle
import com.dspro.android.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class AppThemeStyle(val label: String) {
    WARM_PAPER("晨雾纸感"),
    CRISP_EDITORIAL("冷萃极简"),
    CALM_BOTANICAL("林间青苔"),
}

enum class AppDarkMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

private val WenKaiFamily = FontFamily(Font(R.font.lxgw_wenkai_regular))
@OptIn(ExperimentalTextApi::class)
private val EditorialSerifFamily = FontFamily(
    Font(R.font.noto_serif_sc_regular, FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontWeight.Normal, FontStyle.Normal)),
    Font(R.font.noto_serif_sc_regular, FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontWeight.Bold, FontStyle.Normal)),
)

enum class AppFontStyle(val label: String) {
    WENKAI("霞鹜文楷"),
    EDITORIAL_SERIF("出版宋体"),
    SYSTEM_SANS("现代无衬线");

    internal val titleFamily: FontFamily
        get() = when (this) {
            WENKAI -> WenKaiFamily
            EDITORIAL_SERIF -> EditorialSerifFamily
            SYSTEM_SANS -> FontFamily.SansSerif
        }

    internal val bodyFamily: FontFamily
        get() = if (this == WENKAI) WenKaiFamily else FontFamily.SansSerif
}

data class AppThemeConfig(
    val style: AppThemeStyle = AppThemeStyle.WARM_PAPER,
    val darkMode: AppDarkMode = AppDarkMode.SYSTEM,
    val fontStyle: AppFontStyle = AppFontStyle.WENKAI,
)

@Immutable
class DshPalette(
    val background: Color,
    val surfaceContainer: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val primaryContainer: Color,
    val outlineVariant: Color,
    val onPrimary: Color,
) {
    // Keep the existing component roles mapped to the same source as Material 3.
    val main = background
    val sidebar = surfaceContainer
    val surface = surfaceContainer
    val hairline = outlineVariant
    val hairlineStrong = onSurfaceVariant.copy(alpha = 0.45f)
    val muted = onSurfaceVariant
    val subtle = onSurfaceVariant
    val navActive = primaryContainer
    val navActiveText = primary
    val userBubble = surfaceContainer
    val codeBg = surfaceContainer
    val chipBg = surfaceContainer
    val accent = primary
    val accentSoft = primaryContainer

    internal val surfaceContainerHigh = onSurface.copy(alpha = 0.035f).compositeOver(surfaceContainer)
    internal val surfaceContainerHighest = onSurface.copy(alpha = 0.07f).compositeOver(surfaceContainer)
}

private val DarkOnAccent = Color(0xFF161411)
private val LightOnAccent = Color(0xFFFDFBF8)

private val WarmPaperLight = DshPalette(
    background = Color(0xFFFAF8F5),
    surfaceContainer = Color(0xFFF1EDE6),
    onSurface = Color(0xFF24221F),
    onSurfaceVariant = Color(0xFF857F77),
    primary = Color(0xFFD14D28),
    primaryContainer = Color(0x1FD14D28),
    outlineVariant = Color(0x1224221F),
    onPrimary = Color(0xFFFFFFFF),
)
private val WarmPaperDark = DshPalette(
    background = Color(0xFF181715),
    surfaceContainer = Color(0xFF23211E),
    onSurface = Color(0xFFE6E2DA),
    onSurfaceVariant = Color(0xFF8A847A),
    primary = Color(0xFFE87A5A),
    primaryContainer = Color(0x24E87A5A),
    outlineVariant = Color(0x14E6E2DA),
    onPrimary = Color(0xFF1A1412),
)
private val CrispEditorialLight = DshPalette(
    background = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF5F6F8),
    onSurface = Color(0xFF111827),
    onSurfaceVariant = Color(0xFF6B7280),
    primary = Color(0xFF3B5BDB),
    primaryContainer = Color(0x1A3B5BDB),
    outlineVariant = Color(0xFFECEEF2),
    onPrimary = LightOnAccent,
)
private val CrispEditorialDark = DshPalette(
    background = Color(0xFF0F1115),
    surfaceContainer = Color(0xFF181B21),
    onSurface = Color(0xFFF3F4F6),
    onSurfaceVariant = Color(0xFF9CA3AF),
    primary = Color(0xFF748FFC),
    primaryContainer = Color(0x24748FFC),
    outlineVariant = Color(0xFF232730),
    onPrimary = DarkOnAccent,
)
private val CalmBotanicalLight = DshPalette(
    background = Color(0xFFF4F7F5),
    surfaceContainer = Color(0xFFE9EFEA),
    onSurface = Color(0xFF1D2922),
    onSurfaceVariant = Color(0xFF65756B),
    primary = Color(0xFF2D6A4F),
    primaryContainer = Color(0x1F2D6A4F),
    outlineVariant = Color(0x121D2922),
    onPrimary = LightOnAccent,
)
private val CalmBotanicalDark = DshPalette(
    background = Color(0xFF121714),
    surfaceContainer = Color(0xFF1B231E),
    onSurface = Color(0xFFE1E9E3),
    onSurfaceVariant = Color(0xFF7F9185),
    primary = Color(0xFF52B788),
    primaryContainer = Color(0x2452B788),
    outlineVariant = Color(0x14E1E9E3),
    onPrimary = DarkOnAccent,
)

internal fun AppThemeStyle.palette(dark: Boolean): DshPalette = when (this) {
    AppThemeStyle.WARM_PAPER -> if (dark) WarmPaperDark else WarmPaperLight
    AppThemeStyle.CRISP_EDITORIAL -> if (dark) CrispEditorialDark else CrispEditorialLight
    AppThemeStyle.CALM_BOTANICAL -> if (dark) CalmBotanicalDark else CalmBotanicalLight
}

private val LocalDshPalette = compositionLocalOf { WarmPaperLight }
private val LocalDshDark = compositionLocalOf { false }

object Dsh {
    val colors: DshPalette
        @Composable get() = LocalDshPalette.current
    val dark: Boolean
        @Composable get() = LocalDshDark.current

}

internal val DshSheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

private fun workspaceColors(dark: Boolean, palette: DshPalette, inverse: DshPalette) =
    (if (dark) darkColorScheme() else lightColorScheme()).run {
        copy(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.primaryContainer,
            onPrimaryContainer = palette.onSurface,
            secondary = palette.primary,
            onSecondary = palette.onPrimary,
            secondaryContainer = palette.primaryContainer,
            onSecondaryContainer = palette.onSurface,
            tertiary = palette.primary,
            onTertiary = palette.onPrimary,
            tertiaryContainer = palette.primaryContainer,
            onTertiaryContainer = palette.onSurface,
            background = palette.background,
            onBackground = palette.onSurface,
            surface = palette.background,
            onSurface = palette.onSurface,
            surfaceVariant = palette.onSurfaceVariant.copy(alpha = 0.10f).compositeOver(palette.background),
            onSurfaceVariant = palette.onSurfaceVariant,
            surfaceTint = palette.primary,
            surfaceBright = if (dark) palette.surfaceContainerHighest else palette.background,
            surfaceDim = if (dark) palette.background else palette.surfaceContainerHighest,
            surfaceContainerLowest = palette.background,
            surfaceContainerLow = palette.surfaceContainer,
            surfaceContainer = palette.surfaceContainer,
            surfaceContainerHigh = palette.surfaceContainerHigh,
            surfaceContainerHighest = palette.surfaceContainerHighest,
            inverseSurface = inverse.background,
            inverseOnSurface = inverse.onSurface,
            inversePrimary = inverse.primary,
            outline = palette.onSurfaceVariant,
            outlineVariant = palette.outlineVariant,
        )
    }

private fun typography(font: AppFontStyle) = Typography(
    titleLarge = TextStyle(fontFamily = font.titleFamily, fontWeight = FontWeight.Bold,
        fontSize = 26.sp, lineHeight = 34.sp),
    titleMedium = TextStyle(fontFamily = font.titleFamily, fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp, lineHeight = 24.sp),
    titleSmall = TextStyle(fontFamily = font.titleFamily, fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = font.bodyFamily, fontWeight = FontWeight.Normal,
        fontSize = 16.5.sp, lineHeight = 28.sp, letterSpacing = 0.3.sp),
    bodyMedium = TextStyle(fontFamily = font.bodyFamily, fontWeight = FontWeight.Normal,
        fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = font.bodyFamily, fontWeight = FontWeight.Normal,
        fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = font.bodyFamily, fontWeight = FontWeight.Medium,
        fontSize = 12.sp, lineHeight = 18.sp),
    labelSmall = TextStyle(fontFamily = font.bodyFamily, fontWeight = FontWeight.Normal,
        fontSize = 11.sp, lineHeight = 16.sp),
)

private val DshShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun DshTheme(
    style: AppThemeStyle,
    darkTheme: Boolean,
    fontStyle: AppFontStyle = AppFontStyle.WENKAI,
    content: @Composable () -> Unit,
) {
    val palette = style.palette(darkTheme)
    val colorScheme = remember(style, darkTheme) {
        workspaceColors(darkTheme, palette, style.palette(!darkTheme))
    }
    CompositionLocalProvider(
        LocalDshPalette provides palette,
        LocalDshDark provides darkTheme,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = remember(fontStyle) { typography(fontStyle) },
            shapes = DshShapes,
            content = content,
        )
    }
}
