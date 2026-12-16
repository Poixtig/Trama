package com.poixtig.trama.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.poixtig.trama.BuildConfig
import com.poixtig.trama.diagnostics.TramaDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
import java.util.concurrent.atomic.AtomicBoolean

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
 * Multi-mirror fastest-win OTA updater for Trama:
 * - Concurrent manifest race across 13 China GitHub proxies + jsDelivr + GitHub direct
 * - Concurrent Range: bytes=0-0 APK mirror probe to pick the fastest live download node
 * - Strict official GitHub APK URL allowlist + PK zip header verification + automatic failover
 */
class UpdateChecker(
    private val context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .followRedirects(true)
        .build()

    @Volatile
    private var lastFastPrefix: String? = null

    private fun isTrustedApkUrl(url: String): Boolean {
        return url.endsWith(".apk", ignoreCase = true) && (
            url.startsWith("https://github.com/Poixtig/Trama/releases/download/") ||
                url.startsWith("https://objects.githubusercontent.com/")
            )
    }

    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        TramaDiagnostics.info("OTA", "开始多镜像竞速检查更新，当前版本 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        val fromLatestJson = runCatching { raceLatestJson() }
            .onFailure { TramaDiagnostics.warn("OTA", "多镜像 latest.json 竞速失败: ${it.message}") }
            .getOrNull()

        val candidate = if (fromLatestJson != null && fromLatestJson.downloadUrl.isNotBlank()) {
            fromLatestJson
        } else {
            runCatching { fetchFromGitHubRelease(fromLatestJson) }
                .onFailure { TramaDiagnostics.warn("OTA", "GitHub Releases API 兜底失败: ${it.message}") }
                .getOrNull()
        }

        if (candidate == null) {
            val msg = "所有更新镜像均暂时不可用，请检查网络连接"
            TramaDiagnostics.warn("OTA", msg)
            return@withContext UpdateCheckResult.Failed(msg)
        }

        val isNewer = candidate.versionCode > BuildConfig.VERSION_CODE ||
            (candidate.versionCode == 0 && compareSemver(candidate.versionName, BuildConfig.VERSION_NAME) > 0)

        if (isNewer && isTrustedApkUrl(candidate.downloadUrl)) {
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
            if (!isTrustedApkUrl(info.downloadUrl)) {
                error("不受信任的更新包地址")
            }

            val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val partFile = File(updateDir, "Trama-v${info.versionName}.apk.part")
            val apkFile = File(updateDir, "Trama-v${info.versionName}.apk")
            partFile.delete()
            if (isValidCachedApk(apkFile)) {
                TramaDiagnostics.info("OTA", "复用已下载的完整安装包: ${apkFile.name}")
                onProgress(1f)
                withContext(Dispatchers.Main) {
                    launchInstaller(apkFile)
                }
                return@runCatching
            }
            apkFile.delete()

            TramaDiagnostics.info("OTA", "正在对 ${CHINA_PROXY_PREFIXES.size + 1} 个下载节点发起并发测速...")
            val fastestWinner = probeFastestApkMirror(info.downloadUrl)
            val orderedCandidates = buildOrderedApkCandidates(info.downloadUrl, fastestWinner)

            var lastErr: Throwable = IllegalStateException("所有下载节点均失败")
            var succeeded = false

            for ((label, url) in orderedCandidates) {
                partFile.delete()
                val attempt = runCatching {
                    TramaDiagnostics.info("OTA", "开始通过最快节点 [$label] 下载更新包")
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Trama-TV/${BuildConfig.VERSION_NAME}")
                        .header("Cache-Control", "no-cache")
                        .build()

                    val call = downloadClient.newCall(req)
                    try {
                        call.execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val ct = resp.header("Content-Type").orEmpty()
                        if (ct.contains("text/html", ignoreCase = true) || ct.contains("text/plain", ignoreCase = true)) {
                            error("镜像返回非 APK 页面 ($ct)")
                        }
                        val body = resp.body ?: error("响应体为空")
                        val total = body.contentLength()
                        var downloaded = 0L
                        var headerChecked = false
                        body.byteStream().use { input ->
                            FileOutputStream(partFile).use { output ->
                                val buf = ByteArray(32 * 1024)
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    if (!headerChecked && read >= 2) {
                                        if (buf[0] != 0x50.toByte() || buf[1] != 0x4B.toByte()) {
                                            error("文件头校验失败，非合法 APK")
                                        }
                                        headerChecked = true
                                    }
                                    output.write(buf, 0, read)
                                    downloaded += read
                                    if (total > 0L) {
                                        onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 0.99f))
                                    }
                                }
                            }
                        }
                        if (downloaded < 500_000L) error("APK 文件过小不完整 (${downloaded / 1024} KB)")
                        TramaDiagnostics.info("OTA", "节点 [$label] 下载完成: ${apkFile.name} (${downloaded / 1024} KB)")
                        }
                    } catch (ce: CancellationException) {
                        call.cancel()
                        partFile.delete()
                        throw ce
                    }
                    if (!partFile.renameTo(apkFile)) {
                        partFile.copyTo(apkFile, overwrite = true)
                        partFile.delete()
                    }
                }
                if (attempt.isSuccess) {
                    succeeded = true
                    break
                }
                val ex = attempt.exceptionOrNull()
                if (ex is CancellationException) throw ex
                lastErr = ex ?: lastErr
                TramaDiagnostics.warn("OTA", "节点 [$label] 下载失败，自动切换下一节点: ${lastErr.message}")
            }

            if (!succeeded) throw lastErr

            onProgress(1f)
            withContext(Dispatchers.Main) {
                launchInstaller(apkFile)
            }
        }.onFailure { err ->
            TramaDiagnostics.error("OTA", "更新包下载或安装失败", err)
        }
    }

    private suspend fun raceLatestJson(): UpdateInfo = coroutineScope {
        val candidates = buildManifestCandidates()
        val wonOnce = AtomicBoolean(false)
        val ch = Channel<Result<UpdateInfo>>(candidates.size)

        for ((label, url, prefix) in candidates) {
            launch(Dispatchers.IO) {
                val res = runCatching {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Trama-TV/${BuildConfig.VERSION_NAME}")
                        .header("Cache-Control", "no-cache")
                        .build()
                    apiClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val text = resp.body?.string().orEmpty().trim()
                        if (!text.startsWith("{")) error("非 JSON 响应")
                        val obj = json.parseToJsonElement(text).jsonObject
                        val dlUrl = obj["apkUrl"]?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                            ?: obj["downloadUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (!isTrustedApkUrl(dlUrl)) error("非法 apkUrl")
                        val notes = obj["changelog"]?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                            ?: obj["releaseNotes"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val verName = obj["versionName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val verCode = obj["versionCode"]?.jsonPrimitive?.intOrNull ?: 0
                        if (verName.isBlank() && verCode <= 0) error("版本字段缺失")
                        if (wonOnce.compareAndSet(false, true)) {
                            if (prefix != null) lastFastPrefix = prefix
                            TramaDiagnostics.info("OTA", "Manifest 竞速胜出节点: [$label]")
                        }
                        UpdateInfo(verName, verCode, notes, dlUrl)
                    }
                }
                ch.trySend(res)
            }
        }

        var lastErr: Throwable = IllegalStateException("所有 Manifest 镜像均不可用")
        repeat(candidates.size) {
            val r = ch.receive()
            if (r.isSuccess) {
                coroutineContext.cancelChildren()
                return@coroutineScope r.getOrThrow()
            } else {
                lastErr = r.exceptionOrNull() ?: lastErr
            }
        }
        throw lastErr
    }

    private suspend fun probeFastestApkMirror(canonicalApkUrl: String): Pair<String, String>? = coroutineScope {
        val candidates = buildAllApkCandidates(canonicalApkUrl)
        val ch = Channel<Pair<String, String>?>(candidates.size)

        for ((label, url) in candidates) {
            launch(Dispatchers.IO) {
                val ok = runCatching {
                    val req = Request.Builder()
                        .url(url)
                        .header("Range", "bytes=0-0")
                        .header("User-Agent", "Trama-TV/${BuildConfig.VERSION_NAME}")
                        .header("Cache-Control", "no-cache")
                        .build()
                    probeClient.newCall(req).execute().use { resp ->
                        if (resp.code != 200 && resp.code != 206) return@use false
                        val ct = resp.header("Content-Type").orEmpty()
                        if (ct.contains("text/html", true) || ct.contains("text/plain", true)) return@use false
                        val totalFromRange = resp.header("Content-Range")
                            ?.substringAfterLast("/")?.toLongOrNull() ?: -1L
                        val len = resp.body?.contentLength() ?: -1L
                        val validSize = totalFromRange > 500_000L || (resp.code == 206 && len == 1L) || len > 500_000L
                        validSize
                    }
                }.getOrDefault(false)
                ch.trySend(if (ok) (label to url) else null)
            }
        }

        repeat(candidates.size) {
            val winner = ch.receive()
            if (winner != null) {
                TramaDiagnostics.info("OTA", "APK 并发测速最快节点胜出: [${winner.first}]")
                coroutineContext.cancelChildren()
                return@coroutineScope winner
            }
        }
        null
    }

    private fun buildManifestCandidates(): List<Triple<String, String, String?>> {
        val out = mutableListOf<Triple<String, String, String?>>()
        for ((label, prefix) in CHINA_PROXY_PREFIXES) {
            out.add(Triple(label, "$prefix$LATEST_JSON_URL", prefix))
        }
        out.add(Triple("jsDelivr CDN", JSDELIVR_LATEST_URL, null))
        out.add(Triple("Fastly jsDelivr", FASTLY_JSDELIVR_LATEST_URL, null))
        out.add(Triple("GitHub Raw 直连", LATEST_JSON_URL, ""))
        return out
    }

    private fun buildAllApkCandidates(canonicalApkUrl: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for ((label, prefix) in CHINA_PROXY_PREFIXES) {
            out.add(label to "$prefix$canonicalApkUrl")
        }
        out.add("GitHub 直连" to canonicalApkUrl)
        return out
    }

    private fun buildOrderedApkCandidates(
        canonicalApkUrl: String,
        fastestWinner: Pair<String, String>?
    ): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()
        fastestWinner?.let { out[it.first] = it.second }
        lastFastPrefix?.takeIf { it.isNotEmpty() }?.let { pref ->
            val label = CHINA_PROXY_PREFIXES.firstOrNull { it.second == pref }?.first ?: pref
            out.putIfAbsent(label, "$pref$canonicalApkUrl")
        }
        for ((label, prefix) in CHINA_PROXY_PREFIXES) {
            out.putIfAbsent(label, "$prefix$canonicalApkUrl")
        }
        out.putIfAbsent("GitHub 直连", canonicalApkUrl)
        return out.entries.map { it.key to it.value }
    }

    private fun isValidCachedApk(file: File): Boolean {
        if (!file.isFile || file.length() < 500_000L) return false
        return runCatching {
            file.inputStream().use { ins ->
                val b0 = ins.read()
                val b1 = ins.read()
                b0 == 0x50 && b1 == 0x4B
            }
        }.getOrDefault(false)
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
        private const val JSDELIVR_LATEST_URL = "https://cdn.jsdelivr.net/gh/Poixtig/Trama@main/latest.json"
        private const val FASTLY_JSDELIVR_LATEST_URL = "https://fastly.jsdelivr.net/gh/Poixtig/Trama@main/latest.json"
        private const val RELEASES_API_URL = "https://api.github.com/repos/Poixtig/Trama/releases?per_page=3"

        private val CHINA_PROXY_PREFIXES = listOf(
            "gh-proxy.org" to "https://gh-proxy.org/",
            "hk.gh-proxy.org" to "https://hk.gh-proxy.org/",
            "cdn.gh-proxy.org" to "https://cdn.gh-proxy.org/",
            "edgeone.gh-proxy.org" to "https://edgeone.gh-proxy.org/",
            "gh-proxy.com" to "https://gh-proxy.com/",
            "gh-proxy.net" to "https://gh-proxy.net/",
            "ghfast.top" to "https://ghfast.top/",
            "ghproxy.net" to "https://ghproxy.net/",
            "ghproxy.cc" to "https://ghproxy.cc/",
            "mirror.ghproxy.com" to "https://mirror.ghproxy.com/",
            "gh.llkk.cc" to "https://gh.llkk.cc/",
            "gh.ddlc.top" to "https://gh.ddlc.top/",
            "github.moeyy.xyz" to "https://github.moeyy.xyz/"
        )
    }
}
