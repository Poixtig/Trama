package com.poixtig.trama.player

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.AspectMode
import com.poixtig.trama.domain.model.Drama
import com.poixtig.trama.domain.model.Episode
import com.poixtig.trama.domain.model.PlaybackPlan
import com.poixtig.trama.domain.model.VideoQualityFormat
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
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L
)

data class PlaybackUiState(
    val drama: Drama,
    val episodes: List<Episode>,
    val currentIndex: Int = 0,
    val isLoading: Boolean = true,
    val isPlaying: Boolean = false,
    val showBufferingIndicator: Boolean = false,
    val speed: Float = 1.0f,
    val isBoostSpeed: Boolean = false,
    val routeLabel: String = "",
    val hasAlternativeRoute: Boolean = false,
    val currentQuality: Int = 0,
    val availableQualities: List<Int> = emptyList(),
    val preferredQuality: Int = 0,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val errorMessage: String? = null,
    val showSeekHud: Boolean = false,
    val seekDeltaLabel: String = "",
    val showMenuDock: Boolean = false,
    val activeSubPanel: String = "", // "", "quality", "speed", "aspect"
    val showEpisodeDrawer: Boolean = false,
    val preloadedNext: Boolean = false,
    val episodeBanner: String? = null,
    val toastMessage: String? = null
) {
    val currentEpisode: Episode? get() = episodes.getOrNull(currentIndex)
    val hasAnyOverlay: Boolean get() = showMenuDock || showEpisodeDrawer || activeSubPanel.isNotEmpty()

    val effectiveQuality: Int
        get() = when {
            currentQuality > 0 -> currentQuality
            videoWidth > 0 && videoHeight > 0 -> VideoQualityFormat.inferTierFromSize(videoWidth, videoHeight)
            else -> 0
        }

    val qualityBadgeText: String
        get() {
            val q = effectiveQuality
            return when {
                q > 0 && preferredQuality == 0 -> "${VideoQualityFormat.shortLabel(q)} 自动"
                q > 0 -> VideoQualityFormat.shortLabel(q)
                else -> VideoQualityFormat.shortLabel(preferredQuality)
            }
        }
}

