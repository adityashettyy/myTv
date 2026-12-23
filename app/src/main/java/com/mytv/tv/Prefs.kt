package com.mytv.tv

import android.content.Context
import com.mytv.tv.adblock.Domains
import java.security.SecureRandom

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("mytv", Context.MODE_PRIVATE)

    // Since 0.3.0 most options are gone from Settings and fixed at what they defaulted to.
    // Values an older version stored ("adblock" off, paused sites, a page size, a home page,
    // extra lists…) are ignored, so a TV can't be stuck with a setting nobody can reach.

    /** Ad blocking is always on, on every site. */
    val adblock: Boolean
        get() = true

    val autoFullscreen: Boolean
        get() = true

    /**
     * Steering players to 1080p (YouTube's quality, other players' starting level and cap).
     * Off since 0.2.6 and no longer in Settings: sites pick their own quality, up to 4K on
     * YouTube. A value stored by an older version is ignored.
     */
    val preferHd: Boolean
        get() = false

    val avoidAv1: Boolean
        get() = true

    val desktopMode: Boolean
        get() = true

    /** YouTube opens in its own TV interface (youtube.com/tv). */
    val youtubeTv: Boolean
        get() = true

    /** TV-style remote: a highlight that jumps between tiles and buttons (hold OK swaps to the pointer per site). */
    val highlightNav: Boolean
        get() = true

    /** JioHotstar is told the TV's real Widevine level for web pages (SW_SECURE_CRYPTO). */
    val hotstarDrm: String
        get() = "basic"

    /** Page size in percent, like a laptop browser's zoom. */
    val pageZoom: Int
        get() = 150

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

    val homeUrl: String
        get() = HOME_DEFAULT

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

    /** No extra filter lists: EasyList, the uBlock Origin lists and myTv's own rules only. */
    val extraLists: List<String>
        get() = emptyList()

    /** Blocking can't be paused on a site any more. */
    @Suppress("UNUSED_PARAMETER")
    fun isPaused(host: String): Boolean = false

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
