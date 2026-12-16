package com.poixtig.trama.ui.components

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.AppSettings
import com.poixtig.trama.domain.model.AspectMode
import com.poixtig.trama.domain.model.VideoQualityFormat
import com.poixtig.trama.player.PlaybackController
import com.poixtig.trama.player.PlaybackProgress
import com.poixtig.trama.player.PlaybackUiState
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

private val SPEED_PRESETS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

/**
 * Onda-inspired interactive bottom player dock & upward secondary sub-panels, styled in
 * Trama's Cinema Obsidian monochrome liquid glass palette.
 */
@Composable
fun BoxScope.PlayerOverlayMenu(
    state: PlaybackUiState,
    settings: AppSettings,
    isFavorite: Boolean,
    progressFlow: StateFlow<PlaybackProgress>,
    controller: PlaybackController,
    dockPrimaryFocus: FocusRequester
) {
    val progress by progressFlow.collectAsState()
    val qualityBtnFocus = remember { FocusRequester() }
    val speedBtnFocus = remember { FocusRequester() }
    val aspectBtnFocus = remember { FocusRequester() }
    val subPanelFirstFocus = remember { FocusRequester() }
    var prevSubPanel by remember(state.showMenuDock) { mutableStateOf("") }

    LaunchedEffect(state.showMenuDock, state.activeSubPanel) {
        if (!state.showMenuDock) {
            prevSubPanel = ""
            return@LaunchedEffect
        }
        if (state.activeSubPanel.isNotEmpty()) {
            delay(50L)
            runCatching { subPanelFirstFocus.requestFocus() }
        } else if (prevSubPanel == "quality") {
            delay(50L)
            runCatching { qualityBtnFocus.requestFocus() }
        } else if (prevSubPanel == "speed") {
            delay(50L)
            runCatching { speedBtnFocus.requestFocus() }
        } else if (prevSubPanel == "aspect") {
            delay(50L)
            runCatching { aspectBtnFocus.requestFocus() }
        } else {
            delay(50L)
            runCatching { dockPrimaryFocus.requestFocus() }
        }
        prevSubPanel = state.activeSubPanel
    }

    AnimatedVisibility(
        visible = state.showMenuDock && !state.showEpisodeDrawer,
        enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(200, easing = FastOutSlowInEasing)) { it / 2 },
        exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) +
            slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { it / 2 },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Upward Secondary Sub-Panel (Speed / Aspect)
            AnimatedVisibility(
                visible = state.activeSubPanel.isNotEmpty(),
                enter = fadeIn(tween(150)) + slideInVertically(tween(150)) { it / 3 },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 3 }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tramaLiquidGlassPanel(shape = RoundedCornerShape(20.dp), elevated = true)
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown &&
                                ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN
                            ) {
                                controller.setActiveSubPanel("")
                                true
                            } else {
                                false
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (state.activeSubPanel) {
                        "quality" -> {
                            val effectiveQ = state.effectiveQuality
                            val actualText = if (effectiveQ > 0) {
                                val dimSuffix = if (state.videoWidth > 0 && state.videoHeight > 0) {
                                    " (${state.videoWidth}×${state.videoHeight})"
                                } else {
                                    ""
                                }
                                "当前播放 ${VideoQualityFormat.fullLabel(effectiveQ)}$dimSuffix"
                            } else {
                                "当前画质解析中"
                            }
                            Text(
                                text = "清晰度调节 · $actualText（按返回或下键收起）",
                                color = TramaPalette.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            val options = buildList {
                                add(0)
                                state.availableQualities.forEach { if (it > 0) add(it) }
                                if (state.availableQualities.isEmpty() && effectiveQ > 0) {
                                    add(effectiveQ)
                                }
                            }.distinct()
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                items(options.size) { idx ->
                                    val q = options[idx]
                                    val isSelected = state.preferredQuality == q ||
                                        (state.preferredQuality > 0 && q == 0 && state.preferredQuality !in options)
                                    val label = if (q == 0 && effectiveQ > 0) {
                                        "自动最高 (${VideoQualityFormat.shortLabel(effectiveQ)})"
                                    } else {
                                        VideoQualityFormat.fullLabel(q)
                                    }
                                    DockPill(
                                        label = label,
                                        selected = isSelected,
                                        modifier = if (isSelected || (idx == 0 && state.preferredQuality !in options)) {
                                            Modifier.focusRequester(subPanelFirstFocus)
                                        } else {
                                            Modifier
                                        },
                                        onClick = { controller.setQuality(q) }
                                    )
                                }
                            }
                        }

                        "speed" -> {
                            Text(
                                text = "播放倍速（按返回或下键收起）",
                                color = TramaPalette.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                items(SPEED_PRESETS.size) { idx ->
                                    val sp = SPEED_PRESETS[idx]
                                    val isSelected = kotlin.math.abs(sp - state.speed) < 0.05f
                                    DockPill(
                                        label = PlaybackController.formatSpeed(sp),
                                        selected = isSelected,
                                        modifier = if (isSelected || (idx == 0 && SPEED_PRESETS.none { kotlin.math.abs(it - state.speed) < 0.05f })) {
                                            Modifier.focusRequester(subPanelFirstFocus)
                                        } else {
                                            Modifier
                                        },
                                        onClick = { controller.setSpeed(sp) }
                                    )
                                }
                            }
                        }

                        "aspect" -> {
                            Text(
                                text = "画面比例（按返回或下键收起）",
                                color = TramaPalette.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                val modes = AspectMode.entries
                                items(modes.size) { idx ->
                                    val mode = modes[idx]
                                    val isSelected = settings.resolvedAspectMode == mode
                                    DockPill(
                                        label = mode.label,
                                        selected = isSelected,
                                        modifier = if (isSelected) Modifier.focusRequester(subPanelFirstFocus) else Modifier,
                                        onClick = { controller.setAspectMode(mode) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Primary Liquid Glass Bottom Control Dock
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(22.dp), elevated = true)
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header: Title + Episode + Status + Time
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.drama.title,
                            color = TramaPalette.PureWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        val epNum = state.currentEpisode?.number ?: (state.currentIndex + 1)
                        val infoParts = listOf(
                            "第 $epNum / ${state.episodes.size} 集",
                            state.qualityBadgeText,
                            PlaybackController.formatSpeed(state.speed),
                            state.routeLabel,
                            if (state.preloadedNext) "下一集已无缝就绪" else "",
                            if (!state.isPlaying && !state.isLoading) "已暂停" else ""
                        ).filter { it.isNotBlank() }.joinToString(" · ")
                        Text(
                            text = infoParts,
                            color = TramaPalette.TextSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    Text(
                        text = "${formatDurationMs(progress.positionMs)} / ${formatDurationMs(progress.durationMs)}",
                        color = TramaPalette.PureWhite,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Dual-layer progress bar (buffered + played)
                val dur = progress.durationMs.coerceAtLeast(1L)
                val playFraction = (progress.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val bufFraction = (progress.bufferedMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(bufFraction)
                            .background(Color(0x55FFFFFF))
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(playFraction)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(TramaPalette.AccentLight, TramaPalette.Accent)
                                )
                            )
                    )
                }

                // Single-row interactive control pills
                val epNum = state.currentEpisode?.number ?: (state.currentIndex + 1)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        DockPill(
                            label = if (state.isPlaying) "暂停" else "继续播放",
                            selected = true,
                            modifier = Modifier.focusRequester(dockPrimaryFocus),
                            onClick = { controller.togglePlayPause() }
                        )
                    }
                    item {
                        DockPill(
                            label = "选集 $epNum/${state.episodes.size}",
                            modifier = Modifier.onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_UP) {
                                    controller.setEpisodeDrawerVisible(true); true
                                } else false
                            },
                            onClick = { controller.setEpisodeDrawerVisible(true) }
                        )
                    }
                    item {
                        val qPill = if (state.effectiveQuality > 0) {
                            "画质 ${VideoQualityFormat.shortLabel(state.effectiveQuality)}"
                        } else {
                            "画质 ${VideoQualityFormat.shortLabel(state.preferredQuality)}"
                        }
                        DockPill(
                            label = qPill,
                            selected = state.activeSubPanel == "quality",
                            modifier = Modifier
                                .focusRequester(qualityBtnFocus)
                                .onPreviewKeyEvent { ev ->
                                    if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_UP) {
                                        controller.setActiveSubPanel("quality"); true
                                    } else false
                                },
                            onClick = { controller.setActiveSubPanel("quality") }
                        )
                    }
                    item {
                        DockPill(
                            label = "倍速 ${PlaybackController.formatSpeed(state.speed)}",
                            selected = state.activeSubPanel == "speed",
                            modifier = Modifier
                                .focusRequester(speedBtnFocus)
                                .onPreviewKeyEvent { ev ->
                                    if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_UP) {
                                        controller.setActiveSubPanel("speed"); true
                                    } else false
                                },
                            onClick = { controller.setActiveSubPanel("speed") }
                        )
                    }
                    item {
                        DockPill(
                            label = if (isFavorite) "已追剧" else "追剧",
                            selected = isFavorite,
                            onClick = { controller.toggleFavorite() }
                        )
                    }
                    item {
                        val aspectShort = if (settings.resolvedAspectMode == AspectMode.FILL) "铺满" else "适应"
                        DockPill(
                            label = "画面 $aspectShort",
                            selected = state.activeSubPanel == "aspect",
                            modifier = Modifier.focusRequester(aspectBtnFocus),
                            onClick = { controller.setActiveSubPanel("aspect") }
                        )
                    }
                    if (state.hasAlternativeRoute) {
                        item {
                            DockPill(
                                label = "切换线路",
                                onClick = { controller.switchAlternativeRoute() }
                            )
                        }
                    }
                    item {
                        DockPill(
                            label = if (settings.autoPlayNext) "连播: 开" else "连播: 关",
                            selected = settings.autoPlayNext,
                            onClick = { controller.toggleAutoPlayNext() }
                        )
                    }
                    item {
                        DockPill(
                            label = "从头播放",
                            onClick = { controller.restartEpisode() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DockPill(
    label: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .tramaFocusableGlass(
                shape = RoundedCornerShape(12.dp),
                selected = selected,
                focusScale = 1.04f,
                onFocusChange = { focused = it },
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
        )
    }
}

internal fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", min, sec)
}
