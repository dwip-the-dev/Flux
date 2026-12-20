/**
 * Built-in direct & embed streaming sources ported from the Flux Android app
 * (CinextmaSource + StreambertSource + UniversalEmbedResolver concepts).
 *
 * Every provider URL (and any inner player iframe / extracted .m3u8/.mp4) is
 * live-verified on the local Node server (DNS resolution, HTTP status,
 * X-Frame-Options / CSP frame-ancestors, and error-page checks) before being
 * surfaced to the UI so dead/IP-not-found/frame-blocked sources are never shown.
 */
import dns from 'node:dns/promises';

const BROWSER_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';

const CACHE_TTL_MS = 10 * 60 * 1000;
const MAX_CACHE_ENTRIES = 300;
const tmdbIdCache = new Map();
const verifyCache = new Map();

function setBoundedCache(cache, key, value) {
  if (cache.size >= MAX_CACHE_ENTRIES) {
    const oldest = cache.keys().next().value;
    if (oldest !== undefined) cache.delete(oldest);
  }
  cache.set(key, { value, at: Date.now() });
}

function getBoundedCache(cache, key) {
  const hit = cache.get(key);
  if (!hit) return undefined;
  if (Date.now() - hit.at > CACHE_TTL_MS) {
    cache.delete(key);
    return undefined;
  }
  return hit.value;
}

async function fetchTextSafe(url, { timeoutMs = 4500, headers = {} } = {}) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      signal: ctrl.signal,
      redirect: 'follow',
      headers: {
        'User-Agent': BROWSER_UA,
        ...headers,
      },
    });
    if (!res.ok) return null;
    return await res.text();
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

export async function resolveTmdbIdFromImdb(imdbId, isSeries = false) {
  if (!imdbId || !String(imdbId).startsWith('tt')) return null;
  const key = `${imdbId}|${isSeries ? 'tv' : 'm'}`;
  if (tmdbIdCache.has(key)) return tmdbIdCache.get(key);

  const clean = imdbId.replace(/[^A-Za-z0-9]/g, '');
  const prop = isSeries ? 'P4983' : 'P4947';
  const sparql = `SELECT ?tmdb WHERE { ?item wdt:P345 "${clean}". ?item wdt:${prop} ?tmdb. } LIMIT 1`;
  const text = await fetchTextSafe(
    `https://query.wikidata.org/sparql?format=json&query=${encodeURIComponent(sparql)}`,
    { timeoutMs: 4500, headers: { Accept: 'application/sparql-results+json' } }
  );
  if (!text) return null;
  try {
    const json = JSON.parse(text);
    const val = json?.results?.bindings?.[0]?.tmdb?.value;
    if (val && /^\d+$/.test(val)) {
      tmdbIdCache.set(key, val);
      return val;
    }
  } catch {
    // ignore
  }
  return null;
}

