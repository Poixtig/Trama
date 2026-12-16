package com.poixtig.trama.diagnostics

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.poixtig.trama.BuildConfig
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight on-demand LAN HTTP server for:
 * 1. One-tap QR-code export of the unified Trama diagnostic bundle (/ and /download)
 * 2. Phone-to-TV remote search input (/search and /api/search?q=...)
 * Enforces LAN-only peer checks and ephemeral port lifecycle.
 */
class TramaLanLogServer {
    private val running = AtomicBoolean(false)
    private val lastActivityMs = AtomicLong(0L)
    private val concurrencyPermits = Semaphore(MAX_CONCURRENT_CLIENTS)
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var acceptThread: Thread? = null
    @Volatile
    private var workerPool: ExecutorService? = null
    @Volatile
    private var sessionToken: String = ""
    @Volatile
    private var searchCallback: ((String) -> Unit)? = null

    fun start(path: String = "/", onSearchKeyword: ((String) -> Unit)? = null): String? {
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        if (onSearchKeyword != null) {
            searchCallback = onSearchKeyword
        }
        lastActivityMs.set(System.currentTimeMillis())
        if (running.get()) {
            val port = serverSocket?.localPort ?: return null
            val ip = resolveLanIpv4() ?: return null
            return "http://$ip:$port$cleanPath?t=$sessionToken"
        }

        val ip = resolveLanIpv4() ?: run {
            TramaDiagnostics.warn("DIAG", "无法获取局域网 IPv4 地址，请检查电视 Wi-Fi 或网线连接")
            return null
        }

        return runCatching {
            val token = generateSessionToken()
            sessionToken = token
            val sock = ServerSocket(0).apply { soTimeout = 15_000 }
            serverSocket = sock
            val pool = Executors.newFixedThreadPool(WORKER_THREADS) { r ->
                Thread(r, "trama-lan-worker").apply { isDaemon = true }
            }
            workerPool = pool
            running.set(true)
            lastActivityMs.set(System.currentTimeMillis())
            val url = "http://$ip:${sock.localPort}$cleanPath?t=$token"
            TramaDiagnostics.info("DIAG", "局域网服务已启动: http://$ip:${sock.localPort}$cleanPath")

            acceptThread = Thread({
                while (running.get()) {
                    if (System.currentTimeMillis() - lastActivityMs.get() > IDLE_TIMEOUT_MS) {
                        TramaDiagnostics.info("DIAG", "局域网服务空闲超过 10 分钟，已自动关闭")
                        stop()
                        break
                    }
                    val client = try {
                        sock.accept()
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        break
                    }
                    if (!concurrencyPermits.tryAcquire()) {
                        runCatching {
                            client.use { c ->
                                writeSimpleResponse(c, "503 Service Unavailable", "text/plain; charset=utf-8", "Too many concurrent requests")
                            }
                        }
                        continue
                    }
                    runCatching {
                        pool.execute {
                            try {
                                handleClient(client)
                            } finally {
                                concurrencyPermits.release()
                            }
                        }
                    }.onFailure {
                        concurrencyPermits.release()
                        runCatching { client.close() }
                    }
                }
            }, "trama-lan-accept").apply {
                isDaemon = true
                start()
            }
            url
        }.onFailure { err ->
            TramaDiagnostics.error("DIAG", "启动局域网服务失败", err)
            stop()
        }.getOrNull()
    }

