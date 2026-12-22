package com.mytv.tv

import com.mytv.tv.adblock.Domains

/**
 * YouTube's own TV interface (youtube.com/tv): the same big-tile, remote-driven app smart TVs
 * run. YouTube only serves it to TV browsers, so myTv presents itself as one while it's open.
 */
object YouTubeTv {
    const val URL = "https://www.youtube.com/tv"

    private fun isYouTubeHost(host: String) = host == "youtube.com" || host == "www.youtube.com" || host == "m.youtube.com"

    private fun pathOf(url: String): String {
        val s = url.indexOf("://")
        if (s < 0) return ""
        val p = url.indexOf('/', s + 3)
        if (p < 0) return "/"
        val end = url.indexOfAny(charArrayOf('?', '#'), p).let { if (it < 0) url.length else it }
        return url.substring(p, end)
    }

    /** True for pages of the TV interface itself. */
    fun isTvUrl(url: String?): Boolean {
        val u = url ?: return false
        if (!isYouTubeHost(Domains.hostOf(u).lowercase())) return false
        val path = pathOf(u)
        return path == "/tv" || path.startsWith("/tv/")
    }

    /**
     * Where to go instead of [url]: YouTube's front page opens the TV interface. Video links
     * (watch, shorts, channels) stay on the desktop site, which can open them directly.
     */
    fun rewrite(url: String, enabled: Boolean): String {
        if (!enabled || !isYouTubeHost(Domains.hostOf(url).lowercase())) return url
        val path = pathOf(url)
        return if (path == "/" || path.isEmpty() || path == "/feed/subscriptions") URL else url
    }

    /** A Chromium-based smart-TV browser (LG webOS), with the WebView's real Chrome version. */
    fun userAgent(chromeMajor: Int) =
        "Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$chromeMajor.0.0.0 Safari/537.36 WebAppManager"
}
