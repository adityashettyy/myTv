# Changelog

Each release's notes come from its section here, and the app shows them when it offers the update.

## 0.3.0
- The Apps menu (Menu ☰ or hold Back) now holds only the four apps and ⚙ Settings. Home, Reload, Website or search, the ad-blocking shield, the remote switch and the update button are gone. Updates still come through Settings → Check for updates and the monthly prompt.
- Settings now holds only Check for updates, About & diagnostics and, while testing goes on, Allow debugging from PC. Everything else is fixed the way it was set by default: ad blocking always on (on every site), JioHotstar copy protection basic, auto fullscreen on, AV1 avoided, YouTube in its TV interface, the highlight remote (hold OK still switches a site to the pointer), page size 150%, desktop sites, the built-in home page, no extra filter lists. Cookies are never cleared, so the apps stay signed in.
- JioHotstar: when a page or a title's pop-up opens, the white highlight now waits 3 seconds before it appears, so it doesn't land on a box that is still loading. A button pressed during the wait isn't lost: the highlight shows up when the wait ends. The player page isn't affected.

## 0.2.10
- JioHotstar: its pre-roll ads are blocked again. Hotstar had started showing a 20-second ad before shows from its own ad server, which no public blocking list covers yet. myTv now blocks that server: the ad screen shows for a moment, closes, and the show starts.

## 0.2.9
- While a video plays (with sound, big on the screen or fullscreen), the remote works like a TV app's on every site except YouTube, whose TV interface has its own: no pointer and no highlight.
  - ◀/▶ go back or forward 10 seconds and show myTv's own time bar (time played, length, progress).
  - Hold ◀/▶ to move faster: the jump grows from 10 seconds to 30 seconds to a minute the longer you hold, the bar shows where you'll land, and the video jumps there once when you let go.
  - OK pauses and plays. ▲ shows the time bar.
  - ▼ brings the highlight onto the player's own buttons (subtitles, audio, next episode, skip intro), also in fullscreen. Back, or 8 seconds without a press, hands the remote back to the video.
- JioHotstar: when a title's pop-up opens, the highlight goes straight to its main button (Watch Now, Watch First Episode), instead of staying as an empty box on the tile behind it.

## 0.2.8
- JioHotstar: found why some shows played and others didn't. This TV can run only one video decoder at a time, and Hotstar takes its trailers and previews off the screen without stopping them, so they kept the decoder and the show couldn't start. myTv now frees the decoder from any video taken off the page, and from a small muted preview while a show plays. The Playback log notes each time. Prime Video gets the same. YouTube is unchanged.
- Prime Video: the remote's highlight now works like on JioHotstar. ▲ from the top row reaches the bar on top, where ▶ goes along to Search, Profile and Join Prime. OK on the profile button opens its menu and ▼ reaches Sign In. Rows scroll along with the highlight, and row titles, banner arrows and pop-up cards are skipped.
- JioHotstar: the highlight no longer stops on empty wide boxes (the strip above the banner, the gap under Watch Now). On the player page, outside fullscreen, a press of the remote first wakes Hotstar's controls, then the highlight moves between its buttons instead of framing the empty bar around them.

## 0.2.7
- New Settings → "Allow debugging from PC": lets a PC on the same Wi-Fi inspect myTv's pages with Android's debugging tool, to see why a JioHotstar show won't start. Off whenever myTv starts; the TV's own Developer options must also allow debugging.
- Playback log now also notes the site's own errors (script errors, its player's error codes) and every refused request with the start of the server's answer, and keeps more lines.

