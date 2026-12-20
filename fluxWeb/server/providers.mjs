/**
 * Direct stream resolvers for external catalogs, ported from AnyFilm's
 * MovieBoxWebContract / MovieBoxLocalRouter and AniFamApi.
 *
 * These return real HLS/MP4 URLs with the headers the CDN requires, so the
 * player plays them in place instead of parking inside an embed WebView.
 */
import { createDecipheriv, createHash, createHmac } from 'node:crypto';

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
  const items = Array.isArray(search?.data) ? search.data
    : Array.isArray(search) ? search
    : (search?.data?.data || search?.data?.items || []);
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
  if (!animeId || best < 4) return [];
  const epJson = await anifamJson(`/anime/${animeId}/episodes`);
  const eps = Array.isArray(epJson?.data) ? epJson.data
    : Array.isArray(epJson) ? epJson
    : (epJson?.data?.data || epJson?.data?.episodes || []);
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

// ---------------------------------------------------------------- MX Player

const MX_API = 'https://api.mxplayer.in/v1/web';
const MX_CF = 'https://d3sgzbosmwirao.cloudfront.net';
const MX_HEADERS = {
  'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36',
  Accept: 'application/json, text/plain, */*',
  Referer: 'https://www.mxplayer.in/', Origin: 'https://www.mxplayer.in',
};
let mxUserId = globalThis.crypto?.randomUUID?.() || String(Date.now());

function mxUrl(path, extra = {}) {
  const q = new URLSearchParams({
    'device-density': '2', platform: 'com.mxplay.desktop',
    'content-languages': 'hi,en', 'kids-mode-enabled': 'false', userid: mxUserId, ...extra,
  });
  return `${MX_API}${path}?${q}`;
}

async function mxJson(url, method = 'GET') {
  const res = await bounded(url, { method, headers: MX_HEADERS, body: method === 'POST' ? '{}' : undefined });
  if (!res.ok) return null;
  try { return await res.json(); } catch { return null; }
}

function mxStreams(obj) {
  if (!obj) return [];
  const hls = obj.hls || {}, dash = obj.dash || {}, third = obj.thirdParty || {};
  const alt = obj.altBalaji || {}, mx = obj.mxplay || {};
  const first = (...v) => v.find((x) => typeof x === 'string' && x.trim() && x !== 'null') || '';
  const fix = (u) => (u && !u.startsWith('http') ? `${MX_CF}/${u.replace(/^\/+/, '')}` : u);
  const out = [];
  const h = fix(first(hls.high, hls.base, hls.main, third.hlsUrl, alt.hlsUrl, mx.hls?.high));
  const d = fix(first(dash.high, dash.base, dash.main, third.dashUrl, alt.dashUrl, mx.dash?.high));
  if (h) out.push({ url: h, kind: 'hls' });
  if (d) out.push({ url: d, kind: 'file' });
  return out;
}

async function resolveMxplayer(params) {
  const title = String(params.title || '').trim();
  if (!title) return [];
  const root = await mxJson(mxUrl('/search/resultv2', { query: title }), 'POST');
  const payload = root?.data || root || {};
  const items = [...(payload.items || [])];
  for (const sec of payload.sections || []) items.push(...(sec.items || []));
  let best = null, bestScore = -1;
  for (const item of items) {
    const name = String(item.title || item.name || '');
    let score = 0;
    if (name.toLowerCase() === title.toLowerCase()) score = 10;
    else if (name.toLowerCase().includes(title.toLowerCase()) || title.toLowerCase().includes(name.toLowerCase())) score = 4;
    if (score > bestScore) { bestScore = score; best = item; }
  }
  if (!best || bestScore < 4) return [];
  const rawId = String(best.id || '');
  if (!rawId) return [];
  const type = String(best.type || 'movie').toLowerCase();
  const label = String(best.title || title);
  const out = [];
  const add = (obj, name) => {
    for (const s of mxStreams(obj)) {
      out.push({ name: `MX Player · ${name} · ${s.kind.toUpperCase()}`, url: s.url, kind: s.kind, headers: MX_HEADERS, subtitles: [], extractor: 'mxplayer' });
    }
  };
  add(best.stream, label);
  const isTv = ['tvshow', 'show', 'series', 'season'].includes(type) || String(best.webUrl || '').includes('/show/') || Number(best.childCount || 0) > 0;
  if (isTv && Number(params.episode) > 0 && !out.length) {
    const seasons = await mxJson(mxUrl('/detail/tab/tvshowseasons', { type: 'tvshow', id: rawId }));
    const seasonItems = (seasons?.data || seasons)?.items || [];
    let season = null;
    for (let i = 0; i < seasonItems.length; i++) {
      const s = seasonItems[i];
      const n = Number(s.seasonNo ?? s.season_no ?? String(s.title || '').match(/(\d+)/)?.[1] ?? 0) || i + 1;
      if (n === Number(params.season)) { season = s; break; }
    }
    if (season?.id) {
      const eps = await mxJson(mxUrl('/detail/tab/tvshowepisodes', { type: 'season', id: season.id, sortOrder: '0' }));
      const epItems = (eps?.data || eps)?.items || [];
      let hit = null;
      for (let j = 0; j < epItems.length; j++) {
        const e = epItems[j];
        const n = Number(e.episodeNo ?? e.episode_number ?? String(e.title || '').match(/(\d+)/)?.[1] ?? 0) || j + 1;
        if (n === Number(params.episode)) { hit = e; break; }
      }
      if (hit) add(hit.stream, String(hit.title || `S${params.season} E${params.episode}`));
    }
  }
  if (!out.length) {
    const detail = await mxJson(mxUrl('/detail/video', { type, id: rawId })) || await mxJson(mxUrl('/detail/video', { type: 'video', id: rawId }));
    add((detail?.data || detail)?.stream, title);
  }
  return out.slice(0, 8);
}

