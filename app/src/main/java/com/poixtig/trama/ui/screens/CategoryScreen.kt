package com.poixtig.trama.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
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
import com.poixtig.trama.domain.model.CatalogCategory
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.ui.components.DramaPosterCard
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun CategoryScreen(
    repository: DramaRepository,
    coreReady: Boolean,
    onOpenDrama: (Drama) -> Unit,
    firstFocusRequester: FocusRequester,
    leftExitFocusRequester: FocusRequester? = null
) {
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    var categories by remember { mutableStateOf(listOf(CatalogCategory.ALL)) }
    var selectedCategory by remember { mutableStateOf(CatalogCategory.ALL) }
    var dramas by remember { mutableStateOf<List<Drama>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var hasMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var lastFocusedDramaIndex by remember(selectedCategory.id) { mutableIntStateOf(-1) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun fetchPage(category: CatalogCategory, page: Int, force: Boolean = false) {
        if (page > 1 && (isLoadingMore || isLoading)) return
        if (page == 1) {
            activeJob?.cancel()
            isLoading = true
            isLoadingMore = false
            errorMsg = null
        } else {
            isLoadingMore = true
        }
        val job = scope.launch {
            runCatching {
                repository.catalog(page = page, category = category.id, force = force)
            }.onSuccess { result ->
                if (category.id != selectedCategory.id) return@onSuccess
                val merged = if (page == 1) result.items else (dramas + result.items).distinctBy { it.id }
                dramas = merged.take(240)
                currentPage = result.page
                hasMore = result.hasMore && dramas.size < 240
                isLoading = false
                isLoadingMore = false
            }.onFailure { err ->
                if (err is CancellationException || category.id != selectedCategory.id) return@onFailure
                if (page == 1) errorMsg = err.message ?: "片库加载失败"
                isLoading = false
                isLoadingMore = false
            }
        }
        if (page == 1) activeJob = job
    }

    LaunchedEffect(coreReady) {
        if (!coreReady) return@LaunchedEffect
        runCatching { repository.categories() }.onSuccess { list ->
            if (list.isNotEmpty()) {
                categories = list
                selectedCategory = list.first()
            }
        }
        fetchPage(selectedCategory, page = 1)
    }

    LaunchedEffect(gridState, selectedCategory.id, hasMore, dramas.size) {
        if (!hasMore || dramas.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }.distinctUntilChanged().collect { lastVisible ->
            if (lastVisible >= dramas.lastIndex - 5 && hasMore && !isLoading && !isLoadingMore) {
                fetchPage(selectedCategory, page = currentPage + 1)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(categories, key = { _, c -> c.id.ifEmpty { c.name } }) { idx, cat ->
                var focused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .then(if (idx == 0 && lastFocusedDramaIndex !in dramas.indices) Modifier.focusRequester(firstFocusRequester) else Modifier)
                        .then(
                            if (idx == 0 && leftExitFocusRequester != null) {
                                Modifier.focusProperties { left = leftExitFocusRequester }
                            } else {
                                Modifier
                            }
                        )
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(20.dp),
                            selected = cat.id == selectedCategory.id,
                            onFocusChange = { focused = it },
                            onClick = {
                                selectedCategory = cat
                                fetchPage(cat, page = 1)
                            }
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = cat.name,
                        fontSize = 15.sp,
                        fontWeight = if (cat.id == selectedCategory.id || focused) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        when {
            isLoading && dramas.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TramaPosterSkeletonGrid(columns = 5, rows = 2)
                }
            }

            errorMsg != null && dramas.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = errorMsg.orEmpty(), color = TramaPalette.TextSecondary)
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
                                    onFocusChange = { retryFocused = it },
                                    onClick = { fetchPage(selectedCategory, page = 1, force = true) }
                                )
                                .padding(horizontal = 22.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "重新加载",
                                color = if (retryFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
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
                    itemsIndexed(dramas, key = { idx, d -> "${d.id}_$idx" }) { idx, drama ->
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
                }
            }
        }
    }
}
