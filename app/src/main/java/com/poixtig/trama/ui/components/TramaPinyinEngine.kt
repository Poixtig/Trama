package com.poixtig.trama.ui.components

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Lightweight offline Pinyin / T9 candidate engine backed by bundled assets/pinyin_dict.txt.
 * Loaded lazily on Dispatchers.IO so cold start remains instant.
 */
object TramaPinyinEngine {
    @Volatile
    private var loaded = false

    private val exactMap = HashMap<String, List<String>>(20000)
    private val t9ExactMap = HashMap<String, MutableList<String>>(16000)
    private val sortedPinyins = ArrayList<String>(20000)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                context.assets.open("pinyin_dict.txt").use { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                        lines.forEach { line ->
                            val tab = line.indexOf('\t')
                            if (tab <= 0) return@forEach
                            val py = line.substring(0, tab)
                            val words = line.substring(tab + 1).split(',').filter { it.isNotBlank() }
                            if (words.isEmpty()) return@forEach
                            exactMap[py] = words
                            sortedPinyins.add(py)
                            val t9 = toT9Digits(py)
                            if (t9.isNotEmpty()) {
                                val bucket = t9ExactMap.getOrPut(t9) { ArrayList(6) }
                                for (w in words) {
                                    if (bucket.size >= 16) break
                                    if (w !in bucket) bucket.add(w)
                                }
                            }
                        }
                    }
                }
            }
            loaded = true
        }
    }

    private fun toT9Digits(py: String): String {
        val sb = StringBuilder(py.length)
        for (c in py) {
            val d = when (c.lowercaseChar()) {
                'a', 'b', 'c' -> '2'
                'd', 'e', 'f' -> '3'
                'g', 'h', 'i' -> '4'
                'j', 'k', 'l' -> '5'
                'm', 'n', 'o' -> '6'
                'p', 'q', 'r', 's' -> '7'
                't', 'u', 'v' -> '8'
                'w', 'x', 'y', 'z' -> '9'
                else -> return ""
            }
            sb.append(d)
        }
        return sb.toString()
    }

    fun lookupCandidates(context: Context, input: String, limit: Int = 14): List<String> {
        val tailLetters = extractTrailingLatin(input)
        if (tailLetters.isEmpty()) return emptyList()
        ensureLoaded(context)

        val clean = tailLetters.lowercase()
        val out = LinkedHashSet<String>(limit)

        // 1. Exact pinyin matches
        exactMap[clean]?.forEach { if (out.size < limit) out.add(it) }

        // 2. Prefix binary-search completions
        if (out.size < limit) {
            var idx = sortedPinyins.binarySearch(clean)
            if (idx < 0) idx = -idx - 1
            var scanned = 0
            while (idx < sortedPinyins.size && scanned < 36 && out.size < limit) {
                val py = sortedPinyins[idx]
                if (!py.startsWith(clean)) break
                if (py != clean) {
                    exactMap[py]?.take(3)?.forEach { if (out.size < limit) out.add(it) }
                }
                idx++
                scanned++
            }
        }

        // 3. Longest leading syllable fallback
        if (out.size < limit && clean.length >= 2) {
            for (len in minOf(6, clean.length - 1) downTo 1) {
                exactMap[clean.substring(0, len)]?.take(6)?.forEach {
                    if (out.size < limit) out.add(it)
                }
                if (out.size >= limit) break
            }
        }
        return out.toList()
    }

    fun applyCandidate(currentQuery: String, candidate: String): String {
        val trimmed = currentQuery.trimEnd()
        val cutIdx = trimmed.indexOfLast { it !in 'a'..'z' && it !in 'A'..'Z' }
        val prefix = if (cutIdx >= 0) trimmed.substring(0, cutIdx + 1) else ""
        return (prefix + candidate).take(32)
    }

    private fun extractTrailingLatin(text: String): String {
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return ""
        val cutIdx = trimmed.indexOfLast { it !in 'a'..'z' && it !in 'A'..'Z' }
        return if (cutIdx >= 0) trimmed.substring(cutIdx + 1) else trimmed
    }
}
