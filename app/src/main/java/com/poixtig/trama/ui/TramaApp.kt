package com.poixtig.trama.ui

import android.widget.Toast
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.Episode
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
import com.poixtig.trama.ui.screens.SettingsScreen
import com.poixtig.trama.ui.theme.LocalReduceMotion
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.updater.UpdateCheckResult
import com.poixtig.trama.updater.UpdateInfo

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
    val context = LocalContext.current
    val reduceMotion = LocalReduceMotion.current
    var activeTab by remember { mutableStateOf(NavTab.HOME) }
    var route by remember { mutableStateOf<TramaRoute>(TramaRoute.Main) }
    var lastDetail by remember { mutableStateOf<TramaRoute.Detail?>(null) }
    var lastPlayer by remember { mutableStateOf<TramaRoute.Player?>(null) }
    var coreReady by remember { mutableStateOf(false) }
    var initError by remember { mutableStateOf<String?>(null) }
    var pendingUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var showExitDialog by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    val sidebarFocusRequester = remember { FocusRequester() }
    val contentFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching {
            container.dramaRepository.initialize(
                dataDirPath = container.coreDataDir(),
                bundledUpstreamJson = container.readBundledUpstreamConfig()
            )
        }.onSuccess {
            coreReady = true
            TramaDiagnostics.info("APP", "红果核心初始化完成，进入主页")
        }.onFailure { err ->
            TramaDiagnostics.error("APP", "红果核心初始化失败", err)
            initError = err.message ?: "红果原生核心初始化失败"
        }
    }

    LaunchedEffect(coreReady) {
        if (!coreReady) return@LaunchedEffect
        val res = container.updateChecker.checkForUpdate()
        if (res is UpdateCheckResult.Available) {
            pendingUpdate = res.info
        }
    }

    BackHandler(enabled = true) {
        when {
            showExitDialog -> showExitDialog = false
            pendingUpdate != null -> pendingUpdate = null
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

    val mainInteractive = route is TramaRoute.Main && pendingUpdate == null
    val detailInteractive = route is TramaRoute.Detail && pendingUpdate == null
    val diagInteractive = route is TramaRoute.Diagnostics && pendingUpdate == null
    val playerInteractive = route is TramaRoute.Player && pendingUpdate == null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ambientCanvas)
    ) {
        when {
            initError != null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = initError.orEmpty(), color = TramaPalette.TextPrimary)
                }
            }

            !coreReady -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = TramaPalette.PureWhite)
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(text = "正在启动红果核心...", fontSize = 14.sp, color = TramaPalette.TextSecondary)
                    }
                }
            }

            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusProperties {
                            enter = { if (mainInteractive) FocusRequester.Default else FocusRequester.Cancel }
                        }
                ) {
                    SidebarNav(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                        sidebarFocusRequester = sidebarFocusRequester,
                        contentFocusRequester = contentFocusRequester
                    )

                    Box(modifier = Modifier.weight(1f)) {
                        AnimatedContent(
                            targetState = activeTab,
                            transitionSpec = {
                                if (reduceMotion) {
                                    fadeIn(tween(70)) togetherWith fadeOut(tween(50))
                                } else {
                                    (fadeIn(tween(190, easing = FastOutSlowInEasing)) +
                                        slideInVertically(tween(190, easing = FastOutSlowInEasing)) { it / 28 }) togetherWith
                                        fadeOut(tween(120, easing = FastOutSlowInEasing))
                                }
                            },
                            label = "trama_tab_switch"
                        ) { tab ->
                            when (tab) {
                                NavTab.HOME -> HomeScreen(
                                    repository = container.dramaRepository,
                                    coreReady = coreReady,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = contentFocusRequester
                                )

                                NavTab.RANKING -> RankingScreen(
                                    repository = container.dramaRepository,
                                    coreReady = coreReady,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = contentFocusRequester
                                )

                                NavTab.CATEGORY -> CategoryScreen(
                                    repository = container.dramaRepository,
                                    coreReady = coreReady,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = contentFocusRequester
                                )

                                NavTab.SEARCH -> SearchScreen(
                                    repository = container.dramaRepository,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = contentFocusRequester
                                )

                                NavTab.LIBRARY -> LibraryScreen(
                                    repository = container.dramaRepository,
                                    libraryStore = container.libraryStore,
                                    onOpenDrama = openDrama,
                                    firstFocusRequester = contentFocusRequester
                                )

                                NavTab.SETTINGS -> SettingsScreen(
                                    container = container,
                                    onOpenDiagnostics = {
                                        TramaDiagnostics.info("NAV", "进入运行日志与崩溃报告页")
                                        route = TramaRoute.Diagnostics
                                    },
                                    onUpdateAvailable = { pendingUpdate = it },
                                    firstFocusRequester = contentFocusRequester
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
