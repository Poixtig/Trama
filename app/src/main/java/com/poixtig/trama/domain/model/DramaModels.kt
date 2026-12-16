package com.poixtig.trama.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

class CoreException(
    message: String,
    val code: String = ""
) : Exception(message)

@Serializable
data class Drama(
    val id: String,
    val source: String = "hongguo",
    val sourceId: String = "",
    val title: String = "短剧",
    val description: String = "",
    val cover: String = "",
    val episodes: Int = 0,
    val category: String = "",
    val vip: Boolean? = null,
    val heat: String = "",
    val views: String = "",
    val onlineDate: String = "",
    val tags: List<String> = emptyList(),
    val releaseStatus: String = ""
) {
    val releaseLabel: String
        get() = when (releaseStatus) {
            "finished", "completed" -> "已完结"
            "ongoing" -> "连载中"
            else -> ""
        }
}

@Serializable
data class Episode(
    val id: String,
    val title: String,
    val number: Int,
    val vip: Boolean = false,
    val raw: JsonObject
)

data class DramaDetail(
    val drama: Drama,
    val episodes: List<Episode>,
    val warning: String = ""
)

data class CatalogPage(
    val items: List<Drama>,
    val hasMore: Boolean = false,
    val page: Int = 1,
    val warning: String = "",
    val fresh: Boolean = false
)

data class CatalogCategory(
    val id: String,
    val name: String
) {
    companion object {
        val ALL = CatalogCategory(id = "", name = "全部")
    }
}

data class RankingBoard(
    val id: String,
    val name: String,
    val source: String = "hongguo",
    val description: String = ""
)

data class RankedDrama(
    val rank: Int,
    val drama: Drama,
    val metric: String = ""
)

data class RankingPage(
    val boardId: String,
    val items: List<RankedDrama>,
    val hasMore: Boolean = false,
    val page: Int = 1,
    val updatedText: String = "",
    val warning: String = ""
)

data class PlaybackPlan(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val decryptionKey: String = "",
    val quality: Int = 0,
    val qualities: List<Int> = emptyList(),
    val session: String = "",
    val prefetchedBytes: Long = 0L,
    val expiresAt: Long = 0L,
    val routeIndex: Int = 0,
    val routeCount: Int = 1,
    val local: Boolean = false
) {
    val hasAlternative: Boolean
        get() = session.isNotEmpty() && routeIndex + 1 < routeCount
}

@Serializable
data class WatchProgress(
    val drama: Drama,
    val episodeNumber: Int,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long
) {
    val isFinished: Boolean
        get() = durationMs > 2_000L && positionMs >= durationMs - 2_000L
}

enum class AspectMode(val key: String, val label: String) {
    FIT("fit", "原比例适应"),
    FILL("fill", "全屏铺满裁剪");

    companion object {
        fun fromKey(key: String?): AspectMode =
            entries.firstOrNull { it.key == key } ?: FIT
    }
}

@Serializable
data class AppSettings(
    val defaultPlaybackSpeed: Float = 1.0f,
    val autoPlayNext: Boolean = true,
    val ambientBackdrop: Boolean = true,
    val reduceTransparency: Boolean = false,
    val reduceMotion: Boolean = false,
    val backHidesHudFirst: Boolean = true,
    val cacheLimitMb: Int = 128,
    val aspectMode: String = "fit",
    val searchHistory: List<String> = emptyList()
) {
    val resolvedAspectMode: AspectMode
        get() = AspectMode.fromKey(aspectMode)
}
