package com.poixtig.trama.ui.screens

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.player.PlaybackProgress
import com.poixtig.trama.player.PlaybackUiState
import com.poixtig.trama.player.PlayerKeyHandler
import com.poixtig.trama.ui.components.EpisodeGroupedGrid
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    container: TramaContainer,
    drama: Drama,
    episodes: List<Episode>,
    initialIndex: Int,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val controller = remember(drama.id, initialIndex) {
        container.createPlaybackController(drama, episodes, initialIndex)
    }
    val state by controller.state.collectAsState()
    val settings by container.libraryStore.settings.collectAsState()
    val focusRequester = remember { FocusRequester() }
    val drawerFocusRequester = remember { FocusRequester() }
    var showExitHint by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    val handleBack = remember(controller, onExit) {
        {
            val cur = controller.state.value
            val curSettings = container.libraryStore.settings.value
            when {
                cur.showEpisodeDrawer -> controller.setEpisodeDrawerVisible(false)
                curSettings.backHidesHudFirst && cur.showHud -> controller.hideHud()
                cur.errorMessage != null -> onExit()
                else -> {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressMs < 2_200L) {
                        onExit()
                    } else {
                        lastBackPressMs = now
                        showExitHint = true
                    }
                }
            }
        }
    }
    val keyHandler = remember(controller, handleBack) { PlayerKeyHandler(controller, handleBack) }

    BackHandler(enabled = true) { handleBack() }

    LaunchedEffect(showExitHint) {
        if (showExitHint) {
            delay(2_200L)
            showExitHint = false
        }
    }

    DisposableEffect(controller) {
        onDispose { controller.release() }
    }

    LaunchedEffect(state.showEpisodeDrawer) {
        if (state.showEpisodeDrawer) {
            delay(80L)
            runCatching { drawerFocusRequester.requestFocus() }
        } else {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { keyHandler.onKeyEvent(it) }
    ) {
        // Low-RAM (120x213) ambient poster backdrop + cinematic dark vignette (zero GPU blur stall)
        if (settings.ambientBackdrop && drama.cover.isNotBlank()) {
            val ambientReq = remember(drama.cover) {
                ImageRequest.Builder(context)
                    .data(drama.cover)
                    .size(Size(120, 213))
                    .build()
            }
            AsyncImage(
                model = ambientReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(0.24f)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0x5509090B), Color(0xE8060608))
                        )
                    )
            )
        }

        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    keepScreenOn = true
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    player = controller.player
                }
            },
            update = { view ->
                if (view.player != controller.player) {
                    view.player = controller.player
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (state.isLoading || state.isBuffering) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .tramaLiquidGlassPanel(shape = RoundedCornerShape(20.dp))
                        .padding(horizontal = 28.dp, vertical = 20.dp)
                ) {
                    CircularProgressIndicator(color = TramaPalette.PureWhite)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (state.isLoading) {
                            "正在加载第 ${state.currentEpisode?.number ?: (state.currentIndex + 1)} 集..."
                        } else {
                            "正在缓冲视频..."
                        },
                        color = TramaPalette.TextPrimary,
                        fontSize = 15.sp
                    )
                }
            }
        }

        state.errorMessage?.let { msg ->
            if (!state.isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xB309090B)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .tramaLiquidGlassPanel(shape = RoundedCornerShape(22.dp), elevated = true)
                            .padding(horizontal = 36.dp, vertical = 26.dp)
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.titleLarge,
                            color = TramaPalette.PureWhite
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "按 确认键(OK) 重试 · 按 上/下 切换分集 · 按 返回键 退出",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TramaPalette.TextSecondary
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = state.isBoostSpeed,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 28.dp)
        ) {
            Box(
                modifier = Modifier
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(22.dp), elevated = true)
                    .padding(horizontal = 20.dp, vertical = 9.dp)
            ) {
                Text(
                    text = "3.0x 快进中",
                    color = TramaPalette.PureWhite,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
            }
        }

        // Floating Liquid Glass HUD (shown only on user pause, seek, or MENU; slides aside when episode drawer opens)
        val hudEndPadding by animateDpAsState(
            targetValue = if (state.showEpisodeDrawer) 476.dp else 36.dp,
            animationSpec = tween(200, easing = FastOutSlowInEasing),
            label = "hud_end_padding"
        )
        AnimatedVisibility(
            visible = state.showHud,
            enter = fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 2 },
            exit = fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 36.dp, end = hudEndPadding, top = 24.dp, bottom = 24.dp)
        ) {
            PlayerHudCapsule(
                state = state,
                progressFlow = controller.progress
            )
        }

        AnimatedVisibility(
            visible = showExitHint,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.92f) +
                slideInVertically(tween(180, easing = FastOutSlowInEasing)) { it / 3 },
            exit = fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                scaleOut(tween(150, easing = FastOutSlowInEasing), targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 44.dp)
        ) {
            Box(
                modifier = Modifier
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(24.dp), elevated = true)
                    .padding(horizontal = 24.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "再按一次返回键退出播放",
                    color = TramaPalette.PureWhite,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp
                )
            }
        }

        AnimatedVisibility(
            visible = state.showEpisodeDrawer,
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .width(440.dp)
                    .fillMaxHeight()
                    .focusGroup()
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(24.dp), elevated = true)
                    .padding(24.dp)
            ) {
                Text(
                    text = "选集 (${state.episodes.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = TramaPalette.PureWhite
                )
                Spacer(modifier = Modifier.height(14.dp))
                EpisodeGroupedGrid(
                    episodes = state.episodes,
                    currentIndex = state.currentIndex,
                    columns = 5,
                    onSelectIndex = { controller.selectEpisode(it) },
                    firstItemFocusRequester = drawerFocusRequester,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun PlayerHudCapsule(
    state: PlaybackUiState,
    progressFlow: StateFlow<PlaybackProgress>
) {
    val progress by progressFlow.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tramaLiquidGlassPanel(shape = RoundedCornerShape(22.dp), elevated = true)
            .padding(horizontal = 28.dp, vertical = 20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column {
                Text(
                    text = state.drama.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = TramaPalette.PureWhite
                )
                Spacer(modifier = Modifier.height(4.dp))
                val epNum = state.currentEpisode?.number ?: (state.currentIndex + 1)
                val infoParts = listOf(
                    "第 $epNum / ${state.episodes.size} 集",
                    "${state.speed}x",
                    state.routeLabel,
                    if (state.preloadedNext) "下一集已预载" else "",
                    if (!state.isPlaying && !state.isLoading) "已暂停" else ""
                ).filter { it.isNotBlank() }.joinToString(" · ")
                Text(
                    text = infoParts,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TramaPalette.TextSecondary
                )
            }

            Text(
                text = "上下切集 · 长按右键 3x · 菜单键选集",
                style = MaterialTheme.typography.labelMedium,
                color = TramaPalette.TextSecondary
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        val fraction = if (progress.durationMs > 0L) {
            (progress.positionMs.toFloat() / progress.durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f

        LinearProgressIndicator(
            progress = { fraction },
            color = TramaPalette.PureWhite,
            trackColor = Color(0x3DFFFFFF),
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTimeMs(progress.positionMs),
                style = MaterialTheme.typography.labelMedium,
                color = TramaPalette.TextPrimary
            )
            Text(
                text = formatTimeMs(progress.durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = TramaPalette.TextSecondary
            )
        }
    }
}

private fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", min, sec)
}