## 0.2.6
- JioHotstar: before asking for a show's licence, Hotstar's player checks whether the screen is copy-protected (HDCP) and stopped without a word when this TV's browser engine said no. The TV's own built-in screen has no cable to protect, so myTv now gives the answer a laptop's browser gives. This was where shows spun after the ad. Other sites are unchanged.
- "Prefer 1080p" is gone from Settings and switched off: YouTube and the other sites pick their own quality again, so YouTube offers its higher qualities (up to 4K) where the video has them.
- The remote's highlight is now bold white instead of blue.
- Home screen: just the 4 apps. The notice line, the website search bar and the remote tips are gone.
- Blank screen after Prime: when the TV stops a heavy page to free memory, myTv rebuilt it by opening the same page again, and could end up blank. Now, if a page is stopped twice within a minute, myTv goes back to the home screen instead. A page waiting in the background opens only when myTv is in front again. Each stop is noted in the Playback log.

## 0.2.5
- JioHotstar: tells Hotstar the copy-protection level this TV's browser engine really has, instead of the hardware level 0.2.3 claimed by mistake (which likely made shows spin after the ad). To compare, Settings → "JioHotstar copy protection" switches to the level a laptop's browser reports.
- Prime Video, JioHotstar, SonyLIV: myTv no longer claims hardware-level copy protection; it only steps the laptop level down to the basic one.
- New Settings → Playback log: what happened with copy protection when a show was started (levels asked, licence request and answer, video errors). If a show still won't start, take a photo of it.
- Picture may be below 1080p on these sites.

## 0.2.4
- JioHotstar: the remote's highlight now works like a TV app. It reaches every poster (it skipped the movie posters before) and no longer stops on row titles, hidden arrows, empty boxes or player controls you can't see.
- JioHotstar: the side menu and preview cards no longer pop open over the page as the highlight moves. ◀ from a row's first tile goes to the side menu (its name shows beside the highlight), ▶ goes back to the same tile.
- JioHotstar: rows slide along as you move right or left, and a title's details pop-up keeps the highlight inside it until you close it with Back.
- Other sites and YouTube are unchanged.

## 0.2.3
- Prime Video, JioHotstar and SonyLIV: when a site asks for a DRM level the TV's browser engine can't give, myTv asks again at the basic level it can give. This should let protected shows start instead of spinning. Picture may be below 1080p; a short notice says so. YouTube is unchanged.

## 0.2.2
- New Settings → DRM check: a short screen for the open site, with what web pages are given at the top (the About screen cut it off).

## 0.2.1
- Updating is one press: the Apps menu shows a green "⬆ Update to …" button when a newer myTv exists, or "⬆ Check for updates".
- The app list is now YouTube, Prime Video, JioHotstar and SonyLIV. Other sites still open through "Website or search".
- About & diagnostics has a DRM check: what copy protection the TV has, and what web pages in myTv are given. Open it on Prime, JioHotstar or SonyLIV.

## 0.2.0
- YouTube opens in its TV interface (big tiles, made for the remote). Sign in with the code it shows. Switch back in Settings → YouTube: TV interface.
- TV-style remote on other sites: the D-pad moves a highlight between tiles and buttons and OK opens them. Hold OK to use the pointer on a site instead (remembered); hold OK again for the highlight.
- Pages show larger with fewer items on screen (Settings → Page size, default 150%). Video still plays in 1080p.
- ◀ or ▲ past the page's edge lights up the ☰ Apps button; OK then opens the app switcher.

## 0.1.2
- Checks GitHub once a month for a new version and asks before updating (Settings → Check for updates).
- Filter lists refresh every 10 days; uBlock's quick fixes (YouTube) still refresh daily.
- The "☰ Apps" button moved to the top left. It shows for a few seconds on each page and when the pointer goes to that corner.

## 0.1.1
- Typing into web pages: a text box that the TV keyboard and the phone remote app both work with.
- Auto fullscreen opens the site's own fullscreen player; the fallback hides the rest of the page.
- App switcher (Menu, hold Back, or "☰ Apps"), streaming sites ordered by your usage.

## 0.1.0
- First release: ad blocking with EasyList and uBlock Origin lists, 1080p on YouTube, auto fullscreen, D-pad pointer.
