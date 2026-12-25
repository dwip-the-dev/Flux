import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const CACHE_DIR = path.join(os.tmpdir(), 'fluxweb-img-cache');
const MAX_MEM_ENTRIES = 180;
const MAX_DISK_FILES = 1500;
const TTL_MS = 7 * 24 * 60 * 60 * 1000; // 7 days
const MAX_IMAGE_BYTES = 8 * 1024 * 1024; // 8 MB

export class ImageCache {
  constructor({ dir = CACHE_DIR, validateUrl = null, maxRedirects = 5 } = {}) {
    this.dir = dir;
    this.validateUrl = validateUrl;
    this.maxRedirects = Math.max(0, Math.min(10, Number(maxRedirects) || 5));
    fs.mkdirSync(this.dir, { recursive: true });
    /** @type {Map<string, { buf: Buffer, contentType: string, expiresAt: number }>} */
    this.mem = new Map();
    /** @type {Map<string, Promise<{ buf: Buffer, contentType: string } | null>>} */
    this.inFlight = new Map();
  }

  _key(url) {
    return crypto.createHash('sha256').update(url).digest('hex');
  }

  _paths(key) {
    return {
      bin: path.join(this.dir, `${key}.bin`),
      meta: path.join(this.dir, `${key}.json`),
    };
  }

  _setMem(key, entry) {
    if (this.mem.size >= MAX_MEM_ENTRIES) {
      const oldest = this.mem.keys().next().value;
      if (oldest) this.mem.delete(oldest);
    }
    this.mem.set(key, entry);
  }

  _readDisk(key) {
    try {
      const { bin, meta } = this._paths(key);
      if (!fs.existsSync(bin) || !fs.existsSync(meta)) return null;
      const m = JSON.parse(fs.readFileSync(meta, 'utf8'));
      if (!m?.expiresAt || m.expiresAt <= Date.now()) {
        fs.rmSync(bin, { force: true });
        fs.rmSync(meta, { force: true });
        return null;
      }
      const buf = fs.readFileSync(bin);
      const entry = { buf, contentType: m.contentType || 'image/jpeg', expiresAt: m.expiresAt };
      this._setMem(key, entry);
      return entry;
    } catch {
      return null;
    }
  }

  _writeDisk(key, buf, contentType, expiresAt) {
    try {
      const files = fs.readdirSync(this.dir);
      if (files.length > MAX_DISK_FILES * 2) {
        // Evict oldest ~200 entries
        const sorted = files
          .filter((f) => f.endsWith('.json'))
          .slice(0, 200);
        for (const f of sorted) {
          const base = f.replace(/\.json$/, '');
          fs.rmSync(path.join(this.dir, `${base}.bin`), { force: true });
          fs.rmSync(path.join(this.dir, f), { force: true });
        }
      }
      const { bin, meta } = this._paths(key);
      fs.writeFileSync(bin, buf);
      fs.writeFileSync(meta, JSON.stringify({ contentType, expiresAt }));
    } catch {
      // ignore disk errors
    }
  }

  /**
   * Optimizes Wikimedia Special:FilePath URLs to fetch a fast thumbnail instead of a 12MB raw photo.
   */
  normalizeUpstreamUrl(rawUrl) {
    try {
      const u = new URL(rawUrl);
      if (
        u.hostname === 'commons.wikimedia.org' &&
        u.pathname.startsWith('/wiki/Special:FilePath/') &&
        !u.searchParams.has('width')
      ) {
        u.searchParams.set('width', '360');
        return u.toString();
      }
    } catch {
      // ignore
    }
    return rawUrl;
  }

  async getOrFetch(rawUrl) {
    const fetchUrl = this.normalizeUpstreamUrl(rawUrl);
    const key = this._key(fetchUrl);

    const memHit = this.mem.get(key);
    if (memHit && memHit.expiresAt > Date.now()) {
      return { buf: memHit.buf, contentType: memHit.contentType, hit: 'mem' };
    }

    const diskHit = this._readDisk(key);
    if (diskHit) {
      return { buf: diskHit.buf, contentType: diskHit.contentType, hit: 'disk' };
    }

    if (this.inFlight.has(key)) {
      return this.inFlight.get(key);
    }

    const task = (async () => {
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), 7_500);
      try {
        let currentUrl = fetchUrl;
        let res = null;
        for (let hop = 0; hop <= this.maxRedirects; hop++) {
          const safeUrl = this.validateUrl ? await this.validateUrl(currentUrl) : currentUrl;
          if (!safeUrl) return null;
          currentUrl = safeUrl;
          res = await fetch(currentUrl, {
            signal: ctrl.signal,
            redirect: 'manual',
            headers: {
              Accept: 'image/avif,image/webp,image/png,image/jpeg,*/*;q=0.8',
              'User-Agent':
                'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36',
            },
          });
          if (![301, 302, 303, 307, 308].includes(res.status)) break;
          const loc = res.headers.get('location');
          try {
            await res.body?.cancel();
          } catch {
            // ignore
          }
          if (!loc || hop === this.maxRedirects) return null;
          currentUrl = new URL(loc, currentUrl).toString();
          res = null;
        }
        if (!res) return null;
        const ctype = (res.headers.get('content-type') || '').split(';')[0].trim().toLowerCase();
        if (!res.ok || !ctype.startsWith('image/')) {
          return null;
        }
        const ab = await res.arrayBuffer();
        if (ab.byteLength === 0 || ab.byteLength > MAX_IMAGE_BYTES) {
          return null;
        }
        const buf = Buffer.from(ab);
        const expiresAt = Date.now() + TTL_MS;
        this._setMem(key, { buf, contentType: ctype, expiresAt });
        this._writeDisk(key, buf, ctype, expiresAt);
        return { buf, contentType: ctype, hit: 'miss' };
      } catch {
        return null;
      } finally {
        clearTimeout(timer);
      }
    })();

    this.inFlight.set(key, task);
    try {
      return await task;
    } finally {
      this.inFlight.delete(key);
    }
  }
}
