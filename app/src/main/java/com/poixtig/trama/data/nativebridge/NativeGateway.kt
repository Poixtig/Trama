package com.poixtig.trama.data.nativebridge

import com.poixtig.trama.domain.model.CoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Isolation boundary for the native Go protocol engine.
 * Can be mocked in unit tests or swapped without touching repository/UI code.
 */
interface NativeGateway {
    suspend fun call(payload: JsonObject, timeoutMs: Long = 35_000L): JsonObject
}

class JniNativeGateway(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) : NativeGateway {

    private external fun nativeRequest(jsonPayload: String): String

    override suspend fun call(payload: JsonObject, timeoutMs: Long): JsonObject {
        ensureLoaded()
        return withTimeout(timeoutMs) {
            withContext(Dispatchers.IO) {
                val rawResponse = nativeRequest(payload.toString())
                val root = runCatching { json.parseToJsonElement(rawResponse).jsonObject }
                    .getOrElse { throw CoreException("本地核心返回格式异常") }
                val ok = root["ok"]?.jsonPrimitive?.booleanOrNull == true
                if (!ok) {
                    val error = root["error"]?.jsonPrimitive?.contentOrNull ?: "请求失败，请重试"
                    val code = root["code"]?.jsonPrimitive?.contentOrNull ?: ""
                    throw CoreException(error, code)
                }
                root["data"]?.jsonObject ?: JsonObject(emptyMap())
            }
        }
    }

    companion object {
        @Volatile
        private var loaded = false

        private fun ensureLoaded() {
            if (loaded) return
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("trama_jni")
                    loaded = true
                }
            }
        }
    }
}
