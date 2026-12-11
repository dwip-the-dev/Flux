# Torrent + Player Stability Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (parallel subagents, disjoint files). Steps use checkbox (`- [ ]`) syntax.

**Goal:** Rock-stable torrent streaming + player failover (no infinite hangs).

**Architecture:** Harden `TorrentStreamEngine` (bounded waits/retries), `PlayerScreen` (stall watchdog, stale-state, lifecycle, audio focus), `FluxViewModel` (failover guard, resume tracking), `MainActivity`/PiP overlay (auto-enter PiP), and `ExternalPlayerIntents` (VLC-first specs). Pure policies extracted for JVM tests.

**Tech Stack:** Kotlin, Media3 ExoPlayer, libmpv, libtorrent4j, Compose. No new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-11-torrent-player-stability-design.md`

## Global Constraints
- No libVLC dependency (v4 EAP + native collisions with mpv); VLC is external-intent only.
- Subagents: no commit/push/Gradle. One owner per existing file.
- Stalls must become errors that feed the existing failover chain — never silent infinite waits.

## Review Focus
- Piece-wait abort must not kill healthy slow starts (budget scales with progress).
- Failover guard must not block legitimate fast manual source switches.
- Lifecycle pause must not pause during PiP or while user paused intentionally.
- MPV surface change must not leak TextureView or deadlock the MPV thread.
- External VLC intent must fall back to chooser when VLC is absent.

---
### Task 1 (S1): Torrent engine hardening — `TorrentStreamEngine.kt` only (+ test)
- [ ] Pure `TorrentStallPolicy`: metadata timeouts ladder, piece-wait budget, first-piece extension decision
- [ ] Metadata fetch retry (3 attempts, escalating), progress-aware first-piece budget (30s base, extend to 90s cap while peers/progress alive)
- [ ] `streamRange`: bounded piece wait (~45s) with periodic deadline refresh; IOException (client gone) exits quietly
- [ ] Stats phase surfaces "Stalled" when progress flatlines while handle active
- [ ] Tests: `TorrentStabilityTest.kt` pinning policy decisions

### Task 2 (S2): PlayerScreen stability — `ui/PlayerScreen.kt` only (+ test)
- [ ] `PlayerStallWatchdog` pure policy + parent-level watchdog: buffering & no position advance >20s → existing error/failover path, once per stall episode
- [ ] `rememberUpdatedState` for session/callbacks in Exo+MPV engine views (stale-capture fixes D-H4/M3/M4)
- [ ] Next-episode reset: position/duration/buffered keyed by episode label
- [ ] Lifecycle pause/resume (not in PiP), Exo `handleAudioFocus`, MPV audio-focus request/abandon
- [ ] MPV: reset initial-seek on URL change; surface detach returns false + release after detach
- [ ] Speed reapplied on engine (re)bind; external-player button uses `ExternalPlayerIntents.vlcSpec` first, chooser fallback
- [ ] Tests: `PlayerStallTest.kt` for watchdog policy

### Task 3 (S3): Session/failover hardening — `ui/FluxViewModel.kt` only (+ test)
- [ ] `FailoverGuard` pure policy + loop guard in `tryAutoFailover` (same-failure repeats within 5s ignored; manual switch path unaffected)
- [ ] `savePlaybackProgress` also advances `playerSession.resumePositionMs` for the active session
- [ ] PiP-close path preserves last known duration (no more duration wipe)
- [ ] `onCleared()`: stop torrent engine
- [ ] Tests: `FailoverGuardTest.kt`

### Task 4 (S4): PiP + mini-player + config stability — `MainActivity.kt`, `ui/PipAndProfileOverlays.kt`, `AndroidManifest.xml`
- [ ] PiP params: `setAutoEnterEnabled(true)` + `setSeamlessResizeEnabled(true)` on API 31+
- [ ] Mini-player: onPlayerError → visible error state; MPV-preferred options show refusal message instead of black Exo attempt
- [ ] Manifest `configChanges` += `fontScale|density`
- [ ] No signature changes to FluxRoot callers beyond same-file plumbing

### Task 5 (S5): External player intents — `data/ExternalPlayerIntents.kt` only (+ test)
- [ ] `Spec(packageName, extras: Map<String,String>)`; `vlcSpec(title,startMs)`, `mxSpec(title,startMs)`, `chooserSpec(title)`; known packages list
- [ ] Tests: `ExternalPlayerIntentsTest.kt` (packages, extras, blank-title omission)

### Task 6: Integrate, push, build
- [ ] Confirm parity CI run 48756645058 result; fix if red before stacking
- [ ] Review diffs, one commit, push, watch Actions, iterate on failures
