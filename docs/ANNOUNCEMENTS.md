# Admin announcements (notify all users)

Flux can broadcast a short notice to every user without shipping a new
version. The feed is a single JSON file in this repo:

- `fluxStream/announcement.json` — source of truth (served by raw GitHub to
  the Android app and FluxStream).
- `fluxWeb/shared/announcement.json` — kept in sync automatically and served
  by the FluxWeb server at `GET /api/announcement`.

## Where users see it

| Client | How it arrives |
|---|---|
| Android app | Standard Android status-bar notification (app icon, title, message) posted when a new `id` is seen; tapping opens Flux. Also an in-app dialog. |
| FluxWeb | Banner at the top + browser Notification (after permission is granted). |
| FluxStream / TV | Shares the same JSON feed. |

The app polls on launch, every 6 hours while open, and a background
`JobScheduler` job checks every 6 hours when the app is closed.

## Send a notice

**Option A — edit the file**

1. Open `fluxStream/announcement.json` in GitHub and edit `title` / `message`.
2. Bump `id` (any unique string, e.g. `2026-12-28-ambient-hotfix-2`).
3. Commit. The **Publish announcement** workflow validates the JSON, syncs
   the FluxWeb copy, and pushes it to `main`.

**Option B — run the workflow**

1. Go to **Actions → Publish announcement → Run workflow**.
2. Type the message (and optional title / minimum version).
3. Run it. The workflow bumps `id` and `publishedAt` for you.

It can take a few minutes for the raw GitHub CDN to serve the new file;
clients pick it up on their next check.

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

## Security

The publish workflow only runs after a `verify-maintainer` job proves:

1. the actor is the repository owner (`github.repository_owner`), and
2. the release keystore from repository secrets opens with the stored
   password (`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`,
   `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`).

Without matching secrets the job fails before anything is committed or
notified. See `scripts/format_announcement.py` for validation.
