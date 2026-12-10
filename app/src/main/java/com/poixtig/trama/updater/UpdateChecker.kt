package com.poixtig.trama.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.poixtig.trama.BuildConfig
import com.poixtig.trama.diagnostics.TramaDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val releaseNotes: String,
    val downloadUrl: String
)

sealed interface UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

/**
 * Isolated OTA updater checking GitHub latest.json + GitHub Releases API,
 * downloading the armeabi-v7a APK with extended timeout, checking Android 8+ install
 * permission, and triggering FileProvider install.
 */
class UpdateChecker(
    private val context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .followRedirects(true)
        .build()

    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        TramaDiagnostics.info("OTA", "开始检查更新，当前版本 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        val fromLatestJson = runCatching { fetchFromLatestJson() }
            .onFailure { TramaDiagnostics.warn("OTA", "latest.json 拉取失败: ${it.message}") }
            .getOrNull()
        val candidate = if (fromLatestJson != null && fromLatestJson.downloadUrl.isNotBlank()) {
            fromLatestJson
        } else {
            runCatching { fetchFromGitHubRelease(fromLatestJson) }
                .onFailure { TramaDiagnostics.warn("OTA", "GitHub Releases API 拉取失败: ${it.message}") }
                .getOrNull()
        }

        if (candidate == null) {
            val msg = "无法连接 GitHub 更新源，请检查网络"
            TramaDiagnostics.warn("OTA", msg)
            return@withContext UpdateCheckResult.Failed(msg)
        }

        val isNewer = candidate.versionCode > BuildConfig.VERSION_CODE ||
            (candidate.versionCode == 0 && compareSemver(candidate.versionName, BuildConfig.VERSION_NAME) > 0)

        val isTrustedUrl = candidate.downloadUrl.startsWith("https://github.com/Poixtig/Trama/releases/download/") ||
            candidate.downloadUrl.startsWith("https://objects.githubusercontent.com/")

        if (isNewer && isTrustedUrl && candidate.downloadUrl.endsWith(".apk")) {
            TramaDiagnostics.info("OTA", "发现新版本 v${candidate.versionName} (${candidate.versionCode}) url=${candidate.downloadUrl}")
            UpdateCheckResult.Available(candidate)
        } else {
            TramaDiagnostics.info("OTA", "当前已是最新版本 v${BuildConfig.VERSION_NAME} (远端 v${candidate.versionName}/${candidate.versionCode})")
            UpdateCheckResult.UpToDate
        }
    }

    suspend fun downloadAndInstall(
        info: UpdateInfo,
        onProgress: (Float) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isTrustedUrl = info.downloadUrl.startsWith("https://github.com/Poixtig/Trama/releases/download/") ||
                info.downloadUrl.startsWith("https://objects.githubusercontent.com/")
            if (!isTrustedUrl || !info.downloadUrl.endsWith(".apk")) {
                error("不受信任的更新包地址")
            }

            TramaDiagnostics.info("OTA", "开始下载更新包: ${info.downloadUrl}")
            val updateDir = File(context.cacheDir, "updates")
            if (!updateDir.exists()) updateDir.mkdirs()
            val apkFile = File(updateDir, "Trama-v${info.versionName}.apk")

            val req = Request.Builder()
                .url(info.downloadUrl)
                .header("User-Agent", "Trama-TV/${BuildConfig.VERSION_NAME}")
                .build()

            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("下载失败 HTTP ${resp.code}")
                val body = resp.body ?: error("响应体为空")
                val total = body.contentLength()
                var downloaded = 0L
                body.byteStream().use { input ->
                    FileOutputStream(apkFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            if (total > 0L) {
                                onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                TramaDiagnostics.info("OTA", "更新包下载完成: ${apkFile.name} (${downloaded / 1024} KB)")
            }
            onProgress(1f)
            withContext(Dispatchers.Main) {
                launchInstaller(apkFile)
            }
        }.onFailure { err ->
            TramaDiagnostics.error("OTA", "更新包下载或安装失败", err)
        }
    }

    private fun launchInstaller(apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            TramaDiagnostics.warn("OTA", "尚未授予「安装未知应用」权限，尝试跳转系统授权页")
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(permIntent) }
            error("请先在系统设置中允许 Trama 安装未知应用，授权后再次点击安装")
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        TramaDiagnostics.info("OTA", "拉起系统安装器: ${apkFile.name}")
        context.startActivity(intent)
    }

    private fun fetchFromLatestJson(): UpdateInfo? {
        val req = Request.Builder()
            .url(LATEST_JSON_URL)
            .header("User-Agent", "Trama-TV/${BuildConfig.VERSION_NAME}")
            .build()
        apiClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body?.string() ?: return null
            val obj = json.parseToJsonElement(text).jsonObject
            val url = obj["apkUrl"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: obj["downloadUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val notes = obj["changelog"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: obj["releaseNotes"]?.jsonPrimitive?.contentOrNull.orEmpty()
            return UpdateInfo(
                versionName = obj["versionName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                versionCode = obj["versionCode"]?.jsonPrimitive?.intOrNull ?: 0,
                releaseNotes = notes,
                downloadUrl = url
            )
        }
    }

    private fun fetchFromGitHubRelease(seed: UpdateInfo?): UpdateInfo? {
        val req = Request.Builder()
            .url(RELEASES_API_URL)
            .header("User-Agent", "Trama-TV/${BuildConfig.VERSION_NAME}")
            .header("Accept", "application/vnd.github+json")
            .build()
        apiClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body?.string() ?: return null
            val list = json.parseToJsonElement(text).jsonArray
            val first = list.firstOrNull()?.jsonObject ?: return null
            val assets = first["assets"]?.jsonArray.orEmpty()
            val apkAsset = assets.firstOrNull { elem ->
                val name = elem.jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                name.endsWith(".apk", ignoreCase = true)
            }?.jsonObject ?: return null

            val apkUrl = apkAsset["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val tagName = first["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty().removePrefix("v")
            val bodyNotes = first["body"]?.jsonPrimitive?.contentOrNull.orEmpty()

            return UpdateInfo(
                versionName = seed?.versionName?.takeIf { it.isNotBlank() } ?: tagName,
                versionCode = seed?.versionCode ?: 0,
                releaseNotes = seed?.releaseNotes?.takeIf { it.isNotBlank() } ?: bodyNotes,
                downloadUrl = apkUrl
            )
        }
    }

    private fun compareSemver(a: String, b: String): Int {
        val pa = a.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    companion object {
        private const val LATEST_JSON_URL = "https://raw.githubusercontent.com/Poixtig/Trama/main/latest.json"
        private const val RELEASES_API_URL = "https://api.github.com/repos/Poixtig/Trama/releases?per_page=3"
    }
}
