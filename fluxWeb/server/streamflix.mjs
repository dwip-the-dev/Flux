/**
 * Direct-API stream resolvers ported from Flick's StreamflixService.ts.
 *
 * These return real HLS/MP4 URLs that the browser (or the Flux app) can play
 * natively — no embed WebView, so a source can never get "stuck" in a player
 * page. Every network call is bounded and failures degrade to an empty list.
 */
import { createDecipheriv, createHash } from 'node:crypto';

const USER_AGENT =
  'Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Mobile Safari/537.36';
const REQUEST_TIMEOUT_MS = 12_000;
const STREAM_KEY = Buffer.from(
  '7f3e9c2a8b5d1f4e6a9c3b7d2e5f8a1c4b6d9e2f5a8c1b4d7e9f2a5c8b1d4e7f',
  'hex',
);
const VIDROCK = 'https://vidrock.net';
const VIDEASY_API = 'https://api.videasy.net';
const VIDEASY_DEC = 'https://enc-dec.app/api/dec-videasy';
const VIDZEE_PLAYER = 'https://player.vidzee.wtf';
const VIDZEE_CORE = 'https://core.vidzee.wtf';
const VIDZEE_PASS = '4f2a9c7d1e8b3a6f0d5c2e9a7b1f4d8c';

const VIDEASY_SERVERS = [
  { name: 'Neon', endpoint: 'mb-flix' },
  { name: 'Yoru', endpoint: 'cdn', movieOnly: true },
  { name: 'Cypher', endpoint: 'downloader2' },
  { name: 'Sage', endpoint: '1movies' },
  { name: 'Breach', endpoint: 'm4uhd' },
  { name: 'Vyse', endpoint: 'hdmovie' },
];

const VIDZEE_SERVERS = [
  ['Nflix', 0], ['Duke', 1], ['Glory', 2], ['Nazy', 3], ['Atlas', 4],
  ['Drag', 5], ['Achilles', 6], ['Viet', 7], ['Hindi', 9], ['Bengali', 10],
  ['Tamil', 11], ['Telugu', 12], ['Malayalam', 13],
];

function fetchBounded(url, init = {}, timeoutMs = REQUEST_TIMEOUT_MS) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  return fetch(url, {
    ...init,
    signal: ctrl.signal,
    headers: { 'User-Agent': USER_AGENT, Accept: 'application/json', ...(init.headers || {}) },
  }).finally(() => clearTimeout(timer));
}

async function fetchJsonBounded(url, init) {
  const res = await fetchBounded(url, init);
  if (!res.ok) return null;
  try { return await res.json(); } catch { return null; }
}

function b64ToBytes(payload, urlSafe = false) {
  const normalized = urlSafe ? String(payload).replace(/-/g, '+').replace(/_/g, '/') : String(payload);
  const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4);
  return Buffer.from(padded, 'base64');
}

function decryptGcm(key, nonce, ciphertextAndTag) {
  const tag = ciphertextAndTag.subarray(ciphertextAndTag.length - 16);
  const data = ciphertextAndTag.subarray(0, ciphertextAndTag.length - 16);
  const decipher = createDecipheriv('aes-256-gcm', key, nonce);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(data), decipher.final()]).toString('utf8').trim();
}

function decryptCbc(key, iv, ciphertext) {
  const decipher = createDecipheriv('aes-256-cbc', key, iv);
  return Buffer.concat([decipher.update(ciphertext), decipher.final()]).toString('utf8').trim();
}

