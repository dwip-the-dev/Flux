# Flux — Privacy Policy

_Last updated: 2026-12-28_

Flux is an open-source Android media client. This page explains, in plain
language, what the app stores on your device and what (if anything) leaves it.
The same summary is shown inside the app under **Settings → Legal & Privacy**.

## 1. What stays on your device

Everything you configure or watch is stored in the app's **private storage**
on this phone (app-private SharedPreferences and files that other apps cannot
read). There is no Flux account server and no cloud sync of your data.

Stored locally:

- Profiles (name, avatar, PIN hash), watchlist, history, watched episodes,
  ratings, playback progress and the release calendar cache.
- Addons, Nuvio/CloudStream plugins, custom lists, stream filters and
  source/mirror overrides.
- API keys and sign-in tokens you enter yourself (TMDB, Trakt, Simkl, AniList,
  debrid services, TorrServe). They are used only to call the services you
  configured and are never sent to Flux.
- Playback, subtitle, download, ambient-light and legal/analytics settings.
- Downloaded media files (in the folder you picked) and the cached update APK.
- A crash log (`cacheDir/crash.log`) written only for diagnostics; it is not
  uploaded anywhere.

## 2. What leaves your device

Flux contacts only the services needed for the features you use:

- **Sources, addons and metadata providers** you enabled (for example
  Cinemeta/TMDB, addon manifests, scraper sites, debrid APIs, Trakt/Simkl).
- **GitHub** for the in-app update check and the admin announcement feed
  (`fluxStream/announcement.json`).
- **FluxWeb/FluxStream**, only when you start the local "Play in Browser"
  server; traffic stays on your local network.

### Anonymous usage analytics (optional)

By default Flux sends a minimal, anonymous ping to the project's own
Datalytics endpoint: an app-open event, a foreground heartbeat, and a one-time
download count. It contains **no device ID, no personal data and no cookies**
(Datalytics derives a cookieless visitor hash server-side).

You can turn this off at any time in **Settings → Legal & Privacy →
Anonymous usage analytics**. When off, no telemetry requests are sent from
this device at all.

## 3. Permissions

- **Internet / network state** — playback, addons, updates.
- **Notifications (Android 13+)** — new-episode alerts and announcer notices;
  requested once on first launch and re-requestable in Settings.
- **Camera** — only used when you open the QR scanner, to read a setup code.
- **Install packages / storage access** — only to install an update APK or
  download media, with your confirmation.

## 4. Content disclaimer

Flux does not host, store or distribute any media. It is a client for publicly
available sources and addons that you choose to use. See
[DISCLAIMER.md](../DISCLAIMER.md) for the full legal notes.

## 5. Security

Found a vulnerability? Please report it privately — see
[SECURITY.md](../SECURITY.md).

## 6. Changes

This policy may be updated; the file history on GitHub is the change log.
