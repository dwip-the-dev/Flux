# Nuvio Parity Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development to implement task-by-task (user supplied parallel-subagent execution). Steps use checkbox (`- [ ]`) syntax.

**Goal:** Add the six missing Nuvio feature slices to Flux as reimplemented Kotlin code with tests.

**Architecture:** Each subagent owns disjoint new files (plus S6's two screens). Main agent reviews/integrates all slices, then one commit + push triggers GitHub Actions (`testDebugUnitTest assembleDebug`).

**Tech Stack:** Kotlin 2.3.0, Compose, OkHttp via existing `Http`, org.json, JUnit4. No new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-11-nuvio-parity-design.md`

## Global Constraints
- Nuvio is GPL-3.0, Flux is MIT: reimplement from public API formats, never copy Nuvio source.
- Subagents: no git commit/push, no Gradle build (user: build once at the end via CI).
- Server tokens go in headers only, never query strings.
- New tests live in new `*Test.kt` files (no editing `ScraperUnitTest.kt`).

## Review Focus
- Malformed/empty server or MDBList JSON must yield empty lists, never crash.
- NZB with missing segment sizes / huge counts must not OOM or overflow Long.
- Calendar math across DST/timezones and already-aired episodes (no past notifications).
- Search-history MRU dedupe case-insensitively, cap 20, survives blank queries.
- Trailer WebView must destroy on dispose and block non-YouTube navigation.

---
### Task 1 (S1): Personal media servers client
**Files:** Create `app/.../data/PersonalMediaServerClient.kt`, `app/src/test/.../PersonalMediaServerClientTest.kt`
**Interfaces:** Produces `ServerKind {PLEX, EMBY, JELLYFIN, MEDIA_BROWSER}`, `ServerItem`, `ServerSection`, `parsePlexSections/MediaItems`, `parseEmbyItems`, `authHeaders(kind, token)` (X-Plex-Token / X-Emby-Token headers), URL builders.
- [ ] Parsers handle Plex MediaContainer JSON, Emby/Jellyfin Items JSON, missing fields
- [ ] Tests: fixtures for each server type + empty/malformed JSON

### Task 2 (S2): MDBList client
**Files:** Create `data/MdbListClient.kt`, test `MdbListClientTest.kt`
**Interfaces:** Produces `MdbListEntry(id,title,year,imdbId,tmdbId,poster,rating)`, `parseListJson`, `parseTrendingJson`, list URL builders (api key passed as header value param, not embedded in code).
- [ ] Parsers map MDBList movie/tv entries onto entries; unknown fields ignored
- [ ] Tests: movie + show fixtures, malformed JSON

### Task 3 (S3): Release calendar + notification timing
**Files:** Create `data/ReleaseCalendar.kt`, test `ReleaseCalendarTest.kt`
**Interfaces:** Consumes `(MediaItem-ish episode refs: title, season, episode, airEpochMs, watched)`; produces `upcoming(...)`, `groupByDay(zone)`, `nextNotificationInstant(now, zone)`, `nextEpisodeFor(series eps, watched set)`.
- [ ] DST-safe day grouping via java.time ZoneId; past items excluded
- [ ] Tests: sorting, grouping, next-episode with gaps/specials

### Task 4 (S4): Collections + shuffle picker
**Files:** Create `data/CollectionsAndShuffle.kt`, test `CollectionsShuffleTest.kt`
**Interfaces:** Produces `parseTmdbCollection(json)`, `groupByFranchise(items)`, `pickShuffle(pool, excludeKey, random: Random): T?` (seeded for tests).
- [ ] Collection parts sorted by release/date order; shuffle respects exclusion, empty pool null
- [ ] Tests: collection parse, franchise grouping, seeded pick determinism

### Task 5 (S5): Usenet NZB parser + watch-party sync core
**Files:** Create `data/UsenetNzb.kt`, `data/WatchPartySync.kt`, test `UsenetPartyTest.kt`
**Interfaces:** Produces `parseNzb(xml): NzbFile(name,sizeBytes,segments)` best-file pick; party code gen, sync payload JSON encode/decode, `driftAction(localMs, hostMs)` (none/nudge/seek) with thresholds.
- [ ] NZB: sizes summed from segment bytes when present; malformed XML yields empty, no throw
- [ ] Party: payload round-trip, drift thresholds boundary tests

### Task 6 (S6): Search history + in-app trailer
**Files:** Create `data/SearchHistoryStore.kt`; Modify `ui/SearchScreen.kt`, `ui/DetailScreen.kt`; test `SearchHistoryStoreTest.kt`
**Interfaces:** Store: `record(query)`, `history()`, `clear()` backed by `flux_prefs` (already backup-excluded), MRU cap 20. SearchScreen: history chips above Trending when query empty + not searched; submit records. DetailScreen: trailer tap opens embed dialog (WebView `youtube.com/embed/{ytId}`, destroyed on dispose, external-link fallback button) instead of ACTION_VIEW.
- [ ] Store tests: MRU order, case-insensitive dedupe, cap, blank ignored
- [ ] UI compiles against existing signatures only (no VM/MainActivity edits)

### Task 7 (main agent): App icon from user-provided artwork
**Files:** Create `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher{,_round,_foreground}.png`; modify `mipmap-anydpi-v26/ic_launcher{,_round}.xml`, `values/strings.xml` if needed (bg color resource)
- [ ] Resize provided 1024 art to legacy densities (48/72/96/144/192) + adaptive foreground (108/162/216/324/432)
- [ ] Adaptive icon: dark purple-black background color + foreground PNG (logo sits in safe zone)

### Task 8: Integrate + push + build
- [ ] Review each subagent diff for scope/conflicts; `git status` clean except intended files
- [ ] One commit, push `main` with transient token, watch Actions run to completion
- [ ] Report run URL + failures fixed if any; remind token rotation
