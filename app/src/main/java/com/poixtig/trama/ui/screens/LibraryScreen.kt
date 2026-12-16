package com.poixtig.trama.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.WatchProgress
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.domain.repository.LibraryStore
import com.poixtig.trama.ui.components.DramaPosterCard
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import com.poixtig.trama.ui.theme.tramaLiquidGlassPanel
import kotlinx.coroutines.delay

@Composable
fun LibraryScreen(
    repository: DramaRepository,
    libraryStore: LibraryStore,
    onOpenDrama: (Drama) -> Unit,
    onQuickResumeDrama: (WatchProgress) -> Unit,
    firstFocusRequester: FocusRequester,
    leftExitFocusRequester: FocusRequester? = null
) {
    val favorites by libraryStore.favorites.collectAsState()
    val history by libraryStore.history.collectAsState()
    var activeTab by remember { mutableIntStateOf(0) } // 0 = 观看历史, 1 = 我的追剧
    var pendingDelete by remember { mutableStateOf<WatchProgress?>(null) }
    val deleteBtnFocusRequester = remember { FocusRequester() }

    BackHandler(enabled = pendingDelete != null) {
        pendingDelete = null
    }

    LaunchedEffect(pendingDelete) {
        if (pendingDelete != null) {
            delay(60L)
            runCatching { deleteBtnFocusRequester.requestFocus() }
        } else {
            delay(50L)
            runCatching { firstFocusRequester.requestFocus() }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf("观看历史 (${history.size})", "我的追剧 (${favorites.size})").forEachIndexed { idx, label ->
                        var focused by remember { mutableStateOf(false) }
                        Box(
                            modifier = Modifier
                                .then(if (idx == 0) Modifier.focusRequester(firstFocusRequester) else Modifier)
                                .then(
                                    if (idx == 0 && leftExitFocusRequester != null) {
                                        Modifier.focusProperties { left = leftExitFocusRequester }
                                    } else {
                                        Modifier
                                    }
                                )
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

                if (activeTab == 0 && history.isNotEmpty()) {
                    Text(
                        text = "点击直接续播 · 长按确认键删除记录",
                        fontSize = 13.sp,
                        color = TramaPalette.TextSecondary
                    )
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
                        itemsIndexed(history, key = { _, it -> it.drama.id }) { idx, entry ->
                            DramaPosterCard(
                                drama = entry.drama,
                                repository = repository,
                                badgeText = "续播第${entry.episodeNumber}集",
                                onClick = { onQuickResumeDrama(entry) },
                                onLongClick = { pendingDelete = entry },
                                leftExitFocusRequester = if (idx % 5 == 0) leftExitFocusRequester else null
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
                        itemsIndexed(favorites, key = { _, it -> it.id }) { idx, drama ->
                            DramaPosterCard(
                                drama = drama,
                                repository = repository,
                                onClick = { onOpenDrama(drama) },
                                leftExitFocusRequester = if (idx % 5 == 0) leftExitFocusRequester else null
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = pendingDelete != null,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.94f),
            exit = fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.94f),
            modifier = Modifier.fillMaxSize()
        ) {
            val target = pendingDelete
            if (target != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xA6060608)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 380.dp, max = 500.dp)
                            .focusGroup()
                            .tramaLiquidGlassPanel(shape = RoundedCornerShape(24.dp), elevated = true)
                            .padding(horizontal = 28.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = "删除观看记录",
                            style = MaterialTheme.typography.titleLarge,
                            color = TramaPalette.PureWhite
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "确定移除《${target.drama.title}》（看至第 ${target.episodeNumber} 集）的观看历史吗？",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TramaPalette.TextSecondary
                        )
                        Spacer(modifier = Modifier.height(22.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End)
                        ) {
                            var cancelFocused by remember { mutableStateOf(false) }
                            Box(
                                modifier = Modifier
                                    .tramaFocusableGlass(
                                        shape = RoundedCornerShape(14.dp),
                                        onFocusChange = { cancelFocused = it },
                                        onClick = { pendingDelete = null }
                                    )
                                    .padding(horizontal = 22.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = "取消",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (cancelFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                )
                            }

                            var confirmFocused by remember { mutableStateOf(false) }
                            Box(
                                modifier = Modifier
                                    .focusRequester(deleteBtnFocusRequester)
                                    .tramaFocusableGlass(
                                        shape = RoundedCornerShape(14.dp),
                                        selected = true,
                                        onFocusChange = { confirmFocused = it },
                                        onClick = {
                                            libraryStore.removeHistory(target.drama.id)
                                            pendingDelete = null
                                        }
                                    )
                                    .padding(horizontal = 22.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = "删除",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (confirmFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
