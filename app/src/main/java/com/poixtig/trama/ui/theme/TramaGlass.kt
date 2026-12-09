package com.poixtig.trama.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Reusable TV Liquid Glass focusable surface modifier with crisp 140 ms focus transition.
 */
fun Modifier.tramaFocusableGlass(
    shape: Shape = RoundedCornerShape(14.dp),
    selected: Boolean = false,
    focusScale: Float = 1.04f,
    focusedBg: Color = TramaPalette.PureWhite,
    unfocusedBg: Color = TramaPalette.GlassSurface,
    selectedBg: Color = TramaPalette.GlassFocused,
    borderWidth: Dp = 1.5.dp,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) focusScale else 1.0f,
        animationSpec = tween(durationMillis = 140),
        label = "trama_focus_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            focused -> focusedBg
            selected -> selectedBg
            else -> unfocusedBg
        },
        animationSpec = tween(durationMillis = 140),
        label = "trama_focus_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> TramaPalette.FocusBorder
            selected -> Color(0x55FFFFFF)
            else -> TramaPalette.HairlineBorder
        },
        animationSpec = tween(durationMillis = 140),
        label = "trama_focus_border"
    )

    this
        .scale(scale)
        .clip(shape)
        .background(bgColor)
        .border(borderWidth, borderColor, shape)
        .onFocusChanged {
            focused = it.isFocused
            onFocusChange?.invoke(it.isFocused)
        }
        .focusable()
        .clickable(onClick = onClick)
}
