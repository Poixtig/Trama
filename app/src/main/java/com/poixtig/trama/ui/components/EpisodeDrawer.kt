package com.poixtig.trama.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass

/**
 * Reusable 30-episode grouped selector tailored for 60-120 episode short dramas.
 * Supports watched/current progress indicators, automatic group sync, and deterministic
 * left-exit focus bridge for two-column TV layouts.
 */
@Composable
fun EpisodeGroupedGrid(
    episodes: List<Episode>,
    currentIndex: Int,
    watchedUpToIndex: Int = -1,
    columns: Int = 6,
    pageSize: Int = 30,
    onSelectIndex: (Int) -> Unit,
    firstItemFocusRequester: FocusRequester? = null,
    leftExitFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier
) {
    val safePageSize = pageSize.coerceAtLeast(10)
    val totalGroups = ((episodes.size + safePageSize - 1) / safePageSize).coerceAtLeast(1)
    var selectedGroup by remember(episodes.size, currentIndex) {
        mutableIntStateOf((currentIndex / safePageSize).coerceIn(0, totalGroups - 1))
    }
    val groupRowState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val gridFirstFocus = remember { FocusRequester() }
    val groupFocusRequesters = remember(totalGroups) { List(totalGroups) { FocusRequester() } }

    val startIdx = selectedGroup * safePageSize
    val endIdx = (startIdx + safePageSize).coerceAtMost(episodes.size)
    val visibleSlice = if (startIdx < endIdx) episodes.subList(startIdx, endIdx) else emptyList()

    LaunchedEffect(selectedGroup, currentIndex) {
        runCatching { groupRowState.animateScrollToItem(selectedGroup) }
        val localTarget = if (currentIndex in startIdx until endIdx) {
            (currentIndex - startIdx - columns).coerceAtLeast(0)
        } else {
            0
        }
        runCatching { gridState.scrollToItem(localTarget) }
    }

    Column(modifier = modifier) {
        if (totalGroups > 1) {
            LazyRow(
                state = groupRowState,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(totalGroups, key = { it }) { groupIdx ->
                    val from = groupIdx * safePageSize + 1
                    val to = ((groupIdx + 1) * safePageSize).coerceAtMost(episodes.size)
                    val isSelected = groupIdx == selectedGroup
                    var focused by remember { mutableIntStateOf(0) }
                    Box(
                        modifier = Modifier
                            .focusRequester(groupFocusRequesters[groupIdx])
                            .focusProperties {
                                if (groupIdx == 0 && leftExitFocusRequester != null) {
                                    left = leftExitFocusRequester
                                }
                                down = gridFirstFocus
                            }
                            .tramaFocusableGlass(
                                shape = RoundedCornerShape(10.dp),
                                selected = isSelected,
                                onFocusChange = { focused = if (it) 1 else 0 },
                                onClick = { selectedGroup = groupIdx }
                            )
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "$from-$to",
                            fontSize = 13.sp,
                            fontWeight = if (isSelected || focused == 1) FontWeight.SemiBold else FontWeight.Medium,
                            color = when {
                                focused == 1 -> TramaPalette.PureBlack
                                isSelected -> TramaPalette.PureWhite
                                else -> TramaPalette.TextSecondary
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 18.dp, start = 4.dp, end = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val currentInSlice = currentIndex in startIdx until endIdx
            itemsIndexed(visibleSlice, key = { localIdx, ep -> "${startIdx + localIdx}_${ep.number}" }) { localIdx, episode ->
                val absoluteIdx = startIdx + localIdx
                val isCurrent = absoluteIdx == currentIndex
                val isWatched = watchedUpToIndex >= 0 && absoluteIdx <= watchedUpToIndex && !isCurrent
                val isFocusTarget = if (currentInSlice) isCurrent else (localIdx == 0)
                var focused by remember { mutableIntStateOf(0) }
                val isFirstColumn = (localIdx % columns) == 0

                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .then(if (localIdx == 0) Modifier.focusRequester(gridFirstFocus) else Modifier)
                        .then(
                            if (isFocusTarget && firstItemFocusRequester != null) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                        .focusProperties {
                            if (isFirstColumn && leftExitFocusRequester != null) {
                                left = leftExitFocusRequester
                            }
                            if (localIdx < columns && totalGroups > 1) {
                                up = groupFocusRequesters[selectedGroup.coerceIn(0, totalGroups - 1)]
                            }
                        }
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(10.dp),
                            selected = isCurrent,
                            unfocusedBg = if (isWatched) Color(0xFF14141A) else Color(0xFF1B1B23),
                            onFocusChange = { focused = if (it) 1 else 0 },
                            onClick = { onSelectIndex(absoluteIdx) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isCurrent) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(
                                        if (focused == 1) TramaPalette.Accent else TramaPalette.AccentLight,
                                        CircleShape
                                    )
                            )
                        }
                        Text(
                            text = "${episode.number}",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 15.sp,
                                fontWeight = if (isCurrent || focused == 1) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = when {
                                focused == 1 -> TramaPalette.PureBlack
                                isCurrent -> TramaPalette.PureWhite
                                isWatched -> TramaPalette.TextMuted
                                else -> TramaPalette.TextPrimary
                            }
                        )
                    }
                }
            }
        }
    }
}