function kindOf(type, url) {
  return String(type || '').toLowerCase() === 'hls' || /\.m3u8(\?|#|$)/i.test(url) ? 'hls' : 'file';
}

function isHttpUrl(url) {
  return typeof url === 'string' && /^https?:\/\//i.test(url);
}

const slug = (name) => String(name || '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');

function normalizeParams(raw) {
  const tmdbId = String(raw?.tmdbId || '').trim().replace(/^tmdb:/, '').split(':')[0];
  if (!/^\d+$/.test(tmdbId)) return null;
  return {
    tmdbId,
    mediaType: raw.mediaType === 'tv' ? 'tv' : 'movie',
    season: Number.isInteger(raw.season) ? raw.season : undefined,
    episode: Number.isInteger(raw.episode) ? raw.episode : undefined,
    title: String(raw.title || ''),
    year: String(raw.year || ''),
    imdbId: String(raw.imdbId || ''),
  };
}

// ------------------------------------------------------------------ Vidrock

async function pickAtlasMp4(listUrl) {
  const data = await fetchJsonBounded(listUrl, {
    headers: { Referer: `${VIDROCK}/`, Origin: VIDROCK },
  });
  if (!Array.isArray(data)) return null;
  const best = data
    .filter((q) => isHttpUrl(q?.url))
    .sort((a, b) => (b.resolution || 0) - (a.resolution || 0))[0];
  return best?.url || null;
}

async function listVidrock(p) {
  const isTv = p.mediaType === 'tv' && p.season != null && p.episode != null;
  const url = isTv
    ? `${VIDROCK}/api/tv/${p.tmdbId}/${p.season}/${p.episode}`
    : `${VIDROCK}/api/movie/${p.tmdbId}`;
  const body = await fetchJsonBounded(url, {
    headers: { Referer: `${VIDROCK}/`, Origin: VIDROCK },
  });
  if (!body || typeof body !== 'object' || Array.isArray(body)) return [];

  const out = [];
  for (const [name, data] of Object.entries(body)) {
    if (!isHttpUrl(data?.url) && typeof data?.url !== 'string') continue;
    let uri = null;
    try {
      const packed = b64ToBytes(data.url, true);
      if (packed.length >= 28) uri = decryptGcm(STREAM_KEY, packed.subarray(0, 12), packed.subarray(12));
    } catch { /* not an encrypted url */ }
    if (!isHttpUrl(uri)) continue;
    let kind = kindOf(data.type, uri);
    if (!/\.m3u8(\?|#|$)/i.test(uri)) {
      const mp4 = await pickAtlasMp4(uri);
      if (mp4) { uri = mp4; kind = 'file'; }
      else if (name.toLowerCase() === 'atlas') continue;
    }
    out.push({
      id: `vidrock-${slug(name)}`,
      name: `${name} (Vidrock)`,
      language: data.language || '',
      kind,
      uri,
      headers: { Referer: `${VIDROCK}/`, Origin: VIDROCK, 'User-Agent': USER_AGENT },
      subtitles: [],
      extractor: 'vidrock',
    });
  }
  return out;
}

// ------------------------------------------------------------------ Videasy

function listVideasy(p) {
  return VIDEASY_SERVERS
    .filter((s) => !(s.movieOnly && p.mediaType !== 'movie'))
    .map((s) => {
      const isTv = p.mediaType === 'tv' && p.season != null && p.episode != null;
      const qs = new URLSearchParams({
        title: p.title,
        mediaType: isTv ? 'tv' : 'movie',
        year: p.year,
        tmdbId: p.tmdbId,
        imdbId: p.imdbId,
      });
      if (isTv) { qs.set('episodeId', String(p.episode)); qs.set('seasonId', String(p.season)); }
      const extractUrl = `${VIDEASY_API}/${s.endpoint}/sources-with-title?${qs}`;
      return {
        id: `videasy-${slug(s.name)}`,
        name: `${s.name} (Videasy)`,
        language: 'English',
        kind: s.name === 'Cypher' ? 'file' : 'hls',
        uri: '',
        headers: { Referer: 'https://player.videasy.net/', Origin: 'https://player.videasy.net' },
        subtitles: [],
        extractor: 'videasy',
        extractUrl,
      };
    });
}

async function resolveVideasy(source) {
  if (!source.extractUrl) return null;
  const res = await fetchBounded(source.extractUrl);
  if (!res.ok) return null;
  const encData = await res.text();
  const decRes = await fetchBounded(VIDEASY_DEC, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ text: encData, id: source.extractUrl.includes('tmdbId=')
      ? new URL(source.extractUrl).searchParams.get('tmdbId') || '' : '' }),
  });
  if (!decRes.ok) return null;
  const decJson = await decRes.json().catch(() => null);
  if (!decJson) return null;
  let result = decJson.result;
  if (typeof result === 'string') { try { result = JSON.parse(result); } catch { return null; } }
  const uri = result?.sources?.[0]?.url;
  if (!isHttpUrl(uri)) return null;
  const subtitles = (result.subtitles || [])
    .filter((s) => s?.url)
    .map((s) => ({ label: s.lang || 'Unknown', file: s.url }));
  return { ...source, uri, subtitles, kind: kindOf('', uri) };
}

// ------------------------------------------------------------------- Vidzee

