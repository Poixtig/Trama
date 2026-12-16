package com.poixtig.trama.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.poixtig.trama.diagnostics.TramaLanLogServer
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.domain.repository.LibraryStore
import com.poixtig.trama.ui.components.DramaPosterCard
import com.poixtig.trama.ui.components.TramaPinyinEngine
import com.poixtig.trama.ui.components.TramaTvKeyboardPanel
import com.poixtig.trama.ui.theme.TramaPalette
import com.poixtig.trama.ui.theme.tramaContentSurface
import com.poixtig.trama.ui.theme.tramaFocusableGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hoisted search state kept in TramaApp so navigating into Detail/Player and pressing Back
 * preserves the exact query, paginated results, and scroll position.
 */
@Stable
class SearchUiState {
    var query by mutableStateOf("")
    var activeKeyword by mutableStateOf("")
    var showResults by mutableStateOf(false)
    var results by mutableStateOf<List<Drama>>(emptyList())
    var currentPage by mutableIntStateOf(1)
    var hasMore by mutableStateOf(false)
    var hotWords by mutableStateOf<List<String>>(emptyList())
    val gridState = LazyGridState()
}

@Composable
fun SearchScreen(
    repository: DramaRepository,
    libraryStore: LibraryStore,
    uiState: SearchUiState,
    onOpenDrama: (Drama) -> Unit,
    firstFocusRequester: FocusRequester,
    leftExitFocusRequester: FocusRequester? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by libraryStore.settings.collectAsState()
    val history = settings.searchHistory

    var pinyinCandidates by remember { mutableStateOf<List<String>>(emptyList()) }
    var onlineSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var loadMoreJob by remember { mutableStateOf<Job?>(null) }
    var statusText by remember { mutableStateOf("") }

    var lanSearchUrl by remember { mutableStateOf<String?>(null) }
    var lanQrBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    val editQueryFocus = remember { FocusRequester() }
    val firstResultFocus = remember { FocusRequester() }
    val lanServer = remember { TramaLanLogServer() }

    fun executeSearch(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        uiState.query = trimmed
        uiState.activeKeyword = trimmed
        uiState.showResults = true
        uiState.currentPage = 1
        uiState.hasMore = false
        statusText = ""

        libraryStore.updateSettings { st ->
            st.copy(searchHistory = (listOf(trimmed) + st.searchHistory.filterNot { it == trimmed }).take(12))
        }

        searchJob?.cancel()
        loadMoreJob?.cancel()
        loadMoreJob = null
        searchJob = scope.launch {
            isSearching = true
            isLoadingMore = false
            runCatching {
                repository.catalog(page = 1, query = trimmed, force = true)
            }.onSuccess { page ->
                if (uiState.activeKeyword != trimmed) return@onSuccess
                uiState.results = page.items
                uiState.currentPage = page.page
                uiState.hasMore = page.hasMore
                isSearching = false
                if (page.items.isEmpty()) {
                    statusText = "未找到与「$trimmed」相关的短剧"
                } else {
                    delay(80L)
                    runCatching { firstResultFocus.requestFocus() }
                }
            }.onFailure { err ->
                if (err is CancellationException || uiState.activeKeyword != trimmed) return@onFailure
                isSearching = false
                statusText = err.message ?: "搜索失败，请重试"
            }
        }
    }

    fun loadMoreResults() {
        val kw = uiState.activeKeyword
        if (kw.isBlank() || isSearching || isLoadingMore || !uiState.hasMore) return
        val nextPage = uiState.currentPage + 1
        loadMoreJob?.cancel()
        loadMoreJob = scope.launch {
            isLoadingMore = true
            runCatching {
                repository.catalog(page = nextPage, query = kw, force = false)
            }.onSuccess { page ->
                if (uiState.activeKeyword != kw) return@onSuccess
                val merged = (uiState.results + page.items).distinctBy { it.id }
                uiState.hasMore = page.hasMore && merged.size > uiState.results.size
                uiState.results = merged
                uiState.currentPage = page.page
                isLoadingMore = false
            }.onFailure { err ->
                if (err is CancellationException || uiState.activeKeyword != kw) return@onFailure
                isLoadingMore = false
            }
        }
    }

    // Back from Stage 2 (results) returns to Stage 1 (keyboard input)
    BackHandler(enabled = uiState.showResults) {
        searchJob?.cancel()
        loadMoreJob?.cancel()
        isSearching = false
        isLoadingMore = false
        uiState.showResults = false
        scope.launch {
            delay(60L)
            runCatching { firstFocusRequester.requestFocus() }
        }
    }

    // Warm offline pinyin dictionary + hot drama titles from ranking board
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { TramaPinyinEngine.ensureLoaded(context) }
        if (uiState.hotWords.isEmpty()) {
            runCatching { repository.rankings(boardId = "hongguo-hot", page = 1) }
                .onSuccess { page ->
                    val titles = page.items.map { it.drama.title.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(10)
                    if (titles.isNotEmpty()) uiState.hotWords = titles
                }
        }
    }

    // Live local pinyin candidates + debounced online suggestions
    LaunchedEffect(uiState.query) {
        val trimmed = uiState.query.trim()
        if (trimmed.isEmpty()) {
            pinyinCandidates = emptyList()
            onlineSuggestions = emptyList()
            return@LaunchedEffect
        }
        pinyinCandidates = withContext(Dispatchers.Default) {
            TramaPinyinEngine.lookupCandidates(context, trimmed, limit = 10)
        }
        delay(220L)
        runCatching { repository.suggestions(trimmed) }
            .onSuccess { onlineSuggestions = it }
    }

    // On-demand LAN Phone QR search server (only active in Stage 1 input mode)
    DisposableEffect(uiState.showResults) {
        if (!uiState.showResults) {
            val url = lanServer.start(path = "/search") { remoteKw ->
                scope.launch(Dispatchers.Main) {
                    if (remoteKw.isNotBlank()) executeSearch(remoteKw)
                }
            }
            if (!url.isNullOrBlank()) {
                lanSearchUrl = url
                lanQrBitmap = TramaLanLogServer.generateQrBitmap(url, 260)?.asImageBitmap()
            }
        } else {
            lanServer.stop()
        }
        onDispose { lanServer.stop() }
    }

    // Infinite scroll pagination in Stage 2
    LaunchedEffect(uiState.showResults, uiState.results.size, uiState.hasMore) {
        if (!uiState.showResults || !uiState.hasMore || uiState.results.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            uiState.gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }.distinctUntilChanged().collect { lastVisible ->
            if (lastVisible >= uiState.results.lastIndex - 5 && uiState.hasMore && !isSearching && !isLoadingMore) {
                loadMoreResults()
            }
        }
    }

    if (!uiState.showResults) {
        // STAGE 1: Onda-inspired 3-Column TV Search (Keyboard | Suggest+History+Hot | Phone QR)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Column 1: Custom TV Keyboard (9-Key Cross-Wheel / Full + Offline Pinyin)
            TramaTvKeyboardPanel(
                query = uiState.query,
                pinyinCandidates = pinyinCandidates,
                firstFocusRequester = firstFocusRequester,
                leftExitFocusRequester = leftExitFocusRequester,
                onQueryChange = { uiState.query = it },
                onCommitCandidate = { word ->
                    uiState.query = TramaPinyinEngine.applyCandidate(uiState.query, word)
                },
                onExecuteSearch = { executeSearch(it) },
                modifier = Modifier.weight(0.41f)
            )

            // Column 2: Live Suggestions OR Search History + Hot Drama Picks
            Column(
                modifier = Modifier
                    .weight(0.35f)
                    .fillMaxHeight()
                    .tramaContentSurface(shape = RoundedCornerShape(22.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val liveItems = remember(uiState.query, onlineSuggestions, pinyinCandidates) {
                    if (uiState.query.isBlank()) emptyList()
                    else (onlineSuggestions + pinyinCandidates).distinct().take(12)
                }

                if (liveItems.isNotEmpty()) {
                    Text(
                        text = "实时联想（点击直接搜索）",
                        color = TramaPalette.PureWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(liveItems) { item ->
                            SearchWordRow(text = item, onClick = { executeSearch(item) })
                        }
                    }
                } else {
                    if (history.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "最近搜索",
                                color = TramaPalette.PureWhite,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            var clearFocused by remember { mutableStateOf(false) }
                            Box(
                                modifier = Modifier
                                    .tramaFocusableGlass(
                                        shape = RoundedCornerShape(8.dp),
                                        onFocusChange = { clearFocused = it },
                                        onClick = {
                                            libraryStore.updateSettings { it.copy(searchHistory = emptyList()) }
                                        }
                                    )
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "清空",
                                    fontSize = 12.sp,
                                    color = if (clearFocused) TramaPalette.PureBlack else TramaPalette.TextSecondary
                                )
                            }
                        }
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(if (uiState.hotWords.isNotEmpty()) 0.44f else 1f)
                        ) {
                            items(history.take(6)) { kw ->
                                SearchWordRow(text = kw, onClick = { executeSearch(kw) })
                            }
                        }
                    }

                    if (uiState.hotWords.isNotEmpty()) {
                        Text(
                            text = "热门短剧推荐",
                            color = TramaPalette.PureWhite,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(uiState.hotWords) { title ->
                                SearchWordRow(text = title, onClick = { executeSearch(title) })
                            }
                        }
                    } else if (history.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "左侧输入拼音首字母\n或使用右侧微信扫码搜剧",
                                color = TramaPalette.TextMuted,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }
            }

            // Column 3: Phone WeChat QR Search Card
            Column(
                modifier = Modifier
                    .weight(0.24f)
                    .fillMaxHeight()
                    .tramaContentSurface(shape = RoundedCornerShape(22.dp))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "手机扫码搜剧",
                    color = TramaPalette.PureWhite,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "同一 Wi-Fi 下扫码输入\n电视立即同步搜索",
                    color = TramaPalette.TextMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 17.sp
                )
                Spacer(modifier = Modifier.height(14.dp))
                val qr = lanQrBitmap
                if (qr != null) {
                    Box(
                        modifier = Modifier
                            .size(148.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qr,
                            contentDescription = "手机扫码搜剧二维码",
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = lanSearchUrl.orEmpty(),
                        color = TramaPalette.TextMuted,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "未检测到局域网连接",
                        color = TramaPalette.TextMuted,
                        fontSize = 12.sp
                    )
                }
            }
        }
    } else {
        // STAGE 2: Full-Screen 5-Column Paginated Search Results
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    var backBtnFocused by remember { mutableStateOf(false) }
                    Box(
                        modifier = Modifier
                            .focusRequester(editQueryFocus)
                            .then(
                                if (leftExitFocusRequester != null) {
                                    Modifier.focusProperties { left = leftExitFocusRequester }
                                } else {
                                    Modifier
                                }
                            )
                            .tramaFocusableGlass(
                                shape = RoundedCornerShape(12.dp),
                                onFocusChange = { backBtnFocused = it },
                                onClick = {
                                    uiState.showResults = false
                                    scope.launch {
                                        delay(60L)
                                        runCatching { firstFocusRequester.requestFocus() }
                                    }
                                }
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "修改搜索词",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (backBtnFocused) TramaPalette.PureBlack else TramaPalette.PureWhite
                        )
                    }

                    Text(
                        text = "「${uiState.activeKeyword}」",
                        color = TramaPalette.PureWhite,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = if (uiState.results.isNotEmpty()) "共 ${uiState.results.size} 部 · 返回键改词" else "返回键改词",
                    color = TramaPalette.TextMuted,
                    fontSize = 13.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            when {
                isSearching -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = TramaPalette.PureWhite)
                    }
                }

                uiState.results.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = statusText.ifBlank { "未找到相关短剧" },
                            color = TramaPalette.TextSecondary,
                            fontSize = 15.sp
                        )
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        state = uiState.gridState,
                        columns = GridCells.Fixed(5),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                        contentPadding = PaddingValues(top = 10.dp, bottom = 32.dp, start = 8.dp, end = 8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(uiState.results, key = { idx, d -> "${d.id}_$idx" }) { idx, drama ->
                            DramaPosterCard(
                                drama = drama,
                                repository = repository,
                                onClick = { onOpenDrama(drama) },
                                focusRequester = if (idx == 0) firstResultFocus else null,
                                leftExitFocusRequester = if (idx % 5 == 0) leftExitFocusRequester else null
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchWordRow(
    text: String,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tramaFocusableGlass(
                shape = RoundedCornerShape(11.dp),
                focusScale = 1.02f,
                onFocusChange = { focused = it },
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (focused) TramaPalette.PureBlack else TramaPalette.PureWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "搜",
            fontSize = 12.sp,
            color = if (focused) Color(0xFF2C2C32) else TramaPalette.TextMuted
        )
    }
}
