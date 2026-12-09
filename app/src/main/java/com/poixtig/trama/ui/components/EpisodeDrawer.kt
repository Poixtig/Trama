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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass

/**
 * Reusable 50-episode grouped selector for both DetailScreen and PlayerScreen drawer.
 * Prevents exhausting D-pad scrolling across 80-120 episode short dramas.
 */
@Composable
fun EpisodeGroupedGrid(
    episodes: List<Episode>,
    currentIndex: Int,
    columns: Int = 6,
    onSelectIndex: (Int) -> Unit,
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
                modifier = Modifier.fillMaxWidth()
            ) {
                items(totalGroups) { groupIdx ->
                    val from = groupIdx * pageSize + 1
                    val to = ((groupIdx + 1) * pageSize).coerceAtMost(episodes.size)
                    var focused by remember { mutableIntStateOf(0) }
                    Box(
                        modifier = Modifier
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
            Spacer(modifier = Modifier.height(14.dp))
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(visibleSlice) { localIdx, episode ->
                val absoluteIdx = startIdx + localIdx
                val isCurrent = absoluteIdx == currentIndex
                var focused by remember { mutableIntStateOf(0) }
                Box(
                    modifier = Modifier
                        .height(44.dp)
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
