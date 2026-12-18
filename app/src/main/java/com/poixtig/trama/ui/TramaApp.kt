package com.poixtig.trama.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import com.poixtig.trama.ui.components.TramaEmblemLoader
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.domain.model.WatchProgress
import com.poixtig.trama.ui.components.NavTab
import com.poixtig.trama.ui.components.SidebarNav
import com.poixtig.trama.ui.components.TramaExitConfirmDialog
import com.poixtig.trama.ui.components.UpdateDialog
import com.poixtig.trama.ui.screens.CategoryScreen
import com.poixtig.trama.ui.screens.DetailScreen
import com.poixtig.trama.ui.screens.DiagnosticsScreen
import com.poixtig.trama.ui.screens.HomeScreen
import com.poixtig.trama.ui.screens.LibraryScreen
import com.poixtig.trama.ui.screens.PlayerScreen
import com.poixtig.trama.ui.screens.RankingScreen
import com.poixtig.trama.ui.screens.SearchScreen
import com.poixtig.trama.ui.screens.SearchUiState
import com.poixtig.trama.ui.screens.SettingsScreen
import com.poixtig.trama.ui.theme.LocalReduceMotion
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel
import com.poixtig.trama.updater.UpdateCheckResult
import com.poixtig.trama.updater.UpdateInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private sealed interface TramaRoute {
    data object Main : TramaRoute
    data object Diagnostics : TramaRoute
    data class Detail(val drama: Drama) : TramaRoute
    data class Player(
        val drama: Drama,
        val episodes: List<Episode>,
        val initialIndex: Int
    ) : TramaRoute
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TramaApp(
    container: TramaContainer,
    onExitApp: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val reduceMotion = LocalReduceMotion.current
    val appSettings by container.libraryStore.settings.collectAsState()
    var activeTab by rememberSaveable { mutableStateOf(NavTab.HOME) }
    var savedPlayingDramaId by rememberSaveable { mutableStateOf("") }
    var route by remember { mutableStateOf<TramaRoute>(TramaRoute.Main) }
    var lastDetail by remember { mutableStateOf<TramaRoute.Detail?>(null) }
    var lastPlayer by remember { mutableStateOf<TramaRoute.Player?>(null) }
    var coreReady by remember { mutableStateOf(false) }
    var initError by remember { mutableStateOf<String?>(null) }
    var initAttempt by remember { mutableIntStateOf(0) }
    val initRetryFocus = remember { FocusRequester() }
    var pendingUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var showExitDialog by remember { mutableStateOf(false) }
    var quickResumeMessage by remember { mutableStateOf<String?>(null) }
    var quickResumeJob by remember { mutableStateOf<Job?>(null) }
    var isMainFocused by remember { mutableStateOf(false) }

    LaunchedEffect(route) {
        savedPlayingDramaId = (route as? TramaRoute.Player)?.drama?.id.orEmpty()
    }

    // Hoisted search state survives Detail/Player navigation roundtrips
    val searchUiState = remember { SearchUiState() }

    // Isolated per-tab FocusRequesters prevent AnimatedContent focus collisions
    val sidebarFocusRequester = remember { FocusRequester() }
    val tabFocusMap = remember { NavTab.entries.associateWith { FocusRequester() } }
    val activeContentFocusRequester = tabFocusMap.getValue(activeTab)

    fun restoreMainFocus() {
        val ok = runCatching { activeContentFocusRequester.requestFocus(); true }.getOrDefault(false)
        if (!ok) {
            runCatching { sidebarFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(initAttempt) {
        initError = null
        coreReady = false
        val t0 = android.os.SystemClock.elapsedRealtime()
        runCatching {
            container.dramaRepository.initialize(
                dataDirPath = container.coreDataDir(),
                bundledUpstreamJson = container.readBundledUpstreamConfig()
            )
        }.onSuccess {
            val elapsed = android.os.SystemClock.elapsedRealtime() - t0
            TramaDiagnostics.recordCoreInit(elapsed)
            coreReady = true
            TramaDiagnostics.info("APP", "红果核心初始化完成 (${elapsed}ms)，进入主页")
        }.onFailure { err ->
            TramaDiagnostics.error("APP", "红果核心初始化失败", err)
            initError = err.message ?: "红果原生核心初始化失败"
        }
    }

    LaunchedEffect(initError, route) {
        if (initError != null && route is TramaRoute.Main) {
            delay(70L)
            runCatching { initRetryFocus.requestFocus() }
        }
    }

    LaunchedEffect(coreReady) {
        if (!coreReady) return@LaunchedEffect
        delay(90L)
        restoreMainFocus()
        val res = container.updateChecker.checkForUpdate()
        if (res is UpdateCheckResult.Available) {
            pendingUpdate = res.info
        }
    }

    val mainInteractive = coreReady && route is TramaRoute.Main && pendingUpdate == null && !showExitDialog
    val detailInteractive = route is TramaRoute.Detail && pendingUpdate == null && !showExitDialog
    val diagInteractive = route is TramaRoute.Diagnostics && pendingUpdate == null && !showExitDialog
    val playerInteractive = route is TramaRoute.Player && pendingUpdate == null && !showExitDialog

    // Deterministically restore focus whenever returning to Main from Detail/Diagnostics/Dialogs
    LaunchedEffect(mainInteractive) {
        if (mainInteractive) {
            delay(90L)
            if (!isMainFocused) {
                restoreMainFocus()
            }
        }
    }

    BackHandler(enabled = true) {
        when {
            showExitDialog -> showExitDialog = false
            pendingUpdate != null -> pendingUpdate = null
            quickResumeMessage != null -> {
                quickResumeJob?.cancel()
                quickResumeJob = null
                quickResumeMessage = null
            }
            route is TramaRoute.Player -> {
                val d = (route as TramaRoute.Player).drama
                val det = TramaRoute.Detail(d)
                lastDetail = det
                route = det
            }
            route is TramaRoute.Detail -> route = TramaRoute.Main
            route is TramaRoute.Diagnostics -> route = TramaRoute.Main
            activeTab != NavTab.HOME -> activeTab = NavTab.HOME
            else -> showExitDialog = true
        }
    }

    val openDrama: (Drama) -> Unit = { drama ->
        TramaDiagnostics.info("NAV", "进入详情页: 《${drama.title}》(id=${drama.id}, episodes=${drama.episodes})")
        val det = TramaRoute.Detail(drama)
        lastDetail = det
        route = det
    }

    // Short-drama express resume from Watch History: single-flight with route guard
    val quickResumeDrama: (WatchProgress) -> Unit = { progress ->
        quickResumeJob?.cancel()
        quickResumeJob = scope.launch {
            quickResumeMessage = "正在续播《${progress.drama.title}》第 ${progress.episodeNumber} 集..."
            runCatching { container.dramaRepository.detail(progress.drama, forceRefresh = false) }
                .onSuccess { loaded ->
                    if (!isActive || route !is TramaRoute.Main) return@onSuccess
                    quickResumeMessage = null
                    if (loaded.episodes.isNotEmpty()) {
                        val idx = loaded.episodes.indexOfFirst { it.number == progress.episodeNumber }.coerceAtLeast(0)
                        lastDetail = TramaRoute.Detail(loaded.drama)
                        val playerRoute = TramaRoute.Player(loaded.drama, loaded.episodes, idx)
                        lastPlayer = playerRoute
                        route = playerRoute
                    } else {
                        openDrama(progress.drama)
                    }
                }
                .onFailure {
                    if (!isActive || route !is TramaRoute.Main) return@onFailure
                    quickResumeMessage = null
                    openDrama(progress.drama)
                }
        }
    }

    LaunchedEffect(coreReady) {
        if (!coreReady || savedPlayingDramaId.isEmpty() || route !is TramaRoute.Main) return@LaunchedEffect
        val recoverId = savedPlayingDramaId
        savedPlayingDramaId = ""
        val prog = container.libraryStore.getProgress(recoverId)
        if (prog != null) {
            TramaDiagnostics.info("APP", "进程恢复：自动续播《${prog.drama.title}》第 ${prog.episodeNumber} 集")
            quickResumeDrama(prog)
        }
    }

    val enterTransition = if (reduceMotion) {
        fadeIn(tween(80))
    } else {
        fadeIn(tween(220, easing = FastOutSlowInEasing)) +
            scaleIn(tween(220, easing = FastOutSlowInEasing), initialScale = 0.96f)
    }
    val exitTransition = if (reduceMotion) {
        fadeOut(tween(60))
    } else {
        fadeOut(tween(180, easing = FastOutSlowInEasing)) +
            scaleOut(tween(180, easing = FastOutSlowInEasing), targetScale = 0.96f)
    }

    val ambientCanvas = Brush.verticalGradient(
        colors = listOf(Color(0xFF14141A), TramaPalette.ObsidianBg, Color(0xFF060608))
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ambientCanvas)
            .onPreviewKeyEvent { ev ->
                // Global focus recovery safety net: if Main is active but focus ever drifted away,
                // rescue focus immediately on any D-pad press so remote never feels dead.
                if (mainInteractive && !isMainFocused && ev.type == KeyEventType.KeyDown) {
                    val code = ev.nativeKeyEvent.keyCode
                    if (code == AndroidKeyEvent.KEYCODE_DPAD_UP ||
                        code == AndroidKeyEvent.KEYCODE_DPAD_DOWN ||
                        code == AndroidKeyEvent.KEYCODE_DPAD_LEFT ||
                        code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT ||
                        code == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                        code == AndroidKeyEvent.KEYCODE_ENTER
                    ) {
                        restoreMainFocus()
                        return@onPreviewKeyEvent true
                    }
                }
                false
            }
    ) {
        when {
            initError != null && route !is TramaRoute.Diagnostics -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .tramaLiquidGlassPanel(shape = RoundedCornerShape(24.dp), elevated = true)
                            .padding(horizontal = 40.dp, vertical = 32.dp)
                    ) {
                        Text(
                            text = "红果核心初始化失败",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = TramaPalette.PureWhite
                        )
                        Text(
                            text = initError.orEmpty(),
                            fontSize = 14.sp,
                            color = TramaPalette.TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            var retryFocused by remember { mutableStateOf(false) }
                            Box(
                                modifier = Modifier
                                    .focusRequester(initRetryFocus)
                                    .tramaFocusableGlass(
                                        shape = RoundedCornerShape(14.dp),
                                        selected = true,
                                        onFocusChange = { retryFocused = it },
                                        onClick = { initAttempt++ }
                                    )
                                    .padding(horizontal = 24.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = "重新初始化",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (retryFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                )
                            }

                            var diagFocused by remember { mutableStateOf(false) }
                            Box(
                                modifier = Modifier
                                    .tramaFocusableGlass(
                                        shape = RoundedCornerShape(14.dp),
                                        onFocusChange = { diagFocused = it },
                                        onClick = { route = TramaRoute.Diagnostics }
                                    )
                                    .padding(horizontal = 22.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = "查看诊断日志",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (diagFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                )
                            }
                        }
                    }
                }
            }

            !coreReady && route is TramaRoute.Diagnostics -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusGroup()
                ) {
                    DiagnosticsScreen(onBack = { route = TramaRoute.Main })
                }
            }

            !coreReady -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        TramaEmblemLoader(size = 52.dp)
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(text = "正在启动红果核心...", fontSize = 14.sp, color = TramaPalette.TextSecondary)
                    }
                }
            }

            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (appSettings.overscanPadding) {
                                Modifier.padding(horizontal = 24.dp, vertical = 14.dp)
                            } else {
                                Modifier
                            }
                        )
                        .onFocusChanged { isMainFocused = it.hasFocus }
                        .focusProperties {
                            enter = { if (mainInteractive) FocusRequester.Default else FocusRequester.Cancel }
                        }
                ) {
                    SidebarNav(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                        sidebarFocusRequester = sidebarFocusRequester,
                        contentFocusRequester = activeContentFocusRequester
                    )

                    Box(modifier = Modifier.weight(1f)) {
                        AnimatedContent(
                            targetState = activeTab,
                            transitionSpec = {
                                if (reduceMotion) {
                                    fadeIn(tween(70)) togetherWith fadeOut(tween(50))
                                } else {
                                    (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                                        slideInVertically(tween(180, easing = FastOutSlowInEasing)) { it / 28 }) togetherWith
                                        fadeOut(tween(110, easing = FastOutSlowInEasing))
                                }
                            },
                            label = "trama_tab_switch"
                        ) { tab ->
                            val tabFocus = tabFocusMap.getValue(tab)
                            when (tab) {
                                NavTab.HOME -> HomeScreen(
                                    repository = container.dramaRepository,
                                    coreReady = coreReady,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = tabFocus,
                                    leftExitFocusRequester = sidebarFocusRequester,
                                    libraryStore = container.libraryStore,
                                    onQuickResume = quickResumeDrama
                                )

                                NavTab.RANKING -> RankingScreen(
                                    repository = container.dramaRepository,
                                    coreReady = coreReady,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = tabFocus,
                                    leftExitFocusRequester = sidebarFocusRequester
                                )

                                NavTab.CATEGORY -> CategoryScreen(
                                    repository = container.dramaRepository,
                                    coreReady = coreReady,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = tabFocus,
                                    leftExitFocusRequester = sidebarFocusRequester
                                )

                                NavTab.SEARCH -> SearchScreen(
                                    repository = container.dramaRepository,
                                    libraryStore = container.libraryStore,
                                    uiState = searchUiState,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = tabFocus,
                                    leftExitFocusRequester = sidebarFocusRequester
                                )

                                NavTab.LIBRARY -> LibraryScreen(
                                    repository = container.dramaRepository,
                                    libraryStore = container.libraryStore,
                                    onOpenDrama = openDrama,
                                    onQuickResumeDrama = quickResumeDrama,
                                    firstFocusRequester = tabFocus,
                                    leftExitFocusRequester = sidebarFocusRequester
                                )

                                NavTab.SETTINGS -> SettingsScreen(
                                    container = container,
                                    onOpenDiagnostics = {
                                        TramaDiagnostics.info("NAV", "进入运行日志与崩溃报告页")
                                        route = TramaRoute.Diagnostics
                                    },
                                    onUpdateAvailable = { pendingUpdate = it },
                                    firstFocusRequester = tabFocus,
                                    leftExitFocusRequester = sidebarFocusRequester
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = route is TramaRoute.Detail,
                    enter = enterTransition,
                    exit = exitTransition
                ) {
                    lastDetail?.let { current ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .focusGroup()
                                .focusProperties {
                                    enter = { if (detailInteractive) FocusRequester.Default else FocusRequester.Cancel }
                                }
                        ) {
                            DetailScreen(
                                drama = current.drama,
                                repository = container.dramaRepository,
                                libraryStore = container.libraryStore,
                                isInteractive = detailInteractive,
                                onPlay = { d, eps, idx ->
                                    TramaDiagnostics.info("NAV", "起播《${d.title}》第 ${eps.getOrNull(idx)?.number ?: (idx + 1)} 集")
                                    val p = TramaRoute.Player(d, eps, idx)
                                    lastPlayer = p
                                    route = p
                                },
                                onBack = { route = TramaRoute.Main }
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = route is TramaRoute.Diagnostics,
                    enter = enterTransition,
                    exit = exitTransition
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .focusGroup()
                            .focusProperties {
                                enter = { if (diagInteractive) FocusRequester.Default else FocusRequester.Cancel }
                            }
                    ) {
                        DiagnosticsScreen(onBack = { route = TramaRoute.Main })
                    }
                }

                AnimatedVisibility(
                    visible = route is TramaRoute.Player,
                    enter = enterTransition,
                    exit = exitTransition
                ) {
                    lastPlayer?.let { current ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .focusGroup()
                                .focusProperties {
                                    enter = { if (playerInteractive) FocusRequester.Default else FocusRequester.Cancel }
                                }
                        ) {
                            PlayerScreen(
                                container = container,
                                drama = current.drama,
                                episodes = current.episodes,
                                initialIndex = current.initialIndex,
                                onExit = {
                                    val det = TramaRoute.Detail(current.drama)
                                    lastDetail = det
                                    route = det
                                }
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !quickResumeMessage.isNullOrBlank(),
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 36.dp)
        ) {
            Box(
                modifier = Modifier
                    .tramaLiquidGlassPanel(shape = RoundedCornerShape(999.dp), elevated = true)
                    .padding(horizontal = 22.dp, vertical = 10.dp)
            ) {
                Text(
                    text = quickResumeMessage.orEmpty(),
                    color = TramaPalette.PureWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        pendingUpdate?.let { info ->
            UpdateDialog(
                info = info,
                updateChecker = container.updateChecker,
                onDismiss = { pendingUpdate = null }
            )
        }

        if (showExitDialog) {
            TramaExitConfirmDialog(
                onDismiss = { showExitDialog = false },
                onConfirmExit = {
                    showExitDialog = false
                    onExitApp()
                }
            )
        }
    }
}
