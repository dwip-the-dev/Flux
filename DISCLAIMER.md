# Flux — Disclaimer & Legal Notes

This document describes what Flux is and is not, and the responsibilities
that come with using its indexer, torrent, and streaming features.
It is informational only and is **not legal advice**. If you distribute
Flux commercially or are unsure about your obligations, consult a
qualified lawyer in your jurisdiction.

## 1. What Flux is

Flux is a media-client application (Android). It is software: a user
interface plus data-layer "sources" that read **publicly served web
pages and public APIs** (for example the HDHub4u and 4KHDHub sites,
the Internet Archive and TMDB APIs, and the opt-in torrent-index
sources for 1337x, YTS, Knaben, and UIndex), resolve stream links through third-party
hosting and debrid/torrent services you configure yourself, and play
the result in-app.

The 1337x, YTS, Knaben, and UIndex integrations work like the other sources: they
fetch listing metadata that those sites already serve publicly
(titles, sizes, seed/peer counts, artwork URLs, and — on a torrent's
own detail page/API payload — its magnet/info-hash) and hand it to
the same torrent/debrid pipeline used by installed addons. They are
**scrapers/API clients for public listings, nothing more**.

## 2. What Flux is not

- Flux does **not** host, store, upload, or distribute any movies,
  shows, torrents, or other media files. Nothing you see in Flux is
  served from Flux servers — there are none.
- Flux does **not** operate, own, or control HDHub4u, 4KHDHub, 1337x,
  YTS, the Internet Archive, TMDB, OpenSubtitles, Trakt, or any other
  third-party site or service named in the app or this repository.
  Availability, indexing, and removal of content on those services
  are entirely under their operators' control.
- Flux is **not affiliated with, endorsed, or sponsored by** any of
  those services. All site names, logos, posters, and metadata remain
  the property of their respective owners.

## 3. Your responsibility

By enabling an indexer or torrent source you agree that:

- You will only access, stream, or download content that is
  **public-domain, openly licensed, or that you own / otherwise have
  the right to access** in your jurisdiction.
- You are responsible for complying with copyright law where you
  live and with the terms of service of every third-party site, API,
  debrid service, and addon you choose to configure — including any
  API keys or accounts you supply (TMDB, Trakt, debrid providers,
  personal media servers, etc.).
- The developers of Flux do not encourage, and are not responsible
  for, copyright infringement or any other misuse of the app.
  Copyright infringement is illegal; do not use Flux to infringe.

## 4. Scraping & third-party terms

Sources read pages/APIs exactly as a browser or API client would and
degrade to "no results" when a site is unreachable or presents a
bot check — Flux does not circumvent paywalls, logins, or bot
protection. Third-party sites may change their layout, availability,
or terms at any time, and may restrict automated access. If a site
asks you not to scrape it, don't: disable that source. Use of any
third-party API key is governed by that provider's terms.

## 5. Takedown / rights holders

Because Flux hosts no content, there is nothing copyrighted to
remove **from Flux**. If you are a rights holder and believe a
listing served by a third-party indexer is infringing, the fastest
remedy is to contact that indexer/site operator directly.

If instead your concern is about this repository itself (for
example, code you believe facilitates infringement), open a GitHub
issue on this repository with:

- the specific file(s) and behavior you are concerned about,
- identification of the work and your right to act on its behalf,
- the exact location (URL/path) backing your claim.

Reports with that detail will be reviewed and, where warranted,
the relevant source integration will be removed or adjusted.

## 6. No warranty

Flux (the code) is provided under the MIT License "as is", without
warranty of any kind. See [LICENSE](LICENSE). That license covers
the Flux **code only** — it grants no rights whatsoever in any
movie, show, torrent, poster, logo, or other third-party material
the app may display or reference.

## 7. Privacy note

Flux talks to the third parties you configure (indexers, addons,
debrid/streaming services, metadata APIs) directly from your
device. Anything you search for or play is visible to those
services under their own privacy policies. API keys and tokens you
enter are stored on your device in the app's private preferences.
