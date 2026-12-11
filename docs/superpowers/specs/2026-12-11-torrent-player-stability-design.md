# Torrent Engine + Player Stability — Design

**Intent:** Make the two playback paths "insane"/rock-stable, borrowing Stremio's torrent-to-HTTP streaming model and VLC-style external playback, without destabilizing dependencies.

**Evidence (root causes found in code):**
- Torrent HTTP `streamRange` waits for a missing piece with **no timeout** — a dead swarm stalls the player forever.
- Metadata fetch is one 25s attempt; first-piece budget is a hard 30s even when peers are connecting/progressing.
- Player has error failover but **no stall watchdog**: infinite buffering never becomes an error, so failover never fires.
- Stale-closure captures in Exo/MPV engine views (prior audit D-H4/D-M3/M4): wrong-episode progress, subtitle picker reverting to old URL, MPV failover losing resume/audio/sub.
- No lifecycle pause (D-H2): background playback continues invisibly when PiP fails; PiP entry relies on racy `onUserLeaveHint`.
- libVLC on Maven Central is `4.0.0-eap20` (early access) and its native libs collide with mpv's — rejected. VLC remains as a first-class *external* player target.

**Approach (chosen):** Harden in place.
1. Torrent engine: metadata retry ladder, progress-aware first-piece budget, bounded piece waits with deadline refresh, client-disconnect handling, stall surfacing in stats.
2. Player: shared stall watchdog (buffering + no position advance → existing failover path), stale-capture fixes via updated-state, MPV failover state preservation, surface-detach race fix, lifecycle pause/resume, audio focus, next-episode state reset, speed reapply on rebind.
3. Session layer: failover loop guard, resume position tracking in session, PiP-close duration preservation, torrent stop on VM clear.
4. PiP: `setAutoEnterEnabled` (API 31+) + seamless resize; mini-player error/MPV-refusal states; manifest configChanges for fontScale/density.
5. External players: explicit VLC intent first (known package), MX/chooser fallback, via pure `ExternalPlayerIntents` specs (unit-tested).

**Non-goals:** embedding libVLC, replacing libtorrent, rewriting PlayerScreen, new dependencies.

**Constraints:** disjoint file ownership per subagent; pure-logic policies unit-tested in new test files; no commits/pushes by subagents; final integration + CI build by main agent (and first confirm the in-flight parity CI run `48756645058`).
