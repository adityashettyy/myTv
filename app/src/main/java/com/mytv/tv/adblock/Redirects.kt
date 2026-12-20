package com.mytv.tv.adblock

import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/** Stand-in responses for blocked requests (uBO "redirect resources"). */
object Redirects {

    private val GIF = Base64.decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7", Base64.DEFAULT)
    private val PNG = Base64.decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=",
        Base64.DEFAULT,
    )
    private const val NOOP_JS = "(function(){})();"
    private const val ADSBYGOOGLE =
        "(function(){var w=window;var a=w.adsbygoogle||[];a.loaded=true;a.push=function(){};w.adsbygoogle=a;})();"
    private const val GPT = "(function(){var n=function(){};var p=new Proxy(n,{get:function(t,k){" +
        "if(k==='then'||k===Symbol.toPrimitive)return undefined;return p;},apply:function(){return p;}});" +
        "var g=window.googletag||{};g.cmd={push:function(f){try{f();}catch(e){}return 1;}};g.apiReady=true;" +
        "g.pubadsReady=true;['pubads','defineSlot','defineOutOfPageSlot','companionAds','content','sizeMapping'," +
        "'enableServices','display','destroySlots','setAdIframeTitle','getVersion'].forEach(function(k){" +
        "g[k]=function(){return p;};});window.googletag=g;})();"

    private val HEADERS = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")

    fun response(name: String?, type: Int): WebResourceResponse = when (name) {
        "noopjs", "noop.js", "abp-resource:blank-js" -> text("application/javascript", NOOP_JS)
        "googlesyndication_adsbygoogle.js", "googlesyndication.com/adsbygoogle.js" -> text("application/javascript", ADSBYGOOGLE)
        "googletagservices_gpt.js", "googletagservices.com/gpt.js" -> text("application/javascript", GPT)
        "1x1.gif", "1x1-transparent.gif", "1x1-transparent-gif" -> bytes("image/gif", GIF)
        "2x2.png", "2x2-transparent.png", "3x2.png", "32x32.png" -> bytes("image/png", PNG)
        "noopframe", "noop.html" -> text("text/html", "<!DOCTYPE html><html><head></head><body></body></html>")
        "noop.json" -> text("application/json", "{}")
        "nooptext", "noop.txt" -> text("text/plain", "")
        "noopmp3-0.1s", "noop-0.1s.mp3" -> bytes("audio/mpeg", ByteArray(0))
        "noopmp4-1s", "noop-1s.mp4" -> bytes("video/mp4", ByteArray(0))
        else -> byType(type)
    }

    private fun byType(type: Int): WebResourceResponse = when {
        type and ResType.IMAGE != 0 && type and ResType.SCRIPT == 0 -> bytes("image/gif", GIF)
        type == ResType.STYLESHEET -> text("text/css", "")
        type == ResType.SUBDOC -> text("text/html", "<!DOCTYPE html><html><head></head><body></body></html>")
        type and ResType.SCRIPT != 0 -> text("application/javascript", NOOP_JS)
        else -> text("text/plain", "")
    }

    private fun text(mime: String, body: String) = bytes(mime, body.toByteArray())

    private fun bytes(mime: String, body: ByteArray) =
        WebResourceResponse(mime, "utf-8", 200, "OK", HEADERS, ByteArrayInputStream(body))
}

/** WebView doesn't expose the resource type, so infer it from headers and the URL. */
object RequestTypes {
    fun guess(req: WebResourceRequest): Int {
        if (req.isForMainFrame) return ResType.DOCUMENT
        val headers = req.requestHeaders
        val accept = headers?.get("Accept") ?: headers?.get("accept") ?: ""
        if (accept.startsWith("text/css")) return ResType.STYLESHEET
        if (accept.startsWith("image/")) return ResType.IMAGE
        if (accept.startsWith("text/html")) return ResType.SUBDOC
        val path = req.url.path?.lowercase() ?: return ResType.UNKNOWN
        return when (path.substringAfterLast('/').substringAfterLast('.', "")) {
            "js", "mjs" -> ResType.SCRIPT
            "css" -> ResType.STYLESHEET
            "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif", "bmp" -> ResType.IMAGE
            "woff", "woff2", "ttf", "otf", "eot" -> ResType.FONT
            "mp4", "webm", "m3u8", "mpd", "ts", "m4s", "m4a", "m4v", "mp3", "aac", "ogg", "vtt" -> ResType.MEDIA
            "html", "htm" -> ResType.SUBDOC
            else -> ResType.UNKNOWN
        }
    }
}
