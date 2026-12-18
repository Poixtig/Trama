package com.poixtig.trama.data.repository

import com.poixtig.trama.data.cache.DetailCache
import com.poixtig.trama.data.nativebridge.NativeGateway
import com.poixtig.trama.domain.model.CatalogCategory
import com.poixtig.trama.domain.model.CatalogPage
import com.poixtig.trama.domain.model.CoreException
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.DramaDetail
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.domain.model.PlaybackPlan
import com.poixtig.trama.domain.model.RankedDrama
import com.poixtig.trama.domain.model.RankingBoard
import com.poixtig.trama.domain.model.RankingPage
import com.poixtig.trama.domain.repository.DramaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicLong

/**
 * Hongguo-only implementation of DramaRepository.
 * Translates clean domain models to/from the Go core JSON protocol.
 */
class HongguoDramaRepository(
    private val gateway: NativeGateway,
    private val detailCache: DetailCache
) : DramaRepository {

    private val sessionOwner = "trama-${System.currentTimeMillis()}"
    private val readSeq = AtomicLong(1L)
    private val playbackSeq = AtomicLong(System.currentTimeMillis())

    override suspend fun initialize(dataDirPath: String, bundledUpstreamJson: String?) {
        val build = gateway.call(
            buildJsonObject {
                put("action", "initialize")
                put("directory", dataDirPath)
            }
        )
        val edition = build["edition"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (edition.isNotEmpty() && edition != SOURCE_HONGGUO) {
            throw CoreException("原生核心版本不匹配：$edition")
        }
        if (!bundledUpstreamJson.isNullOrBlank()) {
            runCatching { applyUpstreamConfig(bundledUpstreamJson) }
        }
    }

    override suspend fun applyUpstreamConfig(configJson: String) {
        gateway.call(
            buildJsonObject {
                put("action", "applyUpstreamConfig")
                put("text", configJson)
            }
        )
    }

    override suspend fun recommendations(genre: String, more: Boolean, force: Boolean): CatalogPage {
        val safeGenre = when (genre) {
            "short_play", "comic_series", "ai_series" -> genre
            else -> "short_play"
        }
        val data = readCall(
            scope = "recommendations-$safeGenre",
            payload = buildJsonObject {
                put("action", "recommendations")
                put("category", safeGenre)
                put("command", if (more) "more" else "")
                put("force", force)
            }
        )
        return parseCatalogPage(data)
    }

    override suspend fun categories(force: Boolean): List<CatalogCategory> {
        val data = readCall(
            scope = "categories-$SOURCE_HONGGUO",
            payload = buildJsonObject {
                put("action", "categories")
                put("source", SOURCE_HONGGUO)
                put("force", force)
            }
        )
        val items = data["items"]?.jsonArray.orEmpty().mapNotNull { elem ->
            val obj = elem.jsonObject
            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: ""
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            CatalogCategory(id = id, name = name)
        }
        return if (items.isEmpty()) listOf(CatalogCategory.ALL) else items
    }

    override suspend fun catalog(page: Int, query: String, category: String, force: Boolean): CatalogPage {
        val data = readCall(
            scope = "catalog-$SOURCE_HONGGUO",
            payload = buildJsonObject {
                put("action", "catalog")
                put("source", SOURCE_HONGGUO)
                put("page", page)
                put("query", query)
                put("category", category)
                put("force", force)
            }
        )
        return parseCatalogPage(data)
    }

    override suspend fun suggestions(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val data = readCall(
            scope = "suggestions",
            payload = buildJsonObject {
                put("action", "suggestions")
                put("query", query)
            },
            timeoutMs = 12_000L
        )
        return data["items"]?.jsonArray.orEmpty()
            .mapNotNull { it.jsonPrimitive.contentOrNull }
            .filter { it.isNotBlank() }
    }

    override suspend fun rankingBoards(): List<RankingBoard> {
        val data = gateway.call(buildJsonObject { put("action", "rankingBoards") })
        return data["items"]?.jsonArray.orEmpty().mapNotNull { elem ->
            val obj = elem.jsonObject
            val source = obj["source"]?.jsonPrimitive?.contentOrNull ?: SOURCE_HONGGUO
            if (source != SOURCE_HONGGUO) return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: id
            val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            RankingBoard(id = id, name = name, source = source, description = desc)
        }
    }

    override suspend fun rankings(boardId: String, page: Int, force: Boolean): RankingPage {
        val data = readCall(
            scope = "rankings-$boardId",
            payload = buildJsonObject {
                put("action", "rankings")
                put("board", boardId)
                put("page", page)
                put("force", force)
            }
        )
        val rankedItems = data["items"]?.jsonArray.orEmpty().mapIndexedNotNull { idx, elem ->
            runCatching {
                val obj = elem.jsonObject
                val dramaObj = obj["drama"]?.jsonObject ?: obj
                val rank = obj["rank"]?.jsonPrimitive?.intOrNull ?: ((page - 1) * 20 + idx + 1)
                val metric = obj["metric"]?.jsonPrimitive?.contentOrNull.orEmpty()
                RankedDrama(rank = rank, drama = parseDrama(dramaObj), metric = metric)
            }.getOrNull()
        }
        return RankingPage(
            boardId = data["boardId"]?.jsonPrimitive?.contentOrNull ?: boardId,
            items = rankedItems,
            hasMore = data["hasMore"]?.jsonPrimitive?.booleanOrNull == true,
            page = (data["page"]?.jsonPrimitive?.intOrNull ?: page).coerceAtLeast(1),
            updatedText = data["updatedText"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            warning = data["warning"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }

    override suspend fun resolveCoverPath(drama: Drama, force: Boolean): String? {
        return runCatching {
            val data = gateway.call(
                payload = buildJsonObject {
                    put("action", "cover")
                    put("drama", drama.toNativeJson())
                    put("force", force)
                },
                timeoutMs = 15_000L
            )
            val path = data["path"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (path.isBlank()) return null
            if (data["heic"]?.jsonPrimitive?.booleanOrNull == true) {
                val prepared = gateway.call(
                    payload = buildJsonObject {
                        put("action", "prepareCover")
                        put("drama", drama.toNativeJson())
                    },
                    timeoutMs = 15_000L
                )
                prepared["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: path
            } else {
                path
            }
        }.getOrNull()
    }

    override suspend fun detail(drama: Drama, forceRefresh: Boolean): DramaDetail {
        if (!forceRefresh) {
            detailCache.getFresh(drama.id)?.let { cached ->
                val parsed = parseDramaDetail(cached)
                if (parsed.episodes.isNotEmpty()) {
                    return parsed
                }
            }
        }
        return try {
            val raw = gateway.call(
                buildJsonObject {
                    put("action", "detail")
                    put("drama", drama.toNativeJson())
                }
            )
            val parsed = parseDramaDetail(raw)
            if (parsed.episodes.isNotEmpty()) {
                detailCache.put(drama.id, raw)
            }
            parsed
        } catch (err: Exception) {
            if (err is CancellationException) throw err
            val fallback = detailCache.getStaleFallback(drama.id)
            if (fallback != null) parseDramaDetail(fallback) else throw err
        }
    }

    override suspend fun resolvePlayback(drama: Drama, episode: Episode, quality: Int): PlaybackPlan {
        val data = gateway.call(
            buildJsonObject {
                put("action", "resolve")
                put("drama", drama.toNativeJson())
                put("chapter", episode.raw)
                put("index", episode.number)
                put("quality", quality)
                put("force", true)
                put("sequence", playbackSeq.incrementAndGet())
            },
            timeoutMs = 45_000L
        )
        return parsePlaybackPlan(data)
    }

    override suspend fun fallbackPlayback(current: PlaybackPlan): PlaybackPlan {
        val data = gateway.call(
            buildJsonObject {
                put("action", "fallback")
                put("session", current.session)
                put("sequence", playbackSeq.incrementAndGet())
            },
            timeoutMs = 35_000L
        )
        return parsePlaybackPlan(data)
    }

    override suspend fun preloadNext(drama: Drama, episode: Episode, quality: Int): PlaybackPlan? {
        return runCatching {
            val data = readCall(
                scope = "preload",
                payload = buildJsonObject {
                    put("action", "preload")
                    put("drama", drama.toNativeJson())
                    put("chapter", episode.raw)
                    put("index", episode.number)
                    put("quality", quality)
                    put("force", true)
                },
                timeoutMs = 28_000L
            )
            parsePlaybackPlan(data)
        }.getOrNull()
    }

    override suspend fun cancelPlayback() {
        runCatching {
            gateway.call(
                buildJsonObject {
                    put("action", "cancelPlayback")
                    put("sequence", playbackSeq.incrementAndGet())
                },
                timeoutMs = 5_000L
            )
        }
    }

    override suspend fun releaseSession(session: String) {
        if (session.isBlank()) return
        runCatching {
            gateway.call(
                buildJsonObject {
                    put("action", "release")
                    put("session", session)
                },
                timeoutMs = 5_000L
            )
        }
    }

    override suspend fun clearCaches() {
        detailCache.clear()
    }

    private suspend fun readCall(
        scope: String,
        payload: JsonObject,
        timeoutMs: Long = 35_000L
    ): JsonObject {
        val seq = readSeq.incrementAndGet()
        val safeScope = scope.replace(Regex("[^A-Za-z0-9._:-]"), "_").take(64).ifBlank { "read" }
        val withSession = buildJsonObject {
            payload.forEach { (k, v) -> put(k, v) }
            put("session", "$sessionOwner:$safeScope")
            put("sequence", seq)
        }
        return gateway.call(withSession, timeoutMs)
    }

    private fun parseCatalogPage(obj: JsonObject): CatalogPage {
        val items = obj["items"]?.jsonArray.orEmpty().mapNotNull { elem ->
            runCatching { parseDrama(elem.jsonObject) }.getOrNull()
        }
        return CatalogPage(
            items = items,
            hasMore = obj["hasMore"]?.jsonPrimitive?.booleanOrNull == true,
            page = (obj["page"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1),
            warning = obj["warning"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            fresh = obj["fresh"]?.jsonPrimitive?.booleanOrNull == true
        )
    }

    private fun parseDramaDetail(obj: JsonObject): DramaDetail {
        val drama = parseDrama(obj["drama"]?.jsonObject ?: JsonObject(emptyMap()))
        val chapters = obj["chapters"]?.jsonArray.orEmpty().mapIndexed { idx, elem ->
            val raw = elem.jsonObject
            val fallbackNum = idx + 1
            val num = raw["currentEpisode"]?.jsonPrimitive?.intOrNull
                ?: raw["currentEpisode"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                ?: fallbackNum
            Episode(
                id = raw["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                title = raw["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "第${num}集",
                number = if (num > 0) num else fallbackNum,
                vip = raw["vip"]?.jsonPrimitive?.booleanOrNull == true,
                raw = raw
            )
        }
        return DramaDetail(
            drama = drama,
            episodes = chapters,
            warning = obj["warning"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }

    private fun parseDrama(obj: JsonObject): Drama {
        val tags = (obj["tags"] as? JsonArray).orEmpty()
            .mapNotNull { it.jsonPrimitive.contentOrNull }
            .filter { it.isNotBlank() }
        return Drama(
            id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            source = obj["source"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: SOURCE_HONGGUO,
            sourceId = obj["sourceId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "短剧",
            description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            cover = obj["cover"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            episodes = obj["episodes"]?.jsonPrimitive?.intOrNull ?: 0,
            category = obj["category"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            vip = obj["vip"]?.jsonPrimitive?.booleanOrNull,
            heat = obj["heat"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            views = obj["views"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            onlineDate = obj["onlineDate"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            tags = tags,
            releaseStatus = obj["releaseStatus"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }

    private fun parsePlaybackPlan(obj: JsonObject): PlaybackPlan {
        val headers = obj["headers"]?.jsonObject?.entries?.associate { (k, v) ->
            k to (v.jsonPrimitive.contentOrNull.orEmpty())
        }.orEmpty()
        val qualities = (obj["qualities"] as? JsonArray).orEmpty()
            .mapNotNull { it.jsonPrimitive.intOrNull }
            .distinct()
            .sortedDescending()
        val locallyDecrypted = obj["decrypted"]?.jsonPrimitive?.booleanOrNull == true
        return PlaybackPlan(
            url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            headers = headers,
            decryptionKey = if (locallyDecrypted) "" else obj["decryptionKey"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            quality = obj["quality"]?.jsonPrimitive?.intOrNull ?: 0,
            qualities = qualities,
            session = obj["session"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            prefetchedBytes = obj["prefetchedBytes"]?.jsonPrimitive?.longOrNull ?: 0L,
            expiresAt = obj["expiresAt"]?.jsonPrimitive?.longOrNull ?: 0L,
            routeIndex = obj["routeIndex"]?.jsonPrimitive?.intOrNull ?: 0,
            routeCount = (obj["routeCount"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1),
            local = obj["local"]?.jsonPrimitive?.booleanOrNull == true
        )
    }

    private fun Drama.toNativeJson(): JsonObject = buildJsonObject {
        put("metadataSchema", 1)
        put("id", id)
        put("source", source.ifBlank { SOURCE_HONGGUO })
        put("sourceId", sourceId)
        put("title", title)
        put("description", description)
        put("cover", cover)
        put("episodes", episodes)
        put("category", category)
        if (vip != null) put("vip", vip)
        put("heat", heat)
        put("views", views)
        put("onlineDate", onlineDate)
        put("tags", buildJsonArray { tags.forEach { add(JsonPrimitive(it)) } })
        put("releaseStatus", releaseStatus)
    }

    companion object {
        const val SOURCE_HONGGUO = "hongguo"
    }
}
