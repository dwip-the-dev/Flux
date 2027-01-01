import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { Readable } from 'node:stream';
import zlib from 'node:zlib';
import QRCode from 'qrcode';
import { fetchDebridCloudFiles, resolveTorrentStream, unrestrictDebridCloudItem } from './debrid.mjs';
import { fetchDirectSources, probeHttpStreamReachable } from './directSources.mjs';
import { FfmpegHlsManager } from './ffmpegHls.mjs';
import { ImageCache } from './imgCache.mjs';
import {
  anilistFetchSync,
  fetchMdblistList,
  simklFetchSync,
  simklPollPin,
  simklRequestPin,
  simklScrobble,
  traktDeviceCode,
  traktDevicePoll,
  traktFetchSync,
  traktModifyWatchlist,
  traktRefresh,
  traktScrobble,
} from './integrations.mjs';
import { enrichCastMembers, fetchPersonDetail } from './person.mjs';
import { resolveProvider } from './providers.mjs';
import { buildEmbedUrl, getServer, listServers } from './servers.mjs';
import { resolveStreamflix, listStreamflixSources } from './streamflix.mjs';
import { MAX_TRANSFER_BYTES, TransferStore } from './transferStore.mjs';
import {
  isPrivateOrReservedIp,
  sanitizeForwardHeaders,
  validateHttpUrl,
  validateHttpUrlForFetch,
} from './urlSafety.mjs';

const CINEMETA_META = 'https://v3-cinemeta.strem.io';
const JSON_CACHE_TTL_MS = 5 * 60 * 1000;
const MAX_JSON_CACHE = 400;

const jsonCache = new Map();
const inFlightJson = new Map();

let APP_VERSION = '0.1.0';
try {
  APP_VERSION = JSON.parse(fs.readFileSync(path.resolve(import.meta.dirname, '../package.json'), 'utf8')).version || APP_VERSION;
} catch {
  // keep default
}

// ---------- Rate limiting ----------
const RATE_LIMIT_WINDOW_MS = 60_000;
const RATE_LIMIT_API = 300;
const RATE_LIMIT_STATIC = 1000;

// ---------- Provider health / resolve coalescing ----------
const PROVIDER_CACHE_TTL_MS = 30_000;
const MAX_PROVIDER_CACHE = 200;
const providerResolveCache = new Map();
const providerResolveInFlight = new Map();
const providerHealth = new Map();

function recordProviderHealth(name, ok, ms, error = null) {
  const key = String(name || 'unknown');
  const h = providerHealth.get(key) || {
    calls: 0, successes: 0, failures: 0, totalMs: 0, lastMs: 0, lastOk: null, lastError: null, lastAt: 0,
  };
  h.calls += 1;
  if (ok) h.successes += 1; else h.failures += 1;
  h.totalMs += Math.max(0, Number(ms) || 0);
  h.lastMs = Math.max(0, Number(ms) || 0);
  h.lastOk = Boolean(ok);
  h.lastError = error ? String(error).slice(0, 240) : null;
  h.lastAt = Date.now();
  if (providerHealth.size > 128 && !providerHealth.has(key)) {
    const oldest = providerHealth.keys().next().value;
    if (oldest) providerHealth.delete(oldest);
  }
  providerHealth.set(key, h);
}

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.woff2': 'font/woff2',
  '.webmanifest': 'application/manifest+json; charset=utf-8',
  '.xml': 'application/xml; charset=utf-8',
  '.txt': 'text/plain; charset=utf-8',
};

/**
 * Whether a browser Origin may read this server's responses. Only same-host
 * origins are allowed (a dev client on a different port is fine): a wildcard
 * combined with the private-IP-accepting /api/stream would turn this local
 * server into a cross-origin LAN proxy for any website the user visits.
 */
export function corsOriginAllowed(origin, hostHeader) {
  try {
    const o = new URL(origin);
    if (o.protocol !== 'http:' && o.protocol !== 'https:') return false;
    const host = String(hostHeader || '').split(':')[0].toLowerCase();
    if (!host) return false;
    const oh = o.hostname.toLowerCase();
    return oh === host || (oh === 'localhost' && host === '127.0.0.1') || (oh === '127.0.0.1' && host === 'localhost');
  } catch {
    return false;
  }
}

export function getLanIpv4Addresses() {
  const ifaces = os.networkInterfaces();
  const ips = [];
  for (const entries of Object.values(ifaces)) {
    if (!entries) continue;
    for (const info of entries) {
      if (info.family === 'IPv4' && !info.internal && info.address) {
        ips.push(info.address);
      }
    }
  }
  // Prefer typical Wi-Fi/LAN ranges (192.168.x.x, 10.x.x.x, 172.16-31.x.x) first
  return ips.sort((a, b) => scoreLanIp(b) - scoreLanIp(a));
}

function scoreLanIp(ip) {
  if (ip.startsWith('192.168.')) return 3;
  if (ip.startsWith('10.')) return 2;
  if (/^172\.(1[6-9]|2\d|3[01])\./.test(ip)) return 1;
  return 0;
}

