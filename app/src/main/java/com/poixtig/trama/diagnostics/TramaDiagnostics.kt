package com.poixtig.trama.diagnostics

import android.content.Context
import android.os.Build
import com.poixtig.trama.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

enum class LogLevel(val badge: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
    CRASH("CRASH")
}

data class DiagnosticEntry(
    val timestamp: String,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val detail: String = "",
    val threadName: String = ""
) {
    fun formatLine(): String = buildString {
        append("[").append(timestamp).append("] ")
        append("[").append(level.badge).append("] ")
        append("[").append(tag).append("]")
        if (threadName.isNotBlank()) {
            append(" [").append(threadName).append("]")
        }
        append(" ").append(message)
        if (detail.isNotBlank()) {
            append("\n").append(detail)
        }
    }
}

/**
 * Unified Runtime Logger + Uncaught Crash Reporter (合二为一).
 * Decoupled singleton initialized once in TramaApplication; writes to a bounded 1 MB file,
 * exposes a reactive StateFlow for in-app TV viewing, and builds a structured diagnostic bundle
 * (device/heap summary + pinned crash reports + full runtime logs) for LAN QR export.
 */
object TramaDiagnostics {
    private const val MAX_MEMORY_ENTRIES = 800
    private const val MAX_LOG_BYTES = 1024 * 1024L

    private val lock = Any()
    private val buffer = CopyOnWriteArrayList<DiagnosticEntry>()
    private val _entries = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticEntry>> = _entries.asStateFlow()

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var logDir: File? = null

    @Volatile
    private var initialized = false

    private val coreInitMs = AtomicLong(0L)
    private val apiTotal = AtomicLong(0L)
    private val apiFailures = AtomicLong(0L)
    private val apiTimeouts = AtomicLong(0L)
    private val http403Count = AtomicLong(0L)
    private val http429Count = AtomicLong(0L)
    private val decodeFallbackCount = AtomicLong(0L)

    fun recordCoreInit(durationMs: Long) { coreInitMs.set(durationMs.coerceAtLeast(0L)) }
    fun recordApiResult(ok: Boolean, timeout: Boolean = false, errorText: String = "") {
        apiTotal.incrementAndGet()
        if (!ok) {
            apiFailures.incrementAndGet()
            if (timeout) apiTimeouts.incrementAndGet()
            if (errorText.contains("403")) http403Count.incrementAndGet()
            if (errorText.contains("429")) http429Count.incrementAndGet()
        }
    }
    fun recordDecodeFallback() { decodeFallbackCount.incrementAndGet() }