    fun stop() {
        searchCallback = null
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        runCatching { workerPool?.shutdownNow() }
        serverSocket = null
        workerPool = null
        acceptThread = null
        sessionToken = ""
        TramaDiagnostics.info("DIAG", "局域网服务已关闭")
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            runCatching {
                if (!isAllowedLanPeer(client.inetAddress)) {
                    writeSimpleResponse(client, "403 Forbidden", "text/plain; charset=utf-8", "LAN access only")
                    return
                }
                client.soTimeout = 5_000
                val requestLine = readBoundedRequestLine(BufferedInputStream(client.getInputStream()))
                val rawTarget = requestLine.split(" ").getOrNull(1).orEmpty()
                val path = rawTarget.substringBefore("?")
                val queryPart = rawTarget.substringAfter("?", "")
                val reqToken = parseQueryParam(queryPart, "t")
                if (sessionToken.isBlank() || reqToken != sessionToken) {
                    writeSimpleResponse(client, "403 Forbidden", "text/plain; charset=utf-8", "Invalid or expired session token")
                    return
                }
                lastActivityMs.set(System.currentTimeMillis())

                when (path) {
                    "/download" -> {
                        val bundle = TramaDiagnostics.exportDiagnosticBundle()
                        val payload = bundle.toByteArray(StandardCharsets.UTF_8)
                        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        val filename = "trama_diag_v${BuildConfig.VERSION_NAME}_$stamp.txt"
                        val headers = buildString {
                            append("HTTP/1.1 200 OK\r\n")
                            append("Content-Type: text/plain; charset=utf-8\r\n")
                            append("Content-Disposition: attachment; filename=\"$filename\"\r\n")
                            append("Content-Length: ${payload.size}\r\n")
                            append("Cache-Control: no-store\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        val out = client.getOutputStream()
                        out.write(headers.toByteArray(StandardCharsets.US_ASCII))
                        out.write(payload)
                        out.flush()
                    }

                    "/search" -> {
                        writeSimpleResponse(client, "200 OK", "text/html; charset=utf-8", buildSearchHtml(sessionToken))
                    }

                    "/api/search" -> {
                        val kw = parseQueryParam(queryPart, "q").trim().take(40)
                        if (kw.isNotBlank()) {
                            TramaDiagnostics.info("SEARCH", "收到手机扫码搜剧关键词: $kw")
                            searchCallback?.invoke(kw)
                            writeSimpleResponse(client, "200 OK", "application/json; charset=utf-8", """{"ok":true}""")
                        } else {
                            writeSimpleResponse(client, "400 Bad Request", "application/json; charset=utf-8", """{"ok":false}""")
                        }
                    }

                    else -> {
                        val bundle = TramaDiagnostics.exportDiagnosticBundle()
                        writeSimpleResponse(client, "200 OK", "text/html; charset=utf-8", buildViewerHtml(bundle, sessionToken))
                    }
                }
            }
        }
    }

    private fun writeSimpleResponse(client: Socket, status: String, contentType: String, body: String) {
        val payload = body.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${payload.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = client.getOutputStream()
        out.write(headers.toByteArray(StandardCharsets.US_ASCII))
        out.write(payload)
        out.flush()
    }

    private fun parseQueryParam(query: String, key: String): String {
        if (query.isBlank()) return ""
        return query.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
            }
            .firstOrNull { it.first == key }
            ?.second
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            .orEmpty()
    }

    private fun readBoundedRequestLine(input: BufferedInputStream): String {
        val out = ByteArrayOutputStream(256)
        var count = 0
        while (count < 1024) {
            val b = input.read()
            if (b == -1 || b == '\n'.code) break
            if (b != '\r'.code) {
                out.write(b)
                count++
            }
        }
        return out.toString(StandardCharsets.US_ASCII.name())
    }

    private fun buildSearchHtml(token: String): String = """
        <!doctype html>
        <html lang="zh-CN">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1" />
          <title>Trama 手机扫码搜剧</title>
          <style>
            * { box-sizing: border-box; }
            body { margin:0; padding:24px 18px; background:#09090b; color:#f5f5f7; font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; }
            .card { max-width:480px; margin:0 auto; background:#141418; border:1px solid #2b2b36; border-radius:20px; padding:22px; }
            h1 { margin:0 0 6px; font-size:20px; font-weight:600; }
            .sub { margin:0 0 18px; color:#9e9ea8; font-size:13px; }
            input { width:100%; padding:14px 16px; border-radius:14px; border:1px solid #353542; background:#0d0d11; color:#fff; font-size:16px; outline:none; }
            input:focus { border-color:#f5f5f7; }
            button { width:100%; margin-top:12px; padding:14px; border-radius:14px; border:none; background:#f5f5f7; color:#09090b; font-size:16px; font-weight:600; cursor:pointer; }
            .msg { margin-top:14px; font-size:13px; color:#c2c2cc; min-height:20px; }
          </style>
        </head>
        <body>
          <div class="card">
            <h1>Trama 扫码搜剧</h1>
            <p class="sub">输入剧名、演员或关键词，电视将立即同步搜索</p>
            <form id="f">
              <input id="q" type="search" placeholder="例如：闪婚、战神、重生..." autocomplete="off" autofocus />
              <button type="submit">推送到电视搜索</button>
            </form>
            <div id="m" class="msg"></div>
          </div>
          <script>
            var f = document.getElementById('f');
            var q = document.getElementById('q');
            var m = document.getElementById('m');
            f.addEventListener('submit', function(e) {
              e.preventDefault();
              var v = (q.value || '').trim();
              if (!v) { m.textContent = '请输入关键词'; return; }
              m.textContent = '正在推送到电视...';
              fetch('/api/search?t=$token&q=' + encodeURIComponent(v))
                .then(function(r) { return r.json(); })
                .then(function(d) {
                  if (d && d.ok) { m.textContent = '已发送「' + v + '」，请查看电视屏幕'; }
                  else { m.textContent = '推送失败，请重试'; }
                })
                .catch(function() { m.textContent = '连接电视失败，请确认同一局域网'; });
            });
          </script>
        </body>
        </html>
    """.trimIndent()

    private fun buildViewerHtml(bundle: String, token: String): String {
        val entries = TramaDiagnostics.entries.value
        val crashCount = entries.count { it.level == LogLevel.CRASH }
        val warnErrCount = entries.count { it.level != LogLevel.INFO }
        val escaped = bundle
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
        return """
            <!doctype html>
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>Trama v${BuildConfig.VERSION_NAME} 诊断日志导出</title>
              <style>
                body { margin:0; padding:20px; background:#0b0b0f; color:#f2f2f7; font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; }
                .card { max-width:860px; margin:0 auto; background:#16161d; border:1px solid #2b2b36; border-radius:16px; padding:20px; }
                h1 { margin:0 0 8px; font-size:20px; }
                .meta { color:#a0a0b0; font-size:13px; margin-bottom:16px; }
                .actions { display:flex; gap:10px; flex-wrap:wrap; margin-bottom:16px; }
                .btn { display:inline-block; padding:12px 18px; border-radius:12px; background:#ffffff; color:#09090b; font-weight:600; text-decoration:none; font-size:15px; }
                .btn-secondary { background:#272733; color:#f2f2f7; }
                pre { white-space:pre-wrap; word-break:break-word; background:#0e0e13; border:1px solid #24242f; border-radius:12px; padding:14px; font-size:12px; line-height:1.5; max-height:65vh; overflow:auto; color:#d4d4e0; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>Trama v${BuildConfig.VERSION_NAME} 运行日志与崩溃报告</h1>
                <div class="meta">共 ${entries.size} 条记录 · 告警/错误 $warnErrCount 条 · 崩溃报告 $crashCount 条</div>
                <div class="actions">
                  <a class="btn" href="/download?t=$token">下载完整诊断包 (.txt)</a>
                  <a class="btn btn-secondary" href="/?t=$token">刷新最新日志</a>
                </div>
                <pre>$escaped</pre>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    companion object {
        private const val WORKER_THREADS = 4
        private const val MAX_CONCURRENT_CLIENTS = 8
        private const val IDLE_TIMEOUT_MS = 10 * 60 * 1000L
        private const val TOKEN_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
        private val secureRandom = SecureRandom()

        private fun generateSessionToken(): String = buildString(6) {
            repeat(6) { append(TOKEN_CHARS[secureRandom.nextInt(TOKEN_CHARS.length)]) }
        }

        fun isAllowedLanPeer(address: InetAddress?): Boolean {
            if (address == null) return false
            return address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress
        }

        fun resolveLanIpv4(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                var fallback: String? = null
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val host = addr.hostAddress.orEmpty()
                            if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                                return host
                            }
                            if (fallback == null && host.isNotBlank()) fallback = host
                        }
                    }
                }
                fallback
            }.getOrNull()
        }

        fun generateQrBitmap(content: String, sizePx: Int = 340): Bitmap? {
            if (content.isBlank()) return null
            return runCatching {
                val hints = mapOf(
                    EncodeHintType.CHARACTER_SET to "UTF-8",
                    EncodeHintType.MARGIN to 1
                )
                val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
                val pixels = IntArray(sizePx * sizePx)
                for (y in 0 until sizePx) {
                    val rowOffset = y * sizePx
                    for (x in 0 until sizePx) {
                        pixels[rowOffset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                    }
                }
                Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565).apply {
                    setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
                }
            }.getOrNull()
        }
    }
}
