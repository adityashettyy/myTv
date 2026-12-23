/*
 * myTv page bootstrap. Injected at document start into every frame.
 *
 *  1. Desktop-Chrome disguise (so OTT sites serve the same player as on a laptop)
 *  2. uBlock-Origin-compatible scriptlets (##+js(...) rules from the filter lists)
 *  3. Cosmetic filtering (specific + generic element hiding)
 *  4. YouTube ad skipper (what "YouTube ad blocker" extensions do)
 *  5. Video quality preference (1080p) and auto fullscreen
 */
(function () {
  'use strict';
  var BRIDGE = '__CV_BRIDGE__';
  var W = window;
  try {
    if (W[BRIDGE + '_on']) return;
    Object.defineProperty(W, BRIDGE + '_on', { value: true });
  } catch (e) { return; }
  var bridge = W[BRIDGE];
  if (!bridge || typeof bridge.rules !== 'function') return;
  var cfg;
  try { cfg = JSON.parse(bridge.rules(String(location.href))); } catch (e) { return; }

  var isTop = (function () { try { return W.top === W; } catch (e) { return false; } })();
  var noop = function () {};
  var JSONparse = JSON.parse;
  var JSONstringify = JSON.stringify;
  var INVALID = {};
  var ATTR = 'data-cv' + Math.random().toString(36).slice(2, 8);

  // ------------------------------------------------------------------ helpers
  function defineGetter(obj, prop, value) {
    try {
      Object.defineProperty(obj, prop, { configurable: true, enumerable: true, get: function () { return value; } });
    } catch (e) {}
  }
  function onReady(fn) {
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', fn, { once: true });
    else fn();
  }
  function addStyle(css) {
    if (!css) return null;
    var style = document.createElement('style');
    style.textContent = css;
    var attach = function () {
      var p = document.head || document.documentElement;
      if (p) { p.appendChild(style); return true; }
      return false;
    };
    if (!attach()) {
      var mo = new MutationObserver(function () { if (attach()) mo.disconnect(); });
      mo.observe(document, { childList: true, subtree: true });
    }
    return style;
  }
  function report(ev) { try { bridge.media(ev); } catch (e) {} }

  // ------------------------------------------------------ 1. desktop disguise
  if (cfg.desktop) {
    var NP = Navigator.prototype;
    defineGetter(NP, 'platform', 'Win32');
    defineGetter(NP, 'maxTouchPoints', 0);
    if (cfg.uaData) {
      var M = String(cfg.major);
      var full = M + '.0.0.0';
      var brands = [
        { brand: 'Google Chrome', version: M },
        { brand: 'Chromium', version: M },
        { brand: 'Not_A Brand', version: '24' }
      ];
      var uad = {
        brands: brands,
        mobile: false,
        platform: 'Windows',
        getHighEntropyValues: function () {
          return Promise.resolve({
            architecture: 'x86', bitness: '64', brands: brands, mobile: false, model: '',
            platform: 'Windows', platformVersion: '15.0.0', uaFullVersion: full, wow64: false,
            fullVersionList: brands.map(function (b) { return { brand: b.brand, version: b.version === '24' ? '24.0.0.0' : full }; }),
            formFactors: ['Desktop']
          });
        },
        toJSON: function () { return { brands: brands, mobile: false, platform: 'Windows' }; }
      };
      defineGetter(NP, 'userAgentData', uad);
    }
    var SP = Screen.prototype;
    defineGetter(SP, 'width', 1920);
    defineGetter(SP, 'height', 1080);
    defineGetter(SP, 'availWidth', 1920);
    defineGetter(SP, 'availHeight', 1040);
    defineGetter(SP, 'colorDepth', 24);
    defineGetter(SP, 'pixelDepth', 24);
    // The page is laid out VW px wide (1920 / page size, like a laptop's browser zoom) and the
    // pixel ratio makes up the rest, so players still see 1920 device px and choose 1080p,
    // not 540p (TV density) or 4K.
    var VW = Math.max(960, Math.min(1920, cfg.vw || 1920));
    defineGetter(W, 'devicePixelRatio', 1920 / VW);
    if (isTop) forceDesktopViewport();
  } else if (cfg.ytTv) {
    // YouTube's TV interface: look like the smart-TV browser the user agent names.
    defineGetter(Navigator.prototype, 'platform', 'Linux armv7l');
    defineGetter(Navigator.prototype, 'maxTouchPoints', 0);
  }

  function forceDesktopViewport() {
    var content = 'width=' + VW;
    var ensure = function () {
      var metas = document.querySelectorAll('meta[name="viewport"]');
      if (metas.length === 0) {
        if (!document.documentElement) return;
        var m = document.createElement('meta');
        m.name = 'viewport';
        m.content = content;
        (document.head || document.documentElement).appendChild(m);
      } else {
        for (var i = 0; i < metas.length; i++) {
          if (metas[i].getAttribute('content') !== content) metas[i].setAttribute('content', content);
        }
      }
    };
    ensure();
    var mo = new MutationObserver(function (muts) {
      for (var i = 0; i < muts.length; i++) {
        var m = muts[i];
        if (m.type === 'attributes' || (m.target && m.target.nodeName === 'HEAD')) { ensure(); return; }
        for (var j = 0; j < m.addedNodes.length; j++) {
          if (m.addedNodes[j].nodeName === 'META' || m.addedNodes[j].nodeName === 'HEAD') { ensure(); return; }
        }
      }
    });
    mo.observe(document, { childList: true, subtree: true, attributes: true, attributeFilter: ['content'] });
    W.addEventListener('load', function () { setTimeout(function () { mo.disconnect(); }, 3000); });
  }

  // --------------------------------------------------------- codec preference
  if (cfg.noAv1) {
    var isAv1 = function (t) { return /av01|\bav1\b/i.test(String(t || '')); };
    try {
      var MS = W.MediaSource;
      if (MS && MS.isTypeSupported) {
        var origSupported = MS.isTypeSupported.bind(MS);
        MS.isTypeSupported = function (t) { return isAv1(t) ? false : origSupported(t); };
      }
    } catch (e) {}
    try {
      var origCanPlay = HTMLMediaElement.prototype.canPlayType;
      HTMLMediaElement.prototype.canPlayType = function (t) { return isAv1(t) ? '' : origCanPlay.call(this, t); };
    } catch (e) {}
    try {
      var mc = navigator.mediaCapabilities;
      if (mc && mc.decodingInfo) {
        var origDecoding = mc.decodingInfo.bind(mc);
        mc.decodingInfo = function (c) {
          if (c && c.video && isAv1(c.video.contentType)) {
            return Promise.resolve({ supported: false, smooth: false, powerEfficient: false });
          }
          return origDecoding(c);
        };
      }
    } catch (e) {}
  }

  // ------------------------------------------------------------ DRM level retry
  // Only on Prime Video, JioHotstar and SonyLIV (the app decides: cfg.drmFix); never on YouTube.
  // Android's WebView gives web pages Widevine only at its basic level (SW_SECURE_CRYPTO), even on
  // TVs with hardware (L1) Widevine. A laptop's browser has the software level above it
  // (SW_SECURE_DECODE), which is what these sites ask for. When a request for that level fails,
  // ask again at the basic level, so the page gets a working answer. Requests for hardware levels
  // (HW_*) are left to fail: saying yes there made sites pick streams this TV can't decrypt.
  if (cfg.drmFix) {
    var WV = /widevine/i;
    var copy = function (o) { var r = {}; for (var k in o) r[k] = o[k]; return r; };
    var isHw = function (c) { return /^HW_/i.test(String((c && c.robustness) || '')); };
    // The software-level wishes, moved down to the basic level; null if they were all hardware.
    var basic = function (caps) {
      if (!Array.isArray(caps) || !caps.length) return caps;
      var out = [];
      for (var i = 0; i < caps.length; i++) {
        if (isHw(caps[i])) continue;
        var d = copy(caps[i]);
        if (d.robustness) d.robustness = 'SW_SECURE_CRYPTO';
        out.push(d);
      }
      return out.length ? out : null;
    };
    var relaxed = function (configs, loose) {
      var out = [];
      for (var i = 0; i < configs.length; i++) {
        var c = configs[i], d = copy(c);
        d.videoCapabilities = basic(c.videoCapabilities);
        d.audioCapabilities = basic(c.audioCapabilities);
        if (d.videoCapabilities === null || d.audioCapabilities === null) continue;
        if (loose) {
          if (d.persistentState === 'required') d.persistentState = 'optional';
          if (d.distinctiveIdentifier === 'required') d.distinctiveIdentifier = 'optional';
          if (d.sessionTypes) d.sessionTypes = ['temporary'];
        }
        out.push(d);
      }
      return out;
    };
    var levels = function (configs) {
      var l = [];
      (configs || []).forEach(function (c) {
        (c.videoCapabilities || []).concat(c.audioCapabilities || []).forEach(function (x) {
          var r = x.robustness || 'any';
          if (l.indexOf(r) < 0) l.push(r);
        });
      });
      return l.join('/') || 'any';
    };
    var ksName = function (ks) { return WV.test(ks) ? 'Widevine' : /playready/i.test(ks) ? 'PlayReady' : /clearkey/i.test(ks) ? 'ClearKey' : String(ks).slice(0, 30); };
    var saidOnce = false;
    var said = function () { if (!saidOnce) { saidOnce = true; report('drm-basic'); } };
    try {
      var NP2 = Navigator.prototype;
      var origAccess = NP2.requestMediaKeySystemAccess;
      if (origAccess) {
        NP2.requestMediaKeySystemAccess = function requestMediaKeySystemAccess(ks, configs) {
          var nav = this;
          var what = 'ask ' + ksName(ks) + ' ' + levels(configs);
          var p = origAccess.call(nav, ks, configs);
          if (!WV.test(String(ks)) || !Array.isArray(configs)) {
            return p.then(function (a) { plog(what + ': yes'); return a; },
              function (err) { plog(what + ': no (' + (err && err.name) + ')'); throw err; });
          }
          return p.then(function (a) { plog(what + ': yes'); return a; }, function (err) {
            var r1 = relaxed(configs, false);
            if (!r1.length) { plog(what + ': no (' + (err && err.name) + '), hardware level: not retried'); throw err; }
            return origAccess.call(nav, ks, r1)
              .catch(function () { return origAccess.call(nav, ks, relaxed(configs, true)); })
              .then(function (a) { plog(what + ': no, basic level: yes'); said(); return a; },
                function () { plog(what + ': no, basic level: no'); throw err; });
          });
        };
      }
    } catch (e) {}
    // Newer players ask through MediaCapabilities, with the DRM inside keySystemConfiguration.
    try {
      var mc2 = navigator.mediaCapabilities;
      if (mc2 && mc2.decodingInfo) {
        var origInfo = mc2.decodingInfo.bind(mc2);
        mc2.decodingInfo = function (c) {
          var p = origInfo(c);
          var ksc = c && c.keySystemConfiguration;
          if (!ksc) return p;
          var what = 'info ' + ksName(ksc.keySystem) + ' ' + ((ksc.video && ksc.video.robustness) || 'any');
          if (!WV.test(String(ksc.keySystem))) return p.then(function (r) { plog(what + ': ' + (r && r.supported ? 'yes' : 'no')); return r; });
          return p.then(function (r) {
            if (r && r.supported) { plog(what + ': yes'); return r; }
            if (isHw(ksc.video) || isHw(ksc.audio)) { plog(what + ': no, hardware level: not retried'); return r; }
            var c2 = copy(c), k2 = copy(ksc);
            if (k2.video) { k2.video = copy(k2.video); if (k2.video.robustness) k2.video.robustness = 'SW_SECURE_CRYPTO'; }
            if (k2.audio) { k2.audio = copy(k2.audio); if (k2.audio.robustness) k2.audio.robustness = 'SW_SECURE_CRYPTO'; }
            c2.keySystemConfiguration = k2;
            return origInfo(c2).then(function (r2) {
              plog(what + ': no, basic level: ' + (r2 && r2.supported ? 'yes' : 'no'));
              if (r2 && r2.supported) { said(); return r2; }
              return r;
            }, function () { return r; });
          });
        };
      }
    } catch (e) {}
    drmLog();
    if (cfg.hsDrm) hsDrmLevel(cfg.hsDrm === 'laptop' ? ['SW_SECURE_DECODE'] : ['SW_SECURE_CRYPTO']);
    if (cfg.hsDrm) hsHdcp();
  }

  // ------------------------------------------------------------- playback log
  // Prime, JioHotstar, SonyLIV: each copy-protection step and its result goes to the app, which
  // shows the lines in Settings → Playback log. Nothing is changed here, only noted.
  function plog(s) { try { if (bridge.plog) bridge.plog((isTop ? '' : '[frame] ') + String(s).slice(0, 240)); } catch (e) {} }

  function drmLog() {
    var short = function (u) {
      try { var x = new URL(u, location.href); return x.host + x.pathname.slice(0, 50); } catch (e) { return String(u).slice(0, 60); }
    };
    var errText = function (e) { return ((e && e.name) || 'error') + (e && e.message ? ': ' + String(e.message).slice(0, 80) : ''); };
    var wrap = function (proto, name, label, describe) {
      var orig = proto && proto[name];
      if (typeof orig !== 'function') return;
      proto[name] = function () {
        var r;
        try { r = orig.apply(this, arguments); } catch (e) { plog(label + ': failed (' + errText(e) + ')'); throw e; }
        if (r && typeof r.then === 'function') {
          var args = arguments;
          r.then(function (v) { plog(label + ': ok' + (describe ? describe(v, args) : '')); },
            function (e) { plog(label + ': failed (' + errText(e) + ')'); });
        }
        return r;
      };
    };
    plog('page ' + location.host + location.pathname.slice(0, 60));
    try {
      wrap(W.MediaKeySystemAccess && MediaKeySystemAccess.prototype, 'createMediaKeys', 'create keys');
      wrap(W.HTMLMediaElement && HTMLMediaElement.prototype, 'setMediaKeys', 'attach keys to video');
      wrap(W.MediaKeys && MediaKeys.prototype, 'setServerCertificate', 'server certificate');
      wrap(W.MediaKeys && MediaKeys.prototype, 'getStatusForPolicy', 'HDCP check', function (v, a) {
        return ' ' + ((a[0] && a[0].minHdcpVersion) || '') + ' -> ' + v;
      });
      wrap(W.MediaKeySession && MediaKeySession.prototype, 'generateRequest', 'licence request built', function (v, a) { return ' (' + a[0] + ')'; });
      wrap(W.MediaKeySession && MediaKeySession.prototype, 'update', 'licence applied');
      var origCreate = W.MediaKeys && MediaKeys.prototype.createSession;
      if (origCreate) {
        MediaKeys.prototype.createSession = function () {
          var s = origCreate.apply(this, arguments);
          plog('session ' + (arguments[0] || 'temporary'));
          try {
            s.addEventListener('message', function (e) { plog('licence message: ' + e.messageType + ', ' + (e.message ? e.message.byteLength : 0) + ' bytes'); });
            s.addEventListener('keystatuseschange', function () {
              var n = {};
              try { s.keyStatuses.forEach(function (st) { n[st] = (n[st] || 0) + 1; }); } catch (e) {}
              var t = Object.keys(n).map(function (k) { return k + (n[k] > 1 ? ' x' + n[k] : ''); }).join(', ');
              plog('key status: ' + (t || 'none'));
            });
          } catch (e) {}
          return s;
        };
      }
    } catch (e) {}

    // The video element: protected stream found, errors, start.
    var seen = {};
    var once = function (k, s) { if (!seen[k]) { seen[k] = 1; plog(s); } };
    document.addEventListener('encrypted', function (e) { once('enc' + e.initDataType, 'video is protected (' + e.initDataType + ')'); }, true);
    document.addEventListener('error', function (e) {
      var v = e.target;
      if (!(v instanceof HTMLMediaElement) || !v.error) return;
      plog('video error ' + v.error.code + (v.error.message ? ': ' + String(v.error.message).slice(0, 120) : ''));
    }, true);
    document.addEventListener('loadedmetadata', function (e) {
      var v = e.target;
      if (v instanceof HTMLVideoElement) plog('video ' + v.videoWidth + 'x' + v.videoHeight + ', ' + (isFinite(v.duration) ? Math.round(v.duration) + ' s' : 'live'));
    }, true);
    document.addEventListener('playing', function (e) {
      var v = e.target;
      if (v instanceof HTMLVideoElement) once('play' + (v.currentSrc || '').slice(0, 80), 'playing ' + v.videoWidth + 'x' + v.videoHeight);
    }, true);
    document.addEventListener('waiting', function (e) {
      if (e.target instanceof HTMLVideoElement) once('wait' + (e.target.currentSrc || '').slice(0, 80), 'video waiting for data');
    }, true);

    // The page's own errors: script errors, promise failures nobody handled, and what the site's
    // player writes to its error console (its error codes show up there).
    var what = function (x) {
      try {
        if (x == null) return String(x);
        if (typeof x !== 'object') return String(x);
        if (x instanceof Error) return x.name + ': ' + x.message;
        var o = {};
        ['code', 'category', 'severity', 'name', 'message', 'errorCode', 'error_code', 'status', 'reason'].forEach(function (k) {
          if (x[k] != null && typeof x[k] !== 'object') o[k] = x[k];
        });
        if (x.data != null) o.data = x.data;
        return JSONstringify(Object.keys(o).length ? o : x).slice(0, 200);
      } catch (e) { return Object.prototype.toString.call(x); }
    };
    W.addEventListener('error', function (e) {
      if (e && e.message && !(e.target instanceof Element)) {
        plog('script error: ' + String(e.message).slice(0, 140) + (e.filename ? ' @' + short(e.filename) + ':' + e.lineno : ''));
      }
    });
    W.addEventListener('unhandledrejection', function (e) { plog('failed, not handled: ' + what(e && e.reason)); });
    try {
      var oErr = console.error;
      console.error = function () {
        try { plog('console error: ' + Array.prototype.map.call(arguments, what).join(' ').slice(0, 220)); } catch (e) {}
        return oErr.apply(this, arguments);
      };
    } catch (e) {}

    // Requests: licences (binary POSTs), the play request, and failed stream requests.
    var INTEREST = /licen|widevine|drm|playback|\/play\/|\.mpd|\.m3u8|manifest/i;
    var isBin = function (b) { return !!b && (b instanceof ArrayBuffer || ArrayBuffer.isView(b)); };
    var note = function (method, url, body, status, answer) {
      var u = String(url || '');
      var dp = /[?&]drm_parameters=([^&]*)/.exec(u);
      var lic = method === 'POST' && isBin(body);
      // Any refused request (4xx/5xx) counts too, with the start of the server's answer.
      if (!(lic || dp || status >= 400 || INTEREST.test(u) && status === 0)) return;
      var line = (lic ? 'licence ' : '') + method + ' ' + short(u) + ' -> ' + (status === 0 ? 'network error' : status);
      if (dp) {
        try { line += ', level asked ' + JSONstringify(JSONparse(decodeURIComponent(dp[1])).widevine_security_level); } catch (e) {}
      }
      if (status >= 400 && answer) {
        answer(function (t) { plog(line + (t ? ' | ' + String(t).replace(/\s+/g, ' ').slice(0, 160) : '')); });
        return;
      }
      plog(line);
    };
    try {
      var of = W.fetch;
      if (of) {
        W.fetch = function (input, init) {
          var url = typeof input === 'string' ? input : (input && input.url) || String(input);
          var method = String((init && init.method) || (input && input.method) || 'GET').toUpperCase();
          var body = init && init.body;
          var p = of.apply(this, arguments);
          try {
            p.then(function (r) {
              note(method, url, body, r.status, function (cb) {
                try { r.clone().text().then(cb, function () { cb(''); }); } catch (e) { cb(''); }
              });
            }, function () { note(method, url, body, 0); });
          } catch (e) {}
          return p;
        };
      }
      var XP = XMLHttpRequest.prototype, oOpen = XP.open, oSend = XP.send;
      XP.open = function (m, u) { this.__mtv = [String(m).toUpperCase(), u]; return oOpen.apply(this, arguments); };
      XP.send = function (b) {
        var x = this, mu = x.__mtv;
        if (mu) try {
          x.addEventListener('loadend', function () {
            note(mu[0], mu[1], b, x.status, function (cb) {
              var t = '';
              try { if (!x.responseType || x.responseType === 'text') t = x.responseText; else if (x.responseType === 'json') t = JSONstringify(x.response); } catch (e) {}
              cb(t);
            });
          });
        } catch (e) {}
        return oSend.apply(this, arguments);
      };
    } catch (e) {}
  }

  // ------------------------------------------------- JioHotstar: the screen-protection check
  // Before it asks for a licence, Hotstar's player asks whether the screen is protected (HDCP
  // 2.2) and stops without a word unless the answer is "usable". The TV's picture goes to its
  // own built-in panel, with no cable to protect (About: "HDCP: no digital output"), but the
  // browser engine still answers "output-restricted". A laptop's browser answers "usable"; so
  // does this, on JioHotstar only. Any other answer is passed on unchanged.
  function hsHdcp() {
    var P = W.MediaKeys && MediaKeys.prototype, orig = P && P.getStatusForPolicy;
    if (typeof orig !== 'function') return;
    P.getStatusForPolicy = function (policy) {
      var r = orig.apply(this, arguments);
      if (!r || typeof r.then !== 'function') return r;
      return r.then(function (v) {
        if (v !== 'output-restricted') return v;
        plog('HDCP ' + ((policy && policy.minHdcpVersion) || '') + ': built-in screen, answered usable');
        return 'usable';
      });
    };
  }

  // ------------------------------------------------- JioHotstar: the level it asks for
  // Hotstar's player tests three Widevine levels (two hardware ones and SW_SECURE_DECODE) and
  // sends the ones that work with every play request (drm_parameters), so its servers pick the
  // stream and licence by them. The TV's browser engine has only SW_SECURE_CRYPTO, which Hotstar
  // never tests. Setting "basic" (default) reports that real level; "laptop" reports what a
  // laptop's browser reports. Both in the player's result and in the copy it keeps in storage.
  function hsDrmLevel(level) {
    var fix = function (o, depth) {
      if (!o || typeof o !== 'object' || depth > 6) return false;
      var changed = false;
      for (var k in o) {
        if (!Object.prototype.hasOwnProperty.call(o, k)) continue;
        if (k === 'widevine_security_level' && Array.isArray(o[k])) {
          if (JSONstringify(o[k]) !== JSONstringify(level)) { o[k] = level.slice(); changed = true; }
        } else if (o[k] && typeof o[k] === 'object') {
          changed = fix(o[k], depth + 1) || changed;
        }
      }
      return changed;
    };
    // A stored value: JSON, possibly JSON inside a JSON string.
    var fixText = function (t, depth) {
      if (typeof t !== 'string' || t.indexOf('widevine_security_level') < 0 || depth > 2) return null;
      var v;
      try { v = JSONparse(t); } catch (e) { return null; }
      if (typeof v === 'string') { var inner = fixText(v, depth + 1); return inner === null ? null : JSONstringify(inner); }
      return fix(v, 0) ? JSONstringify(v) : null;
    };
    try {
      var ls = W.localStorage;
      for (var i = 0; i < ls.length; i++) {
        var key = ls.key(i), val = ls.getItem(key), nv = fixText(val, 0);
        if (nv !== null) { ls.setItem(key, nv); plog('stored level replaced (' + String(key).slice(0, 30) + ')'); }
      }
    } catch (e) {}
    var inst;
    try {
      Object.defineProperty(W, 'capabilitiesInstance', {
        configurable: true,
        get: function () { return inst; },
        set: function (v) {
          inst = v;
          var get = v && v.getClientCapabilities;
          if (typeof get !== 'function' || get.__mtv) return;
          var wrapped = function () {
            return Promise.resolve(get.apply(this, arguments)).then(function (r) {
              var before = r && r.drmParameters ? JSONstringify(r.drmParameters.widevine_security_level) : '?';
              fix(r, 0);
              plog('Hotstar level ' + before + ' -> ' + JSONstringify(level));
              return r;
            });
          };
          wrapped.__mtv = 1;
          try { v.getClientCapabilities = wrapped; } catch (e) {}
        }
      });
    } catch (e) {}
    // The same correction on the play request itself, if a level arrives there another way.
    var fixUrl = function (u) {
      if (typeof u !== 'string' || u.indexOf('drm_parameters=') < 0) return u;
      return u.replace(/([?&]drm_parameters=)([^&#]*)/, function (m, p, v) {
        try {
          var o = JSONparse(decodeURIComponent(v));
          return fix(o, 0) ? p + encodeURIComponent(JSONstringify(o)) : m;
        } catch (e) { return m; }
      });
    };
    try {
      var f0 = W.fetch;
      if (f0) {
        W.fetch = function (input, init) {
          if (typeof input === 'string') input = fixUrl(input);
          else if (input && input.url && input.url.indexOf('drm_parameters=') >= 0 && W.Request) {
            try { input = new Request(fixUrl(input.url), input); } catch (e) {}
          }
          var a = [input];
          for (var j = 1; j < arguments.length; j++) a.push(arguments[j]);
          return f0.apply(this, a);
        };
      }
      var XP2 = XMLHttpRequest.prototype, o2 = XP2.open;
      XP2.open = function (m, u) {
        var a = [];
        for (var j = 0; j < arguments.length; j++) a.push(arguments[j]);
        a[1] = fixUrl(typeof u === 'string' ? u : String(u));
        return o2.apply(this, a);
      };
    } catch (e) {}
  }

  // ------------------------------------------------------------- 2. scriptlets
  var S = {};

  function patternToRegex(pattern, defaultFlags) {
    if (pattern === undefined || pattern === '') return /^/;
    var m = /^\/(.+)\/([gimsu]*)$/.exec(pattern);
    if (m) {
      try { return new RegExp(m[1], m[2] || defaultFlags || ''); } catch (e) { return /[^\s\S]/; }
    }
    return new RegExp(pattern.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), defaultFlags || '');
  }
  function needleMatcher(needle) {
    var not = false;
    needle = needle || '';
    if (needle.charAt(0) === '!') { not = true; needle = needle.slice(1); }
    var re = patternToRegex(needle);
    return function (s) { return re.test(s) !== not; };
  }
  function splitSpace(s) { return s ? String(s).trim().split(/\s+/).filter(Boolean) : []; }
  function varargs(args, from) {
    var o = {};
    for (var i = from; i + 1 < args.length; i += 2) o[args[i]] = args[i + 1];
    return o;
  }
  function parseValue(raw, trusted) {
    switch (raw) {
      case undefined: return INVALID;
      case 'undefined': return undefined;
      case 'false': return false;
      case 'true': return true;
      case 'null': return null;
      case "''": case '""': case 'emptyStr': return '';
      case 'noopFunc': return function () {};
      case 'trueFunc': return function () { return true; };
      case 'falseFunc': return function () { return false; };
      case 'throwFunc': return function () { throw new Error(); };
      case 'noopCallbackFunc': return function () { return function () {}; };
      case 'emptyArr': case '[]': return [];
      case 'emptyObj': case '{}': return {};
      case 'yes': case 'no': case 'on': case 'off': return raw;
    }
    if (/^-?\d+$/.test(raw)) {
      var n = parseInt(raw, 10);
      if (trusted || Math.abs(n) <= 0x7FFF) return n;
    }
    if (trusted) { try { return JSONparse(raw); } catch (e) { return raw; } }
    return INVALID;
  }

  // Walk "a.b.c", trapping missing links so the final property is handled as soon as it exists.
  function trapChain(owner, chain, finalize) {
    var pos = chain.indexOf('.');
    if (pos === -1) { finalize(owner, chain); return; }
    var prop = chain.slice(0, pos), rest = chain.slice(pos + 1);
    var v;
    try { v = owner[prop]; } catch (e) { return; }
    if (v !== null && (typeof v === 'object' || typeof v === 'function')) { trapChain(v, rest, finalize); return; }
    var desc = Object.getOwnPropertyDescriptor(owner, prop);
    if (desc && !desc.configurable) return;
    var stored = v;
    try {
      Object.defineProperty(owner, prop, {
        configurable: true,
        enumerable: true,
        get: function () { return stored; },
        set: function (a) {
          stored = a;
          if (a !== null && (typeof a === 'object' || typeof a === 'function')) trapChain(a, rest, finalize);
        }
      });
    } catch (e) {}
  }

  S['set-constant'] = function (chain, raw) {
    if (!chain) return;
    var value = parseValue(raw, this.trusted);
    if (value === INVALID) return;
    trapChain(W, chain, function (owner, prop) {
      var desc = Object.getOwnPropertyDescriptor(owner, prop);
      if (desc && !desc.configurable) { try { owner[prop] = value; } catch (e) {} return; }
      try {
        Object.defineProperty(owner, prop, { configurable: true, enumerable: true, get: function () { return value; }, set: noop });
      } catch (e) {}
    });
  };

  S['abort-on-property-read'] = function (chain) {
    if (!chain) return;
    trapChain(W, chain, function (owner, prop) {
      try {
        Object.defineProperty(owner, prop, {
          configurable: true,
          get: function () { throw new ReferenceError(ATTR); },
          set: noop
        });
      } catch (e) {}
    });
  };

  S['abort-on-property-write'] = function (prop) {
    if (!prop) return;
    trapChain(W, prop, function (owner, p) {
      var value = owner[p];
      try {
        Object.defineProperty(owner, p, {
          configurable: true,
          get: function () { return value; },
          set: function () { throw new ReferenceError(ATTR); }
        });
      } catch (e) {}
    });
  };

  function guardedChain(chain, shouldAbort) {
    trapChain(W, chain, function (owner, prop) {
      var desc = Object.getOwnPropertyDescriptor(owner, prop) || {};
      var value = desc.get ? undefined : owner[prop];
      var getter = desc.get, setter = desc.set;
      try {
        Object.defineProperty(owner, prop, {
          configurable: true,
          get: function () {
            if (shouldAbort()) throw new ReferenceError(ATTR);
            return getter ? getter.call(this) : value;
          },
          set: function (a) {
            if (shouldAbort()) throw new ReferenceError(ATTR);
            if (setter) setter.call(this, a); else value = a;
          }
        });
      } catch (e) {}
    });
  }

  S['abort-current-script'] = function (target, needle) {
    if (!target) return;
    var match = needle ? needleMatcher(needle) : null;
    var self = document.currentScript;
    guardedChain(target, function () {
      var e = document.currentScript;
      if (!(e instanceof HTMLScriptElement) || e === self) return false;
      if (!match) return true;
      var text = (e.src ? e.src + '\n' : '') + (e.textContent || '');
      return match(text);
    });
  };

  S['abort-on-stack-trace'] = function (chain, needle) {
    if (!chain) return;
    var match = needleMatcher(needle);
    guardedChain(chain, function () {
      var stack = '';
      try { stack = new Error().stack || ''; } catch (e) {}
      return match(stack);
    });
  };

  function wrapTimer(name, needle, delay) {
    var match = needleMatcher(needle);
    var delayNot = false, d = null;
    if (delay) {
      if (delay.charAt(0) === '!') { delayNot = true; delay = delay.slice(1); }
      d = parseInt(delay, 10);
      if (isNaN(d)) d = null;
    }
    var orig = W[name];
    W[name] = new Proxy(orig, {
      apply: function (t, th, args) {
        var s = '';
        try { s = String(args[0]); } catch (e) {}
        var delayOk = d === null ? true : ((args[1] === d) !== delayNot);
        if (match(s) && delayOk) args[0] = noop;
        return Reflect.apply(t, th, args);
      }
    });
  }
  S['no-setTimeout-if'] = function (needle, delay) { wrapTimer('setTimeout', needle, delay); };
  S['no-setInterval-if'] = function (needle, delay) { wrapTimer('setInterval', needle, delay); };

  function adjustTimer(name, needle, delay, boost) {
    var match = needleMatcher(needle);
    var dl = delay === '*' ? null : parseInt(delay || '1000', 10);
    var b = parseFloat(boost || '0.05');
    if (!isFinite(b) || b < 0.001 || b > 50) b = 0.05;
    W[name] = new Proxy(W[name], {
      apply: function (t, th, args) {
        var s = '';
        try { s = String(args[0]); } catch (e) {}
        if ((dl === null || args[1] === dl) && match(s)) args[1] = (args[1] || 0) * b;
        return Reflect.apply(t, th, args);
      }
    });
  }
  S['adjust-setTimeout'] = function (n, d, b) { adjustTimer('setTimeout', n, d, b); };
  S['adjust-setInterval'] = function (n, d, b) { adjustTimer('setInterval', n, d, b); };

  S['prevent-addEventListener'] = function (type, needle) {
    var mt = needleMatcher(type), mn = needleMatcher(needle);
    var orig = EventTarget.prototype.addEventListener;
    EventTarget.prototype.addEventListener = new Proxy(orig, {
      apply: function (t, th, args) {
        var hs = '';
        try { var h = args[1]; hs = String(typeof h === 'function' ? h : (h && h.handleEvent)); } catch (e) {}
        if (mt(String(args[0])) && mn(hs)) return undefined;
        return Reflect.apply(t, th, args);
      }
    });
  };

  // --- JSON pruning (uBO json-prune semantics: prune paths, all needle paths must exist)
  function has(o, k) { return Object.prototype.hasOwnProperty.call(o, k); }
  function findOwner(root, path, prune) {
    var owner = root, chain = path;
    for (;;) {
      if (typeof owner !== 'object' || owner === null) return false;
      var pos = chain.indexOf('.');
      if (pos === -1) {
        if (!prune) return has(owner, chain);
        var modified = false;
        if (chain === '*') {
          for (var k in owner) { if (has(owner, k)) { delete owner[k]; modified = true; } }
        } else if (has(owner, chain)) {
          delete owner[chain];
          modified = true;
        }
        return modified;
      }
      var prop = chain.slice(0, pos), next = chain.slice(pos + 1);
      if (prop === '[-]' && Array.isArray(owner)) {
        // Remove whole array entries in which the rest of the path exists.
        var removed = false;
        for (var ri = owner.length - 1; ri >= 0; ri--) {
          if (findOwner(owner[ri], next, false)) {
            if (!prune) return true;
            owner.splice(ri, 1);
            removed = true;
          }
        }
        return removed;
      }
      if ((prop === '[]' && Array.isArray(owner)) || prop === '*') {
        var found = false, keys = Object.keys(owner);
        for (var i = 0; i < keys.length; i++) {
          if (findOwner(owner[keys[i]], next, prune)) { found = true; if (!prune) return true; }
        }
        return found;
      }
      if (!has(owner, prop)) return false;
      owner = owner[prop];
      chain = next;
    }
  }
  function pruneObj(obj, prunePaths, needlePaths) {
    if (!obj || typeof obj !== 'object' || prunePaths.length === 0) return obj;
    for (var i = 0; i < needlePaths.length; i++) if (!findOwner(obj, needlePaths[i], false)) return obj;
    for (var j = 0; j < prunePaths.length; j++) findOwner(obj, prunePaths[j], true);
    return obj;
  }
  function pruneText(text, pp, np) {
    try {
      var o = JSONparse(text);
      return JSONstringify(pruneObj(o, pp, np));
    } catch (e) { return text; }
  }

  S['json-prune'] = function (prune, needles) {
    var pp = splitSpace(prune), np = splitSpace(needles);
    JSON.parse = new Proxy(JSON.parse, {
      apply: function (t, th, args) { return pruneObj(Reflect.apply(t, th, args), pp, np); }
    });
    try {
      Response.prototype.json = new Proxy(Response.prototype.json, {
        apply: function (t, th, args) {
          return Reflect.apply(t, th, args).then(function (o) { return pruneObj(o, pp, np); });
        }
      });
    } catch (e) {}
  };

  // --- fetch / XHR response rewriting
  function requestDetails(args) {
    var input = args[0], init = args[1] || {};
    var d = { url: '', method: 'GET' };
    if (typeof input === 'string' || (W.URL && input instanceof URL)) d.url = String(input);
    else if (input && typeof input === 'object') { d.url = String(input.url || ''); d.method = input.method || 'GET'; }
    if (init.method) d.method = String(init.method);
    for (var k in init) if (typeof init[k] === 'string' && !(k in d)) d[k] = init[k];
    return d;
  }
  function propsMatcher(str) {
    if (!str || str === '*') return function () { return true; };
    var conds = [];
    String(str).split(/\s+/).forEach(function (tok) {
      if (!tok) return;
      var key = 'url', val = tok, i = tok.indexOf(':');
      if (i > 0 && /^[a-zA-Z]+$/.test(tok.slice(0, i)) && !/^(https?|wss?|blob|data)$/i.test(tok.slice(0, i))) {
        key = tok.slice(0, i);
        val = tok.slice(i + 1);
      }
      conds.push({ key: key, re: patternToRegex(val) });
    });
    return function (d) {
      for (var i = 0; i < conds.length; i++) {
        var v = d[conds[i].key];
        if (v === undefined || !conds[i].re.test(String(v))) return false;
      }
      return true;
    };
  }
  function hookFetchResponse(test, transform) {
    if (!W.fetch) return;
    W.fetch = new Proxy(W.fetch, {
      apply: function (t, th, args) {
        var d = requestDetails(args);
        var p = Reflect.apply(t, th, args);
        if (!test(d)) return p;
        return p.then(function (resp) {
          return resp.clone().text().then(function (text) {
            var out = transform(text);
            if (out === text) return resp;
            var r = new Response(out, { status: resp.status, statusText: resp.statusText, headers: resp.headers });
            try {
              Object.defineProperties(r, {
                url: { value: resp.url }, type: { value: resp.type }, redirected: { value: resp.redirected }
              });
            } catch (e) {}
            return r;
          }).catch(function () { return resp; });
        });
      }
    });
  }
  function hookXhrResponse(test, transformText, transformObj) {
    var X = W.XMLHttpRequest;
    if (!X) return;
    var state = new WeakMap();
    W.XMLHttpRequest = class extends X {
      open(method, url) {
        state.set(this, { details: { method: String(method), url: String(url) }, done: false, out: undefined });
        return super.open.apply(this, arguments);
      }
      get response() {
        var r = super.response;
        var st = state.get(this);
        if (!st || this.readyState !== 4 || !test(st.details)) return r;
        if (st.done) return st.out;
        var t = this.responseType;
        var out = r;
        if (t === '' || t === 'text') out = transformText(r);
        else if (t === 'json' && transformObj) out = transformObj(r);
        st.done = true;
        st.out = out;
        return out;
      }
      get responseText() {
        var t = this.responseType;
        if (t !== '' && t !== 'text') return super.responseText;
        var st = state.get(this);
        if (!st || this.readyState !== 4 || !test(st.details)) return super.responseText;
        return this.response;
      }
    };
  }

  S['json-prune-fetch-response'] = function (prune, needles) {
    var extra = varargs(arguments, 2);
    var pp = splitSpace(prune), np = splitSpace(needles);
    hookFetchResponse(propsMatcher(extra.propsToMatch), function (text) { return pruneText(text, pp, np); });
  };
  S['json-prune-xhr-response'] = function (prune, needles) {
    var extra = varargs(arguments, 2);
    var pp = splitSpace(prune), np = splitSpace(needles);
    hookXhrResponse(propsMatcher(extra.propsToMatch),
      function (text) { return pruneText(text, pp, np); },
      function (obj) { return pruneObj(obj, pp, np); });
  };
  S['trusted-replace-fetch-response'] = function (pattern, replacement, props) {
    if (!pattern) return;
    var re = pattern === '*' ? /[\s\S]*/ : patternToRegex(pattern, 'gms');
    hookFetchResponse(propsMatcher(props), function (text) { return text.replace(re, replacement || ''); });
  };
  S['trusted-replace-xhr-response'] = function (pattern, replacement, props) {
    if (!pattern) return;
    var re = pattern === '*' ? /[\s\S]*/ : patternToRegex(pattern, 'gms');
    hookXhrResponse(propsMatcher(props), function (text) {
      return typeof text === 'string' ? text.replace(re, replacement || '') : text;
    }, null);
  };

  S['prevent-fetch'] = function (props, body) {
    var match = propsMatcher(props);
    if (!W.fetch) return;
    W.fetch = new Proxy(W.fetch, {
      apply: function (t, th, args) {
        if (!match(requestDetails(args))) return Reflect.apply(t, th, args);
        var text = body === 'emptyObj' ? '{}' : body === 'emptyArr' ? '[]' : '';
        return Promise.resolve(new Response(text, { status: 200, statusText: 'OK' }));
      }
    });
  };
  S['prevent-xhr'] = function (props, body) {
    var match = propsMatcher(props);
    var X = W.XMLHttpRequest;
    if (!X) return;
    var blocked = new WeakMap();
    W.XMLHttpRequest = class extends X {
      open(method, url) {
        if (match({ method: String(method), url: String(url) })) blocked.set(this, true);
        return super.open.apply(this, arguments);
      }
      send() {
        if (!blocked.get(this)) return super.send.apply(this, arguments);
        var self = this;
        var text = body === 'emptyObj' ? '{}' : body === 'emptyArr' ? '[]' : '';
        try {
          Object.defineProperties(this, {
            readyState: { value: 4, configurable: true },
            status: { value: 200, configurable: true },
            statusText: { value: 'OK', configurable: true },
            response: { value: this.responseType === 'json' ? JSONparse(text || 'null') : text, configurable: true },
            responseText: { value: text, configurable: true }
          });
        } catch (e) {}
        setTimeout(function () {
          ['readystatechange', 'load', 'loadend'].forEach(function (n) { self.dispatchEvent(new Event(n)); });
        }, 1);
      }
    };
  };

  // --- DOM scriptlets
  function domRepeat(run) {
    onReady(function () {
      run();
      var t = 0;
      var mo = new MutationObserver(function () {
        if (!t) t = setTimeout(function () { t = 0; run(); }, 100);
      });
      mo.observe(document.documentElement, { childList: true, subtree: true });
    });
  }
  S['remove-attr'] = function (attrs, selector) {
    if (!attrs) return;
    var list = attrs.split(/\s*\|\s*/);
    var sel = selector || list.map(function (a) { return '[' + a + ']'; }).join(',');
    domRepeat(function () {
      try {
        document.querySelectorAll(sel).forEach(function (el) { list.forEach(function (a) { el.removeAttribute(a); }); });
      } catch (e) {}
    });
  };
  S['remove-class'] = function (classes, selector) {
    if (!classes) return;
    var list = classes.split(/\s*\|\s*/);
    var sel = selector || list.map(function (c) { return '.' + c; }).join(',');
    domRepeat(function () {
      try {
        document.querySelectorAll(sel).forEach(function (el) { list.forEach(function (c) { el.classList.remove(c); }); });
      } catch (e) {}
    });
  };
  S['set-attr'] = function (selector, attr, value) {
    if (!selector || !attr) return;
    domRepeat(function () {
      try {
        document.querySelectorAll(selector).forEach(function (el) {
          if (el.getAttribute(attr) !== (value || '')) el.setAttribute(attr, value || '');
        });
      } catch (e) {}
    });
  };
  function observeNodes(nodeName, handle) {
    var name = String(nodeName || '').toLowerCase();
    var reName = /^\/.+\/[a-z]*$/.test(name) ? patternToRegex(nodeName) : null;
    var nameOk = function (n) {
      var nn = n.nodeName.toLowerCase();
      return reName ? reName.test(nn) : nn === name;
    };
    var mo = new MutationObserver(function (muts) {
      for (var i = 0; i < muts.length; i++) {
        var added = muts[i].addedNodes;
        for (var j = 0; j < added.length; j++) if (nameOk(added[j])) handle(added[j]);
      }
    });
    mo.observe(document, { childList: true, subtree: true });
    W.addEventListener('load', function () { setTimeout(function () { mo.disconnect(); }, 5000); });
  }
  S['remove-node-text'] = function (nodeName, pattern) {
    var re = patternToRegex(pattern);
    observeNodes(nodeName, function (n) { if (re.test(n.textContent)) n.textContent = ''; });
  };
  S['trusted-replace-node-text'] = function (nodeName, pattern, replacement) {
    var extra = varargs(arguments, 3);
    var re = patternToRegex(pattern, 'gms');
    var cond = extra.condition ? patternToRegex(extra.condition) : null;
    var excl = extra.excludes ? patternToRegex(extra.excludes) : null;
    var remaining = parseInt(extra.sedCount || '0', 10) || 0;
    var limited = remaining > 0;
    observeNodes(nodeName, function (n) {
      if (limited && remaining <= 0) return;
      var text = n.textContent;
      if (cond && !cond.test(text)) return;
      if (excl && excl.test(text)) return;
      re.lastIndex = 0;
      var out = text.replace(re, replacement || '');
      if (out === text) return;
      n.textContent = out;
      remaining--;
    });
  };

  // YouTube grabs a pristine fetch() from a fresh iframe; hand it our hooked one instead.
  S['trusted-prevent-dom-bypass'] = function (methodPath, targetProp) {
    if (!methodPath || !targetProp) return;
    var i = methodPath.lastIndexOf('.');
    var owner = W;
    methodPath.slice(0, i).split('.').forEach(function (k) { if (owner) owner = owner[k]; });
    var method = methodPath.slice(i + 1);
    if (!owner || typeof owner[method] !== 'function') return;
    var copy = function (cw) {
      var parts = targetProp.split('.');
      var src = W, dst = cw;
      for (var k = 0; k < parts.length - 1; k++) {
        src = src[parts[k]];
        dst = dst[parts[k]];
        if (!src || !dst) return;
      }
      var last = parts[parts.length - 1];
      try {
        Object.defineProperty(dst, last, { value: src[last], configurable: true, writable: true });
      } catch (e) {
        try { dst[last] = src[last]; } catch (e2) {}
      }
    };
    owner[method] = new Proxy(owner[method], {
      apply: function (t, th, args) {
        var node = args[0], frames = [];
        if (node instanceof HTMLIFrameElement) frames = [node];
        else if (node && node.nodeType === 1 && node.querySelectorAll) frames = node.querySelectorAll('iframe');
        var r = Reflect.apply(t, th, args);
        for (var f = 0; f < frames.length; f++) {
          try { var cw = frames[f].contentWindow; if (cw) copy(cw); } catch (e) {}
        }
        return r;
      }
    });
  };

  // --- uBO "JSONPath" object editing (used by trusted-edit-inbound-object)
  //   path steps: .name  ..name (descendant)  .* / [*]  [n]  ["name"]  [?filter]  [?!filter]
  //   filters:    [?.a.b]  [?.a=="x"]  [?.a*="x"]  [?.a^="x"]  [?.a$="x"]  [?.a=/re/]  [?.a!=1]
  //   edits:      path+={json}  path=json  path=repl({"regex":"..","replacement":".."})  (none = delete)
  function compileJsonEdit(src) {
    var depth = 0, quote = '', assignAt = -1;
    for (var i = 0; i < src.length; i++) {
      var c = src[i];
      if (quote) { if (c === '\\') { i++; continue; } if (c === quote) quote = ''; continue; }
      if (c === '"' || c === "'") { quote = c; continue; }
      if (c === '[') depth++;
      else if (c === ']') depth--;
      else if (c === '=' && depth === 0) { assignAt = i; break; }
    }
    var pathStr = src, op = 'delete', rhs = '';
    if (assignAt >= 0) {
      if (src[assignAt - 1] === '+') { op = 'merge'; pathStr = src.slice(0, assignAt - 1); }
      else { op = 'set'; pathStr = src.slice(0, assignAt); }
      rhs = src.slice(assignAt + 1).trim();
    }
    var steps = parsePath(pathStr.trim());
    if (!steps) return null;
    var value, replRe = null, replWith = '';
    try {
      if (op === 'set' && /^repl\(/.test(rhs) && rhs.charAt(rhs.length - 1) === ')') {
        op = 'repl';
        var spec = JSONparse(rhs.slice(5, -1));
        // In JSON "\b" is a backspace; filter authors mean the regex word boundary.
        replRe = toRegex(String(spec.regex).replace(/\u0008/g, '\\b'), '');
        replWith = spec.replacement || '';
      } else if (op !== 'delete') {
        value = JSONparse(rhs);
      }
    } catch (e) { return null; }
    return {
      select: function (root) { return evalSteps([{ v: root, p: null, k: null }], steps); },
      apply: function (nodes) {
        for (var n = 0; n < nodes.length; n++) {
          var node = nodes[n];
          if (op === 'merge') {
            if (node.v && typeof node.v === 'object') {
              var src2 = JSONparse(JSONstringify(value));
              for (var key in src2) node.v[key] = src2[key];
            }
          } else if (op === 'set') {
            if (node.p) node.p[node.k] = JSONparse(JSONstringify(value));
          } else if (op === 'repl') {
            if (node.p && typeof node.v === 'string') { replRe.lastIndex = 0; node.p[node.k] = node.v.replace(replRe, replWith); }
          } else if (node.p) {
            if (Array.isArray(node.p)) node.p.splice(node.k, 1); else delete node.p[node.k];
          }
        }
      }
    };
  }
  function toRegex(s, defFlags) {
    var m = /^\/(.+)\/([gimsu]*)$/.exec(String(s));
    return m ? new RegExp(m[1], m[2] || defFlags) : new RegExp(String(s), defFlags);
  }
  function parsePath(s) {
    var steps = [], i = 0;
    while (i < s.length) {
      if (s.startsWith('..', i)) {
        i += 2;
        var m1 = /^[^.[\]]+/.exec(s.slice(i));
        if (!m1) return null;
        steps.push({ t: 'desc', k: m1[0] });
        i += m1[0].length;
      } else if (s[i] === '.') {
        i++;
        var m2 = /^[^.[\]]+/.exec(s.slice(i));
        if (!m2) return null;
        steps.push(m2[0] === '*' ? { t: 'all' } : { t: 'child', k: m2[0] });
        i += m2[0].length;
      } else if (s[i] === '[') {
        var end = matchBracket(s, i);
        if (end < 0) return null;
        var inner = s.slice(i + 1, end);
        i = end + 1;
        if (inner.charAt(0) === '?') {
          var f = parseFilter(inner.slice(1));
          if (!f) return null;
          steps.push({ t: 'filter', f: f });
        } else if (inner === '*') {
          steps.push({ t: 'all' });
        } else if (/^-?\d+$/.test(inner)) {
          steps.push({ t: 'index', n: parseInt(inner, 10) });
        } else if (/^(["']).*\1$/.test(inner)) {
          steps.push({ t: 'child', k: inner.slice(1, -1) });
        } else {
          return null;
        }
      } else {
        var m3 = /^[^.[\]]+/.exec(s.slice(i));
        if (!m3) return null;
        steps.push({ t: 'child', k: m3[0] });
        i += m3[0].length;
      }
    }
    return steps;
  }
  function matchBracket(s, start) {
    var depth = 0, quote = '';
    for (var i = start; i < s.length; i++) {
      var c = s[i];
      if (quote) { if (c === '\\') { i++; continue; } if (c === quote) quote = ''; continue; }
      if (c === '"' || c === "'") quote = c;
      else if (c === '[') depth++;
      else if (c === ']') { depth--; if (depth === 0) return i; }
    }
    return -1;
  }
  function parseFilter(expr) {
    var negate = false;
    if (expr.charAt(0) === '!') { negate = true; expr = expr.slice(1); }
    var m = /^((?:\.\.?[^.[\]=!*^$<>~]+|\[\d+\])+)\s*(==|!=|\*=|\^=|\$=|<=|>=|<|>|=)?\s*([\s\S]*)$/.exec(expr);
    if (!m) return null;
    var steps = parsePath(m[1]);
    if (!steps) return null;
    var op = m[2] || '', raw = m[3], val;
    if (op) {
      if (op === '=') {
        try { val = toRegex(raw, ''); } catch (e) { return null; }
      } else {
        try { val = JSONparse(raw); } catch (e) { val = raw; }
      }
    }
    return function (v) {
      var hits = evalSteps([{ v: v, p: null, k: null }], steps);
      var ok = false;
      for (var h = 0; h < hits.length && !ok; h++) {
        var x = hits[h].v;
        switch (op) {
          case '': ok = true; break;
          case '==': ok = x === val; break;
          case '!=': ok = x !== val; break;
          case '*=': ok = typeof x === 'string' && x.indexOf(val) >= 0; break;
          case '^=': ok = typeof x === 'string' && x.indexOf(val) === 0; break;
          case '$=': ok = typeof x === 'string' && x.slice(-String(val).length) === String(val); break;
          case '<': ok = x < val; break;
          case '>': ok = x > val; break;
          case '<=': ok = x <= val; break;
          case '>=': ok = x >= val; break;
          case '=': ok = val.test(String(x)); break;
        }
      }
      return ok !== negate;
    };
  }
  function evalSteps(nodes, steps) {
    for (var s = 0; s < steps.length && nodes.length; s++) {
      var st = steps[s], out = [];
      for (var n = 0; n < nodes.length; n++) {
        var v = nodes[n].v;
        if (st.t === 'filter') { if (st.f(v)) out.push(nodes[n]); continue; }
        if (v === null || typeof v !== 'object') continue;
        if (st.t === 'child') {
          if (has(v, st.k)) out.push({ v: v[st.k], p: v, k: st.k });
        } else if (st.t === 'index') {
          if (Array.isArray(v)) {
            var ix = st.n < 0 ? v.length + st.n : st.n;
            if (ix >= 0 && ix < v.length) out.push({ v: v[ix], p: v, k: ix });
          }
        } else if (st.t === 'all') {
          Object.keys(v).forEach(function (k) { out.push({ v: v[k], p: v, k: k }); });
        } else if (st.t === 'desc') {
          collectDesc(v, st.k, out, 0);
        }
      }
      nodes = out;
    }
    return nodes;
  }
  function collectDesc(v, key, out, depth) {
    if (v === null || typeof v !== 'object' || depth > 32) return;
    var keys = Object.keys(v);
    for (var i = 0; i < keys.length; i++) {
      var k = keys[i];
      if (k === key) out.push({ v: v[k], p: v, k: k });
      collectDesc(v[k], key, out, depth + 1);
    }
  }

  S['trusted-edit-inbound-object'] = function (chain, argPos, jsonq) {
    if (!chain || !jsonq) return;
    var pos = parseInt(argPos, 10) || 0;
    var q = compileJsonEdit(jsonq);
    if (!q) return;
    trapChain(W, chain, function (owner, prop) {
      var fn = owner[prop];
      if (typeof fn !== 'function') return;
      owner[prop] = new Proxy(fn, {
        apply: function (t, th, args) {
          var a = args[pos];
          if (a && typeof a === 'object') {
            try {
              if (q.select(a).length) {
                var clone = JSONparse(JSONstringify(a));
                q.apply(q.select(clone));
                args[pos] = clone;
              }
            } catch (e) {}
          }
          return Reflect.apply(t, th, args);
        }
      });
    });
  };
  S['trusted-edit-outbound-object'] = function (chain, jsonq) {
    if (!chain || !jsonq) return;
    var q = compileJsonEdit(jsonq);
    if (!q) return;
    trapChain(W, chain, function (owner, prop) {
      var fn = owner[prop];
      if (typeof fn !== 'function') return;
      owner[prop] = new Proxy(fn, {
        apply: function (t, th, args) {
          var r = Reflect.apply(t, th, args);
          if (r && typeof r === 'object') { try { q.apply(q.select(r)); } catch (e) {} }
          return r;
        }
      });
    });
  };

  // --- misc scriptlets
  function storageSet(store, key, value, trusted) {
    if (!key) return;
    try {
      if (value === '$remove$') { store.removeItem(key); return; }
      var allowed = { 'undefined': 1, 'false': 1, 'true': 1, 'null': 1, '': 1, 'emptyArr': 1, 'emptyObj': 1, 'yes': 1, 'no': 1, 'on': 1, 'off': 1 };
      if (!trusted && !has(allowed, value) && !/^\d+$/.test(value)) return;
      var v = value === 'emptyArr' ? '[]' : value === 'emptyObj' ? '{}' : value;
      store.setItem(key, v);
    } catch (e) {}
  }
  S['set-local-storage-item'] = function (k, v) { storageSet(W.localStorage, k, v, this.trusted); };
  S['set-session-storage-item'] = function (k, v) { storageSet(W.sessionStorage, k, v, this.trusted); };
  S['set-cookie'] = function (name, value, path) {
    if (!name) return;
    try {
      document.cookie = encodeURIComponent(name) + '=' + encodeURIComponent(value || '') + '; path=' + (path || '/');
    } catch (e) {}
  };
  S['no-window-open-if'] = function (needle) {
    var match = needleMatcher(needle);
    W.open = new Proxy(W.open, {
      apply: function (t, th, args) {
        if (match(String(args[0] || ''))) return null;
        return Reflect.apply(t, th, args);
      }
    });
  };
  S['noeval-if'] = function (needle) {
    var match = needleMatcher(needle);
    W.eval = new Proxy(W.eval, {
      apply: function (t, th, args) {
        if (match(String(args[0]))) return undefined;
        return Reflect.apply(t, th, args);
      }
    });
  };

  var ALIASES = {
    'set': 'set-constant', 'trusted-set-constant': 'set-constant', 'trusted-set': 'set-constant',
    'aopr': 'abort-on-property-read', 'aopw': 'abort-on-property-write',
    'acs': 'abort-current-script', 'acis': 'abort-current-script', 'abort-current-inline-script': 'abort-current-script',
    'aost': 'abort-on-stack-trace',
    'nostif': 'no-setTimeout-if', 'prevent-setTimeout': 'no-setTimeout-if', 'setTimeout-defuser': 'no-setTimeout-if',
    'nosiif': 'no-setInterval-if', 'prevent-setInterval': 'no-setInterval-if', 'setInterval-defuser': 'no-setInterval-if',
    'nano-stb': 'adjust-setTimeout', 'nano-setTimeout-booster': 'adjust-setTimeout',
    'nano-sib': 'adjust-setInterval', 'nano-setInterval-booster': 'adjust-setInterval',
    'aeld': 'prevent-addEventListener', 'addEventListener-defuser': 'prevent-addEventListener',
    'no-fetch-if': 'prevent-fetch', 'no-xhr-if': 'prevent-xhr',
    'ra': 'remove-attr', 'rc': 'remove-class',
    'nowoif': 'no-window-open-if', 'prevent-window-open': 'no-window-open-if', 'window.open-defuser': 'no-window-open-if',
    'rmnt': 'remove-node-text', 'rpnt': 'trusted-replace-node-text', 'replace-node-text': 'trusted-replace-node-text',
    'trusted-rpnt': 'trusted-replace-node-text',
    'trusted-set-local-storage-item': 'set-local-storage-item',
    'trusted-set-session-storage-item': 'set-session-storage-item',
    'trusted-set-cookie': 'set-cookie',
    'prevent-eval-if': 'noeval-if',
    'trusted-rpfr': 'trusted-replace-fetch-response', 'trusted-rpxr': 'trusted-replace-xhr-response'
  };

  function runScriptlet(name, args) {
    name = String(name).replace(/\.js$/, '');
    var key = ALIASES[name] || name;
    var fn = S[key];
    if (!fn) return;
    fn.apply({ trusted: name.indexOf('trusted-') === 0 }, args);
  }

  if (cfg.scriptlets) {
    for (var si = 0; si < cfg.scriptlets.length; si++) {
      var sc = cfg.scriptlets[si];
      try { runScriptlet(sc[0], sc.slice(1)); } catch (e) {}
    }
  }

  // ---------------------------------------------------- 3. cosmetic filtering
  if (cfg.css) addStyle(cfg.css);
  if (cfg.generic && typeof bridge.generic === 'function') genericHiding();

  function genericHiding() {
    var seen = new Set(), pending = [], style = null, css = '', timer = 0;
    var push = function (k) {
      if (seen.size > 6000 || seen.has(k)) return;
      seen.add(k);
      pending.push(k);
    };
    var visit = function (el) {
      if (el.id) push('#' + el.id);
      var cl = el.classList;
      if (cl) for (var i = 0; i < cl.length; i++) push('.' + cl[i]);
    };
    var collect = function (root) {
      if (root.nodeType !== 1) return;
      visit(root);
      var els = root.querySelectorAll('[id],[class]');
      for (var i = 0; i < els.length && i < 3000; i++) visit(els[i]);
    };
    var flush = function () {
      timer = 0;
      if (!pending.length) return;
      var batch = pending;
      pending = [];
      var out = '';
      try { out = bridge.generic(String(location.href), JSONstringify(batch)); } catch (e) {}
      if (!out) return;
      css += out;
      if (!style) style = addStyle(css); else style.textContent = css;
    };
    onReady(function () {
      if (document.documentElement) collect(document.documentElement);
      flush();
      var mo = new MutationObserver(function (muts) {
        for (var i = 0; i < muts.length; i++) {
          var added = muts[i].addedNodes;
          for (var j = 0; j < added.length; j++) collect(added[j]);
        }
        if (pending.length && !timer) timer = setTimeout(flush, 400);
      });
      mo.observe(document.documentElement, { childList: true, subtree: true });
    });
  }

  // --------------------------------------------------------- 4. YouTube
  if (cfg.yt && isTop) youtube();

  // YouTube's TV interface "exits" by closing its window: go back to myTv's home instead.
  if (cfg.ytTv && isTop) {
    try {
      W.close = function () { report('yttv-exit'); };
    } catch (e) {}
  }

  function youtube() {
    if (cfg.hd) {
      try {
        var now = Date.now();
        localStorage.setItem('yt-player-quality', JSONstringify({
          data: JSONstringify({ quality: 1080, previousQuality: 1080 }),
          expiration: now + 30 * 86400000,
          creation: now
        }));
      } catch (e) {}
    }
    var wasAd = false, savedMuted = false, lastQualityKey = '';
    var SKIP = '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .ytp-ad-skip-button-slot button';
    setInterval(function () {
      // #movie_player on the desktop site; the TV interface uses the same player core.
      var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
      if (!player) return;
      var video = player.querySelector('video.html5-main-video') || player.querySelector('video');
      var ad = cfg.ytAds && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));
      if (ad && video) {
        if (!wasAd) { wasAd = true; savedMuted = video.muted; }
        video.muted = true;
        var skip = player.querySelector(SKIP);
        if (skip) skip.click();
        if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.3) {
          try { video.currentTime = video.duration - 0.1; } catch (e) {}
        }
        try { video.playbackRate = 16; } catch (e) {}
      } else if (wasAd && video) {
        wasAd = false;
        video.muted = savedMuted;
        try { video.playbackRate = 1; } catch (e) {}
      }
      if (cfg.ytAds) {
        var close = document.querySelector('.ytp-ad-overlay-close-button');
        if (close) close.click();
        var enforcement = document.querySelector('ytd-enforcement-message-view-model');
        if (enforcement) {
          var dlg = enforcement.closest('tp-yt-paper-dialog') || enforcement;
          dlg.remove();
          var backdrop = document.querySelector('tp-yt-iron-overlay-backdrop');
          if (backdrop) backdrop.remove();
          if (video && video.paused) video.play().catch(noop);
        }
      }
      if (cfg.hd && !ad) ytQuality(player);
    }, 300);

    function ytQuality(player) {
      if (typeof player.getAvailableQualityLevels !== 'function') return;
      var levels = player.getAvailableQualityLevels() || [];
      if (!levels.length) return;
      var vd = player.getVideoData ? player.getVideoData() : null;
      var key = ((vd && vd.video_id) || '') + ':' + levels.join(',');
      if (key === lastQualityKey) return;
      var order = ['hd1080', 'hd720', 'large', 'medium', 'small', 'tiny'];
      var target = null;
      for (var i = 0; i < order.length; i++) if (levels.indexOf(order[i]) >= 0) { target = order[i]; break; }
      if (!target) return;
      try {
        if (player.setPlaybackQualityRange) player.setPlaybackQualityRange(target, target);
        if (player.setPlaybackQuality) player.setPlaybackQuality(target);
      } catch (e) {}
      lastQualityKey = key;
    }
  }

  // ------------------------------------------- 5a. generic player quality hooks
  if (cfg.hd) playerHooks();

  function trapGlobal(name, cb) {
    var cur = W[name];
    if (cur) { try { cb(cur); } catch (e) {} return; }
    try {
      Object.defineProperty(W, name, {
        configurable: true,
        enumerable: true,
        get: function () { return cur; },
        set: function (v) { cur = v; try { cb(v); } catch (e) {} }
      });
    } catch (e) {}
  }

  function playerHooks() {
    // hls.js: start at a high bandwidth estimate and cap at <= 1080p.
    trapGlobal('Hls', function (Hls) {
      if (!Hls || !Hls.prototype || Hls.prototype[ATTR]) return;
      Object.defineProperty(Hls.prototype, ATTR, { value: true });
      try {
        var dc = Hls.DefaultConfig;
        if (dc) { dc.abrEwmaDefaultEstimate = 2e7; dc.capLevelToPlayerSize = false; }
      } catch (e) {}
      var load = Hls.prototype.loadSource;
      if (!load) return;
      Hls.prototype.loadSource = function () {
        var hls = this;
        try {
          hls.on(Hls.Events.MANIFEST_PARSED, function (ev, data) {
            var levels = (data && data.levels) || hls.levels || [];
            var cap = -1, best = -1;
            for (var i = 0; i < levels.length; i++) {
              var h = levels[i].height || 0;
              if (h <= 1080 && h >= best) { best = h; cap = i; }
            }
            if (cap >= 0) hls.autoLevelCapping = cap;
          });
        } catch (e) {}
        return load.apply(this, arguments);
      };
    });
    // Shaka Player: high initial bandwidth estimate and a 1080p ceiling.
    trapGlobal('shaka', function (shaka) {
      var patch = function () {
        var P = shaka && shaka.Player;
        if (!P || !P.prototype) return false;
        if (P.prototype[ATTR]) return true;
        Object.defineProperty(P.prototype, ATTR, { value: true });
        var load = P.prototype.load;
        P.prototype.load = function () {
          try { this.configure({ abr: { defaultBandwidthEstimate: 2e7, restrictions: { maxHeight: 1080 } } }); } catch (e) {}
          return load.apply(this, arguments);
        };
        return true;
      };
      if (!patch()) {
        var tries = 0;
        var t = setInterval(function () { if (patch() || ++tries > 40) clearInterval(t); }, 250);
      }
    });
  }

  // ------------------------------------- 5b. fullscreen, keep-awake, remote control
  var pseudoEl = null, pseudoStyle = null, lastBeat = 0;
  var fsDone = {};

  function isMainVideo(v) {
    if (!(v instanceof HTMLVideoElement) || v.muted) return false;
    var longEnough = !isFinite(v.duration) || v.duration > 45;
    var r = v.getBoundingClientRect();
    return longEnough && r.width * r.height > W.innerWidth * W.innerHeight * 0.12;
  }

  document.addEventListener('playing', function (e) {
    var v = e.target;
    if (!isMainVideo(v)) return;
    lastBeat = Date.now();
    report('playing');
    if (cfg.fs) wantFullscreen(v);
  }, true);
  document.addEventListener('timeupdate', function (e) {
    var v = e.target;
    if (v instanceof HTMLVideoElement && !v.paused && Date.now() - lastBeat > 20000 && isMainVideo(v)) {
      lastBeat = Date.now();
      report('playing');
    }
  }, true);
  ['pause', 'ended'].forEach(function (n) {
    document.addEventListener(n, function (e) { if (isMainVideo(e.target)) report('paused'); }, true);
  });
  document.addEventListener('fullscreenchange', function () {
    report(document.fullscreenElement ? 'fs-on' : (pseudoEl ? 'fs-on' : 'fs-off'));
  });

  function videoKey(v) { return (v.currentSrc || v.src || '') + '|' + Math.round(v.duration || 0); }

  // The browser only allows fullscreen right after a key press or click. When playback starts on
  // its own, ask the app to send a harmless key press first ('want-fs'); it then calls
  // fullscreen-go, so the site's own fullscreen player opens, exactly as after a click.
  var pendingFs = null;
  function wantFullscreen(v) {
    var key = videoKey(v);
    if (fsDone[key]) return;
    fsDone[key] = true;
    if (document.fullscreenElement || pseudoEl) return;
    enterFullscreen(v, isTop ? askAppForGesture : null);
  }

  function askAppForGesture(v) {
    pendingFs = v;
    report('want-fs');
    // No answer from the app: settle for CSS fullscreen.
    setTimeout(function () {
      if (pendingFs === v) { pendingFs = null; pseudoFullscreen(v); }
    }, 1500);
  }

  // Tries the browser's real fullscreen; if refused, runs onRefused (or the CSS fallback).
  function enterFullscreen(v, onRefused) {
    if (document.fullscreenElement || pseudoEl) return;
    var refused = function () {
      if (document.fullscreenElement || pseudoEl) return;
      if (onRefused) onRefused(v);
      else if (isTop) pseudoFullscreen(v);
    };
    var target = playerContainer(v);
    var p = null;
    try { p = target.requestFullscreen ? target.requestFullscreen({ navigationUI: 'hide' }) : null; } catch (e) { p = null; }
    if (p && p.catch) p.catch(refused);
    else setTimeout(function () { if (!document.fullscreenElement) refused(); }, 300);
  }

  function playerContainer(v) {
    if (cfg.yt) {
      var mp = document.getElementById('movie_player');
      if (mp && mp.contains(v)) return mp;
    }
    var el = v, r = v.getBoundingClientRect();
    for (var i = 0; i < 6 && el.parentElement && el.parentElement !== document.body; i++) {
      var pr = el.parentElement.getBoundingClientRect();
      if (pr.width > r.width * 1.15 || pr.height > r.height * 1.3) break;
      el = el.parentElement;
    }
    return el;
  }

  // Fullscreen without a user gesture is refused by the browser, so fall back to CSS fullscreen.
  // Everything except the video is hidden, and the video's ancestors lose the transforms and
  // filters that would otherwise trap a position:fixed element inside the page layout.
  var pseudoWatch = 0;
  function pseudoFullscreen(v) {
    pseudoEl = v;
    v.setAttribute(ATTR, '');
    var up = function (n) {
      if (n.parentElement) return n.parentElement;
      var rn = n.getRootNode && n.getRootNode();
      return rn && rn.host ? rn.host : null;
    };
    for (var a = up(v); a; a = up(a)) a.setAttribute(ATTR + '-up', '');
    document.documentElement.setAttribute(ATTR + '-root', '');
    var vroot = v.getRootNode && v.getRootNode();
    if (vroot && vroot !== document && vroot.host && !vroot[ATTR]) {
      // Player inside a shadow root: the page style can't reach it there.
      vroot[ATTR] = 1;
      var ss = document.createElement('style');
      ss.textContent = '[' + ATTR + ']{position:fixed!important;left:0!important;top:0!important;width:100vw!important;' +
        'height:100vh!important;max-width:none!important;max-height:none!important;margin:0!important;transform:none!important;' +
        'z-index:2147483647!important;background:#000!important;object-fit:contain!important;visibility:visible!important}' +
        '[' + ATTR + '-up]{transform:none!important;filter:none!important;contain:none!important;will-change:auto!important}';
      try { vroot.appendChild(ss); } catch (e) {}
    }
    if (!pseudoStyle) {
      var R = 'html[' + ATTR + '-root]';
      pseudoStyle = addStyle(
        '[' + ATTR + ']{position:fixed!important;left:0!important;top:0!important;right:auto!important;bottom:auto!important;' +
        'width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;' +
        'min-width:0!important;min-height:0!important;margin:0!important;padding:0!important;border:0!important;' +
        'z-index:2147483647!important;background:#000!important;object-fit:contain!important;transform:none!important;' +
        'visibility:visible!important;opacity:1!important;clip-path:none!important;filter:none!important}' +
        '[' + ATTR + '-up]{transform:none!important;filter:none!important;backdrop-filter:none!important;' +
        'perspective:none!important;contain:none!important;will-change:auto!important;clip-path:none!important;' +
        '-webkit-mask:none!important;mask:none!important;opacity:1!important}' +
        R + '{background:#000!important;overflow:hidden!important}' +
        R + ' body{overflow:hidden!important;background:#000!important}' +
        R + ' body *:not([' + ATTR + ']){visibility:hidden!important}'
      );
    }
    clearInterval(pseudoWatch);
    pseudoWatch = setInterval(function () {
      // The site replaced its player: leave fullscreen instead of showing a black screen.
      if (pseudoEl && !pseudoEl.isConnected) exitPseudo();
    }, 2000);
    report('fs-on');
  }
  function exitPseudo() {
    if (!pseudoEl) return;
    clearInterval(pseudoWatch);
    pseudoEl.removeAttribute(ATTR);
    var ups = document.querySelectorAll('[' + ATTR + '-up]');
    for (var i = 0; i < ups.length; i++) ups[i].removeAttribute(ATTR + '-up');
    document.documentElement.removeAttribute(ATTR + '-root');
    pseudoEl = null;
    report('fs-off');
  }

  function activeVideo() {
    if (pseudoEl) return pseudoEl;
    var fe = document.fullscreenElement;
    if (fe) {
      var fv = fe.tagName === 'VIDEO' ? fe : fe.querySelector('video');
      if (fv) return fv;
    }
    var vids = document.querySelectorAll('video'), best = null, bestA = 0;
    for (var i = 0; i < vids.length; i++) {
      var r = vids[i].getBoundingClientRect();
      var a = r.width * r.height * (vids[i].paused ? 1 : 2);
      if (a > bestA) { best = vids[i]; bestA = a; }
    }
    return best;
  }

  if (isTop) {
    try {
      Object.defineProperty(W, BRIDGE + '_cmd', {
        value: function (cmd) {
          if (cmd === 'exitfs') {
            var v0 = activeVideo();
            if (v0) fsDone[videoKey(v0)] = true;
            if (document.fullscreenElement) { document.exitFullscreen().catch(noop); return 'native'; }
            if (pseudoEl) { exitPseudo(); return 'pseudo'; }
            return 'none';
          }
          if (cmd === 'fullscreen-go') {
            var pv = pendingFs || activeVideo();
            pendingFs = null;
            if (pv) enterFullscreen(pv, null);
            return pv ? 'ok' : 'novideo';
          }
          if (cmd === 'fsstate') return document.fullscreenEnabled ? 'enabled' : 'disabled';
          var v = activeVideo();
          if (!v) return 'novideo';
          if (cmd === 'playpause') { if (v.paused) v.play().catch(noop); else v.pause(); }
          else if (cmd === 'play') v.play().catch(noop);
          else if (cmd === 'pause') v.pause();
          else if (cmd === 'fullscreen') { fsDone[videoKey(v)] = true; enterFullscreen(v, null); }
          else if (cmd === 'state') {
            return { t: v.currentTime, d: isFinite(v.duration) ? v.duration : -1, paused: v.paused };
          }
          else if (cmd.indexOf('seekto:') === 0) {
            var to = parseFloat(cmd.slice(7));
            if (isFinite(to)) v.currentTime = Math.max(0, isFinite(v.duration) ? Math.min(v.duration - 0.5, to) : to);
          }
          else if (cmd.indexOf('seek:') === 0) {
            var d = parseFloat(cmd.slice(5));
            if (isFinite(v.duration)) v.currentTime = Math.max(0, Math.min(v.duration - 0.5, v.currentTime + d));
            else v.currentTime = Math.max(0, v.currentTime + d);
          }
          return 'ok';
        }
      });
    } catch (e) {}

    // A video is being watched (with sound, big on the screen or fullscreen): the app then gives
    // the remote to the video, like a TV app. Muted previews and trailers don't count. Not on
    // YouTube, whose TV interface has its own remote handling.
    if (!/(^|\.)youtube\.com$/.test(location.hostname)) {
      var bigOn = false;
      setInterval(function () {
        var v = activeVideo(), on = false;
        if (v && v.readyState > 0 && !v.muted && (v.currentTime > 0 || !v.paused)) {
          var fe = document.fullscreenElement;
          if (pseudoEl === v || (fe && (fe === v || fe.contains(v)))) on = true;
          else {
            var r = v.getBoundingClientRect();
            var w = Math.min(r.right, W.innerWidth) - Math.max(r.left, 0);
            var h = Math.min(r.bottom, W.innerHeight) - Math.max(r.top, 0);
            on = w > 0 && h > 0 && w * h >= W.innerWidth * W.innerHeight * 0.6;
          }
        }
        if (on !== bigOn) { bigOn = on; report(on ? 'vbig-on' : 'vbig-off'); }
      }, 600);
    }
  }

  // ------------------------------------------------- 6. typing into web text fields
  // On a TV the keyboard often won't open for a web page's text field, and the phone remote
  // app's keyboard types into nothing. So a tap on a text field opens the app's own text box,
  // which both keyboards work with, and the text is then written back into the field.
  var FRAME_ID = Math.random().toString(36).slice(2, 10);
  var TEXT_TYPES = { text: 1, search: 1, email: 1, password: 1, tel: 1, url: 1, number: 1 };
  var MSG = BRIDGE + '_txt';
  var lastTap = 0, lastAsk = 0, editSeq = 0, editEls = {};

  function deepTarget(e) {
    var p = e.composedPath && e.composedPath();
    return (p && p[0]) || e.target;
  }
  function deepActive() {
    var a = document.activeElement;
    while (a && a.shadowRoot && a.shadowRoot.activeElement) a = a.shadowRoot.activeElement;
    return a;
  }
  function textKind(el) {
    if (!el || el.nodeType !== 1 || el.disabled || el.readOnly) return null;
    if (el.tagName === 'INPUT') return Object.prototype.hasOwnProperty.call(TEXT_TYPES, el.type) ? 'input' : null;
    if (el.tagName === 'TEXTAREA') return 'textarea';
    if (el.isContentEditable) return 'ce';
    return null;
  }
  function fieldLabel(el) {
    var t = el.getAttribute('aria-label') || el.getAttribute('placeholder') || '';
    try { if (!t && el.labels && el.labels[0]) t = el.labels[0].textContent; } catch (e) {}
    if (!t) {
      var by = el.getAttribute('aria-labelledby');
      var lb = by && document.getElementById(by.split(' ')[0]);
      if (lb) t = lb.textContent;
    }
    if (!t) t = el.name || '';
    return String(t).replace(/\s+/g, ' ').trim().slice(0, 80);
  }
  function nextField(el) {
    if (!el.form) return null;
    var list = el.form.querySelectorAll('input,textarea'), seen = false;
    for (var i = 0; i < list.length; i++) {
      var f = list[i];
      if (f === el) { seen = true; continue; }
      if (seen && textKind(f) && !f.value && f.getClientRects().length) return f;
    }
    return null;
  }
  function askText(el, force) {
    var kind = textKind(el);
    if (!kind) return;
    var now = Date.now();
    if (!force && now - lastAsk < 700) return;
    lastAsk = now;
    if (kind === 'ce') { report('edit-ce'); return; }
    var id = FRAME_ID + '.' + (++editSeq);
    editEls = {};
    editEls[id] = el;
    try {
      bridge.edit(JSONstringify({
        id: id, origin: location.origin, kind: kind, type: el.type || '',
        mode: (el.getAttribute('inputmode') || '').toLowerCase(),
        value: String(el.value || ''), label: fieldLabel(el),
        max: el.maxLength > 0 ? el.maxLength : 0, next: !!nextField(el)
      }));
    } catch (e) {}
  }

  function tapped(e) { if (e.isTrusted) lastTap = Date.now(); }
  document.addEventListener('pointerdown', tapped, true);
  document.addEventListener('touchstart', tapped, { capture: true, passive: true });
  document.addEventListener('focusin', function (e) {
    // Only after a tap: fields a page focuses by itself on load don't pop up the text box.
    if (Date.now() - lastTap < 1500) askText(deepTarget(e));
  }, true);
  document.addEventListener('click', function (e) {
    if (!e.isTrusted) return;
    var el = deepTarget(e);
    if (textKind(el) && el === deepActive()) askText(el);
  }, true);

  function enterEvent(type) {
    var ev = new KeyboardEvent(type, { key: 'Enter', code: 'Enter', bubbles: true, cancelable: true, composed: true });
    try {
      Object.defineProperty(ev, 'keyCode', { get: function () { return 13; } });
      Object.defineProperty(ev, 'which', { get: function () { return 13; } });
      Object.defineProperty(ev, 'charCode', { get: function () { return type === 'keypress' ? 13 : 0; } });
    } catch (e) {}
    return ev;
  }
  function pressEnter(el) {
    var handled = !el.dispatchEvent(enterEvent('keydown'));
    handled = !el.dispatchEvent(enterEvent('keypress')) || handled;
    el.dispatchEvent(enterEvent('keyup'));
    if (!handled && el.form && el.tagName !== 'TEXTAREA') {
      try { if (el.form.requestSubmit) el.form.requestSubmit(); else el.form.submit(); } catch (e) {}
    }
  }

  function applyText(d) {
    var el = d && editEls[d.id];
    if (!el) return false;
    editEls = {};
    var text = String(d.text == null ? '' : d.text);
    try { el.focus({ preventScroll: true }); } catch (e) {}
    try { if (el.select) el.select(); } catch (e) {}
    // execCommand types like a real keyboard, so React/Angular forms see the change.
    try {
      if (text) document.execCommand('insertText', false, text);
      else document.execCommand('delete', false);
    } catch (e) {}
    if (el.value !== text) {
      var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      try { Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, text); } catch (e) { el.value = text; }
      el.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
    }
    el.dispatchEvent(new Event('change', { bubbles: true }));
    if (d.next) {
      var n = nextField(el);
      if (n) {
        try { n.focus(); } catch (e) {}
        setTimeout(function () { askText(n, true); }, 250);
        return true;
      }
    }
    if (d.submit) pressEnter(el);
    return true;
  }

  W.addEventListener('message', function (e) {
    var d = e.data;
    if (!d || typeof d !== 'object' || d[MSG] !== 1) return;
    try { if (e.source !== W.top) return; } catch (x) { return; }
    applyText(d);
  });

  if (isTop) {
    try {
      Object.defineProperty(W, BRIDGE + '_text', {
        value: function (json) {
          var d;
          try { d = JSONparse(json); } catch (e) { return; }
          if (applyText(d)) return;
          // The field is in a frame: post only to frames of the field's own origin.
          if (!d.origin || d.origin === 'null') return;
          d[MSG] = 1;
          (function walk(win, depth) {
            if (depth > 6) return;
            var n = 0;
            try { n = win.length; } catch (e) {}
            for (var i = 0; i < n; i++) {
              var f = null;
              try { f = win[i]; } catch (e) {}
              if (!f) continue;
              try { f.postMessage(d, d.origin); } catch (e) {}
              walk(f, depth + 1);
            }
          })(W, 0);
        }
      });
    } catch (e) {}
  }

  // ------------------------------------------- 7. TV remote: highlight navigation
  // Like a TV app: the remote's arrows move a highlight between links, buttons and tiles, and OK
  // taps the highlighted item for real (through the app), so the site reacts exactly as to a
  // click. The highlighted item also gets a real hover, which reveals the site's own row arrows
  // and previews. The app calls window[BRIDGE + '_nav']('up' | 'down' | 'left' | 'right' | 'ok').
  if (isTop && cfg.nav === 'focus') tvNav();

  // JioHotstar: a closed pop-up can stay in the page, faded out, with an invisible cover that
  // takes every tap. While it stays faded, taps go through it; once it shows again, they don't.
  if (isTop && /(^|\.)hotstar\.com$/.test(location.hostname)) {
    (function () {
      var GONE = ATTR + '-gone', since = 0;
      addStyle('[' + GONE + ']{pointer-events:none!important}');
      setInterval(function () {
        var o = document.querySelector('[data-testid="modalOverlay"]'), top = null;
        for (var a = o; a && a !== document.body; a = a.parentElement) {
          if (parseFloat(getComputedStyle(a).opacity) < 0.05) top = a;
        }
        var marked = document.querySelectorAll('[' + GONE + ']');
        for (var i = 0; i < marked.length; i++) if (marked[i] !== top) marked[i].removeAttribute(GONE);
        if (!top) { since = 0; return; }
        if (!since) since = Date.now();
        if (Date.now() - since > 1200) top.setAttribute(GONE, '');
      }, 600);
    })();
  }

  // JioHotstar, Prime Video: many TVs can run only one video decoder at a time. These sites take a
  // trailer or a preview off the page without unloading it, and it keeps the decoder: the show
  // that starts next then fails to decode (Android: "Unable to instantiate codec"), or plays only
  // the ad. A video that stays off the page for a moment is unloaded, which frees the decoder; so is
  // a small preview playing muted while a big video is on screen. Videos that are only being set
  // up off the page (never shown yet), and hidden ones (a show waiting behind its ad), are left alone.
  if (isTop && /(^|\.)(hotstar|primevideo)\.com$/.test(location.hostname)) freeDecoder();

  function freeDecoder() {
    var seen = [], M = W.HTMLMediaElement && W.HTMLMediaElement.prototype;
    if (!M) return;
    function note(v) {
      if (!v || v.tagName !== 'VIDEO') return;
      for (var i = 0; i < seen.length; i++) if (seen[i].v === v) return;
      seen.push({ v: v, shown: false, away: 0 });
    }
    try {
      var d = Object.getOwnPropertyDescriptor(M, 'src');
      if (d && d.set && d.configurable) {
        Object.defineProperty(M, 'src', { configurable: true, enumerable: d.enumerable, get: d.get,
          set: function (val) { note(this); return d.set.call(this, val); } });
      }
      var oPlay = M.play;
      M.play = function () { note(this); return oPlay.apply(this, arguments); };
    } catch (e) {}
    function unload(v, why) {
      plog('freed the video decoder: ' + why);
      try { v.pause(); } catch (e) {}
      try { if (v.srcObject) v.srcObject = null; } catch (e) {}
      try { Element.prototype.removeAttribute.call(v, 'src'); v.load(); } catch (e) {}
    }
    function area(v) { var r = v.getBoundingClientRect(); return r.width * r.height; }
    setInterval(function () {
      var vs = document.querySelectorAll('video'), screen = W.innerWidth * W.innerHeight, big = null;
      for (var i = 0; i < vs.length; i++) {
        note(vs[i]);
        if (vs[i].readyState > 0 && (vs[i] === document.fullscreenElement || area(vs[i]) > screen * 0.6)) big = vs[i];
      }
      for (var j = seen.length - 1; j >= 0; j--) {
        var s = seen[j], v = s.v;
        if (v.isConnected) {
          s.shown = true; s.away = 0;
          if (big && v !== big && v.readyState > 0 && v.muted && !v.paused && area(v) > 0 && area(v) < screen * 0.4 &&
            !(document.fullscreenElement && document.fullscreenElement.contains(v))) {
            unload(v, 'a small preview while a big video plays');
          }
          continue;
        }
        if (!s.shown) continue;
        // Off the page: gone for good after two checks in a row (a video moved elsewhere comes back sooner).
        if (++s.away < 2) continue;
        if (v.readyState > 0 || v.currentSrc || v.srcObject) unload(v, 'a video taken off the page was still loaded');
        seen.splice(j, 1);
      }
      if (seen.length > 60) seen.splice(0, seen.length - 60);
    }, 500);
  }

  function tvNav() {
    var SEL = 'a[href],button,input:not([type="hidden"]),select,textarea,summary,[role="button"],[role="link"],' +
      '[role="tab"],[role="menuitem"],[role="option"],[role="checkbox"],[role="switch"],[role="gridcell"],' +
      '[tabindex]:not([tabindex="-1"]),[onclick]';
    var RING = ATTR + '-ring';
    var cur = null, ring = null, ringStyle = null;
    // The app sent ▼ during a video: the highlight moves over the player's own controls, also in fullscreen.
    var vidCtl = false;
    // JioHotstar gets its own rules (hs* below): its poster tiles aren't links, a hover opens its
    // side menu and preview cards over the page, and its rows are carousels that slide.
    var HS = /(^|\.)hotstar\.com$/.test(location.hostname);
    var NSEL = HS ? SEL + ',[data-testid="action"]' : SEL;
    // Prime Video gets its own rules too (pv* below): a fixed bar on top, a rotating banner,
    // rows that scroll sideways, and hovers that open expanded cards and drop-down menus.
    var PV = /(^|\.)primevideo\.com$/.test(location.hostname);

    function usable(el, r) {
      if (r.width < 6 || r.height < 6 || el === ring) return false;
      if (el.disabled || el.getAttribute('aria-hidden') === 'true') return false;
      var s = getComputedStyle(el);
      return s.visibility !== 'hidden' && s.display !== 'none' && parseFloat(s.opacity) > 0.05;
    }

    // The topmost open dialog, if any: the highlight stays inside it, like on a TV.
    function scope() {
      var fe = document.fullscreenElement;
      if (fe && fe.tagName !== 'VIDEO') return fe;
      var ds = document.querySelectorAll('[aria-modal="true"],[role="dialog"],[role="alertdialog"],dialog[open]');
      for (var i = ds.length - 1; i >= 0; i--) {
        var r = ds[i].getBoundingClientRect();
        if (r.width > 40 && r.height > 40 && getComputedStyle(ds[i]).visibility !== 'hidden') return ds[i];
      }
      return HS ? hsModal() || document : document;
    }

    function candidates(root) {
      var vw = W.innerWidth, vh = W.innerHeight, out = [], cache = HS || PV ? new Map() : null;
      var els = (root || scope()).querySelectorAll(NSEL);
      for (var i = 0; i < els.length; i++) {
        var el = els[i], r = el.getBoundingClientRect();
        if (r.bottom < -vh * 2 || r.top > vh * 3 || r.right < -vw * 2 || r.left > vw * 3) continue;
        if (usable(el, r) && (!HS || hsKeep(el, cache)) && (!PV || pvKeep(el, cache))) out.push({ el: el, r: r });
      }
      return out;
    }

    // ---- JioHotstar: what the highlight may land on
    // Not: row titles and "View All", carousel arrows and dots, the preview card a hover opens.
    var HS_SKIP = '[data-testid="tray-header-composite-wrapper"],[data-name="tray-header-expand-cta"],' +
      '[data-testid="tray-horizontal-card-hover"],[data-testid="card-hover-container"],' +
      '.swiper-button-prev,.swiper-button-next,[data-testid="carousel-indicator"]';
    var HS_CLICK = 'a[href],button,[role="button"],[role="link"],[data-testid="action"]';
    var HS_SIDE = '[data-testid="sideNav"]';

    function hsKeep(el, cache) {
      if (el.closest(HS_SKIP) || el.querySelector('[data-testid="tray-header-composite-wrapper"]')) return false;
      // On the player page a wide bar holding several buttons is not an item: its buttons are.
      var watch = hsWatch();
      if (watch && hsGroup(el)) return false;
      // A tile's wrapper, its link and the button inside are one item: keep the outermost.
      var up = el.parentElement && el.parentElement.closest(HS_CLICK);
      if (up && up !== document.body && !(watch && hsGroup(up))) {
        var ur = up.getBoundingClientRect();
        if (ur.width * ur.height < W.innerWidth * W.innerHeight * 0.5) return false;
      }
      return !hsFaded(el, cache) && !blank(el, cache);
    }
    function hsWatch() { return /\/watch\b/.test(location.pathname); }
    function hsGroup(el) {
      var r = el.getBoundingClientRect();
      return r.width > W.innerWidth * 0.5 && el.querySelectorAll(HS_CLICK).length >= 2;
    }

    // A wide box with nothing to see in it (an empty strip, a hidden control bar): not an item.
    // Small items are never checked (icons are drawn many ways), only ones wider than half the screen.
    function blank(el, cache) {
      if (el.getBoundingClientRect().width < W.innerWidth * 0.5) return false;
      if (getComputedStyle(el).backgroundImage !== 'none') return false;
      var all = el.querySelectorAll('*');
      if (all.length > 80) return false;
      for (var i = -1; i < all.length; i++) {
        var n = i < 0 ? el : all[i];
        var own = false;
        if (/^(IMG|SVG|svg|PICTURE|VIDEO|CANVAS)$/.test(n.tagName)) own = true;
        else for (var t = n.firstChild; t; t = t.nextSibling) if (t.nodeType === 3 && t.nodeValue.trim()) { own = true; break; }
        if (!own) continue;
        var r = n.getBoundingClientRect();
        if (r.width < 4 || r.height < 4) continue;
        var hidden = false;
        for (var a = n; a && a !== el.parentElement; a = a.parentElement) {
          var o = cache.get(a);
          if (o === undefined) { var cs = getComputedStyle(a); o = cs.visibility === 'hidden' ? 0 : parseFloat(cs.opacity); cache.set(a, o); }
          if (o < 0.1) { hidden = true; break; }
        }
        if (!hidden) return false;
      }
      return true;
    }

    // Player controls and pop-ups that are hidden by fading out a parent.
    function hsFaded(el, cache) {
      for (var a = el, i = 0; a && a !== document.body && i < 15; a = a.parentElement, i++) {
        var o = cache.get(a);
        if (o === undefined) { o = parseFloat(getComputedStyle(a).opacity); cache.set(a, o); }
        if (o < 0.1) return true;
      }
      return false;
    }

    // Hotstar's pop-ups (a title's details, sign-in) have no dialog role: find their box, or the
    // box around their close button.
    // A closed pop-up stays in the page, faded out: that one doesn't count.
    function hsModal() {
      var cache = new Map();
      var mc = document.querySelectorAll('[data-testid="modalContent"]');
      for (var j = mc.length - 1; j >= 0; j--) {
        var cr = mc[j].getBoundingClientRect();
        if (cr.width > 200 && cr.height > 150 && getComputedStyle(mc[j]).visibility !== 'hidden' &&
          !hsFaded(mc[j], cache)) return mc[j];
      }
      var cb = document.querySelectorAll('[data-testid="modal-close-button"],[data-testid="closeButton"]');
      for (var i = cb.length - 1; i >= 0; i--) {
        var br = cb[i].getBoundingClientRect();
        if (br.width < 4 || getComputedStyle(cb[i]).visibility === 'hidden' || hsFaded(cb[i], cache)) continue;
        for (var m = cb[i].parentElement; m && m !== document.body; m = m.parentElement) {
          var mr = m.getBoundingClientRect();
          if (mr.width > 360 && mr.height > 200) return m;
        }
      }
      return null;
    }

    function inSide(el) { return HS && !!el && !!el.closest(HS_SIDE); }
    function rowOf(el) { return el.closest('.swiper-container,.swiper'); }

    // How much of a tile its row shows (rows clip the tiles that slid out).
    function rowShown(el, r) {
      var row = rowOf(el);
      if (!row) return 1;
      var c = row.getBoundingClientRect();
      return Math.max(0, Math.min(r.right, c.right) - Math.max(r.left, c.left)) / Math.max(1, r.width);
    }

    // At least half of it on screen (big banners are often cut off at the bottom).
    function inView(r) {
      var w = Math.min(r.right, W.innerWidth) - Math.max(r.left, 0);
      var h = Math.min(r.bottom, W.innerHeight) - Math.max(r.top, 0);
      return w > 0 && h > 0 && w * h >= r.width * r.height * 0.5;
    }

    // First highlight: the biggest item on screen (a hero banner or first big tile), like TV apps.
    function startItem(list) {
      var best = null, bestA = 0;
      for (var i = 0; i < list.length; i++) {
        var r = list[i].r;
        if (!inView(r) || r.top < W.innerHeight * 0.08) continue;
        var a = r.width * r.height;
        if (a > bestA) { best = list[i]; bestA = a; }
      }
      if (!best) for (var j = 0; j < list.length; j++) if (inView(list[j].r)) { best = list[j]; break; }
      return best;
    }

    // Lower is better; -1 = not in that direction.
    function score(a, b, d) {
      var acx = a.left + a.width / 2, acy = a.top + a.height / 2;
      var bcx = b.left + b.width / 2, bcy = b.top + b.height / 2;
      var primary, cross, overlap;
      if (d === 'right' || d === 'left') {
        if (d === 'right' ? (bcx <= acx + 1 || b.right <= a.right) : (bcx >= acx - 1 || b.left >= a.left)) return -1;
        primary = d === 'right' ? Math.max(0, b.left - a.right) : Math.max(0, a.left - b.right);
        overlap = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        cross = overlap > Math.min(a.height, b.height) * 0.3 ? 0 : Math.abs(bcy - acy);
        return primary + cross * 4 + Math.abs(bcy - acy) * 0.1;
      }
      if (d === 'down' ? (bcy <= acy + 1 || b.bottom <= a.bottom) : (bcy >= acy - 1 || b.top >= a.top)) return -1;
      primary = d === 'down' ? Math.max(0, b.top - a.bottom) : Math.max(0, a.top - b.bottom);
      overlap = Math.min(a.right, b.right) - Math.max(a.left, b.left);
      cross = overlap > 0 ? 0 : Math.abs(bcx - acx);
      // Prefer the item under the current one, then the one closest to its left edge (grid columns).
      return primary * 1.5 + cross * 2 + Math.abs(b.left - a.left) * 0.15;
    }

    // The part of the item that can be seen: rows that slide clip their tiles to the row's own box.
    function shown(el) {
      var r = el.getBoundingClientRect();
      var c = { left: 0, top: 0, right: W.innerWidth, bottom: W.innerHeight };
      for (var a = el.parentElement, i = 0; a && a !== document.body && i < 10; a = a.parentElement, i++) {
        var s = getComputedStyle(a);
        if (s.overflowX === 'visible' && s.overflowY === 'visible') continue;
        var b = a.getBoundingClientRect();
        if (s.overflowX !== 'visible') { c.left = Math.max(c.left, b.left); c.right = Math.min(c.right, b.right); }
        if (s.overflowY !== 'visible') { c.top = Math.max(c.top, b.top); c.bottom = Math.min(c.bottom, b.bottom); }
      }
      return { r: r, c: c };
    }

    function point(el) {
      var sh = shown(el), r = sh.r, c = sh.c, vv = W.visualViewport;
      var l = Math.max(r.left, c.left), rt = Math.min(r.right, c.right);
      var t = Math.max(r.top, c.top), b = Math.min(r.bottom, c.bottom);
      if (rt <= l) { l = Math.max(r.left, 0); rt = Math.min(r.right, W.innerWidth); }
      if (b <= t) { t = Math.max(r.top, 0); b = Math.min(r.bottom, W.innerHeight); }
      var x = l + (rt - l) / 2, y = t + (b - t) / 2;
      var ox = vv ? vv.offsetLeft : 0, oy = vv ? vv.offsetTop : 0;
      var w = vv ? vv.width : W.innerWidth, h = vv ? vv.height : W.innerHeight;
      // Fractions of the visible area: the app maps them to screen pixels whatever the zoom.
      return ((x - ox) / w).toFixed(4) + ',' + ((y - oy) / h).toFixed(4);
    }

    function ringHost() {
      var fe = document.fullscreenElement;
      return fe && fe.tagName !== 'VIDEO' ? fe : (document.documentElement || document);
    }
    function ensureRing() {
      if (ring && ring.isConnected) {
        if (ring.parentNode !== ringHost()) ringHost().appendChild(ring);
        return ring;
      }
      if (!ringStyle) {
        ringStyle = addStyle('[' + RING + ']{position:fixed!important;pointer-events:none!important;' +
          'z-index:2147483646!important;border:4px solid #fff!important;border-radius:10px!important;' +
          'box-shadow:0 0 0 3px rgba(0,0,0,.8),0 0 22px 6px rgba(255,255,255,.55)!important;margin:0!important;' +
          'padding:0!important;box-sizing:border-box!important;background:transparent!important;' +
          'transition:left .12s ease-out,top .12s ease-out,width .12s ease-out,height .12s ease-out!important}' +
          // The name of a side-menu icon, shown beside the highlight (Hotstar's menu stays narrow).
          '[' + RING + '][data-label]::after{content:attr(data-label);position:absolute;left:calc(100% + 14px);top:50%;' +
          'transform:translateY(-50%);background:rgba(4,18,28,.92);color:#fff;font:600 20px/1.2 sans-serif;' +
          'padding:8px 14px;border-radius:8px;white-space:nowrap;box-shadow:0 0 0 2px #fff}');
      }
      ring = document.createElement('div');
      ring.setAttribute(RING, '');
      ring.style.display = 'none';
      ringHost().appendChild(ring);
      return ring;
    }

    function place() {
      if (!ring && !cur) return;
      var hide = !cur || !cur.isConnected || pseudoEl || (document.fullscreenElement && !vidCtl) || hsWaiting();
      ensureRing();
      if (hide) { ring.style.display = 'none'; return; }
      var r = cur.getBoundingClientRect();
      var label = inSide(cur) ? hsLabel(cur) : '';
      if (label) ring.setAttribute('data-label', label);
      else ring.removeAttribute('data-label');
      ring.style.display = 'block';
      ring.style.left = (r.left - 5) + 'px';
      ring.style.top = (r.top - 5) + 'px';
      ring.style.width = (r.width + 10) + 'px';
      ring.style.height = (r.height + 10) + 'px';
    }
    function follow(ms) {
      var until = Date.now() + ms;
      (function f() { place(); if (Date.now() < until) W.requestAnimationFrame(f); })();
    }
    W.addEventListener('scroll', place, true);
    W.addEventListener('resize', place);

    function setCur(el, d) {
      cur = el;
      if (HS) { hsSetCur(el, d); return; }
      if (PV) { pvSetCur(el, d); return; }
      try {
        if (/^(A|BUTTON|SELECT|SUMMARY)$/.test(el.tagName) || el.hasAttribute('tabindex')) el.focus({ preventScroll: true });
      } catch (e) {}
      var sh = shown(el), r = sh.r, vh = W.innerHeight;
      var needY = r.top < vh * 0.12 || r.bottom > vh * 0.9, needX = clippedX(sh);
      if (needY || needX) {
        try {
          el.scrollIntoView({ block: needY ? 'center' : 'nearest', inline: needX ? 'center' : 'nearest', behavior: 'smooth' });
        } catch (e) { try { el.scrollIntoView(); } catch (x) {} }
      }
      follow(900);
      setTimeout(function () {
        if (cur !== el) return;
        report('hover:' + point(el));
        if (needX && (d === 'left' || d === 'right')) nudgeRow(el, d);
      }, 420);
    }

    // Rows that slide instead of scrolling: press the row's own next/previous arrow.
    function clippedX(sh) { return sh.r.left < sh.c.left - 2 || sh.r.right > sh.c.right + 2; }

    function nudgeRow(el, d) {
      if (!clippedX(shown(el))) return;
      var re = d === 'right' ? /\b(next|right|forward)\b|scroll[-_ ]?right|chevron[-_ ]?right|arrow[-_ ]?right/i
        : /\b(prev|previous|left)\b|scroll[-_ ]?left|chevron[-_ ]?left|arrow[-_ ]?left/i;
      for (var a = el.parentElement, i = 0; a && a !== document.body && i < 7; a = a.parentElement, i++) {
        var bs = a.querySelectorAll('button,[role="button"]');
        for (var j = 0; j < bs.length; j++) {
          var b = bs[j];
          if (b === el || b.contains(el)) continue;
          var label = (b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '') + ' ' +
            (typeof b.className === 'string' ? b.className : '') + ' ' + (b.getAttribute('data-testid') || '');
          if (re.test(label) && b.getBoundingClientRect().width > 0) {
            report('tap:' + point(b));
            setTimeout(function () { follow(900); }, 50);
            return;
          }
        }
      }
    }

    // The highlighted item went off screen (the page scrolled by itself): start again from what's visible.
    function lost() {
      if (!cur || !cur.isConnected) return true;
      var r = cur.getBoundingClientRect();
      return r.bottom <= 0 || r.top >= W.innerHeight || r.right <= 0 || r.left >= W.innerWidth || r.width < 2;
    }

    // The nearest item from the highlighted one in that direction, or null.
    function pick(list, d) {
      var a = cur.getBoundingClientRect(), best = null, bestS = Infinity;
      for (var i = 0; i < list.length; i++) {
        var c = list[i];
        if (c.el === cur || c.el.contains(cur) || cur.contains(c.el)) continue;
        var sc = score(a, c.r, d);
        if (sc >= 0 && sc < bestS) { best = c; bestS = sc; }
      }
      return best;
    }

    function scrollOn(d) {
      if (d === 'left' || (d === 'up' && W.scrollY <= 2)) { report('nav-edge'); return 'edge'; }
      W.scrollBy({ top: (d === 'up' ? -1 : 1) * W.innerHeight * 0.6, behavior: 'smooth' });
      setTimeout(function () { follow(600); }, 50);
      return 'scrolled';
    }

    function move(d, woke) {
      if (vidCtl && !woke) return wakeThen(function () { move(d, true); });
      if (HS) return hsMove(d, false);
      if (PV) return pvMove(d, false);
      var list = candidates();
      if (lost()) {
        var s = startItem(list);
        if (s) { setCur(s.el, d); return 'moved'; }
        W.scrollBy({ top: (d === 'up' ? -1 : 1) * W.innerHeight * 0.6, behavior: 'smooth' });
        return 'scrolled';
      }
      var best = pick(list, d);
      if (best) { setCur(best.el, d); return 'moved'; }
      return scrollOn(d);
    }

    // ---- JioHotstar: moving like its TV app
    // ◀ from a row's first tile goes to the side menu, ▶ from the menu back to that tile, ▲/▼ in the
    // menu stay in it. Rows slide with the site's own carousel, never by scrolling the row.
    var hsBack = null;

    function hsMove(d, slid) {
      // Player page, not fullscreen: Hotstar shows its controls only after the mouse moves over the
      // video. Wake them, then look for the buttons.
      if (!slid && hsWatch() && (!document.fullscreenElement || vidCtl) && !pseudoEl) {
        var v = hsVideo();
        if (v) {
          report('hover:' + point(v));
          setTimeout(function () { hsMove(d, true); }, 350);
          return 'slid';
        }
      }
      var root = scope(), list = candidates(root), side = [], main = [];
      for (var i = 0; i < list.length; i++) (inSide(list[i].el) ? side : main).push(list[i]);
      // A pop-up opened over the highlighted tile: start again inside it.
      if (lost() || (root !== document && !root.contains(cur))) {
        var s = startItem(main) || startItem(side);
        if (s) { setCur(s.el, d); return 'moved'; }
        return scrollOn(d === 'left' ? 'down' : d);
      }
      var b;
      if (inSide(cur)) {
        if (d === 'left') { report('nav-edge'); return 'edge'; }
        if (d === 'right') {
          var back = hsBack && hsBack.isConnected && !lostEl(hsBack) ? { el: hsBack } : startItem(main);
          if (back) { setCur(back.el, d); return 'moved'; }
          return 'end';
        }
        b = pick(side, d);
        if (b) { setCur(b.el, d); return 'moved'; }
        if (d === 'up') { report('nav-edge'); return 'edge'; }
        return 'end';
      }
      if (d === 'left' || d === 'right') {
        var row = rowOf(cur), pool = main;
        if (row) {
          pool = [];
          for (var j = 0; j < main.length; j++) if (rowOf(main[j].el) === row) pool.push(main[j]);
        }
        b = pick(pool, d);
        if (b) { setCur(b.el, d); return 'moved'; }
        // The row's next tiles aren't built yet: slide it, then look again.
        var sw = row && row.swiper;
        if (sw && !slid && !(d === 'right' ? sw.isEnd : sw.isBeginning)) {
          try { if (d === 'right') sw.slideNext(); else sw.slidePrev(); } catch (e) {}
          setTimeout(function () { hsMove(d, true); }, 450);
          return 'slid';
        }
        if (d === 'right') return 'end';
        var to = null;
        for (var k = 0; k < side.length; k++) {
          if (side[k].el.querySelector('[aria-selected="true"]')) { to = side[k]; break; }
        }
        if (!to) to = pick(side, 'left');
        if (to) { hsBack = cur; setCur(to.el, d); return 'moved'; }
        report('nav-edge');
        return 'edge';
      }
      // ▲/▼: skip the tiles a row has slid out of view.
      var vert = [];
      for (var m = 0; m < main.length; m++) if (rowShown(main[m].el, main[m].r) >= 0.6) vert.push(main[m]);
      b = pick(vert, d);
      if (b) { setCur(b.el, d); return 'moved'; }
      return scrollOn(d);
    }

    function hsVideo() {
      var vs = document.querySelectorAll('video'), best = null, bestA = 0;
      for (var i = 0; i < vs.length; i++) {
        var r = vs[i].getBoundingClientRect(), a = r.width * r.height;
        if (a > bestA) { best = vs[i]; bestA = a; }
      }
      return bestA > W.innerWidth * W.innerHeight * 0.2 ? best : null;
    }

    // The player's controls show only after the mouse moves over the video: move it there first.
    function wakeThen(fn) {
      var v = hsVideo();
      if (!v) { fn(); return 'moved'; }
      report('hover:' + point(v));
      setTimeout(fn, 350);
      return 'slid';
    }

    // ▼ during a video: highlight the player's main control (play/pause), else the lowest big one.
    function controls() {
      // myTv's own stand-in fullscreen hides the page around the video: no buttons to reach.
      if (pseudoEl) return 'absent';
      vidCtl = true;
      return wakeThen(function () {
        var list = candidates(), best = null, bestS = -Infinity;
        for (var i = 0; i < list.length; i++) {
          var r = list[i].r;
          if (!inView(r) || r.width * r.height > W.innerWidth * W.innerHeight * 0.4) continue;
          var l = ((list[i].el.getAttribute('aria-label') || '') + ' ' + (list[i].el.textContent || '')).toLowerCase();
          var sc = r.bottom / W.innerHeight + (/\b(play|pause)\b/.test(l) ? 2 : 0);
          if (sc > bestS) { best = list[i]; bestS = sc; }
        }
        if (best) setCur(best.el, 'down'); else place();
      });
    }

    function lostEl(el) {
      var r = el.getBoundingClientRect();
      return r.bottom <= 0 || r.top >= W.innerHeight || r.right <= 0 || r.left >= W.innerWidth || r.width < 2;
    }

    // No hover here: it would open the side menu and a preview card over the page.
    function hsSetCur(el, d) {
      var r = el.getBoundingClientRect(), vh = W.innerHeight;
      if (!inSide(el) && (r.top < vh * 0.12 || r.bottom > vh * 0.9)) {
        var dy = r.height > vh * 0.7 ? r.top - vh * 0.1 : r.top + r.height / 2 - vh / 2;
        W.scrollBy({ top: dy, behavior: 'smooth' });
      }
      hsSlide(el, 4);
      follow(900);
    }

    // A tile cut off by its row's edge: slide the row (Swiper's own API, else its arrow button).
    function hsSlide(el, tries) {
      var row = rowOf(el);
      if (!row || tries <= 0 || cur !== el || !el.isConnected) return;
      var r = el.getBoundingClientRect(), c = row.getBoundingClientRect();
      var right = r.right > c.right + 2, left = r.left < c.left - 2;
      if (!right && !left) return;
      var sw = row.swiper;
      if (!sw) { nudgeRow(el, right ? 'right' : 'left'); return; }
      if (right ? sw.isEnd : sw.isBeginning) return;
      try { if (right) sw.slideNext(); else sw.slidePrev(); } catch (e) { return; }
      follow(600);
      setTimeout(function () { hsSlide(el, tries - 1); }, 450);
    }

    // ---- Prime Video: what the highlight may land on, and moving like its TV app
    // Not: row titles ("See more"), the banner's arrows, the banner's title art (its picture is
    // the same title). Hidden drop-down menus are skipped like everything faded out.
    var PV_SKIP = '[data-testid="see-more"],[data-testid="left-arrow"],[data-testid="right-arrow"],' +
      '[data-testid="title-art"]';
    var PV_CLICK = 'a[href],button,[role="button"],[role="link"]';
    var PV_TOP = 'header,[data-testid="pv-navigation-bar"]';
    var PV_ROW = 'ul[data-testid="card-container-list"],ul[data-testid="scrolling-rotating-carousel"]';

    function pvKeep(el, cache) {
      if (el.closest(PV_SKIP)) return false;
      var up = el.parentElement && el.parentElement.closest(PV_CLICK);
      if (up && up !== document.body) {
        var ur = up.getBoundingClientRect();
        if (ur.width * ur.height < W.innerWidth * W.innerHeight * 0.5) return false;
      }
      return !hsFaded(el, cache) && !blank(el, cache);
    }
    function inTop(el) { return PV && !!el && !!el.closest(PV_TOP); }
    function pvRow(el) { return el.closest(PV_ROW); }
    // How much of a tile its row and the screen show, side to side.
    function pvSeen(el, r) {
      var c = shown(el).c;
      return Math.max(0, Math.min(r.right, c.right) - Math.max(r.left, c.left)) / Math.max(1, r.width);
    }
    // The video player is open (its controls need the mouse).
    function pvPlayer() {
      var p = document.querySelector('#dv-web-player,[class*="webPlayerSDKContainer"],[class*="webPlayerContainer"]');
      if (!p) return false;
      var r = p.getBoundingClientRect();
      return r.width * r.height > W.innerWidth * W.innerHeight * 0.5;
    }

    // ▲ from the top row goes to the bar on top, ▼ from the bar back to the same tile. ◀/▶ stay
    // in the row and scroll it (the banner turns with its own arrows). ◀ from a row's first tile
    // and ▲ in the bar open myTv's app switcher, as on other sites.
    var pvBack = null;

    function pvMove(d, slid) {
      var root = scope(), list = candidates(root), top = [], main = [];
      for (var i = 0; i < list.length; i++) (inTop(list[i].el) ? top : main).push(list[i]);
      if (lost() || (root !== document && !root.contains(cur))) {
        var s = startItem(main) || startItem(top);
        if (s) { setCur(s.el, d); return 'moved'; }
        return scrollOn(d === 'left' ? 'down' : d);
      }
      var b;
      if (inTop(cur)) {
        if (d === 'down') {
          // An open drop-down (the profile menu with Sign In, the menu, the language list) first.
          var cr = cur.getBoundingClientRect(), under = [];
          for (var u = 0; u < top.length; u++) if (top[u].r.top >= cr.bottom - 2) under.push(top[u]);
          b = pick(under, 'down');
          if (b) { setCur(b.el, d); return 'moved'; }
          var back = pvBack && pvBack.isConnected && !lostEl(pvBack) ? { el: pvBack } : startItem(main);
          if (back) { setCur(back.el, d); return 'moved'; }
          return scrollOn('down');
        }
        b = pick(top, d);
        if (b) { setCur(b.el, d); return 'moved'; }
        if (d === 'right') return 'end';
        report('nav-edge');
        return 'edge';
      }
      if (d === 'left' || d === 'right') {
        var row = pvRow(cur), pool = main;
        if (row) {
          pool = [];
          for (var j = 0; j < main.length; j++) if (pvRow(main[j].el) === row) pool.push(main[j]);
        }
        b = pick(pool, d);
        if (b) { setCur(b.el, d); return 'moved'; }
        // The banner's next title may not be built yet: turn it, then look again.
        var arrow = row && !slid && pvArrow(row, d);
        if (arrow) {
          try { arrow.click(); } catch (e) {}
          setTimeout(function () { pvMove(d, true); }, 600);
          return 'slid';
        }
        if (d === 'right') return 'end';
        report('nav-edge');
        return 'edge';
      }
      // ▲/▼: skip the tiles a row has scrolled out of view; the bar on top only from the top row.
      var vert = [];
      for (var m = 0; m < main.length; m++) if (pvSeen(main[m].el, main[m].r) >= 0.6) vert.push(main[m]);
      b = pick(vert, d);
      if (b) { setCur(b.el, d); return 'moved'; }
      if (d === 'up' && top.length) {
        var to = null;
        for (var k = 0; k < top.length; k++) {
          if (top[k].el.getAttribute('aria-current') === 'page') { to = top[k]; break; }
        }
        if (!to) to = pick(top, 'up') || top[0];
        pvBack = cur;
        setCur(to.el, d);
        return 'moved';
      }
      return scrollOn(d);
    }

    function pvArrow(row, d) {
      var box = row.closest('[data-testid="top-hero"]') || row.parentElement;
      var a = box && box.querySelector('[data-testid="' + (d === 'right' ? 'right' : 'left') + '-arrow"]');
      return a && a.getBoundingClientRect().width > 0 ? a : null;
    }

    // No hover or focus here: a hover opens an expanded card or a drop-down menu over the page.
    function pvSetCur(el, d) {
      var r = el.getBoundingClientRect(), vh = W.innerHeight;
      if (!inTop(el) && (r.top < vh * 0.14 || r.bottom > vh * 0.92)) {
        var dy = r.height > vh * 0.7 ? r.top - vh * 0.14 : r.top + r.height / 2 - vh / 2;
        W.scrollBy({ top: dy, behavior: 'smooth' });
      }
      pvReveal(el, 4);
      follow(900);
    }

    // A tile cut off by its row's edge: scroll the row, or turn the banner with its arrow.
    function pvReveal(el, tries) {
      if (tries <= 0 || cur !== el || !el.isConnected) return;
      var row = pvRow(el);
      if (!row) return;
      var r = el.getBoundingClientRect(), c = shown(el).c;
      var right = r.right > c.right + 2, left = r.left < c.left - 2;
      if (!right && !left) return;
      if (row.scrollWidth > row.clientWidth + 2 && /auto|scroll/.test(getComputedStyle(row).overflowX)) {
        row.scrollBy({ left: right ? r.right - c.right + 24 : r.left - c.left - 24, behavior: 'smooth' });
        follow(700);
        return;
      }
      var a = pvArrow(row, right ? 'right' : 'left');
      if (!a) { nudgeRow(el, right ? 'right' : 'left'); return; }
      try { a.click(); } catch (e) { return; }
      follow(700);
      setTimeout(function () { pvReveal(el, tries - 1); }, 600);
    }

    // While the highlight is in use, mouse hovers (also the one a tap leaves behind) don't reach
    // Hotstar. Not on the player page or in fullscreen, where the player's controls need them.
    var hsQuiet = true;
    if (PV) {
      ['mouseover', 'mouseenter', 'mousemove', 'pointerover', 'pointerenter', 'pointermove'].forEach(function (t) {
        W.addEventListener(t, function (e) {
          if (hsQuiet && !document.fullscreenElement && !pseudoEl && !pvPlayer()) e.stopImmediatePropagation();
        }, true);
      });
    }
    if (HS) {
      ['mouseover', 'mouseenter', 'mousemove', 'pointerover', 'pointerenter', 'pointermove'].forEach(function (t) {
        W.addEventListener(t, function (e) {
          if (hsQuiet && !document.fullscreenElement && !pseudoEl && !/\/watch\b/.test(location.pathname)) {
            e.stopImmediatePropagation();
          }
        }, true);
      });
    }

    // A title's pop-up opened over the highlighted tile: take the highlight straight to its main
    // button (Watch Now, Watch First Episode, Resume), instead of leaving it on the tile behind.
    function hsPopJump() {
      if (!cur || vidCtl) return false;
      var m = hsModal();
      if (!m || m.contains(cur)) return false;
      var list = candidates(m), best = null, bestA = 0;
      for (var i = 0; i < list.length; i++) {
        var l = ((list[i].el.getAttribute('aria-label') || '') + ' ' + (list[i].el.textContent || '')).toLowerCase();
        var a = list[i].r.width * list[i].r.height;
        if (/\b(watch|play|resume|continue|start)\b/.test(l) && inView(list[i].r) && a > bestA) { best = list[i]; bestA = a; }
      }
      if (!best) best = startItem(list);
      if (best) { setCur(best.el, 'down'); return true; }
      return false;
    }

    // A new page or a title's pop-up is still filling in for a moment: the highlight waits 3 s
    // before it shows (the owner's request, 23 Dec 2026), so it doesn't land on a box that is still
    // empty or on a spot the page then moves away from. A key pressed meanwhile isn't lost: when
    // the wait ends the highlight appears where it would have started. Not on the player page,
    // whose controls answer at once.
    var hsWaitUntil = 0, hsHeld = null, hsPath = null, hsPop = false, hsWas = false;
    function hsWaiting() { return HS && !hsWatch() && Date.now() < hsWaitUntil; }
    if (HS) {
      setInterval(function () {
        var p = location.pathname, pop = !!hsModal();
        if (p !== hsPath || (pop && !hsPop)) hsWaitUntil = Date.now() + 3000;
        hsPath = p;
        hsPop = pop;
        var waiting = hsWaiting();
        if (waiting) {
          if (!hsWas) place();
        } else if (hsWas) {
          var held = hsHeld;
          hsHeld = null;
          if (!hsPopJump() && held && lost()) move(held);
          place();
        } else {
          hsPopJump();
        }
        hsWas = waiting;
      }, 200);
    }

    function hsLabel(el) {
      var l = el.getAttribute('aria-label') || '';
      if (!l) { var n = el.querySelector('[aria-label]'); if (n) l = n.getAttribute('aria-label') || ''; }
      return l.slice(0, 40);
    }

    try {
      Object.defineProperty(W, BRIDGE + '_nav', {
        value: function (cmd) {
          // 'reset' = the site switched to the pointer: let hovers through again.
          hsQuiet = cmd !== 'reset';
          if (cmd === 'ok') {
            if (hsWaiting()) { hsHeld = hsHeld || 'down'; return 'held'; }
            if (lost()) return move('down');
            if (HS || PV) {
              var root = scope();
              if (root !== document && !root.contains(cur)) return move('down');
            }
            report('tap:' + point(cur));
            return 'tap';
          }
          if (cmd === 'reset') { cur = null; vidCtl = false; place(); return 'ok'; }
          if (cmd === 'controls') return controls();
          if (cmd === 'hide') { vidCtl = false; cur = null; place(); return 'ok'; }
          if (hsWaiting()) { hsHeld = cmd; return 'held'; }
          return move(cmd);
        }
      });
    } catch (e) {}
  }
})();