// ------------------------------------------------------------------- Castle

const CASTLE_HOSTS = ['https://api.hwnou.com', 'https://api.flucn.com', 'https://api.fszcxy.com', 'https://api.castlemov.in'];
const CASTLE_PARAMS = { channel: 'IndiaA', clientType: '1', lang: 'en-US', packageName: 'com.external.castle' };
let castleHost = '', castleKey = null, castleTvKey = null;

async function castleInit() {
  if (castleHost && castleKey) return true;
  for (const host of CASTLE_HOSTS) {
    const mobile = await castleFetchKey(host, '1', 'T!BgJB');
    if (mobile) {
      castleHost = host; castleKey = mobile;
      castleTvKey = await castleFetchKey(host, '6', 'w4rQ=n');
      return true;
    }
  }
  return false;
}

async function castleFetchKey(host, type, suffix) {
  try {
    const q = new URLSearchParams({ ...CASTLE_PARAMS, clientType: type === '1' ? '1' : '6' });
    const res = await bounded(`${host}/v0.1/system/getSecurityKey/${type}?${q}`, {
      headers: { 'User-Agent': 'okhttp/4.9.0' },
    });
    if (!res.ok) return null;
    const json = await res.json();
    if (json?.code !== 200) return null;
    const full = Buffer.concat([Buffer.from(String(json.data), 'base64'), Buffer.from(suffix, 'utf8')]);
    return full.subarray(0, 16);
  } catch { return null; }
}

function castleDecrypt(text) {
  const trimmed = String(text || '').trim();
  if (trimmed.startsWith('{') && trimmed.endsWith('}')) {
    try { return JSON.parse(trimmed); } catch { return null; }
  }
  for (const key of [...new Set([castleKey, castleTvKey].filter(Boolean))]) {
    try {
      const ct = Buffer.from(trimmed, 'base64');
      const d = createDecipheriv('aes-128-cbc', key, key);
      return JSON.parse(Buffer.concat([d.update(ct), d.final()]).toString('utf8'));
    } catch { /* try next key */ }
  }
  return null;
}

