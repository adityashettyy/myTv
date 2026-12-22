package com.mytv.tv

import android.webkit.JavascriptInterface
import com.mytv.tv.adblock.Domains
import com.mytv.tv.adblock.FilterManager
import com.mytv.tv.adblock.PageFlag
import org.json.JSONArray
import org.json.JSONObject

/**
 * Synchronous bridge used by assets/js/bootstrap.js. Every method is read-only or harmless,
 * because any frame on any page can call it.
 */
class JsBridge(
    private val activity: MainActivity,
    private val prefs: Prefs,
    private val filters: FilterManager,
) {

    @JavascriptInterface
    fun rules(url: String?): String {
        val u = url ?: ""
        val host = Domains.hostOf(u)
        val yt = host == "youtube.com" || host.endsWith(".youtube.com")
        val ytTv = yt && YouTubeTv.isTvUrl(u)
        val o = JSONObject()
        o.put("desktop", prefs.desktopMode && !ytTv)
        o.put("ytTv", ytTv)
        o.put("major", activity.chromeMajor)
        o.put("uaData", !activity.uaMetadataNative)
        // YouTube's TV interface is already full screen and drives itself with the remote keys.
        o.put("fs", prefs.autoFullscreen && !ytTv)
        o.put("hd", prefs.preferHd)
        o.put("noAv1", prefs.avoidAv1)
        o.put("nav", when {
            ytTv -> "keys"
            !prefs.highlightNav || prefs.usesPointer(host) -> "pointer"
            else -> "focus"
        })
        // Page size: lay desktop pages out narrower, like a laptop browser's zoom (150% -> 1280 px).
        o.put("vw", 1920 * 100 / prefs.pageZoom.coerceIn(100, 200))

        val top = activity.pageHost
        // Widevine level retry (page script): Prime Video, JioHotstar and SonyLIV only, never YouTube.
        o.put("drmFix", !yt && (isDrmSite(Platforms.forUrl(u)) || isDrmSite(Platforms.forUrl("https://$top/"))))
        // JioHotstar: the Widevine level its player reports ("basic" = the TV's real level).
        if (!yt && (Platforms.forUrl(u)?.id == "hs" || Platforms.forUrl("https://$top/")?.id == "hs")) {
            o.put("hsDrm", prefs.hotstarDrm)
        }
        val blocking = prefs.adblock && host.isNotEmpty() && !prefs.isPaused(host) && !prefs.isPaused(top)
        o.put("yt", yt)
        o.put("ytAds", blocking && yt)

        if (blocking) {
            val engine = filters.engine
            val flags = engine.pageFlags(u)
            if (flags and PageFlag.ALLOW_ALL == 0) {
                val c = engine.cosmetics(host, flags)
                o.put("css", c.css)
                // YouTube's ads are handled by specific rules; skip the costly generic scan there.
                o.put("generic", c.genericAllowed && !yt)
                val arr = JSONArray()
                for (s in c.scriptlets) {
                    val a = JSONArray()
                    a.put(s.name)
                    for (arg in s.args) a.put(arg)
                    arr.put(a)
                }
                o.put("scriptlets", arr)
            }
        }
        return o.toString()
    }

    private fun isDrmSite(p: Platforms.Platform?) = p != null && p.id in DRM_SITES

    @JavascriptInterface
    fun generic(url: String?, keysJson: String?): String {
        if (!prefs.adblock) return ""
        val host = Domains.hostOf(url)
        val keys = try {
            val arr = JSONArray(keysJson ?: "[]")
            List(arr.length()) { arr.optString(it) }
        } catch (_: Exception) {
            return ""
        }
        return filters.engine.genericCss(host, keys)
    }

    @JavascriptInterface
    fun media(event: String?) {
        val e = event ?: return
        activity.runOnUiThread { activity.onMediaEvent(e) }
    }

    /** One line of the playback log (Prime, JioHotstar, SonyLIV: copy-protection steps). */
    @JavascriptInterface
    fun plog(line: String?) {
        PlaybackLog.add(line ?: return)
    }

    /** A web text field was tapped: open the app's own text box for it. */
    @JavascriptInterface
    fun edit(json: String?) {
        val j = json ?: return
        if (j.length > 20_000) return
        activity.runOnUiThread { activity.onEditRequest(j) }
    }

    companion object {
        /** Sites that get the Widevine level retry: Prime Video, JioHotstar, SonyLIV. */
        val DRM_SITES = setOf("pv", "hs", "sl")
    }
}
