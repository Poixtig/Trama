package com.poixtig.trama.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.domain.repository.LibraryStore
import com.poixtig.trama.ui.components.DramaPosterCard
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass

@Composable
fun LibraryScreen(
    repository: DramaRepository,
    libraryStore: LibraryStore,
    onOpenDrama: (Drama) -> Unit,
    firstFocusRequester: FocusRequester? = null
) {
    val favorites by libraryStore.favorites.collectAsState()
    val history by libraryStore.history.collectAsState()
    var activeTab by remember { mutableIntStateOf(0) } // 0 = 观看历史, 1 = 我的追剧

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            listOf("观看历史 (${history.size})", "我的追剧 (${favorites.size})").forEachIndexed { idx, label ->
                var focused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .then(if (idx == 0 && firstFocusRequester != null) Modifier.focusRequester(firstFocusRequester) else Modifier)
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(20.dp),
                            selected = activeTab == idx,
                            onFocusChange = { focused = it },
                            onClick = { activeTab = idx }
                        )
                        .padding(horizontal = 18.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = 15.sp,
                        fontWeight = if (activeTab == idx || focused) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (activeTab == 0) {
            if (history.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无观看历史", color = TramaPalette.TextSecondary)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp, start = 8.dp, end = 8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(history, key = { it.drama.id }) { entry ->
                        DramaPosterCard(
                            drama = entry.drama,
                            badgeText = "看至第${entry.episodeNumber}集",
                            onResolveFallbackCover = { repository.resolveCoverPath(it) },
                            onClick = { onOpenDrama(entry.drama) }
                        )
                    }
                }
            }
        } else {
            if (favorites.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无追剧收藏，可在剧集详情页一键加入追剧", color = TramaPalette.TextSecondary)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp, start = 8.dp, end = 8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(favorites, key = { it.id }) { drama ->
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
