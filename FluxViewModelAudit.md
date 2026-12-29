# FluxViewModel State Audit (read-only)

Scope: `/public/Flux/app/src/main/java/com/dwip/flux/ui/FluxViewModel.kt` (and adjacent policies). Focus: state management, profile switching, sync jobs, history/watchlist, cancellation, memory. No code changes made.

## Findings

### 1. Unbounded `detailCache` — memory growth
- **File:line**: `FluxViewModel.kt:134`
- **Severity**: Medium
- **Description**: `detailCache` is a plain `mutableMapOf<String, MediaDetail>()` with no eviction. Every opened detail (and enrichment) is retained for the lifetime of the ViewModel, including after `closeDetail()`. `hardRefreshHome()` (line 1035) is the only place it is cleared.
- **Repro**: Open many distinct titles in a long session; heap retains all `MediaDetail` (episodes, files, cast).
- **Fix**: Bound with an LRU (e.g. LinkedHashMap with access-order + removeEldestEntry) or clear entries in `closeDetail()` when not prefetching.

### 2. `switchProfile` does not cancel all in-flight jobs
- **File:line**: `FluxViewModel.kt:4578` (cancellation block lines 4609–4624)
- **Severity**: High
- **Description**: The cancellation list covers sync/stream/detail/search/home jobs but omits `traktPollJob`, `simklPollJob`, `stremioLinkJob`, `debridVerifyJob`, `updateCheckJob`, `updateDownloadJob`, `personFetchJob`, `introFetchJob`, `subtitleFetchJob`, `playerSourceJob`, `lanPollJob`/`lanStartJob`. Polling/auth jobs started under profile A can complete under profile B and mutate `traktConnected`/`simklConnected`/`stremioCoreConnected`/prefs or set busy flags, because their guards only check `mySeq`, not `profileGeneration`.
- **Repro**: Start Trakt device auth on profile A, switch to profile B before completion; the auth callback can flip B's connected state / username.
- **Fix**: Cancel every tracked Job in `switchProfile` (and bump their seq tokens) before the reload, mirroring the existing list; add `profileGeneration` checks to poll-job publish sites.

### 3. Stale profile-scoped caches not cleared on switch
- **File:line**: `FluxViewModel.kt:4578` (publish block 4663–4711)
- **Severity**: Medium
- **Description**: `detailCache`, `calendarRefs`/`calendarItems`, `subscribedItemCache`, `lastSearchedQuery`/`lastSearchedMode` are not reset. `detailCache` in particular can serve the previous profile's detail (including files) for the same item id; `subscribedItemCache` accumulates across profiles.
- **Repro**: Open an item under profile A, switch to profile B, reopen same item → cached detail (and any parental-filtered files) from A is shown.
- **Fix**: Clear `detailCache`, `calendarRefs`/`calendarItems`, and `subscribedItemCache` in `switchProfile`; reset search bookkeeping.

### 4. `refreshCalendarRefs` swallows `CancellationException`
- **File:line**: `FluxViewModel.kt:275` (`runCatching { CinemetaSource.detail(seriesItem) }`)
- **Severity**: Medium
- **Description**: `runCatching` catches `CancellationException`, so a cancelled/superseded calendar refresh (profile switch, newer visit) keeps issuing network calls and only stops at the next `ensureActive()`/seq check. Combined with the swallowed exception, cancellation propagation is delayed.
- **Repro**: Trigger two rapid calendar refreshes; the first continues fetching details in the background.
- **Fix**: Re-throw on `CancellationException` (or use a helper that does not swallow it) inside the loop.

### 5. `syncTraktFull` fast-path missing generation guard
- **File:line**: `FluxViewModel.kt:6489–6492`
- **Severity**: Medium
- **Description**: The last-activities fast path sets `traktSyncBusy = false` when `mySeq == traktSyncSeq`, but does not check `gen == syncGeneration.get()`. If a profile switch occurs, an in-flight old sync's early return can clear the busy flag for the new profile (and `mySeq` may still match if no new sync started).
- **Repro**: Connect Trakt under profile A, switch to profile B, wait for A's silent sync fast-path to complete → B's `traktSyncBusy` cleared spuriously / stale status.
- **Fix**: Guard the early return with `gen == syncGeneration.get() && mySeq == traktSyncSeq`.

