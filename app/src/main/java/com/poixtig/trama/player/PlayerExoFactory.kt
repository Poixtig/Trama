package com.poixtig.trama.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.poixtig.trama.domain.model.PlaybackPlan

/**
 * Isolated Media3 ExoPlayer factory tuned specifically for 32-bit armeabi-v7a TVs
 * with 192 MB Dalvik heap: 12 MB buffer cap, 650 ms fast start, hardware-first decoding.
 */
object PlayerExoFactory {

    private const val TARGET_BUFFER_BYTES = 12 * 1024 * 1024 // 12 MB strict cap for 192 MB TV heap
    private const val MIN_BUFFER_MS = 4_000
    private const val MAX_BUFFER_MS = 18_000
    private const val PLAYBACK_BUFFER_MS = 650
    private const val REBUFFER_MS = 1_200

    @OptIn(UnstableApi::class)
    fun createPlayer(context: Context): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                PLAYBACK_BUFFER_MS,
                REBUFFER_MS
            )
            .setTargetBufferBytes(TARGET_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA)
            .build()

        return ExoPlayer.Builder(context.applicationContext)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    @OptIn(UnstableApi::class)
    fun buildMediaSource(context: Context, plan: PlaybackPlan): MediaSource {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(plan.headers)

        val mediaSourceFactory = DefaultMediaSourceFactory(context.applicationContext)
            .setDataSourceFactory(httpFactory)

        return mediaSourceFactory.createMediaSource(MediaItem.fromUri(plan.url))
    }
}
