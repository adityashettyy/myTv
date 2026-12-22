package com.mytv.tv.adblock

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.mytv.tv.Prefs
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Downloads, caches and compiles filter lists. The same lists Adblock Plus / uBlock Origin use.
 * The big lists refresh every 10 days; uBlock's small "quick fixes" list, which carries the
 * fast-moving YouTube fixes, refreshes daily.
 */
class FilterManager(private val context: Context, private val prefs: Prefs) {

    data class FilterList(val id: String, val name: String, val url: String, val intervalMs: Long = LONG_INTERVAL_MS)

    @Volatile
    var engine: FilterEngine = FilterEngine.EMPTY
        private set

    @Volatile
    var status: String = "Loading filters…"
        private set

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "filters") }
    private val main = Handler(Looper.getMainLooper())
    private val dir = File(context.filesDir, "filters")

    @Volatile
    private var lastDueCheck = 0L

    fun start() {
        worker.execute {
            dir.mkdirs()
            rebuild()
            downloadDue()
        }
    }

    /** Called when the app comes back to the screen: a TV can leave it open for days. */
    fun refreshIfDue() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDueCheck < 60L * 60 * 1000) return
        lastDueCheck = now
        worker.execute { downloadDue() }
    }

    private fun downloadDue() {
        val now = System.currentTimeMillis()
        val due = lists().filter { l ->
            val last = prefs.listUpdated(l.id)
            !File(dir, l.id + ".txt").exists() || now - last > l.intervalMs || last > now
        }
        if (due.isNotEmpty()) download(due)
    }

    fun updateNow(done: (String) -> Unit) {
        worker.execute {
            val msg = download(lists())
            main.post { done(msg) }
        }
    }

    /** Called when the user changes the extra list URLs. */
    fun reload(done: (String) -> Unit) = updateNow(done)

    fun lists(): List<FilterList> =
        DEFAULT_LISTS + prefs.extraLists.map { FilterList("extra-" + Integer.toHexString(it.hashCode()), it, it) }

    private fun rebuild() {
        val texts = ArrayList<String>()
        texts.add(context.assets.open("filters/builtin.txt").bufferedReader().use { it.readText() })
        val lists = lists()
        var loaded = 0
        for (l in lists) {
            val f = File(dir, l.id + ".txt")
            if (f.exists()) {
                texts.add(f.readText())
                loaded++
            }
        }
        val t0 = SystemClock.elapsedRealtime()
        val e = FilterEngine.build(texts)
        engine = e
        status = "$loaded of ${lists.size} lists cached · ${e.networkRuleCount} network, " +
            "${e.cosmeticRuleCount} cosmetic, ${e.scriptletRuleCount} scriptlet rules " +
            "(compiled in ${SystemClock.elapsedRealtime() - t0} ms)"
    }

    private fun download(which: List<FilterList>): String {
        var ok = 0
        val failed = ArrayList<String>()
        for (l in which) {
            try {
                val text = fetchWithIncludes(l.url, 0)
                if (text.length < 200) throw IOException("empty list")
                File(dir, l.id + ".txt").writeText(text)
                prefs.setListUpdated(l.id, System.currentTimeMillis())
                ok++
            } catch (_: Exception) {
                failed.add(l.name)
            }
        }
        if (ok > 0) {
            prefs.lastFilterUpdate = System.currentTimeMillis()
            rebuild()
        }
        return if (failed.isEmpty()) "Filters updated ($ok lists)" else "Updated $ok lists; failed: ${failed.joinToString()}"
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) myTv/0.1")
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Expands uBO's `!#include file.txt` directives (same-origin only, like uBO). */
    private fun fetchWithIncludes(url: String, depth: Int): String {
        val text = fetch(url)
        if (depth >= 2 || !text.contains("!#include")) return text
        val base = URL(url)
        val sb = StringBuilder(text.length * 2)
        for (line in text.lineSequence()) {
            if (line.startsWith("!#include ")) {
                try {
                    val u = URL(base, line.substring(10).trim())
                    if (u.host == base.host) sb.append(fetchWithIncludes(u.toString(), depth + 1)).append('\n')
                } catch (_: Exception) {
                }
            } else {
                sb.append(line).append('\n')
            }
        }
        return sb.toString()
    }

    companion object {
        const val DAILY_MS = 24L * 60 * 60 * 1000
        const val LONG_INTERVAL_MS = 10 * DAILY_MS

        val DEFAULT_LISTS = listOf(
            FilterList("easylist", "EasyList", "https://easylist.to/easylist/easylist.txt"),
            FilterList("ubo-filters", "uBlock filters – Ads", "https://ublockorigin.github.io/uAssets/filters/filters.txt"),
            FilterList("ubo-quick-fixes", "uBlock filters – Quick fixes", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", DAILY_MS),
            FilterList("ubo-unbreak", "uBlock filters – Unbreak", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt"),
        )
    }
}
