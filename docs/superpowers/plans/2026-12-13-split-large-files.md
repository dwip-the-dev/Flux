# Split Large Files Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Break the largest source files into small, focused files (same package, same declarations, byte-identical bodies) so navigation/debug/merge conflicts shrink, then push a branch so GitHub Actions builds it.

**Architecture:** Mechanical top-level segment moves only — no logic edits. Each new file gets the original package/import header; moved `private` top-level declarations become `internal` (module-only widening, needed for cross-file references). Single classes/objects/functions (e.g. the `FluxViewModel` class, the `PlayerScreen` composable) cannot span files in Kotlin and stay whole — documented, not hacked around.

**Tech Stack:** Kotlin, Jetpack Compose, Gradle (CI: `.github/workflows/android.yml` on PR to `main`).

**Spec:** This plan (user direction 2026-12-13: split big files first, then push for Actions build). Prior context: `docs/superpowers/specs/2026-12-13-vidsrc-moonggetter-design.md` (MoonGetter commit `64c6126` already on this branch).

## Global Constraints

- Behavior-preserving: segment bodies byte-identical except `private`→`internal` on moved declarations.
- Same package for every moved declaration; no renames, no signature changes.
- Verify per file: declaration inventory (kind+name multiset) identical before/after; normalized segment texts identical; brace/paren totals preserved.
- Existing JVM tests are the regression net (`./gradlew test` in CI — this sandbox cannot run a JVM/Android SDK, so PR CI is the compile gate).
- One commit per file (reviewable/revertable), then push branch + open PR to `main`.

## Review Focus

- `private` top-level referenced from a moved segment in another file → must be promoted to `internal` (script does this for every moved private).
- Multi-line annotations (`@OptIn(` … `)`) above a declaration must travel with it (segment walk-up includes contiguous annotation/comment lines).
- Composable helpers used by the one giant `PlayerScreen` function must keep exact names/signatures after moving.
- Unused-import warnings in new/original files are acceptable (warnings, not errors); missing imports are not — full original header is copied to each new file.
- `internal` promotion must not break tests: test source set is a friend module, so `internal` stays visible there.

---

### Task 1: Split `ui/FluxViewModel.kt` (6,889 lines)

**Files:**
- Modify: `app/src/main/java/com/dwip/flux/ui/FluxViewModel.kt` (keeps `homeVisibleRows`, `FluxViewModel`)
- Create: `app/src/main/java/com/dwip/flux/ui/FluxUiState.kt` (HomeFilter, CatalogRow, HomeUiState, DeepLinkInstallRequest, SearchMode, SearchUiState, DetailUiState, PlayerSession, PrefetchedEpisodeStream, DiagnosticState, AddonInstallState)
- Create: `app/src/main/java/com/dwip/flux/ui/FluxViewModelPolicies.kt` (FailoverGuard, PlaybackProgressPersistPolicy, LibraryWritePolicy, ExternalEmbedPolicy, SimilarPolicy, StreamFetchGuard, PreferredSources, SubtitleLanguagePreference, DownloadQueueReorder, StreamFilterRules, SeriesSubscriptions, PinAttemptState, ProfilePinLockoutPolicy, ContinueWatchingPolicy, Top10Policy, AutoplayNextEpisodePolicy, PastedStream)

- [ ] Run splitter for this file; verify inventory equality + segment-text equality.
- [ ] Spot-read new files (package/imports/declaration starts).
- [ ] Commit: `refactor(ui): extract FluxViewModel state and policy objects into own files`

### Task 2: Split `ui/SettingsScreen.kt` (3,719 lines)

**Files:**
- Modify: `app/src/main/java/com/dwip/flux/ui/SettingsScreen.kt` (keeps `SettingsDestination`, `SettingsScreen`)
- Create: `SettingsShared.kt` (authStatusColor, SettingsSubHeader, SettingsSectionLabel, SettingsGroupSection, SettingsHubTile, OverviewStat, VerticalStatDivider, SettingsHairline), `SettingsHubPanel.kt`, `SettingsBackupRestore.kt`, `SettingsAddons.kt` (AddonsPanel, InstalledAddonCard), `SettingsPlugins.kt` (PluginsPanel), `SettingsTrakt.kt` (TraktPanel, launchTraktAuthInBrowser), `SettingsSources.kt` (SourcesSection), `SettingsDownloads.kt` (DownloadsSettingsPanel, InstalledRepoCard), `SettingsDebrid.kt`, `SettingsPlayback.kt`, `SettingsSubtitles.kt`, `SettingsMirrors.kt` — all under `app/src/main/java/com/dwip/flux/ui/`

- [ ] Run splitter; verify inventory/text equality (moved `private` panels → `internal`).
- [ ] Commit: `refactor(ui): split SettingsScreen panels into per-panel files`

### Task 3: Split `ui/PlayerScreen.kt` (3,724 lines) and `ui/DetailScreen.kt` (2,375 lines)

**Files:**
- Modify: `PlayerScreen.kt` (keeps the `PlayerScreen` composable), `DetailScreen.kt` (keeps `DetailScreen`)
- Create: `PlayerScreenModels.kt` (ActiveEngine, playerScrim, playerOverlayEnter, playerOverlayExit, PlayerStallWatchdog, PlayerTrackInfo), `PlayerScreenParts.kt` (PlayerSubOption, DelayStepButton, PauseDetailInfoBlock, languageDisplayName, TrackRowItem, formatTime), `DetailScreenParts.kt` (StreamSortOrder, StickyDetailHeader, SIZE_MB_REGEX, parseSizeMb, MetaCreditRow, CastPortraitItem, TrailerGlassCard, EPISODE_AIR_DATE_FORMATTER, episodeAirCountdown, EpisodeGlassRow, StreamSkeletonCard, FileReleaseGlassCard, MiniPreviewVideoBox), `StreamsBrowserOverlay.kt` (StreamsBrowserOverlay, DownloadSourcesOverlay)

- [ ] Run splitter for both; verify inventory/text equality.
- [ ] Commit per file.

### Task 4: Split `data/Prefs.kt`, `data/StremioAddonClient.kt`, `ui/Components.kt`

**Files:**
- Modify: `Prefs.kt` (keeps ParsedJsonListCache, Prefs), `StremioAddonClient.kt` (keeps StremioAddonClient object), `Components.kt` (keeps FloatingGlassNavBar, ErrorStateBox, NetflixFluxIntroOverlay)
- Create: `data/FavoritePin.kt`, `data/ProfilePin.kt`, `data/PrefsTypeCoercion.kt`, `data/StremioAddonJson.kt`, `data/StremioAddonModels.kt`, `ui/ComponentsImages.kt`, `ui/ComponentsWallpaper.kt`, `ui/ComponentsRows.kt`, `ui/MediaFlags.kt`

- [ ] Run splitter; verify inventory/text equality per file.
- [ ] Commit per file.

### Task 5: Checks, push, PR

- [ ] `git diff --check`, declaration-inventory audit across all touched files, line-count before/after table.
- [ ] Push `refactor/split-large-files`; open PR to `main` (CI: `testDebugUnitTest` + `assembleDebug`).
- [ ] Report PR + Actions run, remaining giant single declarations (next pass), and anything CI flags.
