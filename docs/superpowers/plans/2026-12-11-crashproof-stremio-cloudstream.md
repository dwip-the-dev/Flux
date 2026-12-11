# Crash-Proofing + Stremio/CloudStream Parity Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development. Steps use checkbox (`- [ ]`) syntax.

**Goal:** No crashes from manual stream selection / detail races; Stremio catalog/config/meta + AniList + CloudStream filters landed with tests.

**Spec:** `docs/superpowers/specs/2026-12-11-crashproof-stremio-cloudstream-design.md`

## Global Constraints
- PlayerScreen.kt is owned by the in-flight stability wave (T2): no edits there this wave.
- Stale async completions must never overwrite newer UI state (token/identity guards everywhere).
- No commit/push/Gradle by subagents. One owner per file.

## Review Focus
- Cancelled fetch must not clear loading state for a newer fetch.
- Double-tap on a stream must launch the player at most once per resolved option.
- Empty options must never reach the player session.
- Catalog URL building must preserve query-suffix credentials exactly once.

---
### W1: Manual-stream pipeline guards — `ui/FluxViewModel.kt` (+ test)
- [ ] `openDetail`: capture target item id; bail on success AND error if `detailState.item?.id != targetId` (also guard cache-hit synchronous path unaffected)
- [ ] `fetchStreamsForDetail`: incrementing fetch token captured per call; publishBatch/final/autoplay apply only if token still current AND item id still matches; cancelled fetch must not clear a newer fetch's loadingStreams
- [ ] `resolveAndPlay`: tracked `resolveJob` (cancel previous), completion guard by token + resolvingFile identity; `launchPlayer` early-return on empty options; manual override (forceChooser) still works
- [ ] `closeDetail`/`dismissStreamSheet` cancel resolveJob
- [ ] Pure guard logic extracted (`StreamFetchGuard`) + `StreamFetchGuardTest.kt`

### W2: Streams overlay hardening — `ui/DetailScreen.kt`
- [ ] Filter remembers keyed by item.id + activeEpisodeLabel; selectedProvider resets to "All" when provider disappears
- [ ] LazyColumn stream keys guaranteed unique (append index to infoHash key)
- [ ] Resolved-option rows: stable keys, click safe against list shrinkage (VM bounds-guard is primary)
- [ ] `parseSizeMb` replaced by `Util.sizeToBytes`

### W3: Stremio parity — `data/StremioAddonClient.kt` (+ test)
- [ ] Catalog extraProps model + manifest parsing (genre options, search, skip)
- [ ] `buildCatalogUrl(base, type, id, extra)` with segment encoding + querySuffix preserved once; genre/search/skip extras
- [ ] Meta links parser (cast/director/imdb/yt trailer links)
- [ ] Addon configurable flag + config URL builder
- [ ] `StremioParityTest.kt` fixtures

### W4: AniList tracking client — create `data/AniListClient.kt` (+ test)
- [ ] GraphQL payload builders: search media, save library entry (status/progress/score), viewer query
- [ ] Response parsers into own models; status enum mapping both ways
- [ ] `AniListClientTest.kt` fixtures; no token in URLs (Authorization header param only)

### W5: CloudStream filters — `data/CloudStreamClient.kt` (+ test)
- [ ] `CloudStreamFilters` pure post-filter engine over existing search-item model (type/year/genre/status/sub-dub text/quality), sort options
- [ ] `CloudStreamFiltersTest.kt`

### W6: Crash diagnostics — `FluxApp.kt` (+ test)
- [ ] `CrashLogWriter.formatCrashReport(...)` pure formatter + default uncaught-exception handler persisting to `cacheDir/crash.log` (bounded), delegating to previous handler; best-effort torrent stop
- [ ] `CrashLogTest.kt`

### W7 (after T2): PlayerScreen crash-proof pass — `ui/PlayerScreen.kt`
- [ ] `options.getOrNull(activeIndex)` fallbacks everywhere, `!!` removal, track-list bounds, MPV node parse safety net

### Integrate
- [ ] Review all diffs, commit (incl. pending build-script Properties fix), push, CI to green
