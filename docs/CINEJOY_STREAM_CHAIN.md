# Cinejoy (cinejoy.pk) — Stream Chain

End-to-end proof that a playable stream URL can be obtained from
`https://cinejoy.pk/`, and the exact algorithm. Verified live on
2027-01-02 (movie **Dune**, TMDB 438631; series **Breaking Bad** S01E01,
TMDB 1396). Companion to `CINEJOY_SCRAPER_NOTES.md` (general site
structure) and already implemented in `app/.../data/CinejoySource.kt`.

## TL;DR

`cinejoy.pk` is a SvelteKit SPA over TMDB metadata. It has **no** embed
iframe / vidsrc-style player. The real resolver is a sealed (AES-GCM over
`crush.wasm`) round-trip against `api.wing.st`, unsealed via the
`enc-dec.app` helper, yielding a direct HLS playlist on `lightspeed.st`:

```
title (TMDB) -> GET /servers -> seal resolver URL -> POST /g -> dec-cinejoy
             -> lightspeed.st/.../master.m3u8 (HLS, multi-audio)
```

The final playlist is **time-limited** ("Removed" after a few minutes) and
needs `Referer: https://cinejoy.pk/` (plus browser UA) to return 200.

## Verified end-to-end (movie)

Title used: **Dune** (2021), TMDB id `438631`, IMDB `tt1160419`.

Final playable URL captured from the browser network panel:

```
https://lightspeed.st/hls/b22e9fff-a3e6-4e57-9e24-410f0c4d8fbc/1/master.m3u8
```

Headers required to fetch it (verified):

```
User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36
Origin:     https://cinejoy.pk
Referer:    https://cinejoy.pk/
```

Without `Referer` the same URL returns `HTTP 404` body `Removed`. With it:

```
$ curl -s -H "Referer: https://cinejoy.pk/" \
  "https://lightspeed.st/hls/b22e9fff-a3e6-4e57-9e24-410f0c4d8fbc/1/master.m3u8"

#EXTM3U
#EXT-X-VERSION:7
#EXT-X-INDEPENDENT-SEGMENTS

#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="ENGLISH 2.0",LANGUAGE="en",DEFAULT=YES,AUTOSELECT=YES,FORCED=YES,CHANNELS="2",URI="audio-en/playlist.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="SPANISH 2.0",LANGUAGE="es",DEFAULT=NO,AUTOSELECT=YES,FORCED=NO,CHANNELS="2",URI="audio-es/playlist.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="HINDI 2.0",LANGUAGE="hi",DEFAULT=NO,AUTOSELECT=YES,FORCED=NO,CHANNELS="2",URI="audio-hi/playlist.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="ITALIAN 2.0",LANGUAGE="it",DEFAULT=NO,AUTOSELECT=YES,FORCED=NO,CHANNELS="2",URI="audio-it/playlist.m3u8"

#EXT-X-STREAM-INF:BANDWIDTH=853000,AVERAGE-BANDWIDTH=628000,RESOLUTION=640x360,FRAME-RATE=23.976,VIDEO-RANGE=SDR,CODECS="avc1.4D001E,mp4a.40.2",AUDIO="audio"
360p/playlist.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=3028000,AVERAGE-BANDWIDTH=2128000,RESOLUTION=1280x720,FRAME-RATE=23.976,VIDEO-RANGE=SDR,CODECS="avc1.64001F,mp4a.40.2",AUDIO="audio"
720p/playlist.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=8128000,AVERAGE-BANDWIDTH=6628000,RESOLUTION=1920x1080,FRAME-RATE=23.976,VIDEO-RANGE=SDR,CODECS="avc1.640028,mp4a.40.2",AUDIO="audio"
1080p/playlist.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=23328000,AVERAGE-BANDWIDTH=16128000,RESOLUTION=3840x2160,FRAME-RATE=23.976,VIDEO-RANGE=PQ,CODECS="hvc1.2.4.L153.B0,mp4a.40.2",AUDIO="audio"
2160p/playlist.m3u8
[HTTP 200 ct=application/vnd.apple.mpegurl]
```

Content-Type `application/vnd.apple.mpegurl` confirmed.

The segment URLs are disguised as `.png` under the same base path
(`.../1/1080p/seg-vN.png`, `.../1/audio-en/seg-vN.png`); the player
fetches them as XHR and feeds them to MSE. They require the same
`Referer`.

## Verified end-to-end (series episode)

Series used: **Breaking Bad** (TMDB 1396), season 1 episode 1.
Watch URL: `https://cinejoy.pk/watch/tv/1396/1/1`.

Captured stream UUID: `00f82d13-1f2d-4cec-adf4-2435daa5f52f`, giving:

```
https://lightspeed.st/hls/00f82d13-1f2d-4cec-adf4-2435daa5f52f/1/master.m3u8
```

Same multi-audio master shape, `Referer`-gated, time-limited. The UUID is
different per title/episode and short-lived (see below).

## Exact algorithm (pseudo-code)

