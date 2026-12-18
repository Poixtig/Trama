package com.poixtig.trama

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.os.SystemClock
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.poixtig.trama.di.TramaContainer
import com.poixtig.trama.diagnostics.TramaDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Application bootstrap with strict 192 MB Dalvik heap discipline:
 * - Installs unified runtime logger + crash reporter at millisecond 0
 * - Responds to Android TV onTrimMemory/onLowMemory to prevent 12h+ OOM on 1 GB boxes
 * - Periodic 30-min disk cache budget enforcement on foreground resume
 * - Coil RGB_565 decoding (50% less RAM per poster) + 18 MB memory cap
 * - IPv4-first DNS + standard browser/CDN headers + fast connect timeout for cover reliability
 */
class TramaApplication : Application(), ImageLoaderFactory {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastBudgetCheckElapsedMs = AtomicLong(0L)

    val container: TramaContainer by lazy { TramaContainer(this) }

    override fun onCreate() {
        super.onCreate()
        TramaDiagnostics.install(this)
        maybeEnforceCacheBudget(force = true)
    }

    fun maybeEnforceCacheBudget(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val prev = lastBudgetCheckElapsedMs.get()
        if (!force && prev > 0L && now - prev < CACHE_BUDGET_INTERVAL_MS) return
        if (!lastBudgetCheckElapsedMs.compareAndSet(prev, now)) return
        appScope.launch {
            runCatching {
                val limitMb = container.libraryStore.settings.value.cacheLimitMb
                container.cacheManager.enforceBudget(maxMb = limitMb, cleanStaleApks = true)
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            trimRuntimeCaches("onTrimMemory(level=$level)")
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        trimRuntimeCaches("onLowMemory")
    }

    private fun trimRuntimeCaches(reason: String) {
        runCatching { Coil.imageLoader(this).memoryCache?.clear() }
        runCatching { com.poixtig.trama.ui.components.TramaCoverCache.clear() }
        runCatching { container.trimMemory() }
        TramaDiagnostics.info("MEM", "触发低内存保护 ($reason)，已释放海报与详情内存缓存")
    }

    override fun newImageLoader(): ImageLoader {
        val ipv4FirstDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val all = Dns.SYSTEM.lookup(hostname)
                val v4 = all.filterIsInstance<Inet4Address>()
                return if (v4.isNotEmpty()) v4 + all.filterNot { it is Inet4Address } else all
            }
        }

        val headerInterceptor = Interceptor { chain ->
            val req = chain.request()
            val builder = req.newBuilder()
            if (req.header("User-Agent") == null) {
                builder.header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 11; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                )
            }
            if (req.header("Accept") == null) {
                builder.header("Accept", "image/webp,image/jpeg,image/png,image/*,*/*;q=0.8")
            }
            chain.proceed(builder.build())
        }

        val coverClient = OkHttpClient.Builder()
            .dns(ipv4FirstDns)
            .addInterceptor(headerInterceptor)
            .connectionPool(ConnectionPool(10, 3, TimeUnit.MINUTES))
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(coverClient)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .crossfade(140)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(18 * 1024 * 1024)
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

    companion object {
        private const val CACHE_BUDGET_INTERVAL_MS = 30 * 60 * 1000L
    }
}
