package com.poixtig.trama.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.ui.components.DramaPosterCard
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(
    repository: DramaRepository,
    onOpenDrama: (Drama) -> Unit,
    firstFocusRequester: FocusRequester? = null
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var results by remember { mutableStateOf<List<Drama>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("输入剧名、演员或关键词搜索红果短剧") }

    fun executeSearch(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        query = trimmed
        scope.launch {
            isSearching = true
            statusText = ""
            runCatching {
                repository.catalog(page = 1, query = trimmed, force = true)
            }.onSuccess { page ->
                results = page.items
                isSearching = false
                if (page.items.isEmpty()) statusText = "未找到与「$trimmed」相关的短剧"
            }.onFailure { err ->
                isSearching = false
                statusText = err.message ?: "搜索失败，请重试"
            }
        }
    }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(280L)
        runCatching { repository.suggestions(trimmed) }.onSuccess { suggestions = it }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(TramaPalette.GlassSurface)
                    .border(1.5.dp, TramaPalette.HairlineBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "搜索红果短剧...",
                        color = TramaPalette.TextMuted,
                        fontSize = 16.sp
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(color = TramaPalette.PureWhite),
                    cursorBrush = SolidColor(TramaPalette.PureWhite),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { executeSearch(query) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (firstFocusRequester != null) Modifier.focusRequester(firstFocusRequester) else Modifier)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            var btnFocused by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .height(50.dp)
                    .tramaFocusableGlass(
                        onFocusChange = { btnFocused = it },
                        onClick = { executeSearch(query) }
                    )
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "搜索",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (btnFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                )
            }
        }

        if (suggestions.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                items(suggestions.take(10)) { item ->
                    var chipFocused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .tramaFocusableGlass(
                                shape = RoundedCornerShape(18.dp),
                                onFocusChange = { chipFocused = it },
                                onClick = { executeSearch(item) }
                            )
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = item,
                            fontSize = 14.sp,
                            color = if (chipFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        when {
            isSearching -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = TramaPalette.PureWhite)
                }
            }

            results.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = statusText, color = TramaPalette.TextSecondary)
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp, start = 8.dp, end = 8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(results) { drama ->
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
