import crypto from 'node:crypto';

export const TRANSFER_TTL_MS = 5 * 60 * 1000;
export const MAX_TRANSFER_BYTES = 2 * 1024 * 1024; // 2 MB
export const MAX_TRANSFER_SESSIONS = 2000;

const TRANSFER_ID_RE = /^[a-f0-9]{16,64}$/;

/**
 * In-memory one-shot, one-way transfer relay for phone -> FluxWeb QR setup.
 * Payloads live in RAM only for at most TTL and are deleted immediately on first read.
 */
export class TransferStore {
  constructor({ ttlMs = TRANSFER_TTL_MS, now = () => Date.now(), maxSessions = MAX_TRANSFER_SESSIONS } = {}) {
    this.ttlMs = ttlMs;
    this.now = now;
    this.maxSessions = Math.max(1, Number(maxSessions) || MAX_TRANSFER_SESSIONS);
    /** @type {Map<string, { createdAt: number, expiresAt: number, consumed: boolean, payload: object | null }>} */
    this.sessions = new Map();
  }

  cleanup() {
    const t = this.now();
    for (const [id, entry] of this.sessions.entries()) {
      if (entry.expiresAt <= t || entry.consumed) {
        this.sessions.delete(id);
      }
    }
    // Hard bound: evict oldest sessions if still over limit.
    if (this.sessions.size > this.maxSessions) {
      const entries = [...this.sessions.entries()].sort((a, b) => a[1].createdAt - b[1].createdAt);
      const excess = this.sessions.size - this.maxSessions;
      for (let i = 0; i < excess && i < entries.length; i++) {
        this.sessions.delete(entries[i][0]);
      }
    }
  }

  createSession() {
    this.cleanup();
    if (this.sessions.size >= this.maxSessions) {
      // Evict oldest to make room.
      const oldest = [...this.sessions.entries()].sort((a, b) => a[1].createdAt - b[1].createdAt)[0];
      if (oldest) this.sessions.delete(oldest[0]);
    }
    const id = crypto.randomBytes(16).toString('hex');
    const t = this.now();
    this.sessions.set(id, {
      createdAt: t,
      expiresAt: t + this.ttlMs,
      consumed: false,
      payload: null,
    });
    return { id, expiresAt: t + this.ttlMs };
  }

  isValidId(id) {
    return typeof id === 'string' && TRANSFER_ID_RE.test(id);
  }

  /**
   * Stores a phone-pushed payload once for a pending transfer session.
   */
  submit(id, payload) {
    this.cleanup();
    if (!this.isValidId(id)) {
      return { ok: false, status: 400, error: 'Invalid transfer id' };
    }
    const entry = this.sessions.get(id);
    if (!entry || entry.expiresAt <= this.now()) {
      this.sessions.delete(id);
      return { ok: false, status: 404, error: 'Transfer session expired or not found' };
    }
    if (entry.consumed || entry.payload !== null) {
      return { ok: false, status: 409, error: 'Transfer already used (one-time only)' };
    }
    if (!payload || typeof payload !== 'object' || Array.isArray(payload)) {
      return { ok: false, status: 400, error: 'Invalid JSON payload' };
    }
    entry.payload = payload;
    return { ok: true, status: 200 };
  }

  /**
   * Browser poll: returns waiting status until payload arrives, then returns it once and deletes it.
   */
  poll(id) {
    this.cleanup();
    if (!this.isValidId(id)) {
      return { status: 'invalid', httpStatus: 400 };
    }
    const entry = this.sessions.get(id);
    if (!entry || entry.expiresAt <= this.now()) {
      this.sessions.delete(id);
      return { status: 'expired', httpStatus: 404 };
    }
    if (entry.payload === null) {
      return { status: 'waiting', httpStatus: 200, expiresAt: entry.expiresAt };
    }
    const payload = entry.payload;
    entry.consumed = true;
    entry.payload = null;
    this.sessions.delete(id);
    return { status: 'ready', httpStatus: 200, payload };
  }
}
