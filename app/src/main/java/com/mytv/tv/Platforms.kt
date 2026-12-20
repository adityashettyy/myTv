package com.mytv.tv

import com.mytv.tv.adblock.Domains

/** The streaming sites the app switches between. Netflix is left out on purpose: use its own app. */
object Platforms {

    class Platform(
        val id: String,
        val name: String,
        val startUrl: String,
        val color: Int,
        val domains: List<String>,
    )

    val all = listOf(
        Platform("yt", "YouTube", "https://www.youtube.com/", 0xFFE62117.toInt(), listOf("youtube.com")),
        Platform("hs", "JioHotstar", "https://www.hotstar.com/", 0xFF1F80E0.toInt(), listOf("hotstar.com", "jiohotstar.com")),
        Platform("pv", "Prime Video", "https://www.primevideo.com/", 0xFF00A8E1.toInt(), listOf("primevideo.com")),
        Platform("sl", "SonyLIV", "https://www.sonyliv.com/", 0xFF3A3A3A.toInt(), listOf("sonyliv.com")),
        Platform("z5", "ZEE5", "https://www.zee5.com/", 0xFF8230C6.toInt(), listOf("zee5.com")),
        Platform("sn", "Sun NXT", "https://www.sunnxt.com/", 0xFFE8601C.toInt(), listOf("sunnxt.com")),
        Platform("ah", "aha", "https://www.aha.video/", 0xFFFF6D00.toInt(), listOf("aha.video")),
        Platform("hc", "hoichoi", "https://www.hoichoi.tv/", 0xFFD71F27.toInt(), listOf("hoichoi.tv")),
        Platform("fc", "FanCode", "https://www.fancode.com/", 0xFFC98A00.toInt(), listOf("fancode.com")),
        Platform("lg", "Lionsgate Play", "https://www.lionsgateplay.com/", 0xFF5B3FA8.toInt(), listOf("lionsgateplay.com")),
        Platform("sm", "ShemarooMe", "https://www.shemaroome.com/", 0xFFB8860B.toInt(), listOf("shemaroome.com")),
    )

    fun forUrl(url: String?): Platform? {
        val h = Domains.hostOf(url ?: return null).lowercase()
        if (h.isEmpty()) return null
        return all.firstOrNull { p -> p.domains.any { h == it || h.endsWith(".$it") } }
    }

    /** Most used first; ties keep the default order above. */
    fun byUsage(prefs: Prefs): List<Platform> {
        val usage = prefs.usage()
        return all.withIndex()
            .sortedWith(compareByDescending<IndexedValue<Platform>> { usage[it.value.id] ?: 0 }.thenBy { it.index })
            .map { it.value }
    }

    /** Pages not worth reopening later (sign-in, sign-up, payment). */
    fun isResumable(url: String): Boolean {
        val u = url.lowercase()
        return listOf("signin", "sign-in", "login", "logout", "signup", "register", "/ap/", "auth", "otp", "checkout", "payment", "subscribe")
            .none { u.contains(it) }
    }
}
