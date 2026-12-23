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
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputFilter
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
import android.widget.CheckBox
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
import org.json.JSONObject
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
    private lateinit var appsButton: TextView
    private lateinit var switcher: SwitcherOverlay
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
    private var currentPlatform: String? = null
    private var textDialog: AlertDialog? = null
    private var backLongFired = false
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var jsFullscreen = false
    // A video with sound is playing big on the page (page script 'vbig-on'): the remote controls it.
    private var bigVideo = false
    // ▼ during a video handed the remote to the highlight over the player's own controls.
    private var videoControls = false
    private var lastVideoKeyAt = 0L
    private lateinit var videoBar: VideoBar
    // Holding ◀/▶: direction, where the video will jump to, when the hold began.
    private var scrubDir = 0
    private var scrubTarget = 0.0
    private var scrubStart = 0L
    private var lastSeekTarget = -1.0
    private var lastSeekAt = 0L
    private var lastPlayingAt = 0L
    private var lastBackPress = 0L
    private lateinit var updater: Updater
    private var pendingUpdate: Updater.Release? = null      // found while a video was fullscreen
    private var awaitingInstallPermission: Updater.Release? = null
    private var updateDialog: AlertDialog? = null
    private val ui = Handler(Looper.getMainLooper())
    private var resumed = false
    // Page inspection from a PC (Chrome DevTools over adb). Not stored: off whenever myTv starts.
    private var webDebug = false
    private var pageGoneAt = 0L                   // when the page engine last stopped
    private var reopenOnResume: String? = null    // page to load once myTv is in front again

    // ===================================================================== lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        chromeMajor = detectChromeMajor()
        bootstrapScript = assets.open("js/bootstrap.js").bufferedReader().use { it.readText() }
            .replace("__CV_BRIDGE__", prefs.bridgeName)
        updater = Updater(this, prefs)
        buildUi()
        installServiceWorkerHook()
        createWebView()
        open(intent?.dataString ?: homeToLoad())
        ui.postDelayed(keepAwakeCheck, 30_000)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.dataString?.let { open(it) }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        webView.onResume()
        webView.resumeTimers()
        reopenOnResume?.let { reopenOnResume = null; open(it) }
        filters.refreshIfDue()
        val waiting = awaitingInstallPermission
        if (waiting != null) {
            // Back from the "install unknown apps" settings screen.
            awaitingInstallPermission = null
            if (canInstallPackages()) startUpdate(waiting)
        } else if (updater.isDue()) {
            ui.postDelayed({ checkForUpdate(manual = false) }, 8_000)
        }
    }

    override fun onPause() {
        resumed = false
        webView.onPause()
        webView.pauseTimers()
        persistBlockedCount()
        super.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        updater.release()
        webView.destroy()
        super.onDestroy()
    }

    // ===================================================================== self-update

    private fun checkForUpdate(manual: Boolean) {
        if (!manual && (isFinishing || !updater.isDue())) return
        if (manual) toast("Checking for updates…")
        updater.check(manual, onResult = { r ->
            when {
                r != null -> offerUpdate(r)
                manual -> toast("myTv ${updater.currentVersion} is the latest version")
            }
        }, onError = { msg ->
            if (manual) toast("Couldn't check for updates ($msg)")
        })
    }

    private fun offerUpdate(r: Updater.Release) {
        if (isFinishing) return
        if (inVideoMode()) {
            pendingUpdate = r // ask when the video leaves fullscreen
            return
        }
        pendingUpdate = null
        val notes = r.notes.take(700).ifBlank { "Bug fixes and improvements." }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("myTv ${r.version} is available")
            .setMessage(
                "You have ${updater.currentVersion}.\n\n$notes\n\n" +
                    "myTv closes while the update installs. Open it again from your apps afterwards; you stay signed in.",
            )
            .setPositiveButton("Update") { _, _ -> startUpdate(r) }
            .setNeutralButton("Skip this version") { _, _ -> prefs.skippedVersion = r.version }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun canInstallPackages() =
        Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    private fun startUpdate(r: Updater.Release) {
        if (!canInstallPackages()) {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Allow myTv to install its update")
                .setMessage(
                    "One time only: on the next screen turn on \"Allow from this source\" for myTv, " +
                        "then press Back. The update continues by itself.",
                )
                .setPositiveButton("Open setting") { _, _ ->
                    awaitingInstallPermission = r
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    } catch (_: Exception) {
                        try {
                            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        } catch (_: Exception) {
                            awaitingInstallPermission = null
                            toast("Install it from is.gd/mytvlatest with Downloader instead")
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        val progress = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Updating myTv to ${r.version}")
            .setMessage("Downloading…")
            .setCancelable(false)
            .show()
        updateDialog = progress
        updater.downloadAndInstall(r, onProgress = { pct ->
            progress.setMessage(if (pct >= 100) "Installing…" else "Downloading… $pct%")
        }, onError = { msg -> onUpdateFailed(msg) })
    }

    fun onUpdateFailed(msg: String) {
        updateDialog?.dismiss()
        updateDialog = null
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Update didn't install")
            .setMessage("$msg\n\nYou can also install the latest version with Downloader: https://is.gd/mytvlatest")
            .setPositiveButton("OK", null)
            .show()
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

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        // No toolbar: the page gets the whole screen. Navigation lives in the app switcher.
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        webHolder = FrameLayout(this)
        content.addView(webHolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        // Small button for remotes without a Menu key (Google TV): point at it and press OK.
        // Top left, where TV apps keep their menu. It shows for a few seconds on each page and
        // whenever the pointer goes to that corner, so it doesn't cover the site's own logo for long.
        appsButton = TextView(this).apply {
            text = "☰ Apps"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), rounded(0xFF2E7DAF.toInt()))
                addState(intArrayOf(), rounded(0xB30F1A24.toInt()))
            }
            alpha = 0f
            visibility = View.GONE
            isFocusable = false
            isClickable = true
            setOnClickListener { openSwitcher() }
        }
        root.addView(appsButton, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START,
        ).apply { setMargins(dp(10), dp(10), 0, 0) })

        fullscreenHolder = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        root.addView(fullscreenHolder, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        switcher = SwitcherOverlay(this, object : SwitcherOverlay.Listener {
            override fun onPlatform(p: Platforms.Platform) = openPlatform(p)
            override fun onAction(action: SwitcherOverlay.Action) {
                hideSwitcher()
                when (action) {
                    SwitcherOverlay.Action.HOME -> goHome()
                    SwitcherOverlay.Action.RELOAD -> webView.reload()
                    SwitcherOverlay.Action.WEBSITE -> showWebsiteDialog()
                    SwitcherOverlay.Action.SHIELD -> toggleSitePause()
                    SwitcherOverlay.Action.SETTINGS -> showSettings()
                    SwitcherOverlay.Action.REMOTE -> toggleRemoteStyle()
                    SwitcherOverlay.Action.UPDATE -> checkForUpdate(manual = true)
                }
            }
        })
        root.addView(switcher, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        videoBar = VideoBar(this)
        root.addView(videoBar, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        cursor = CursorView(this, this)
        root.addView(cursor, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setContentView(root)
    }

    private fun updateAppsButton() {
        applyCursorVisibility()
        if (inVideoMode() || switcher.isShowing) {
            ui.removeCallbacks(fadeAppsButton)
            appsButton.animate().cancel()
            appsButton.alpha = 0f
            appsButton.visibility = View.GONE
        } else {
            peekAppsButton()
        }
    }

    /** Shows the Apps button, then fades it out after [ms]. */
    private fun peekAppsButton(ms: Long = 4_000) {
        if (inVideoMode() || switcher.isShowing) return
        ui.removeCallbacks(fadeAppsButton)
        if (appsButton.visibility != View.VISIBLE || appsButton.alpha < 0.9f) {
            appsButton.visibility = View.VISIBLE
            appsButton.animate().alpha(0.92f).setDuration(150).start()
        }
        ui.postDelayed(fadeAppsButton, ms)
    }

    private val fadeAppsButton = Runnable {
        appsButton.animate().alpha(0f).setDuration(300)
            .withEndAction { if (appsButton.alpha < 0.05f) appsButton.visibility = View.GONE }
            .start()
    }

    /** The pointer is in the top-left corner: show the Apps button while it stays there. */
    private fun appsCorner(x: Float, y: Float): Boolean {
        val w = appsButton.width.takeIf { it > 0 } ?: dp(90)
        val h = appsButton.height.takeIf { it > 0 } ?: dp(36)
        return x < dp(10) + w + dp(28) && y < dp(10) + h + dp(28)
    }

    // ================================================================== app switcher

    private fun openSwitcher() {
        if (switcher.isShowing) {
            hideSwitcher()
            return
        }
        textDialog?.dismiss()
        switcher.show(Platforms.byUsage(prefs), currentPlatform, shieldLabel(), remoteLabel(), updater.knownNewer())
        updateAppsButton()
    }

    private fun hideSwitcher() {
        if (!switcher.isShowing) return
        switcher.hide()
        updateAppsButton()
        webView.requestFocus()
    }

    private fun remoteLabel(): String? = when (navMode) {
        Nav.FOCUS -> "🖱  Use pointer here"
        Nav.POINTER -> if (prefs.highlightNav) "▦  Use highlight here" else null
        Nav.KEYS -> null
    }

    /** Opens a platform where it was last left (not on a sign-in or payment page). */
    private fun openPlatform(p: Platforms.Platform) {
        hideSwitcher()
        if (p.id == currentPlatform && Platforms.forUrl(webView.url)?.id == p.id) return
        if (inVideoMode()) exitFullscreen()
        // YouTube's TV interface keeps its own place, so it always opens at its start.
        val resume = !(p.id == "yt" && prefs.youtubeTv)
        val last = prefs.lastUrl(p.id)?.takeIf { resume && Platforms.isResumable(it) }
        open(last ?: p.startUrl)
    }

    private fun goHome() {
        if (inVideoMode()) exitFullscreen()
        open(homeToLoad())
    }

    /** The built-in home page, told the tile order (most used first) in its #fragment. */
    private fun homeToLoad(): String {
        val h = prefs.homeUrl
        return if (h == Prefs.HOME_DEFAULT) h + "#" + Platforms.byUsage(prefs).joinToString(",") { it.id } else h
    }

    private fun isHome(url: String?) = url != null && url.substringBefore('#') == prefs.homeUrl.substringBefore('#')

    private fun trackPlatform(url: String) {
        if (isHome(url)) {
            currentPlatform = null
            return
        }
        val p = Platforms.forUrl(url) ?: return
        if (p.id != currentPlatform) {
            currentPlatform = p.id
            prefs.bumpUsage(p.id)
        }
        if (Platforms.isResumable(url)) prefs.setLastUrl(p.id, url)
    }

    private fun shieldLabel(): String {
        val host = pageHost
        return when {
            !prefs.adblock -> "⊘  Ad blocking is off"
            host.isEmpty() -> "⊘  ${blockedOnPage.get()} blocked"
            prefs.isPaused(host) -> "⊘  Resume blocking here"
            else -> "⊘  ${blockedOnPage.get()} blocked · pause here"
        }
    }

    private fun showWebsiteDialog() {
        val input = EditText(this).apply {
            setSingleLine()
            textSize = 20f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            hint = "Search Google or type a website"
            setText(displayUrl(webView.url))
            setSelectAllOnFocus(true)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Website or search")
            .setView(box)
            .setPositiveButton("Go") { _, _ -> navigate(input.text.toString()) }
            .setNegativeButton("Cancel", null)
            .create()
        input.setOnEditorActionListener { _, _, _ ->
            navigate(input.text.toString())
            dialog.dismiss()
            true
        }
        showWithKeyboard(dialog, input)
    }

    private fun showWithKeyboard(dialog: AlertDialog, input: EditText) {
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.setOnShowListener {
            input.requestFocus()
            input.postDelayed({
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0)
            }, 150)
        }
        dialog.show()
    }

    // ============================================================= web text fields

    /**
     * A web page's text field was tapped. TV keyboards often won't open for web fields, and the
     * phone remote app types into nothing, so the text is typed into a native box instead
     * (both keyboards work there) and written back into the page.
     */
    fun onEditRequest(json: String) {
        if (isFinishing || textDialog != null || switcher.isShowing) return
        val o = try { JSONObject(json) } catch (_: Exception) { return }
        val id = o.optString("id")
        val origin = o.optString("origin")
        val kind = o.optString("kind")
        val type = o.optString("type")
        val mode = o.optString("mode")
        val next = o.optBoolean("next")
        val max = o.optInt("max")
        val multi = kind == "textarea"
        val password = type == "password"
        val title = o.optString("label").ifBlank { if (password) "Password" else "Type here" }

        val input = EditText(this).apply {
            if (!multi) setSingleLine()
            textSize = 20f
            inputType = when {
                multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                type == "email" || mode == "email" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                type == "tel" || mode == "tel" -> InputType.TYPE_CLASS_PHONE
                type == "number" || mode == "numeric" -> InputType.TYPE_CLASS_NUMBER
                mode == "decimal" -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                type == "url" || mode == "url" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (!multi) {
                imeOptions = (if (next) EditorInfo.IME_ACTION_NEXT else EditorInfo.IME_ACTION_GO) or
                    EditorInfo.IME_FLAG_NO_EXTRACT_UI
            } else {
                minLines = 3
            }
            if (max > 0) setFilters(arrayOf<InputFilter>(InputFilter.LengthFilter(max)))
            setText(o.optString("value"))
            setSelection(text.length)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        if (password) {
            box.addView(CheckBox(this).apply {
                text = "Show password"
                setOnCheckedChangeListener { _, show ->
                    input.inputType = InputType.TYPE_CLASS_TEXT or
                        (if (show) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD)
                    input.setSelection(input.text.length)
                }
            })
        }

        fun send(submit: Boolean, goNext: Boolean) = sendText(id, origin, input.text.toString(), submit, goNext)
        val b = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setView(box)
            .setNegativeButton("Cancel", null)
        when {
            multi -> b.setPositiveButton("OK") { _, _ -> send(false, false) }
            next -> b.setPositiveButton("Next") { _, _ -> send(false, true) }
                .setNeutralButton("Fill only") { _, _ -> send(false, false) }
            else -> b.setPositiveButton("Go") { _, _ -> send(true, false) }
                .setNeutralButton("Fill only") { _, _ -> send(false, false) }
        }
        val dialog = b.create()
        if (!multi) {
            input.setOnEditorActionListener { _, actionId, ev ->
                val enter = ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_NEXT ||
                    actionId == EditorInfo.IME_ACTION_DONE || enter
                ) {
                    send(!next, next)
                    dialog.dismiss()
                    true
                } else {
                    false
                }
            }
        }
        dialog.setOnDismissListener {
            textDialog = null
            if (!switcher.isShowing) webView.requestFocus()
        }
        textDialog = dialog
        showWithKeyboard(dialog, input)
    }

    private fun sendText(id: String, origin: String, text: String, submit: Boolean, next: Boolean) {
        val payload = JSONObject()
            .put("id", id).put("origin", origin).put("text", text).put("submit", submit).put("next", next)
            .toString()
        val fn = prefs.bridgeName + "_text"
        webView.evaluateJavascript("(function(){var f=window['$fn'];if(f)f(${JSONObject.quote(payload)});})()", null)
    }

    /** Rich editors (contenteditable): fall back to the keyboard typing straight into the page. */
    private fun showWebKeyboard() {
        webView.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(webView, 0)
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

    /** True while the WebView presents itself as a smart TV (YouTube's TV interface). */
    private var tvUa = false

    /** Switches between the desktop and smart-TV identity for [url]; true if it changed. */
    private fun prepareUa(url: String?): Boolean {
        val wantTv = prefs.youtubeTv && YouTubeTv.isTvUrl(url)
        if (wantTv == tvUa) return false
        tvUa = wantTv
        applyUserAgent(webView.settings)
        return true
    }

    /** All app-started navigation goes through here: YouTube's front page opens its TV interface. */
    private fun open(url: String) {
        val target = YouTubeTv.rewrite(url, prefs.youtubeTv)
        prepareUa(target)
        webView.loadUrl(target)
    }

    private fun applyUserAgent(s: WebSettings) {
        uaMetadataNative = false
        if (tvUa) {
            s.userAgentString = YouTubeTv.userAgent(chromeMajor)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                try {
                    val full = "$chromeMajor.0.0.0"
                    val md = UserAgentMetadata.Builder()
                        .setBrandVersionList(listOf(
                            UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium")
                                .setMajorVersion(chromeMajor.toString()).setFullVersion(full).build(),
                            UserAgentMetadata.BrandVersion.Builder().setBrand("Not_A Brand")
                                .setMajorVersion("24").setFullVersion("24.0.0.0").build(),
                        ))
                        .setFullVersion(full)
                        .setPlatform("Linux")
                        .setPlatformVersion("")
                        .setArchitecture("arm")
                        .setModel("")
                        .setMobile(false)
                        .setBitness(32)
                        .setWow64(false)
                        .build()
                    WebSettingsCompat.setUserAgentMetadata(s, md)
                    uaMetadataNative = true
                } catch (_: Exception) {
                }
            }
            return
        }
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
        // Stopped again within a minute: that page doesn't fit in memory, so go home instead of
        // reopening it (reopening it again and again left a blank screen).
        val now = SystemClock.uptimeMillis()
        val again = pageGoneAt > 0 && now - pageGoneAt < 60_000
        pageGoneAt = now
        val target = if (again || url == null || isHome(url)) homeToLoad() else url
        if (again) PlaybackLog.add("stopped again: back to home")
        if (resumed) {
            if (again) toast("That page needed more memory than the TV had; back to home")
            open(target)
        } else {
            // In the background: load nothing now; open the page when myTv is in front again.
            webView.onPause()
            reopenOnResume = target
        }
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
            if ((scheme == "http" || scheme == "https") && request.isForMainFrame) {
                // Page links into YouTube's front page open its TV interface; crossing between it
                // and other sites switches the TV/desktop identity before the page loads.
                val url = uri.toString()
                val target = YouTubeTv.rewrite(url, prefs.youtubeTv)
                val wantTv = prefs.youtubeTv && YouTubeTv.isTvUrl(target)
                if (target != url || wantTv != tvUa) {
                    ui.post { open(target) }
                    return true
                }
            }
            if (scheme in setOf("http", "https", "about", "data", "blob", "javascript")) return false
            if (scheme == "file") return !uri.toString().startsWith("file:///android_asset/")
            if (scheme == "intent") {
                try {
                    val fallback = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                        .getStringExtra("browser_fallback_url")
                    if (fallback != null && fallback.startsWith("http")) open(fallback)
                } catch (_: Exception) {
                }
            }
            // market://, app deep links and other schemes are almost always ad redirects on a TV.
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (url.startsWith("http") && prepareUa(url)) {
                // Reached by Back/Forward with the other identity: load it again with the right one.
                view.stopLoading()
                ui.post { view.loadUrl(url) }
                return
            }
            pageHost = Uri.parse(url).host ?: ""
            blockedOnPage.set(0)
            textDialog?.dismiss()
            setNavMode(navModeFor(url))
            peekAppsButton()
            if (!docStartScript) view.evaluateJavascript(bootstrapScript, null)
            if (jsFullscreen) onMediaEvent("fs-off")
            if (bigVideo) onMediaEvent("vbig-off")
        }

        override fun onPageFinished(view: WebView, url: String) {
            // The built-in home page may not get the document-start script (local file): run it
            // now so the remote's highlight works there too. It runs only once per page.
            if (url.startsWith("file:///android_asset/")) view.evaluateJavascript(bootstrapScript, null)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            trackPlatform(url)
        }

        @TargetApi(26)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // Low-memory TVs stop the page engine (often while myTv is in the background);
            // rebuild instead of crashing. Noted in the Playback log.
            val url = view.url
            PlaybackLog.add(
                "page stopped (" + (if (detail.didCrash()) "crashed" else "closed by the TV to free memory") +
                    "): " + (url?.let { Domains.hostOf(it) } ?: "?"),
            )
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
            updateAppsButton()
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
        updateAppsButton()
        webView.requestFocus()
        offerPendingUpdate()
    }

    private fun offerPendingUpdate() {
        val r = pendingUpdate ?: return
        ui.postDelayed({ if (!inVideoMode() && pendingUpdate === r) offerUpdate(r) }, 1500)
    }

    // ================================================================ media events

    fun onMediaEvent(event: String) {
        // Reports from the TV highlight (page script section 7) and YouTube's TV interface.
        when {
            event.startsWith("tap:") -> {
                if ((navMode == Nav.FOCUS && !inVideoMode()) || videoControls) pagePoint(event.substring(4))?.let { (x, y) -> cursorClick(x, y) }
                return
            }
            event.startsWith("hover:") -> {
                if ((navMode == Nav.FOCUS && !inVideoMode()) || videoControls) pagePoint(event.substring(6))?.let { (x, y) -> cursorHover(x, y) }
                return
            }
            event == "nav-edge" -> {
                if (navMode == Nav.FOCUS) armAppsButton()
                return
            }
            event == "yttv-exit" -> {
                if (YouTubeTv.isTvUrl(webView.url)) goHome()
                return
            }
        }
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
                startVideoState()
                cursor.setVideoMode(true)
                updateAppsButton()
            }
            "fs-off" -> {
                jsFullscreen = false
                if (customView == null) cursor.setVideoMode(false)
                updateAppsButton()
                offerPendingUpdate()
            }
            "vbig-on" -> {
                bigVideo = true
                startVideoState()
            }
            "vbig-off" -> {
                bigVideo = false
                endVideoControls()
                stopScrub(commit = false)
                videoBar.hide()
            }
            "want-fs" -> if (!inVideoMode()) fullscreenWithGesture()
            // The page's DRM request only worked at Widevine's basic level (page script retry).
            "drm-basic" -> toast("Playing with basic copy protection: picture may be below 1080p")
            "edit-ce" -> showWebKeyboard()
        }
    }

    /**
     * Browsers allow fullscreen only right after a key press or click. When a video starts on
     * its own, send the page a key press nobody uses (F9) first, then ask for fullscreen: the
     * site then opens its own fullscreen player, just as if its fullscreen button was pressed.
     */
    private fun fullscreenWithGesture() {
        if (!webView.hasFocus()) webView.requestFocus()
        val t = SystemClock.uptimeMillis()
        webView.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_F9, 0))
        webView.dispatchKeyEvent(KeyEvent(t, t + 30, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_F9, 0))
        ui.postDelayed({ jsCmd("fullscreen-go") }, 120)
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

    // ============================================================ video remote

    private fun onYouTube(): Boolean {
        val h = Domains.hostOf(webView.url)
        return h == "youtube.com" || h.endsWith(".youtube.com")
    }

    /** The remote belongs to the video: one is playing big (or fullscreen), not on YouTube. */
    private fun videoRemote() = (bigVideo || inVideoMode()) && !videoControls && !cursor.isActive() && !onYouTube()

    /** ◀/▶ move the video (hold to go faster), OK pauses, ▲ shows the time, ▼ the player's buttons. */
    private fun videoKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        lastVideoKeyAt = SystemClock.uptimeMillis()
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (!down) {
                    jsCmd("playpause")
                    videoBar.paused = !videoBar.paused
                    videoBar.show()
                    pollVideoSoon()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val dir = if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                if (down) {
                    if (event.repeatCount == 0) startScrub(dir)
                } else if (scrubDir == dir) stopScrub(commit = true)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (down && event.repeatCount == 0) { videoBar.show(); pollVideoSoon() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down && event.repeatCount == 0) startVideoControls()
                return true
            }
        }
        return false
    }

    private fun clampTime(t: Double) = if (videoBar.dur > 0) t.coerceIn(0.0, videoBar.dur - 1) else Math.max(0.0, t)

    private fun startScrub(dir: Int) {
        val now = SystemClock.uptimeMillis()
        val base = if (lastSeekTarget >= 0 && now - lastSeekAt < 2500) lastSeekTarget else videoBar.pos
        scrubDir = dir
        scrubStart = now
        scrubTarget = clampTime(base + dir * 10)
        videoBar.target = scrubTarget
        videoBar.step = 10
        videoBar.show(60_000)
        ui.removeCallbacks(scrubTick)
        ui.postDelayed(scrubTick, 500)
    }

    // Held: the jump grows the longer the button is held (10 s, then 30 s, then 1 min steps).
    private val scrubTick = object : Runnable {
        override fun run() {
            if (scrubDir == 0) return
            val held = SystemClock.uptimeMillis() - scrubStart
            val step = when {
                held < 2500 -> 10
                held < 5000 -> 30
                else -> 60
            }
            scrubTarget = clampTime(scrubTarget + scrubDir * step)
            videoBar.target = scrubTarget
            videoBar.step = step
            videoBar.show(60_000)
            ui.postDelayed(this, 250)
        }
    }

    private fun stopScrub(commit: Boolean) {
        if (scrubDir == 0) return
        val dir = scrubDir
        scrubDir = 0
        ui.removeCallbacks(scrubTick)
        videoBar.target = null
        if (!commit) return
        if (videoBar.dur > 0) {
            jsCmd("seekto:" + String.format(java.util.Locale.US, "%.2f", scrubTarget))
            videoBar.pos = scrubTarget
        } else {
            jsCmd("seek:" + (dir * 10))     // live or unknown length: a plain jump
        }
        lastSeekTarget = scrubTarget
        lastSeekAt = SystemClock.uptimeMillis()
        videoBar.show()
        pollVideoSoon()
    }

    private fun startVideoControls() {
        videoControls = true
        stopScrub(commit = false)
        videoBar.hide()
        val fn = prefs.bridgeName + "_nav"
        webView.evaluateJavascript("(function(){var f=window['$fn'];return f?f('controls'):'absent';})()") { res ->
            if (res != null && res.contains("absent")) {
                // No highlight on this site: the pointer reaches the player's buttons instead.
                videoControls = false
                cursor.wake()
            }
        }
        ui.removeCallbacks(controlsIdle)
        ui.postDelayed(controlsIdle, 8000)
    }

    private fun controlsKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        ui.removeCallbacks(controlsIdle)
        ui.postDelayed(controlsIdle, 8000)
        val cmd = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> "up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "ok"
            else -> return false
        }
        val fire = if (cmd == "ok") !down else down
        if (fire) {
            val fn = prefs.bridgeName + "_nav"
            webView.evaluateJavascript("(function(){var f=window['$fn'];return f?f('$cmd'):'absent';})()", null)
        }
        return true
    }

    private val controlsIdle = Runnable { endVideoControls() }

    private fun endVideoControls() {
        ui.removeCallbacks(controlsIdle)
        if (!videoControls) return
        videoControls = false
        val fn = prefs.bridgeName + "_nav"
        webView.evaluateJavascript("(function(){var f=window['$fn'];return f?f('hide'):'absent';})()", null)
    }

    // Where the video is, kept fresh while it's being watched (more often while the bar shows).
    private val videoPoll = object : Runnable {
        override fun run() {
            if (!bigVideo && !inVideoMode()) return
            if (!onYouTube()) jsCmd("state") { res -> readVideoState(res) }
            ui.postDelayed(this, if (videoBar.showing) 500L else 1500L)
        }
    }

    private fun startVideoState() {
        ui.removeCallbacks(videoPoll)
        ui.post(videoPoll)
    }

    private fun pollVideoSoon() {
        ui.postDelayed({ jsCmd("state") { readVideoState(it) } }, 300)
    }

    private fun readVideoState(res: String?) {
        if (res == null || !res.startsWith("{")) return
        try {
            val o = org.json.JSONObject(res)
            if (scrubDir == 0 && SystemClock.uptimeMillis() - lastSeekAt > 1200) videoBar.pos = o.optDouble("t", videoBar.pos)
            videoBar.dur = o.optDouble("d", -1.0)
            videoBar.paused = o.optBoolean("paused", false)
            if (videoBar.showing) videoBar.invalidate()
        } catch (e: Exception) {
        }
    }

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

        val isBack = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE
        // Back was held to open the switcher: swallow the rest of that press.
        if (backLongFired && isBack) {
            if (!down) backLongFired = false
            return true
        }

        // Switcher open: the D-pad moves between its buttons like any TV menu.
        if (switcher.isShowing) {
            if (isBack || code == KeyEvent.KEYCODE_MENU) {
                if (!down) hideSwitcher()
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
                if (!down) openSwitcher()
                return true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                // A short press goes back; holding Back opens the app switcher.
                if (down) {
                    if (event.repeatCount == 0) {
                        ui.removeCallbacks(backHeld)
                        ui.postDelayed(backHeld, BACK_HOLD_MS)
                    }
                } else {
                    ui.removeCallbacks(backHeld)
                    if (videoControls) endVideoControls()
                    else if (navMode == Nav.KEYS && !inVideoMode()) sendKeyToPage(KeyEvent.KEYCODE_ESCAPE) else handleBack()
                }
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

        // A video is being watched (not on YouTube): the remote works like a TV app's.
        if (videoRemote()) {
            if (videoKey(event)) return true
        } else if (videoControls) {
            if (controlsKey(event)) return true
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

        val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
        val dir = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> "up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            else -> null
        }

        // The highlight went past the page's top/left edge: OK now opens the switcher.
        if (appsArmed() && !inVideoMode()) {
            if (isOk) {
                if (!down) {
                    disarmApps()
                    openSwitcher()
                }
                return true
            }
            if (dir != null && down) {
                disarmApps()
                if (dir == "up" || dir == "left") return true
            }
        }

        if (!inVideoMode()) {
            when (navMode) {
                Nav.KEYS -> if (dir != null || isOk) {
                    if (!webView.hasFocus()) webView.requestFocus()
                    return webView.dispatchKeyEvent(event) || true
                }
                Nav.FOCUS -> {
                    if (dir != null) {
                        if (down) jsNav(dir)
                        return true
                    }
                    if (isOk) {
                        okWithHold(event) { _, _ -> jsNav("ok") }
                        return true
                    }
                }
                Nav.POINTER -> if (isOk) {
                    okWithHold(event) { d, u ->
                        cursor.onKey(d)
                        cursor.onKey(u)
                    }
                    return true
                }
            }
        }

        if (cursor.onKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun sendKeyToPage(code: Int) {
        if (!webView.hasFocus()) webView.requestFocus()
        val t = SystemClock.uptimeMillis()
        webView.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        webView.dispatchKeyEvent(KeyEvent(t, t + 30, KeyEvent.ACTION_UP, code, 0))
    }

    private val backHeld = Runnable {
        backLongFired = true
        openSwitcher()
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
        if (!isHome(webView.url)) {
            open(homeToLoad())
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBackPress < 2000) finish()
        else {
            lastBackPress = now
            toast("Press Back again to exit")
        }
    }

    private fun navigate(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*").matches(t) -> t
            !t.contains(' ') && t.indexOf('.') > 0 -> "https://$t"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
        }
        if (inVideoMode()) exitFullscreen()
        webView.requestFocus()
        open(url)
    }

    // ============================================= remote: highlight, pointer or site keys

    /**
     * FOCUS: TV-style highlight that jumps between items (page script section 7).
     * POINTER: the on-screen mouse pointer. KEYS: the page drives itself (YouTube's TV interface).
     */
    private enum class Nav { POINTER, FOCUS, KEYS }

    private var navMode = Nav.POINTER
    private var appsArmedUntil = 0L
    private var okHoldFired = false
    private var okDown: KeyEvent? = null

    private fun navModeFor(url: String?): Nav = when {
        prefs.youtubeTv && YouTubeTv.isTvUrl(url) -> Nav.KEYS
        !prefs.highlightNav || prefs.usesPointer(Domains.hostOf(url)) -> Nav.POINTER
        else -> Nav.FOCUS
    }

    private fun setNavMode(m: Nav) {
        navMode = m
        applyCursorVisibility()
    }

    private fun applyCursorVisibility() {
        // During fullscreen video the pointer (shown with up/down) reaches the player's own controls.
        val pointer = navMode == Nav.POINTER || inVideoMode()
        cursor.visibility = if (pointer && !switcher.isShowing) View.VISIBLE else View.INVISIBLE
    }

    private fun jsNav(cmd: String) {
        val fn = prefs.bridgeName + "_nav"
        webView.evaluateJavascript("(function(){var f=window['$fn'];return f?f('$cmd'):'absent';})()") { res ->
            if (res != null && res.contains("absent") && navMode == Nav.FOCUS) {
                // The page script isn't running on this page: use the pointer here instead.
                setNavMode(Nav.POINTER)
                cursor.wake()
            }
        }
    }

    /** Hold OK: switch this site between the highlight and the pointer (remembered per site). */
    private fun toggleRemoteStyle() {
        val host = pageHost
        val site = if (host.isEmpty()) "this page" else Domains.registrable(host)
        when (navMode) {
            Nav.FOCUS -> {
                prefs.setUsesPointer(host, true)
                jsNav("reset")
                setNavMode(Nav.POINTER)
                cursor.wake()
                toast("Pointer on $site · hold OK for the highlight again")
            }
            Nav.POINTER -> {
                if (!prefs.highlightNav) {
                    toast("Highlight is off · turn it on in Settings")
                    return
                }
                prefs.setUsesPointer(host, false)
                val fn = prefs.bridgeName + "_nav"
                webView.evaluateJavascript("typeof window['$fn']") { type ->
                    if (type != null && type.contains("function")) setNavMode(Nav.FOCUS) else webView.reload()
                }
                toast("Highlight on $site · hold OK for the pointer")
            }
            Nav.KEYS -> Unit
        }
    }

    /** OK with a hold: a short press runs [tap]; holding it switches highlight/pointer. */
    private fun okWithHold(event: KeyEvent, tap: (KeyEvent, KeyEvent) -> Unit) {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) {
                okHoldFired = false
                okDown = KeyEvent(event)
                ui.removeCallbacks(okHeld)
                ui.postDelayed(okHeld, OK_HOLD_MS)
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            ui.removeCallbacks(okHeld)
            val d = okDown
            okDown = null
            if (!okHoldFired && d != null) tap(d, event)
            okHoldFired = false
        }
    }

    private val okHeld = Runnable {
        okHoldFired = true
        toggleRemoteStyle()
    }

    /** The highlight was pushed past the page's top or left edge: offer the Apps button. */
    private fun armAppsButton() {
        appsArmedUntil = SystemClock.uptimeMillis() + 3_000
        peekAppsButton(3_000)
        appsButton.isPressed = true
        ui.postDelayed({ if (!appsArmed()) appsButton.isPressed = false }, 3_050)
    }

    private fun appsArmed() = SystemClock.uptimeMillis() < appsArmedUntil

    private fun disarmApps() {
        appsArmedUntil = 0
        appsButton.isPressed = false
    }

    /** Page coordinates as fractions of the visible page -> a real tap/hover at that spot. */
    private fun pagePoint(spec: String): Pair<Float, Float>? {
        val p = spec.split(',')
        val fx = p.getOrNull(0)?.toFloatOrNull() ?: return null
        val fy = p.getOrNull(1)?.toFloatOrNull() ?: return null
        if (fx !in -0.01f..1.01f || fy !in -0.01f..1.01f) return null
        val r = rectInRoot(webView)
        return Pair(r.left + fx * r.width(), r.top + fy * r.height())
    }

    // ==================================================================== cursor host

    private fun rectInRoot(v: View): Rect {
        val r = Rect()
        v.getDrawingRect(r)
        root.offsetDescendantRectToMyCoords(v, r)
        return r
    }

    override fun cursorClick(x: Float, y: Float) {
        // The page only gets keyboard input (TV keyboard, phone remote app) while it has focus.
        if (customView == null && !webView.hasFocus() && rectInRoot(webHolder).contains(x.toInt(), y.toInt())) {
            webView.requestFocus()
        }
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
        if (appsCorner(x, y)) peekAppsButton(2_500)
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
        webView.reload()
    }

    private fun showSettings() {
        val host = pageHost
        val items = ArrayList<Pair<String, () -> Unit>>()
        items += "Ad blocking: ${onOff(prefs.adblock)}" to {
            prefs.adblock = !prefs.adblock
            webView.reload()
        }
        if (host.isNotEmpty()) {
            val site = Domains.registrable(host)
            items += (if (prefs.isPaused(host)) "Resume blocking on $site" else "Pause blocking on $site") to { toggleSitePause() }
        }
        items += "DRM check (on this site)" to { showDrmCheck() }
        items += "Playback log (Prime, JioHotstar, SonyLIV)" to { showPlaybackLog() }
        items += "Allow debugging from PC: ${onOff(webDebug)}" to {
            webDebug = !webDebug
            WebView.setWebContentsDebuggingEnabled(webDebug)
            toast(
                if (webDebug) "A PC with Android's debugging tool can now inspect pages. Off again when myTv restarts."
                else "Debugging from PC is off",
            )
        }
        items += "JioHotstar copy protection: ${if (prefs.hotstarDrm == "laptop") "laptop-like" else "basic (TV's real level)"}" to {
            prefs.hotstarDrm = if (prefs.hotstarDrm == "laptop") "basic" else "laptop"
            toast(if (prefs.hotstarDrm == "laptop") "JioHotstar: reports a laptop's level" else "JioHotstar: reports the TV's real level")
            if (Platforms.forUrl(webView.url)?.id == "hs") webView.reload()
        }
        items += "Auto fullscreen video: ${onOff(prefs.autoFullscreen)}" to {
            prefs.autoFullscreen = !prefs.autoFullscreen
            webView.reload()
        }
        items += "Avoid AV1 codec (smoother on older sticks): ${onOff(prefs.avoidAv1)}" to {
            prefs.avoidAv1 = !prefs.avoidAv1
            webView.reload()
        }
        items += "YouTube: TV interface ${onOff(prefs.youtubeTv)}" to {
            prefs.youtubeTv = !prefs.youtubeTv
            toast(if (prefs.youtubeTv) "YouTube opens in its TV interface" else "YouTube opens as the desktop site")
            val onYouTube = Platforms.forUrl(webView.url)?.id == "yt"
            if (onYouTube) open(if (prefs.youtubeTv) YouTubeTv.URL else "https://www.youtube.com/")
        }
        items += "Remote: ${if (prefs.highlightNav) "highlight (TV style)" else "pointer"}" to {
            prefs.highlightNav = !prefs.highlightNav
            toast(if (prefs.highlightNav) "Remote moves a highlight · hold OK for the pointer" else "Remote moves a pointer")
            setNavMode(navModeFor(webView.url))
            webView.reload()
        }
        items += "Page size: ${prefs.pageZoom}%" to { choosePageSize() }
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
        items += "Check for updates (you have ${updater.currentVersion})" to { checkForUpdate(manual = true) }
        items += "About & diagnostics" to { showAbout() }

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("myTv")
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    private fun choosePageSize() {
        val sizes = intArrayOf(100, 125, 150, 175)
        val labels = sizes.map { s ->
            when (s) {
                100 -> "100%  (laptop size, most items)"
                150 -> "150%  (default, TV size)"
                175 -> "175%  (largest, fewest items)"
                else -> "$s%"
            }
        }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Page size")
            .setSingleChoiceItems(labels, sizes.indexOf(prefs.pageZoom)) { d, which ->
                prefs.pageZoom = sizes[which]
                d.dismiss()
                webView.reload()
            }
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
        jsCmd("fsstate") { res -> showAbout(res?.trim('"') ?: "unknown") }
    }

    private fun showAbout(fullscreenApi: String) {
        persistBlockedCount()
        val wvPkg = try { WebViewCompat.getCurrentWebViewPackage(this) } catch (_: Exception) { null }
        val text = buildString {
            val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "?" }
            append("myTv $version\n\n")
            append("Ads & trackers blocked: ${prefs.totalBlocked}\n\n")
            append("Filters: ${filters.status}\n\n")
            append("WebView: ${wvPkg?.packageName ?: "unknown"} ${wvPkg?.versionName ?: ""}\n")
            append("Chrome version reported: $chromeMajor\n")
            append("Early script injection: ${if (docStartScript) "supported" else "NOT supported (YouTube blocking weaker; update Android System WebView)"}\n")
            append("Client-hint spoofing: ${if (uaMetadataNative) "native" else "JavaScript fallback"}\n")
            append("Fullscreen on this page: $fullscreenApi\n")
            append("\nDRM (copy protection used by Prime, JioHotstar, SonyLIV)\n")
            append(try { DrmCheck.device() } catch (e: Exception) { "TV check failed: ${e.message}\n" })
            append("What web pages get: Settings → DRM check, on a streaming site\n")
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("About myTv")
            .setMessage(text)
            .setPositiveButton("OK", null)
            .show()
    }

    /**
     * Short DRM screen for the open site: what web pages are given first (the part that decides
     * whether Prime/JioHotstar/SonyLIV can play), then what the TV itself has.
     */
    private fun showDrmCheck() {
        val tv = try { DrmCheck.device() } catch (e: Exception) { "TV check failed: ${e.message}\n" }
        if (pageHost.isEmpty()) {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("DRM check")
                .setMessage("Run this on a streaming site: open JioHotstar (or Prime Video, SonyLIV), then ⚙ Settings → DRM check.\n\nThe TV itself:\n$tv")
                .setPositiveButton("Open JioHotstar") { _, _ -> Platforms.all.firstOrNull { it.id == "hs" }?.let { openPlatform(it) } }
                .setNegativeButton("Close", null)
                .show()
            return
        }
        val site = Domains.registrable(pageHost)
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("DRM check on $site")
            .setMessage("Asking the page… (a few seconds)\n\nThe TV itself:\n$tv")
            .setPositiveButton("OK", null)
            .show()
        // Asked inside the open page, the way a streaming site asks.
        webView.evaluateJavascript(DrmCheck.PROBE_JS, null)
        val started = SystemClock.uptimeMillis()
        fun poll() {
            webView.evaluateJavascript(DrmCheck.POLL_JS) { res ->
                val s = try { org.json.JSONArray("[$res]").optString(0) } catch (_: Exception) { "" }
                val finished = s.startsWith("D:")
                val timedOut = SystemClock.uptimeMillis() - started > 10_000
                if (finished || timedOut) {
                    val lines = s.drop(2).ifBlank { "no answer from the page" }
                    val note = if (finished) "" else "\n(no answer after 10 s)"
                    if (dialog.isShowing) dialog.setMessage("Web pages in myTv:\n$lines$note\n\nThe TV itself:\n$tv")
                } else {
                    ui.postDelayed({ poll() }, 400)
                }
            }
        }
        ui.postDelayed({ poll() }, 400)
    }

    /**
     * What the page script noted about copy protection on Prime, JioHotstar and SonyLIV, oldest
     * first. Made to be photographed after a show fails to start.
     */
    private fun showPlaybackLog() {
        val mode = if (prefs.hotstarDrm == "laptop") "laptop-like" else "basic"
        val body = PlaybackLog.text().ifEmpty {
            "Nothing yet. Open Prime Video, JioHotstar or SonyLIV, start a show, then come back here."
        }
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "?" }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Playback log · myTv $version · JioHotstar: $mode")
            .setMessage(body)
            .setPositiveButton("OK", null)
            .setNeutralButton("Clear") { _, _ ->
                PlaybackLog.clear()
                toast("Playback log cleared")
            }
            .show()
    }

    companion object {
        private const val BACK_HOLD_MS = 650L
        private const val OK_HOLD_MS = 700L
    }
}