    fun install(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val dir = File(context.applicationContext.filesDir, "logs")
            if (!dir.exists()) dir.mkdirs()
            logDir = dir
            val file = File(dir, "trama_diagnostics.log")
            logFile = file

            rotateLogsIfVersionChanged(dir, file)
            loadPreviousEntries(file)
            installCrashHandler()
            initialized = true
        }
        val rt = Runtime.getRuntime()
        val maxMb = rt.maxMemory() / (1024 * 1024)
        info(
            tag = "APP",
            message = "Trama v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) 启动 · " +
                "${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) / " +
                "ABI=${Build.SUPPORTED_ABIS.joinToString(",")} / HeapMax=${maxMb}MB"
        )
    }

    fun info(tag: String, message: String) = record(LogLevel.INFO, tag, message)

    fun warn(tag: String, message: String) = record(LogLevel.WARN, tag, message)

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        val trace = throwable?.let { stackTraceOf(it) }.orEmpty()
        record(LogLevel.ERROR, tag, message, trace)
    }

    fun recordCrash(threadName: String, throwable: Throwable) {
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)
        val header = "未捕获崩溃 (线程=$threadName · 堆内存=${usedMb}MB/${maxMb}MB · ${Build.MODEL} API ${Build.VERSION.SDK_INT})"
        record(LogLevel.CRASH, "CRASH", header, stackTraceOf(throwable), threadName)
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
            runCatching { logFile?.writeText("") }
        }
        info("DIAG", "日志与崩溃记录已清空")
    }

    fun exportText(): String = exportDiagnosticBundle()

    fun exportDiagnosticBundle(): String {
        val snapshot = synchronized(lock) { buffer.toList() }
        val crashes = snapshot.filter { it.level == LogLevel.CRASH }
        val errors = snapshot.count { it.level == LogLevel.ERROR }
        val warns = snapshot.count { it.level == LogLevel.WARN }
        val infos = snapshot.count { it.level == LogLevel.INFO }
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)
        val exportedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        return buildString {
            appendLine("============================================================")
            appendLine("Trama Android TV 完整诊断包（运行日志 + 崩溃报告）")
            appendLine("============================================================")
            appendLine("导出时间: $exportedAt")
            appendLine("应用版本: v${BuildConfig.VERSION_NAME} (versionCode=${BuildConfig.VERSION_CODE})")
            appendLine("设备型号: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("系统版本: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("支持 ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("Dalvik 堆: ${usedMb} MB / ${maxMb} MB")
            appendLine("日志文件: ${logFilePath()}")
            val totalReq = apiTotal.get()
            val failReq = apiFailures.get()
            val errRate = if (totalReq > 0L) String.format(Locale.US, "%.1f%%", failReq * 100.0 / totalReq) else "0.0%"
            appendLine("记录统计: 总计 ${snapshot.size} 条 | CRASH=${crashes.size} | ERROR=$errors | WARN=$warns | INFO=$infos")
            appendLine("关键指标: 核心初始化=${coreInitMs.get()}ms | 接口=${totalReq}次 (失败=$failReq / 错误率=$errRate / 超时=${apiTimeouts.get()}) | 403=${http403Count.get()} | 429=${http429Count.get()} | 解码回退=${decodeFallbackCount.get()}")
            appendLine()

            appendLine("-------------------- [1. 崩溃报告 (${crashes.size})] --------------------")
            if (crashes.isEmpty()) {
                appendLine("（无崩溃记录）")
            } else {
                crashes.forEachIndexed { idx, entry ->
                    appendLine("#${idx + 1} ${entry.formatLine()}")
                    appendLine()
                }
            }
            appendLine()
            val archivedCrashes = readArchivedCrashSummaries()
            if (archivedCrashes.isNotEmpty()) {
                appendLine("-------------------- [历史版本崩溃摘要 (${archivedCrashes.size})] --------------------")
                archivedCrashes.forEach { appendLine(it) }
                appendLine()
            }

            appendLine("-------------------- [2. 完整运行日志 (${snapshot.size} 条，按时间倒序)] --------------------")
            if (snapshot.isEmpty()) {
                appendLine("（暂无运行日志）")
            } else {
                snapshot.forEach { entry ->
                    appendLine(entry.formatLine())
                    appendLine("---")
                }
            }
        }
    }

    fun logFilePath(): String = logFile?.absolutePath.orEmpty()

    private fun record(
        level: LogLevel,
        tag: String,
        message: String,
        detail: String = "",
        threadName: String = Thread.currentThread().name
    ) {
        val entry = DiagnosticEntry(
            timestamp = nowString(),
            level = level,
            tag = tag,
            message = message,
            detail = detail.trim(),
            threadName = threadName.take(28)
        )
        synchronized(lock) {
            buffer.add(0, entry)
            while (buffer.size > MAX_MEMORY_ENTRIES) {
                buffer.removeAt(buffer.lastIndex)
            }
            _entries.value = buffer.toList()
            appendToDisk(entry)
        }
    }


    private fun rotateLogsIfVersionChanged(dir: File, currentLog: File) {
        runCatching {
            val metaFile = File(dir, "version.meta")
            val saved = if (metaFile.exists()) metaFile.readText().trim() else ""
            val parts = saved.split("|", limit = 2)
            var oldCode = parts.getOrNull(0)?.toIntOrNull()
            var oldName = parts.getOrNull(1).orEmpty()

            if (oldCode == null && currentLog.exists() && currentLog.length() > 0L) {
                val head = currentLog.bufferedReader().use { it.readLine().orEmpty() }
                val m = Regex("Trama v([^\\s]+) \\((\\d+)\\)").find(head)
                if (m != null) {
                    oldName = m.groupValues[1]
                    oldCode = m.groupValues[2].toIntOrNull()
                }
            }

            if (oldCode != null && oldCode != BuildConfig.VERSION_CODE && currentLog.exists() && currentLog.length() > 0L) {
                val safeVer = oldName.ifBlank { "unknown" }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val archive = File(dir, "archive_v${safeVer}_c${oldCode}.log")
                currentLog.copyTo(archive, overwrite = true)
                currentLog.writeText("")
                pruneOldArchives(dir, keepCount = 3)
            }
            metaFile.writeText("${BuildConfig.VERSION_CODE}|${BuildConfig.VERSION_NAME}")
        }
    }

    private fun pruneOldArchives(dir: File, keepCount: Int) {
        val archives = dir.listFiles { f -> f.isFile && f.name.startsWith("archive_") && f.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        archives.drop(keepCount).forEach { runCatching { it.delete() } }
    }

    private fun readArchivedCrashSummaries(): List<String> {
        val dir = logDir ?: return emptyList()
        val archives = dir.listFiles { f -> f.isFile && f.name.startsWith("archive_") && f.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?: return emptyList()
        val out = mutableListOf<String>()
        for (arch in archives) {
            runCatching {
                val blocks = arch.readText().split("\n---\n")
                for (block in blocks) {
                    if (block.contains("[CRASH]")) {
                        out.add("[${arch.name}] " + block.trim().lines().take(6).joinToString(" | "))
                    }
                }
            }
        }
        return out
    }

    private fun appendToDisk(entry: DiagnosticEntry) {
        val file = logFile ?: return
        runCatching {
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                val tail = file.readText().takeLast((MAX_LOG_BYTES / 2).toInt())
                file.writeText(tail)
            }
            file.appendText(entry.formatLine() + "\n---\n")
        }
    }

    private fun loadPreviousEntries(file: File) {
        if (!file.exists()) return
        runCatching {
            val blocks = file.readText()
                .split("\n---\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .takeLast(MAX_MEMORY_ENTRIES)
                .asReversed()

            val regexWithThread = Regex("""^\[([^\]]+)]\s+\[([^\]]+)]\s+\[([^\]]+)]\s+\[([^\]]+)]\s+(.*)$""")
            val regexLegacy = Regex("""^\[([^\]]+)]\s+\[([^\]]+)]\s+\[([^\]]+)]\s+(.*)$""")

            blocks.forEach { block ->
                val lines = block.lines()
                val head = lines.firstOrNull().orEmpty()
                val matchThread = regexWithThread.find(head)
                if (matchThread != null) {
                    val level = LogLevel.entries.firstOrNull { it.badge == matchThread.groupValues[2] } ?: LogLevel.INFO
                    buffer.add(
                        DiagnosticEntry(
                            timestamp = matchThread.groupValues[1],
                            level = level,
                            tag = matchThread.groupValues[3],
                            threadName = matchThread.groupValues[4],
                            message = matchThread.groupValues[5],
                            detail = lines.drop(1).joinToString("\n")
                        )
                    )
                } else {
                    val match = regexLegacy.find(head)
                    if (match != null) {
                        val level = LogLevel.entries.firstOrNull { it.badge == match.groupValues[2] } ?: LogLevel.INFO
                        buffer.add(
                            DiagnosticEntry(
                                timestamp = match.groupValues[1],
                                level = level,
                                tag = match.groupValues[3],
                                message = match.groupValues[4],
                                detail = lines.drop(1).joinToString("\n")
                            )
                        )
                    }
                }
            }
            _entries.value = buffer.toList()
        }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { recordCrash(thread.name, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun nowString(): String =
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

    private fun stackTraceOf(t: Throwable): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }
}
