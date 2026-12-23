package com.mytv.tv.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FilterEngineTest {

    private val builtin = File("src/main/assets/filters/builtin.txt").readText()

    private fun realLists(): List<String> {
        val dir = System.getenv("CV_LISTS")?.let { File(it) } ?: return emptyList()
        return dir.listFiles { f -> f.name.endsWith(".txt") }?.map { it.readText() } ?: emptyList()
    }

    @Test
    fun builtinNetworkRules() {
        val e = FilterEngine.build(listOf(builtin))
        assertNotNull(e.matchRequest("https://googleads.g.doubleclick.net/pagead/id", "www.youtube.com", ResType.XHR))
        assertNotNull(e.matchRequest("https://www.youtube.com/api/stats/ads?ver=2&ns=1", "www.youtube.com", ResType.UNKNOWN))
        assertNotNull(e.matchRequest("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "example.com", ResType.SCRIPT))
        assertNull(e.matchRequest("https://i.ytimg.com/vi/abc/hqdefault.jpg", "www.youtube.com", ResType.IMAGE))
        assertNull(e.matchRequest("https://www.youtube.com/youtubei/v1/player?key=x", "www.youtube.com", ResType.UNKNOWN))
        assertNull(e.matchRequest("https://rr3---sn-a5mekn6s.googlevideo.com/videoplayback?expire=1&itag=137", "www.youtube.com", ResType.MEDIA))
        // JioHotstar's pre-roll ads are blocked; its shows and pictures are not.
        assertNotNull(e.matchRequest("https://hesads.akamaized.net/ns/1796049547490/c806aa272a94a0ff20cf0a8c858d82a5/master.m3u8", "www.hotstar.com", ResType.MEDIA))
        assertNotNull(e.matchRequest("https://shifu.hotstarext.com/SOURCE/VOD/cd-2026-12-01/logo.jpg", "www.hotstar.com", ResType.IMAGE))
        assertNull(e.matchRequest("https://hses5-vod-jiol.cdn.hotstar.com/videos/hotstarint/1/2/v3/3/master-tv-1.mpd", "www.hotstar.com", ResType.MEDIA))
        assertNull(e.matchRequest("https://img10.hotstar.com/image/upload/f_auto/sources/r1/cms/prod/1.jpg", "www.hotstar.com", ResType.IMAGE))
    }

    @Test
    fun builtinYoutubeCosmeticsAndScriptlets() {
        val e = FilterEngine.build(listOf(builtin))
        val c = e.cosmetics("www.youtube.com", 0)
        assertTrue(c.css.contains("ytd-ad-slot-renderer{display:none!important}"))
        assertTrue(c.scriptlets.any { it.name == "json-prune" })
        assertTrue(c.scriptlets.any { it.name == "set-constant" && it.args[0] == "ytInitialPlayerResponse.adPlacements" })
        val fetch = c.scriptlets.first { it.name == "json-prune-fetch-response" }
        assertEquals("propsToMatch", fetch.args[2])
        assertEquals("/\\/youtubei\\/v1\\/(player|get_watch)/", fetch.args[3])
        // Not applied to unrelated sites.
        assertTrue(e.cosmetics("www.example.com", 0).scriptlets.isEmpty())
    }

    @Test
    fun syntaxFeatures() {
        val e = FilterEngine.build(
            listOf(
                """
                ||ads.example.com^
                @@||ads.example.com/ok^
                /banner/*/img^
                ||cdn.example.net/ad.js${'$'}script,third-party
                ||track.example.org^${'$'}domain=site.com|~sub.site.com
                ||imp.example.org^${'$'}important
                @@||imp.example.org^
                !#if env_firefox
                ||firefox-only.example^
                !#endif
                !#if !env_mobile
                ||desktop-only.example^
                !#endif
                example.*##.promo
                site.com,~sub.site.com##.ad-box:style(height: 0 !important)
                ##.generic-ad
                ~site.com##.generic-ad2
                site.com#@#.generic-ad
                site.com##+js(set, foo.bar, true)
                site.com##+js(json-prune, "a b", c\, d)
                ||bad.example^
                ||bad.example^${'$'}badfilter
                """.trimIndent(),
            ),
        )
        assertNotNull(e.matchRequest("https://ads.example.com/x.js", "news.com", ResType.SCRIPT))
        assertNull(e.matchRequest("https://ads.example.com/ok/1", "news.com", ResType.SCRIPT))
        assertNotNull(e.matchRequest("https://x.com/banner/123/img?x=1", "x.com", ResType.IMAGE))
        assertNull(e.matchRequest("https://x.com/banner/123/img.png", "x.com", ResType.IMAGE)) // '.' is not a separator
        assertNotNull(e.matchRequest("https://cdn.example.net/ad.js", "news.com", ResType.SCRIPT))
        assertNull(e.matchRequest("https://cdn.example.net/ad.js", "example.net", ResType.SCRIPT)) // first party
        assertNull(e.matchRequest("https://cdn.example.net/ad.js", "news.com", ResType.IMAGE)) // wrong type
        assertNotNull(e.matchRequest("https://track.example.org/p", "www.site.com", ResType.XHR))
        assertNull(e.matchRequest("https://track.example.org/p", "sub.site.com", ResType.XHR))
        assertNull(e.matchRequest("https://track.example.org/p", "other.com", ResType.XHR))
        assertNotNull(e.matchRequest("https://imp.example.org/p", "other.com", ResType.XHR)) // important beats @@
        assertNull(e.matchRequest("https://firefox-only.example/x", "a.com", ResType.SCRIPT))
        assertNotNull(e.matchRequest("https://desktop-only.example/x", "a.com", ResType.SCRIPT))
        assertNull(e.matchRequest("https://bad.example/x", "a.com", ResType.SCRIPT)) // badfilter

        assertTrue(e.cosmetics("www.example.co.uk", 0).css.contains(".promo{"))
        assertTrue(e.cosmetics("site.com", 0).css.contains(".ad-box{height: 0 !important}"))
        assertTrue(!e.cosmetics("sub.site.com", 0).css.contains(".ad-box"))
        assertTrue(e.genericCss("news.com", listOf(".generic-ad", ".generic-ad2")).contains(".generic-ad{"))
        assertTrue(!e.genericCss("site.com", listOf(".generic-ad")).contains(".generic-ad{")) // #@# exception
        assertTrue(!e.genericCss("site.com", listOf(".generic-ad2")).contains(".generic-ad2")) // ~site.com
        val s = e.cosmetics("site.com", 0).scriptlets
        assertEquals(listOf("foo.bar", "true"), s.first { it.name == "set" }.args)
        assertEquals(listOf("a b", "c, d"), s.first { it.name == "json-prune" }.args)
    }

    @Test
    fun realFilterLists() {
        val lists = realLists()
        if (lists.isEmpty()) {
            println("CV_LISTS not set: skipping real-list test")
            return
        }
        val t0 = System.currentTimeMillis()
        val e = FilterEngine.build(listOf(builtin) + lists)
        println(
            "Built in ${System.currentTimeMillis() - t0} ms: ${e.networkRuleCount} network, " +
                "${e.cosmeticRuleCount} cosmetic, ${e.scriptletRuleCount} scriptlet rules",
        )
        assertTrue(e.networkRuleCount > 20_000)

        val shouldBlock = listOf(
            Triple("https://securepubads.g.doubleclick.net/tag/js/gpt.js", "news.example", ResType.SCRIPT),
            Triple("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "news.example", ResType.SCRIPT),
            Triple("https://c.amazon-adsystem.com/aax2/apstag.js", "news.example", ResType.SCRIPT),
            Triple("https://www.youtube.com/pagead/viewthroughconversion/123/", "www.youtube.com", ResType.UNKNOWN),
        )
        for ((url, page, type) in shouldBlock) assertNotNull("should block $url", e.matchRequest(url, page, type))

        val mustAllow = listOf(
            Triple("https://rr3---sn-a5mekn6s.googlevideo.com/videoplayback?expire=1&itag=137&mime=video%2Fmp4", "www.youtube.com", ResType.MEDIA),
            Triple("https://www.youtube.com/s/player/abc123/player_ias.vflset/en_US/base.js", "www.youtube.com", ResType.SCRIPT),
            Triple("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", "www.youtube.com", ResType.UNKNOWN),
            Triple("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", "www.youtube.com", ResType.IMAGE),
            Triple("https://www.hotstar.com/in/home", "www.hotstar.com", ResType.SUBDOC),
            Triple("https://m.media-amazon.com/images/I/81abc.jpg", "www.primevideo.com", ResType.IMAGE),
            Triple("https://www.gstatic.com/images/branding/googlelogo/2x/googlelogo_color_92x30dp.png", "www.google.com", ResType.IMAGE),
            Triple("https://ajax.googleapis.com/ajax/libs/jquery/3.7.1/jquery.min.js", "news.example", ResType.SCRIPT),
        )
        for ((url, page, type) in mustAllow) assertNull("must not block $url", e.matchRequest(url, page, type))

        for (host in listOf("www.youtube.com", "www.hotstar.com", "www.primevideo.com")) {
            val c = e.cosmetics(host, e.pageFlags("https://$host/"))
            println("$host: ${c.css.lines().count { it.isNotBlank() }} hide rules, scriptlets=" +
                c.scriptlets.map { it.name }.groupingBy { it }.eachCount())
        }

        // Matching speed: should be well under a millisecond per request.
        val urls = (shouldBlock + mustAllow).map { it.first }
        val n = 20_000
        val t1 = System.nanoTime()
        for (i in 0 until n) e.matchRequest(urls[i % urls.size], "www.youtube.com", ResType.UNKNOWN)
        println("Average match time: ${(System.nanoTime() - t1) / n / 1000.0} µs")
    }
}
