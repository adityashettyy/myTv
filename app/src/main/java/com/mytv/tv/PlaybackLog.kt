package com.mytv.tv

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Playback log for Prime Video, JioHotstar and SonyLIV: what the page script noted about copy
 * protection (DRM level asked and given, licence request and result, key status, video errors).
 * Kept in memory only, the last [MAX] lines (no screen since 0.3.0; read over PC debugging).
 */
object PlaybackLog {
    private const val MAX = 400
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(line: String) {
        val clean = line.replace('\n', ' ').take(240)
        // The same step repeated (players ask several times): count it instead of a new line.
        val last = lines.peekLast()
        val stamp = time.format(Date())
        if (last != null && last.substring(9).let { it == clean || it.startsWith("$clean  ×") }) {
            val n = Regex("  ×(\\d+)$").find(last)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            lines.pollLast()
            lines.addLast("$stamp ${clean}  ×${n + 1}")
            return
        }
        lines.addLast("$stamp $clean")
        while (lines.size > MAX) lines.pollFirst()
    }

    @Synchronized
    fun text(): String = if (lines.isEmpty()) "" else lines.joinToString("\n")

    @Synchronized
    fun clear() = lines.clear()
}
