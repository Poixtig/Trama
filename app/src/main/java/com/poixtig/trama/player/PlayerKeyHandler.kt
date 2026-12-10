package com.poixtig.trama.player

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type

/**
 * Isolated Android TV D-pad remote control router for PlayerScreen.
 * Handles UP/DOWN episode switching, OK play/pause, LEFT/RIGHT seek,
 * long-press RIGHT 3x boost speed, MENU episode drawer, and layered BACK.
 */
class PlayerKeyHandler(
    private val controller: PlaybackController,
    private val onBackPressed: () -> Unit
) {
    private var rightLongPressTriggered = false
    private var lastLeftSeekMs = 0L

    private fun isEpisodeDrawerToggleKey(code: Int): Boolean =
        code == AndroidKeyEvent.KEYCODE_MENU ||
            code == AndroidKeyEvent.KEYCODE_BOOKMARK ||
            code == AndroidKeyEvent.KEYCODE_SETTINGS ||
            code == AndroidKeyEvent.KEYCODE_GUIDE ||
            code == AndroidKeyEvent.KEYCODE_INFO

    fun onKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        val code = native.keyCode
        val state = controller.state.value

        // When episode drawer is open, let Compose focus system handle D-pad except BACK/MENU
        if (state.showEpisodeDrawer) {
            if (isEpisodeDrawerToggleKey(code) || code == AndroidKeyEvent.KEYCODE_BACK) {
                if (event.type == KeyEventType.KeyUp) {
                    controller.setEpisodeDrawerVisible(false)
                }
                return true
            }
            return false
        }

        if (event.type == KeyEventType.KeyDown) {
            return when {
                code == AndroidKeyEvent.KEYCODE_DPAD_UP || code == AndroidKeyEvent.KEYCODE_CHANNEL_UP -> {
                    controller.switchEpisodeDelta(-1)
                    true
                }

                code == AndroidKeyEvent.KEYCODE_DPAD_DOWN || code == AndroidKeyEvent.KEYCODE_CHANNEL_DOWN -> {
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
                        controller.seekBy(-10_000L)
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

                // Consume KeyDown without toggling; toggle exclusively on KeyUp so KeyUp doesn't immediately close it
                isEpisodeDrawerToggleKey(code) -> true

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
                        controller.seekBy(+10_000L)
                    }
                    true
                }

                isEpisodeDrawerToggleKey(code) -> {
                    controller.setEpisodeDrawerVisible(true)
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
