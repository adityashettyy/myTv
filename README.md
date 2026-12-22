# myTv

A lightweight browser for Android TV, Google TV and Fire TV (Fire OS) with ad blocking built in.
It uses the TV's own Chromium WebView engine, so the APK is about 200 KB.

> **Disclaimer.** myTv is a personal test app, built for experimenting and for educational purposes.
> It is not a product, is not intended for mass distribution or general use, and is not monetized in any way.
> It is not affiliated with, endorsed by, or sponsored by YouTube, Google, Amazon, JioHotstar, or any other
> service it can open; their names and trademarks belong to their owners. It is provided as is, without any
> warranty (see [LICENSE](LICENSE)). Anyone who uses it is responsible for complying with the terms of service
> of the sites they visit and with the laws that apply to them.

## What it does
- **Ad blocking like uBlock Origin / Adblock Plus**: it downloads and applies EasyList and the uBlock Origin
  lists (Ads, Quick fixes, Unbreak). The lists refresh every 10 days; the small Quick fixes list, which carries
  the fast-moving YouTube fixes, refreshes daily. That covers network blocking,
  element hiding, and uBO scriptlets, including the current YouTube rules (player-request editing,
  JSON pruning, fetch/XHR response rewriting).
- **YouTube ad skipper** as a backstop: mutes any ad that slips through, skips to its end, clicks Skip and
  removes the anti-adblock dialog.
- **1080p by default**: sets YouTube to 1080p, steers hls.js and Shaka players to 1080p or lower, and reports
  a 1920×1080 screen so players don't pick 540p.
- **Fullscreen by default** when a main video starts. Back exits fullscreen.
- **Desktop Chrome mode**: OTT sites serve the same player you get on a laptop.
- **YouTube's TV interface**: YouTube opens at youtube.com/tv, the same big-tile layout as the YouTube TV app,
  driven by the remote. Sign in with the code it shows (on your phone at yt.be/activate). The same ad rules
  apply. ☰ → Settings → *YouTube: TV interface* switches back to the desktop site.
- **TV controls**: on other sites the D-pad moves a highlight between links, tiles and buttons, like a TV
  app; OK opens the highlighted item, and sliding rows are moved along with their own arrows. Hold OK to switch
  that site to a mouse pointer (remembered per site); hold OK again for the highlight. Pages show larger, with
  fewer items (☰ → Settings → *Page size*, default 150%). During fullscreen video, OK pauses and ◀ ▶ seek 10 s.
- **Self-update**: once a month myTv checks this repo's latest release and, if there is a newer version, shows
  its notes and asks before downloading and installing it. Any time: ☰ Apps → *⬆ Check for updates*; when a
  newer version is known, that button turns green and reads *⬆ Update to …*.
- **App switcher**: ☰ Menu, holding Back, or the small top-left "☰ Apps" button (◀ or ▲ past the page's
  edge, then OK) opens a switcher with the streaming
  sites: YouTube, Prime Video, JioHotstar and SonyLIV (most used first). Each site reopens where you left it. Home, reload, website/search, ad-blocking
  pause and settings are there too.
- **Typing**: picking a text field on a web page opens a text box that the TV keyboard and the phone remote
  app both type into; the text then goes into the page. "Go" also presses Enter, "Next" moves to the next field.

## Install (sideload)
**Fire TV:** Settings → My Fire TV → Developer options → turn on ADB debugging and "Apps from unknown sources".
Then use the *Downloader* app with the APK link from this repo's
[latest release](../../releases/latest) (`https://github.com/adityashettyy/myTv/releases/latest/download/myTv.apk`
always points at the newest build), or use ADB:

```
adb connect <tv-ip>:5555
adb install -r myTv.apk
```

**Android TV / Google TV:** Settings → System → About → click "Android TV OS build" 7 times to enable developer
options. Turn on USB/network debugging, then use the same `adb` commands, or the *Send Files to TV* / *Downloader* apps.

## Limits
- **Netflix and Prime Video in a browser** may be held to lower resolution or refused by their DRM checks.
- Live sports with **server-side inserted ads** can't be fully blocked by any ad blocker.
- **Google sign-in** may refuse embedded browsers.
- **YouTube's TV interface** always opens at its home screen: links to a single video open the desktop site.
- The **highlight** works on most pages; where a site's own menus don't react to it, hold OK for the pointer.
- If a site breaks, use the ⊘ button or ☰ → *Pause blocking on this site*.
- ☰ → *About & diagnostics* shows whether your TV's WebView supports early script injection. That is needed for
  the strongest YouTube rules. If it says "NOT supported", update *Android System WebView*.
- **DRM-protected shows** (Prime Video, JioHotstar, SonyLIV) need the TV's Widevine DRM to be available to web
  pages. Some TVs only give it to apps. Open *About & diagnostics* on one of those sites to see what yours offers.

## Releases (built on GitHub)
Releases are built, signed and published by GitHub Actions (`.github/workflows/build.yml`), so they don't depend
on any one computer. To publish a new version from anywhere, push a version tag:

```
git tag v0.2.0
git push origin v0.2.0
```

Add a `## <version>` section to `CHANGELOG.md` first: it becomes the release notes, which the app shows in
its update prompt. The workflow runs the unit tests, builds the release APK, signs it with the release key and
attaches `myTv-<version>.apk` and `myTv.apk` to a new GitHub release. Every push to `main` also gets a test build.

The release key is kept only in these repository secrets: `MYTV_KEYSTORE_B64` (the PKCS#12 key file, base64),
`MYTV_KEYSTORE_PASSWORD` and `MYTV_KEY_ALIAS`. Keep an offline backup of the key file and its password: Android
only installs an update signed with the same key, and GitHub secrets can't be read back.

## Build locally
JDK 17, Gradle 8.10.2 and the Android SDK (platform 35) are required.

```
gradle assembleRelease
```

Without the release-key environment variables, a local release build is signed with your debug key. Use it only
for testing: it can't be installed over the GitHub-built app.

## License
GPL-3.0 (see [LICENSE](LICENSE)). The ad-blocking scriptlets reimplement uBlock Origin logic, and uBlock Origin
is GPL-3.0.
