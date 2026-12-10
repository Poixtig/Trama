package com.poixtig.trama.ui.components

import android.view.KeyEvent as AndroidKeyEvent
import android.view.SoundEffectConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.ui.theme.LocalReduceMotion
import com.poixtig.trama.ui.theme.TramaPalette
import java.io.File

/**
 * 9:16 short-drama poster card with exact TV pixel downsampling (260x380 RGB_565),
 * crisp rim highlight, automatic Go HEIF cover fallback, single-node D-Pad focus,
 * and native TV sound feedback.
 */
@Composable
fun DramaPosterCard(
    drama: Drama,
    badgeText: String? = null,
    onResolveFallbackCover: (suspend (Drama) -> String?)? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val reduceMotion = LocalReduceMotion.current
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
        targetValue = if (focused && !reduceMotion) 1.045f else 1.0f,
        animationSpec = tween(if (reduceMotion) 60 else 140),
        label = "poster_scale"
    )
    val rimTop by animateColorAsState(
        targetValue = if (focused) TramaPalette.PureWhite else Color(0x45FFFFFF),
        animationSpec = tween(if (reduceMotion) 60 else 140),
        label = "poster_rim_top"
    )
    val rimBottom by animateColorAsState(
        targetValue = if (focused) Color(0xCCFFFFFF) else Color(0x16FFFFFF),
        animationSpec = tween(if (reduceMotion) 60 else 140),
        label = "poster_rim_bottom"
    )

    val imageRequest = remember(resolvedModel) {
        ImageRequest.Builder(context)
            .data(resolvedModel)
            .size(Size(260, 380))
            .crossfade(140)
            .build()
    }

    var longPressTriggered by remember(drama.id) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (onLongClick != null) {
                    Modifier.onPreviewKeyEvent { event ->
                        val native = event.nativeKeyEvent
                        val isSelect = native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                            native.keyCode == AndroidKeyEvent.KEYCODE_ENTER
                        if (!isSelect) return@onPreviewKeyEvent false
                        when (event.type) {
                            KeyEventType.KeyDown -> {
                                if (native.repeatCount >= 4 && !longPressTriggered) {
                                    longPressTriggered = true
                                    view.playSoundEffect(SoundEffectConstants.CLICK)
                                    onLongClick()
                                    true
                                } else {
                                    longPressTriggered
                                }
                            }
                            KeyEventType.KeyUp -> {
                                if (longPressTriggered) {
                                    longPressTriggered = false
                                    true
                                } else {
                                    false
                                }
                            }
                            else -> false
                        }
                    }
                } else {
                    Modifier
                }
            )
            .onFocusChanged { state ->
                val nowFocused = state.isFocused || state.hasFocus
                if (focused != nowFocused) {
                    focused = nowFocused
                    if (nowFocused) {
                        view.playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT)
                    }
                }
            }
            .clickable(onClick = {
                view.playSoundEffect(SoundEffectConstants.CLICK)
                onClick()
            })
    ) {
        val cardShape = RoundedCornerShape(16.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .clip(cardShape)
                .background(TramaPalette.SurfaceCard)
                .border(
                    width = if (focused) 2.5.dp else 1.dp,
                    brush = Brush.verticalGradient(listOf(rimTop, rimBottom)),
                    shape = cardShape
                )
        ) {
            AsyncImage(
                model = imageRequest,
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

            // Soft top glass sheen + bottom legibility vignette
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color(0x18FFFFFF),
                                0.25f to Color.Transparent,
                                0.72f to Color.Transparent,
                                1.0f to Color(0xCC09090B)
                            )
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
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xB8111116))
                        .border(0.75.dp, Color(0x38FFFFFF), RoundedCornerShape(9.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = chip,
                        fontSize = 12.sp,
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
