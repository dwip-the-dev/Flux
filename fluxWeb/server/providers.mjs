/**
 * Direct stream resolvers for external catalogs, ported from AnyFilm's
 * MovieBoxWebContract / MovieBoxLocalRouter and AniFamApi.
 *
 * These return real HLS/MP4 URLs with the headers the CDN requires, so the
 * player plays them in place instead of parking inside an embed WebView.
 */
import { createHash } from 'node:crypto';

const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
const MOVIEBOX_API = 'https://h5-api.aoneroom.com';
const MOVIEBOX_ORIGIN = 'https://movieboxhd.net';
const MOVIEBOX_MEDIA_UA = 'MovieBoxPro/16.2.1 (Android 14; com.community.mbox.in)';
const MOVIEBOX_MEDIA_COOKIE = `Referer=${MOVIEBOX_ORIGIN}/;Origin=${MOVIEBOX_ORIGIN}`;
const DUMMY = ['macdn.aoneroom.com', 'b164fbfb4347792950bdfbfb563d39d9', 'please_update', 'update_app'];
const ANIFAM_API = 'https://anifam.net/api/v1/app';
const ANIFAM_HEADERS = {
  accept: 'application/json',
  'x-app-version': '20',
  'x-app-platform': 'android',
  'user-agent': 'okhttp/4.12.0',
};
const TIMEOUT_MS = 12_000;

let cachedBearer = '';
let bearerExpiry = 0;

