# Flux

Flux is a native Android streaming client built with Jetpack Compose. It scrapes public indexers, resolves multi-hop redirect chains down to direct CDN stream URLs, and plays them with ExoPlayer or libmpv.

## Features

- **Indexers** — HDHub4u and 4KHDHub scrapers (search, home catalogs, details, episodes).
- **Stream resolver** — follows HubCloud / GDFlix / HubDrive / GreenMotors / HBLinks / GamerXyt chains to signed direct MP4/MKV URLs, with quality and size detection.
- **Playback** — Media3 ExoPlayer with libmpv fallback, HLS support, PiP, in-app mini player, and resume tracking.
- **Subtitles** — OpenSubtitles search, embedded track switching, and auto subtitle sync.
- **Downloads** — foreground download service with resumable transfers and quality selection.
- **Library** — watchlist, history, continue watching, profiles, and household onboarding.
- **Integrations** — Stremio addons, Nuvio and CloudStream plugin repositories, Trakt/Simkl sync, debrid accounts (TorBox, AllDebrid), and TorrServe/libtorrent streaming.
- **UI** — edge-to-edge Compose Material 3 with a custom liquid-glass design system.

## Stack

- Kotlin 2.3.0, Jetpack Compose (BOM 2026.06.01), Navigation Compose
- Media3 1.5.1, mpv-android-lib, libtorrent4j
- OkHttp 4.12, Jsoup 1.18, kotlinx.coroutines, Coil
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
├── data/                  # Sources, resolver, clients, engines, prefs
└── ui/                    # Compose screens, glass components, theme
```

## License

MIT