function sendJson(res, status, data) {
  const body = JSON.stringify(data);
  const req = res.req;
  const hash = crypto.createHash('sha1').update(body).digest('hex');
  const etag = `"${hash}"`;
  if (req?.method === 'GET' && req?.headers?.['if-none-match'] === etag && status === 200) {
    res.writeHead(304, { ETag: etag, Vary: 'Accept-Encoding' });
    res.end();
    return;
  }
  const accept = String(req?.headers?.['accept-encoding'] || '');
  const headers = {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    ETag: etag,
    Vary: 'Accept-Encoding',
  };
  if (body.length > 512 && /\bgzip\b/.test(accept)) {
    const gz = zlib.gzipSync(body);
    res.writeHead(status, {
      ...headers,
      'Content-Encoding': 'gzip',
      'Content-Length': String(gz.length),
      Vary: 'Accept-Encoding',
    });
    res.end(gz);
    return;
  }
  res.writeHead(status, headers);
  res.end(body);
}

function sendText(res, status, text) {
  const body = String(text ?? '');
  const req = res.req;
  const accept = String(req?.headers?.['accept-encoding'] || '');
  const headers = {
    'Content-Type': 'text/plain; charset=utf-8',
    'Cache-Control': 'no-store',
  };
  if (body.length > 512 && /\bgzip\b/.test(accept)) {
    const gz = zlib.gzipSync(body);
    res.writeHead(status, {
      ...headers,
      'Content-Encoding': 'gzip',
      'Content-Length': String(gz.length),
      Vary: 'Accept-Encoding',
    });
    res.end(gz);
    return;
  }
  res.writeHead(status, headers);
  res.end(body);
}

/**
 * Percent-decodes a request path without ever throwing (malformed escapes
 * like `/%E0%A4%A` previously crashed into a 500), then normalizes it and
 * strips leading traversal segments. Callers still verify the joined path
 * stays inside its root.
 */
function safeDecodePath(rawPath) {
  let decoded = rawPath;
  try {
    decoded = decodeURIComponent(rawPath);
  } catch {
    // Malformed escape: decode what we can, leave the rest literal.
    decoded = rawPath.replace(/%[0-9A-Fa-f]{2}/g, (m) => {
      try {
        return decodeURIComponent(m);
      } catch {
        return m;
      }
    });
  }
  const normalized = path.normalize(decoded);
  return normalized.replace(/^(\.\.[/\\])+/, '');
}

export async function filterLiveHttpAddonStreams(streams, probeFn = probeHttpStreamReachable) {
  if (!Array.isArray(streams) || streams.length === 0) return [];
  const httpUrls = [];
  const seen = new Set();
  for (const s of streams) {
    if (!s?.url || typeof s.url !== 'string') continue;
    if (!/^https?:\/\//i.test(s.url)) continue;
    if (seen.has(s.url)) continue;
    seen.add(s.url);
    httpUrls.push({
      url: s.url,
      headers: sanitizeForwardHeaders(s?.behaviorHints?.proxyHeaders?.request || {}),
    });
    if (httpUrls.length >= 24) break;
  }
  if (httpUrls.length === 0) return streams;
  const reachMap = new Map();
  await Promise.all(
    httpUrls.map(async (item) => {
      const ok = await probeFn(item.url, { headers: item.headers, timeoutMs: 3200 }).catch(() => false);
      reachMap.set(item.url, Boolean(ok));
    })
  );
  return streams.filter((s) => {
    if (!s?.url || !/^https?:\/\//i.test(s.url)) return true;
    if (!reachMap.has(s.url)) return false;
    return reachMap.get(s.url) === true;
  });
}

async function readJsonBody(req, maxBytes = MAX_TRANSFER_BYTES) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    let aborted = false;

    req.on('data', (chunk) => {
      if (aborted) return;
      total += chunk.length;
      if (total > maxBytes) {
        aborted = true;
        reject(Object.assign(new Error('Payload too large'), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (aborted) return;
      const raw = Buffer.concat(chunks).toString('utf8').trim();
      if (!raw) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(raw));
      } catch {
        reject(Object.assign(new Error('Invalid JSON body'), { statusCode: 400 }));
      }
    });
    req.on('error', (err) => {
      if (!aborted) reject(err);
    });
  });
}

/**
 * Splits a Stremio addon URL (e.g. `https://torrentio.strem.fun/sort=quality/manifest.json?foo=bar`)
 * into clean base + query suffix so `/catalog/...` and `/stream/...` preserve configuration params.
 */
export function buildAddonEndpoint(rawBaseOrManifestUrl, endpointPath) {
  const cleanUrl = validateHttpUrl(rawBaseOrManifestUrl, { allowPrivate: true });
  if (!cleanUrl) return null;
  const parsed = new URL(cleanUrl);
  const pathNoManifest = parsed.pathname.replace(/\/manifest\.json$/i, '').replace(/\/+$/, '');
  const cleanPath = endpointPath.startsWith('/') ? endpointPath : `/${endpointPath}`;
  parsed.pathname = `${pathNoManifest}${cleanPath}`;
  return parsed.toString();
}

export function rewriteM3u8Playlist(playlistText, baseUrl, forwardHeaders) {
  const encodedHeaders =
    forwardHeaders && Object.keys(forwardHeaders).length > 0
      ? `&headers=${encodeURIComponent(JSON.stringify(forwardHeaders))}`
      : '';

  const proxyUri = (rawUri) => {
    try {
      const resolved = new URL(rawUri, baseUrl).toString();
      return `/api/stream?url=${encodeURIComponent(resolved)}${encodedHeaders}`;
    } catch {
      return rawUri;
    }
  };

  return playlistText
    .split(/\r?\n/)
    .map((line) => {
      const trimmed = line.trim();
      if (!trimmed) return line;
      if (trimmed.startsWith('#')) {
        return line.replace(/URI="([^"]+)"/gi, (_, uri) => `URI="${proxyUri(uri)}"`);
      }
      return proxyUri(trimmed);
    })
    .join('\n');
}

