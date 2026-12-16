package com.poixtig.trama.player

import android.content.Context
import android.util.Base64
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.ExoMediaDrm
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.MediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.source.MediaSource
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.PlaybackPlan
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class EpisodeMediaTag(
    val index: Int,
    val episodeNumber: Int,
    val plan: PlaybackPlan
)

/**
 * Isolated Media3 ExoPlayer factory tuned specifically for 32-bit armeabi-v7a TVs
 * with 192 MB Dalvik heap: 12 MB buffer cap, fast start, hardware-first decoding,
 * native ClearKey CENC decryption, and MediaItem tagging for gapless playlist transitions.
 */
object PlayerExoFactory {

    private const val TARGET_BUFFER_BYTES = 12 * 1024 * 1024 // 12 MB strict cap for 192 MB TV heap
    private const val MIN_BUFFER_MS = 4_000
    private const val MAX_BUFFER_MS = 18_000
    private const val PLAYBACK_BUFFER_MS = 350
    private const val REBUFFER_MS = 850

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

        // Enable decoder fallback so MediaTek/MStar TVs (OMX.MS.HEVC.Decoder NO_EXCEEDS_CAPABILITIES)
        // automatically fall back instead of throwing ERROR_CODE_DECODING_FAILED.
        val renderersFactory = DefaultRenderersFactory(context.applicationContext)
            .setEnableDecoderFallback(true)

        return ExoPlayer.Builder(context.applicationContext, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    @OptIn(UnstableApi::class)
    fun buildMediaSource(
        context: Context,
        plan: PlaybackPlan,
        tag: EpisodeMediaTag? = null
    ): MediaSource {
        val isLoopback = plan.url.startsWith("http://127.0.0.1") || plan.url.startsWith("http://localhost")
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(if (isLoopback) 30_000 else 20_000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(plan.headers)

        val mediaSourceFactory = DefaultMediaSourceFactory(context.applicationContext)
            .setDataSourceFactory(httpFactory)
            .setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy(4) {
                override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                    val cause = loadErrorInfo.exception
                    if (cause is HttpDataSource.InvalidResponseCodeException &&
                        cause.responseCode in setOf(401, 403, 404, 410)
                    ) {
                        return C.TIME_UNSET
                    }
                    return super.getRetryDelayMsFor(loadErrorInfo)
                }
            })

        val keyBytes = decodeHexKey(plan.decryptionKey)
        if (keyBytes != null) {
            val keyB64Url = Base64.encodeToString(
                keyBytes,
                Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
            )
            val callback = object : MediaDrmCallback {
                override fun executeProvisionRequest(
                    uuid: UUID,
                    request: ExoMediaDrm.ProvisionRequest
                ): ByteArray = ByteArray(0)

                override fun executeKeyRequest(
                    uuid: UUID,
                    request: ExoMediaDrm.KeyRequest
                ): ByteArray {
                    val reqJson = runCatching {
                        JSONObject(String(request.data, Charsets.UTF_8))
                    }.getOrNull()
                    val kids = reqJson?.optJSONArray("kids")
                    val keysArray = JSONArray()
                    if (kids != null && kids.length() > 0) {
                        for (i in 0 until kids.length()) {
                            val kid = kids.optString(i)
                            if (kid.isNotBlank()) {
                                keysArray.put(
                                    JSONObject()
                                        .put("kty", "oct")
                                        .put("k", keyB64Url)
                                        .put("kid", kid)
                                )
                            }
                        }
                    } else {
                        keysArray.put(
                            JSONObject()
                                .put("kty", "oct")
                                .put("k", keyB64Url)
                                .put("kid", keyB64Url)
                        )
                    }
                    val resp = JSONObject()
                        .put("keys", keysArray)
                        .put("type", "temporary")
                        .toString()
                    TramaDiagnostics.info("PLAYER", "ClearKey CENC 密钥已下发 (kids=${keysArray.length()})")
                    return resp.toByteArray(Charsets.UTF_8)
                }
            }
            val drmManager = DefaultDrmSessionManager.Builder()
                .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .setMultiSession(false)
                .build(callback)
            mediaSourceFactory.setDrmSessionManagerProvider { drmManager }
        }

        val mediaItem = MediaItem.Builder()
            .setUri(plan.url)
            .apply { if (tag != null) setTag(tag) }
            .build()
        return mediaSourceFactory.createMediaSource(mediaItem)
    }

    private fun decodeHexKey(hex: String): ByteArray? {
        val clean = hex.trim()
        if (clean.length != 32) return null
        return runCatching {
            ByteArray(16) { i ->
                clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }
}
