package com.poixtig.trama.data.local

import android.content.Context
import com.poixtig.trama.domain.model.AppSettings
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.WatchProgress
import com.poixtig.trama.domain.repository.LibraryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SharedPrefsLibraryStore(
    context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) : LibraryStore {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val storeLock = Any()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val _favorites = MutableStateFlow(loadFavorites())
    override val favorites: StateFlow<List<Drama>> = _favorites.asStateFlow()

    private val _history = MutableStateFlow(loadHistory())
    override val history: StateFlow<List<WatchProgress>> = _history.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    override fun isFavorite(dramaId: String): Boolean =
        _favorites.value.any { it.id == dramaId }

    override fun toggleFavorite(drama: Drama) {
        val capped = synchronized(storeLock) {
            val current = _favorites.value.toMutableList()
            val existingIdx = current.indexOfFirst { it.id == drama.id }
            if (existingIdx >= 0) {
                current.removeAt(existingIdx)
            } else {
                current.add(0, drama.copy(description = ""))
            }
            current.take(MAX_FAVORITES).also { _favorites.value = it }
        }
        persistScope.launch {
            runCatching { prefs.edit().putString(KEY_FAVORITES, json.encodeToString(capped)).apply() }
        }
    }

    override fun recordProgress(progress: WatchProgress) {
        val leanProgress = progress.copy(drama = progress.drama.copy(description = ""))
        val capped = synchronized(storeLock) {
            val current = _history.value.toMutableList()
            current.removeAll { it.drama.id == leanProgress.drama.id }
            current.add(0, leanProgress)
            current.take(MAX_HISTORY).also { _history.value = it }
        }
        persistScope.launch {
            runCatching { prefs.edit().putString(KEY_HISTORY, json.encodeToString(capped)).apply() }
        }
    }

    override fun getProgress(dramaId: String): WatchProgress? =
        _history.value.firstOrNull { it.drama.id == dramaId }

    override fun removeHistory(dramaId: String) {
        val updated = synchronized(storeLock) {
            _history.value.filterNot { it.drama.id == dramaId }.also { _history.value = it }
        }
        persistScope.launch {
            runCatching { prefs.edit().putString(KEY_HISTORY, json.encodeToString(updated)).apply() }
        }
    }

    override fun clearHistory() {
        synchronized(storeLock) { _history.value = emptyList() }
        persistScope.launch {
            runCatching { prefs.edit().remove(KEY_HISTORY).apply() }
        }
    }

    override fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = synchronized(storeLock) {
            transform(_settings.value).also { _settings.value = it }
        }
        persistScope.launch {
            runCatching { prefs.edit().putString(KEY_SETTINGS, json.encodeToString(updated)).apply() }
        }
    }

    private fun loadFavorites(): List<Drama> = runCatching {
        prefs.getString(KEY_FAVORITES, null)?.let { json.decodeFromString<List<Drama>>(it) }
    }.getOrNull().orEmpty()

    private fun loadHistory(): List<WatchProgress> = runCatching {
        prefs.getString(KEY_HISTORY, null)?.let { json.decodeFromString<List<WatchProgress>>(it) }
    }.getOrNull().orEmpty()

    private fun loadSettings(): AppSettings = runCatching {
        prefs.getString(KEY_SETTINGS, null)?.let { json.decodeFromString<AppSettings>(it) }
    }.getOrNull() ?: AppSettings()

    companion object {
        private const val PREFS_NAME = "trama_library_store"
        private const val KEY_FAVORITES = "favorites_v1"
        private const val KEY_HISTORY = "history_v1"
        private const val KEY_SETTINGS = "settings_v1"
        private const val MAX_FAVORITES = 200
        private const val MAX_HISTORY = 120
    }
}