### 6. `advanceNextUpAfterEpisode` lacks profile guard
- **File:line**: `FluxViewModel.kt:4093` (publishes at 4080/4139)
- **Severity**: Medium
- **Description**: This path writes `history` and persists it without checking `playbackProfileGeneration == profileGeneration`. If playback outlives a profile switch, the next-up entry is published into the new profile's history.
- **Repro**: Play an episode under profile A, switch profiles before completion threshold, let the async advance land.
- **Fix**: Early-return when `playbackProfileGeneration != profileGeneration`; also guard the history publish.

### 7. `subscribedItemCache` unbounded + not profile-scoped
- **File:line**: `FluxViewModel.kt:735`
- **Severity**: Low
- **Description**: Cache grows with every watchlist/history/record item ever seen and is never pruned on profile switch or item removal, retaining `MediaItem` references across profiles.
- **Repro**: Long usage across multiple profiles; memory accumulates.
- **Fix**: Rebuild from the active profile's current library on switch instead of retaining a global cache; cap size.

### 8. `failedFailoverKeys` unbounded within a session
- **File:line**: `FluxViewModel.kt:234`
- **Severity**: Low
- **Description**: Set accumulates failed failover keys for the whole playback session; only cleared in `launchPlayer` (line 3141). Not a cross-session leak, but grows with repeated failovers.
- **Repro**: Repeated failovers on one title without relaunching player.
- **Fix**: Cap or clear on successful failover / source switch.

### 9. `calendarRefs` not invalidated on profile switch (stale publish)
- **File:line**: `FluxViewModel.kt:240–244` and `switchProfile` (4594)
- **Severity**: Low
- **Description**: `calendarSeq` is bumped in `switchProfile`, but existing `calendarRefs`/`calendarItems` remain published until a new refresh completes, so the Calendar tab can show the previous profile's airing refs.
- **Repro**: Switch profiles, open Calendar tab before refresh lands.
- **Fix**: Reset `calendarRefs = emptyList()` and `calendarItems = emptyMap()` in `switchProfile`.

### 10. `removeHistoryItem` remote-write ordering assumption
- **File:line**: `FluxViewModel.kt:5725–5754`
- **Severity**: Low
- **Description**: `removedEntries` is derived via `historyBeforeRemove.filterNot { it in updated }`. This relies on `HistoryEntry` structural equality and on `updated` retaining the same instances; if a newer history mutation lands between the two snapshots, the diff can be empty and the Trakt/Simkl removal (watched=false) is skipped, leaving the item resurrectable by the next full sync.
- **Repro**: Rapid remove + sync; removal not pushed remote.
- **Fix**: Compute removed entries by key (item id/imdbId + season/episode) rather than instance equality.

### 11. `clearHistory`/`clearWatchlist` synchronous prefs writes on main thread
- **File:line**: `FluxViewModel.kt:5757–5767`
- **Severity**: Low
- **Description**: `history = prefs.clearHistory()` and `watchlist = prefs.clearWatchlist()` parse/serialize SharedPreferences synchronously on the main thread; for large libraries this can jank.
- **Repro**: Clear a large history on a low-end device.
- **Fix**: Move the prefs clear to IO (like `enqueueLibraryPersist`) and publish the empty list on completion.

### 12. `detailCache` not profile-scoped / not cleared on switch
- **File:line**: `FluxViewModel.kt:1686,1736,1766,1866,1898,1963,2007,4095`
- **Severity**: Medium
- **Description**: Detail cache key is `${source.key}:${id}` only; no profile dimension. Cached detail (including `matchedFiles`) from one profile is reused for another, bypassing parental-filtered stream filtering that happens at fetch time.
- **Repro**: View a title under an adult profile, switch to a kids profile, open the same title → cached files from adult profile shown.
- **Fix**: Include active profile id in the cache key or clear `detailCache` on `switchProfile`.

## Notes
- Cancellation discipline is generally good (seq tokens, `ensureActive`, job cancellation) but inconsistent across poll/auth jobs (see finding 2).
- Generation guards (`syncGeneration`, `simklSyncGeneration`, `stremioSyncGeneration`, `profileGeneration`) are the right pattern; ensure all new async publishes re-check them.
- No modifications were made.