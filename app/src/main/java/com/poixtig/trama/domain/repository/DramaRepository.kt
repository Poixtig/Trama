package com.poixtig.trama.domain.repository

import com.poixtig.trama.domain.model.CatalogCategory
import com.poixtig.trama.domain.model.CatalogPage
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.DramaDetail
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.domain.model.PlaybackPlan
import com.poixtig.trama.domain.model.RankingBoard
import com.poixtig.trama.domain.model.RankingPage

/**
 * Pure domain contract for Hongguo short-drama data & playback resolution.
 * UI and player controllers depend ONLY on this interface, never on JNI/Go JSON.
 */
interface DramaRepository {
    suspend fun initialize(dataDirPath: String, bundledUpstreamJson: String? = null)
    suspend fun applyUpstreamConfig(configJson: String)

    suspend fun recommendations(genre: String = "", more: Boolean = false, force: Boolean = false): CatalogPage
    suspend fun categories(force: Boolean = false): List<CatalogCategory>
    suspend fun catalog(page: Int = 1, query: String = "", category: String = "", force: Boolean = false): CatalogPage
    suspend fun suggestions(query: String): List<String>

    suspend fun rankingBoards(): List<RankingBoard>
    suspend fun rankings(boardId: String, page: Int = 1, force: Boolean = false): RankingPage

    suspend fun resolveCoverPath(drama: Drama, force: Boolean = false): String?
    suspend fun detail(drama: Drama, forceRefresh: Boolean = false): DramaDetail

    suspend fun resolvePlayback(drama: Drama, episode: Episode, quality: Int = 0): PlaybackPlan
    suspend fun fallbackPlayback(current: PlaybackPlan): PlaybackPlan
    suspend fun preloadNext(drama: Drama, episode: Episode, quality: Int = 0): PlaybackPlan?
    suspend fun cancelPlayback()
    suspend fun releaseSession(session: String)
    suspend fun clearCaches()
}
