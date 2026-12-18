package com.poixtig.trama.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.WatchProgress
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.domain.repository.LibraryStore
import com.poixtig.trama.ui.components.DramaPosterCard
import com.poixtig.trama.ui.components.TramaCoverImage
import com.poixtig.trama.ui.components.TramaPosterSkeletonGrid
import com.poixtig.trama.ui.components.cleanDramaTitle
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val HOME_GENRES = listOf(
    "short_play" to "真人短剧",
    "comic_series" to "漫剧精选",
    "ai_series" to "AI 短剧"
)

private val HERO_SCRIM_BRUSH = Brush.horizontalGradient(
    colors = listOf(Color(0xEE0B0D12), Color(0xCC0B0D12), Color(0x700B0D12))
)

@Composable
fun HomeScreen(
    repository: DramaRepository,
    coreReady: Boolean,
    onOpenDrama: (Drama) -> Unit,
    firstFocusRequester: FocusRequester,
    leftExitFocusRequester: FocusRequester? = null,
    libraryStore: LibraryStore? = null,
    onQuickResume: ((WatchProgress) -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val history by (libraryStore?.history?.collectAsState() ?: remember { mutableStateOf(emptyList()) })
    val continueList = remember(history) { history.take(6) }

    var activeGenre by remember { mutableStateOf("short_play") }
    var items by remember { mutableStateOf<List<Drama>>(emptyList()) }
    var hasMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var lastFocusedDramaIndex by remember(activeGenre) { mutableIntStateOf(-1) }
    var spotlightDrama by remember(activeGenre) { mutableStateOf<Drama?>(null) }
    val retryFocusRequester = remember { FocusRequester() }

    fun load(genre: String, more: Boolean = false, force: Boolean = false) {
        if (more && (isLoadingMore || isLoading)) return
        if (!more) {
            activeJob?.cancel()
            isLoading = true
            isLoadingMore = false
            errorMsg = null
        } else {
            isLoadingMore = true
        }
        val job = scope.launch {
            runCatching {
                repository.recommendations(genre = genre, more = more, force = force)
            }.onSuccess { page ->
                if (genre != activeGenre) return@onSuccess
                val merged = if (more) (items + page.items).distinctBy { it.id } else page.items
                items = merged.take(240)
                if (spotlightDrama == null && items.isNotEmpty()) {
                    spotlightDrama = continueList.firstOrNull()?.drama ?: items.first()
                }
                hasMore = page.hasMore && items.size < 240
                isLoading = false
                isLoadingMore = false
            }.onFailure { err ->
                if (err is CancellationException || genre != activeGenre) return@onFailure
                if (!more) errorMsg = err.message ?: "推荐加载失败"
                isLoading = false
                isLoadingMore = false
            }
        }
        if (!more) activeJob = job
    }

    LaunchedEffect(coreReady, activeGenre) {
        if (coreReady) load(activeGenre)
    }

    LaunchedEffect(gridState, activeGenre, hasMore, items.size) {
        if (!hasMore || items.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }.distinctUntilChanged().collect { lastVisible ->
            if (lastVisible >= items.lastIndex - 5 && hasMore && !isLoading && !isLoadingMore) {
                load(activeGenre, more = true)
            }
        }
    }

    val heroDrama = spotlightDrama ?: continueList.firstOrNull()?.drama ?: items.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 18.dp)
    ) {
        // Minimal genre switcher pills
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(HOME_GENRES) { idx, (genreKey, label) ->
                var focused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .then(
                            if (idx == 0 && continueList.isEmpty() && lastFocusedDramaIndex !in items.indices) {
                                Modifier.focusRequester(firstFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                        .then(
                            if (idx == 0 && leftExitFocusRequester != null) {
                                Modifier.focusProperties { left = leftExitFocusRequester }
                            } else {
                                Modifier
                            }
                        )
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(20.dp),
                            selected = activeGenre == genreKey,
                            onFocusChange = { focused = it },
                            onClick = {
                                if (activeGenre != genreKey) activeGenre = genreKey
                                else load(genreKey, force = true)
                            }
                        )
                        .padding(horizontal = 18.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = 15.sp,
                        fontWeight = if (activeGenre == genreKey || focused) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when {
            isLoading && items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TramaPosterSkeletonGrid(columns = 5, rows = 2)
                }
            }

            errorMsg != null && items.isEmpty() -> {
                LaunchedEffect(errorMsg) {
                    delay(60L)
                    runCatching { retryFocusRequester.requestFocus() }
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = errorMsg.orEmpty(), color = TramaPalette.TextSecondary)
                        Spacer(modifier = Modifier.height(14.dp))
                        var focused by remember { mutableStateOf(false) }
                        Box(
                            modifier = Modifier
                                .focusRequester(retryFocusRequester)
                                .then(
                                    if (leftExitFocusRequester != null) {
                                        Modifier.focusProperties { left = leftExitFocusRequester }
                                    } else {
                                        Modifier
                                    }
                                )
                                .tramaFocusableGlass(
                                    onFocusChange = { focused = it },
                                    onClick = { load(activeGenre, force = true) }
                                )
                                .padding(horizontal = 22.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "重新加载",
                                color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
                            )
                        }
                    }
                }
            }

            else -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(5),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 36.dp, start = 6.dp, end = 6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    // Immersive focused Hero spotlight banner (low-RAM 480x270 ambient cover)
                    if (heroDrama != null) {
                        item(span = { GridItemSpan(5) }, key = "hero_spotlight") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(126.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(TramaPalette.SurfaceCard)
                                    .border(1.dp, TramaPalette.HairlineBorder, RoundedCornerShape(18.dp))
                            ) {
                                TramaCoverImage(
                                    drama = heroDrama,
                                    repository = repository,
                                    widthPx = 480,
                                    heightPx = 270,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .alpha(0.32f)
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(HERO_SCRIM_BRUSH)
                                )
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 24.dp, vertical = 16.dp),
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = cleanDramaTitle(heroDrama.title),
                                        style = MaterialTheme.typography.headlineMedium.copy(
                                            fontSize = 26.sp,
                                            lineHeight = 32.sp,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = TramaPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    val meta = listOfNotNull(
                                        heroDrama.category.takeIf { it.isNotBlank() },
                                        heroDrama.episodes.takeIf { it > 0 }?.let { "共 $it 集" },
                                        heroDrama.heat.takeIf { it.isNotBlank() }
                                    ).joinToString(" · ")
                                    if (meta.isNotBlank()) {
                                        Text(
                                            text = meta,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = TramaPalette.AccentText,
                                            maxLines = 1
                                        )
                                    }
                                    if (heroDrama.description.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = heroDrama.description.trim(),
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp,
                                            color = TramaPalette.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Pinned "Continue Watching" row (Zeigarnik effect: 1 OK press resumes drama)
                    if (continueList.isNotEmpty() && onQuickResume != null) {
                        item(span = { GridItemSpan(5) }, key = "continue_watching_section") {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "继续追剧",
                                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp),
                                    color = TramaPalette.TextPrimary,
                                    modifier = Modifier.padding(bottom = 10.dp)
                                )
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    contentPadding = PaddingValues(end = 8.dp)
                                ) {
                                    itemsIndexed(continueList, key = { _, p -> "cw_${p.drama.id}" }) { cIdx, prog ->
                                        val ratio = if (prog.durationMs > 0L) {
                                            (prog.positionMs.toFloat() / prog.durationMs.toFloat()).coerceIn(0.05f, 1f)
                                        } else {
                                            0.25f
                                        }
                                        DramaPosterCard(
                                            drama = prog.drama,
                                            repository = repository,
                                            badgeText = "第${prog.episodeNumber}集",
                                            subtitleOverride = "续看第 ${prog.episodeNumber} 集",
                                            progressRatio = ratio,
                                            onClick = { onQuickResume(prog) },
                                            onFocused = { spotlightDrama = prog.drama },
                                            focusRequester = if (cIdx == 0 && lastFocusedDramaIndex !in items.indices) firstFocusRequester else null,
                                            leftExitFocusRequester = if (cIdx == 0) leftExitFocusRequester else null,
                                            modifier = Modifier.width(136.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Main section title
                    item(span = { GridItemSpan(5) }, key = "main_feed_header") {
                        Text(
                            text = HOME_GENRES.firstOrNull { it.first == activeGenre }?.second ?: "精选推荐",
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp),
                            color = TramaPalette.TextPrimary,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    itemsIndexed(items, key = { idx, d -> "${d.id}_$idx" }) { idx, drama ->
                        DramaPosterCard(
                            drama = drama,
                            repository = repository,
                            onClick = {
                                lastFocusedDramaIndex = idx
                                onOpenDrama(drama)
                            },
                            onFocused = {
                                lastFocusedDramaIndex = idx
                                spotlightDrama = drama
                            },
                            focusRequester = if (lastFocusedDramaIndex == idx) firstFocusRequester else null,
                            leftExitFocusRequester = if (idx % 5 == 0) leftExitFocusRequester else null
                        )
                    }

                    if (!hasMore && items.isNotEmpty() && !isLoadingMore) {
                        item(span = { GridItemSpan(5) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, bottom = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                var refreshBatchFocused by remember { mutableStateOf(false) }
                                Box(
                                    modifier = Modifier
                                        .then(
                                            if (leftExitFocusRequester != null) {
                                                Modifier.focusProperties { left = leftExitFocusRequester }
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .tramaFocusableGlass(
                                            shape = RoundedCornerShape(14.dp),
                                            onFocusChange = { refreshBatchFocused = it },
                                            onClick = {
                                                lastFocusedDramaIndex = -1
                                                scope.launch { runCatching { gridState.scrollToItem(0) } }
                                                load(activeGenre, force = true)
                                            }
                                        )
                                        .padding(horizontal = 26.dp, vertical = 11.dp)
                                ) {
                                    Text(
                                        text = if (items.size >= 240) "已浏览 240 部推荐 · 换一批精选" else "已到底部 · 换一批推荐",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (refreshBatchFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
