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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.ui.components.DramaPosterCard
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.launch

private val HOME_GENRES = listOf(
    "" to "精选推荐",
    "都市" to "都市",
    "古装" to "古装",
    "甜宠" to "甜宠",
    "逆袭" to "逆袭",
    "悬疑" to "悬疑",
    "漫剧" to "漫剧"
)

@Composable
fun HomeScreen(
    repository: DramaRepository,
    coreReady: Boolean,
    onOpenDrama: (Drama) -> Unit
) {
    val scope = rememberCoroutineScope()
    var activeGenre by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<Drama>>(emptyList()) }
    var hasMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun load(genre: String, more: Boolean = false, force: Boolean = false) {
        scope.launch {
            if (more) isLoadingMore = true else {
                isLoading = true
                errorMsg = null
            }
            runCatching {
                repository.recommendations(genre = genre, more = more, force = force)
            }.onSuccess { page ->
                items = if (more) (items + page.items).distinctBy { it.id } else page.items
                hasMore = page.hasMore
                isLoading = false
                isLoadingMore = false
            }.onFailure { err ->
                if (!more) errorMsg = err.message ?: "推荐加载失败"
                isLoading = false
                isLoadingMore = false
            }
        }
    }

    LaunchedEffect(coreReady, activeGenre) {
        if (coreReady) load(activeGenre)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 22.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(HOME_GENRES) { (genreKey, label) ->
                    var focused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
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

        Spacer(modifier = Modifier.height(18.dp))

        when {
            isLoading && items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = TramaPalette.PureWhite)
                }
            }

            errorMsg != null && items.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = errorMsg.orEmpty(), color = TramaPalette.TextSecondary)
                        Spacer(modifier = Modifier.height(14.dp))
                        var focused by remember { mutableStateOf(false) }
                        Box(
                            modifier = Modifier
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
                    columns = GridCells.Fixed(5),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(items, key = { idx, d -> "${d.id}_$idx" }) { idx, drama ->
                        if (idx >= items.lastIndex - 5 && hasMore && !isLoadingMore) {
                            LaunchedEffect(items.size) { load(activeGenre, more = true) }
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
