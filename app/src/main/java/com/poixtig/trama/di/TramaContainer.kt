package com.poixtig.trama.di

import android.content.Context
import com.poixtig.trama.data.cache.DetailCache
import com.poixtig.trama.data.cache.TramaCacheManager
import com.poixtig.trama.data.local.SharedPrefsLibraryStore
import com.poixtig.trama.data.nativebridge.JniNativeGateway
import com.poixtig.trama.data.nativebridge.NativeGateway
import com.poixtig.trama.data.repository.HongguoDramaRepository
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.domain.repository.LibraryStore
import com.poixtig.trama.player.PlaybackController
import com.poixtig.trama.updater.UpdateChecker
import java.io.File

/**
 * Lightweight manual dependency container (zero reflection / zero Hilt heap overhead).
 */
class TramaContainer(private val appContext: Context) {

    val nativeGateway: NativeGateway by lazy { JniNativeGateway() }

    private val detailCache: DetailCache by lazy {
        DetailCache(File(appContext.cacheDir, "detail_cache"))
    }

    val cacheManager: TramaCacheManager by lazy {
        TramaCacheManager(appContext, detailCache)
    }

    val dramaRepository: DramaRepository by lazy {
        HongguoDramaRepository(
            gateway = nativeGateway,
            detailCache = detailCache
        )
    }

    val libraryStore: LibraryStore by lazy {
        SharedPrefsLibraryStore(appContext)
    }

    val updateChecker: UpdateChecker by lazy {
        UpdateChecker(appContext)
    }

    fun readBundledUpstreamConfig(): String? = runCatching {
        appContext.assets.open("upstream.json").bufferedReader().use { it.readText() }
    }.getOrNull()

    fun trimMemory() {
        detailCache.trimMemory()
    }

    fun coreDataDir(): String {
        val dir = File(appContext.filesDir, "trama_core")
        if (!dir.exists()) dir.mkdirs()
        return dir.absolutePath
    }

    fun createPlaybackController(
        drama: Drama,
        episodes: List<Episode>,
        initialIndex: Int
    ): PlaybackController = PlaybackController(
        context = appContext,
        drama = drama,
        episodes = episodes,
        initialEpisodeIndex = initialIndex,
        repository = dramaRepository,
        libraryStore = libraryStore
    )
}
