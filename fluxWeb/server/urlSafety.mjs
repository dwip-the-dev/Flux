import net from 'node:net';

/**
 * Checks whether an IPv4/IPv6 literal is loopback, link-local, or private.
 * Used to prevent SSRF against local/metadata services from untrusted addon URLs.
 */
export function isPrivateOrReservedIp(host) {
  const clean = host.replace(/^\[|\]$/g, '').toLowerCase();
  if (clean === 'localhost' || clean.endsWith('.local')) return true;

  const ipVersion = net.isIP(clean);
  if (ipVersion === 4) {
    const parts = clean.split('.').map(Number);
    const [a, b] = parts;
    if (a === 10 || a === 127 || a === 0) return true;
    if (a === 169 && b === 254) return true;
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 192 && b === 168) return true;
    if (a === 100 && b >= 64 && b <= 127) return true;
    return false;
  }

  if (ipVersion === 6) {
    if (clean === '::1' || clean === '::') return true;
    if (clean.startsWith('fe80:') || clean.startsWith('fc') || clean.startsWith('fd')) return true;
    if (clean.startsWith('::ffff:')) {
      return isPrivateOrReservedIp(clean.slice('::ffff:'.length));
    }
    return false;
  }

  return false;
}

/**
 * Validates and normalizes an external http(s) URL.
 * Set allowPrivate=true only for user-configured local services (e.g. TorrServe).
 */
export function validateHttpUrl(rawUrl, { allowPrivate = false } = {}) {
  if (typeof rawUrl !== 'string') return null;
  const trimmed = rawUrl.trim();
  if (!trimmed || trimmed.length > 4096) return null;

  let parsed;
  try {
    parsed = new URL(trimmed);
  } catch {
    return null;
  }

  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return null;
  }

  if (!parsed.hostname) return null;
  if (!allowPrivate && isPrivateOrReservedIp(parsed.hostname)) {
    return null;
  }

  return parsed.toString();
}

const FORBIDDEN_REQ_HEADERS = new Set([
  'host',
  'connection',
  'content-length',
  'transfer-encoding',
  'upgrade',
  'cookie',
  'authorization',
]);

/**
 * Sanitizes custom stream request headers from addons before forwarding.
 */
export function sanitizeForwardHeaders(rawHeaders) {
  const out = {};
  if (!rawHeaders || typeof rawHeaders !== 'object' || Array.isArray(rawHeaders)) {
    return out;
  }
  let count = 0;
  for (const [key, val] of Object.entries(rawHeaders)) {
    if (count >= 32) break;
    if (typeof key !== 'string' || typeof val !== 'string') continue;
    const k = key.trim();
    const lower = k.toLowerCase();
    if (!k || !/^[A-Za-z0-9-]+$/.test(k)) continue;
    if (FORBIDDEN_REQ_HEADERS.has(lower)) continue;
    if (/[\r\n]/.test(val)) continue;
    out[k] = val.slice(0, 1024);
    count++;
  }
  return out;
}
