<div align="center">

# ⚡ Flux

### Your library. Every source. One glass-fast player.

Flux is a native Android streaming client that scrapes public indexers, resolves
multi-hop redirect chains down to direct CDN streams, and plays everything with
ExoPlayer or libmpv — wrapped in a liquid-glass interface with Trakt, Simkl,
debrid, torrent streaming, and subtitle superpowers built in.

[![CI](https://img.shields.io/github/actions/workflow/status/dwip-the-dev/Flux/android.yml?style=for-the-badge)](https://github.com/dwip-the-dev/Flux/actions/workflows/android.yml)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3-purple?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow?style=for-the-badge)](LICENSE)

</div>

---

## ✨ Highlights

| | |
|---|---|
| 🎬 **Every source, one search** | Stremio addons, Nuvio & CloudStream plugins, built-in indexers, custom sites, your own media servers — aggregated and ranked automatically |
| ⚡ **Instant playback** | Stream resolver follows HubCloud / GDFlix / HubDrive / GreenMotors / HBLinks / GamerXyt chains to signed direct MP4/MKV URLs, with stall watchdog auto-failover |
| 🧲 **Torrent-native** | TorrServe/libtorrent streaming, debrid (Real-Debrid, TorBox, AllDebrid), magnet & `.torrent` import, offline local torrent library |
| 💬 **Subtitle brain** | OpenSubtitles search, embedded track switching, font styling, sync-by-ear, and AI speech alignment (multi-window VAD + Silero ML) |
| 🔁 **Skip everything** | Intro/recap/outro/outro skipping, next-episode pill, chapter panel, still-watching prompt |
| 🔐 **Your accounts, in-app** | Stremio, Trakt (browser OAuth), Simkl, AniList, TMDB — linked in seconds, no code pasting |

## 📡 Sources at a glance

| Source | Type | Notes |
|---|---|---|
| **HDHub4u** | HTML scraper | Search, home catalogs, details, episodes |
| **4KHDHub** | HTML scraper | Search, home catalogs, details, episodes |
| **YTS** | JSON API | `list_movies` / `movie_details` — hashes, qualities, seeds per torrent |
| **Knaben** | Meta-search API | Aggregates TPB, 1337x, YTS, NyaaSi & more trackers behind one API, inline magnets |
| **Internet Archive** | Public API | Public-domain / CC films, direct download links |
| **TMDB** | Metadata API | Discovery, search, details (needs your API key) |
| **VidSrc (MoonGetter)** | Embed → extractor | TMDB-id VidSrc embeds resolved to direct streams by [MoonGetter](https://github.com/darkryh/MoonGetter) host extractors (Streamtape, Filemoon, Voe, Mp4Upload, Doodstream, …) — opt-in in Settings → Sources |
| **Custom sites** | Generic scraper | Any WordPress movie site or torrent index via base URL + selector config |
| **Your servers** | Client core | Plex / Emby / Jellyfin / MediaBrowser with sign-in flows |
| **Torrent indexes** | Generic core | User-configured sites driven by `TorrentSiteParser` |

> HDHub4u, 4KHDHub, YTS and Knaben support base-URL overrides in
> **Settings → Indexers & Self-Test**. The torrent indexes are opt-in
> (off by default) — enable them in **Settings → Sources**.

## 🚀 Features

- **Playback** — Media3 ExoPlayer, libmpv, or libVLC engines (switchable in-player, plus external VLC/MX/mpv-android handoff), HLS, PiP, in-app mini player, resume tracking, stall watchdog (20s without progress while buffering → auto-failover), still-watching prompt after long sessions, audio delay + night-mode audio in the Audio tab
- **Smart skipping** — IntroDB intro/recap/outro/post-credits segments, chapter list & seek (MPV containers), next-episode pill that opens manual stream selection
- **Subtitles** — OpenSubtitles search, embedded switching, full styling (size, color, background, edge, bottom position, **font picker**), sync-by-ear, and automatic alignment: multi-window DSP voice-activity detection **plus Silero VAD (ONNX) speech probabilities** with windowed-consensus offset estimation, FPS-ratio aware
- **Downloads** — foreground download service with resumable transfers and quality selection
- **Library** — watchlist, history, continue watching, watched-episode tracking, ratings, household profiles
- **Collections, lists & calendar** — TMDB collection/franchise grouping, shuffle picks, MDBList lists, release-calendar logic, and **new-episode release notifications** for watchlist/history series
- **Integrations** — Stremio addons, Nuvio & CloudStream plugin repositories, Trakt/Simkl sync, debrid accounts, TorrServe/libtorrent streaming
- **Account sign-in** — Stremio Account (email/password against the official `api.strem.io` transport, optional Core sync) and AniList, backed by `StremioCoreSync`/`AniListClient` cores; Trakt via **browser OAuth** (Chrome → `flux://` deep-link return → code exchange, Nuvio-style) with the in-app WebView 1-tap kept as a no-API-key fallback, Simkl via in-app WebView — plus manual device-code/token methods under *Advanced (manual)*
- **Self-updating** — built-in update checker against GitHub releases with stable/beta channels, one-tap banner, and per-version dismiss (Settings → Sources)
- **Ambient light** — Ambilight-style edge glow synced to the video: per-edge color sampling with frame-rate-independent crossfade smoothing, kept outside the video bounds (honours Fit/Fill/Zoom), toggle in Settings → Playback (off by default)
- **Admin announcements** — broadcasts from `fluxStream/announcement.json` arrive as standard Android notifications (plus an in-app dialog / FluxWeb banner) on launch and every 6 h; optional `minimumVersion` forces an update. See `docs/ANNOUNCEMENTS.md`
- **Diagnostics** — crash log persisted to `cacheDir/crash.log`, live scraper self-test
- **UI** — edge-to-edge Compose Material 3 with a custom liquid-glass design system

## 🛠️ Build

**Requires:** JDK 21 and Android SDK platform 36 / build-tools 36 (JDK 21 because MoonGetter ships Java 21 bytecode; the app itself still compiles to a Java 17 target)

```bash
git clone https://github.com/dwip-the-dev/Flux.git
cd Flux
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

CI (`.github/workflows/android.yml`) runs the unit tests and builds the debug
APK on every push to `main` — grab it from the run's artifacts.

```bash
./gradlew test   # scraper layer is pure JVM — no device needed
```

## 🏗️ Architecture

```
app/src/main/java/com/dwip/flux/
├── MainActivity.kt        # Navigation shell, PiP, deep links (addon installs, flux://trakt-auth)
├── FluxApp.kt             # Application wiring, image loader, episode-notification check
├── data/                  # Sources (HDHub/4KHDHub/YTS/Knaben/Archive/TMDB/…), resolver,
│                          # updater, release notifier, speech-sync, clients, engines, prefs
└── ui/                    # Compose screens, glass components, theme
```

## 🔒 Legal & disclaimer

Flux is a client app: it does not host, store, or distribute any media or
torrents — its sources only read listings/metadata that third-party sites serve
publicly and pass stream/torrent links to services you configure. Flux is not
affiliated with those sites or services, and you are responsible for only
accessing content you have the right to access and for complying with copyright
law and each site's terms. See [DISCLAIMER.md](DISCLAIMER.md) for the full
notes, including rights-holder/takedown handling.

## 📄 License

MIT — see [LICENSE](LICENSE). The MIT License covers the Flux **code only**;
it grants no rights in any third-party media, artwork, or metadata the app may
display (including the bundled Silero VAD model, which remains under its
upstream license).

<sub>Built with Kotlin, Jetpack Compose, Media3, libmpv, libtorrent and a lot of glass. ⚡</sub>
