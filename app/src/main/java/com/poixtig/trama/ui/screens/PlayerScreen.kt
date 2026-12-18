package com.poixtig.trama.ui.screens

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material3.Icon
import com.poixtig.trama.ui.components.TramaEmblemLoader
import com.poixtig.trama.ui.components.TramaWaveDotsLoader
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.domain.model.AspectMode
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.player.PlaybackProgress
import com.poixtig.trama.player.PlaybackUiState
import com.poixtig.trama.player.PlayerKeyHandler
import com.poixtig.trama.ui.components.EpisodeGroupedGrid
import com.poixtig.trama.ui.components.PlayerOverlayMenu
import com.poixtig.trama.ui.components.formatDurationMs
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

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
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember(drama.id, initialIndex) {
        container.createPlaybackController(drama, episodes, initialIndex)
    }
    val state by controller.state.collectAsState()
    val settings by container.libraryStore.settings.collectAsState()
    val favorites by container.libraryStore.favorites.collectAsState()
    val isFavorite = favorites.any { it.id == drama.id }

    val rootFocusRequester = remember { FocusRequester() }
    val dockPrimaryFocus = remember { FocusRequester() }
    val drawerFocusRequester = remember { FocusRequester() }
    val errorRetryFocusRequester = remember { FocusRequester() }

    var showExitHint by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    // Strict background lifecycle guard: pause & clear surface on ON_PAUSE / ON_STOP, rebind cleanly on ON_RESUME
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> controller.onPaused()
                Lifecycle.Event.ON_STOP -> controller.onBackgrounded()
                Lifecycle.Event.ON_RESUME -> {
                    if (controller.consumeSurfaceDetached()) {
                        playerViewRef?.let { pv ->
                            pv.player = null
                            pv.player = controller.player
                        }
                    }
                    controller.onForegrounded()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val handleBack = remember(controller, onExit) {
        {
            val cur = controller.state.value
            val curSettings = container.libraryStore.settings.value
            when {
                cur.activeSubPanel.isNotEmpty() -> controller.setActiveSubPanel("")
                cur.showEpisodeDrawer -> controller.setEpisodeDrawerVisible(false)
                cur.showMenuDock -> controller.closeAllOverlays()
                curSettings.backHidesHudFirst && cur.showSeekHud -> controller.hideSeekHud()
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

    // Deterministic focus handoff between full-screen root, bottom dock, and episode drawer
    LaunchedEffect(state.errorMessage, state.isLoading) {
        if (state.errorMessage != null && !state.isLoading) {
            delay(60L)
            runCatching { errorRetryFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(state.showEpisodeDrawer, state.showMenuDock) {
        when {
            state.showEpisodeDrawer -> {
                delay(70L)
                runCatching { drawerFocusRequester.requestFocus() }
            }
            state.showMenuDock -> {
                delay(70L)
                runCatching { dockPrimaryFocus.requestFocus() }
            }
            else -> {
                delay(40L)
                runCatching { rootFocusRequester.requestFocus() }
            }
        }
    }

    val targetResizeMode = if (settings.resolvedAspectMode == AspectMode.FILL) {
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    } else {
        AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyHandler.onKeyEvent(it) }
    ) {
        // Low-RAM (120x213) ambient poster backdrop + cinematic dark vignette
        if (settings.ambientBackdrop && drama.cover.isNotBlank() && (state.isLoading || state.errorMessage != null || !state.isPlaying)) {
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
                    resizeMode = targetResizeMode
                    keepScreenOn = true
                    setKeepContentOnPlayerReset(true)
                    setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    player = controller.player
                    playerViewRef = this
                }
            },
            update = { view ->
                if (view.player != controller.player) {
                    view.player = controller.player
                }
                if (view.resizeMode != targetResizeMode) {
                    view.resizeMode = targetResizeMode
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Initial cold-load only (never shown on preloaded seamless transitions)
        if (state.isLoading && state.errorMessage == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .tramaLiquidGlassPanel(shape = RoundedCornerShape(999.dp))
                        .padding(horizontal = 22.dp, vertical = 12.dp)
                ) {
                    TramaEmblemLoader(size = 28.dp)
                    Text(
                        text = "正在加载第 ${state.currentEpisode?.number ?: (state.currentIndex + 1)} 集...",
                        color = TramaPalette.TextPrimary,
                        fontSize = 14.sp
                    )
                }
            }
        }

        // Non-blocking debounced (>650ms) corner buffering pill: never blocks center frame
        AnimatedVisibility(
            visible = state.showBufferingIndicator && !state.isLoading && state.errorMessage == null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 36.dp, bottom = if (state.showMenuDock) 176.dp else 32.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                TramaWaveDotsLoader(dotSize = 6.dp, spacing = 4.dp)
                Text(
                    text = "缓冲中",
                    color = TramaPalette.TextSecondary,
                    fontSize = 12.sp
                )
            }
        }

        // Subtle 2s top-right episode pill on seamless switch (zero plot obstruction)
        AnimatedVisibility(
            visible = !state.episodeBanner.isNullOrBlank() && !state.showMenuDock && !state.showEpisodeDrawer,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 48.dp, top = 36.dp)
        ) {
            Box(
                modifier = Modifier
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            ) {
                Text(
                    text = state.episodeBanner.orEmpty(),
                    color = TramaPalette.PureWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Error overlay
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
                            text = if (state.hasAlternativeRoute) "按 OK 立即重试 · 按菜单键切换线路" else "按 OK 立即重试 · 返回键退出",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TramaPalette.TextSecondary
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            var retryFocused by remember { mutableStateOf(false) }
                            Box(
                                modifier = Modifier
                                    .focusRequester(errorRetryFocusRequester)
                                    .tramaFocusableGlass(
                                        shape = RoundedCornerShape(12.dp),
                                        selected = true,
                                        onFocusChange = { retryFocused = it },
                                        onClick = { controller.retryCurrent() }
                                    )
                                    .padding(horizontal = 20.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = "重试本集",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (retryFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                )
                            }
                            if (state.hasAlternativeRoute) {
                                var routeFocused by remember { mutableStateOf(false) }
                                Box(
                                    modifier = Modifier
                                        .tramaFocusableGlass(
                                            shape = RoundedCornerShape(12.dp),
                                            onFocusChange = { routeFocused = it },
                                            onClick = { controller.switchAlternativeRoute() }
                                        )
                                        .padding(horizontal = 18.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "切换线路",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (routeFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                    )
                                }
                            }
                            if (state.currentIndex + 1 < state.episodes.size) {
                                var nextFocused by remember { mutableStateOf(false) }
                                Box(
                                    modifier = Modifier
                                        .tramaFocusableGlass(
                                            shape = RoundedCornerShape(12.dp),
                                            onFocusChange = { nextFocused = it },
                                            onClick = { controller.switchEpisodeDelta(+1, bypassThrottle = true) }
                                        )
                                        .padding(horizontal = 18.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "下一集",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (nextFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3.0x long-press boost capsule
        AnimatedVisibility(
            visible = state.isBoostSpeed,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 34.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(999.dp), elevated = true)
                    .border(1.dp, TramaPalette.AccentBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 20.dp, vertical = 9.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = null,
                    tint = TramaPalette.AccentLight,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "3.0x 倍速快进",
                    color = TramaPalette.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
            }
        }

        // Lightweight action toast (speed/favorite/route/auto-play feedback)
        AnimatedVisibility(
            visible = !state.toastMessage.isNullOrBlank(),
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = if (state.isBoostSpeed) 76.dp else 28.dp)
        ) {
            Box(
                modifier = Modifier
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(999.dp), elevated = true)
                    .padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text(
                    text = state.toastMessage.orEmpty(),
                    color = TramaPalette.PureWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Minimal bottom seek bar (LEFT/RIGHT only, zero clutter)
        MinimalSeekBarOverlay(
            state = state,
            progressFlow = controller.progress
        )

        // Onda-inspired interactive bottom control dock + upward secondary sub-panels
        PlayerOverlayMenu(
            state = state,
            settings = settings,
            isFavorite = isFavorite,
            progressFlow = controller.progress,
            controller = controller,
            dockPrimaryFocus = dockPrimaryFocus
        )

        // Double-back exit hint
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

        // Right-side 30-episode grouped selector drawer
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
                    .width(420.dp)
                    .fillMaxHeight()
                    .focusGroup()
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(24.dp), elevated = true)
                    .padding(22.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "选集 (${state.episodes.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = TramaPalette.PureWhite
                    )
                    Text(
                        text = "第 ${state.currentEpisode?.number ?: (state.currentIndex + 1)} 集",
                        fontSize = 13.sp,
                        color = TramaPalette.TextSecondary
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                EpisodeGroupedGrid(
                    episodes = state.episodes,
                    currentIndex = state.currentIndex,
                    watchedUpToIndex = state.currentIndex - 1,
                    columns = 5,
                    pageSize = 25,
                    onSelectIndex = { controller.selectEpisode(it) },
                    firstItemFocusRequester = drawerFocusRequester,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.MinimalSeekBarOverlay(
    state: PlaybackUiState,
    progressFlow: StateFlow<PlaybackProgress>
) {
    val progress by progressFlow.collectAsState()
    AnimatedVisibility(
        visible = state.showSeekHud && !state.showMenuDock && !state.showEpisodeDrawer,
        enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 2 },
        exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it / 2 },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = 36.dp, vertical = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .tramaLiquidGlassPanel(shape = RoundedCornerShape(18.dp), elevated = true)
                .padding(horizontal = 22.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val epNum = state.currentEpisode?.number ?: (state.currentIndex + 1)
                Text(
                    text = "${state.drama.title} · 第 $epNum 集",
                    color = TramaPalette.PureWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (state.seekDeltaLabel.isNotBlank()) {
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = state.seekDeltaLabel,
                        color = TramaPalette.AccentLight,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "${formatDurationMs(progress.positionMs)} / ${formatDurationMs(progress.durationMs)}",
                    color = TramaPalette.PureWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            val dur = progress.durationMs.coerceAtLeast(1L)
            val fraction = (progress.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val bufFraction = (progress.bufferedMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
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
                        .fillMaxWidth(fraction)
                        .background(
                            Brush.horizontalGradient(
                                listOf(TramaPalette.AccentLight, TramaPalette.Accent)
                            )
                        )
                )
            }
        }
    }
}
