# Cinejoy (cinejoy.pk) scraper notes

## Summary

- **Site (UI / metadata origin):** `https://cinejoy.pk` — a SvelteKit SPA. All catalogue/search metadata is TMDB-driven; the site itself does not expose a plain JSON catalogue API. Title → TMDB id should be resolved via TMDB (Flux already has `TmdbSource`) or the site's `/search` page.
- **Stream resolver API:** `https://api.wing.st` (confirmed live; former `api.shegu.st` is gone/Cloudflare 530). Catalogue of backend servers is `GET /servers`.
- **Subtitle host:** `https://subs.wing.st/subtitles?tmdb=<tmdbId>` (returns all tracks; client-side language filter).
- **Seal/unseal helper:** `https://enc-dec.app/api/enc-cinejoy` and `https://enc-dec.app/api/dec-cinejoy` (rate limit 75 req/s). Alternatively the upstream `crush.wasm` (`GET https://api.wing.st/crush.wasm`, SHA-256 pinned) can seal requests locally.
- **Final playable URL:** HLS `.m3u8` on `https://lightspeed.st/hls/<uuid>/<n>/master.m3u8` (and `.vtt` subtitles). Playback requires `Origin`/`Referer: https://cinejoy.pk/`.

Verified end-to-end on 2027-01-02 (Fight Club tmdb 550 → `lightspeed.st` master playlist; GoT S01E01 → lightspeed master playlist).

## Base URLs

| Role | URL |
|---|---|
| Site / Origin / Referer | `https://cinejoy.pk` |
| Resolver API | `https://api.wing.st` |
| Subtitles | `https://subs.wing.st` |
| Stream CDN (result) | `https://lightspeed.st` |
| Seal helper | `https://enc-dec.app` |

## Headers required

```
User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36
Origin: https://cinejoy.pk
Referer: https://cinejoy.pk/
```

`api.wing.st` and `subs.wing.st` reject/limit without a browser-like UA + Origin/Referer. The final `lightspeed.st` playlist needs `Referer: https://cinejoy.pk/` (and `Origin`) to return 200 instead of "Removed".

## Cloudflare / ddos-guard

- `cinejoy.pk` is fronted by **ddos-guard** (`server: ddos-guard`, `__ddg1_/__ddg8_/__ddg9_/__ddg10_` cookies, `cache-control: no-store`). The initial HTML is the SPA shell only; cookies are set on first request. Flux's `Http` layer must carry a cookie jar / browser UA and follow redirects; see `app/src/main/java/com/dwip/flux/data/Http.kt` (`get`/`post`, `isAcceptableContentUrl`).
- The resolver hosts (`api.wing.st`, `subs.wing.st`, `lightspeed.st`) are not ddos-guarded in our checks, but still require the Origin/Referer above.
- `api.shegu.st` (old) is gone (Cloudflare 530); do not use it.

## Endpoints

### 1. Server catalog

```
GET https://api.wing.st/servers
```

Response (trimmed):

```json
{"servers":[
  {"name":"Light","status":"ok","language":"https://flagsapi.com/US/flat/64.png","description":"","4k":true},
  {"name":"Nebula","status":"ok",...},
  {"name":"Solara","status":"ok",...},
  {"name":"Polaris","status":"ok",...}
]}
```

Filter `status == "ok"` (or blank). Verified servers in the reference implementation: `Light, Nebula, Solara, Polaris` (the Go reference historically used `lisbon/nebula/solara/athens`, but the live catalog uses the four above).

### 2. Seal a request (enc-dec.app)

```
GET https://enc-dec.app/api/enc-cinejoy?url=<double-encoded resolver URL>
```

The `url` is the resolver URL from step 3, **double URL-encoded** (the sample encodes the already-`%20`-encoded URL again).

Response:

```json
{"status":200,"result":{"data":"<base64url sealed body>","state":{"responseKey":"...","aad":"..."}}}
```

`result.data` → base64url-decode → raw bytes for POST `/g`.
`result.state` → passed verbatim to `dec-cinejoy`.

### 3. Resolver URL to seal

Movie:
```
https://api.wing.st/?title=<title>&type=movie&year=<year>&imdb=<imdbId>&tmdb=<tmdbId>&server=<server>
```

Series:
```
https://api.wing.st/?title=<title>&type=series&year=<year>&imdb=<imdbId>&tmdb=<tmdbId>&server=<server>&season=<n>&episode=<n>
```

Params: `title` (URL-encoded), `type` (`movie` or `series`), `year`, `imdb` (tt…), `tmdb` (numeric), `server` (from catalog), and for series `season` + `episode`.

### 4. Resolve (POST /g)

```
POST https://api.wing.st/g
Content-Type: application/octet-stream   (or text/plain;charset=UTF-8)
Body: <bytes from base64url_decode(result.data)>
```

Headers: browser UA + Origin/Referer cinejoy.pk. Response is AES-GCM-encrypted bytes (12-byte nonce prefix + ciphertext).

### 5. Unseal response (enc-dec.app)

```
POST https://enc-dec.app/api/dec-cinejoy
Content-Type: application/json
Body: {"text":"<base64url(response bytes)>","state":<state object>}
```

Response:

```json
{"status":200,"result":{"data":{"stream":[
  {"type":"hls","id":"primary","playlist":"https://lightspeed.st/hls/<uuid>/<n>/master.m3u8",
   "captions":[{"type":"vtt","id":"en","url":".../subtitles/sub-en.vtt","language":"en"}, ...],
   "thumbnails":".../thumbnails/thumbnails.vtt","chapters":".../chapters.vtt"}
]}}}
```

