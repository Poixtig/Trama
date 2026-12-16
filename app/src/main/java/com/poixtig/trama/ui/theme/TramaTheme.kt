package com.poixtig.trama.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object TramaPalette {
    val ObsidianBg = Color(0xFF09090B)
    val SurfaceCard = Color(0xFF141418)
    val SolidPanel = Color(0xFF16161C)
    val GlassSurface = Color(0xCC18181D)
    val GlassFocused = Color(0xFF282832)
    val HairlineBorder = Color(0x29FFFFFF)
    val FocusBorder = Color(0xFFF5F5F7)

    // WCAG AA >= 4.5:1 on both #09090B and #16161C surfaces
    val TextPrimary = Color(0xFFF5F5F7)
    val TextSecondary = Color(0xFFC2C2CC)
    val TextMuted = Color(0xFF9E9EA8)

    val PureWhite = Color(0xFFF0F0F5)
    val FocusWhite = Color(0xFFE8EAEE)
    val PureBlack = Color(0xFF0B0B0E)
    val Danger = Color(0xFFF59E0B)

    // Unified A5-2 Vibrant Tangerine brand accents (restrained cinema-obsidian usage)
    val Accent = Color(0xFFFF6A00)
    val AccentLight = Color(0xFFFF9E2C)
    val AccentDeep = Color(0xFFEA580C)
    val AccentSoft = Color(0x2BFF6A00)
    val AccentBorder = Color(0x7AFF9E2C)
    val AccentText = Color(0xFFFFD2A6)
}

val LocalReduceTransparency = staticCompositionLocalOf { false }
val LocalReduceMotion = staticCompositionLocalOf { false }

private val TramaColorScheme = darkColorScheme(
    primary = TramaPalette.Accent,
    onPrimary = TramaPalette.PureWhite,
    secondary = TramaPalette.AccentLight,
    onSecondary = TramaPalette.PureBlack,
    background = TramaPalette.ObsidianBg,
    onBackground = TramaPalette.TextPrimary,
    surface = TramaPalette.SurfaceCard,
    onSurface = TramaPalette.TextPrimary,
    surfaceVariant = TramaPalette.SolidPanel,
    onSurfaceVariant = TramaPalette.TextSecondary,
    outline = TramaPalette.HairlineBorder,
    error = TramaPalette.Danger
)

private val TramaTypography = Typography(
    headlineLarge = TextStyle(
        fontSize = 30.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.SemiBold,
        color = TramaPalette.TextPrimary
    ),
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold,
        color = TramaPalette.TextPrimary
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Medium,
        color = TramaPalette.TextPrimary
    ),
    titleMedium = TextStyle(
        fontSize = 17.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Medium,
        color = TramaPalette.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
        color = TramaPalette.TextSecondary
    ),
    labelMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        color = TramaPalette.TextSecondary
    )
)

@Composable
fun TramaTheme(
    reduceTransparency: Boolean = false,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(
        LocalReduceTransparency provides reduceTransparency,
        LocalReduceMotion provides reduceMotion
    ) {
        MaterialTheme(
            colorScheme = TramaColorScheme,
            typography = TramaTypography,
            content = content
        )
    }
}
