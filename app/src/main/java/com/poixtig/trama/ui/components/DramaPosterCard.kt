package com.poixtig.trama.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.ui.theme.TramaPalette
import java.io.File

/**
 * 9:16 short-drama poster card with Coil RGB_565 rendering, automatic Go HEIF cover fallback,
 * and smooth 140 ms TV D-pad focus highlight.
 */
@Composable
fun DramaPosterCard(
    drama: Drama,
    badgeText: String? = null,
    onResolveFallbackCover: (suspend (Drama) -> String?)? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    var resolvedModel by remember(drama.id, drama.cover) { mutableStateOf<Any>(drama.cover) }
    var attemptedFallback by remember(drama.id) { mutableStateOf(false) }

    LaunchedEffect(drama.id, drama.cover) {
        if (drama.cover.isBlank() && onResolveFallbackCover != null && !attemptedFallback) {
            attemptedFallback = true
            onResolveFallbackCover(drama)?.let { path ->
                resolvedModel = File(path)
            }
        }
    }

    val scale by animateFloatAsState(
        targetValue = if (focused) 1.05f else 1.0f,
        animationSpec = tween(140),
        label = "poster_scale"
    )
    val borderColor by animateColorAsState(
        targetValue = if (focused) TramaPalette.PureWhite else TramaPalette.HairlineBorder,
        animationSpec = tween(140),
        label = "poster_border"
    )

    Column(
        modifier = modifier
            .scale(scale)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick)
    ) {
        val cardShape = RoundedCornerShape(14.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .clip(cardShape)
                .background(TramaPalette.SurfaceCard)
                .border(if (focused) 2.5.dp else 1.dp, borderColor, cardShape)
        ) {
            AsyncImage(
                model = resolvedModel,
                contentDescription = drama.title,
                contentScale = ContentScale.Crop,
                onError = {
                    if (!attemptedFallback && onResolveFallbackCover != null) {
                        attemptedFallback = true
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            if (attemptedFallback && resolvedModel == drama.cover && onResolveFallbackCover != null) {
                LaunchedEffect(attemptedFallback) {
                    onResolveFallbackCover(drama)?.let { path ->
                        resolvedModel = File(path)
                    }
                }
            }

            // Bottom subtle legibility gradient
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xCC09090B))
                        )
                    )
            )

            val chip = badgeText ?: when {
                drama.episodes > 0 -> "${drama.episodes}集"
                drama.category.isNotBlank() -> drama.category
                else -> null
            }
            if (!chip.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xB809090B))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = chip,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = TramaPalette.PureWhite
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = drama.title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 15.sp,
                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (focused) TramaPalette.PureWhite else TramaPalette.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        val subtitle = listOf(drama.category, drama.releaseLabel, drama.heat)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = TramaPalette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
