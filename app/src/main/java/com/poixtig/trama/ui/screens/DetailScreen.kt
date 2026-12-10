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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.DramaDetail
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.domain.repository.LibraryStore
import com.poixtig.trama.ui.components.EpisodeGroupedGrid
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaContentSurface
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(
    drama: Drama,
    repository: DramaRepository,
    libraryStore: LibraryStore,
    onPlay: (Drama, List<Episode>, Int) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val favorites by libraryStore.favorites.collectAsState()
    val isFavorite = favorites.any { it.id == drama.id }
    val savedProgress = remember(drama.id) { libraryStore.getProgress(drama.id) }

    var detail by remember(drama.id) { mutableStateOf<DramaDetail?>(null) }
    var isLoading by remember(drama.id) { mutableStateOf(true) }
    var errorMsg by remember(drama.id) { mutableStateOf<String?>(null) }

    val playFocusRequester = remember { FocusRequester() }
    val favFocusRequester = remember { FocusRequester() }
    val episodeGridFocusRequester = remember { FocusRequester() }
    val retryFocusRequester = remember { FocusRequester() }

    fun loadDetail(force: Boolean = false) {
        scope.launch {
            isLoading = true
            errorMsg = null
            runCatching { repository.detail(drama, forceRefresh = force) }
                .onSuccess {
                    detail = it
                    isLoading = false
                    TramaDiagnostics.info("DETAIL", "加载成功《${it.drama.title}》共 ${it.episodes.size} 集")
                }
                .onFailure {
                    errorMsg = it.message ?: "剧集详情加载失败"
                    isLoading = false
                    TramaDiagnostics.warn("DETAIL", "加载失败《${drama.title}》: $errorMsg")
                }
        }
    }

    LaunchedEffect(drama.id) {
        loadDetail()
        delay(80L)
        runCatching { playFocusRequester.requestFocus() }
    }

    val activeDrama = detail?.drama ?: drama
    val episodes = detail?.episodes.orEmpty()
    val resumeIndex = remember(episodes, savedProgress) {
        if (savedProgress == null || episodes.isEmpty()) 0
        else episodes.indexOfFirst { it.number == savedProgress.episodeNumber }.coerceAtLeast(0)
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(TramaPalette.ObsidianBg)
            .padding(horizontal = 32.dp, vertical = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        // Left column: Compact 540dp-safe layout (horizontal poster + header, synopsis, pinned bottom actions)
        Column(
            modifier = Modifier
                .width(340.dp)
                .fillMaxHeight()
                .tramaContentSurface(shape = RoundedCornerShape(22.dp))
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top
            ) {
                AsyncImage(
                    model = activeDrama.cover,
                    contentDescription = activeDrama.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(110.dp)
                        .aspectRatio(0.68f)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, TramaPalette.HairlineBorder, RoundedCornerShape(14.dp))
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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

            if (activeDrama.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = activeDrama.description,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    ),
                    color = TramaPalette.TextSecondary,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.weight(1f))
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                var playFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .focusRequester(playFocusRequester)
                        .focusProperties {
                            right = favFocusRequester
                        }
                        .tramaFocusableGlass(
                            selected = true,
                            onFocusChange = { playFocused = it },
                            onClick = {
                                if (episodes.isNotEmpty()) onPlay(activeDrama, episodes, resumeIndex)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val playLabel = if (savedProgress != null && episodes.isNotEmpty()) {
                        "续播 第${episodes[resumeIndex].number}集"
                    } else {
                        "立即播放"
                    }
                    Text(
                        text = playLabel,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (playFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }

                var favFocused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .height(46.dp)
                        .focusRequester(favFocusRequester)
                        .focusProperties {
                            left = playFocusRequester
                            right = when {
                                episodes.isNotEmpty() -> episodeGridFocusRequester
                                errorMsg != null -> retryFocusRequester
                                else -> FocusRequester.Default
                            }
                        }
                        .tramaFocusableGlass(
                            selected = isFavorite,
                            onFocusChange = { favFocused = it },
                            onClick = { libraryStore.toggleFavorite(activeDrama) }
                        )
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isFavorite) "已追剧" else "追剧",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (favFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }
            }
        }

        // Right column: 50-episode grouped selector with deterministic left/right focus bridge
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
                    style = MaterialTheme.typography.titleLarge
                )
                Text(text = "右键选集 · 返回键退回", fontSize = 12.sp, color = TramaPalette.TextMuted)
            }

            Spacer(modifier = Modifier.height(12.dp))

            when {
                isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = TramaPalette.PureWhite)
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
                                    .focusProperties { left = favFocusRequester }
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
                        Text(text = "暂无可播放分集", color = TramaPalette.TextSecondary)
                    }
                }

                else -> {
                    EpisodeGroupedGrid(
                        episodes = episodes,
                        currentIndex = resumeIndex,
                        columns = 7,
                        onSelectIndex = { idx -> onPlay(activeDrama, episodes, idx) },
                        firstItemFocusRequester = episodeGridFocusRequester,
                        leftExitFocusRequester = favFocusRequester,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}
