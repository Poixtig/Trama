package com.poixtig.trama.player

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.domain.model.PlaybackPlan
import com.poixtig.trama.domain.model.WatchProgress
import com.poixtig.trama.domain.repository.DramaRepository
import com.poixtig.trama.domain.repository.LibraryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlaybackProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

data class PlaybackUiState(
    val drama: Drama,
    val episodes: List<Episode>,
    val currentIndex: Int = 0,
    val isLoading: Boolean = true,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val speed: Float = 1.0f,
    val isBoostSpeed: Boolean = false,
    val routeLabel: String = "",
    val errorMessage: String? = null,
    val showHud: Boolean = false,
    val showEpisodeDrawer: Boolean = false,
    val preloadedNext: Boolean = false
) {
    val currentEpisode: Episode? get() = episodes.getOrNull(currentIndex)
}

/**
 * Decoupled playback state machine.
 * High-frequency progress ticks live in a separate StateFlow<PlaybackProgress> so hidden-HUD
 * playback causes ZERO top-level Compose recomposition on 120Hz TVs.
 */
class PlaybackController(
    private val context: Context,
    private val drama: Drama,
    private val episodes: List<Episode>,
    initialEpisodeIndex: Int,
    private val repository: DramaRepository,
    private val libraryStore: LibraryStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val player: ExoPlayer = PlayerExoFactory.createPlayer(context)

    private val initialSpeed = libraryStore.settings.value.defaultPlaybackSpeed
    private val _state = MutableStateFlow(
        PlaybackUiState(
            drama = drama,
            episodes = episodes,
            currentIndex = initialEpisodeIndex.coerceIn(0, (episodes.size - 1).coerceAtLeast(0)),
            speed = initialSpeed
        )
    )
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val _progress = MutableStateFlow(PlaybackProgress())
    val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

    private var activePlan: PlaybackPlan? = null
    private var preloadedIndex: Int = -1
    private var preloadedPlan: PlaybackPlan? = null
    private var resolveJob: Job? = null
    private var preloadJob: Job? = null
    private var hudAutoHideJob: Job? = null
    private var lastSwitchElapsedMs = 0L
    private var savedResumeApplied = false

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying && _state.value.showHud && !_state.value.showEpisodeDrawer) {
                scheduleHudAutoHide()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            _state.update { it.copy(isBuffering = buffering) }
            if (playbackState == Player.STATE_READY) {
                val dur = player.duration.coerceAtLeast(0L)
                _progress.update { it.copy(durationMs = dur) }
                _state.update { it.copy(isLoading = false) }
                if (player.isPlaying && _state.value.showHud && !_state.value.showEpisodeDrawer) {
                    scheduleHudAutoHide()
                }
                scheduleNextPreload()
            } else if (playbackState == Player.STATE_ENDED) {
                persistCurrentProgress(forceFinished = true)
                if (libraryStore.settings.value.autoPlayNext) {
                    switchEpisodeDelta(+1, bypassThrottle = true)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            TramaDiagnostics.error("PLAYER", "ExoPlayer 播放异常 (${error.errorCodeName})", error)
            handlePlaybackError(error.message ?: "视频解码或网络异常")
        }
    }

    init {
        player.addListener(playerListener)
        player.playbackParameters = PlaybackParameters(initialSpeed)
        startHeartbeat()
        loadEpisode(_state.value.currentIndex, applyResume = true)
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
            showHudTemporarily(autoHide = false)
        } else {
            player.play()
            hideHud()
        }
    }

    fun seekBy(deltaMs: Long) {
        val duration = player.duration.coerceAtLeast(0L)
        if (duration <= 0L) return
        val target = (player.currentPosition + deltaMs).coerceIn(0L, duration)
        player.seekTo(target)
        _progress.update { it.copy(positionMs = target, durationMs = duration) }
        showHudTemporarily(autoHide = true)
    }

    fun setBoostSpeed(active: Boolean) {
        val target = if (active) 3.0f else _state.value.speed
        player.playbackParameters = PlaybackParameters(target)
        _state.update { it.copy(isBoostSpeed = active) }
    }

    fun cycleSpeed() {
        val presets = listOf(1.0f, 1.25f, 1.5f, 2.0f)
        val currentIdx = presets.indexOfFirst { kotlin.math.abs(it - _state.value.speed) < 0.05f }
        val next = presets[(currentIdx + 1) % presets.size]
        player.playbackParameters = PlaybackParameters(next)
        libraryStore.updateSettings { it.copy(defaultPlaybackSpeed = next) }
        _state.update { it.copy(speed = next, isBoostSpeed = false) }
        showHudTemporarily(autoHide = true)
    }

    fun switchEpisodeDelta(delta: Int, bypassThrottle: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!bypassThrottle && now - lastSwitchElapsedMs < SWITCH_THROTTLE_MS) return
        lastSwitchElapsedMs = now

        val target = _state.value.currentIndex + delta
        if (target !in episodes.indices) return
        selectEpisode(target)
    }

    fun selectEpisode(index: Int) {
        if (index !in episodes.indices) return
        persistCurrentProgress(forceFinished = false)
        _state.update { it.copy(showEpisodeDrawer = false) }
        loadEpisode(index, applyResume = false)
    }

    fun retryCurrent() {
        loadEpisode(_state.value.currentIndex, applyResume = false)
    }

    fun showHudTemporarily(autoHide: Boolean = true) {
        _state.update { it.copy(showHud = true) }
        hudAutoHideJob?.cancel()
        if (autoHide) {
            scheduleHudAutoHide()
        }
    }

    private fun scheduleHudAutoHide() {
        hudAutoHideJob?.cancel()
        hudAutoHideJob = scope.launch {
            delay(3_800L)
            if (_state.value.isPlaying && !_state.value.showEpisodeDrawer) {
                _state.update { it.copy(showHud = false) }
            }
        }
    }

    fun hideHud() {
        hudAutoHideJob?.cancel()
        _state.update { it.copy(showHud = false) }
    }

    fun setEpisodeDrawerVisible(visible: Boolean) {
        hudAutoHideJob?.cancel()
        _state.update {
            it.copy(
                showEpisodeDrawer = visible,
                showHud = if (visible) true else !it.isPlaying
            )
        }
    }

    @OptIn(UnstableApi::class)
    private fun loadEpisode(index: Int, applyResume: Boolean) {
        val episode = episodes.getOrNull(index) ?: return
        resolveJob?.cancel()
        preloadJob?.cancel()

        val previousSession = activePlan?.session.orEmpty()
        activePlan = null
        _progress.value = PlaybackProgress()

        val cachedPlan = if (preloadedIndex == index) preloadedPlan else null
        val stalePreloadSession = if (preloadedIndex != index) preloadedPlan?.session.orEmpty() else ""
        preloadedIndex = -1
        preloadedPlan = null

        hudAutoHideJob?.cancel()
        _state.update {
            it.copy(
                currentIndex = index,
                isLoading = cachedPlan == null,
                errorMessage = null,
                routeLabel = "",
                showHud = false,
                preloadedNext = false
            )
        }

        if (previousSession.isNotEmpty() || stalePreloadSession.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                if (previousSession.isNotEmpty()) repository.releaseSession(previousSession)
                if (stalePreloadSession.isNotEmpty()) repository.releaseSession(stalePreloadSession)
            }
        }

        if (cachedPlan != null && cachedPlan.url.isNotBlank()) {
            TramaDiagnostics.info("PLAYER", "命中预载秒播「${drama.title}」第 ${episode.number} 集 (${cachedPlan.prefetchedBytes / 1024} KB)")
            startPlan(cachedPlan, episode, applyResume)
            return
        }

        TramaDiagnostics.info("PLAYER", "解析剧集「${drama.title}」第 ${episode.number} 集")
        resolveJob = scope.launch {
            try {
                val plan = repository.resolvePlayback(drama, episode)
                startPlan(plan, episode, applyResume)
            } catch (err: Exception) {
                TramaDiagnostics.error("PLAYER", "解析失败: ${err.message}", err)
                _state.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = err.message ?: "红果解析失败，请稍后重试"
                    )
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun startPlan(plan: PlaybackPlan, episode: Episode, applyResume: Boolean) {
        if (plan.url.isBlank()) {
            TramaDiagnostics.warn("PLAYER", "解析返回空播放地址")
            _state.update { it.copy(isLoading = false, errorMessage = "未获取到有效播放地址") }
            return
        }
        activePlan = plan
        val routeText = if (plan.routeCount > 1) "线路 ${plan.routeIndex + 1}/${plan.routeCount}" else ""
        TramaDiagnostics.info("PLAYER", "起播就绪 ($routeText · local=${plan.local} · keyLen=${plan.decryptionKey.length})")
        _state.update { it.copy(routeLabel = routeText, errorMessage = null) }

        val source = PlayerExoFactory.buildMediaSource(context, plan)
        player.setMediaSource(source)
        if (applyResume && !savedResumeApplied) {
            savedResumeApplied = true
            val saved = libraryStore.getProgress(drama.id)
            if (saved != null && saved.episodeNumber == episode.number && !saved.isFinished && saved.positionMs > 3_000L) {
                player.seekTo(saved.positionMs)
            }
        }
        player.prepare()
        player.playWhenReady = true
    }

    private fun handlePlaybackError(reason: String) {
        val current = activePlan
        val episode = _state.value.currentEpisode
        if (current != null && current.hasAlternative && episode != null) {
            resolveJob?.cancel()
            TramaDiagnostics.warn("PLAYER", "尝试自动切换备用线路 (当前 ${current.routeIndex + 1}/${current.routeCount})")
            _state.update { it.copy(isLoading = true, errorMessage = "当前线路异常，正在切换备用线路...") }
            resolveJob = scope.launch {
                try {
                    val nextPlan = repository.fallbackPlayback(current)
                    startPlan(nextPlan, episode, applyResume = false)
                } catch (err: Exception) {
                    TramaDiagnostics.error("PLAYER", "备用线路切换失败", err)
                    _state.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message ?: reason
                        )
                    }
                }
            }
        } else {
            _state.update { it.copy(isLoading = false, errorMessage = reason) }
        }
    }

    private fun scheduleNextPreload() {
        val nextIndex = _state.value.currentIndex + 1
        val nextEpisode = episodes.getOrNull(nextIndex) ?: return
        if (preloadedIndex == nextIndex && preloadedPlan != null) return
        preloadJob?.cancel()
        preloadJob = scope.launch {
            delay(600L)
            val plan = repository.preloadNext(drama, nextEpisode)
            if (plan != null && plan.url.isNotBlank()) {
                val stale = preloadedPlan?.session.orEmpty()
                preloadedIndex = nextIndex
                preloadedPlan = plan
                _state.update { it.copy(preloadedNext = true) }
                TramaDiagnostics.info("PLAYER", "预载完成: 第 ${nextEpisode.number} 集 (${plan.prefetchedBytes / 1024} KB)")
                if (stale.isNotEmpty() && stale != plan.session) {
                    launch(Dispatchers.IO) { repository.releaseSession(stale) }
                }
            }
        }
    }

    private fun startHeartbeat() {
        scope.launch {
            var tick = 0
            while (isActive) {
                delay(500L)
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.coerceAtLeast(0L)
                if (_state.value.showHud) {
                    _progress.value = PlaybackProgress(pos, dur)
                }
                if (++tick % 10 == 0 && pos > 1_000L) {
                    persistCurrentProgress(forceFinished = false)
                }
            }
        }
    }

    private fun persistCurrentProgress(forceFinished: Boolean) {
        val episode = _state.value.currentEpisode ?: return
        val dur = player.duration.coerceAtLeast(0L)
        val pos = if (forceFinished && dur > 0L) dur else player.currentPosition.coerceAtLeast(0L)
        libraryStore.recordProgress(
            WatchProgress(
                drama = drama,
                episodeNumber = episode.number,
                positionMs = pos,
                durationMs = dur,
                updatedAtMs = System.currentTimeMillis()
            )
        )
    }

    fun release() {
        persistCurrentProgress(forceFinished = false)
        val session = activePlan?.session.orEmpty()
        val preSession = preloadedPlan?.session.orEmpty()
        preloadedPlan = null
        preloadedIndex = -1
        resolveJob?.cancel()
        preloadJob?.cancel()
        hudAutoHideJob?.cancel()
        player.removeListener(playerListener)
        player.release()
        scope.launch(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            repository.cancelPlayback()
            if (session.isNotEmpty()) repository.releaseSession(session)
            if (preSession.isNotEmpty() && preSession != session) repository.releaseSession(preSession)
        }
        scope.cancel()
    }

    companion object {
        private const val SWITCH_THROTTLE_MS = 160L
    }
}