async function castleReq(endpoint, params = {}, body = null) {
  if (!castleHost || !castleKey) return null;
  const q = new URLSearchParams({ ...params, ...CASTLE_PARAMS });
  const res = await bounded(`${castleHost}/${endpoint}?${q}`, {
    method: body ? 'POST' : 'GET',
    headers: { 'User-Agent': 'okhttp/4.9.0', ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!res.ok) return null;
  return castleDecrypt(await res.text());
}

async function resolveCastle(params) {
  const title = String(params.title || '').trim();
  if (!title || !(await castleInit())) return [];
  const search = await castleReq('film-api/v1.1.0/movie/searchByKeyword', { keyword: title, mode: '1', page: '1', size: '30' });
  const rows = search?.data?.rows || [];
  let movieId = '', best = -1;
  for (const row of rows) {
    const id = row.movieId || row.id || row.redirectId;
    if (!id || id === '0') continue;
    const name = String(row.title || row.name || '');
    let score = 0;
    if (name.toLowerCase() === title.toLowerCase()) score = 10;
    else if (name.toLowerCase().includes(title.toLowerCase()) || title.toLowerCase().includes(name.toLowerCase())) score = 4;
    if (score > best) { best = score; movieId = String(id); }
  }
  if (!movieId || best < 4) return [];
  const detail = await castleReq('film-api/v1.9.9/movie', { movieId });
  let data = detail?.data || detail || {};
  let targetId = movieId, epId = movieId;
  if (Number(params.season) > 0) {
    const season = (data.seasons || []).find((s) => Number(s.number) === Number(params.season));
    if (season?.movieId) targetId = String(season.movieId);
  }
  if (targetId !== movieId) data = (await castleReq('film-api/v1.9.9/movie', { movieId: targetId }))?.data || data;
  const episodes = data.episodes || [];
  const ep = (Number(params.episode) > 0 && episodes.find((e) => Number(e.number) === Number(params.episode))) || episodes[0];
  if (ep?.id) epId = String(ep.id);
  const play = await castleReq('film-api/v2.0.1/movie/getVideo2', {}, {
    mode: '1', appMarket: 'GuanWang', clientType: '1', woolUser: 'false',
    apkSignKey: 'ED0955EB04E67A1D9F3305B95454FED485261475', androidVersion: '13',
    movieId: targetId, episodeId: epId, isNewUser: 'true', resolution: '2',
    packageName: 'com.external.castle',
  });
  const base = play?.data?.videoUrl;
  if (!base) return [];
  const signed = /Signature=|KeyName=|Expires=/i.test(base);
  const out = [];
  const add = (u, q) => out.push({ name: `Castle · ${q}`, url: u, kind: 'hls', headers: { 'User-Agent': 'okhttp/4.9.0' }, subtitles: [], extractor: 'castle' });
  if (!signed && base.includes('/720/')) add(base.replace('/720/', '/1080/'), '1080p');
  add(base, '720p');
  if (!signed && base.includes('/720/')) add(base.replace('/720/', '/480/'), '480p');
  const subs = (play.data.subtitles || []).map((s) => ({ label: String(s.title || 'Unknown'), file: String(s.url || '') })).filter((s) => isHttp(s.file));
  return out.slice(0, 8).map((s) => ({ ...s, subtitles: subs }));
}

// ----------------------------------------------------------------- PikaShow

const PIKA_BASE = 'https://manoda.co';
const PIKA_KEY = 'picashow-api-secret-key';
const PIKA_VER = '2611111';
const PIKA_WV_UA = 'Mozilla/5.0 (Linux; Android 13; sdk_gphone_x86_64 Build/TE1A.220922.010; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/103.0.5060.71 Mobile Safari/537.36';
const PIKA_SAFARI_UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 13_5_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.1.1 Mobile/15E148 Safari/604.1';
const pikaUuid = globalThis.crypto?.randomUUID?.() || String(Date.now());
const pikaGaid = globalThis.crypto?.randomUUID?.() || String(Date.now());

function pikaHeaders(method, path) {
  const ts = String(Math.floor(Date.now() / 1000));
  const canonical = `${method.toUpperCase()}\n${path}\n${ts}\n`;
  const sig = createHmac('sha256', PIKA_KEY).update(canonical).digest('hex');
  return {
    'User-Agent': `Pikashow/${PIKA_VER} (Android 13; sdk_gphone_x86_64; Channel/pikashow; gaid/${pikaGaid}); Uuid/${pikaUuid}`,
    'X-API-Key': PIKA_KEY, 'X-Timestamp': ts, 'X-Signature': sig, Connection: 'Keep-Alive',
  };
}

function pikaDecode(encrypted) {
  const xor = [12425, 12327];
  let decoded = [...String(encrypted)].map((ch, i) => String.fromCharCode(ch.charCodeAt(0) ^ xor[i % 2])).join('');
  const idx = decoded.indexOf('/v/');
  if (idx >= 0) decoded = decoded.slice(0, idx) + '/e/' + decoded.slice(idx + 3);
  const out = [];
  for (const u of decoded.split('$').map((s) => s.replace(/[\r\n]/g, '').trim()).filter(Boolean)) {
    if (u.includes('/watch/')) continue;
    out.push([u.includes('pikachu.app&?sinku') ? 'Server1' : `Server${out.length + 1}`, u]);
  }
  return out;
}

function pikaRewrite(url, target) {
  return String(url)
    .replace(/https?:\/\/fuckhimfuckyou\.com/gi, target)
    .replace(/https?:\/\/awsindstream\.com/gi, target)
    .replace(/https?:\/\/quske451vub\.com/gi, target)
    .replace(/https?:\/\/hetka452fer\.com/gi, target);
}

function pikaConfig(html) {
  for (const pat of [
    /let\s+p3\s*=\s*(\{[\s\S]*?\});/, /var\s+p3\s*=\s*(\{[\s\S]*?\});/,
    /pcData\s*=\s*(\{[\s\S]*?\});/, /new\s+HDVBPlayer\s*\(\s*(\{[\s\S]*?\})\s*\)/,
  ]) {
    const m = html.match(pat);
    if (!m) continue;
    try { return JSON.parse(m[1]); } catch { /* next */ }
  }
  return null;
}

function pikaCollectTracks(arr, out, season, episode) {
  if (!Array.isArray(arr)) return;
  const hasFolders = arr.some((x) => Array.isArray(x?.folder));
  if (!hasFolders) {
    for (const o of arr) if (o?.file) out.push([String(o.title || `Track ${out.length + 1}`), String(o.file)]);
    return;
  }
  let seasonNodes = arr.filter((n) => {
    const num = Number((n.title || '').match(/(\d+)/)?.[1] || 0);
    return !season || String(n.id) === String(season) || num === Number(season);
  });
  if (!seasonNodes.length) seasonNodes = arr;
  let epNodes = [];
  for (const s of seasonNodes) {
    for (const e of s.folder || []) {
      const num = Number(String(e.episode || '').match(/(\d+)/)?.[1] || 0);
      if (!episode || num === Number(episode) || String(e.id || '').endsWith(`-${episode}`)) epNodes.push(e);
    }
  }
  if (!epNodes.length) epNodes = seasonNodes.flatMap((s) => s.folder || []);
  pikaCollectTracks(epNodes, out, 0, 0);
}

async function pikaPlaylist(origin, embed, csrf, token) {
  const clean = String(token).replace(/^\/+/, '');
  const candidates = String(token).startsWith('http') ? [token] :
    clean.startsWith('playlist/') && clean.endsWith('.txt') ? [`${origin}/${clean}`] :
    clean.startsWith('playlist/') ? [`${origin}/${clean}`, `${origin}/${clean}.txt`] :
    clean.endsWith('.txt') ? [`${origin}/playlist/${clean}`] :
    [`${origin}/playlist/${clean}.txt`, `${origin}/playlist/${clean}`];
  for (const url of candidates) {
    try {
      const res = await bounded(url, {
        method: 'POST',
        headers: { 'User-Agent': PIKA_WV_UA, Origin: origin, Referer: embed, 'X-CSRF-TOKEN': csrf },
      });
      if (res.ok) {
        const text = (await res.text()).trim();
        if (text) return text;
      }
    } catch { /* next */ }
  }
  return '';
}

async function pikaResolveLink(raw, season, episode, label) {
  if (/youtube\.com|youtu\.be/i.test(raw)) return [];
  const out = [];
  const direct = (url, name, headers) => out.push({
    name: `PikaShow · ${name}`, url, kind: /\.m3u8(\?|$)/i.test(url) ? 'hls' : 'file',
    headers, subtitles: [], extractor: 'pikashow',
  });
  if (/streamtape\./i.test(raw)) {
    const u = raw.replace(/streamtape\.com/gi, 'streamtape.site');
    direct(u, `Auto (${label})`, { Referer: 'https://streamtape.site/', Origin: 'https://streamtape.site', 'User-Agent': PIKA_SAFARI_UA });
    return out;
  }
  if (!raw.includes('pikachu.app&?sinku') && !raw.includes('/play/')) {
    if (raw.includes('/e/') && !/\.m3u8|\.mp4/i.test(raw)) return [];
    let origin = '';
    try { const u = new URL(raw); origin = u.origin; } catch { /* none */ }
    direct(raw, `Auto (${label})`, { Referer: `${origin}/`, Origin: origin, 'User-Agent': PIKA_SAFARI_UA });
    return out;
  }
  const cleaned = raw.replace(/d=pikachu\.app/gi, 'd=allmovielandapp.app').replace(/&?\?sinku/g, '').replace(/\?sinku/g, '');
  for (const embed of [...new Set([pikaRewrite(cleaned, 'https://quske451vub.com'), pikaRewrite(cleaned, 'https://hetka452fer.com'), cleaned])]) {
    try {
      const u = new URL(embed);
      const origin = u.origin;
      const res = await bounded(embed, { headers: { 'User-Agent': PIKA_WV_UA, Referer: `${origin}/` } });
      if (!res.ok) continue;
      const cfg = pikaConfig(await res.text());
      if (!cfg) continue;
      const csrf = String(cfg.key || ''), file = String(cfg.file || '');
      if (!file) continue;
      const body = await pikaPlaylist(origin, embed, csrf, file);
      const cookie = { Cookie: `Referer=${origin}/; Origin=${origin}; User-Agent=${PIKA_SAFARI_UA}` };
      if (body.includes('.m3u8') && !body.startsWith('[')) {
        direct(body.replace(/^"|"$/g, ''), `Auto (${label})`, cookie);
        return out;
      }
      if (body.startsWith('[')) {
        let arr = null;
        try { arr = JSON.parse(body); } catch { continue; }
        const tracks = [];
        pikaCollectTracks(arr, tracks, season, episode);
        for (const [title, token] of tracks) {
          const final = String(token).startsWith('http') && !String(token).includes('/playlist/')
            ? String(token)
            : (await pikaPlaylist(origin, embed, csrf, token)).replace(/^"|"$/g, '');
          if (final && (final.includes('.m3u8') || final.startsWith('http'))) {
            direct(final, tracks.length > 1 ? `${title} · ${label}` : `Auto (${label})`, cookie);
          }
        }
        if (out.length) return out;
      }
    } catch { /* next candidate */ }
  }
  return [];
}

async function resolvePikashow(params) {
  const title = String(params.title || '').trim();
  if (!title) return [];
  const catalogs = await Promise.all(['series', 'bollywood', 'hollywood'].map(async (section) => {
    const path = '/v1/api/videos';
    try {
      const res = await bounded(`${PIKA_BASE}${path}?type=${section}&channel=pikashow`, { headers: pikaHeaders('GET', path) });
      if (!res.ok) return null;
      return { section, json: await res.json() };
    } catch { return null; }
  }));
  let target = null, isTv = false, best = -1;
  for (const cat of catalogs.filter(Boolean)) {
    const arr = cat.json?.series || cat.json?.records || [];
    for (const item of arr) {
      const name = String(item.t || '').trim();
      if (!name) continue;
      let score = 0;
      if (name.toLowerCase() === title.toLowerCase()) score = 10;
      else if (name.toLowerCase().includes(title.toLowerCase()) || title.toLowerCase().includes(name.toLowerCase())) score = 4;
      if (score > best) { best = score; target = item; isTv = cat.section === 'series'; }
    }
  }
  if (!target || best < 4) return [];
  let node = target;
  if (isTv && Number(params.season) > 0) {
    const details = target.detail || [];
    let seasonNode = details.find((s) => Number(String(s.season || '').match(/(\d+)/)?.[1] || 0) === Number(params.season));
    if (seasonNode && Number(params.episode) > 0) {
      const ep = (seasonNode.episodes || []).find((e) => Number(String(e.e || '').match(/(\d+)/)?.[1] || 0) === Number(params.episode));
      if (ep) seasonNode = ep;
    }
    if (seasonNode) node = seasonNode;
  }
  const links = [];
  const seen = new Set();
  for (const link of node.clientUrls || []) {
    if (link.url && !seen.has(link.url)) { seen.add(link.url); links.push([String(link.label || 'Server 1'), String(link.url)]); }
  }
  const enc = String(node.encU || node.encUrl || '');
  if (enc) for (const [label, url] of pikaDecode(enc)) if (!seen.has(url)) { seen.add(url); links.push([label, url]); }
  if (!links.length && !isTv) for (let i = 0; i < (target.detail || []).length; i++) {
    const u = String(target.detail[i]?.url || '');
    if (u) links.push([`Server ${i + 1}`, u]);
  }
  const out = [];
  for (const [label, raw] of links) {
    const res = await pikaResolveLink(raw, Number(params.season) || 0, Number(params.episode) || 0, label);
    out.push(...res);
    if (res.length) break;
  }
  return out.slice(0, 12);
}

/** Resolve one provider by id. Never throws; returns [] on any failure. */
export async function resolveProvider(provider, params) {
  try {
    if (provider === 'moviebox') return await resolveMoviebox(params);
    if (provider === 'anifam') return await resolveAnifam(params);
    if (provider === 'mxplayer') return await resolveMxplayer(params);
    if (provider === 'castle') return await resolveCastle(params);
    if (provider === 'pikashow') return await resolvePikashow(params);
  } catch { /* degrade to no sources */ }
  return [];
}

export const PROVIDER_IDS = ['moviebox', 'anifam', 'castle', 'pikashow', 'mxplayer'];
