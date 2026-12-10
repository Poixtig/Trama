package com.poixtig.trama.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass

/**
 * Reusable 50-episode grouped selector for both DetailScreen and PlayerScreen drawer.
 * Includes safe contentPadding to prevent 1.04x focus-scale clipping and optional
 * deterministic D-Pad focus bridge hooks for two-column TV layouts.
 */
@Composable
fun EpisodeGroupedGrid(
    episodes: List<Episode>,
    currentIndex: Int,
    columns: Int = 6,
    onSelectIndex: (Int) -> Unit,
    firstItemFocusRequester: FocusRequester? = null,
    leftExitFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier
) {
    val pageSize = 50
    val totalGroups = ((episodes.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    var selectedGroup by remember(episodes.size, currentIndex) {
        mutableIntStateOf((currentIndex / pageSize).coerceIn(0, totalGroups - 1))
    }

    val startIdx = selectedGroup * pageSize
    val endIdx = (startIdx + pageSize).coerceAtMost(episodes.size)
    val visibleSlice = if (startIdx < endIdx) episodes.subList(startIdx, endIdx) else emptyList()

    Column(modifier = modifier) {
        if (totalGroups > 1) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(totalGroups) { groupIdx ->
                    val from = groupIdx * pageSize + 1
                    val to = ((groupIdx + 1) * pageSize).coerceAtMost(episodes.size)
                    var focused by remember { mutableIntStateOf(0) }
                    Box(
                        modifier = Modifier
                            .then(
                                if (groupIdx == 0 && leftExitFocusRequester != null) {
                                    Modifier.focusProperties { left = leftExitFocusRequester }
                                } else {
                                    Modifier
                                }
                            )
                            .tramaFocusableGlass(
                                shape = RoundedCornerShape(10.dp),
                                selected = groupIdx == selectedGroup,
                                onFocusChange = { focused = if (it) 1 else 0 },
                                onClick = { selectedGroup = groupIdx }
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "$from-$to",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (focused == 1) TramaPalette.PureBlack else TramaPalette.PureWhite
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 18.dp, start = 4.dp, end = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val currentInSlice = currentIndex in startIdx until endIdx
            itemsIndexed(visibleSlice) { localIdx, episode ->
                val absoluteIdx = startIdx + localIdx
                val isCurrent = absoluteIdx == currentIndex
                val isFocusTarget = if (currentInSlice) isCurrent else (localIdx == 0)
                var focused by remember { mutableIntStateOf(0) }
                val isFirstColumn = (localIdx % columns) == 0
                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .then(
                            if (isFocusTarget && firstItemFocusRequester != null) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                        .then(
                            if (isFirstColumn && leftExitFocusRequester != null) {
                                Modifier.focusProperties { left = leftExitFocusRequester }
                            } else {
                                Modifier
                            }
                        )
                        .tramaFocusableGlass(
                            shape = RoundedCornerShape(10.dp),
                            selected = isCurrent,
                            onFocusChange = { focused = if (it) 1 else 0 },
                            onClick = { onSelectIndex(absoluteIdx) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${episode.number}",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (isCurrent || focused == 1) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (focused == 1) TramaPalette.PureBlack else TramaPalette.PureWhite
                    )
                }
            }
        }
    }
}
