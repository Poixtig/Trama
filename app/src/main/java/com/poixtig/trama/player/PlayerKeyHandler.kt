package com.poixtig.trama.player

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type

/**
 * Android TV D-pad remote control router for PlayerScreen (Short-Drama Express Scheme):
 * - Full-screen (no overlay):
 *     - UP / CH+  -> seamless previous episode
 *     - DOWN / CH- -> seamless next episode
 *     - LEFT / RIGHT tap -> adaptive 5s/10s/15s seek with minimal bottom progress bar
 *     - RIGHT long-press -> 3.0x boost speed
 *     - OK / ENTER / PLAY_PAUSE -> pause + open bottom interactive dock (or resume)
 *     - MENU / INFO / SETTINGS -> open bottom interactive dock WITHOUT pausing
 *     - BACK -> layered dismiss -> double-back exit
 * - When bottom dock or episode drawer is open:
 *     - Compose focus system navigates pills/sub-panels/episodes cleanly
 *     - MENU / BACK dismisses one layer at a time
 */
class PlayerKeyHandler(
    private val controller: PlaybackController,
    private val onBackPressed: () -> Unit
) {
    private var rightLongPressTriggered = false
    private var lastLeftSeekMs = 0L

    private fun isMenuToggleKey(code: Int): Boolean =
        code == AndroidKeyEvent.KEYCODE_MENU ||
            code == AndroidKeyEvent.KEYCODE_BOOKMARK ||
            code == AndroidKeyEvent.KEYCODE_SETTINGS ||
            code == AndroidKeyEvent.KEYCODE_GUIDE ||
            code == AndroidKeyEvent.KEYCODE_INFO

    fun onKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        val code = native.keyCode
        val state = controller.state.value

        if (event.type == KeyEventType.KeyDown && state.showMenuDock) {
            controller.touchMenu()
        }

        // Episode drawer open: let Compose focus navigate grid; intercept MENU / BACK cleanly
        if (state.showEpisodeDrawer) {
            if (isMenuToggleKey(code) || code == AndroidKeyEvent.KEYCODE_BACK) {
                if (event.type == KeyEventType.KeyUp) {
                    controller.setEpisodeDrawerVisible(false)
                }
                return true
            }
            return false
        }

        // Error overlay open: let Compose focus navigate Retry / Route / Next buttons; handle BACK/MENU cleanly
        if (state.errorMessage != null && !state.isLoading) {
            if (code == AndroidKeyEvent.KEYCODE_BACK) {
                if (event.type == KeyEventType.KeyUp) onBackPressed()
                return true
            }
            if (isMenuToggleKey(code) && state.hasAlternativeRoute) {
                if (event.type == KeyEventType.KeyUp) controller.switchAlternativeRoute()
                return true
            }
            return false
        }

        // Bottom interactive dock open: let Compose focus navigate pills & sub-panels
        if (state.showMenuDock) {
            if (code == AndroidKeyEvent.KEYCODE_BACK) {
                if (event.type == KeyEventType.KeyDown) {
                    onBackPressed()
                }
                return true
            }
            if (isMenuToggleKey(code)) {
                if (event.type == KeyEventType.KeyUp) {
                    controller.closeAllOverlays()
                }
                return true
            }
            if (code == AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                if (event.type == KeyEventType.KeyDown) {
                    controller.togglePlayPause()
                }
                return true
            }
            return false
        }

        // Full-screen playback controls
        if (event.type == KeyEventType.KeyDown) {
            return when {
                code == AndroidKeyEvent.KEYCODE_DPAD_UP || code == AndroidKeyEvent.KEYCODE_CHANNEL_UP || code == AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    controller.switchEpisodeDelta(-1)
                    true
                }

                code == AndroidKeyEvent.KEYCODE_DPAD_DOWN || code == AndroidKeyEvent.KEYCODE_CHANNEL_DOWN || code == AndroidKeyEvent.KEYCODE_MEDIA_NEXT -> {
                    controller.switchEpisodeDelta(+1)
                    true
                }

                code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (native.repeatCount >= 4 && !rightLongPressTriggered) {
                        rightLongPressTriggered = true
                        controller.setBoostSpeed(true)
                    }
                    true
                }

                code == AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                    val now = SystemClock.elapsedRealtime()
                    if (native.repeatCount == 0 || now - lastLeftSeekMs >= 260L) {
                        lastLeftSeekMs = now
                        controller.seekBy(-5_000L)
                    }
                    true
                }

                code == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                    code == AndroidKeyEvent.KEYCODE_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (state.errorMessage != null) {
                        controller.retryCurrent()
                    } else {
                        controller.togglePlayPause()
                    }
                    true
                }

                isMenuToggleKey(code) -> true
                code == AndroidKeyEvent.KEYCODE_BACK -> true
                else -> false
            }
        }

        if (event.type == KeyEventType.KeyUp) {
            return when {
                code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (rightLongPressTriggered) {
                        rightLongPressTriggered = false
                        controller.setBoostSpeed(false)
                    } else {
                        controller.seekBy(+5_000L)
                    }
                    true
                }

                isMenuToggleKey(code) -> {
                    controller.openMenuDock(pausePlayback = false)
                    true
                }

                code == AndroidKeyEvent.KEYCODE_BACK -> {
                    onBackPressed()
                    true
                }

                else -> false
            }
        }

        return false
    }
}
