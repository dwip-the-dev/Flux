# How to send a notification to all Flux users

Only the repository owner (`@dwip-the-dev`) can publish a notice. No app update is needed.

## Steps

1. Open **GitHub → Actions → Publish announcement → Run workflow** (branch `main`).
2. Fill in the form:
   - **message** (required) — the text users see in the Android status bar.
   - **title** — short notification title.
   - **important** — `false` = normal shade notification only; `true` = heads-up + in-app dialog.
   - **audience** — `all` (everyone), `ci` (CI APKs only), or `release` (formal releases only).
   - **expires_in_hours** — optional; e.g. `24` to auto-expire the notice after 24 hours.
   - **minimum_version** — optional; forces an update dialog on older builds.
   - **announce_key** — the `ANNOUNCE_KEY` repository secret value.
3. Run the workflow. The `announcement` environment requires your approval (required reviewer = `dwip-the-dev`); approve it in the Actions UI.
4. The workflow regenerates `fluxStream/announcement.json` (Android app + FluxStream) and `fluxWeb/shared/announcement.json` (FluxWeb) and commits both with `[skip ci]`.

## When users receive it

- **App open (including during playback):** checked on launch and every **5 minutes** — no restart needed.
- **App closed:** background JobScheduler check every **15 minutes** (Android's minimum periodic interval).
- **FluxWeb / FluxStream:** same JSON feeds, picked up on next load/poll.

Expired notices (`expiresAt` in the past) are ignored.

## Security

Three independent gates protect publishing: owner-only actor, `ANNOUNCE_KEY` secret match, and protected `announcement` environment with you as required reviewer. Secrets are encrypted in GitHub and never printed in logs. Never paste the key or a PAT into an issue, commit, or these docs.

Full reference: [`docs/ANNOUNCEMENTS.md`](ANNOUNCEMENTS.md).