async function bounded(url, init = {}) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), TIMEOUT_MS);
  try {
    return await fetch(url, { ...init, signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function jsonBounded(url, init) {
  const res = await bounded(url, init);
  if (!res.ok) return null;
  try { return await res.json(); } catch { return null; }
}

const isHttp = (u) => typeof u === 'string' && /^https?:\/\//i.test(u);
const clip = (s, n = 240) => String(s || '').trim().slice(0, n);

// ------------------------------------------------------------------ MovieBox

function clientToken() {
  const seconds = String(Math.floor(Date.now() / 1000));
  const md5 = createHash('md5').update([...seconds].reverse().join('')).digest('hex');
  return `${seconds},${md5}`;
}

function movieboxHeaders(detailPath) {
  return {
    Accept: 'application/json',
    'Content-Type': 'application/json',
    'X-Client-Info': '{"timezone":"Asia/Kolkata"}',
    'X-Request-Lang': 'en',
    'x-site-domain': '',
    Referer: detailPath ? `${MOVIEBOX_ORIGIN}/detail/${detailPath}` : `${MOVIEBOX_ORIGIN}/`,
    Origin: MOVIEBOX_ORIGIN,
    'User-Agent': UA,
  };
}

async function movieboxBearer(force = false) {
  if (!force && cachedBearer && Date.now() < bearerExpiry) return cachedBearer;
  const res = await bounded(`${MOVIEBOX_API}/wefeed-h5api-bff/home`, {
    headers: { ...movieboxHeaders(), 'X-Client-Token': clientToken() },
  });
  if (!res.ok) return '';
  let user = null;
  try { user = JSON.parse(res.headers.get('x-user') || '{}'); } catch { /* none */ }
  const token = String(user?.token || '');
  if (!token) return '';
  cachedBearer = token;
  bearerExpiry = Date.now() + 30 * 60 * 1000;
  return token;
}

async function movieboxJson(path, { detailPath = '', body = null } = {}) {
  let token = await movieboxBearer();
  if (!token) return null;
  for (let attempt = 0; attempt < 2; attempt++) {
    const headers = {
      ...movieboxHeaders(detailPath),
      Authorization: `Bearer ${token}`,
      'X-Client-Token': clientToken(),
    };
    const res = await bounded(`${MOVIEBOX_API}${path}`, {
      method: body ? 'POST' : 'GET',
      headers,
      body: body ? JSON.stringify(body) : undefined,
    });
    if ((res.status === 401 || res.status === 403) && attempt === 0) {
      token = await movieboxBearer(true);
      if (!token) return null;
      continue;
    }
    if (!res.ok) return null;
    try { return await res.json(); } catch { return null; }
  }
  return null;
}

function detailPathOf(raw) {
  const value = clip(raw);
  if (!value) return '';
  const after = value.includes('/detail/') ? value.split('/detail/').slice(1).join('/detail/') : value.split('/').pop();
  const path = after.split('?')[0].split('#')[0].replace(/^\/+|\/+$/g, '');
  return /^[A-Za-z0-9_-]+$/.test(path) ? path : '';
}

function resolutionOf(s) {
  const nums = [s.resolution, ...String(s.resolutions || '').split(','), s.quality, s.height]
    .map((v) => parseInt(String(v || '').replace(/p$/i, ''), 10))
    .filter((n) => Number.isFinite(n) && n >= 1 && n <= 4320);
  return nums.length ? Math.max(...nums) : 0;
}

function isTrue(v) {
  return v === true || v === 1 || v === '1' || String(v).toLowerCase() === 'true';
}

async function resolveMoviebox(params) {
  const title = String(params.title || '').trim();
  if (!title) return [];
  const terms = [...new Set([title, title.replace(/\s*[\[(][^\])]*[\])]/g, ' ').trim()])].filter(Boolean).slice(0, 3);
  let subjectId = '';
  let detailPath = '';
  for (const term of terms) {
    const json = await movieboxJson('/wefeed-h5api-bff/subject/search', {
      body: { keyword: term, page: 1, perPage: 24, subjectType: 0 },
    });
    const data = json?.data || json || {};
    const items = data.items || data.list || [];
    let best = -1;
    for (const item of items) {
      const id = String(item.subjectId ?? item.id ?? '').trim();
      if (!/^\d+$/.test(id)) continue;
      const name = String(item.title || item.name || '');
      let score = 0;
      if (name.toLowerCase() === title.toLowerCase()) score = 10;
      else if (name.toLowerCase().includes(title.toLowerCase()) || title.toLowerCase().includes(name.toLowerCase())) score = 4;
      if (params.year && String(item.year || item.releaseYear || '').includes(String(params.year))) score += 3;
      if (score > best) {
        best = score;
        subjectId = id;
        detailPath = detailPathOf(item.detailPath || item.detailUrl);
      }
    }
    if (subjectId && best >= 4) break;
  }
  if (!subjectId) return [];

  const se = Math.max(0, Number(params.season) || 0);
  const ep = Math.max(0, Number(params.episode) || 0);
  const q = new URLSearchParams({ subjectId, se: String(se), ep: String(ep), detailPath, streamSignType: '1' });
  const playJson = await movieboxJson(`/wefeed-h5api-bff/subject/play?${q}`, { detailPath });
  const data = playJson?.data || playJson || {};
  if (isTrue(data.limited) || isTrue(data.vipLocked) || (Object.hasOwn(data, 'hasResource') && !data.hasResource)) return [];
  const headers = {
    Referer: `${MOVIEBOX_ORIGIN}/`, Origin: MOVIEBOX_ORIGIN,
    Cookie: MOVIEBOX_MEDIA_COOKIE, 'User-Agent': MOVIEBOX_MEDIA_UA,
  };
  const out = [];
  let firstId = '';
  for (const s of data.streams || []) {
    if (isTrue(s.vipLocked) || s.drm) continue;
    const codec = String(s.codecName || '').toLowerCase();
    if (codec && !['h264', 'avc', 'h265', 'hevc'].includes(codec)) continue;
    const url = String(s.url || s.playUrl || s.src || '').trim();
    if (!/^https:\/\//i.test(url) || DUMMY.some((m) => url.toLowerCase().includes(m))) continue;
    const res = resolutionOf(s);
    if (!firstId) firstId = String(s.id ?? '');
    out.push({
      name: `MovieBox · ${res ? `${res}p` : s.quality || s.label || 'Source'}`,
      url, headers, kind: /\.m3u8(\?|$)/i.test(url) ? 'hls' : 'file',
      subtitles: [], extractor: 'moviebox',
    });
  }
  if (!firstId) return out.slice(0, 8);
  const capJson = await movieboxJson(
    `/wefeed-h5api-bff/subject/caption?${new URLSearchParams({ subjectId, id: firstId })}`,
    { detailPath },
  );
  const captions = (capJson?.data || capJson || {}).captions || [];
  const subs = captions
    .map((c) => ({ label: String(c.lanName || c.label || c.name || c.lan || 'Unknown'), file: String(c.url || c.src || '') }))
    .filter((s) => /^https?:\/\//i.test(s.file));
  return out.slice(0, 8).map((s) => ({ ...s, subtitles: subs }));
}

// ------------------------------------------------------------------- AniFam

async function anifamJson(path, body = null) {
  return jsonBounded(`${ANIFAM_API}${path}`, {
    method: body ? 'POST' : 'GET',
    headers: { ...ANIFAM_HEADERS, ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
}

async function resolveAnifam(params) {
  const title = String(params.title || '').trim();
  if (!title) return [];
  const search = await anifamJson(`/search?q=${encodeURIComponent(title)}`);
  const root = search?.data ?? search ?? {};
  const items = root.data || root.items || [];
  let animeId = 0;
  let best = -1;
  for (const item of items) {
    const id = Number(item.id);
    if (!Number.isFinite(id) || id <= 0) continue;
    const name = String(item.title || item.name || '');
    let score = 0;
    if (name.toLowerCase() === title.toLowerCase()) score = 10;
    else if (name.toLowerCase().includes(title.toLowerCase()) || title.toLowerCase().includes(name.toLowerCase())) score = 4;
    if (score > best) { best = score; animeId = id; }
  }
  if (!animeId || best < 0) return [];
  const epJson = await anifamJson(`/anime/${animeId}/episodes`);
  const epRoot = epJson?.data ?? epJson ?? {};
  const eps = epRoot.data || epRoot.episodes || [];
  let epId = 0;
  if (params.episode > 0) {
    const hit = eps.find((e) => Math.round(Number(e.number) || 0) === Number(params.episode));
    if (hit) epId = Number(hit.id) || 0;
  }
  if (!epId) epId = Number(eps[0]?.id) || 0;
  if (!epId) return [];

  const out = [];
  for (const track of ['sub', 'dub']) {
    const play = await anifamJson(`/episodes/${epId}/play`, { track });
    for (const src of play?.sources || []) {
      let url = String(src.url || '').trim();
      const serverId = Number(src.server_id) || 0;
      if (!isHttp(url) && serverId) {
        const resolved = await anifamJson(`/episodes/${epId}/resolve`, { server_id: serverId, track });
        url = String(resolved?.url || '').trim();
      }
      if (!isHttp(url)) continue;
      const headers = {
        ...(src.media_headers || {}),
        Referer: 'https://anifam.net/', Origin: 'https://anifam.net',
      };
      const subs = (src.subtitles || [])
        .filter((t) => /^https?:\/\//i.test(String(t.url || '')))
        .map((t) => ({ label: String(t.lang || 'Unknown'), file: String(t.url) }));
      out.push({
        name: `${src.server || 'AniFam'} · ${track.toUpperCase()}`,
        url, headers, subtitles: subs,
        kind: /\.m3u8(\?|$)/i.test(url) ? 'hls' : 'file',
        extractor: 'anifam',
      });
    }
  }
  return out.slice(0, 12);
}

/** Resolve one provider by id. Never throws; returns [] on any failure. */
export async function resolveProvider(provider, params) {
  try {
    if (provider === 'moviebox') return await resolveMoviebox(params);
    if (provider === 'anifam') return await resolveAnifam(params);
  } catch { /* degrade to no sources */ }
  return [];
}

export const PROVIDER_IDS = ['moviebox', 'anifam', 'castle', 'pikashow', 'mxplayer'];
