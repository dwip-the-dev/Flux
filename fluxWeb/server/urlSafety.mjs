import dns from 'node:dns';
import net from 'node:net';

/**
 * Checks whether an IPv4/IPv6 literal is loopback, link-local, or private.
 * Used to prevent SSRF against local/metadata services from untrusted addon URLs.
 */
export function isPrivateOrReservedIp(host) {
  const clean = String(host || '').replace(/^\[|\]$/g, '').toLowerCase();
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
    if (a === 198 && (b === 18 || b === 19)) return true;
    if (a === 198 && b === 51 && parts[2] === 100) return true;
    if (a === 203 && b === 0 && parts[2] === 113) return true;
    if (a === 192 && b === 0 && (parts[2] === 0 || parts[2] === 2)) return true;
    if (a >= 224) return true;
    return false;
  }

  if (ipVersion === 6) {
    const lower = clean;
    if (lower === '::1' || lower === '::') return true;
    if (lower.startsWith('fe80:') || lower.startsWith('fc') || lower.startsWith('fd')) return true;
    if (lower.startsWith('ff')) return true; // multicast
    // IPv4-mapped ::ffff:a.b.c.d and NAT64 64:ff9b::a.b.c.d / 6to4 2002:aabb:ccdd:::
    const tail = lower.split(':').filter(Boolean);
    const last = tail[tail.length - 1];
    if (/^\d+\.\d+\.\d+\.\d+$/.test(last || '')) return isPrivateOrReservedIp(last);
    if (lower.startsWith('64:ff9b:') || lower.startsWith('2002:')) {
      const hex = tail.slice(-2).join('');
      if (/^[0-9a-f]{1,8}$/.test(hex)) {
        const v = parseInt(hex.padStart(8, '0'), 16);
        return isPrivateOrReservedIp([v >>> 24, (v >>> 16) & 255, (v >>> 8) & 255, v & 255].join('.'));
      }
    }
    return false;
  }

  return false;
}

/**
 * True when [hostname] is private/reserved as a literal OR resolves (via DNS)
 * to any private/reserved address. Blocks the classic `evil.com -> 127.0.0.1`
 * SSRF that a literal-only check misses. Fails closed on DNS timeout.
 */
export async function resolvesToPrivateHost(hostname, timeoutMs = 2200) {
  if (isPrivateOrReservedIp(hostname)) return true;
  let records;
  try {
    records = await Promise.race([
      dns.promises.lookup(hostname, { all: true }),
      new Promise((_, reject) => setTimeout(() => reject(new Error('DNS timeout')), timeoutMs)),
    ]);
  } catch {
    return true;
  }
  if (!Array.isArray(records) || records.length === 0) return true;
  return records.some((r) => isPrivateOrReservedIp(r.address));
}

/**
 * Link-local / cloud-metadata targets: never a legitimate addon, media or
 * image host, even when private LAN addresses are allowed.
 */
export function isMetadataOrLinkLocal(host) {
  const clean = String(host || '').replace(/^\[|\]$/g, '').toLowerCase();
  if (
    clean === 'metadata.google.internal' ||
    clean === 'metadata.google.com' ||
    clean === 'instance-data' ||
    clean === 'localhost' ||
    clean.endsWith('.localhost') ||
    clean.endsWith('.metadata.oraclecloud.com')
  ) {
    return true;
  }
  if (net.isIP(clean) === 4) {
    const [a, b] = clean.split('.').map(Number);
    return (a === 169 && b === 254) || a === 0 || (a === 100 && b >= 64 && b <= 127);
  }
  if (net.isIP(clean) === 6) {
    return clean === '::' || clean === '::1' || clean.startsWith('fe80:');
  }
  return false;
}

/**
 * Validates and normalizes an external http(s) URL.
 * Set allowPrivate=true only for user-configured local services (e.g. TorrServe).
 * Link-local/metadata hosts are rejected regardless of allowPrivate.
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
  if (parsed.username || parsed.password) return null;
  if (isMetadataOrLinkLocal(parsed.hostname)) return null;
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
