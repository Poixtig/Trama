package com.poixtig.trama.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.poixtig.trama.ui.components.TramaEmblemLoader
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.DramaDetail
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.domain.repository.LibraryStore
import com.poixtig.trama.ui.components.EpisodeGroupedGrid
import com.poixtig.trama.ui.components.TramaCoverImage
import com.poixtig.trama.ui.components.formatDurationMs
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaContentSurface
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Short-drama tailored detail screen:
 * - Unified TramaCoverImage (zero broken HEIC covers) + subtle ambient backdrop
 * - One-second play queue: tapping Play during loading auto-starts as soon as episodes arrive
 * - Clear resume badge ("上次看至 第 X 集 · mm:ss"), primary Resume CTA + "从第 1 集看" + "追剧"
 * - 30-episode grouped grid with watched/current indicators & deterministic focus restoration
 */
@Composable
fun DetailScreen(
    drama: Drama,
    repository: DramaRepository,
    libraryStore: LibraryStore,
    isInteractive: Boolean = true,
    onPlay: (Drama, List<Episode>, Int) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val favorites by libraryStore.favorites.collectAsState()
    val history by libraryStore.history.collectAsState()
    val isFavorite = favorites.any { it.id == drama.id }
    val savedProgress = remember(drama.id, history) {
        history.firstOrNull { it.drama.id == drama.id }
    }

    var detail by remember(drama.id) { mutableStateOf<DramaDetail?>(null) }
    var isLoading by remember(drama.id) { mutableStateOf(true) }
    var errorMsg by remember(drama.id) { mutableStateOf<String?>(null) }
    var pendingAutoPlay by remember(drama.id) { mutableStateOf(false) }
    var loadDetailJob by remember(drama.id) { mutableStateOf<Job?>(null) }

    val playFocusRequester = remember { FocusRequester() }
    val restartFocusRequester = remember { FocusRequester() }
    val favFocusRequester = remember { FocusRequester() }
    val episodeGridFocusRequester = remember { FocusRequester() }
    val retryFocusRequester = remember { FocusRequester() }
    val emptyRetryFocusRequester = remember { FocusRequester() }

    fun loadDetail(force: Boolean = false) {
        val targetDramaId = drama.id
        loadDetailJob?.cancel()
        loadDetailJob = scope.launch {
            isLoading = true
            errorMsg = null
            runCatching { repository.detail(drama, forceRefresh = force) }
                .onSuccess { loaded ->
                    if (drama.id != targetDramaId) return@onSuccess
                    detail = loaded
                    isLoading = false
                    TramaDiagnostics.info("DETAIL", "加载成功《${loaded.drama.title}》共 ${loaded.episodes.size} 集")
                    if (pendingAutoPlay && loaded.episodes.isNotEmpty()) {
                        pendingAutoPlay = false
                        val prog = libraryStore.getProgress(targetDramaId)
                        val idx = if (prog == null) 0 else loaded.episodes.indexOfFirst { it.number == prog.episodeNumber }.coerceAtLeast(0)
                        onPlay(loaded.drama, loaded.episodes, idx)
                    }
                }
                .onFailure { err ->
                    if (err is CancellationException || drama.id != targetDramaId) return@onFailure
                    pendingAutoPlay = false
                    errorMsg = err.message ?: "剧集详情加载失败"
                    isLoading = false
                    TramaDiagnostics.warn("DETAIL", "加载失败《${drama.title}》: $errorMsg")
                    delay(60L)
                    runCatching { retryFocusRequester.requestFocus() }
                }
        }
    }

    LaunchedEffect(drama.id) {
        loadDetail()
    }

    // Deterministically restore focus both on initial entry and when returning from PlayerScreen
    LaunchedEffect(drama.id, isInteractive) {
        if (isInteractive) {
            delay(80L)
            runCatching { playFocusRequester.requestFocus() }
        }
    }

    val activeDrama = detail?.drama ?: drama
    val episodes = detail?.episodes.orEmpty()
    val resumeIndex = remember(episodes, savedProgress) {
        if (savedProgress == null || episodes.isEmpty()) 0
        else episodes.indexOfFirst { it.number == savedProgress.episodeNumber }.coerceAtLeast(0)
    }
    val hasResumeBeyondFirst = savedProgress != null && resumeIndex > 0 && episodes.isNotEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TramaPalette.ObsidianBg)
    ) {
        // Low-RAM ambient cover backdrop for cinema depth
        TramaCoverImage(
            drama = activeDrama,
            repository = repository,
            widthPx = 120,
            heightPx = 180,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .alpha(0.16f)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(Color(0xEE09090B), Color(0xD809090B), Color(0xF009090B))
                    )
                )
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 30.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            // Left column: Poster + Resume Status + Immediate Play Actions
            Column(
                modifier = Modifier
                    .width(360.dp)
                    .fillMaxHeight()
                    .tramaContentSurface(shape = RoundedCornerShape(22.dp))
                    .padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    TramaCoverImage(
                        drama = activeDrama,
                        repository = repository,
                        widthPx = 220,
                        heightPx = 320,
                        contentDescription = activeDrama.title,
                        modifier = Modifier
                            .width(108.dp)
                            .aspectRatio(0.68f)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, TramaPalette.HairlineBorder, RoundedCornerShape(14.dp))
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = activeDrama.title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 20.sp,
                                lineHeight = 26.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = TramaPalette.PureWhite,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )

                        val meta = listOf(
                            activeDrama.category,
                            if (episodes.isNotEmpty()) "共 ${episodes.size} 集" else if (activeDrama.episodes > 0) "共 ${activeDrama.episodes} 集" else "",
                            activeDrama.releaseLabel
                        ).filter { it.isNotBlank() }.joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = TramaPalette.TextSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val heatLine = listOf(activeDrama.heat, activeDrama.views)
                            .firstOrNull { it.isNotBlank() }
                            .orEmpty()
                        if (heatLine.isNotBlank()) {
                            Text(
                                text = heatLine,
                                fontSize = 12.sp,
                                color = TramaPalette.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (savedProgress != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF1E1E26))
                            .border(0.75.dp, Color(0x2EFFFFFF), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        val posTxt = if (savedProgress.positionMs > 1_000L) " · ${formatDurationMs(savedProgress.positionMs)}" else ""
                        Text(
                            text = "上次看至 第 ${savedProgress.episodeNumber} 集$posTxt",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = TramaPalette.PureWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (activeDrama.description.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = activeDrama.description,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        ),
                        color = TramaPalette.TextSecondary,
                        maxLines = if (savedProgress != null) 4 else 6,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.height(12.dp))

                // Primary Full-Width Play / Resume CTA
                var playFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .focusRequester(playFocusRequester)
                        .focusProperties {
                            down = if (hasResumeBeyondFirst) restartFocusRequester else favFocusRequester
                            right = when {
                                episodes.isNotEmpty() -> episodeGridFocusRequester
                                errorMsg != null -> retryFocusRequester
                                !isLoading -> emptyRetryFocusRequester
                                else -> FocusRequester.Default
                            }
                        }
                        .tramaFocusableGlass(
                            selected = true,
                            onFocusChange = { playFocused = it },
                            onClick = {
                                if (episodes.isNotEmpty()) {
                                    onPlay(activeDrama, episodes, resumeIndex)
                                } else if (isLoading) {
                                    pendingAutoPlay = true
                                } else {
                                    pendingAutoPlay = true
                                    loadDetail(force = true)
                                }
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val playLabel = when {
                        pendingAutoPlay -> "加载中，就绪后自动播放..."
                        savedProgress != null && episodes.isNotEmpty() -> "继续播放 第 ${episodes[resumeIndex].number} 集"
                        savedProgress != null -> "继续播放 第 ${savedProgress.episodeNumber} 集"
                        else -> "立即播放 第 1 集"
                    }
                    Text(
                        text = playLabel,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (playFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Secondary Row: "从第 1 集看" (when resumed) + "追剧 / 已追剧"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (hasResumeBeyondFirst) {
                        var restartFocused by remember { mutableStateOf(false) }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .focusRequester(restartFocusRequester)
                                .focusProperties {
                                    up = playFocusRequester
                                    right = favFocusRequester
                                }
                                .tramaFocusableGlass(
                                    onFocusChange = { restartFocused = it },
                                    onClick = { onPlay(activeDrama, episodes, 0) }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "从第 1 集看",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (restartFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                            )
                        }
                    }

                    var favFocused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .focusRequester(favFocusRequester)
                            .focusProperties {
                                up = playFocusRequester
                                if (hasResumeBeyondFirst) left = restartFocusRequester
                                right = when {
                                    episodes.isNotEmpty() -> episodeGridFocusRequester
                                    errorMsg != null -> retryFocusRequester
                                    !isLoading -> emptyRetryFocusRequester
                                    else -> FocusRequester.Default
                                }
                            }
                            .tramaFocusableGlass(
                                selected = isFavorite,
                                onFocusChange = { favFocused = it },
                                onClick = { libraryStore.toggleFavorite(activeDrama) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isFavorite) "已追剧" else "加入追剧",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (favFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                        )
                    }
                }
            }

            // Right column: 30-episode grouped selector with watched progress & deterministic bridge
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .tramaContentSurface(shape = RoundedCornerShape(22.dp))
                    .padding(horizontal = 22.dp, vertical = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "选集 (${episodes.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = TramaPalette.PureWhite
                    )
                    Text(
                        text = "左键回操作区 · 返回键退出",
                        fontSize = 12.sp,
                        color = TramaPalette.TextMuted
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                when {
                    isLoading -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            TramaEmblemLoader(size = 44.dp)
                        }
                    }

                    errorMsg != null -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(text = errorMsg.orEmpty(), color = TramaPalette.TextSecondary)
                                Spacer(modifier = Modifier.height(12.dp))
                                var retryFocused by remember { mutableStateOf(false) }
                                Box(
                                    modifier = Modifier
                                        .focusRequester(retryFocusRequester)
                                        .focusProperties { left = playFocusRequester }
                                        .tramaFocusableGlass(
                                            onFocusChange = { retryFocused = it },
                                            onClick = { loadDetail(force = true) }
                                        )
                                        .padding(horizontal = 20.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "重试",
                                        color = if (retryFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                    )
                                }
                            }
                        }
                    }

                    episodes.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(text = "暂无可播放分集", color = TramaPalette.TextSecondary)
                                Spacer(modifier = Modifier.height(12.dp))
                                var refreshFocused by remember { mutableStateOf(false) }
                                Box(
                                    modifier = Modifier
                                        .focusRequester(emptyRetryFocusRequester)
                                        .focusProperties { left = playFocusRequester }
                                        .tramaFocusableGlass(
                                            onFocusChange = { refreshFocused = it },
                                            onClick = { loadDetail(force = true) }
                                        )
                                        .padding(horizontal = 20.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = "刷新分集",
                                        color = if (refreshFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        EpisodeGroupedGrid(
                            episodes = episodes,
                            currentIndex = resumeIndex,
                            watchedUpToIndex = if (savedProgress != null) resumeIndex - 1 else -1,
                            columns = 5,
                            pageSize = 25,
                            onSelectIndex = { idx -> onPlay(activeDrama, episodes, idx) },
                            firstItemFocusRequester = episodeGridFocusRequester,
                            leftExitFocusRequester = playFocusRequester,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}
