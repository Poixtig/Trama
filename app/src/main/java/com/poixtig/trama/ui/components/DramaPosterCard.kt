package com.poixtig.trama.ui.components

import android.view.KeyEvent as AndroidKeyEvent
import android.view.SoundEffectConstants
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.ui.theme.LocalReduceMotion
import com.poixtig.trama.ui.theme.TramaMotion
import com.poixtig.trama.ui.theme.TramaPalette

private val FOCUS_RIM_BRUSH = Brush.verticalGradient(
    listOf(TramaPalette.FocusWhite, TramaPalette.AccentLight, TramaPalette.Accent)
)
private val UNFOCUSED_RIM_BRUSH = Brush.verticalGradient(
    listOf(Color(0x38FFFFFF), Color(0x14FFFFFF))
)
private val POSTER_VIGNETTE_BRUSH = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to Color(0x14FFFFFF),
        0.18f to Color.Transparent,
        0.62f to Color.Transparent,
        1.0f to Color(0xD80B0D12)
    )
)
private val TITLE_NOISE_REGEX = Regex("""[（(\[【][^）)\]】]*(全集|完结|热播|免费|高清|独播|新剧|大结局)[^）)\]】]*[）)\]】]""")

fun cleanDramaTitle(raw: String): String {
    val cleaned = raw.replace(TITLE_NOISE_REGEX, "").trim()
    return cleaned.ifBlank { raw.trim() }
}

/**
 * Cinema-grade 2:3 short-drama poster card:
 * - Tames loud Hongguo covers with gallery-framing top sheen + deep obsidian bottom vignette
 * - Strips marketing fluff brackets from titles and keeps metadata restrained outside the frame
 * - Zero-allocation static Brushes + GPU-only graphicsLayer focus scale (1.06x, 150ms)
 * - Optional 3dp bottom tangerine progress bar for "Continue Watching" rows
 */
@Composable
fun DramaPosterCard(
    drama: Drama,
    repository: DramaRepository,
    badgeText: String? = null,
    subtitleOverride: String? = null,
    progressRatio: Float? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    leftExitFocusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val reduceMotion = LocalReduceMotion.current
    var focused by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (focused && !reduceMotion) 1.06f else 1.0f,
        animationSpec = tween(
            durationMillis = if (reduceMotion) TramaMotion.FOCUS_REDUCED_MS else TramaMotion.FOCUS_MS,
            easing = FastOutSlowInEasing
        ),
        label = "poster_scale"
    )

    val displayTitle = remember(drama.title) { cleanDramaTitle(drama.title) }
    var longPressTriggered by remember(drama.id) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(
                if (leftExitFocusRequester != null) {
                    Modifier.focusProperties { left = leftExitFocusRequester }
                } else {
                    Modifier
                }
            )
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
                        onFocused?.invoke()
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
                .aspectRatio(2f / 3f)
                .clip(cardShape)
                .background(TramaPalette.SurfaceCard)
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    brush = if (focused) FOCUS_RIM_BRUSH else UNFOCUSED_RIM_BRUSH,
                    shape = cardShape
                )
        ) {
            TramaCoverImage(
                drama = drama,
                repository = repository,
                widthPx = 260,
                heightPx = 380,
                contentDescription = displayTitle,
                modifier = Modifier.fillMaxSize()
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(POSTER_VIGNETTE_BRUSH)
            )

            val chip = badgeText ?: when {
                focused && drama.episodes > 0 -> "${drama.episodes}集"
                drama.episodes > 0 -> "${drama.episodes}集"
                else -> null
            }
            if (!chip.isNullOrBlank() && (focused || badgeText != null)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xC810131A))
                        .border(0.75.dp, if (focused) TramaPalette.AccentBorder else Color(0x28FFFFFF), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = chip,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (focused) TramaPalette.AccentText else TramaPalette.TextPrimary
                    )
                }
            }

            if (progressRatio != null) {
                val safeProgress = progressRatio.coerceIn(0.04f, 1f)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color(0x55FFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(safeProgress)
                            .fillMaxHeight()
                            .background(TramaPalette.Accent)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = displayTitle,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (focused) TramaPalette.TextPrimary else Color(0xFFD0D5DF),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        val subtitle = subtitleOverride
            ?: listOf(drama.category, drama.releaseLabel, drama.heat)
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                color = TramaPalette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
