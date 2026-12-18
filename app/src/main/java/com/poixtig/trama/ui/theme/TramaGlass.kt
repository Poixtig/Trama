package com.poixtig.trama.ui.theme

import android.view.SoundEffectConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val LIQUID_FILL_ELEVATED = Brush.linearGradient(
    colors = listOf(Color(0xDE1E222E), Color(0xD4141720), Color(0xDE181C26))
)
private val LIQUID_FILL_DEFAULT = Brush.linearGradient(
    colors = listOf(Color(0xCC191D28), Color(0xC213161F), Color(0xCC161A24))
)
private val LIQUID_RIM_BRUSH = Brush.verticalGradient(
    colors = listOf(Color(0x52FFFFFF), Color(0x1CFFFFFF), Color(0x10FFFFFF))
)

/**
 * Apple HIG Functional Layer ONLY (Sidebar, Floating HUD, Popover, Modal Dialog, Drawer).
 * Uses zero real-time Blur: translucent obsidian base + 1dp directional rim highlight.
 */
fun Modifier.tramaLiquidGlassPanel(
    shape: Shape = RoundedCornerShape(20.dp),
    borderWidth: Dp = 1.dp,
    elevated: Boolean = false
): Modifier = composed {
    val reduceTransparency = LocalReduceTransparency.current
    if (reduceTransparency) {
        this
            .clip(shape)
            .background(if (elevated) TramaPalette.SurfaceElevated else TramaPalette.SolidPanel)
            .border(borderWidth, Color(0x30FFFFFF), shape)
    } else {
        this
            .clip(shape)
            .background(if (elevated) LIQUID_FILL_ELEVATED else LIQUID_FILL_DEFAULT)
            .border(borderWidth, LIQUID_RIM_BRUSH, shape)
    }
}

/**
 * Apple HIG Content Layer surface: solid matte obsidian surface with crisp subtle hairline.
 */
fun Modifier.tramaContentSurface(
    shape: Shape = RoundedCornerShape(20.dp),
    borderWidth: Dp = 1.dp
): Modifier = this
    .clip(shape)
    .background(TramaPalette.SurfaceCard)
    .border(borderWidth, TramaPalette.HairlineBorder, shape)

/**
 * Apple HIG Zero Glass-on-Glass interactive control.
 * Single focus target via clickable() + native Android TV focus/click sound feedback.
 */
fun Modifier.tramaFocusableGlass(
    shape: Shape = RoundedCornerShape(14.dp),
    selected: Boolean = false,
    focusScale: Float = 1.04f,
    focusedBg: Color = TramaPalette.FocusWhite,
    unfocusedBg: Color = TramaPalette.SurfaceElevated,
    selectedBg: Color = TramaPalette.AccentSoft,
    borderWidth: Dp = 1.dp,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    val view = LocalView.current
    var focused by remember { mutableStateOf(false) }
    val animMs = if (reduceMotion) TramaMotion.FOCUS_REDUCED_MS else TramaMotion.FOCUS_MS
    val targetScale = if (focused && !reduceMotion) focusScale else 1.0f
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "trama_focus_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            focused -> focusedBg
            selected -> selectedBg
            else -> unfocusedBg
        },
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "trama_focus_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> TramaPalette.AccentLight
            selected -> TramaPalette.AccentBorder
            else -> TramaPalette.HairlineBorder
        },
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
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
