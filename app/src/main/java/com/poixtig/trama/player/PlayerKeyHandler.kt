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
    private val onExitPlayer: () -> Unit
) {
    private var rightLongPressTriggered = false
    private var lastLeftSeekMs = 0L

    fun onKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        val code = native.keyCode
        val state = controller.state.value

        // When episode drawer is open, let Compose focus system handle D-pad except BACK/MENU
        if (state.showEpisodeDrawer) {
            if (event.type == KeyEventType.KeyUp && (code == AndroidKeyEvent.KEYCODE_BACK || code == AndroidKeyEvent.KEYCODE_MENU)) {
                controller.setEpisodeDrawerVisible(false)
                return true
            }
            return false
        }

        if (event.type == KeyEventType.KeyDown) {
            return when (code) {
                AndroidKeyEvent.KEYCODE_DPAD_UP,
                AndroidKeyEvent.KEYCODE_CHANNEL_UP -> {
                    controller.switchEpisodeDelta(-1)
                    true
                }

                AndroidKeyEvent.KEYCODE_DPAD_DOWN,
                AndroidKeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    controller.switchEpisodeDelta(+1)
                    true
                }

                AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (native.repeatCount >= 4 && !rightLongPressTriggered) {
                        rightLongPressTriggered = true
                        controller.setBoostSpeed(true)
                    }
                    true
                }

                AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                    val now = SystemClock.elapsedRealtime()
                    if (native.repeatCount == 0 || now - lastLeftSeekMs >= 260L) {
                        lastLeftSeekMs = now
                        controller.seekBy(-10_000L)
                    }
                    true
                }

                AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                AndroidKeyEvent.KEYCODE_ENTER,
                AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (state.errorMessage != null) {
                        controller.retryCurrent()
                    } else {
                        controller.togglePlayPause()
                    }
                    true
                }

                AndroidKeyEvent.KEYCODE_MENU,
                AndroidKeyEvent.KEYCODE_BOOKMARK -> {
                    controller.setEpisodeDrawerVisible(true)
                    true
                }

                AndroidKeyEvent.KEYCODE_BACK -> true
                else -> false
            }
        }

        if (event.type == KeyEventType.KeyUp) {
            return when (code) {
                AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (rightLongPressTriggered) {
                        rightLongPressTriggered = false
                        controller.setBoostSpeed(false)
                    } else {
                        controller.seekBy(+10_000L)
                    }
                    true
                }

                AndroidKeyEvent.KEYCODE_BACK -> {
                    when {
                        state.showHud && state.isPlaying -> controller.hideHud()
                        else -> onExitPlayer()
                    }
                    true
                }

                else -> false
            }
        }

        return false
    }
}
