# Continuous Improvement Loop (until user says stop)

Cycle per wave: dispatch parallel subagents (disjoint files) → review diffs → integrate fixups → commit → push → GitHub Actions to green → next wave (features from Stremio/CloudStream/Nuvio/TorrServe + bug fixes + scraper robustness).

Done: bug bounty (pushed 924b1a5 incl. Nuvio parity + icon; CI red only on build.gradle Properties import — fixed locally, rides next push), torrent/player stability T1–T5, crash-proof/Stremio/CloudStream W1–W7 (running).

## Scraper wave (now)
- B1 StreamResolver: multi-candidate decode, base64url normalization, HubCDN relative/link parsing via HttpUrl
- B2 Http: capped body reads, binary detection via final URL, cookie Domain-keyed jar
- B3 Hdhub4u: lazy poster absUrl, home-redirect heuristic fix, Typesense query escaping
- B4 FourKHDHub/Cinemeta: poster absUrl variants, metahub fallback only for tt-ids, genre singular fallback
- B5 DebridResolver cloud parsers: per-element tolerance, string-number tolerance, status variants

## Expansion wave (now)
- N1 Internet Archive source (`ArchiveOrgSource`: advancedsearch + metadata APIs, direct files)
- N2 TMDB source (`TmdbSource`: discover/trending/search/details parsers, v3 key + v4 bearer)
- N3 Generic WordPress site source (config-driven selectors; user adds any WP site URL)
- N4 Local SQLite database (`FluxLocalDb`: media/stream/episode caches with TTL)
- N5 Stremio Core sync client (auth + datastore builders/parsers)
- N6 TorrServe multi-profiles (model, health probe, fastest pick)

## Fast-login wave (now)
- A2 Simkl OAuth code-exchange core + `ServiceLogin` debrid key validators
- A3 Settings/Profile UI: Trakt WebView sign-in primary (manual collapsed), Simkl WebView dialog, debrid Verify buttons, Stremio email/password section
- A4 Media-server username/password + Plex PIN auth builders/parsers
- A5 UI tiny-bug hunt (Components/Home/Library/Theme)
- A6 VM wiring: Stremio Core login, debrid verify, AniList token save (+ Prefs keys, MainActivity wiring)
- A7 AniList OAuth authorize/redirect-token parsers

## Wiring wave (now)
- V1 VM+Prefs: source toggles, Archive/TMDB home+search integration, generic-site storage
- V2 Settings UI: Sources section (toggles, generic sites form/list)
- V3 MainActivity wiring for V2 callbacks
- V4 StreamResolver SQLite cache (FluxLocalDb) + FluxLocalDb touches
- V6 WatchParty session REST builders/parsers
- V7 README update

## Backlog (next waves)
- Stremio Core sync client + addon config UI wiring; CloudStream plugin settings model
- TorrServe multi-profile + health probes; scraper mirror auto-discovery TTL
- Android TV browse (leanback), background/audio-only playback, keyboard shortcuts
- AniList/MAL UI wiring; MDBList/servers/calendar UI wiring from parity cores
- More source-site resolver patterns (new redirector/host chains) as encountered
