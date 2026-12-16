package com.poixtig.trama.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.RankedDrama
import com.poixtig.trama.domain.model.RankingBoard
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.ui.components.TramaCoverImage
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaContentSurface
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val DEFAULT_BOARDS = listOf(
    RankingBoard(id = "hongguo-hot", name = "总热播榜"),
    RankingBoard(id = "hongguo-real", name = "真人剧榜"),
    RankingBoard(id = "hongguo-comic", name = "漫剧榜"),
    RankingBoard(id = "hongguo-ai", name = "AI剧榜")
)

@Composable
fun RankingScreen(
    repository: DramaRepository,
    coreReady: Boolean,
    onOpenDrama: (Drama) -> Unit,
    firstFocusRequester: FocusRequester,
    leftExitFocusRequester: FocusRequester? = null
) {
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    var boards by remember { mutableStateOf(DEFAULT_BOARDS) }
    var activeBoardId by remember { mutableStateOf(DEFAULT_BOARDS.first().id) }
    var items by remember { mutableStateOf<List<RankedDrama>>(emptyList()) }
    var updatedText by remember { mutableStateOf("") }
    var currentPage by remember { mutableIntStateOf(1) }
    var hasMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var lastFocusedRankIndex by remember(activeBoardId) { mutableIntStateOf(-1) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(coreReady) {
        if (!coreReady) return@LaunchedEffect
        runCatching { repository.rankingBoards() }
            .onSuccess { list ->
                if (list.isNotEmpty()) {
                    boards = list
                    if (list.none { it.id == activeBoardId }) {
                        activeBoardId = list.first().id
                    }
                }
            }
    }

    fun loadBoard(boardId: String, page: Int = 1, force: Boolean = false) {
        if (page > 1 && (isLoadingMore || isLoading)) return
        if (page > 1) {
            isLoadingMore = true
        } else {
            activeJob?.cancel()
            isLoading = true
            isLoadingMore = false
            errorMsg = null
        }
        val job = scope.launch {
            runCatching {
                repository.rankings(boardId = boardId, page = page, force = force)
            }.onSuccess { res ->
                if (boardId != activeBoardId) return@onSuccess
                val merged = if (page > 1) (items + res.items).distinctBy { it.drama.id } else res.items
                items = merged.take(240)
                currentPage = res.page
                hasMore = res.hasMore && items.size < 240
                if (res.updatedText.isNotBlank()) updatedText = res.updatedText
                isLoading = false
                isLoadingMore = false
            }.onFailure { err ->
                if (err is CancellationException || boardId != activeBoardId) return@onFailure
                if (page == 1) errorMsg = err.message ?: "红果榜单加载失败"
                isLoading = false
                isLoadingMore = false
            }
        }
        if (page == 1) activeJob = job
    }

    LaunchedEffect(coreReady, activeBoardId) {
        if (coreReady) loadBoard(activeBoardId, page = 1)
    }

    LaunchedEffect(gridState, activeBoardId, hasMore, items.size) {
        if (!hasMore || items.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }.distinctUntilChanged().collect { lastVisible ->
            if (lastVisible >= items.lastIndex - 4 && hasMore && !isLoading && !isLoadingMore) {
                loadBoard(activeBoardId, page = currentPage + 1)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 20.dp, start = 20.dp, end = 20.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column {
                Text(
                    text = "红果推荐榜",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TramaPalette.PureWhite
                )
                if (updatedText.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = updatedText,
                        fontSize = 12.sp,
                        color = TramaPalette.TextMuted
                    )
                }
            }

            var refreshFocused by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .tramaFocusableGlass(
                        shape = RoundedCornerShape(12.dp),
                        onFocusChange = { refreshFocused = it },
                        onClick = { loadBoard(activeBoardId, page = 1, force = true) }
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "刷新榜单",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (refreshFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
        ) {
            itemsIndexed(boards, key = { _, b -> b.id }) { idx, board ->
                val selected = board.id == activeBoardId
                var focused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .then(if (idx == 0 && lastFocusedRankIndex !in items.indices) Modifier.focusRequester(firstFocusRequester) else Modifier)
                        .then(
                            if (idx == 0 && leftExitFocusRequester != null) {
                                Modifier.focusProperties { left = leftExitFocusRequester }
                            } else {
                                Modifier
                            }
                        )
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(999.dp),
                            selected = selected,
                            focusScale = 1.04f,
                            onFocusChange = { focused = it },
                            onClick = { activeBoardId = board.id }
                        )
                        .padding(horizontal = 18.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = board.name,
                        fontSize = 14.sp,
                        fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal,
                        color = when {
                            focused -> TramaPalette.PureBlack
                            selected -> TramaPalette.PureWhite
                            else -> TramaPalette.TextSecondary
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        when {
            isLoading && items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = TramaPalette.PureWhite)
                }
            }

            errorMsg != null && items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = errorMsg.orEmpty(), color = TramaPalette.TextSecondary, fontSize = 15.sp)
                        Spacer(modifier = Modifier.height(14.dp))
                        var retryFocused by remember { mutableStateOf(false) }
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
                                    shape = RoundedCornerShape(12.dp),
                                    onFocusChange = { retryFocused = it },
                                    onClick = { loadBoard(activeBoardId, page = 1, force = true) }
                                )
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "重新加载",
                                fontSize = 14.sp,
                                color = if (retryFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                            )
                        }
                    }
                }
            }

            else -> {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 36.dp, start = 8.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    itemsIndexed(items, key = { _, item -> "${activeBoardId}_${item.rank}_${item.drama.id}" }) { idx, ranked ->
                        RankingDramaRowCard(
                            ranked = ranked,
                            repository = repository,
                            focusRequester = if (lastFocusedRankIndex == idx) firstFocusRequester else null,
                            leftExitFocusRequester = if (idx % 2 == 0) leftExitFocusRequester else null,
                            onFocused = { lastFocusedRankIndex = idx },
                            onClick = {
                                lastFocusedRankIndex = idx
                                onOpenDrama(ranked.drama)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RankingDramaRowCard(
    ranked: RankedDrama,
    repository: DramaRepository,
    focusRequester: FocusRequester? = null,
    leftExitFocusRequester: FocusRequester?,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }

    val badgeColor = when (ranked.rank) {
        1 -> Color(0xFFE86A33)
        2 -> Color(0xFF3E9C77)
        3 -> Color(0xFF427EE8)
        else -> Color(0xFF353844)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(
                if (leftExitFocusRequester != null) {
                    Modifier.focusProperties { left = leftExitFocusRequester }
                } else {
                    Modifier
                }
            )
            .tramaContentSurface(shape = RoundedCornerShape(18.dp))
            .tramaFocusableGlass(
                shape = RoundedCornerShape(18.dp),
                focusScale = 1.02f,
                unfocusedBg = Color.Transparent,
                onFocusChange = { focused = it; if (it) onFocused?.invoke() },
                onClick = onClick
            )
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(86.dp)
                .height(118.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF20222C))
        ) {
            TramaCoverImage(
                drama = ranked.drama,
                repository = repository,
                widthPx = 220,
                heightPx = 300,
                contentDescription = ranked.drama.title,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeColor)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "${ranked.rank}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = TramaPalette.PureWhite
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = ranked.drama.title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            val metricText = ranked.metric.ifBlank { ranked.drama.heat }
            val metaLine = listOfNotNull(
                metricText.takeIf { it.isNotBlank() }?.let { "热度 $it" },
                ranked.drama.category.takeIf { it.isNotBlank() },
                ranked.drama.episodes.takeIf { it > 0 }?.let { "${it}集" }
            ).joinToString(" · ")

            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (focused) Color(0xFF2C2C30) else TramaPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (ranked.drama.description.isNotBlank()) {
                Text(
                    text = ranked.drama.description,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = if (focused) Color(0xFF3A3A40) else TramaPalette.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