// Curated live providers (known-dead player.videasy.to, XFO-blocked aether.ist,
// and 403 embed.vidrift.net excluded; remaining ones still pass live verification).
const EMBED_PROVIDERS = [
  {
    name: 'VidFast',
    recommended: true,
    idType: 'tmdb',
    movieUrl: (id) => `https://vidfast.vc/movie/${id}?autoPlay=true&poster=true&title=true`,
    tvUrl: (id, s, e) => `https://vidfast.vc/tv/${id}/${s}/${e}?autoPlay=true&poster=true&title=true`,
  },
  {
    name: 'VidLink',
    recommended: true,
    idType: 'tmdb',
    movieUrl: (id) =>
      `https://vidlink.pro/movie/${id}?player=jw&primaryColor=9ad1ff&secondaryColor=a2a2a2&iconColor=ffffff&autoplay=true`,
    tvUrl: (id, s, e) =>
      `https://vidlink.pro/tv/${id}/${s}/${e}?player=jw&primaryColor=9ad1ff&secondaryColor=a2a2a2&iconColor=ffffff&autoplay=true`,
  },
  {
    name: 'VidNest',
    recommended: true,
    idType: 'tmdb',
    movieUrl: (id) => `https://vidnest.fun/movie/${id}`,
    tvUrl: (id, s, e) => `https://vidnest.fun/tv/${id}/${s}/${e}`,
  },
  {
    name: 'VidSrc',
    recommended: true,
    idType: 'tmdb',
    movieUrl: (id) => `https://vidsrc.sh/embed/movie?tmdb=${id}`,
    tvUrl: (id, s, e) => `https://vidsrc.sh/embed/tv?tmdb=${id}&season=${s}&episode=${e}`,
  },
  {
    name: 'VsEmbed',
    recommended: false,
    idType: 'tmdb',
    movieUrl: (id) => `https://vsembed.su/embed/movie/${id}?autoplay=1`,
    tvUrl: (id, s, e) => `https://vsembed.su/embed/tv/${id}/${s}/${e}?autoplay=1`,
  },
  {
    name: 'AutoEmbed',
    recommended: false,
    idType: 'tmdb',
    movieUrl: (id) => `https://autoembed.co/movie/tmdb/${id}`,
    tvUrl: (id, s, e) => `https://autoembed.co/tv/tmdb/${id}-${s}-${e}`,
  },
  {
    name: 'NontonGo',
    recommended: false,
    idType: 'tmdb',
    movieUrl: (id) => `https://www.nontongo.win/embed/movie/${id}`,
    tvUrl: (id, s, e) => `https://www.nontongo.win/embed/tv/${id}/${s}/${e}`,
  },
  {
    name: '2Embed',
    recommended: false,
    idType: 'tmdb',
    movieUrl: (id) => `https://www.2embed.cc/embed/${id}`,
    tvUrl: (id, s, e) => `https://www.2embed.cc/embedtv/${id}&s=${s}&e=${e}`,
  },
  {
    name: 'SweetFox',
    recommended: false,
    idType: 'tmdb',
    movieUrl: (id) => `https://sweetfox.st/embed/movie/${id}`,
    tvUrl: (id, s, e) => `https://sweetfox.st/embed/tv/${id}/${s}/${e}`,
  },
  {
    name: 'DeVideoSrc',
    recommended: false,
    idType: 'imdb',
    movieUrl: (id) => `https://devideosrc.co/custom/movie/${id}?autoplay=1`,
    tvUrl: (id, s, e) => `https://devideosrc.co/custom/serial/${id}/${s}/${e}?autoplay=1`,
  },
];

const AD_HOST_FRAGMENTS = [
  'doubleclick',
  'googlesyndication',
  'googleadservices',
  'adservice',
  'propellerads',
  'popads',
  'exoclick',
  'adsterra',
  'monetag',
  'vast',
  'preroll',
];

function isAdLikeUrl(url) {
  const lower = String(url || '').toLowerCase();
  return AD_HOST_FRAGMENTS.some((frag) => lower.includes(frag));
}

export function checkEmbedFrameHeaders(headers) {
  if (!headers) return { allowed: true, reason: null };
  const getHeader = (name) => {
    if (typeof headers.get === 'function') return headers.get(name) || '';
    const found = Object.entries(headers).find(([k]) => k.toLowerCase() === name.toLowerCase());
    return found ? String(found[1] || '') : '';
  };

  const xfo = getHeader('x-frame-options').trim().toUpperCase();
  if (xfo && (xfo.includes('DENY') || xfo.includes('SAMEORIGIN'))) {
    return { allowed: false, reason: `X-Frame-Options: ${xfo}` };
  }

  const csp = getHeader('content-security-policy');
  if (csp) {
    const directives = csp.split(';').map((d) => d.trim());
    const frameAnc = directives.find((d) => d.toLowerCase().startsWith('frame-ancestors'));
    if (frameAnc) {
      const value = frameAnc.slice('frame-ancestors'.length).trim().toLowerCase();
      if (value && !value.includes('*') && !value.includes('http:') && !value.includes('https:')) {
        return { allowed: false, reason: `CSP ${frameAnc}` };
      }
    }
  }
  return { allowed: true, reason: null };
}

