package com.poixtig.trama

import android.app.Application
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.poixtig.trama.di.TramaContainer
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Application bootstrap with strict 192 MB Dalvik heap discipline:
 * - Coil RGB_565 decoding (50% less RAM per poster)
 * - 16 MB in-memory bitmap cache cap
 * - Isolated OkHttp connection pool for covers
 */
class TramaApplication : Application(), ImageLoaderFactory {

    val container: TramaContainer by lazy { TramaContainer(this) }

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
            .crossfade(160)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(16 * 1024 * 1024)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "trama_cover_disk_cache"))
                    .maxSizeBytes(64L * 1024L * 1024L)
                    .build()
            }
            .build()
    }
}
