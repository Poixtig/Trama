package com.poixtig.trama.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.ui.components.NavTab
import com.poixtig.trama.ui.components.SidebarNav
import com.poixtig.trama.ui.components.UpdateDialog
import com.poixtig.trama.ui.screens.CategoryScreen
import com.poixtig.trama.ui.screens.DetailScreen
import com.poixtig.trama.ui.screens.DiagnosticsScreen
import com.poixtig.trama.ui.screens.HomeScreen
import com.poixtig.trama.ui.screens.LibraryScreen
import com.poixtig.trama.ui.screens.PlayerScreen
import com.poixtig.trama.ui.screens.SearchScreen
import com.poixtig.trama.ui.screens.SettingsScreen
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

@Composable
fun TramaApp(
    container: TramaContainer,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(NavTab.HOME) }
    var route by remember { mutableStateOf<TramaRoute>(TramaRoute.Main) }
    var coreReady by remember { mutableStateOf(false) }
    var initError by remember { mutableStateOf<String?>(null) }
    var pendingUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        runCatching {
            container.dramaRepository.initialize(
                dataDirPath = container.coreDataDir(),
                bundledUpstreamJson = container.readBundledUpstreamConfig()
            )
        }.onSuccess {
            coreReady = true
        }.onFailure { err ->
            TramaDiagnostics.error("APP", "红果核心初始化失败", err)
            initError = err.message ?: "红果原生核心初始化失败"
        }
    }

    // Silent background auto-update check on startup
    LaunchedEffect(coreReady) {
        if (!coreReady) return@LaunchedEffect
        val res = container.updateChecker.checkForUpdate()
        if (res is UpdateCheckResult.Available) {
            pendingUpdate = res.info
        }
    }

    BackHandler(enabled = true) {
        when {
            pendingUpdate != null -> pendingUpdate = null
            route is TramaRoute.Player -> route = TramaRoute.Detail((route as TramaRoute.Player).drama)
            route is TramaRoute.Detail -> route = TramaRoute.Main
            route is TramaRoute.Diagnostics -> route = TramaRoute.Main
            activeTab != NavTab.HOME -> activeTab = NavTab.HOME
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2_000L) {
                    onExitApp()
                } else {
                    lastBackPressMs = now
                    Toast.makeText(context, "再按一次返回键退出 Trama", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val ambientCanvas = Brush.verticalGradient(
        colors = listOf(Color(0xFF14141A), TramaPalette.ObsidianBg, Color(0xFF060608))
    )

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
                    CircularProgressIndicator(color = TramaPalette.PureWhite)
                }
            }

            route is TramaRoute.Player -> {
                val current = route as TramaRoute.Player
                PlayerScreen(
                    container = container,
                    drama = current.drama,
                    episodes = current.episodes,
                    initialIndex = current.initialIndex,
                    onExit = { route = TramaRoute.Detail(current.drama) }
                )
            }

            route is TramaRoute.Detail -> {
                val current = route as TramaRoute.Detail
                DetailScreen(
                    drama = current.drama,
                    repository = container.dramaRepository,
                    libraryStore = container.libraryStore,
                    onPlay = { d, eps, idx ->
                        route = TramaRoute.Player(d, eps, idx)
                    },
                    onBack = { route = TramaRoute.Main }
                )
            }

            route is TramaRoute.Diagnostics -> {
                DiagnosticsScreen(onBack = { route = TramaRoute.Main })
            }

            else -> {
                Row(modifier = Modifier.fillMaxSize()) {
                    SidebarNav(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it }
                    )

                    Box(modifier = Modifier.weight(1f)) {
                        when (activeTab) {
                            NavTab.HOME -> HomeScreen(
                                repository = container.dramaRepository,
                                coreReady = coreReady,
                                onOpenDrama = { route = TramaRoute.Detail(it) }
                            )

                            NavTab.CATEGORY -> CategoryScreen(
                                repository = container.dramaRepository,
                                coreReady = coreReady,
                                onOpenDrama = { route = TramaRoute.Detail(it) }
                            )

                            NavTab.SEARCH -> SearchScreen(
                                repository = container.dramaRepository,
                                onOpenDrama = { route = TramaRoute.Detail(it) }
                            )

                            NavTab.LIBRARY -> LibraryScreen(
                                repository = container.dramaRepository,
                                libraryStore = container.libraryStore,
                                onOpenDrama = { route = TramaRoute.Detail(it) }
                            )

                            NavTab.SETTINGS -> SettingsScreen(
                                container = container,
                                onOpenDiagnostics = { route = TramaRoute.Diagnostics },
                                onUpdateAvailable = { pendingUpdate = it }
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
    }
}
