package com.poixtig.trama.ui.theme

import android.view.SoundEffectConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Apple HIG Functional Layer ONLY (Sidebar, Floating HUD, Popover, Modal Dialog, Drawer).
 * Never apply to content cards/lists. Automatically degrades to an opaque matte surface when
 * Reduce Transparency is enabled.
 */
private val LIQUID_FILL_ELEVATED = Brush.linearGradient(
    colors = listOf(Color(0xDE22222B), Color(0xD4121218), Color(0xDE191920))
)
private val LIQUID_FILL_DEFAULT = Brush.linearGradient(
    colors = listOf(Color(0xD01A1A21), Color(0xC4101015), Color(0xCC15151B))
)
private val LIQUID_RIM_BRUSH = Brush.verticalGradient(
    colors = listOf(Color(0x52FFFFFF), Color(0x1EFFFFFF), Color(0x14FFFFFF))
)

fun Modifier.tramaLiquidGlassPanel(
    shape: Shape = RoundedCornerShape(20.dp),
    borderWidth: Dp = 1.dp,
    elevated: Boolean = false
): Modifier = composed {
    val reduceTransparency = LocalReduceTransparency.current
    if (reduceTransparency) {
        this
            .clip(shape)
            .background(if (elevated) Color(0xFF1B1B22) else TramaPalette.SolidPanel)
            .border(borderWidth, Color(0x38FFFFFF), shape)
    } else {
        this
            .clip(shape)
            .background(if (elevated) LIQUID_FILL_ELEVATED else LIQUID_FILL_DEFAULT)
            .border(borderWidth, LIQUID_RIM_BRUSH, shape)
    }
}

/**
 * Apple HIG Content Layer surface: solid matte obsidian surface with crisp subtle hairline.
 * Used for detail panels, settings groups, and log items (never translucent Liquid Glass).
 */
fun Modifier.tramaContentSurface(
    shape: Shape = RoundedCornerShape(20.dp),
    borderWidth: Dp = 1.dp
): Modifier = this
    .clip(shape)
    .background(TramaPalette.SurfaceCard)
    .border(borderWidth, Color(0x22FFFFFF), shape)

/**
 * Apple HIG Zero Glass-on-Glass interactive control.
 * Single focus target via clickable() + native Android TV focus/click sound feedback.
 */
fun Modifier.tramaFocusableGlass(
    shape: Shape = RoundedCornerShape(14.dp),
    selected: Boolean = false,
    focusScale: Float = 1.04f,
    focusedBg: Color = TramaPalette.FocusWhite,
    unfocusedBg: Color = Color(0xFF1A1A21),
    selectedBg: Color = TramaPalette.AccentSoft,
    borderWidth: Dp = 1.dp,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    val view = LocalView.current
    var focused by remember { mutableStateOf(false) }
    val targetScale = if (focused && !reduceMotion) focusScale else 1.0f
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = tween(durationMillis = if (reduceMotion) 60 else 140),
        label = "trama_focus_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            focused -> focusedBg
            selected -> selectedBg
            else -> unfocusedBg
        },
        animationSpec = tween(durationMillis = if (reduceMotion) 60 else 140),
        label = "trama_focus_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> TramaPalette.AccentLight
            selected -> TramaPalette.AccentBorder
            else -> Color(0x1FFFFFFF)
        },
        animationSpec = tween(durationMillis = if (reduceMotion) 60 else 140),
        label = "trama_focus_border"
    )

    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(shape)
        .background(bgColor)
        .border(if (focused) 1.5.dp else borderWidth, borderColor, shape)
        .onFocusChanged { state ->
            val nowFocused = state.isFocused || state.hasFocus
            if (focused != nowFocused) {
                focused = nowFocused
                if (nowFocused) {
                    view.playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT)
                }
                onFocusChange?.invoke(nowFocused)
            }
        }
        .clickable(onClick = {
            view.playSoundEffect(SoundEffectConstants.CLICK)
            onClick()
        })
}