export function looksLikeBrokenEmbedHtml(html) {
  const text = String(html || '');
  if (text.trim().length < 80) return true;
  const lower = text.toLowerCase();
  if (
    lower.includes('<title>just a moment') ||
    lower.includes('attention required! | cloudflare') ||
    lower.includes('cf-browser-verification') ||
    lower.includes('/cdn-cgi/challenge-platform')
  ) {
    return true;
  }
  // Ignore error keywords buried inside large JS player bundles (>16 KB);
  // real error/404/deleted/parked pages are compact HTML documents.
  if (text.length < 16_000) {
    if (
      lower.includes('this site can’t be reached') ||
      lower.includes('domain has expired') ||
      lower.includes('account suspended') ||
      lower.includes('media is unavailable') ||
      lower.includes('video not found') ||
      lower.includes('file was deleted') ||
      lower.includes('404 not found') ||
      lower.includes('error 404') ||
      lower.includes('<title>404') ||
      lower.includes('page not found')
    ) {
      return true;
    }
  }
  return false;
}

export function extractInnerIframeUrl(html, baseUrl) {
  const matches = [...String(html || '').matchAll(/<iframe\b[^>]*\bsrc\s*=\s*["']([^"']+)["']/gi)];
  for (const m of matches) {
    const raw = (m[1] || '').trim();
    if (!raw || raw === 'about:blank' || raw.startsWith('javascript:') || isAdLikeUrl(raw)) continue;
    try {
      const resolved = new URL(raw, baseUrl).toString();
      if (resolved.startsWith('http://') || resolved.startsWith('https://')) {
        return resolved;
      }
    } catch {
      // ignore invalid URL
    }
  }
  return null;
}

export function extractDirectMediaUrlsFromHtml(html) {
  const unescaped = String(html || '').replace(/\\\//g, '/');
  const matches = [
    ...unescaped.matchAll(/https?:\/\/[^\s"'<>\\]+?\.(?:m3u8|mp4)(?:\?[^\s"'<>\\]*)?/gi),
  ];
  const seen = new Set();
  const out = [];
  for (const m of matches) {
    const streamUrl = m[0];
    if (isAdLikeUrl(streamUrl) || seen.has(streamUrl)) continue;
    seen.add(streamUrl);
    out.push(streamUrl);
    if (out.length >= 3) break;
  }
  return out;
}

async function resolveHostDns(urlStr, timeoutMs = 2500) {
  let hostname;
  try {
    hostname = new URL(urlStr).hostname;
  } catch {
    return false;
  }
  if (!hostname) return false;
  try {
    await Promise.race([
      dns.lookup(hostname),
      new Promise((_, reject) => setTimeout(() => reject(new Error('DNS timeout')), timeoutMs)),
    ]);
    return true;
  } catch {
    return false;
  }
}

export async function probeHttpStreamReachable(url, { headers = {}, timeoutMs = 3500 } = {}) {
  const cached = getBoundedCache(verifyCache, `stream:${url}`);
  if (cached !== undefined) return cached;

  const dnsOk = await resolveHostDns(url, 2200);
  if (!dnsOk) {
    setBoundedCache(verifyCache, `stream:${url}`, false);
    return false;
  }

  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const reqHeaders = {
      'User-Agent': BROWSER_UA,
      Range: 'bytes=0-1',
      ...headers,
    };
    let res = await fetch(url, {
      method: 'GET',
      redirect: 'follow',
      signal: ctrl.signal,
      headers: reqHeaders,
    });
    try {
      await res.body?.cancel();
    } catch {
      // ignore body cancel errors
    }
    if (res.status === 405) {
      res = await fetch(url, {
        method: 'HEAD',
        redirect: 'follow',
        signal: ctrl.signal,
        headers: { 'User-Agent': BROWSER_UA, ...headers },
      });
    }
    const ok = res.status >= 200 && res.status < 400;
    setBoundedCache(verifyCache, `stream:${url}`, ok);
    return ok;
  } catch {
    setBoundedCache(verifyCache, `stream:${url}`, false);
    return false;
  } finally {
    clearTimeout(timer);
  }
}

async function fetchAndInspectEmbed(url, referer, timeoutMs = 6500) {
  const dnsOk = await resolveHostDns(url, 2200);
  if (!dnsOk) return { ok: false, reason: 'DNS resolution failed (IP not found)' };

  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      method: 'GET',
      redirect: 'follow',
      signal: ctrl.signal,
      headers: {
        'User-Agent': BROWSER_UA,
        Referer: referer || `${new URL(url).origin}/`,
      },
    });
    if (!res.ok) return { ok: false, reason: `HTTP ${res.status}` };
    const frameCheck = checkEmbedFrameHeaders(res.headers);
    if (!frameCheck.allowed) return { ok: false, reason: frameCheck.reason };
    const html = await res.text();
    if (looksLikeBrokenEmbedHtml(html)) {
      return { ok: false, reason: 'Unavailable or blocked embed page' };
    }
    return {
      ok: true,
      finalUrl: res.url || url,
      html,
    };
  } catch (err) {
    return { ok: false, reason: err?.message || 'Connection failed' };
  } finally {
    clearTimeout(timer);
  }
}

