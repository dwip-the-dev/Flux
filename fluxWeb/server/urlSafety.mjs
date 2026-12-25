import dns from 'node:dns';
import net from 'node:net';

function ipv6Bytes(host) {
  const clean = String(host || '').replace(/^\[|\]$/g, '').toLowerCase().split('%')[0];
  if (net.isIP(clean) !== 6) return null;
  const expand = (part) => {
    const out = [];
    if (!part) return out;
    for (const tok of part.split(':')) {
      if (!tok) return null;
      if (tok.includes('.')) {
        const v = tok.split('.').map(Number);
        if (v.length !== 4 || v.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return null;
        out.push(((v[0] << 8) | v[1]) >>> 0, ((v[2] << 8) | v[3]) >>> 0);
      } else {
        if (!/^[0-9a-f]{1,4}$/.test(tok)) return null;
        out.push(parseInt(tok, 16));
      }
    }
    return out;
  };
  let groups;
  if (clean.includes('::')) {
    const [head, tail] = clean.split('::');
    const left = expand(head);
    const right = expand(tail);
    if (!left || !right) return null;
    const missing = 8 - left.length - right.length;
    if (missing < 0) return null;
    groups = [...left, ...Array(missing).fill(0), ...right];
  } else {
    groups = expand(clean);
  }
  if (!groups || groups.length !== 8) return null;
  const bytes = new Uint8Array(16);
  for (let i = 0; i < 8; i++) {
    bytes[i * 2] = (groups[i] >> 8) & 0xff;
    bytes[i * 2 + 1] = groups[i] & 0xff;
  }
  return bytes;
}

function ipv4FromIpv6Bytes(b) {
  if (!b || b.length !== 16) return null;
  const allZero = (from, to) => {
    for (let i = from; i < to; i++) if (b[i] !== 0) return false;
    return true;
  };
  const dotted = (start) => `${b[start]}.${b[start + 1]}.${b[start + 2]}.${b[start + 3]}`;
  if (allZero(0, 10) && b[10] === 0xff && b[11] === 0xff) return dotted(12); // ::ffff:0:0/96
  if (allZero(0, 12)) return dotted(12); // ::/96 compat + loopback/unspecified
  if (b[0] === 0x00 && b[1] === 0x64 && b[2] === 0xff && b[3] === 0x9b && allZero(4, 12)) {
    return dotted(12); // NAT64 64:ff9b::/96
  }
  if (b[0] === 0x20 && b[1] === 0x02) return `${b[2]}.${b[3]}.${b[4]}.${b[5]}`; // 6to4 2002::/16
  return null;
}

function isLocalName(host) {
  const h = String(host || '').replace(/^\[|\]$/g, '').toLowerCase();
  return h === 'localhost' || h.endsWith('.localhost') || h.endsWith('.local') || (!h.includes('.') && net.isIP(h) === 0);
}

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
    const b = ipv6Bytes(clean);
    if (!b) return true;
    const embedded = ipv4FromIpv6Bytes(b);
    if (embedded) return isPrivateOrReservedIp(embedded);
    if ((b[0] & 0xfe) === 0xfc) return true; // unique local fc00::/7
    if (b[0] === 0xfe && (b[1] & 0xc0) === 0x80) return true; // link-local fe80::/10
    if (b[0] === 0xff) return true; // multicast ff00::/8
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
    const b = ipv6Bytes(clean);
    if (!b) return true;
    const embedded = ipv4FromIpv6Bytes(b);
    if (embedded) return isMetadataOrLinkLocal(embedded);
    return b[0] === 0xfe && (b[1] & 0xc0) === 0x80;
  }
  return false;
}

/**
 * Async URL validation for server-side fetches: blocks metadata/link-local
 * targets and DNS names that resolve to private addresses (DNS rebinding).
 * With allowPrivate=true, private IP literals and local mDNS/single-label
 * names stay usable while public FQDNs resolving private remain blocked.
 */
export async function validateHttpUrlForFetch(rawUrl, { allowPrivate = false, timeoutMs = 2200 } = {}) {
  const clean = validateHttpUrl(rawUrl, { allowPrivate });
  if (!clean) return null;
  const parsed = new URL(clean);
  const host = parsed.hostname;
  if (isMetadataOrLinkLocal(host)) return null;
  if (isPrivateOrReservedIp(host)) return allowPrivate ? clean : null;
  let records;
  try {
    records = await Promise.race([
      dns.promises.lookup(host, { all: true }),
      new Promise((_, reject) => setTimeout(() => reject(new Error('DNS timeout')), timeoutMs)),
    ]);
  } catch {
    return null;
  }
  if (!Array.isArray(records) || records.length === 0) return null;
  if (records.some((r) => isMetadataOrLinkLocal(r.address))) return null;
  const localName = isLocalName(host);
  if (records.some((r) => isPrivateOrReservedIp(r.address)) && !(allowPrivate && localName)) {
    return null;
  }
  return clean;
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
