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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.CatalogCategory
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.ui.components.DramaPosterCard
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.launch

@Composable
fun CategoryScreen(
    repository: DramaRepository,
    coreReady: Boolean,
    onOpenDrama: (Drama) -> Unit
) {
    val scope = rememberCoroutineScope()
    var categories by remember { mutableStateOf(listOf(CatalogCategory.ALL)) }
    var selectedCategory by remember { mutableStateOf(CatalogCategory.ALL) }
    var dramas by remember { mutableStateOf<List<Drama>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var hasMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun fetchPage(category: CatalogCategory, page: Int, force: Boolean = false) {
        scope.launch {
            if (page == 1) {
                isLoading = true
                errorMsg = null
            } else {
                isLoadingMore = true
            }
            runCatching {
                repository.catalog(page = page, category = category.id, force = force)
            }.onSuccess { result ->
                dramas = if (page == 1) result.items else (dramas + result.items).distinctBy { it.id }
                currentPage = result.page
                hasMore = result.hasMore
                isLoading = false
                isLoadingMore = false
            }.onFailure { err ->
                if (page == 1) errorMsg = err.message ?: "片库加载失败"
                isLoading = false
                isLoadingMore = false
            }
        }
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 22.dp)
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(categories, key = { it.id.ifEmpty { it.name } }) { cat ->
                var focused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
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

        Spacer(modifier = Modifier.height(18.dp))

        when {
            isLoading && dramas.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = TramaPalette.PureWhite)
                }
            }

            errorMsg != null && dramas.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = errorMsg.orEmpty(), color = TramaPalette.TextSecondary)
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(dramas, key = { idx, d -> "${d.id}_$idx" }) { idx, drama ->
                        if (idx >= dramas.lastIndex - 5 && hasMore && !isLoadingMore) {
                            LaunchedEffect(currentPage) {
                                fetchPage(selectedCategory, page = currentPage + 1)
                            }
                        }
                        DramaPosterCard(
                            drama = drama,
                            onResolveFallbackCover = { repository.resolveCoverPath(it) },
                            onClick = { onOpenDrama(drama) }
                        )
                    }
                }
            }
        }
    }
}