```
function resolve(tmdbId, type, title, year, imdbId, season?, episode?):
  // 1. server catalog
  servers = GET https://api.wing.st/servers   (headers: UA, Origin, Referer)
  pick servers where status in {"", "ok"}, 4K first
  for each server in servers (race; first validated wins):
    // 2. build resolver URL
    resolverUrl = api.wing.st + "/?title=" + enc(title)
                 + "&type=" + (movie|series)
                 + "&year=" + enc(year)
                 + "&imdb=" + enc(imdbId)
                 + "&tmdb=" + enc(tmdbId)
                 + "&server=" + enc(server)
                 + (series ? "&season=" + season + "&episode=" + episode : "")
    // 3. seal
    encResp = GET https://enc-dec.app/api/enc-cinejoy?url=<double-url-encoded resolverUrl>
    sealedBytes = base64urlDecode(encResp.result.data)   // raw bytes
    state       = encResp.result.state                   // passed verbatim
    // 4. resolve
    raw = POST https://api.wing.st/g
          body = sealedBytes (Content-Type: application/octet-stream)
          headers = UA + Origin + Referer
    // 5. unseal
    decResp = POST https://enc-dec.app/api/dec-cinejoy
              body = {"text": base64url(raw), "state": state}
    json = decResp.result   // {data:{stream:[{type,playlist,captions}]}}
    for stream in json.data.stream (prefer type=="hls"; also "file"):
      if stream.type == "hls":
        playlist = stream.playlist   // https://lightspeed.st/hls/<uuid>/<n>/master.m3u8
        subs     = stream.captions   // [{url, language}]
        return FileLink(url=playlist, directUrl=playlist, directIsHls=true,
                       directHeaders={Referer: origin+"/", Origin: origin, UA},
                       subtitles=subs)
      if stream.type == "file":
        for quality,url in stream.qualities: ... // fallback
  return empty
```

`enc()` = `URLEncoder.encode(v, UTF-8).replace("+", "%20")`.
The `url` passed to `enc-cinejoy` is **double** URL-encoded (the already
encoded resolver URL encoded again).

## Headers required

```
User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36
Origin:     https://cinejoy.pk
Referer:    https://cinejoy.pk/
```

- `api.wing.st` (`/servers`, `/g`) and `enc-dec.app` reject/limit without a
  browser-like UA + Origin/Referer.
- `lightspeed.st` playlist needs `Referer: https://cinejoy.pk/` (verified:
  without it -> `404 Removed`).
- `subs.wing.st/subtitles?tmdb=<id>` returns the community subtitle catalog.

## Cloudflare / ddos-guard

- `cinejoy.pk` is fronted by **ddos-guard** (`server: ddos-guard`,
  `__ddg1_/__ddg8_/__ddg9_/__ddg10_` cookies, `cache-control: no-store`).
  The initial HTML is the SPA shell only; cookies are set on first request.
  Flux's `Http` layer must carry a cookie jar / browser UA and follow
  redirects (see `Http.kt`).
- The resolver hosts (`api.wing.st`, `subs.wing.st`, `lightspeed.st`,
  `enc-dec.app`) are not ddos-guarded in our checks but still require the
  Origin/Referer above.
- `api.shegu.st` (old) is gone (Cloudflare 530); do not use it.

## Time-limited tokens

- The `lightspeed.st` UUID is **short-lived**: the master playlist and
  segments return `404 Removed` a few minutes after issuance (verified:
  movie master worked at capture time, then `Removed` ~2 min later).
- The enc/dec round-trip can be slow (observed up to ~minutes under load);
  set generous timeouts.
- `enc-dec.app` is documented at 75 req/s.

## Sample curl (movie, trimmed)

```bash
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
ORIGIN="https://cinejoy.pk"

# 1. servers
curl -s -A "$UA" -H "Origin: $ORIGIN" -H "Referer: $ORIGIN/" \
  https://api.wing.st/servers
# -> {"servers":[{"name":"Light","status":"ok",...,"4k":true},...]}

# 2. enc (double-encoded resolver url)
curl -s "https://enc-dec.app/api/enc-cinejoy?url=https%3A%2F%2Fapi.wing.st%2F%3Ftitle%3DDune%2520...%26type%3Dmovie%26..."

# 3. POST /g  (body = base64url-decoded result.data)
curl -s -X POST https://api.wing.st/g \
  -H "User-Agent: $UA" -H "Origin: $ORIGIN" -H "Referer: $ORIGIN/" \
  -H "Content-Type: application/octet-stream" --data-binary @sealed.bin -o resp.bin

# 4. dec
curl -s -X POST https://enc-dec.app/api/dec-cinejoy \
  -H "Content-Type: application/json" \
  -d '{"text":"<base64url(resp.bin)>","state":{...}}'

# 5. play (needs Referer)
curl -s -A "$UA" -H "Origin: $ORIGIN" -H "Referer: $ORIGIN/" \
  "https://lightspeed.st/hls/<uuid>/1/master.m3u8"
```

## Reuse of existing Flux resolvers?

**No.** `cinejoy.pk` does not expose a third-party embed host that Flux
already knows (`UniversalEmbedResolver`, `EmbedLinkExtractor`,
`VidSrcMoonGetterSource`, `FrameXtv`-style embeds). It is a self-contained
source: TMDB metadata + its own sealed resolver (`api.wing.st` +
`enc-dec.app`) producing **direct** HLS URLs on `lightspeed.st`. The
`cinejoy` entry in `FluxServerCatalog.kt` (pointing at
`https://cinejoy.to` with `/watch/{type}/{tmdbId}`) is a separate, older
WebView-embed path and is **not** the `.pk` stream chain documented here.
The `.pk` chain is already implemented as `CinejoySource.kt` and returns
`FileLink`s with `directIsHls = true` and `directHeaders` carrying
`Referer`/`Origin`/`User-Agent`, so `UniversalEmbedResolver` is not
involved.