async function fetchJsonWithTimeout(url, timeoutMs = 6_500, { cache = true } = {}) {
  if (cache) {
    const cached = jsonCache.get(url);
    if (cached && cached.expiresAt > Date.now()) {
      return cached.data;
    }
    if (inFlightJson.has(url)) {
      return inFlightJson.get(url);
    }
  }

  const task = (async () => {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), timeoutMs);
    try {
      const res = await fetch(url, {
        signal: ctrl.signal,
        headers: {
          Accept: 'application/json',
          'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36',
        },
      });
      if (!res.ok) {
        throw new Error(`HTTP ${res.status}`);
      }
      const data = await res.json();
      if (cache) {
        if (jsonCache.size >= MAX_JSON_CACHE) {
          const oldestKey = jsonCache.keys().next().value;
          if (oldestKey) jsonCache.delete(oldestKey);
        }
        jsonCache.set(url, { data, expiresAt: Date.now() + JSON_CACHE_TTL_MS });
      }
      return data;
    } finally {
      clearTimeout(timer);
    }
  })();

  const trackInFlight = cache && inFlightJson.size < MAX_JSON_CACHE;
  if (trackInFlight) {
    inFlightJson.set(url, task);
  }
  try {
    return await task;
  } finally {
    if (trackInFlight) inFlightJson.delete(url);
  }
}

export function isLegacyTvUserAgent(ua) {
  if (!ua || typeof ua !== 'string') return false;
  const s = ua.toLowerCase();
  // Clearly legacy Smart TV / console engines that lack ES modules or modern CSS
  if (/(netcast|maple|opera tv|operatv|hbbtv|viera|smart-tv|smarttv|aquos|bravia|philipstv|hisense|vidaa|playstation 3|playstation 4|nintendo wii|xbox 360|webos\/[1-4]\.|tizen\s*[1-5]\.)/.test(s)) {
    // Allow newer Chromium >= 90 on TVs to stay on modern UI unless explicitly old
    const modernChrome = s.match(/(?:chrome|chromium)\/(\d+)/);
    if (modernChrome && Number(modernChrome[1]) >= 90 && !/(netcast|maple|opera tv|operatv|hbbtv|viera)/.test(s)) {
      return false;
    }
    return true;
  }
  // Old Chromium-based WebOS/Tizen/Android TV/generic browsers (< Chrome 87 lacks Vite module target support)
  const chromeMatch = s.match(/(?:chrome|chromium)\/(\d+)/);
  if (chromeMatch) {
    const major = Number(chromeMatch[1]);
    if (major > 0 && major < 87) return true;
  }
  return false;
}

