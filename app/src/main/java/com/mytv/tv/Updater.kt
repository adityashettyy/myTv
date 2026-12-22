package com.mytv.tv

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Self-update from the app's GitHub releases. Checks at most once every 30 days (or when asked),
 * and never downloads or installs anything without the user saying yes. Android then shows its
 * own install screen too. Updates only install over this app if they carry the same signature.
 */
class Updater(private val activity: Activity, private val prefs: Prefs) {

    class Release(val version: String, val notes: String, val apkUrl: String, val size: Long, val sha256: String?)

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "updater") }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var checking = false

    val currentVersion: String =
        try { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "0" } catch (_: Exception) { "0" }

    fun isDue() = System.currentTimeMillis() - prefs.lastUpdateCheck > CHECK_INTERVAL_MS

    /** A newer version the last check found (even if skipped or put off), or null. */
    fun knownNewer(): String? = prefs.latestSeenVersion.takeIf { it.isNotEmpty() && isNewer(it, currentVersion) }

    /**
     * Looks for a newer release. [onResult] runs on the main thread with the release, or null when
     * there is none (or it was skipped and [manual] is false). [onError] gets a short reason.
     */
    fun check(manual: Boolean, onResult: (Release?) -> Unit, onError: (String) -> Unit) {
        if (checking) return
        checking = true
        worker.execute {
            try {
                val r = fetchLatest()
                prefs.lastUpdateCheck = System.currentTimeMillis()
                if (r != null) prefs.latestSeenVersion = r.version
                val newer = r != null && isNewer(r.version, currentVersion)
                val show = newer && (manual || r!!.version != prefs.skippedVersion)
                main.post { onResult(if (show) r else null) }
            } catch (e: Exception) {
                main.post { onError(e.message ?: e.javaClass.simpleName) }
            } finally {
                checking = false
            }
        }
    }

    private fun fetchLatest(): Release? {
        val json = JSONObject(httpText(LATEST_API))
        val tag = json.optString("tag_name").removePrefix("v")
        if (tag.isEmpty()) return null
        val assets = json.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name") == "myTv.apk") {
                val digest = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                return Release(tag, json.optString("body").trim(), a.getString("browser_download_url"), a.optLong("size"), digest)
            }
        }
        return null
    }

    /** Downloads the APK, checks size and checksum, and hands it to Android's installer. */
    fun downloadAndInstall(r: Release, onProgress: (Int) -> Unit, onError: (String) -> Unit) {
        worker.execute {
            try {
                val dir = File(activity.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
                val file = File(dir, "myTv.apk")
                download(r.apkUrl, file) { pct -> main.post { onProgress(pct) } }
                if (r.size > 0 && file.length() != r.size) throw IOException("download incomplete")
                if (r.sha256 != null && !sha256(file).equals(r.sha256, ignoreCase = true)) throw IOException("checksum mismatch")
                install(file)
            } catch (e: Exception) {
                main.post { onError(e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private fun install(apk: File) {
        val installer = activity.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(activity.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("myTv.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(
                activity, id, Intent(ACTION_STATUS).setPackage(activity.packageName), flags,
            )
            main.post { registerStatusReceiver() }
            session.commit(pi.intentSender)
        }
    }

    private var receiver: BroadcastReceiver? = null

    private fun registerStatusReceiver() {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION")
                        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                        if (confirm != null) activity.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    PackageInstaller.STATUS_SUCCESS -> Unit // the app restarts as the new version
                    else -> {
                        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "install failed"
                        (activity as? MainActivity)?.onUpdateFailed(msg)
                    }
                }
            }
        }
        receiver = r
        ContextCompat.registerReceiver(activity, r, IntentFilter(ACTION_STATUS), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun release() {
        receiver?.let { try { activity.unregisterReceiver(it) } catch (_: Exception) {} }
        receiver = null
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "myTv-updater")
        c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        if (c.responseCode !in 200..299) {
            c.disconnect()
            throw IOException("HTTP ${c.responseCode}")
        }
        return c
    }

    private fun httpText(url: String): String {
        val c = open(url)
        try {
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun download(url: String, to: File, progress: (Int) -> Unit) {
        val c = open(url)
        try {
            val total = c.contentLength.toLong()
            var done = 0L
            var lastPct = -1
            c.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; progress(pct) }
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val LATEST_API = "https://api.github.com/repos/adityashettyy/myTv/releases/latest"
        const val RELEASES_PAGE = "https://github.com/adityashettyy/myTv/releases"
        private const val ACTION_STATUS = "com.mytv.tv.UPDATE_STATUS"
        private const val CHECK_INTERVAL_MS = 30L * 24 * 60 * 60 * 1000

        /** True when version [a] (like "0.2.0") is newer than [b]. */
        fun isNewer(a: String, b: String): Boolean {
            val pa = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            val pb = b.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(pa.size, pb.size)) {
                val x = pa.getOrElse(i) { 0 }
                val y = pb.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
