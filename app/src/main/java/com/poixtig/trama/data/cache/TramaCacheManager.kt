package com.poixtig.trama.data.cache

import android.content.Context
import coil.Coil
import com.poixtig.trama.diagnostics.TramaDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class CacheEvictionReport(
    val beforeBytes: Long,
    val afterBytes: Long,
    val deletedFiles: Int
)

/**
 * Unified disk cache budget manager across Trama's storage tiers:
 * 1. OTA APK leftovers (`cacheDir/updates`)
 * 2. Go core native cover cache (`filesDir/trama_core/covers-v1`)
 * 3. Coil poster disk cache (`cacheDir/trama_cover_disk_cache`)
 * 4. Drama detail metadata cache (`cacheDir/detail_cache`)
 *
 * When total size exceeds the configured ceiling (default 128 MB), oldest redundant files
 * are evicted in priority order down to an 80% high-water mark to avoid thrashing.
 */
class TramaCacheManager(
    private val appContext: Context,
    private val detailCache: DetailCache
) {
    private val updatesDir: File get() = File(appContext.cacheDir, "updates")
    private val coreCoversDir: File get() = File(File(appContext.filesDir, "trama_core"), "covers-v1")
    private val coilDiskDir: File get() = File(appContext.cacheDir, "trama_cover_disk_cache")
    private val detailCacheDir: File get() = File(appContext.cacheDir, "detail_cache")

    suspend fun totalCacheBytes(): Long = withContext(Dispatchers.IO) {
        dirSize(updatesDir) + dirSize(coreCoversDir) + dirSize(coilDiskDir) + dirSize(detailCacheDir)
    }

    suspend fun enforceBudget(
        maxMb: Int,
        cleanStaleApks: Boolean = true
    ): CacheEvictionReport = withContext(Dispatchers.IO) {
        val safeMaxMb = maxMb.coerceIn(MIN_LIMIT_MB, MAX_LIMIT_MB)
        val limitBytes = safeMaxMb.toLong() * MB
        val targetBytes = (limitBytes * EVICT_TARGET_RATIO).toLong()

        val before = dirSize(updatesDir) + dirSize(coreCoversDir) + dirSize(coilDiskDir) + dirSize(detailCacheDir)
        var current = before
        var deleted = 0

        // 1. Always prune stale downloaded OTA APKs older than 1 hour (or all APKs when over budget)
        if (cleanStaleApks && updatesDir.isDirectory) {
            val cutoff = System.currentTimeMillis() - STALE_APK_AGE_MS
            updatesDir.listFiles().orEmpty()
                .filter { it.isFile && (it.lastModified() < cutoff || current > limitBytes) }
                .sortedBy { it.lastModified() }
                .forEach { file ->
                    val sz = file.length()
                    if (file.delete()) {
                        current = (current - sz).coerceAtLeast(0L)
                        deleted++
                    }
                }
        }

        if (current > limitBytes) {
            // 2. Evict Go core native covers (LRU by mtime)
            val coreResult = evictDirectoryLru(coreCoversDir, current - targetBytes)
            current = (current - coreResult.first).coerceAtLeast(0L)
            deleted += coreResult.second
        }

        if (current > targetBytes && before > limitBytes) {
            // 3. Evict Coil disk cache files (skip active journal metadata)
            val coilResult = evictDirectoryLru(coilDiskDir, current - targetBytes, skipJournal = true)
            current = (current - coilResult.first).coerceAtLeast(0L)
            deleted += coilResult.second
        }

        if (current > limitBytes) {
            // 4. Last resort: clear detail JSON cache if still above hard limit
            val detailSize = dirSize(detailCacheDir)
            if (detailSize > 0L) {
                detailCache.clear()
                current = (current - detailSize).coerceAtLeast(0L)
                deleted++
            }
        }

        if (deleted > 0) {
            TramaDiagnostics.info(
                "CACHE",
                "自动清理冗余缓存 $deleted 项: ${formatBytes(before)} -> ${formatBytes(current)} (上限 ${safeMaxMb}MB)"
            )
        }
        CacheEvictionReport(beforeBytes = before, afterBytes = current, deletedFiles = deleted)
    }

    suspend fun clearAll(): CacheEvictionReport = withContext(Dispatchers.IO) {
        val before = dirSize(updatesDir) + dirSize(coreCoversDir) + dirSize(coilDiskDir) + dirSize(detailCacheDir)
        var deleted = 0

        detailCache.clear()
        runCatching {
            val loader = Coil.imageLoader(appContext)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        deleted += deleteChildren(updatesDir)
        deleted += deleteChildren(coreCoversDir)
        deleted += deleteChildren(coilDiskDir)
        deleted += deleteChildren(detailCacheDir)

        val after = dirSize(updatesDir) + dirSize(coreCoversDir) + dirSize(coilDiskDir) + dirSize(detailCacheDir)
        TramaDiagnostics.info("CACHE", "手动清空应用缓存: ${formatBytes(before)} -> ${formatBytes(after)}")
        CacheEvictionReport(beforeBytes = before, afterBytes = after, deletedFiles = deleted)
    }

    private fun evictDirectoryLru(
        dir: File,
        bytesToFree: Long,
        skipJournal: Boolean = false
    ): Pair<Long, Int> {
        if (bytesToFree <= 0L || !dir.isDirectory) return 0L to 0
        val candidates = collectFiles(dir)
            .filter { file ->
                if (!file.isFile) return@filter false
                if (skipJournal && file.name.startsWith("journal")) return@filter false
                true
            }
            .sortedBy { it.lastModified() }

        var freed = 0L
        var count = 0
        for (file in candidates) {
            if (freed >= bytesToFree) break
            val sz = file.length()
            if (file.delete()) {
                freed += sz
                count++
            }
        }
        return freed to count
    }

    private fun deleteChildren(dir: File): Int {
        if (!dir.isDirectory) return 0
        var count = 0
        collectFiles(dir).forEach { file ->
            if (file.delete()) count++
        }
        return count
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return collectFiles(dir).sumOf { it.length() }
    }

    private fun collectFiles(dir: File): List<File> {
        val out = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.add(dir)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            cur.listFiles()?.forEach { child ->
                if (child.isDirectory) stack.add(child) else out.add(child)
            }
        }
        return out
    }

    companion object {
        const val DEFAULT_LIMIT_MB = 128
        const val MIN_LIMIT_MB = 64
        const val MAX_LIMIT_MB = 256
        val PRESET_LIMITS_MB = listOf(64, 128, 256)

        private const val MB = 1024L * 1024L
        private const val EVICT_TARGET_RATIO = 0.80
        private const val STALE_APK_AGE_MS = 60 * 60 * 1000L

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "${bytes} B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            return String.format(java.util.Locale.US, "%.1f MB", mb)
        }
    }
}
