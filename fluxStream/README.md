# FluxStream

Browser hub for the Flux Android app. A single-page web UI (`index.html`,
`app.js`, `style.css`) that talks to the phone's `/api/*` endpoints, plus a
local preview server that mocks those endpoints with generated artwork so the
UI can be reviewed without a paired device.

## Files

- `index.html` — page shell and DOM hooks.
- `app.js` — client logic (search, rows, hero, details, pairing).
- `style.css` — styling and responsive layout.
- `preview_server.py` — local dev/preview server (stdlib only).
- `version.json` — asset version and hashes.
- `smoke_test.py` — smoke tests for the preview server.

## Run the preview

```sh
python3 fluxStream/preview_server.py            # default port 8765
python3 fluxStream/preview_server.py 9000       # custom port
```

Then open http://localhost:<port>/. If the requested port is busy the server
automatically tries the next ports.

## Preview endpoints

The server mocks the phone API surface:

- `GET /api/home` — rows of movie/series cards.
- `GET /api/title?id=...` — title detail with cast/episodes.
- `GET /api/search?q=...` — search results.
- `GET /api/now` — currently playing item.
- `POST /api/request` — request a title (returns `{ok: true}`).
- `GET /mockimg/...`, `GET /mocklogo/...` — generated SVG artwork.

Static assets are served from this directory with correct MIME types and
`no-store` cache headers. Paths are confined to this directory (no traversal).

## Tests

```sh
python3 fluxStream/smoke_test.py
```
