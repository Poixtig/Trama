package com.poixtig.trama.domain.repository

import com.poixtig.trama.domain.model.AppSettings
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.WatchProgress
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure domain contract for local user state (favorites, watch history, settings).
 * Completely independent of the Go protocol core.
 */
interface LibraryStore {
    val favorites: StateFlow<List<Drama>>
    val history: StateFlow<List<WatchProgress>>
    val settings: StateFlow<AppSettings>

    fun isFavorite(dramaId: String): Boolean
    fun toggleFavorite(drama: Drama)
    fun recordProgress(progress: WatchProgress)
    fun getProgress(dramaId: String): WatchProgress?
    fun removeHistory(dramaId: String)
    fun clearHistory()
    fun updateSettings(transform: (AppSettings) -> AppSettings)
}
