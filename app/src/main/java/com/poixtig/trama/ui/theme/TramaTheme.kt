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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Trama Cinema-Obsidian × tvOS Liquid Glass Design Tokens.
 * Tuned for Xiaomi TV S Pro (Mini LED local dimming + 32-bit armeabi-v7a + 192 MB heap):
 * - Zero pure #000000 / #FFFFFF high-contrast bloom pairs
 * - 5-tier obsidian surface ladder + 3-tier soft-white text ladder
 * - Single restrained A5-2 Vibrant Tangerine brand accent
 */
object TramaPalette {
    val ObsidianBg = Color(0xFF0B0D12)      // L0: Primary canvas (anti-blooming)
    val SurfaceCard = Color(0xFF141720)     // L1: Poster tray, detail/settings card
    val SolidPanel = Color(0xFF181C26)      // L1.5: Opaque reduced-transparency panel
    val SurfaceElevated = Color(0xFF1C202B) // L2: Dialogs, drawers, secondary cards
    val GlassSurface = Color(0xCC161A24)    // L3: Liquid glass translucent base (80%)
    val GlassFocused = Color(0xFF242938)    // L3+: Active selected / subtle highlight
    val HairlineBorder = Color(0x22FFFFFF)
    val FocusBorder = Color(0xFFE6E9EF)

    // WCAG AA >= 4.5:1 on #0B0D12, #141720, and #1C202B
    val TextPrimary = Color(0xFFE6E9EF)
    val TextSecondary = Color(0xFFB5BBC7)
    val TextMuted = Color(0xFF8A92A3)

    val PureWhite = Color(0xFFE6E9EF)       // Softened mist white (no #FFFFFF bloom)
    val FocusWhite = Color(0xFFE6E9EF)      // L4: Focus capsule fill
    val PureBlack = Color(0xFF0B0D12)       // Dark ink on focused mist-white fills
    val Danger = Color(0xFFF59E0B)

    // Unified A5-2 Vibrant Tangerine brand accent (restrained usage)
    val Accent = Color(0xFFFF6A00)
    val AccentLight = Color(0xFFFF9E2C)
    val AccentDeep = Color(0xFFEA580C)
    val AccentSoft = Color(0x2BFF6A00)
    val AccentBorder = Color(0x7AFF9E2C)
    val AccentText = Color(0xFFFFD2A6)

    // 10-foot TV Overscan safe margins
    val OverscanH = 48.dp
    val OverscanV = 32.dp
}

object TramaMotion {
    const val FOCUS_MS = 150
    const val FOCUS_REDUCED_MS = 60
    const val DRAWER_MS = 220
    const val CAPSULE_FADE_MS = 140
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
        fontSize = 32.sp,
        lineHeight = 38.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.4).sp,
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
        fontWeight = FontWeight.SemiBold,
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
