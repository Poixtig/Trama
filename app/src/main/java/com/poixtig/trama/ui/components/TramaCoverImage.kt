package com.poixtig.trama.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.ui.theme.TramaPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

/**
 * Bounded in-memory LRU cache (max 300 entries) mapping dramaId -> Go-resolved local JPEG/WebP
 * cover path, plus a 4-permit Semaphore so rapid TV grid scrolling never floods the Go JNI bridge.
 */
object TramaCoverCache {
    private const val MAX_ENTRIES = 300
    private val map = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_ENTRIES
    }
    private val resolveSemaphore = Semaphore(permits = 4)

    @Synchronized
    fun get(dramaId: String): String? {
        if (dramaId.isBlank()) return null
        return map[dramaId]
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun put(dramaId: String, path: String) {
        if (dramaId.isBlank() || path.isBlank()) return
        map[dramaId] = path
    }

    suspend fun resolveWithThrottle(
        drama: Drama,
        repository: DramaRepository
    ): String? {
        get(drama.id)?.let { return it }
        val first = resolveSemaphore.withPermit {
            get(drama.id)?.let { return@withPermit it }
            runCatching { repository.resolveCoverPath(drama, force = false) }.getOrNull()
        }
        if (!first.isNullOrBlank() && File(first).exists()) {
            put(drama.id, first)
            return first
        }
        delay(280L)
        return resolveSemaphore.withPermit {
            get(drama.id)?.let { return@withPermit it }
            val second = runCatching { repository.resolveCoverPath(drama, force = true) }.getOrNull()
            if (!second.isNullOrBlank() && File(second).exists()) {
                put(drama.id, second)
                second
            } else {
                null
            }
        }
    }
}

private fun looksLikeHeicUrl(url: String): Boolean {
    val lower = url.lowercase()
    return lower.contains(".heic") || lower.contains(".heif") || lower.contains("~tplv-heic")
}

/**
 * Unified resilient cover image component used across Home, Ranking, Category, Library, Search,
 * and Detail screens. Handles HEIC transcoding via throttled Go fallback, LRU path caching,
 * single-retry recovery, and clean obsidian typographic placeholder if both sources fail.
 */
@Composable
fun TramaCoverImage(
    drama: Drama,
    repository: DramaRepository,
    widthPx: Int = 260,
    heightPx: Int = 380,
    contentDescription: String? = drama.title,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val initialLocal = remember(drama.id) { TramaCoverCache.get(drama.id) }
    val needImmediateFallback = remember(drama.id, drama.cover, initialLocal) {
        initialLocal == null && (drama.cover.isBlank() || looksLikeHeicUrl(drama.cover))
    }

    var activeModel by remember(drama.id, drama.cover) {
        mutableStateOf<Any?>(
            when {
                initialLocal != null -> File(initialLocal)
                needImmediateFallback -> null
                else -> drama.cover
            }
        )
    }
    var fallbackRequested by remember(drama.id, drama.cover) { mutableStateOf(needImmediateFallback) }
    var imageLoaded by remember(drama.id, drama.cover) { mutableStateOf(false) }
    var exhausted by remember(drama.id, drama.cover) { mutableStateOf(false) }
    var fallbackAttempts by remember(drama.id, drama.cover) { mutableIntStateOf(0) }

    LaunchedEffect(drama.id, fallbackRequested) {
        if (!fallbackRequested) return@LaunchedEffect
        if (fallbackAttempts >= 1) {
            exhausted = true
            return@LaunchedEffect
        }
        fallbackAttempts++
        val resolved = TramaCoverCache.resolveWithThrottle(drama, repository)
        if (!resolved.isNullOrBlank()) {
            activeModel = File(resolved)
            exhausted = false
        } else if (drama.cover.isNotBlank() && activeModel == null) {
            activeModel = drama.cover
        } else {
            exhausted = true
        }
    }

    val imageRequest = remember(activeModel, widthPx, heightPx) {
        activeModel?.let { model ->
            ImageRequest.Builder(context)
                .data(model)
                .size(Size(widthPx, heightPx))
                .crossfade(140)
                .build()
        }
    }

    Box(
        modifier = modifier
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF1D1D24), Color(0xFF131318), Color(0xFF0E0E13))
                )
            )
            .tramaOrangeShimmer(enabled = !imageLoaded && !exhausted),
        contentAlignment = Alignment.Center
    ) {
        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onSuccess = {
                    imageLoaded = true
                    exhausted = false
                },
                onError = {
                    if (!fallbackRequested) {
                        fallbackRequested = true
                    } else {
                        exhausted = true
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (!imageLoaded && exhausted) {
            Text(
                text = drama.title.take(6),
                color = TramaPalette.TextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp)
            )
        }
    }
}
