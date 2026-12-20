package com.mytv.tv

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.mytv.tv.adblock.Domains
import com.mytv.tv.adblock.PageFlag
import com.mytv.tv.adblock.Redirects
import com.mytv.tv.adblock.RequestTypes
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class MainActivity : Activity(), CursorView.Host {

    private val app get() = application as App
    private val prefs get() = app.prefs
    private val filters get() = app.filters

    private lateinit var root: FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var urlBar: EditText
    private lateinit var shieldButton: TextView
    private lateinit var webHolder: FrameLayout
    private lateinit var fullscreenHolder: FrameLayout
    private lateinit var cursor: CursorView
    private lateinit var webView: WebView
    private lateinit var bootstrapScript: String

    // Read from the JS bridge thread.
    @Volatile var chromeMajor = 120
        private set
    @Volatile var uaMetadataNative = false
        private set
    @Volatile var pageHost: String = ""
        private set
    @Volatile private var pageAllowlisted = false

    private var docStartScript = false
    private val blockedOnPage = AtomicInteger(0)
    private val blockedSession = AtomicLong(0)
    private var shieldUpdatePending = false
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var jsFullscreen = false
    private var lastPlayingAt = 0L
    private var lastBackPress = 0L
    private val ui = Handler(Looper.getMainLooper())

    // ===================================================================== lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        chromeMajor = detectChromeMajor()
        bootstrapScript = assets.open("js/bootstrap.js").bufferedReader().use { it.readText() }
            .replace("__CV_BRIDGE__", prefs.bridgeName)
        buildUi()
        installServiceWorkerHook()
        createWebView()
        webView.loadUrl(intent?.dataString ?: prefs.homeUrl)
        ui.postDelayed(keepAwakeCheck, 30_000)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.dataString?.let { webView.loadUrl(it) }
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onPause() {
        webView.onPause()
        webView.pauseTimers()
        persistBlockedCount()
        super.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        webView.destroy()
        super.onDestroy()
    }

    private fun detectChromeMajor(): Int {
        val ua = try { WebSettings.getDefaultUserAgent(this) } catch (_: Exception) { "" }
        return Regex("Chrome/(\\d+)").find(ua)?.groupValues?.get(1)?.toIntOrNull() ?: 120
    }

    // ============================================================================ UI

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(8).toFloat()
    }

    private fun toolButton(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 16f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        minWidth = dp(44)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rounded(0xFF2E7DAF.toInt()))
            addState(intArrayOf(android.R.attr.state_focused), rounded(0xFF2E7DAF.toInt()))
            addState(intArrayOf(), rounded(Color.TRANSPARENT))
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF0F1A24.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        toolbar.addView(toolButton("◀") { goBack() })
        toolbar.addView(toolButton("⟳") { webView.reload() })
        toolbar.addView(toolButton("⌂") { webView.loadUrl(prefs.homeUrl) })

        urlBar = EditText(this).apply {
            setSingleLine()
            textSize = 15f
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF7F95A8.toInt())
            hint = "Search or type a website"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = rounded(0xFF1C2B38.toInt())
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, _, _ ->
                navigate(text.toString())
                true
            }
        }
        toolbar.addView(urlBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
        shieldButton = toolButton("⊘ 0") { toggleSitePause() }
        toolbar.addView(shieldButton)
        toolbar.addView(toolButton("☰") { showSettings() })

        content.addView(toolbar, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        webHolder = FrameLayout(this)
        content.addView(webHolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        fullscreenHolder = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        root.addView(fullscreenHolder, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        cursor = CursorView(this, this)
        root.addView(cursor, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setContentView(root)
    }

    // ======================================================================= WebView

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun createWebView() {
        val wv = WebView(this)
        webView = wv
        webHolder.addView(wv, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.setBackgroundColor(Color.BLACK)
        wv.isFocusable = true
        wv.isFocusableInTouchMode = true

        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        @Suppress("DEPRECATION")
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        applyUserAgent(s)

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            // Don't announce the app's package name (a WebView giveaway) on every request.
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
        }

        wv.addJavascriptInterface(JsBridge(this, prefs, filters), prefs.bridgeName)
        docStartScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (docStartScript) {
            WebViewCompat.addDocumentStartJavaScript(wv, bootstrapScript, setOf("*"))
        }
        wv.webViewClient = Client()
        wv.webChromeClient = Chrome()
    }

    private fun applyUserAgent(s: WebSettings) {
        uaMetadataNative = false
        if (!prefs.desktopMode) {
            s.userAgentString = null
            return
        }
        val full = "$chromeMajor.0.0.0"
        s.userAgentString =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$full Safari/537.36"
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            try {
                val brands = listOf(
                    UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome")
                        .setMajorVersion(chromeMajor.toString()).setFullVersion(full).build(),
                    UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium")
                        .setMajorVersion(chromeMajor.toString()).setFullVersion(full).build(),
                    UserAgentMetadata.BrandVersion.Builder().setBrand("Not_A Brand")
                        .setMajorVersion("24").setFullVersion("24.0.0.0").build(),
                )
                val md = UserAgentMetadata.Builder()
                    .setBrandVersionList(brands)
                    .setFullVersion(full)
                    .setPlatform("Windows")
                    .setPlatformVersion("15.0.0")
                    .setArchitecture("x86")
                    .setModel("")
                    .setMobile(false)
                    .setBitness(64)
                    .setWow64(false)
                    .build()
                WebSettingsCompat.setUserAgentMetadata(s, md)
                uaMetadataNative = true
            } catch (_: Exception) {
            }
        }
    }

    private fun installServiceWorkerHook() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)
        ) {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(object : ServiceWorkerClientCompat() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? = intercept(request)
            })
        }
    }

    private fun recreateWebView(url: String?) {
        webHolder.removeAllViews()
        try {
            webView.destroy()
        } catch (_: Exception) {
        }
        createWebView()
        webView.loadUrl(url ?: prefs.homeUrl)
    }

    /** Network-level ad blocking. Runs on a WebView background thread. */
    fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url?.toString() ?: return null
        if (!url.startsWith("http")) return null
        if (request.isForMainFrame) {
            pageHost = request.url.host ?: ""
            pageAllowlisted = filters.engine.pageFlags(url) and PageFlag.ALLOW_ALL != 0
            return null
        }
        if (!prefs.adblock || pageAllowlisted) return null
        val page = pageHost
        if (prefs.isPaused(page)) return null
        val type = RequestTypes.guess(request)
        val result = filters.engine.matchRequest(url, page, type) ?: return null
        onBlocked()
        return Redirects.response(result.redirect, type)
    }

    private fun onBlocked() {
        blockedOnPage.incrementAndGet()
        blockedSession.incrementAndGet()
        ui.post {
            if (!shieldUpdatePending) {
                shieldUpdatePending = true
                ui.postDelayed({
                    shieldUpdatePending = false
                    updateShield()
                }, 250)
            }
        }
    }

    private fun updateShield() {
        val paused = !prefs.adblock || prefs.isPaused(pageHost)
        shieldButton.text = if (paused) "⊘ off" else "⊘ ${blockedOnPage.get()}"
        shieldButton.setTextColor(if (paused) 0xFFFF8A65.toInt() else Color.WHITE)
    }

    private fun persistBlockedCount() {
        val n = blockedSession.getAndSet(0)
        if (n > 0) prefs.totalBlocked = prefs.totalBlocked + n
    }

    private fun displayUrl(url: String?): String =
        if (url == null || url.startsWith("file:///android_asset/")) "" else url

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            intercept(request)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            val scheme = uri.scheme?.lowercase() ?: return true
            if (scheme in setOf("http", "https", "about", "data", "blob", "javascript")) return false
            if (scheme == "file") return !uri.toString().startsWith("file:///android_asset/")
            if (scheme == "intent") {
                try {
                    val fallback = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                        .getStringExtra("browser_fallback_url")
                    if (fallback != null && fallback.startsWith("http")) view.loadUrl(fallback)
                } catch (_: Exception) {
                }
            }
            // market://, app deep links and other schemes are almost always ad redirects on a TV.
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            pageHost = Uri.parse(url).host ?: ""
            blockedOnPage.set(0)
            updateShield()
            if (!urlBar.hasFocus()) urlBar.setText(displayUrl(url))
            if (!docStartScript) view.evaluateJavascript(bootstrapScript, null)
            if (jsFullscreen) onMediaEvent("fs-off")
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (!urlBar.hasFocus()) urlBar.setText(displayUrl(url))
        }

        @TargetApi(26)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // Low-memory TVs kill the renderer; rebuild instead of crashing.
            val url = view.url
            ui.post { recreateWebView(url) }
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) {
                callback.onCustomViewHidden()
                return
            }
            customView = view
            customViewCallback = callback
            fullscreenHolder.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            fullscreenHolder.visibility = View.VISIBLE
            content.visibility = View.INVISIBLE
            cursor.setVideoMode(true)
        }

        override fun onHideCustomView() {
            hideCustomViewUi()
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            // Widevine DRM needs this; nothing else (camera, mic) is granted.
            val granted = request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
            if (granted.isNotEmpty()) request.grant(granted.toTypedArray()) else request.deny()
        }

        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    private fun hideCustomViewUi() {
        val v = customView ?: return
        fullscreenHolder.removeView(v)
        fullscreenHolder.visibility = View.GONE
        content.visibility = View.VISIBLE
        customView = null
        customViewCallback = null
        if (!jsFullscreen) cursor.setVideoMode(false)
    }

    // ================================================================ media events

    fun onMediaEvent(event: String) {
        when (event) {
            "playing" -> {
                lastPlayingAt = SystemClock.uptimeMillis()
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            "paused" -> {
                lastPlayingAt = 0
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            "fs-on" -> {
                jsFullscreen = true
                toolbar.visibility = View.GONE
                cursor.setVideoMode(true)
            }
            "fs-off" -> {
                jsFullscreen = false
                toolbar.visibility = View.VISIBLE
                if (customView == null) cursor.setVideoMode(false)
            }
        }
    }

    private val keepAwakeCheck = object : Runnable {
        override fun run() {
            if (lastPlayingAt > 0 && SystemClock.uptimeMillis() - lastPlayingAt > 75_000) {
                lastPlayingAt = 0
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            ui.postDelayed(this, 30_000)
        }
    }

    private fun inVideoMode() = customView != null || jsFullscreen

    private fun jsCmd(cmd: String, cb: ((String?) -> Unit)? = null) {
        val fn = prefs.bridgeName + "_cmd"
        webView.evaluateJavascript("(function(){var f=window['$fn'];return f?f('$cmd'):'none';})()") { cb?.invoke(it) }
    }

    private fun exitFullscreen() {
        jsCmd("exitfs") { res ->
            if (customView != null && (res == null || !res.contains("native"))) {
                customViewCallback?.onCustomViewHidden()
                hideCustomViewUi()
            }
            if (jsFullscreen && (res == null || !(res.contains("pseudo") || res.contains("native")))) {
                onMediaEvent("fs-off")
            }
        }
    }

    // ==================================================================== remote keys

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN

        if (urlBar.hasFocus()) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (!down) leaveUrlBar()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                if (down && event.repeatCount == 0) jsCmd("playpause")
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (down) jsCmd("play")
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (down) jsCmd("pause")
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (down) jsCmd("seek:30")
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (down) jsCmd("seek:-30")
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (!down) showSettings()
                return true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                if (!down) handleBack()
                return true
            }
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (down) webView.evaluateJavascript("window.scrollBy(0,-window.innerHeight*0.8)", null)
                return true
            }
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (down) webView.evaluateJavascript("window.scrollBy(0,window.innerHeight*0.8)", null)
                return true
            }
        }

        // Fullscreen video with the pointer hidden: OK = play/pause, left/right = seek.
        if (inVideoMode() && !cursor.isActive()) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (!down) jsCmd("playpause")
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (down) jsCmd("seek:-10")
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down) jsCmd("seek:10")
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (down) cursor.wake()
                    return true
                }
            }
        }

        if (cursor.onKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun handleBack() {
        if (inVideoMode()) {
            exitFullscreen()
            return
        }
        if (webView.canGoBack()) {
            webView.goBack()
            return
        }
        if (webView.url != prefs.homeUrl) {
            webView.loadUrl(prefs.homeUrl)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBackPress < 2000) finish()
        else {
            lastBackPress = now
            toast("Press Back again to exit")
        }
    }

    private fun goBack() {
        if (webView.canGoBack()) webView.goBack()
    }

    private fun navigate(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*").matches(t) -> t
            !t.contains(' ') && t.indexOf('.') > 0 -> "https://$t"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
        }
        leaveUrlBar()
        webView.loadUrl(url)
    }

    private fun leaveUrlBar() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlBar.windowToken, 0)
        urlBar.clearFocus()
        webView.requestFocus()
        urlBar.setText(displayUrl(webView.url))
    }

    // ==================================================================== cursor host

    private fun rectInRoot(v: View): Rect {
        val r = Rect()
        v.getDrawingRect(r)
        root.offsetDescendantRectToMyCoords(v, r)
        return r
    }

    override fun cursorClick(x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        val downEv = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        root.dispatchTouchEvent(downEv)
        downEv.recycle()
        ui.postDelayed({
            val upEv = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            root.dispatchTouchEvent(upEv)
            upEv.recycle()
        }, 60)
    }

    override fun cursorHover(x: Float, y: Float) {
        val target: View = if (customView != null) fullscreenHolder else webView
        val r = rectInRoot(target)
        if (!r.contains(x.toInt(), y.toInt())) return
        val props = arrayOf(MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x - r.left
            this.y = y - r.top
        })
        val t = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(
            t, t, MotionEvent.ACTION_HOVER_MOVE, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        target.dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    /** Scrolls by synthesizing a slow touch drag, so nested scroll areas (rows, carousels) work too. */
    override fun cursorScroll(x: Float, y: Float, dx: Float, dy: Float) {
        if (customView != null) return
        val r = rectInRoot(webHolder)
        if (r.isEmpty) return
        val sx = if (dx != 0f) r.exactCenterX() else x.coerceIn(r.left + 2f, r.right - 2f)
        val sy = if (dy != 0f) r.exactCenterY() else y.coerceIn(r.top + 2f, r.bottom - 2f)
        val t = SystemClock.uptimeMillis()
        fun send(action: Int, px: Float, py: Float, time: Long) {
            val ev = MotionEvent.obtain(t, time, action, px, py, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            root.dispatchTouchEvent(ev)
            ev.recycle()
        }
        send(MotionEvent.ACTION_DOWN, sx, sy, t)
        val steps = 6
        for (i in 1..steps) send(MotionEvent.ACTION_MOVE, sx - dx * i / steps, sy - dy * i / steps, t + i * 16L)
        // Hold still before lifting so the drag doesn't turn into a long fling.
        send(MotionEvent.ACTION_MOVE, sx - dx, sy - dy, t + steps * 16L + 120)
        send(MotionEvent.ACTION_UP, sx - dx, sy - dy, t + steps * 16L + 130)
    }

    // ======================================================================= settings

    private fun onOff(b: Boolean) = if (b) "ON" else "OFF"

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun toggleSitePause() {
        val host = pageHost
        if (host.isEmpty()) {
            toast("Ad blocking is ${onOff(prefs.adblock)}")
            return
        }
        val paused = prefs.togglePaused(host)
        toast(if (paused) "Ad blocking paused on ${Domains.registrable(host)}" else "Ad blocking resumed on ${Domains.registrable(host)}")
        updateShield()
        webView.reload()
    }

    private fun showSettings() {
        val host = pageHost
        val items = ArrayList<Pair<String, () -> Unit>>()
        items += "Ad blocking: ${onOff(prefs.adblock)}" to {
            prefs.adblock = !prefs.adblock
            updateShield()
            webView.reload()
        }
        if (host.isNotEmpty()) {
            val site = Domains.registrable(host)
            items += (if (prefs.isPaused(host)) "Resume blocking on $site" else "Pause blocking on $site") to { toggleSitePause() }
        }
        items += "Auto fullscreen video: ${onOff(prefs.autoFullscreen)}" to {
            prefs.autoFullscreen = !prefs.autoFullscreen
            webView.reload()
        }
        items += "Prefer 1080p: ${onOff(prefs.preferHd)}" to {
            prefs.preferHd = !prefs.preferHd
            webView.reload()
        }
        items += "Avoid AV1 codec (smoother on older sticks): ${onOff(prefs.avoidAv1)}" to {
            prefs.avoidAv1 = !prefs.avoidAv1
            webView.reload()
        }
        items += "Desktop site mode: ${onOff(prefs.desktopMode)}" to {
            prefs.desktopMode = !prefs.desktopMode
            applyUserAgent(webView.settings)
            webView.reload()
        }
        items += "Update filter lists now" to {
            toast("Updating filter lists…")
            filters.updateNow { toast(it) }
        }
        items += "Extra filter lists…" to { editExtraLists() }
        items += "Set this page as home" to {
            prefs.homeUrl = webView.url ?: Prefs.HOME_DEFAULT
            toast("Home page set")
        }
        items += "Reset home page" to { prefs.homeUrl = Prefs.HOME_DEFAULT }
        items += "Clear cookies, cache and site data" to {
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
            webView.clearCache(true)
            toast("Browsing data cleared")
        }
        items += "About & diagnostics" to { showAbout() }

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("myTv")
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    private fun editExtraLists() {
        val input = EditText(this).apply {
            setText(prefs.extraLists.joinToString("\n"))
            hint = "One filter list URL per line"
            minLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Extra filter lists")
            .setMessage("Added on top of EasyList and the uBlock Origin lists, e.g. a regional list.")
            .setView(input)
            .setPositiveButton("Save & update") { _, _ ->
                prefs.extraLists = input.text.toString().lines()
                filters.reload { toast(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAbout() {
        persistBlockedCount()
        val wvPkg = try { WebViewCompat.getCurrentWebViewPackage(this) } catch (_: Exception) { null }
        val text = buildString {
            append("Ads & trackers blocked: ${prefs.totalBlocked}\n\n")
            append("Filters: ${filters.status}\n\n")
            append("WebView: ${wvPkg?.packageName ?: "unknown"} ${wvPkg?.versionName ?: ""}\n")
            append("Chrome version reported: $chromeMajor\n")
            append("Early script injection: ${if (docStartScript) "supported" else "NOT supported (YouTube blocking weaker; update Android System WebView)"}\n")
            append("Client-hint spoofing: ${if (uaMetadataNative) "native" else "JavaScript fallback"}\n")
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("About myTv")
            .setMessage(text)
            .setPositiveButton("OK", null)
            .show()
    }
}
