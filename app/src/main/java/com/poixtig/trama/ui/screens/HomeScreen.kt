package com.poixtig.trama.ui.screens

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import com.poixtig.trama.ui.components.TramaPosterSkeletonGrid
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.ui.components.DramaPosterCard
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

@Composable
fun HomeScreen(
    repository: DramaRepository,
    coreReady: Boolean,
    onOpenDrama: (Drama) -> Unit,
    firstFocusRequester: FocusRequester,
    leftExitFocusRequester: FocusRequester? = null
) {
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    var activeGenre by remember { mutableStateOf("short_play") }
    var items by remember { mutableStateOf<List<Drama>>(emptyList()) }
    var hasMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var lastFocusedDramaIndex by remember(activeGenre) { mutableIntStateOf(-1) }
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f)
            ) {
                itemsIndexed(HOME_GENRES) { idx, (genreKey, label) ->
                    var focused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .then(if (idx == 0 && lastFocusedDramaIndex !in items.indices) Modifier.focusRequester(firstFocusRequester) else Modifier)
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
                            .padding(horizontal = 18.dp, vertical = 9.dp)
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
        }

        Spacer(modifier = Modifier.height(6.dp))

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
                    contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp, start = 8.dp, end = 8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(items, key = { idx, d -> "${d.id}_$idx" }) { idx, drama ->
                        DramaPosterCard(
                            drama = drama,
                            repository = repository,
                            onClick = {
                                lastFocusedDramaIndex = idx
                                onOpenDrama(drama)
                            },
                            onFocused = { lastFocusedDramaIndex = idx },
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
