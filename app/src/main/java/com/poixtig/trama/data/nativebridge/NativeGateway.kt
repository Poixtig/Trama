package com.poixtig.trama.data.nativebridge

import android.os.SystemClock
import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.CoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

interface NativeGateway {
    suspend fun call(payload: JsonObject, timeoutMs: Long = 35_000L): JsonObject
}

class JniNativeGateway(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) : NativeGateway {

    // Bounded IO dispatcher prevents slow/stalled JNI calls from starving global Dispatchers.IO
    @OptIn(ExperimentalCoroutinesApi::class)
    private val jniDispatcher = Dispatchers.IO.limitedParallelism(8)

    private external fun nativeRequest(jsonPayload: String): String

    override suspend fun call(payload: JsonObject, timeoutMs: Long): JsonObject {
        ensureLoaded()
        val action = payload["action"]?.jsonPrimitive?.contentOrNull ?: "unknown"
        val effectiveTimeoutMs = timeoutMs.coerceIn(2_000L, 60_000L)
        val payloadWithTimeout = buildJsonObject {
            payload.forEach { (k, v) -> put(k, v) }
            if (!payload.containsKey("timeoutMs")) {
                put("timeoutMs", effectiveTimeoutMs)
            }
        }
        val startMs = SystemClock.elapsedRealtime()
        return try {
            // Give Go context.WithTimeout 1.5s head start to abort cleanly before Kotlin cancels
            withTimeout(effectiveTimeoutMs + 1_500L) {
                withContext(jniDispatcher) {
                    val rawResponse = nativeRequest(payloadWithTimeout.toString())
                    val elapsedMs = SystemClock.elapsedRealtime() - startMs
                    val root = runCatching { json.parseToJsonElement(rawResponse).jsonObject }
                        .getOrElse {
                            TramaDiagnostics.error("JNI", "action=$action 返回非 JSON 数据 (${elapsedMs}ms)")
                            throw CoreException("本地核心返回格式异常")
                        }
                    val ok = root["ok"]?.jsonPrimitive?.booleanOrNull == true
                    if (!ok) {
                        val error = root["error"]?.jsonPrimitive?.contentOrNull ?: "请求失败，请重试"
                        val code = root["code"]?.jsonPrimitive?.contentOrNull ?: ""
                        val isBenignCancel = error.contains("context canceled", ignoreCase = true)
                        val isDeadline = error.contains("deadline exceeded", ignoreCase = true)
                        if (!isBenignCancel) {
                            TramaDiagnostics.recordApiResult(ok = false, timeout = isDeadline, errorText = "$code $error")
                            TramaDiagnostics.warn("CORE", "action=$action 失败 (${elapsedMs}ms): $error (code=$code)")
                        }
                        if (isDeadline) {
                            throw CoreException("红果站源响应超时，请重试", code)
                        }
                        throw CoreException(error, code)
                    }
                    TramaDiagnostics.recordApiResult(ok = true)
                    if (action in LOGGED_ACTIONS) {
                        TramaDiagnostics.info("CORE", "action=$action 成功 (${elapsedMs}ms)")
                    }
                    root["data"]?.jsonObject ?: JsonObject(emptyMap())
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            val elapsedMs = SystemClock.elapsedRealtime() - startMs
            TramaDiagnostics.recordApiResult(ok = false, timeout = true, errorText = "timeout")
            TramaDiagnostics.warn("CORE", "action=$action 超时 (${elapsedMs}ms / 上限 ${effectiveTimeoutMs}ms)")
            throw CoreException("红果站源响应超时，请重试")
        }
    }

    companion object {
        private val LOGGED_ACTIONS = setOf(
            "initialize",
            "applyUpstreamConfig",
            "recommendations",
            "rankings",
            "detail",
            "resolve",
            "fallback"
        )

        @Volatile
        private var loaded = false

        private fun ensureLoaded() {
            if (loaded) return
            synchronized(this) {
                if (!loaded) {
                    TramaDiagnostics.info("JNI", "加载原生桥接库 libtrama_jni.so")
                    System.loadLibrary("trama_jni")
                    loaded = true
                }
            }
        }
    }
}
