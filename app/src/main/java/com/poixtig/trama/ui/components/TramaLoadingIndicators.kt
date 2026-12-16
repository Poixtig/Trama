package com.poixtig.trama.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.poixtig.trama.ui.theme.LocalReduceMotion
import com.poixtig.trama.ui.theme.TramaPalette

/**
 * Brand-cohesive Trama dual-card breathing loader matching the A5-2 Vibrant Tangerine icon.
 * Drawn with lightweight Compose Canvas (zero extra bitmaps) and respects Reduce Motion.
 */
@Composable
fun TramaEmblemLoader(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val reduceMotion = LocalReduceMotion.current
    val phase = if (reduceMotion) {
        0.5f
    } else {
        val transition = rememberInfiniteTransition(label = "trama_emblem_loader")
        val anim by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "trama_emblem_phase"
        )
        anim
    }

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cardW = w * 0.60f
        val cardH = h * 0.78f
        val radius = CornerRadius(w * 0.14f, w * 0.14f)
        val drift = (phase - 0.5f) * w * 0.08f

        // Back Vibrant Tangerine card
        val backLeft = w * 0.34f + drift
        val backTop = h * 0.06f - drift * 0.8f
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(TramaPalette.AccentLight, TramaPalette.Accent, TramaPalette.AccentDeep),
                start = Offset(backLeft, backTop),
                end = Offset(backLeft + cardW, backTop + cardH)
            ),
            topLeft = Offset(backLeft, backTop),
            size = Size(cardW, cardH),
            cornerRadius = radius
        )

        // Front Obsidian card
        val frontLeft = w * 0.08f - drift * 0.6f
        val frontTop = h * 0.18f + drift * 0.6f
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF262730), Color(0xFF101116)),
                start = Offset(frontLeft, frontTop),
                end = Offset(frontLeft + cardW, frontTop + cardH)
            ),
            topLeft = Offset(frontLeft, frontTop),
            size = Size(cardW, cardH),
            cornerRadius = radius
        )
        drawRoundRect(
            color = Color(0x66FFFFFF),
            topLeft = Offset(frontLeft, frontTop),
            size = Size(cardW, cardH),
            cornerRadius = radius,
            style = Stroke(width = w * 0.032f)
        )

        // Play triangle inside front card
        val cx = frontLeft + cardW * 0.52f
        val cy = frontTop + cardH * 0.50f
        val triR = cardW * 0.22f
        val playPath = Path().apply {
            moveTo(cx - triR * 0.72f, cy - triR * 0.88f)
            lineTo(cx + triR * 0.92f, cy)
            lineTo(cx - triR * 0.72f, cy + triR * 0.88f)
            close()
        }
        drawPath(path = playPath, color = TramaPalette.PureWhite)
    }
}

/**
 * Ultra-lightweight 3-dot Vibrant Tangerine wave loader for corner buffering pills & inline bars.
 */
@Composable
fun TramaWaveDotsLoader(
    modifier: Modifier = Modifier,
    dotSize: Dp = 7.dp,
    spacing: Dp = 5.dp
) {
    val reduceMotion = LocalReduceMotion.current
    val transition = rememberInfiniteTransition(label = "trama_wave_dots")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "trama_wave_phase"
    )

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0..2) {
            val shifted = (progress - i * 0.18f + 1f) % 1f
            val wave = if (reduceMotion) 0.5f else kotlin.math.sin(shifted * Math.PI).toFloat().coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .graphicsLayer {
                        val s = 0.78f + wave * 0.32f
                        scaleX = s
                        scaleY = s
                        translationY = -wave * 4.5f
                        alpha = 0.42f + wave * 0.58f
                    }
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(TramaPalette.AccentLight, TramaPalette.Accent)
                        )
                    )
            )
        }
    }
}

/**
 * Lightweight warm-orange sweeping shimmer modifier for poster covers & skeleton cards.
 */
fun Modifier.tramaOrangeShimmer(enabled: Boolean = true): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    if (!enabled || reduceMotion) return@composed this

    val transition = rememberInfiniteTransition(label = "trama_orange_shimmer")
    val offset by transition.animateFloat(
        initialValue = -320f,
        targetValue = 680f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "trama_shimmer_x"
    )

    this.background(
        Brush.linearGradient(
            colors = listOf(
                Color.Transparent,
                Color(0x1FFF9E2C),
                Color.Transparent
            ),
            start = Offset(offset, 0f),
            end = Offset(offset + 220f, 220f)
        )
    )
}

/**
 * Clean 5-column shimmer poster skeleton grid shown during initial feed loading.
 */
@Composable
fun TramaPosterSkeletonGrid(
    columns: Int = 5,
    rows: Int = 2,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                repeat(columns) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(TramaPalette.SurfaceCard)
                            .border(1.dp, Color(0x18FFFFFF), RoundedCornerShape(14.dp))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.72f)
                                .background(Color(0xFF1A1A21))
                                .tramaOrangeShimmer(true)
                        )
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.85f)
                                    .height(12.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF23232C))
                                    .tramaOrangeShimmer(true)
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.55f)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xFF1D1D25))
                            )
                        }
                    }
                }
            }
        }
    }
}
