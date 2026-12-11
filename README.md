# Flux

Flux is a native Android streaming client built with Jetpack Compose. It scrapes public indexers, resolves multi-hop redirect chains down to direct CDN stream URLs, and plays them with ExoPlayer or libmpv.

## Features

- **Indexers** — HDHub4u and 4KHDHub scrapers (search, home catalogs, details, episodes), plus opt-in torrent indexes **1337x** (HTML listing scraper: search/category rows, detail-page magnets, mirrors + base-URL override), **YTS** (JSON API client: `list_movies`/`movie_details`, hashes/qualities/seeds per torrent), **Knaben** (meta-search API aggregating many trackers — TPB, 1337x, YTS, NyaaSi… — with inline magnets), and **UIndex** (HTML listing scraper with inline magnets). All are off by default — enable them in Settings → Sources. Results are handed to the existing torrent/debrid pipeline as magnet `FileLink`s.
- **Additional sources** — Internet Archive (public-domain/CC films via archive.org) and TMDB (metadata-only discovery/search/details, no playable streams), registered in `Sources` alongside the indexers above, with Settings toggles (Archive on by default; TMDB needs your API key).
- **Custom sites** — generic WordPress source driven by a site base URL plus selector config, and generic torrent-site search for user-configured sites (data-layer cores; site and selectors are supplied by the caller).
- **Local torrent library** — magnet and `.torrent` import with offline search over a local index (`LocalTorrentIndex` data core).
- **Stream resolver** — follows HubCloud / GDFlix / HubDrive / GreenMotors / HBLinks / GamerXyt chains to signed direct MP4/MKV URLs, with quality and size detection.
- **Playback** — Media3 ExoPlayer with libmpv fallback, HLS support, PiP, in-app mini player, and resume tracking; a stall watchdog (20s with no progress while buffering during intended playback) triggers auto-failover to another source.
- **Subtitles** — OpenSubtitles search, embedded track switching, and auto subtitle sync.
- **Downloads** — foreground download service with resumable transfers and quality selection.
- **Library** — watchlist, history, continue watching, profiles, and household onboarding.
- **Collections, lists & calendar** — collections/shuffle helpers (TMDB collection and franchise grouping, shuffle/episode picks), an MDBList client core, and release-calendar logic (upcoming/grouped airdates) as data-layer models/cores.
- **Personal media servers** — Plex/Emby/Jellyfin/MediaBrowser client core with sign-in helpers (Plex PIN, Emby/Jellyfin username/password) and section/item/search models and parsers.
- **Local cache** — live SQLite cache (`flux.db`, built-in `android.database`) for resolved streams (with media/episode-guide tables), used by the stream resolver.
- **Integrations** — Stremio addons, Nuvio and CloudStream plugin repositories, Trakt/Simkl sync, debrid accounts (TorBox, AllDebrid), and TorrServe/libtorrent streaming.
- **Account sign-in** — Stremio Account (email/password, optional Core sync) and AniList token cards in Settings → Trakt, Simkl & Lists, backed by `StremioCoreSync`/`AniListClient` cores; browser sign-in for Trakt (Chrome/system browser via the Nuvio-style OAuth flow: authorize → `flux://trakt-auth` deep-link return → code exchange, with the WebView 1-tap kept as a no-API-key fallback) and in-app WebView sign-in for Simkl (no code pasting), with manual device-code/token methods under "Advanced (manual)".
- **Diagnostics** — crash log persisted to `cacheDir/crash.log`.
- **UI** — edge-to-edge Compose Material 3 with a custom liquid-glass design system.

## Stack

- Kotlin 2.3.0, Jetpack Compose (BOM 2026.06.01), Navigation Compose
- Media3 1.5.1, mpv-android-lib, libtorrent4j
- OkHttp 4.12, Jsoup 1.18, kotlinx.coroutines, Coil
- SQLite local cache (built-in)
- minSdk 24 · targetSdk 35 · compileSdk 36

## Build

```bash
# Requires JDK 17+ and Android SDK platform 36 / build-tools 36
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Tests

The scraper layer is pure JVM code and can be exercised without a device:

```bash
./gradlew test
```

## Structure

```
app/src/main/java/com/dwip/flux/
├── MainActivity.kt        # Navigation shell, PiP, deep links
├── FluxApp.kt             # Application wiring, image loader
├── data/                  # Sources, resolver, clients, engines, prefs; servers, lists/calendar, local DB/index, login helpers
└── ui/                    # Compose screens, glass components, theme
```

## Legal & disclaimer

Flux is a client app: it does not host, store, or distribute any media or torrents — its sources (including the 1337x and YTS scrapers) only read listings/metadata that third-party sites serve publicly and pass stream/torrent links to services you configure. Flux is not affiliated with those sites or services, and you are responsible for only accessing content you have the right to access and for complying with copyright law and each site's terms. See [DISCLAIMER.md](DISCLAIMER.md) for the full notes, including rights-holder/takedown handling.

## License

MIT — see [LICENSE](LICENSE). The MIT License covers the Flux **code only**; it grants no rights in any third-party media, artwork, or metadata the app may display.