export function createFluxServer({
  distDir = path.resolve(import.meta.dirname, '../client/dist'),
  tvDir = path.resolve(import.meta.dirname, './tv'),
  transferStore = new TransferStore(),
  hlsManager = new FfmpegHlsManager(),
  imageCache = new ImageCache({ validateUrl: (raw) => validateHttpUrlForFetch(raw) }),
  publicPort = 3200,
} = {}) {
  const rateLimitBuckets = new Map();
  function checkRateLimit(ip, isApi) {
    const limit = isApi ? RATE_LIMIT_API : RATE_LIMIT_STATIC;
    const key = `${ip || 'unknown'}:${isApi ? 'api' : 'static'}`;
    const now = Date.now();
    let bucket = rateLimitBuckets.get(key);
    if (!bucket || bucket.resetAt <= now) {
      bucket = { count: 0, resetAt: now + RATE_LIMIT_WINDOW_MS };
      rateLimitBuckets.set(key, bucket);
    }
    if (bucket.count >= limit) {
      return { allowed: false, retryAfter: Math.max(1, Math.ceil((bucket.resetAt - now) / 1000)) };
    }
    bucket.count += 1;
    if (rateLimitBuckets.size > 10_000) {
      for (const [k, b] of rateLimitBuckets.entries()) {
        if (b.resetAt <= now) rateLimitBuckets.delete(k);
        if (rateLimitBuckets.size <= 5_000) break;
      }
    }
    return { allowed: true, remaining: Math.max(0, limit - bucket.count), resetAt: bucket.resetAt };
  }

  const server = http.createServer(async (req, res) => {
    const requestId = crypto.randomUUID();
    res.setHeader('X-Request-Id', requestId);
    // Security headers (safe defaults; no HSTS to avoid forcing HTTPS on LAN).
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('X-Frame-Options', 'SAMEORIGIN');
    res.setHeader('Referrer-Policy', 'strict-origin-when-cross-origin');
    res.setHeader('Permissions-Policy', 'camera=(), microphone=(), geolocation=()');
    // CORS restricted to same-host origins (dev Vite on another port is fine).
    // A wildcard let ANY website the user visited pivot through this server
    // into the LAN via /api/stream (which allows private IP targets).
    const origin = req.headers.origin;
    if (typeof origin === 'string' && corsOriginAllowed(origin, req.headers.host)) {
      res.setHeader('Access-Control-Allow-Origin', origin);
      res.setHeader('Vary', 'Origin');
      res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
      res.setHeader('Access-Control-Allow-Headers', 'Content-Type, Range');
    }
    if (req.method === 'OPTIONS') {
      res.writeHead(204);
      res.end();
      return;
    }

    const reqUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const pathname = reqUrl.pathname;

    // Rate limiting (per client IP, separate buckets for API vs static).
    const clientIp = String(req.socket?.remoteAddress || req.headers['x-forwarded-for'] || 'unknown').split(',')[0].trim();
    const isApiPath = pathname.startsWith('/api/') &&
      !pathname.startsWith('/api/img') &&
      !pathname.startsWith('/api/stream') &&
      !pathname.startsWith('/api/hls');
    const rl = checkRateLimit(clientIp, isApiPath);
    res.setHeader('X-RateLimit-Limit', String(isApiPath ? RATE_LIMIT_API : RATE_LIMIT_STATIC));
    res.setHeader('X-RateLimit-Remaining', String(rl.remaining ?? 0));
    res.setHeader('X-RateLimit-Reset', String(Math.floor((rl.resetAt || Date.now()) / 1000)));
    if (!rl.allowed) {
      res.setHeader('Retry-After', String(rl.retryAfter));
      return sendJson(res, 429, { error: 'Too many requests', retryAfter: rl.retryAfter, requestId });
    }

    try {
      // ---------- Server info ----------
      if (pathname === '/api/server-info' && req.method === 'GET') {
        const addr = server.address();
        const activePort = typeof addr === 'object' && addr ? addr.port : publicPort;
        const lanIps = getLanIpv4Addresses();
        return sendJson(res, 200, {
          port: activePort,
          lanIps,
          urls: lanIps.map((ip) => `http://${ip}:${activePort}`),
          tvUrls: lanIps.map((ip) => `http://${ip}:${activePort}/tv`),
          ffmpegAvailable: hlsManager.isAvailable(),
        });
      }

      // ---------- Health / version ----------
      if ((pathname === '/api/health' || pathname === '/api/healthz' || pathname === '/api/ready' || pathname === '/api/ping') && req.method === 'GET') {
        return sendJson(res, 200, {
          status: 'ok',
          ok: true,
          healthy: true,
          ready: true,
          uptime: process.uptime(),
          version: APP_VERSION,
          name: 'flux-web',
          timestamp: new Date().toISOString(),
          ffmpegAvailable: hlsManager.isAvailable(),
          requestId,
        });
      }
      if (pathname === '/api/version' && req.method === 'GET') {
        return sendJson(res, 200, {
          name: 'flux-web',
          version: APP_VERSION,
          node: process.version,
          platform: process.platform,
          arch: process.arch,
          timestamp: new Date().toISOString(),
          requestId,
        });
      }

      // ---------- Provider health ----------
      if (pathname === '/api/providers/health' && req.method === 'GET') {
        const providers = Array.from(providerHealth.entries()).map(([name, h]) => ({
          name,
          ...h,
          avgMs: h.calls ? Math.round(h.totalMs / h.calls) : 0,
        }));
        return sendJson(res, 200, { providers, count: providers.length, timestamp: new Date().toISOString() });
      }

      // ---------- 1-way, 1-time QR transfer ----------
      if (pathname === '/api/qr.png' && (req.method === 'GET' || req.method === 'HEAD')) {
        const data = (reqUrl.searchParams.get('data') || '').trim();
        if (!data || data.length > 1024) {
          return sendText(res, 400, 'Invalid QR data');
        }
        const png = await QRCode.toBuffer(data, {
          type: 'png',
          width: 280,
          margin: 2,
          color: { dark: '#08080c', light: '#ffffff' },
        });
        res.writeHead(200, {
          'Content-Type': 'image/png',
          'Content-Length': String(png.length),
          'Cache-Control': 'no-store',
        });
        if (req.method === 'HEAD') { res.end(); return; }
        res.end(png);
        return;
      }

      if (pathname === '/api/transfer/init' && req.method === 'POST') {
        const session = transferStore.createSession();
        return sendJson(res, 201, session);
      }

      const transferMatch = pathname.match(/^\/api\/transfer\/([a-f0-9]{16,64})$/);
      if (transferMatch) {
        const id = transferMatch[1];
        if (req.method === 'POST') {
          const payload = await readJsonBody(req, MAX_TRANSFER_BYTES);
          const result = transferStore.submit(id, payload);
          if (!result.ok) {
            return sendJson(res, result.status, { ok: false, error: result.error });
          }
          return sendJson(res, 200, { ok: true });
        }
        if (req.method === 'GET') {
          const poll = transferStore.poll(id);
          return sendJson(res, poll.httpStatus, poll);
        }
      }

      // ---------- Addon manifest / catalog / meta / streams ----------
      if (pathname === '/api/addon/manifest' && req.method === 'GET') {
        const rawUrl = reqUrl.searchParams.get('url') || '';
        const manifestUrl = buildAddonEndpoint(rawUrl, '/manifest.json');
        if (!manifestUrl || !validateHttpUrl(manifestUrl, { allowPrivate: true })) {
          return sendJson(res, 400, { error: 'Invalid addon URL' });
        }
        const manifest = await fetchJsonWithTimeout(manifestUrl, 12_000);
        return sendJson(res, 200, { manifestUrl, manifest });
      }

      if (pathname === '/api/addon/catalog' && req.method === 'GET') {
        const baseUrl = reqUrl.searchParams.get('baseUrl') || '';
        const type = reqUrl.searchParams.get('type') || 'movie';
        const id = reqUrl.searchParams.get('id') || 'top';
        const search = (reqUrl.searchParams.get('search') || '').trim();
        const skip = Number(reqUrl.searchParams.get('skip') || '0');

        const safeType = encodeURIComponent(type);
        const safeId = encodeURIComponent(id);
        let extra = '';
        if (search) {
          extra = `/search=${encodeURIComponent(search)}`;
        } else if (Number.isFinite(skip) && skip > 0) {
          extra = `/skip=${Math.floor(skip)}`;
        }
        const target = buildAddonEndpoint(baseUrl, `/catalog/${safeType}/${safeId}${extra}.json`);
        if (!target) return sendJson(res, 400, { error: 'Invalid catalog baseUrl' });
        const data = await fetchJsonWithTimeout(target, 6_500);
        return sendJson(res, 200, data);
      }

      if (pathname === '/api/addon/meta' && req.method === 'GET') {
        const baseUrl = reqUrl.searchParams.get('baseUrl') || CINEMETA_META;
        const type = reqUrl.searchParams.get('type') || 'movie';
        const id = reqUrl.searchParams.get('id') || '';
        if (!id) return sendJson(res, 400, { error: 'Missing id' });
        const target = buildAddonEndpoint(
          baseUrl,
          `/meta/${encodeURIComponent(type)}/${encodeURIComponent(id)}.json`
        );
        if (!target) return sendJson(res, 400, { error: 'Invalid meta baseUrl' });
        const data = await fetchJsonWithTimeout(target, 12_000);
        return sendJson(res, 200, data);
      }

      if (pathname === '/api/addon/streams' && req.method === 'POST') {
        const body = await readJsonBody(req, 512 * 1024);
        const addons = Array.isArray(body.addons) ? body.addons.slice(0, 30) : [];
        const type = String(body.type || 'movie');
        const id = String(body.id || '');
        if (!id) return sendJson(res, 400, { error: 'Missing id' });

        const results = await Promise.all(
          addons.map(async (addon) => {
            const baseUrl = addon?.baseUrl || addon?.manifestUrl;
            const target = buildAddonEndpoint(
              baseUrl,
              `/stream/${encodeURIComponent(type)}/${encodeURIComponent(id)}.json`
            );
            if (!target) {
              return { addonName: addon?.name || 'Addon', streams: [], error: 'Invalid URL' };
            }
            try {
              const data = await fetchJsonWithTimeout(target, 14_000);
              const list = Array.isArray(data?.streams) ? data.streams.slice(0, 500) : [];
              const verifiedList = await filterLiveHttpAddonStreams(list);
              return {
                addonId: addon?.id || baseUrl,
                addonName: addon?.name || 'Addon',
                streams: verifiedList,
                error: null,
              };
            } catch (err) {
              return {
                addonId: addon?.id || baseUrl,
                addonName: addon?.name || 'Addon',
                streams: [],
                error: err.message || 'Fetch failed',
              };
            }
          })
        );
        return sendJson(res, 200, { results });
      }

      if (pathname === '/api/addon/subtitles' && req.method === 'POST') {
        const body = await readJsonBody(req, 256 * 1024);
        const addons = Array.isArray(body.addons) ? body.addons.slice(0, 20) : [];
        const type = String(body.type || 'movie');
        const id = String(body.id || '');
        if (!id) return sendJson(res, 400, { error: 'Missing id' });

        const results = await Promise.all(
          addons.map(async (addon) => {
            const baseUrl = addon?.baseUrl || addon?.manifestUrl;
            const target = buildAddonEndpoint(
              baseUrl,
              `/subtitles/${encodeURIComponent(type)}/${encodeURIComponent(id)}.json`
            );
            if (!target) return [];
            try {
              const data = await fetchJsonWithTimeout(target, 10_000);
              return Array.isArray(data?.subtitles)
                ? data.subtitles.slice(0, 200).map((s) => ({ ...s, addonName: addon?.name }))
                : [];
            } catch {
              return [];
            }
          })
        );
        return sendJson(res, 200, { subtitles: results.flat() });
      }

      // ---------- Cast enrichment & Person detail ----------
      if (pathname === '/api/cast/enrich' && req.method === 'POST') {
        const body = await readJsonBody(req, 128 * 1024);
        const cast = await enrichCastMembers({
          cast: body.cast,
          imdbId: body.imdbId,
          moviedbId: body.moviedbId,
          mediaType: body.mediaType,
          tmdbKey: body.tmdbKey,
        });
        return sendJson(res, 200, { cast });
      }

      if (pathname === '/api/direct/streams' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        const streams = await fetchDirectSources(body || {});
        return sendJson(res, 200, { streams });
      }

      // External catalog resolvers (MovieBox / AniFam): native URLs, no WebView.
      if (pathname === '/api/providers/resolve' && req.method === 'POST') {
        const body = await readJsonBody(req, 16 * 1024);
        const provider = String(body?.provider || '');
        const cacheKey = `${provider}:${JSON.stringify(body || {})}`;
        const cached = providerResolveCache.get(cacheKey);
        if (cached && cached.expiresAt > Date.now()) {
          res.setHeader('X-Flux-Cache', 'HIT');
          return sendJson(res, 200, cached.data);
        }
        if (providerResolveInFlight.has(cacheKey)) {
          const data = await providerResolveInFlight.get(cacheKey);
          res.setHeader('X-Flux-Cache', 'COALESCED');
          return sendJson(res, 200, data);
        }
        const task = (async () => {
          const start = Date.now();
          try {
            const streams = await resolveProvider(provider, body || {});
            const data = { streams: Array.isArray(streams) ? streams : [] };
            recordProviderHealth(provider, true, Date.now() - start);
            if (providerResolveCache.size >= MAX_PROVIDER_CACHE) {
              const oldestKey = providerResolveCache.keys().next().value;
              if (oldestKey) providerResolveCache.delete(oldestKey);
            }
            providerResolveCache.set(cacheKey, { data, expiresAt: Date.now() + PROVIDER_CACHE_TTL_MS });
            return data;
          } catch (err) {
            recordProviderHealth(provider, false, Date.now() - start, err?.message);
            throw err;
          }
        })();
        providerResolveInFlight.set(cacheKey, task);
        try {
          const data = await task;
          res.setHeader('X-Flux-Cache', 'MISS');
          return sendJson(res, 200, data);
        } finally {
          providerResolveInFlight.delete(cacheKey);
        }
      }

      // Shared embed-server catalog (same as the Android app's FluxServerCatalog).
      if (pathname === '/api/servers' && req.method === 'GET') {
        return sendJson(res, 200, { servers: listServers() });
      }
      // Admin announcement pushed to clients (same file the Android app and
      // FluxStream poll from raw GitHub). Read fresh on each request so an
      // edited announcement.json takes effect without a server restart.
      if (pathname === '/api/announcement' && req.method === 'GET') {
        try {
          const sharedAnnouncement = path.resolve(import.meta.dirname, '../shared/announcement.json');
          const raw = fs.readFileSync(sharedAnnouncement, 'utf8');
          const parsed = JSON.parse(raw);
          res.setHeader('Cache-Control', 'no-cache');
          return sendJson(res, 200, parsed || {});
        } catch {
          return sendJson(res, 200, {});
        }
      }
      if (pathname === '/api/servers/embed' && req.method === 'POST') {
        const body = await readJsonBody(req, 16 * 1024);
        const server = getServer(body?.serverId);
        if (!server) return sendJson(res, 404, { error: 'Unknown server' });
        return sendJson(res, 200, { url: buildEmbedUrl(server, body || {}) });
      }

      // Direct-API resolvers: return a native HLS/MP4 URL, no embed WebView.
      if (pathname === '/api/streamflix/list' && req.method === 'POST') {
        const body = await readJsonBody(req, 16 * 1024);
        const sources = await listStreamflixSources(body || {});
        return sendJson(res, 200, { sources });
      }
      if (pathname === '/api/streamflix/resolve' && req.method === 'POST') {
        const body = await readJsonBody(req, 16 * 1024);
        const stream = await resolveStreamflix(body || {}, String(body?.sourceId || ''));
        if (!stream) return sendJson(res, 404, { error: 'No playable stream' });
        return sendJson(res, 200, { stream });
      }

      if (pathname === '/api/introskip' && req.method === 'GET') {
        const imdbId = (reqUrl.searchParams.get('imdbId') || '').trim();
        const season = reqUrl.searchParams.get('season');
        const episode = reqUrl.searchParams.get('episode');
        if (!imdbId) return sendJson(res, 200, {});
        const params = new URLSearchParams({ imdb_id: imdbId });
        if (season && episode && Number(season) > 0 && Number(episode) > 0) {
          params.set('season', String(Number(season)));
          params.set('episode', String(Number(episode)));
        }
        try {
          const data = await fetchJsonWithTimeout(
            `https://api.introdb.app/segments?${params.toString()}`,
            4_500
          );
          return sendJson(res, 200, data || {});
        } catch {
          return sendJson(res, 200, {});
        }
      }

      if (pathname === '/api/person' && req.method === 'GET') {
        const name = reqUrl.searchParams.get('name') || '';
        const tmdbKey = reqUrl.searchParams.get('tmdbKey') || '';
        if (!name.trim()) return sendJson(res, 400, { error: 'Missing person name' });
        const person = await fetchPersonDetail({ name, tmdbKey });
        return sendJson(res, 200, person);
      }

      // ---------- Debrid / TorrServe torrent resolution & cloud ----------
      if (pathname === '/api/debrid/resolve' && req.method === 'POST') {
        const body = await readJsonBody(req, 128 * 1024);
        const resolved = await resolveTorrentStream(body);
        return sendJson(res, 200, resolved);
      }

      if (pathname === '/api/debrid/cloud' && req.method === 'POST') {
        const body = await readJsonBody(req, 64 * 1024);
        const items = await fetchDebridCloudFiles(body.debrid || {});
        return sendJson(res, 200, { items });
      }

      if (pathname === '/api/debrid/unrestrict' && req.method === 'POST') {
        const body = await readJsonBody(req, 64 * 1024);
        const resolved = await unrestrictDebridCloudItem(body);
        return sendJson(res, 200, resolved);
      }

      // ---------- Trakt / Simkl / AniList / MDBList ----------
      if (pathname === '/api/trakt/device/code' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await traktDeviceCode(body.clientId));
      }
      if (pathname === '/api/trakt/device/token' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await traktDevicePoll(body));
      }
      if (pathname === '/api/trakt/refresh' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await traktRefresh(body));
      }
      if (pathname === '/api/trakt/sync' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await traktFetchSync(body));
      }
      if (pathname === '/api/trakt/watchlist' && req.method === 'POST') {
        const body = await readJsonBody(req, 64 * 1024);
        return sendJson(res, 200, await traktModifyWatchlist(body));
      }
      if (pathname === '/api/trakt/scrobble' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await traktScrobble(body));
      }

      if (pathname === '/api/simkl/pin' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await simklRequestPin(body.clientId));
      }
      if (pathname === '/api/simkl/pin/poll' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await simklPollPin(body));
      }
      if (pathname === '/api/simkl/sync' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await simklFetchSync(body));
      }
      if (pathname === '/api/simkl/scrobble' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await simklScrobble(body));
      }

      if (pathname === '/api/anilist/sync' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        return sendJson(res, 200, await anilistFetchSync(body.accessToken));
      }

      if (pathname === '/api/mdblist/list' && req.method === 'POST') {
        const body = await readJsonBody(req, 32 * 1024);
        const items = await fetchMdblistList(body);
        return sendJson(res, 200, { items });
      }

      // ---------- Image proxy with disk & memory cache ----------
      if (pathname === '/api/img' && req.method === 'GET') {
        const target = await validateHttpUrlForFetch(reqUrl.searchParams.get('url') || '');
        if (!target) return sendText(res, 400, 'Invalid image URL');
        const img = await imageCache.getOrFetch(target);
        if (!img) return sendText(res, 404, 'Image upstream failed');
        res.writeHead(200, {
          'Content-Type': img.contentType,
          'Content-Length': String(img.buf.length),
          'Cache-Control': 'public, max-age=604800, immutable',
          'X-Flux-Img-Cache': img.hit,
        });
        res.end(img.buf);
        return;
      }

      // ---------- Direct media / HLS / Subtitle proxy ----------
      if (pathname === '/api/stream' && (req.method === 'GET' || req.method === 'HEAD')) {
        const target = await validateHttpUrlForFetch(reqUrl.searchParams.get('url') || '', { allowPrivate: true });
        if (!target) return sendText(res, 400, 'Invalid stream URL');
        const initialHost = new URL(target).hostname;
        const initialLocalName = initialHost === 'localhost' || initialHost.endsWith('.local') ||
          initialHost.endsWith('.localhost') || !initialHost.includes('.');

        let customHeaders = {};
        const rawHeaders = reqUrl.searchParams.get('headers');
        if (rawHeaders) {
          try {
            customHeaders = sanitizeForwardHeaders(JSON.parse(rawHeaders));
          } catch {
            return sendText(res, 400, 'Invalid headers JSON');
          }
        }

        const upstreamHeaders = {
          'User-Agent': 'FluxWeb/1.0',
          ...customHeaders,
        };
        if (req.headers.range) {
          upstreamHeaders.Range = req.headers.range;
        }

        // Manual redirect handling: `redirect: 'follow'` would let a public
        // URL bounce to a private/link-local one after the initial check
        // above has passed. Each hop is re-validated.
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 30_000);
        let upstream = null;
        let currentUrl = target;
        const cleanup = () => clearTimeout(timer);
        try {
          for (let hop = 0; hop < 6; hop++) {
            upstream = await fetch(currentUrl, {
              method: req.method,
              headers: upstreamHeaders,
              redirect: 'manual',
              signal: controller.signal,
            });
            if (![301, 302, 303, 307, 308].includes(upstream.status)) break;
            const loc = upstream.headers.get('location');
            try {
              await upstream.body?.cancel();
            } catch {
              // ignore
            }
            const next = loc ? new URL(loc, currentUrl).toString() : null;
            // Only a private/local initial target may redirect within private
            // space; a public URL may never bounce to LAN/loopback/metadata.
            const nextAllowPrivate = initialLocalName || isPrivateOrReservedIp(initialHost);
            const safeNext = next
              ? await validateHttpUrlForFetch(next, { allowPrivate: nextAllowPrivate })
              : null;
            if (!safeNext) {
              cleanup();
              return sendText(res, 502, 'Upstream redirect rejected');
            }
            currentUrl = safeNext;
            upstream = null;
          }
          if (!upstream) {
            cleanup();
            return sendText(res, 502, 'Too many upstream redirects');
          }

          const ctype = (upstream.headers.get('content-type') || '').toLowerCase();
          const isM3u8 =
            ctype.includes('mpegurl') ||
            new URL(upstream.url || target).pathname.toLowerCase().endsWith('.m3u8');

          if (isM3u8 && req.method === 'GET' && upstream.ok) {
            const text = await upstream.text();
            const rewritten = rewriteM3u8Playlist(text, upstream.url || target, customHeaders);
            cleanup();
            res.writeHead(200, {
              'Content-Type': 'application/vnd.apple.mpegurl; charset=utf-8',
              'Cache-Control': 'no-store',
            });
            res.end(rewritten);
            return;
          }

          const passHeaders = {};
          for (const h of ['content-type', 'content-length', 'content-range', 'accept-ranges']) {
            const v = upstream.headers.get(h);
            if (v) passHeaders[h] = v;
          }
          if (!passHeaders['accept-ranges']) {
            passHeaders['accept-ranges'] = 'bytes';
          }
          res.writeHead(upstream.status, passHeaders);
          if (req.method === 'HEAD' || !upstream.body) {
            cleanup();
            res.end();
            return;
          }
          const stream = Readable.fromWeb(upstream.body);
          let aborted = false;
          const destroyAll = () => {
            if (aborted) return;
            aborted = true;
            try { stream.destroy(); } catch { /* ignore */ }
            try { controller.abort(); } catch { /* ignore */ }
          };
          res.on('close', destroyAll);
          stream.on('error', () => {
            try { res.destroy(); } catch { /* ignore */ }
          });
          stream.pipe(res);
          stream.on('end', cleanup);
          stream.on('error', cleanup);
          return;
        } catch (err) {
          cleanup();
          if (res.headersSent) {
            try { res.end(); } catch { /* ignore */ }
            return;
          }
          return sendText(res, 502, err?.name === 'AbortError' ? 'Upstream timeout' : (err?.message || 'Upstream fetch failed'));
        }
      }

      // ---------- ffmpeg HLS fallback ----------
      if (pathname === '/api/hls/start' && req.method === 'POST') {
        const body = await readJsonBody(req, 128 * 1024);
        const session = await hlsManager.startSession({
          url: body.url,
          headers: body.headers,
          startSec: Number(body.startSec || 0),
          mode: body.mode === 'transcode' ? 'transcode' : 'remux',
        });
        return sendJson(res, 200, session);
      }

      const hlsStopMatch = pathname.match(/^\/api\/hls\/([a-f0-9]{24})\/stop$/);
      if (hlsStopMatch && req.method === 'POST') {
        const stopped = hlsManager.stopSession(hlsStopMatch[1]);
        return sendJson(res, 200, { stopped });
      }

      const hlsFileMatch = pathname.match(/^\/api\/hls\/([a-f0-9]{24})\/([^/]+)$/);
      if (hlsFileMatch && req.method === 'GET') {
        const file = hlsManager.getFile(hlsFileMatch[1], hlsFileMatch[2]);
        if (!file) return sendText(res, 404, 'HLS segment not found');
        res.writeHead(200, {
          'Content-Type': file.contentType,
          'Cache-Control': 'no-store',
        });
        fs.createReadStream(file.path).pipe(res);
        return;
      }

      if (pathname.startsWith('/api/')) {
        return sendJson(res, 404, { error: 'Not found' });
      }

      // ---------- Dedicated ES5 TV / Legacy Mode ----------
      if (
        (pathname === '/tv' ||
          pathname === '/tv/' ||
          pathname === '/legacy' ||
          pathname === '/legacy/' ||
          pathname === '/lite' ||
          pathname === '/lite/') &&
        (req.method === 'GET' || req.method === 'HEAD')
      ) {
        const tvIndex = path.join(tvDir, 'index.html');
        if (!fs.existsSync(tvIndex)) return sendText(res, 404, 'TV mode assets missing');
        res.writeHead(200, {
          'Content-Type': 'text/html; charset=utf-8',
          'Cache-Control': 'no-cache',
          'Set-Cookie': 'fluxweb_ui=tv; Path=/; Max-Age=2592000; SameSite=Lax',
        });
        if (req.method === 'HEAD') { res.end(); return; }
        fs.createReadStream(tvIndex).pipe(res);
        return;
      }

      if (pathname.startsWith('/tv/') && (req.method === 'GET' || req.method === 'HEAD')) {
        const tvRel = safeDecodePath(pathname.slice(4));
        const tvFile = path.join(tvDir, tvRel);
        if (!tvFile.startsWith(tvDir) || !fs.existsSync(tvFile) || fs.statSync(tvFile).isDirectory()) {
          return sendText(res, 404, 'Not found');
        }
        const tvExt = path.extname(tvFile).toLowerCase();
        res.writeHead(200, {
          'Content-Type': MIME_TYPES[tvExt] || 'application/octet-stream',
          'Cache-Control': 'no-cache',
        });
        if (req.method === 'HEAD') { res.end(); return; }
        fs.createReadStream(tvFile).pipe(res);
        return;
      }

      // Root UI preference / automatic legacy-TV redirect
      if (pathname === '/' && (req.method === 'GET' || req.method === 'HEAD')) {
        if (reqUrl.searchParams.get('tv') === '1') {
          res.writeHead(302, {
            Location: '/tv',
            'Set-Cookie': 'fluxweb_ui=; Path=/; Max-Age=0',
          });
          res.end();
          return;
        }
        const forceModern = reqUrl.searchParams.get('modern') === '1';
        const cookies = String(req.headers.cookie || '');
        const prefersModernCookie = /(?:^|;\s*)fluxweb_ui=modern(?:;|$)/.test(cookies);
        if (forceModern) {
          res.setHeader('Set-Cookie', 'fluxweb_ui=modern; Path=/; Max-Age=2592000; SameSite=Lax');
        } else if (!prefersModernCookie && isLegacyTvUserAgent(req.headers['user-agent'] || '')) {
          res.writeHead(302, { Location: '/tv' });
          res.end();
          return;
        }
      }

      // ---------- Static SPA serving ----------
      if (!fs.existsSync(distDir)) {
        return sendText(
          res,
          503,
          'FluxWeb frontend is not built yet. Run "npm run build" or "npm run dev" inside fluxWeb/.'
        );
      }

      const safeRel = safeDecodePath(pathname);
      let filePath = path.join(distDir, safeRel === '/' ? 'index.html' : safeRel);
      const relFromDist = path.relative(distDir, filePath);
      if (relFromDist.startsWith('..') || path.isAbsolute(relFromDist) || !fs.existsSync(filePath) || fs.statSync(filePath).isDirectory()) {
        filePath = path.join(distDir, 'index.html');
      }
      const ext = path.extname(filePath).toLowerCase();
      const stat = fs.statSync(filePath);
      const etag = `"${stat.size.toString(16)}-${Math.floor(stat.mtimeMs).toString(16)}"`;
      if (req.headers['if-none-match'] === etag) {
        res.writeHead(304, { ETag: etag });
        res.end();
        return;
      }
      res.writeHead(200, {
        'Content-Type': MIME_TYPES[ext] || 'application/octet-stream',
        'Cache-Control': ext === '.html' ? 'no-cache' : 'public, max-age=31536000, immutable',
        ETag: etag,
      });
      fs.createReadStream(filePath).pipe(res);
    } catch (err) {
      const status = err?.statusCode || 500;
      if (!res.headersSent) {
        sendJson(res, status, { error: err?.message || 'Internal server error', requestId, code: err?.code || null });
      } else {
        res.end();
      }
    }
  });

  server.on('close', () => {
    hlsManager.stopAll();
  });

  return server;
}
