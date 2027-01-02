# Flux Release Notes

Versioned notes for every release. The "Publish announcement" workflow and
the GitHub release page draw from these; the in-app announcement feed
(`fluxStream/announcement.json`) carries the short version.

---

## v0.1.0-beta.47 — Ambient light gold-standard engine + player & fixes

**Sorry about the ambient light and player issues in beta.46 — this release rebuilds ambient light on a proven engine and fixes the regressions. Please update now.**

This is a major quality release for Flux v0.1.0-beta.47. Download `app-release.apk` below (or use **Update now** in the app).

---

### ✨ Ambient light, rebuilt on a gold-standard engine

Flux now uses [`lapcevichme/android-ambient-light`](https://github.com/lapcevichme/android-ambient-light) — AGSL runtime-shader perimeter ray-casting on Android 13+, hardware RenderEffect blur on Android 12, and a filtered Canvas fallback on older devices. All custom ambient code has been removed.

- **Real localized light**, not a blurred copy of the video: edge sampling with directional ray-casting, HSV vibrance, contrast, and built-in letterbox/pillarbox detection.
- **All four edges** (top, bottom, left, right) with `cropLetterbox` so the glow fills the black bars behind a full-size, rock-steady video.
- **Smooth, no flicker**: temporal smoothing (`flickerReduction`) and scene-change handling built into the shader.
- **One switch only** — Settings → Appearance → Ambient light (or the in-player Audio panel toggle; both stay in sync). Brightness and sensitivity sliders still apply.

### 🎬 Player & playback

- Fixed the video resizing/jumping during volume gestures and adaptive format changes.
- Details screen CTA now always reads **Play / Continue / Watch Again** instead of "Finding Best Stream…" while sources resolve.
- Stream Info retains full codec/bitrate/fps metadata.

### 🧭 Navigation bar (Liquid Glass / Blur / Opaque)

- **Liquid Glass:** active-tab pill has its lens refraction back on the combined backdrop — including while dragging.
- **Blur & Opaque:** selected icon + label are drawn above the frosted/solid pill so they never disappear over thumbnails.
- **Opaque:** solid dock and pill with no border or overhang; nothing shows through.

### 📚 History & Continue Watching

- Deleting one episode of a series now removes **only that episode**, not every episode of the show.
- When an episode ends or you skip the outro / jump to the next episode, the old episode is automatically removed from Continue Watching and replaced with the next episode.

### 🌐 New built-in source: Cinejoy

- Added **Cinejoy** (`cinejoy.pk`) with its sealed `api.wing.st` → direct HLS stream chain. Enabled by default in Settings → Sources.
- Added **Cinejoy Base URL** override in Settings → Indexers alongside the other source URL overrides.

### 🐛 Report a bug from the Developer tab

- **Settings → Developer → Found a bug? → Report a bug on GitHub** opens a prefilled issue asking what happened, reproduction steps, screenshots/video, logs, device & Android version (auto-filled), and Flux version (auto-filled).

### 📣 Other

- Announcement delivered: **Avengers: Doomsday is now streaming in high quality via frameXTV** (normal notification).
- Zero compiler warnings; unit tests and Qlty green.

---

**APK:** `app-release.apk` (below) · **Update:** in-app **Update now** or this page

---

## v0.1.0-beta.46 — Ambient light rebuilt + admin announcements

**Sorry about the ambient light in beta.45 — we got it wrong, and this update
fixes it. If your version shows the broken edge glow, please update now.**

This is a hotfix release. Everything below ships in one APK.

### Ambient light (rebuilt from scratch)

The first ambient-light implementation sampled a few rectangles and painted
four fixed gradients with a blur. In practice that meant hard-edged blocks,
black corners where the blocks did not meet, the glow bleeding over the video
frame itself, and colors snapping from one hue to the next because the
sampling loop was slow and the blend factor was tiny. The screenshot in the
bug report showed all three at once.

The rebuild replaces that with a proper Ambilight-style pipeline:

- **Smooth crossfades instead of jumps.** Screen colors are sampled every
  ~90 ms and run through a frame-rate-independent exponential smoother (fast
  attack, slower release, computed from the actual frame delta so a stalled
  loop cannot cause a jump). Dim scenes are normalized so they do not flicker
  between "lit" and "off".
- **No more black corners.** The four edge glows are drawn as soft gradients
  from the video edge out to the screen edge, peaking mid-band and fading to
  nothing at the bezel, so adjacent edges blend instead of leaving seams.
- **No more light on the picture.** The glow is kept outside the visible
  video bounds (honouring Fit / Fill / Zoom resize modes), with only a thin
  feather touching the outer edge.
- **Fades in/out with the toggle** instead of popping on and off.

### New: ambient light switch in Settings — off by default

- **Settings → Playback → Ambient light** has an on/off switch (also still
  available from the player's audio panel). The setting is saved and takes
  effect immediately; the player fades the glow in/out cleanly.
- **Ambient light is off by default now** — turn it on in Settings → Playback.

### New: admin announcements / notifications to all users

A single file in the repo, `fluxStream/announcement.json`, can now reach
every Flux user without a new release:

- The Android app polls the feed on every launch and every 6 hours in the
  foreground; a background job also checks every 6 hours when the app is
  closed. A new announcement (`id` never notified on this install) posts a
  normal Android status-bar notification — app icon, title, full message —
  and tapping it opens Flux. The same message is shown as an in-app dialog.
- FluxWeb polls `/api/announcement` on the same 6-hour cadence, shows a
  banner, and fires a browser notification when permission is granted.
- **Forced updates:** if `minimumVersion` is newer than the installed build,
  the in-app dialog cannot be dismissed — only updating is offered.
- To publish, edit `fluxStream/announcement.json`, or run **Actions →
  Publish announcement** and type the message in the form. The workflow
  requires the repo owner's GitHub account and a matching release keystore
  password from repository secrets before it will push anything.

### First-launch onboarding

- The profile name field now starts empty instead of pre-filling "Dwip".

### Other fixes in this release

- FluxWeb ambient glow: replaced the stretched full-frame canvas with a
  low-res edge sampler using the same smoothing (no more bleed over the
  video, no strobing).
- FluxStream/TV: the ambient layer hidden by default in low-effects mode and
  handled through the same edge glow behavior.

---

## v0.1.0-beta.45 — Ambient light, FluxWeb & FluxStream overhaul, real-user audit fixes

The big update that introduced ambient light (with the issues fixed in
beta.46), a reworked FluxWeb player/server, FluxStream v14, and ten-agent
bug-audit fixes across profiles, downloads, transcoding, subtitles, sources
and the web UI.

---

## v0.1.0-beta.44 and earlier

See the GitHub Releases page for the history. Highlights include AI subtitle
sync hardening, actor filmography fixes, SSRF/DNS hardening, backup/restore
PIN preservation, and the Trakt/settings splits.
