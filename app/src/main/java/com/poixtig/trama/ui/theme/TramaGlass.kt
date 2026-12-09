package com.poixtig.trama.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Apple tvOS 26 Three-Layer Liquid Glass panel surface:
 * 1. Translucent obsidian base
 * 2. Soft 45-degree frosted specular sheen gradient
 * 3. Top-lit / bottom-subtle directional glass rim border
 */
fun Modifier.tramaLiquidGlassPanel(
    shape: Shape = RoundedCornerShape(20.dp),
    borderWidth: Dp = 1.dp,
    elevated: Boolean = false
): Modifier {
    val fillBrush = Brush.linearGradient(
        colors = if (elevated) {
            listOf(Color(0xD824242C), Color(0xCC14141A), Color(0xD81B1B22))
        } else {
            listOf(Color(0xC81C1C23), Color(0xB8111116), Color(0xC416161C))
        }
    )
    val rimBrush = Brush.verticalGradient(
        colors = listOf(Color(0x52FFFFFF), Color(0x1EFFFFFF), Color(0x14FFFFFF))
    )
    return this
        .clip(shape)
        .background(fillBrush)
        .border(borderWidth, rimBrush, shape)
}

/**
 * Interactive Liquid Glass TV focusable control with crisp 140 ms focus highlight,
 * directional glass refraction rim, and smooth scale elevation.
 */
fun Modifier.tramaFocusableGlass(
    shape: Shape = RoundedCornerShape(14.dp),
    selected: Boolean = false,
    focusScale: Float = 1.04f,
    focusedBg: Color = TramaPalette.PureWhite,
    unfocusedBg: Color = Color(0xB818181F),
    selectedBg: Color = Color(0xD42A2A34),
    borderWidth: Dp = 1.25.dp,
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
    val topRim by animateColorAsState(
        targetValue = when {
            focused -> Color(0xFFFFFFFF)
            selected -> Color(0x70FFFFFF)
            else -> Color(0x3DFFFFFF)
        },
        animationSpec = tween(durationMillis = 140),
        label = "trama_focus_rim_top"
    )
    val bottomRim by animateColorAsState(
        targetValue = when {
            focused -> Color(0xCCFFFFFF)
            selected -> Color(0x28FFFFFF)
            else -> Color(0x14FFFFFF)
        },
        animationSpec = tween(durationMillis = 140),
        label = "trama_focus_rim_bottom"
    )

    val sheenOverlay = if (focused) {
        Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFEAECEF)))
    } else {
        Brush.linearGradient(listOf(Color(0x1CFFFFFF), Color.Transparent, Color(0x0DFFFFFF)))
    }

    this
        .scale(scale)
        .clip(shape)
        .background(bgColor)
        .background(sheenOverlay)
        .border(
            width = if (focused) 1.75.dp else borderWidth,
            brush = Brush.verticalGradient(listOf(topRim, bottomRim)),
            shape = shape
        )
        .onFocusChanged {
            focused = it.isFocused
            onFocusChange?.invoke(it.isFocused)
        }
        .focusable()
        .clickable(onClick = onClick)
}
