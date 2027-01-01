# Admin announcements (notify all users)

Flux can broadcast a short notice to every user without shipping a new
version. You edit ONE file and run the workflow; every service is generated
from it:

- **Source of truth:** `.github/workflows/announcement.json`
- Generated mirrors (never edit by hand — `scripts/format_announcement.py`
  rewrites them from the source):
  - `fluxStream/announcement.json` — served by raw GitHub to the Android app
    and FluxStream.
  - `fluxWeb/shared/announcement.json` — served by the FluxWeb server at
    `GET /api/announcement`.

## Where users see it

| Client | How it arrives |
|---|---|
| Android app | Standard Android status-bar notification (app icon, title, message) posted when a new `id` is seen; tapping opens Flux. Also an in-app dialog. |
| FluxWeb | Banner at the top + browser Notification (after permission is granted). |
| FluxStream / TV | Shares the same JSON feed. |

The app polls on launch, every 6 hours while open, and a background
`JobScheduler` job checks every 6 hours when the app is closed.

## Send a notice — only the repository owner (@dwip-the-dev)

1. Go to **Actions → Publish announcement → Run workflow**.
2. Fill in **message**, optional **title**, **minimum version**, **important**.
3. Choose **audience**:
   - `all` — everyone (CI + release builds),
   - `ci` — only CI/test builds (APKs built by the Android CI workflow, marked
     `BUILD_CHANNEL=ci`),
   - `release` — only formal release builds (`BUILD_CHANNEL=release`).
4. Enter the **ANNOUNCE_KEY** password (the repository secret `ANNOUNCE_KEY`).
5. Run it. The job writes the single source
   `.github/workflows/announcement.json` with a fresh `id`, runs
   `scripts/format_announcement.py` to regenerate every mirror (FluxStream,
   FluxWeb), and commits to `main`. Users pick it up on their next poll.

The **CI APK** artifact (`flux-signed-apk`, built by Android CI) is signed with
the release key and carries the `ci` channel tag, so it installs over any
Flux build and receives `ci`-audience announcements.

### Security gates (all must pass)

1. **Owner only** — the actor must equal the repository owner
   (`github.actor == github.repository_owner`). Any other account is
   rejected before the job starts.
2. **Protected environment** — the `publish` job runs in the `announcement`
   environment, which is configured with **Required reviewers: dwip-the-dev**
   and a branch policy limited to `main`. The job also re-checks that the
   environment really has a required-reviewer rule and refuses to run
   otherwise.
3. **Announce key** — the `ANNOUNCE_KEY` form input must equal the
   `ANNOUNCE_KEY` repository secret, compared in constant time. The secret
   never appears in logs.

Any push-triggered path was removed: there is no `on: push` trigger, so
committing to the JSON file by itself does not notify anyone.

## Fields

```json
{
  "id": "unique-id",                 // required; bump on every new notice
  "title": "Short title",            // required
  "message": "The full message.",    // required
  "publishedAt": "2026-12-28T00:00:00Z",
  "expiresAt": "2027-01-31T00:00:00Z", // optional; clients ignore after this
  "minimumVersion": "0.1.0-beta.46",   // optional; older builds get a forced-update dialog
  "important": true,                 // optional; high-importance notification
  "actionUrl": "https://..."         // optional; HTTPS only, opens on tap
}
```

## Setup (already done for this repo)

- Repository secret `ANNOUNCE_KEY` set.
- Environment `announcement` with required reviewer `dwip-the-dev` and
  branch policy `main`.
- Workflow `.github/workflows/announce.yml`.
- Validation/sync script `scripts/format_announcement.py` (run by the
  workflow; safe to run locally to check the JSON).
