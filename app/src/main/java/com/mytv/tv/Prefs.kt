package com.mytv.tv

import android.content.Context
import com.mytv.tv.adblock.Domains
import java.security.SecureRandom

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("mytv", Context.MODE_PRIVATE)

    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)
    private fun putBool(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()

    var adblock: Boolean
        get() = bool("adblock", true)
        set(v) = putBool("adblock", v)

    var autoFullscreen: Boolean
        get() = bool("auto_fullscreen", true)
        set(v) = putBool("auto_fullscreen", v)

    /**
     * Steering players to 1080p (YouTube's quality, other players' starting level and cap).
     * Off since 0.2.6 and no longer in Settings: sites pick their own quality, up to 4K on
     * YouTube. A value stored by an older version is ignored.
     */
    val preferHd: Boolean
        get() = false

    var avoidAv1: Boolean
        get() = bool("avoid_av1", true)
        set(v) = putBool("avoid_av1", v)

    var desktopMode: Boolean
        get() = bool("desktop_mode", true)
        set(v) = putBool("desktop_mode", v)

    /** Open YouTube in its own TV interface (youtube.com/tv) instead of the desktop site. */
    var youtubeTv: Boolean
        get() = bool("youtube_tv", true)
        set(v) = putBool("youtube_tv", v)

    /** TV-style remote: a highlight that jumps between tiles and buttons (false = mouse pointer). */
    var highlightNav: Boolean
        get() = bool("highlight_nav", true)
        set(v) = putBool("highlight_nav", v)

    /**
     * JioHotstar: the Widevine level its player tells its servers. "basic" = the TV's real level
     * for web pages (SW_SECURE_CRYPTO); "laptop" = what a laptop's browser reports (SW_SECURE_DECODE).
     */
    var hotstarDrm: String
        get() = if (sp.getString("hotstar_drm", "basic") == "laptop") "laptop" else "basic"
        set(v) = sp.edit().putString("hotstar_drm", v).apply()

    /** Page size in percent, like a laptop browser's zoom (bigger = fewer, larger tiles on screen). */
    var pageZoom: Int
        get() = sp.getInt("page_zoom", 150)
        set(v) = sp.edit().putInt("page_zoom", v).apply()

    @Volatile
    private var pointerSites: Set<String> = HashSet(sp.getStringSet("pointer_sites", emptySet()) ?: emptySet())

    /** Sites where the user switched the remote to the mouse pointer. */
    fun usesPointer(host: String): Boolean = host.isNotEmpty() && pointerSites.contains(Domains.registrable(host))

    fun setUsesPointer(host: String, pointer: Boolean) {
        if (host.isEmpty()) return
        val next = HashSet(pointerSites)
        if (pointer) next.add(Domains.registrable(host)) else next.remove(Domains.registrable(host))
        pointerSites = next
        sp.edit().putStringSet("pointer_sites", next).apply()
    }

    var homeUrl: String
        get() = sp.getString("home", HOME_DEFAULT) ?: HOME_DEFAULT
        set(v) = sp.edit().putString("home", v).apply()

    var lastFilterUpdate: Long
        get() = sp.getLong("filters_updated", 0)
        set(v) = sp.edit().putLong("filters_updated", v).apply()

    fun listUpdated(id: String): Long = sp.getLong("list_updated_$id", 0)

    fun setListUpdated(id: String, time: Long) = sp.edit().putLong("list_updated_$id", time).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("update_checked", 0)
        set(v) = sp.edit().putLong("update_checked", v).apply()

    /** A release the user chose "Skip this version" for. */
    var skippedVersion: String
        get() = sp.getString("update_skipped", "") ?: ""
        set(v) = sp.edit().putString("update_skipped", v).apply()

    /** Newest version the last update check saw on GitHub (shown as a button in the Apps menu). */
    var latestSeenVersion: String
        get() = sp.getString("update_latest_seen", "") ?: ""
        set(v) = sp.edit().putString("update_latest_seen", v).apply()

    var totalBlocked: Long
        get() = sp.getLong("total_blocked", 0)
        set(v) = sp.edit().putLong("total_blocked", v).apply()

    var extraLists: List<String>
        get() = (sp.getString("extra_lists", "") ?: "").lines().map { it.trim() }.filter { it.startsWith("http") }
        set(v) = sp.edit().putString("extra_lists", v.joinToString("\n")).apply()

    @Volatile
    private var paused: Set<String> = HashSet(sp.getStringSet("paused_sites", emptySet()) ?: emptySet())

    fun isPaused(host: String): Boolean = host.isNotEmpty() && paused.contains(Domains.registrable(host))

    /** Returns the new paused state. */
    fun togglePaused(host: String): Boolean {
        val site = Domains.registrable(host)
        val next = HashSet(paused)
        val nowPaused = if (next.contains(site)) {
            next.remove(site)
            false
        } else {
            next.add(site)
            true
        }
        paused = next
        sp.edit().putStringSet("paused_sites", next).apply()
        return nowPaused
    }

    /** How often each platform was opened, by platform id. */
    fun usage(): Map<String, Int> {
        val raw = sp.getString("usage", "") ?: ""
        return raw.split(',').mapNotNull {
            val kv = it.split(':')
            val n = kv.getOrNull(1)?.toIntOrNull()
            if (kv.size == 2 && n != null) kv[0] to n else null
        }.toMap()
    }

    fun bumpUsage(id: String) {
        val m = usage().toMutableMap()
        m[id] = (m[id] ?: 0) + 1
        sp.edit().putString("usage", m.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()
    }

    fun lastUrl(id: String): String? = sp.getString("last_$id", null)

    fun setLastUrl(id: String, url: String) {
        if (lastUrl(id) != url) sp.edit().putString("last_$id", url).apply()
    }

    /** Random per-install name for the JS bridge, so pages can't fingerprint a fixed global. */
    val bridgeName: String by lazy {
        sp.getString("bridge", null) ?: run {
            val alphabet = "abcdefghijklmnopqrstuvwxyz"
            val rnd = SecureRandom()
            val name = "_" + (1..10).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
            sp.edit().putString("bridge", name).apply()
            name
        }
    }

    companion object {
        const val HOME_DEFAULT = "file:///android_asset/home.html"
    }
}
