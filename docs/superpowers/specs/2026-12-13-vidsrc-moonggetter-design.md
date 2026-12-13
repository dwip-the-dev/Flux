# VidSrc → MoonGetter Pipeline — Design

Date: 2026-12-13. Status: implemented (opt-in, off by default).

## Intent

Add a TMDB-keyed stream source following the Search → Embed → Extract
pipeline: TMDB id (already resolved by Flux's catalog/detail flow into
`MediaDetail.moviedbId`) → VidSrc embed URL → MoonGetter host extractor →
direct playback URL. No browser/WebView is involved.

## Approaches considered

1. **MoonGetter via its Ktor client** (`KtorMoonClient` +
   `ktor-client-okhttp`). Rejected: `ktor-client-okhttp` 3.6 resolves
   OkHttp 5 into an app built on OkHttp 4.12 (Media3 datasource), for no
   benefit over the app's existing client.
2. **MoonGetter via its OkHttp client module**
   (`moongetter-client-okhttp`). Rejected for now: that module (and
   `moongetter-client-cookie-java-net`) is **not published** for
   2.0.0-beta02 on Maven Central (verified 404); only master has it.
3. **MoonGetter `-jvm` artifacts + a Flux-owned OkHttp `MoonClient`**
   (chosen). `MoonClient` is a two-method interface, so Flux implements it
   over `Http.playerClient` (shared cookie jar/timeouts/header filtering)
   with Ktor-adapter semantics, while never honoring upstream's
   `disableSSLValidation=true` default. MoonGetter has no Android AAR
   variant in beta02, so the app consumes the plain-JVM jars exactly like
   MoonGetter's own Android sample consumes its JVM projects.

## Design

- `data/VidSrcMoonGetterSource.kt`
  - `buildEmbedUrl`: `<base>/embed/movie?tmdb={id}` /
    `<base>/embed/tv?tmdb={id}&season={s}&episode={e}` (default base
    `https://vidsrc.net`, overridable). Fails closed on non-positive ids,
    partial/out-of-range season+episode, non-http bases.
  - `extractIframeSrc` / `extractDataApiUrl`: mine the embed page (Jsoup)
    for a static player iframe, or the JS-gated `data-api` endpoint whose
    JSON `src` is the gate URL (today's vsembed/vidsrc shape; reused
    `CineproSource.VidApi.parseVsSrcJson`).
  - `videosToFileLinks`: MoonGetter `Video`s → instant-play `FileLink`s
    (GET only, http(s) only, deduped, headers validated, embed Referer
    filled in, HLS detected).
  - `fetchStreams`: embed → candidates → `MoonGetter.get` per candidate →
    first non-empty mapping wins; if the embed is the JS-gated VidSrc
    backend itself, fall back to the proven `CineproSource.VidApi` chain.
    Cancellation is never swallowed by the failure guards.
- `data/FluxMoonClient.kt`: OkHttp `MoonClient` (see approach 3).
- Wiring follows the existing TMDB-keyed sources exactly:
  `Prefs.vidsrcMoonGetterEnabled` (default **false**), `FluxViewModel`
  toggle key `"vidsrc"` + a parallel job in `fetchStreamsForDetail`
  (addon-sized timeout), Settings toggle row + preferred-source label.
- Tests first (TDD): `VidSrcMoonGetterTest`, `FluxMoonClientTest` —
  embed building, iframe/data-api mining, Video mapping, query/form
  helpers. Pure-JVM, no network, per house pattern.

## Known risks / follow-ups

- MoonGetter 2.0.0-beta02 jars are Java 21 bytecode built with Kotlin
  2.4.21; Flux compiles with Kotlin 2.3 / Java 17. CI (`testDebugUnitTest`
  + `assembleDebug`) is the verification gate — this sandbox cannot run a
  JVM or the Android SDK at all.
- VidSrc mirror domains rotate and may reset connections by region; the
  base URL is a parameter for exactly this reason. Future work: a
  Settings base-URL override like the other indexers, and TMDB-id
  resolution from IMDb/title (à la `CinextmaSource`) when `moviedbId` is
  absent, plus wiring the next-episode autoplay prefetch path.
- MEGA/Abyss bundle extractors return device-local proxy URLs that only
  live while this process does; they map like other videos (labelled by
  server name) and will simply fail after process death.
