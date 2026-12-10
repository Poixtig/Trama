package com.poixtig.trama

import android.app.Application
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.diagnostics.TramaDiagnostics
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Application bootstrap with strict 192 MB Dalvik heap discipline:
 * - Installs unified runtime logger + crash reporter at millisecond 0
 * - Coil RGB_565 decoding (50% less RAM per poster) + 16 MB memory cap
 * - Isolated OkHttp connection pool for covers
 */
class TramaApplication : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val container: TramaContainer by lazy { TramaContainer(this) }

    override fun onCreate() {
        super.onCreate()
        TramaDiagnostics.install(this)
        appScope.launch {
            val limitMb = container.libraryStore.settings.value.cacheLimitMb
            container.cacheManager.enforceBudget(maxMb = limitMb, cleanStaleApks = true)
        }
    }

    override fun newImageLoader(): ImageLoader {
        val coverClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(6, 3, TimeUnit.MINUTES))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(coverClient)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .crossfade(140)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(16 * 1024 * 1024)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "trama_cover_disk_cache"))
                    .maxSizeBytes(((container.libraryStore.settings.value.cacheLimitMb / 2).coerceIn(32, 128)).toLong() * 1024L * 1024L)
                    .build()
            }
            .build()
    }
}
