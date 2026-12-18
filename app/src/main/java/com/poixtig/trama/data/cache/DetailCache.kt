package com.poixtig.trama.data.cache

import com.poixtig.trama.BuildConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Standalone two-tier cache (in-memory 10m + disk 6h) for raw DramaDetail JSON payloads.
 * Decoupled from network repository so cache policy can evolve independently.
 */
class DetailCache(
    private val cacheDir: File,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    private data class Entry(val raw: JsonObject, val storedAtMs: Long)

    private val memory = ConcurrentHashMap<String, Entry>()
    private val diskFile = File(cacheDir, "trama_detail_cache.json")

    fun getFresh(dramaId: String, nowMs: Long = System.currentTimeMillis()): JsonObject? {
        val mem = memory[dramaId]
        if (mem != null && nowMs - mem.storedAtMs < MEMORY_TTL_MS) {
            return mem.raw
        }
        val disk = readFromDisk(dramaId) ?: return null
        memory[dramaId] = disk
        return if (nowMs - disk.storedAtMs < DISK_TTL_MS) disk.raw else null
    }

    fun getStaleFallback(dramaId: String): JsonObject? {
        return memory[dramaId]?.raw ?: readFromDisk(dramaId)?.raw
    }

    fun put(dramaId: String, raw: JsonObject, nowMs: Long = System.currentTimeMillis()) {
        val entry = Entry(raw, nowMs)
        memory[dramaId] = entry
        if (memory.size > MAX_ENTRIES) {
            val oldest = memory.entries.minByOrNull { it.value.storedAtMs }
            if (oldest != null) memory.remove(oldest.key)
        }
        writeToDisk(dramaId, entry, nowMs)
    }

    fun trimMemory() {
        memory.clear()
    }

    fun clear() {
        memory.clear()
        runCatching { if (diskFile.exists()) diskFile.delete() }
    }

    @Synchronized
    private fun readFromDisk(dramaId: String): Entry? {
        return runCatching {
            if (!diskFile.exists()) return null
            val root = json.parseToJsonElement(diskFile.readText()).jsonObject
            val entryObj = root[dramaId]?.jsonObject ?: return null
            val appVersion = entryObj["appVersion"]?.jsonPrimitive?.intOrNull ?: 0
            if (appVersion != BuildConfig.VERSION_CODE) return null
            val storedAt = entryObj["storedAt"]?.jsonPrimitive?.longOrNull ?: return null
            val raw = entryObj["raw"]?.jsonObject ?: return null
            Entry(raw, storedAt)
        }.getOrNull()
    }

    @Synchronized
    private fun writeToDisk(dramaId: String, entry: Entry, nowMs: Long) {
        runCatching {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            val existing = if (diskFile.exists()) {
                runCatching { json.parseToJsonElement(diskFile.readText()).jsonObject.toMutableMap() }
                    .getOrDefault(mutableMapOf())
            } else {
                mutableMapOf()
            }
            existing[dramaId] = buildJsonObject {
                put("appVersion", BuildConfig.VERSION_CODE)
                put("storedAt", entry.storedAtMs)
                put("raw", entry.raw)
            }
            // Evict expired and oldest overflow disk entries
            val cutoff = nowMs - DISK_TTL_MS
            val fresh = existing.entries
                .mapNotNull { (k, v) ->
                    val ts = runCatching { v.jsonObject["storedAt"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: 0L
                    if (ts >= cutoff) Triple(k, v, ts) else null
                }
                .sortedByDescending { it.third }
                .take(MAX_ENTRIES)
                .associate { it.first to it.second }
            val tmpFile = File(cacheDir, "${diskFile.name}.tmp")
            tmpFile.writeText(JsonObject(fresh).toString())
            if (!tmpFile.renameTo(diskFile)) {
                tmpFile.copyTo(diskFile, overwrite = true)
                tmpFile.delete()
            }
        }
    }

    companion object {
        private const val MEMORY_TTL_MS = 10 * 60 * 1000L
        private const val DISK_TTL_MS = 6 * 60 * 60 * 1000L
        private const val MAX_ENTRIES = 60
    }
}