/**
 * Decoupled playback state machine engineered for seamless short-drama binge watching:
 * - Native Media3 playlist pre-attachment (addMediaSource) eliminates next-episode spinner & flash
 * - 650 ms debounced buffering indicator suppresses transient transition flickers
 * - Strict background lifecycle guard prevents background auto-play when TV switches apps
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
    private val initialPreferredQuality = libraryStore.settings.value.preferredQuality
    private val _state = MutableStateFlow(
        PlaybackUiState(
            drama = drama,
            episodes = episodes,
            currentIndex = initialEpisodeIndex.coerceIn(0, (episodes.size - 1).coerceAtLeast(0)),
            speed = initialSpeed,
            preferredQuality = initialPreferredQuality
        )
    )
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val _progress = MutableStateFlow(PlaybackProgress())
    val progress: StateFlow<PlaybackProgress> = _progress.asStateFlow()

    private var activePlan: PlaybackPlan? = null
    private var preloadedIndex: Int = -1
    private var preloadedPlan: PlaybackPlan? = null
    private var preloadedAttachedToPlayer: Boolean = false

    private var resolveJob: Job? = null
    private var preloadJob: Job? = null
    private var seekHudHideJob: Job? = null
    private var menuAutoHideJob: Job? = null
    private var bufferingDebounceJob: Job? = null
    private var bannerHideJob: Job? = null
    private var toastHideJob: Job? = null

    private var lastSwitchElapsedMs = 0L
    private var lastSeekElapsedMs = 0L
    private var lastSeekDirection = 0
    private var consecutiveSeekTaps = 0
    private var savedResumeApplied = false
    private var isInBackground = false
    private var surfaceDetached = false
    private var backgroundResumePositionMs = -1L
    private var needsRebindAfterBackground = false
    private var autoFallbackCount = 0
    private var lastPersistedIndex = -1
    private var lastPersistedPosMs = -1L

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying && _state.value.showMenuDock && !_state.value.showEpisodeDrawer) {
                scheduleMenuAutoHide()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val tag = mediaItem?.localConfiguration?.tag as? EpisodeMediaTag ?: return
            val prevIndex = _state.value.currentIndex
            if (tag.index == prevIndex && activePlan?.session == tag.plan.session) return

            val previousSession = activePlan?.session.orEmpty()
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                persistProgressForIndex(prevIndex, forceFinished = true)
            } else {
                persistProgressForIndex(prevIndex, forceFinished = false)
            }

            activePlan = tag.plan
            autoFallbackCount = 0
            if (preloadedIndex == tag.index) {
                preloadedIndex = -1
                preloadedPlan = null
                preloadedAttachedToPlayer = false
            }

            // Trim already-played items before current index to keep 192 MB TV memory lean
            val curItemIdx = player.currentMediaItemIndex
            if (curItemIdx > 0) {
                runCatching { player.removeMediaItems(0, curItemIdx) }
            }

            if (previousSession.isNotEmpty() && previousSession != tag.plan.session) {
                scope.launch(Dispatchers.IO) { repository.releaseSession(previousSession) }
            }

            bufferingDebounceJob?.cancel()
            val routeText = if (tag.plan.routeCount > 1) "线路 ${tag.plan.routeIndex + 1}/${tag.plan.routeCount}" else ""
            _progress.value = PlaybackProgress(
                positionMs = 0L,
                durationMs = player.duration.coerceAtLeast(0L),
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
            )
            _state.update {
                it.copy(
                    currentIndex = tag.index,
                    isLoading = false,
                    showBufferingIndicator = false,
                    routeLabel = routeText,
                    hasAlternativeRoute = tag.plan.hasAlternative,
                    currentQuality = tag.plan.quality,
                    availableQualities = tag.plan.qualities,
                    errorMessage = null,
                    preloadedNext = false
                )
            }
            TramaDiagnostics.info(
                "PLAYER",
                "无缝切入「${drama.title}」第 ${tag.episodeNumber} 集 (reason=$reason · quality=${tag.plan.quality})"
            )
            val qTag = if (tag.plan.quality > 0) " · ${VideoQualityFormat.shortLabel(tag.plan.quality)}" else ""
            showEpisodeBanner("第 ${tag.episodeNumber} 集$qTag")
            scheduleNextPreload()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    // Debounce 650 ms so seamless transitions & micro-buffers never flash a spinner
                    if (bufferingDebounceJob?.isActive != true && !_state.value.isLoading) {
                        bufferingDebounceJob = scope.launch {
                            delay(BUFFERING_DEBOUNCE_MS)
                            if (player.playbackState == Player.STATE_BUFFERING && !isInBackground) {
                                _state.update { it.copy(showBufferingIndicator = true) }
                            }
                        }
                    }
                }

                Player.STATE_READY -> {
                    autoFallbackCount = 0
                    bufferingDebounceJob?.cancel()
                    val dur = player.duration.coerceAtLeast(0L)
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val buf = player.bufferedPosition.coerceAtLeast(0L)
                    _progress.value = PlaybackProgress(pos, dur, buf)
                    _state.update { it.copy(isLoading = false, showBufferingIndicator = false) }
                    if (player.isPlaying && _state.value.showMenuDock && !_state.value.showEpisodeDrawer) {
                        scheduleMenuAutoHide()
                    }
                    scheduleNextPreload()
                }

                Player.STATE_ENDED -> {
                    bufferingDebounceJob?.cancel()
                    _state.update { it.copy(showBufferingIndicator = false) }
                    persistCurrentProgress(forceFinished = true)
                    if (!isInBackground && libraryStore.settings.value.autoPlayNext) {
                        val nextIdx = _state.value.currentIndex + 1
                        if (nextIdx in episodes.indices) {
                            switchEpisodeDelta(+1, bypassThrottle = true)
                        } else {
                            showToast("已播完全部剧集")
                            openMenuDock(pausePlayback = false)
                        }
                    }
                }

                else -> {
                    bufferingDebounceJob?.cancel()
                    _state.update { it.copy(showBufferingIndicator = false) }
                }
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                _state.update {
                    it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            bufferingDebounceJob?.cancel()
            _state.update { it.copy(showBufferingIndicator = false) }
            if (isInBackground) {
                needsRebindAfterBackground = true
                TramaDiagnostics.info("PLAYER", "后台期间已拦截解码/表面异常 (${error.errorCodeName})，回到前台后自动恢复")
                return
            }
            TramaDiagnostics.error("PLAYER", "ExoPlayer 播放异常 (${error.errorCodeName})", error)
            handlePlaybackError(error.message ?: "视频解码或网络异常")
        }
    }

    init {
        player.addListener(playerListener)
        player.playbackParameters = PlaybackParameters(initialSpeed)
        startHeartbeat()
        loadEpisode(_state.value.currentIndex, applyResume = true, showInitialBanner = false)
    }

    fun onPaused() {
        if (isInBackground) return
        isInBackground = true
        seekHudHideJob?.cancel()
        menuAutoHideJob?.cancel()
        bufferingDebounceJob?.cancel()
        backgroundResumePositionMs = player.currentPosition.coerceAtLeast(0L)
        if (player.isPlaying || player.playWhenReady) {
            player.playWhenReady = false
            player.pause()
        }
        persistCurrentProgress(forceFinished = false)
        _state.update { it.copy(isPlaying = false, showBufferingIndicator = false) }
        TramaDiagnostics.info("PLAYER", "应用切入后台，已自动暂停播放")
    }

    fun onBackgrounded() {
        if (!isInBackground) {
            onPaused()
        }
        if (!surfaceDetached) {
            surfaceDetached = true
            // Detach video surface cleanly on ON_STOP to avoid OMX.MS.HEVC.Decoder Error 0x80001013
            runCatching { player.clearVideoSurface() }
        }
    }

    fun consumeSurfaceDetached(): Boolean {
        val wasDetached = surfaceDetached
        surfaceDetached = false
        return wasDetached
    }

    @OptIn(UnstableApi::class)
    fun onForegrounded() {
        if (!isInBackground) return
        isInBackground = false
        val plan = activePlan
        val ep = _state.value.currentEpisode
        if (needsRebindAfterBackground && plan != null && ep != null) {
            needsRebindAfterBackground = false
            val resumePos = backgroundResumePositionMs.coerceAtLeast(0L)
            startPlan(
                plan = plan,
                episode = ep,
                index = _state.value.currentIndex,
                applyResume = false,
                explicitSeekMs = resumePos,
                autoPlayOverride = false
            )
        }
        val st = _state.value
        if (!player.isPlaying && activePlan != null && !st.isLoading && st.errorMessage == null) {
            _state.update { it.copy(showMenuDock = true, showSeekHud = false) }
        }
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
            player.playWhenReady = false
            openMenuDock(pausePlayback = false)
        } else {
            player.playWhenReady = true
            player.play()
            closeAllOverlays()
        }
    }

    fun seekBy(deltaMs: Long) {
        val duration = player.duration.coerceAtLeast(0L)
        if (duration <= 0L) return
        val now = SystemClock.elapsedRealtime()
        val dir = if (deltaMs >= 0L) 1 else -1
        if (dir == lastSeekDirection && now - lastSeekElapsedMs < 900L) {
            consecutiveSeekTaps = (consecutiveSeekTaps + 1).coerceAtMost(6)
        } else {
            consecutiveSeekTaps = 1
        }
        lastSeekDirection = dir
        lastSeekElapsedMs = now

        val baseStep = kotlin.math.abs(deltaMs)
        val isLongVideo = duration >= 180_000L
        val effectiveStep = if (isLongVideo) {
            when {
                consecutiveSeekTaps >= 5 -> baseStep * 6L // 30s
                consecutiveSeekTaps >= 3 -> baseStep * 3L // 15s
                else -> baseStep * 2L                     // 10s
            }
        } else {
            when {
                consecutiveSeekTaps >= 5 -> baseStep * 3L // 15s
                consecutiveSeekTaps >= 3 -> baseStep * 2L // 10s
                else -> baseStep                          // 5s
            }
        }
        val signedDelta = effectiveStep * dir
        val target = (player.currentPosition + signedDelta).coerceIn(0L, duration)
        player.seekTo(target)
        _progress.update {
            it.copy(
                positionMs = target,
                durationMs = duration,
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
            )
        }
        val sec = (effectiveStep / 1000L).coerceAtLeast(1L)
        val deltaText = if (dir > 0) "+${sec}s" else "-${sec}s"
        _state.update { it.copy(seekDeltaLabel = deltaText) }
        if (!_state.value.showMenuDock) {
            showSeekHudTemporarily()
        }
    }

    fun setBoostSpeed(active: Boolean) {
        val target = if (active) 3.0f else _state.value.speed
        player.playbackParameters = PlaybackParameters(target)
        _state.update { it.copy(isBoostSpeed = active) }
    }

    fun setSpeed(speed: Float) {
        player.playbackParameters = PlaybackParameters(speed)
        libraryStore.updateSettings { it.copy(defaultPlaybackSpeed = speed) }
        _state.update { it.copy(speed = speed, isBoostSpeed = false, activeSubPanel = "") }
        showToast("播放倍速：${formatSpeed(speed)}")
        touchMenu()
    }

    fun setAspectMode(mode: AspectMode) {
        libraryStore.updateSettings { it.copy(aspectMode = mode.key) }
        _state.update { it.copy(activeSubPanel = "") }
        showToast("画面比例：${mode.label}")
        touchMenu()
    }

    fun toggleAutoPlayNext() {
        val next = !libraryStore.settings.value.autoPlayNext
        libraryStore.updateSettings { it.copy(autoPlayNext = next) }
        showToast(if (next) "已开启自动连播" else "已关闭自动连播")
        if (next) {
            attachPreloadedToPlayerIfReady()
        } else {
            detachQueuedTailFromPlayer()
        }
        touchMenu()
    }

    fun toggleFavorite() {
        val wasFav = libraryStore.isFavorite(drama.id)
        libraryStore.toggleFavorite(drama)
        showToast(if (wasFav) "已取消追剧" else "已加入追剧")
        touchMenu()
    }

    fun restartEpisode() {
        player.seekTo(0L)
        if (!isInBackground) {
            player.playWhenReady = true
            player.play()
        }
        _progress.update { it.copy(positionMs = 0L) }
        closeAllOverlays()
        showToast("已从头播放本集")
    }

    @OptIn(UnstableApi::class)
    fun setQuality(quality: Int) {
        val target = quality.coerceAtLeast(0)
        libraryStore.updateSettings { it.copy(preferredQuality = target) }
        val prevEffective = _state.value.effectiveQuality
        val highestAvailable = _state.value.availableQualities.maxOrNull() ?: prevEffective
        _state.update { it.copy(preferredQuality = target, activeSubPanel = "") }
        touchMenu()

        val alreadyAtTarget = (target == 0 && prevEffective > 0 && prevEffective >= highestAvailable) ||
            (target > 0 && _state.value.currentQuality == target)
        if (alreadyAtTarget) {
            showToast("画质已设为 ${VideoQualityFormat.fullLabel(target)}")
            return
        }

        val episode = _state.value.currentEpisode ?: return
        val curIndex = _state.value.currentIndex
        val resumePosMs = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.isPlaying || player.playWhenReady

        // Invalidate preloaded next episode so it reloads with the newly selected quality
        preloadJob?.cancel()
        detachQueuedTailFromPlayer()
        val stalePreloadSession = preloadedPlan?.session.orEmpty()
        preloadedIndex = -1
        preloadedPlan = null
        if (stalePreloadSession.isNotEmpty()) {
            scope.launch(Dispatchers.IO) { repository.releaseSession(stalePreloadSession) }
        }

        showToast("正在切换至 ${VideoQualityFormat.fullLabel(target)}...")
        resolveJob?.cancel()
        resolveJob = scope.launch {
            try {
                val oldSession = activePlan?.session.orEmpty()
                val newPlan = repository.resolvePlayback(drama, episode, quality = target)
                startPlan(
                    plan = newPlan,
                    episode = episode,
                    index = curIndex,
                    applyResume = false,
                    explicitSeekMs = resumePosMs,
                    autoPlayOverride = wasPlaying && !isInBackground
                )
                if (oldSession.isNotEmpty() && oldSession != newPlan.session) {
                    launch(Dispatchers.IO) { repository.releaseSession(oldSession) }
                }
                val actualQ = newPlan.quality.takeIf { it > 0 } ?: target
                showToast("已切换至 ${VideoQualityFormat.fullLabel(actualQ)}")
            } catch (err: Exception) {
                TramaDiagnostics.error("PLAYER", "切换画质失败", err)
                showToast(err.message ?: "切换画质失败")
            }
        }
    }

    fun switchAlternativeRoute() {
        val current = activePlan
        val episode = _state.value.currentEpisode
        if (current == null || !current.hasAlternative || episode == null) {
            showToast("当前暂无其他备用线路")
            return
        }
        closeAllOverlays()
        showToast("正在切换备用线路...")
        val resumePosMs = player.currentPosition.coerceAtLeast(0L)
        resolveJob?.cancel()
        resolveJob = scope.launch {
            try {
                val nextPlan = repository.fallbackPlayback(current)
                startPlan(
                    plan = nextPlan,
                    episode = episode,
                    index = _state.value.currentIndex,
                    applyResume = false,
                    explicitSeekMs = resumePosMs
                )
                showToast("已切换至线路 ${nextPlan.routeIndex + 1}/${nextPlan.routeCount}")
            } catch (err: Exception) {
                TramaDiagnostics.error("PLAYER", "手动切换线路失败", err)
                showToast(err.message ?: "切换线路失败")
            }
        }
    }

    fun openMenuDock(pausePlayback: Boolean = false, initialSubPanel: String = "") {
        if (pausePlayback && player.isPlaying) {
            player.pause()
            player.playWhenReady = false
        }
        seekHudHideJob?.cancel()
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.coerceAtLeast(0L)
        val buf = player.bufferedPosition.coerceAtLeast(0L)
        _progress.value = PlaybackProgress(pos, dur, buf)
        _state.update {
            it.copy(
                showMenuDock = true,
                showSeekHud = false,
                showEpisodeDrawer = false,
                activeSubPanel = initialSubPanel
            )
        }
        if (player.isPlaying) {
            scheduleMenuAutoHide()
        }
    }

    fun setActiveSubPanel(panel: String) {
        _state.update {
            it.copy(
                activeSubPanel = if (it.activeSubPanel == panel) "" else panel
            )
        }
        touchMenu()
    }

    fun setEpisodeDrawerVisible(visible: Boolean) {
        menuAutoHideJob?.cancel()
        seekHudHideJob?.cancel()
        _state.update {
            it.copy(
                showEpisodeDrawer = visible,
                showMenuDock = if (visible) false else it.showMenuDock,
                activeSubPanel = "",
                showSeekHud = false
            )
        }
    }

    fun touchMenu() {
        if (_state.value.showMenuDock && player.isPlaying && !_state.value.showEpisodeDrawer) {
            scheduleMenuAutoHide()
        }
    }

    fun closeAllOverlays() {
        menuAutoHideJob?.cancel()
        seekHudHideJob?.cancel()
        _state.update {
            it.copy(
                showMenuDock = false,
                showSeekHud = false,
                showEpisodeDrawer = false,
                activeSubPanel = ""
            )
        }
    }

    fun hideSeekHud() {
        seekHudHideJob?.cancel()
        _state.update { it.copy(showSeekHud = false) }
    }

    fun switchEpisodeDelta(delta: Int, bypassThrottle: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!bypassThrottle && now - lastSwitchElapsedMs < SWITCH_THROTTLE_MS) return
        lastSwitchElapsedMs = now

        val target = _state.value.currentIndex + delta
        if (target !in episodes.indices) {
            showToast(if (delta < 0) "已经是第 1 集了" else "已经是最后一集了")
            return
        }

        // Fast path: seamless Media3 playlist seek when next episode is already attached
        if (delta == +1 && player.hasNextMediaItem()) {
            val nextIdxInPlayer = player.currentMediaItemIndex + 1
            val nextTag = runCatching {
                player.getMediaItemAt(nextIdxInPlayer).localConfiguration?.tag as? EpisodeMediaTag
            }.getOrNull()
            if (nextTag?.index == target) {
                closeAllOverlays()
                player.seekToNextMediaItem()
                if (!isInBackground) {
                    player.playWhenReady = true
                }
                return
            }
        }

        selectEpisode(target)
    }

    fun selectEpisode(index: Int) {
        if (index !in episodes.indices) return
        persistCurrentProgress(forceFinished = false)
        closeAllOverlays()
        loadEpisode(index, applyResume = false, showInitialBanner = true)
    }

    fun retryCurrent() {
        loadEpisode(_state.value.currentIndex, applyResume = false, showInitialBanner = false)
    }

    private fun showSeekHudTemporarily() {
        _state.update { it.copy(showSeekHud = true) }
        seekHudHideJob?.cancel()
        seekHudHideJob = scope.launch {
            delay(3_000L)
            _state.update { it.copy(showSeekHud = false) }
        }
    }

    private fun scheduleMenuAutoHide() {
        menuAutoHideJob?.cancel()
        menuAutoHideJob = scope.launch {
            val waitMs = if (_state.value.activeSubPanel.isNotEmpty()) 9_000L else 6_000L
            delay(waitMs)
            if (player.isPlaying && !_state.value.showEpisodeDrawer) {
                _state.update { it.copy(showMenuDock = false, activeSubPanel = "") }
            }
        }
    }

    private fun showEpisodeBanner(text: String) {
        bannerHideJob?.cancel()
        _state.update { it.copy(episodeBanner = text) }
        bannerHideJob = scope.launch {
            delay(1_800L)
            _state.update { it.copy(episodeBanner = null) }
        }
    }

    private fun showToast(text: String) {
        toastHideJob?.cancel()
        _state.update { it.copy(toastMessage = text) }
        toastHideJob = scope.launch {
            delay(2_000L)
            _state.update { it.copy(toastMessage = null) }
        }
    }

    @OptIn(UnstableApi::class)
    private fun loadEpisode(index: Int, applyResume: Boolean, showInitialBanner: Boolean) {
        val episode = episodes.getOrNull(index) ?: return
        resolveJob?.cancel()
        preloadJob?.cancel()
        bufferingDebounceJob?.cancel()

        val previousSession = activePlan?.session.orEmpty()
        activePlan = null
        autoFallbackCount = 0
        _progress.value = PlaybackProgress()

        val cachedPlan = if (preloadedIndex == index) preloadedPlan else null
        val stalePreloadSession = if (preloadedIndex != index) preloadedPlan?.session.orEmpty() else ""
        preloadedIndex = -1
        preloadedPlan = null
        preloadedAttachedToPlayer = false

        _state.update {
            it.copy(
                currentIndex = index,
                isLoading = cachedPlan == null,
                showBufferingIndicator = false,
                errorMessage = null,
                routeLabel = "",
                hasAlternativeRoute = false,
                preloadedNext = false
            )
        }
        if (showInitialBanner) {
            showEpisodeBanner("第 ${episode.number} 集")
        }

        if (previousSession.isNotEmpty() || stalePreloadSession.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                if (previousSession.isNotEmpty()) repository.releaseSession(previousSession)
                if (stalePreloadSession.isNotEmpty()) repository.releaseSession(stalePreloadSession)
            }
        }

        if (cachedPlan != null && cachedPlan.url.isNotBlank()) {
            TramaDiagnostics.info("PLAYER", "命中预载秒播「${drama.title}」第 ${episode.number} 集 (${cachedPlan.prefetchedBytes / 1024} KB)")
            startPlan(cachedPlan, episode, index, applyResume)
            return
        }

        TramaDiagnostics.info("PLAYER", "解析剧集「${drama.title}」第 ${episode.number} 集")
        resolveJob = scope.launch {
            try {
                val plan = repository.resolvePlayback(drama, episode, quality = _state.value.preferredQuality)
                startPlan(plan, episode, index, applyResume)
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
    private fun startPlan(
        plan: PlaybackPlan,
        episode: Episode,
        index: Int,
        applyResume: Boolean,
        explicitSeekMs: Long = -1L,
        autoPlayOverride: Boolean? = null
    ) {
        if (plan.url.isBlank()) {
            TramaDiagnostics.warn("PLAYER", "解析返回空播放地址")
            _state.update { it.copy(isLoading = false, errorMessage = "未获取到有效播放地址") }
            return
        }
        activePlan = plan
        val routeText = if (plan.routeCount > 1) "线路 ${plan.routeIndex + 1}/${plan.routeCount}" else ""
        TramaDiagnostics.info("PLAYER", "起播就绪 ($routeText · quality=${plan.quality} · avail=${plan.qualities} · local=${plan.local})")
        val mergedQualities = if (_state.value.currentIndex == index && _state.value.availableQualities.isNotEmpty()) {
            (_state.value.availableQualities + plan.qualities).distinct().sortedDescending()
        } else {
            plan.qualities
        }
        _state.update {
            it.copy(
                routeLabel = routeText,
                hasAlternativeRoute = plan.hasAlternative,
                currentQuality = plan.quality,
                availableQualities = mergedQualities,
                preloadedNext = false,
                errorMessage = null
            )
        }

        val tag = EpisodeMediaTag(index = index, episodeNumber = episode.number, plan = plan)
        val source = PlayerExoFactory.buildMediaSource(context, plan, tag)
        player.setMediaSource(source)
        if (explicitSeekMs > 0L) {
            player.seekTo(explicitSeekMs)
        } else if (applyResume && !savedResumeApplied) {
            savedResumeApplied = true
            val saved = libraryStore.getProgress(drama.id)
            if (saved != null && saved.episodeNumber == episode.number && !saved.isFinished && saved.positionMs > 3_000L) {
                player.seekTo(saved.positionMs)
            }
        }
        player.prepare()
        player.playWhenReady = autoPlayOverride ?: !isInBackground
    }

    private fun handlePlaybackError(reason: String) {
        if (reason.contains("解码") || reason.contains("DECOD", ignoreCase = true) || reason.contains("OMX", ignoreCase = true)) {
            TramaDiagnostics.recordDecodeFallback()
        }
        val current = activePlan
        val episode = _state.value.currentEpisode
        if (current != null && current.hasAlternative && episode != null && autoFallbackCount < MAX_AUTO_FALLBACKS) {
            autoFallbackCount++
            val backoffMs = (autoFallbackCount * 500L).coerceAtMost(1_500L)
            resolveJob?.cancel()
            TramaDiagnostics.warn("PLAYER", "尝试自动切换备用线路 #$autoFallbackCount (当前 ${current.routeIndex + 1}/${current.routeCount}, 退避 ${backoffMs}ms)")
            showToast("当前线路异常，正在切换备用线路...")
            val resumePosMs = player.currentPosition.coerceAtLeast(0L)
            resolveJob = scope.launch {
                try {
                    delay(backoffMs)
                    val nextPlan = repository.fallbackPlayback(current)
                    startPlan(
                        plan = nextPlan,
                        episode = episode,
                        index = _state.value.currentIndex,
                        applyResume = false,
                        explicitSeekMs = resumePosMs
                    )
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

    @OptIn(UnstableApi::class)
    private fun scheduleNextPreload() {
        val nextIndex = _state.value.currentIndex + 1
        val nextEpisode = episodes.getOrNull(nextIndex) ?: return
        if (preloadedIndex == nextIndex && preloadedPlan != null) {
            if (libraryStore.settings.value.autoPlayNext && !preloadedAttachedToPlayer) {
                attachPreloadedToPlayerIfReady()
            }
            return
        }
        preloadJob?.cancel()
        preloadJob = scope.launch {
            delay(500L)
            val plan = repository.preloadNext(drama, nextEpisode, quality = _state.value.preferredQuality)
            if (plan != null && plan.url.isNotBlank() && _state.value.currentIndex + 1 == nextIndex) {
                val stale = preloadedPlan?.session.orEmpty()
                preloadedIndex = nextIndex
                preloadedPlan = plan
                preloadedAttachedToPlayer = false
                if (libraryStore.settings.value.autoPlayNext) {
                    attachPreloadedToPlayerIfReady()
                }
                _state.update { it.copy(preloadedNext = true) }
                TramaDiagnostics.info("PLAYER", "预载并入队完成: 第 ${nextEpisode.number} 集 (${plan.prefetchedBytes / 1024} KB)")
                if (stale.isNotEmpty() && stale != plan.session) {
                    launch(Dispatchers.IO) { repository.releaseSession(stale) }
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun attachPreloadedToPlayerIfReady() {
        val plan = preloadedPlan ?: return
        val nextIndex = preloadedIndex
        val nextEpisode = episodes.getOrNull(nextIndex) ?: return
        if (nextIndex != _state.value.currentIndex + 1 || preloadedAttachedToPlayer) return

        detachQueuedTailFromPlayer()
        val tag = EpisodeMediaTag(index = nextIndex, episodeNumber = nextEpisode.number, plan = plan)
        val nextSource = PlayerExoFactory.buildMediaSource(context, plan, tag)
        runCatching {
            player.addMediaSource(nextSource)
            preloadedAttachedToPlayer = true
        }
    }

    private fun detachQueuedTailFromPlayer() {
        val curIdx = player.currentMediaItemIndex
        if (curIdx >= 0 && player.mediaItemCount > curIdx + 1) {
            runCatching { player.removeMediaItems(curIdx + 1, player.mediaItemCount) }
        }
        preloadedAttachedToPlayer = false
    }

    private fun startHeartbeat() {
        scope.launch {
            var tick = 0
            while (isActive) {
                delay(500L)
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.coerceAtLeast(0L)
                val buf = player.bufferedPosition.coerceAtLeast(0L)
                val st = _state.value
                if (st.showSeekHud || st.showMenuDock) {
                    _progress.value = PlaybackProgress(pos, dur, buf)
                }
                if (++tick % 10 == 0 && pos > 1_000L && !isInBackground && player.isPlaying) {
                    val curIdx = st.currentIndex
                    if (curIdx != lastPersistedIndex || kotlin.math.abs(pos - lastPersistedPosMs) >= 1_000L) {
                        lastPersistedIndex = curIdx
                        lastPersistedPosMs = pos
                        persistCurrentProgress(forceFinished = false)
                    }
                }
            }
        }
    }

    private fun persistCurrentProgress(forceFinished: Boolean) {
        persistProgressForIndex(_state.value.currentIndex, forceFinished)
    }

    private fun persistProgressForIndex(index: Int, forceFinished: Boolean) {
        val episode = episodes.getOrNull(index) ?: return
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
        preloadedAttachedToPlayer = false
        resolveJob?.cancel()
        preloadJob?.cancel()
        seekHudHideJob?.cancel()
        menuAutoHideJob?.cancel()
        bufferingDebounceJob?.cancel()
        bannerHideJob?.cancel()
        toastHideJob?.cancel()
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
        private const val BUFFERING_DEBOUNCE_MS = 650L
        private const val MAX_AUTO_FALLBACKS = 3

        fun formatSpeed(speed: Float): String {
            return if (speed % 1f == 0f) "${speed.toInt()}.0x" else "${speed}x"
        }
    }
}
