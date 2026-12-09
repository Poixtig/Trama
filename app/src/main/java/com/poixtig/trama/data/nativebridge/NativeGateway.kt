package com.poixtig.trama.data.nativebridge

import com.poixtig.trama.diagnostics.TramaDiagnostics
import com.poixtig.trama.domain.model.CoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

interface NativeGateway {
    suspend fun call(payload: JsonObject, timeoutMs: Long = 35_000L): JsonObject
}

class JniNativeGateway(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) : NativeGateway {

    private external fun nativeRequest(jsonPayload: String): String

    override suspend fun call(payload: JsonObject, timeoutMs: Long): JsonObject {
        ensureLoaded()
        val action = payload["action"]?.jsonPrimitive?.contentOrNull ?: "unknown"
        return try {
            withTimeout(timeoutMs) {
                withContext(Dispatchers.IO) {
                    val rawResponse = nativeRequest(payload.toString())
                    val root = runCatching { json.parseToJsonElement(rawResponse).jsonObject }
                        .getOrElse {
                            TramaDiagnostics.error("JNI", "action=$action 返回非 JSON 数据")
                            throw CoreException("本地核心返回格式异常")
                        }
                    val ok = root["ok"]?.jsonPrimitive?.booleanOrNull == true
                    if (!ok) {
                        val error = root["error"]?.jsonPrimitive?.contentOrNull ?: "请求失败，请重试"
                        val code = root["code"]?.jsonPrimitive?.contentOrNull ?: ""
                        TramaDiagnostics.warn("CORE", "action=$action 失败: $error (code=$code)")
                        throw CoreException(error, code)
                    }
                    if (action == "initialize" || action == "applyUpstreamConfig") {
                        TramaDiagnostics.info("CORE", "action=$action 执行成功")
                    }
                    root["data"]?.jsonObject ?: JsonObject(emptyMap())
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            TramaDiagnostics.warn("CORE", "action=$action 超时 (${timeoutMs}ms)")
            throw CoreException("红果站源响应超时，请重试")
        }
    }

    companion object {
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
