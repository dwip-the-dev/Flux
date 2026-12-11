# Nuvio Feature Parity — Design

**Intent:** Flux already resembles Nuvio (sources, addons, Nuvio/CloudStream plugins, debrid, torrent, downloads, Trakt/Simkl, library, profiles, subtitles). Copy Nuvio's *features* Flux lacks, reimplemented in Flux's own Kotlin/Compose code. NuvioMobile is GPL-3.0 and Flux is MIT: no Nuvio source is copied; only feature concepts + public API shapes (Plex/Emby/Jellyfin/MDBList/NZB are public formats) inform the work.

**Reference inventory** (NuvioMedia/NuvioMobile `cmp-rewrite` tree, feature dirs by size): player, settings, mdblist (89 files), usenet (80), details, audiosync-ASR, servers (56: Plex/Emby/Jellyfin/MediaBrowser/Silo), streams, simkl, trakt, home, autosync, library, watchprogress, downloads, plugins, profiles, debrid, calendar (29), party (19), trailer (17), tracking, watched/watching, shuffle (13), tmdb, p2p, notifications, cloud, catalog, membership, updater.

**Already in Flux (no work):** player (Exo+MPV/PiP/mini/external), settings, details, streams/resolver, simkl, trakt, home, autosync (VAD), library, watchprogress/history, downloads, plugins, profiles, debrid, p2p, watched, tmdb people, catalogs, cloud debrid browsing.

**This sprint adds (missing in Flux, verified by grep):**
1. Personal media servers — Plex/Emby/Jellyfin/MediaBrowser client parsers + models.
2. MDBList — trending/popular/list catalog client parsers.
3. Release calendar + episode-release notification timing logic.
4. TMDB collections grouping + shuffle-play picker.
5. Usenet NZB parser core + watch-party sync core (pure logic; native engines later).
6. Search history (MRU) in Search UI + in-app trailer playback (WebView embed dialog instead of external YouTube jump).

**Non-goals this sprint:** ASR/Whisper audio sync (native model), full NNTP Usenet engine, live party transport, Android TV UI, app-icon changer, in-app updater, membership/paid features, iOS/desktop/TV clients. No build/push until all subagents return; then central integration review + one push + GitHub Actions build.

**Constraints:** subagents own disjoint files only (no shared hotspots except S6's two screens); pure-JVM-testable logic gets unit tests in new test files; no commits/pushes/builds by subagents; secrets never in URLs (header auth for servers).
