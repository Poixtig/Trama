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
    val detail: String = ""
) {
    fun formatLine(): String = buildString {
        append("[").append(timestamp).append("] ")
        append("[").append(level.badge).append("] ")
        append("[").append(tag).append("] ")
        append(message)
        if (detail.isNotBlank()) {
            append("\n").append(detail)
        }
    }
}

/**
 * Unified Runtime Logger + Uncaught Crash Reporter (合二为一).
 * Decoupled singleton initialized once in TramaApplication; writes to a bounded 512 KB file
 * and exposes a reactive StateFlow for in-app TV diagnostics viewing.
 */
object TramaDiagnostics {
    private const val MAX_MEMORY_ENTRIES = 500
    private const val MAX_LOG_BYTES = 512 * 1024L

    private val lock = Any()
    private val buffer = CopyOnWriteArrayList<DiagnosticEntry>()
    private val _entries = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticEntry>> = _entries.asStateFlow()

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var initialized = false

    fun install(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val dir = File(context.applicationContext.filesDir, "logs")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "trama_diagnostics.log")
            logFile = file

            loadPreviousEntries(file)
            installCrashHandler()
            initialized = true
        }
        info(
            tag = "APP",
            message = "Trama v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) 启动 · ${Build.MODEL} / API ${Build.VERSION.SDK_INT} / ${Build.SUPPORTED_ABIS.joinToString(",")}"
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
        record(LogLevel.CRASH, "CRASH", header, stackTraceOf(throwable))
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
            runCatching { logFile?.writeText("") }
        }
        info("DIAG", "日志与崩溃记录已清空")
    }

    fun exportText(): String = synchronized(lock) {
        buffer.joinToString("\n\n") { it.formatLine() }
    }

    fun logFilePath(): String = logFile?.absolutePath.orEmpty()

    private fun record(level: LogLevel, tag: String, message: String, detail: String = "") {
        val entry = DiagnosticEntry(
            timestamp = nowString(),
            level = level,
            tag = tag,
            message = message,
            detail = detail.trim()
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

            blocks.forEach { block ->
                val lines = block.lines()
                val head = lines.firstOrNull().orEmpty()
                val regex = Regex("""^\[([^\]]+)]\s+\[([^\]]+)]\s+\[([^\]]+)]\s+(.*)$""")
                val match = regex.find(head)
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