let vidzeeMasterKey = '';
async function getVidzeeMasterKey() {
  if (vidzeeMasterKey) return vidzeeMasterKey;
  const res = await fetchBounded(`${VIDZEE_CORE}/api-key`, {
    headers: { Origin: VIDZEE_PLAYER, Referer: `${VIDZEE_PLAYER}/` },
  });
  if (!res.ok) return null;
  const data = b64ToBytes((await res.text()).trim());
  if (data.length < 28) return null;
  const key = createHash('sha256').update(VIDZEE_PASS).digest();
  const combined = Buffer.concat([data.subarray(28), data.subarray(12, 28)]);
  vidzeeMasterKey = decryptGcm(key, data.subarray(0, 12), combined);
  return vidzeeMasterKey || null;
}

function listVidzee(p) {
  const isTv = p.mediaType === 'tv' && p.season != null && p.episode != null;
  const base = isTv
    ? `${VIDZEE_PLAYER}/api/server?id=${p.tmdbId}&ss=${p.season}&ep=${p.episode}`
    : `${VIDZEE_PLAYER}/api/server?id=${p.tmdbId}`;
  return VIDZEE_SERVERS.map(([name, index]) => ({
    id: `vidzee-${slug(name)}`,
    name: `${name} (Vidzee)`,
    language: ['Hindi', 'Bengali', 'Tamil', 'Telugu', 'Malayalam'].includes(name) ? name : 'English',
    kind: name === 'Duke' ? 'file' : 'hls',
    uri: '',
    headers: { Referer: `${VIDZEE_PLAYER}/`, Origin: VIDZEE_PLAYER, 'User-Agent': USER_AGENT },
    subtitles: [],
    extractor: 'vidzee',
    extractUrl: `${base}&sr=${index}`,
  }));
}

async function resolveVidzee(source) {
  const masterKey = await getVidzeeMasterKey();
  if (!masterKey || !source.extractUrl) return null;
  const json = await fetchJsonBounded(source.extractUrl, {
    headers: { Origin: VIDZEE_PLAYER, Referer: `${VIDZEE_PLAYER}/` },
  });
  const encrypted = json?.url?.[0]?.link;
  if (!encrypted) return null;
  const decoded = b64ToBytes(typeof encrypted === 'string' ? encrypted : '').toString('utf8');
  const [ivB64, ctB64] = decoded.split(':');
  if (!ivB64 || !ctB64) return null;
  const key = Buffer.alloc(32);
  Buffer.from(masterKey).subarray(0, 32).copy(key);
  const uri = decryptCbc(key, b64ToBytes(ivB64), b64ToBytes(ctB64));
  if (!isHttpUrl(uri)) return null;
  const subtitles = (json.tracks || [])
    .filter((t) => t?.url)
    .map((t) => ({ label: t.lang || 'Unknown', file: t.url }));
  return { ...source, uri, subtitles, kind: kindOf('', uri) };
}

// ---------------------------------------------------------------- public API

function rank(a, b) {
  const score = (s) => {
    if (s.uri && /english/i.test(s.language || '') && s.kind === 'hls' && s.id.startsWith('vidrock-')) return 0;
    if (s.uri && /english/i.test(s.language || '') && s.kind === 'hls') return 1;
    if (s.uri && /english/i.test(s.language || '')) return 2;
    if (s.uri && s.kind === 'hls') return 3;
    if (s.uri) return 4;
    return 5;
  };
  return score(a) - score(b);
}

/** Candidate list (Vidrock pre-resolved; Videasy/Vidzee need a second call). */
export async function listStreamflixSources(rawParams) {
  const p = normalizeParams(rawParams);
  if (!p) return [];
  const vidrock = await listVidrock(p).catch(() => []);
  return [...vidrock, ...listVideasy(p), ...listVidzee(p)].sort(rank);
}

/**
 * Best natively-playable source. When sourceId is given, only that source is
 * resolved. Always returns a plain object safe to JSON.stringify.
 */
export async function resolveStreamflix(rawParams, sourceId = '') {
  const p = normalizeParams(rawParams);
  if (!p) return null;
  let candidates = await listStreamflixSources(p);
  if (sourceId) candidates = candidates.filter((s) => s.id === sourceId);
  for (const source of candidates) {
    if (!source.uri) {
      let resolved = null;
      try {
        if (source.extractor === 'videasy') resolved = await resolveVideasy(source);
        else if (source.extractor === 'vidzee') resolved = await resolveVidzee(source);
      } catch { /* try next provider */ }
      if (!resolved?.uri) continue;
      Object.assign(source, resolved);
    }
    const kind = /\.m3u8(\?|#|$)/i.test(source.uri) ? 'hls' : 'file';
    return {
      id: source.id,
      name: source.name,
      kind,
      url: source.uri,
      headers: source.headers,
      subtitles: source.subtitles || [],
      extractor: source.extractor,
    };
  }
  return null;
}
