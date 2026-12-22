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

    // Kept to the four the user watches. Other sites still open through "Website or search".
    val all = listOf(
        Platform("yt", "YouTube", "https://www.youtube.com/", 0xFFE62117.toInt(), listOf("youtube.com")),
        Platform("pv", "Prime Video", "https://www.primevideo.com/", 0xFF00A8E1.toInt(), listOf("primevideo.com")),
        Platform("hs", "JioHotstar", "https://www.hotstar.com/", 0xFF1F80E0.toInt(), listOf("hotstar.com", "jiohotstar.com")),
        Platform("sl", "SonyLIV", "https://www.sonyliv.com/", 0xFF3A3A3A.toInt(), listOf("sonyliv.com")),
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
