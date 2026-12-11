# Crash-Proofing + Stremio/CloudStream Parity — Design

**Intent:** Eliminate the user-visible crashes (especially during playback start and manual stream selection), and port the remaining signature Stremio + CloudStream features Flux lacks.

**Crash root causes (evidence from code):**
- `openDetail` async completion applies `detailState` unconditionally — slow fetch for A overwrites newer B (wrong detail / mismatched files).
- `fetchStreamsForDetail` publishBatch + final result overwrite `detailState` with no identity/token guard; autoPlay can launch the wrong title.
- `resolveAndPlay` launches untracked `viewModelScope.launch` jobs: rapid taps race, late completions overwrite `resolvedOptions`, player double-launches.
- `launchPlayer` accepts empty options (activeIndex coerced to 0 into an empty list — downstream index crashes in player).
- Streams overlay: LazyColumn keys can collide for duplicate infoHash rows; provider filter persists across episodes (remember keyed only by item.id), hiding new streams.
- No persisted crash diagnostics: crashes vanish without traces.

**Feature gaps (verified by grep):** no Stremio catalog extraProps (genre/search/skip), no addon configurable/config-URL parsing, no meta links parsing, no AniList/MAL tracking (CloudStream sync), no CloudStream search post-filters.

**Approach:** identity/token guards + tracked jobs in the manual-stream pipeline; overlay key/filter hygiene; Stremio catalog/config/meta-link parsers in `StremioAddonClient`; AniList GraphQL client (pure builders/parsers); CloudStream filter engine; crash log persistence in `FluxApp`. PlayerScreen crash wave runs **after** T2 (stability wave) finishes editing that file — sequential, not parallel. No new dependencies; GPL/source-copy rules as before (public API formats only).