Alternative (`type:"file"`) entries carry `qualities` (map quality→`{url}`) instead of `playlist`. The reference implementation prefers `hls` playlists and falls back to nested embed resolution (limited to first 2 stream entries) when no candidates are found.

### 6. Subtitles (optional, richer catalog)

```
GET https://subs.wing.st/subtitles?tmdb=<tmdbId>
```

Returns `{"total":N,"subtitles":[{"id","language","url","type","display","source","voteRef"},...]}` (hundreds of community subs). Filter client-side by `language`. URLs are on `subs.wing.st/sub/...`.

### 7. Stream validation (client-side)

Follow the master playlist: if it contains `#EXT-X-STREAM-INF`, resolve the first media playlist; fetch one segment (≥188 bytes, not HTML/JSON) to confirm playability. See `cjValidateStream` in the reference.

## Sample curl (movie, trimmed)

```bash
# 1. servers
curl -s -A "$UA" -H "Origin: https://cinejoy.pk" -H "Referer: https://cinejoy.pk/" \
  https://api.wing.st/servers

# 2. enc (double-encoded url)
curl -s "https://enc-dec.app/api/enc-cinejoy?url=https%3A%2F%2Fapi.wing.st%2F%3Ftitle%3DFight%2520Club%26type%3Dmovie%26year%3D1999%26imdb%3Dtt0137523%26tmdb%3D550%26server%3DLight"

# 3. POST /g  (body = base64url-decoded result.data)
curl -s -X POST https://api.wing.st/g \
  -H "User-Agent: $UA" -H "Origin: https://cinejoy.pk" -H "Referer: https://cinejoy.pk/" \
  -H "Content-Type: application/octet-stream" --data-binary @sealed.bin -o resp.bin

# 4. dec
curl -s -X POST https://enc-dec.app/api/dec-cinejoy \
  -H "Content-Type: application/json" \
  -d '{"text":"<base64url(resp.bin)>","state":{...}}'

# 5. play (needs Referer)
curl -s -A "$UA" -H "Origin: https://cinejoy.pk" -H "Referer: https://cinejoy.pk/" \
  "https://lightspeed.st/hls/<uuid>/1/master.m3u8"
```

## Rate limits / notes

- `enc-dec.app`: 75 req/s (documented). The `/g` round-trip + dec can be slow (observed up to ~minutes under load); set generous timeouts.
- Resolver servers are raced; first validated stream wins (cancel the rest).
- The site's TMDB search key rotates/bans; prefer TMDB directly (Flux already does) or the site's `/search` page for title→id, and treat the resolver as the only true stream API.
- No `external url source` concept on cinejoy.pk itself; the "base URL" the app should expose is the **site origin** (`https://cinejoy.pk`) for Origin/Referer and (optionally) the resolver host (`https://api.wing.st`) / enc-dec host. Stream CDN host (`lightspeed.st`) comes from responses.

## Flux integration points

Mirror the existing `FrameXtvSource` override pattern (`setOverrideBase` + `Prefs` + `syncSources` + Settings UI). Cinejoy is not yet wired; the exact places to add a `cinejoyBaseUrl` (site origin) / `cinejoyApiUrl` (resolver) override:

| File | Line(s) | What |
|---|---|---|
| `app/src/main/java/com/dwip/flux/data/Prefs.kt` | 157–211 (property block), 1451–1463 (constants), 725–731 (`syncSources`) | Add `var cinejoyBaseUrl` / `cinejoyApiUrl` with `KEY_CINEJOY_BASE` / `KEY_CINEJOY_API`, setter calling `CinejoySource.setOverrideBase(...)`, and include in `syncSources()`. Pattern: `framextvBaseUrl` (lines 185–190) and `KEY_FRAMEXTV_BASE` (line 1455). |
| `app/src/main/java/com/dwip/flux/data/FrameXtvSource.kt` | 26–44 (`setOverrideBase`, `apiBase()`) | Template for a new `CinejoySource.kt`: `@Volatile overrideBase`, `setOverrideBase`, `apiBase()` defaulting to `https://api.wing.st`. |
| `app/src/main/java/com/dwip/flux/data/Sources.kt` | 10–24 (`all`) | Register `CinejoySource` in `Sources.all`. |
| `app/src/main/java/com/dwip/flux/ui/FluxViewModel.kt` | 878–886 (override load), 3130–3145 (web-setup snapshot), 6065–6080 (`saveBaseUrls`) | Load `cinejoyOverride = prefs.cinejoyBaseUrl`; include in `ProviderUrlOverrides`/web-setup snapshot; add to `saveBaseUrls`/`saveProviderUrls`. |
| `app/src/main/java/com/dwip/flux/ui/SettingsScreen.kt` | 79–84 (params), 518–532 (MirrorsPanel call) | Add `cinejoyOverride` param and pass through. |
| `app/src/main/java/com/dwip/flux/ui/SettingsMirrors.kt` | 47–73 (state), 101–200 (fields), 201–218 (save buttons) | Add `cinejoyText` field + "Cinejoy Base URL" input and include in `onSaveUrls`/reset. |
| `app/src/main/java/com/dwip/flux/ui/FluxUiState.kt` | 144–151 (`ProviderUrlOverrides`) | Add `cinejoy` (and/or `cinejoyApi`) field if routing through provider URLs. |

Note: `FrameXtvSource` keys off TMDB numeric ids and delegates catalogue to `TmdbSource`; a `CinejoySource` should do the same (home/search via TMDB, streams via the resolver flow above, keyed by tmdb id + title/year/imdb). Stream URLs must carry `directHeaders = mapOf("Referer" to "https://cinejoy.pk/", "Origin" to "https://cinejoy.pk")` and `directIsHls = true`, matching the `FileLink` shape in `FrameXtvSource.findForStreams`.
