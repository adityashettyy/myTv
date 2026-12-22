package com.mytv.tv

import android.media.MediaDrm
import android.os.Build
import java.util.UUID

/**
 * DRM diagnostics for About & diagnostics. Prime Video, JioHotstar and SonyLIV protect their
 * shows with Widevine DRM. This shows what the TV itself has ([device]) and what web pages inside
 * myTv are given ([PROBE_JS], run in the open page), so a "won't play" can be traced to one side.
 * It only reads; nothing is changed.
 */
object DrmCheck {

    private val WIDEVINE = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
    private val PLAYREADY = UUID.fromString("9a04f079-9840-4286-ab92-e65be0885f95")

    /** What the TV's own DRM system reports (the same one its streaming apps use). */
    fun device(): String = buildString {
        if (!MediaDrm.isCryptoSchemeSupported(WIDEVINE)) {
            append("Widevine on the TV: not present\n")
        } else {
            var drm: MediaDrm? = null
            try {
                drm = MediaDrm(WIDEVINE)
                append("Widevine on the TV: ${prop(drm, "securityLevel")}")
                append(", version ${prop(drm, "version")}\n")
                append("Widevine for MP4 / WebM video: ")
                append(yesNo(MediaDrm.isCryptoSchemeSupported(WIDEVINE, "video/mp4")))
                append(" / ").append(yesNo(MediaDrm.isCryptoSchemeSupported(WIDEVINE, "video/webm"))).append('\n')
                if (Build.VERSION.SDK_INT >= 28) {
                    append("HDCP: ${hdcp(drm.connectedHdcpLevel)} (max ${hdcp(drm.maxHdcpLevel)})\n")
                }
            } catch (e: Exception) {
                append("Widevine on the TV: error ${e.javaClass.simpleName} ${e.message ?: ""}\n")
            } finally {
                try {
                    if (Build.VERSION.SDK_INT >= 28) drm?.close() else releaseOld(drm)
                } catch (_: Exception) {
                }
            }
        }
        append("PlayReady on the TV: ${yesNo(MediaDrm.isCryptoSchemeSupported(PLAYREADY))}\n")
    }

    @Suppress("DEPRECATION")
    private fun releaseOld(drm: MediaDrm?) = drm?.release()

    private fun prop(drm: MediaDrm, name: String) = try { drm.getPropertyString(name) } catch (_: Exception) { "?" }

    private fun yesNo(b: Boolean) = if (b) "yes" else "no"

    private fun hdcp(level: Int) = when (level) {
        1 -> "none"
        2 -> "1.x"
        3 -> "2.0"
        4 -> "2.1"
        5 -> "2.2"
        6 -> "2.3"
        Int.MAX_VALUE -> "no digital output"
        else -> "unknown"
    }

    /**
     * Started in the open page: asks the browser engine for Widevine at each security level (as
     * streaming sites do), then tries to create keys with the best one. Results collect in
     * window.__mytvDrm_o; window.__mytvDrm is 'running' until done. Answers "started".
     */
    const val PROBE_JS = """(function () {
  var K = '__mytvDrm', out = [], n = navigator;
  window[K] = 'running'; window[K + '_o'] = out;
  function done() { window[K] = 'done'; }
  var mse = window.MediaSource && MediaSource.isTypeSupported ? function (t) { try { return MediaSource.isTypeSupported(t) ? 'yes' : 'no'; } catch (e) { return '?'; } } : function () { return 'no MSE'; };
  out.push('Video formats: H.264 ' + mse('video/mp4; codecs="avc1.4d401f"') + ', HEVC ' + mse('video/mp4; codecs="hvc1.1.6.L93.B0"') + ', VP9 ' + mse('video/webm; codecs="vp9"'));
  if (!window.isSecureContext) { out.push('This page is not https: open Prime, JioHotstar or SonyLIV first, then About.'); done(); return 'started'; }
  if (!n.requestMediaKeySystemAccess) { out.push('DRM for web pages: not offered at all (no EME)'); done(); return 'started'; }
  var V = 'video/mp4; codecs="avc1.4d401f"', A = 'audio/mp4; codecs="mp4a.40.2"';
  var W = 'com.widevine.alpha';
  var tests = [[W, 'HW_SECURE_ALL'], [W, 'HW_SECURE_DECODE'], [W, 'SW_SECURE_DECODE'], [W, 'SW_SECURE_CRYPTO'], [W, ''], ['com.microsoft.playready', ''], ['org.w3.clearkey', '']];
  var i = 0, best = null;
  function name(t) { return (t[0] === W ? 'Widevine' : t[0] === 'org.w3.clearkey' ? 'ClearKey' : 'PlayReady') + (t[1] ? ' ' + t[1] : ' (any level)'); }
  function next() {
    if (i >= tests.length) return keys();
    var t = tests[i++];
    var cfg = [{ initDataTypes: ['cenc'], videoCapabilities: [{ contentType: V, robustness: t[1] }], audioCapabilities: [{ contentType: A }] }];
    try {
      n.requestMediaKeySystemAccess(t[0], cfg).then(function (a) {
        out.push(name(t) + ': yes'); if (!best && t[0] === W) best = a; next();
      }, function (e) { out.push(name(t) + ': no (' + ((e && e.name) || e) + ')'); next(); });
    } catch (e) { out.push(name(t) + ': error ' + e); next(); }
  }
  function keys() {
    if (!best) { done(); return; }
    best.createMediaKeys().then(function () { out.push('Widevine keys for web pages: created'); done(); },
      function (e) { out.push('Widevine keys for web pages: failed (' + (e && e.name) + ': ' + ((e && e.message) || '') + ')'); done(); });
  }
  next();
  return 'started';
})()"""

    /** Read back: "R:" while running or "D:" when done, then the result lines. */
    const val POLL_JS = """(function () { var K = '__mytvDrm'; return (window[K] === 'done' ? 'D:' : 'R:') + (window[K + '_o'] || []).join('\n'); })()"""
}