async function verifyProvider(provider, embedUrl) {
  const cached = getBoundedCache(verifyCache, `embed:${embedUrl}`);
  if (cached !== undefined) return cached;

  const origin = (() => {
    try {
      return `${new URL(embedUrl).origin}/`;
    } catch {
      return embedUrl;
    }
  })();

  const top = await fetchAndInspectEmbed(embedUrl, origin, 6500);
  if (!top.ok) {
    setBoundedCache(verifyCache, `embed:${embedUrl}`, null);
    return null;
  }

  const directStreams = [];
  const candidates = extractDirectMediaUrlsFromHtml(top.html);

  const innerIframe = extractInnerIframeUrl(top.html, top.finalUrl);
  if (innerIframe) {
    const inner = await fetchAndInspectEmbed(innerIframe, top.finalUrl, 4000);
    if (!inner.ok) {
      // Wrapper's nested iframe does not resolve or refuses framing -> drop whole provider!
      setBoundedCache(verifyCache, `embed:${embedUrl}`, null);
      return null;
    }
    candidates.push(...extractDirectMediaUrlsFromHtml(inner.html));
  }

  const uniqueCandidates = [...new Set(candidates)].slice(0, 2);
  for (const mediaUrl of uniqueCandidates) {
    const reachable = await probeHttpStreamReachable(mediaUrl, {
      headers: { Referer: top.finalUrl, Origin: origin.replace(/\/+$/, '') },
    });
    if (reachable) {
      directStreams.push({
        addonId: `flux.direct.native.${provider.name.toLowerCase()}`,
        addonName: 'Flux Direct',
        name: `${provider.name} · Direct Stream`,
        title: `Verified ${mediaUrl.includes('.m3u8') ? 'HLS' : 'MP4'} stream · Zero Ads`,
        url: mediaUrl,
        behaviorHints: {
          proxyHeaders: {
            request: {
              Referer: top.finalUrl,
              Origin: origin.replace(/\/+$/, ''),
            },
          },
        },
      });
    }
  }

  const result = {
    directStreams,
    embedStream: {
      addonId: `flux.direct.${provider.name.toLowerCase()}`,
      addonName: 'Flux Direct',
      name: `${provider.name}${provider.recommended ? ' · Verified' : ''}`,
      title: `Verified live Flux web player (${provider.name}) · Zero Debrid required`,
      embedUrl: top.finalUrl || embedUrl,
    },
  };
  setBoundedCache(verifyCache, `embed:${embedUrl}`, result);
  return result;
}

export async function fetchDirectSources({
  imdbId,
  moviedbId,
  type = 'movie',
  season,
  episode,
}) {
  const isSeries = type === 'series' || type === 'anime';
  const s = isSeries ? Number(season || 1) : null;
  const e = isSeries ? Number(episode || 1) : null;

  let tmdb = moviedbId ? String(moviedbId).replace(/[^\d]/g, '') : '';
  if (!tmdb && imdbId) {
    tmdb = (await resolveTmdbIdFromImdb(imdbId, isSeries)) || '';
  }

  const tasks = [];
  for (const p of EMBED_PROVIDERS) {
    const key = p.idType === 'imdb' ? imdbId : tmdb;
    if (!key) continue;
    const embedUrl = isSeries ? p.tvUrl(key, s, e) : p.movieUrl(key);
    tasks.push(verifyProvider(p, embedUrl));
  }

  const settled = await Promise.allSettled(tasks);
  const directNative = [];
  const verifiedEmbeds = [];

  for (const entry of settled) {
    if (entry.status !== 'fulfilled' || !entry.value) continue;
    directNative.push(...entry.value.directStreams);
    verifiedEmbeds.push(entry.value.embedStream);
  }

  return [...directNative, ...verifiedEmbeds];
}
