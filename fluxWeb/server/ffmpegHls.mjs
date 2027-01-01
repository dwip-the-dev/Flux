import crypto from 'node:crypto';
import { execFileSync, spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { sanitizeForwardHeaders, validateHttpUrl } from './urlSafety.mjs';

const SESSION_IDLE_MS = 10 * 60 * 1000;
const SEGMENT_DIR_PREFIX = 'fluxweb-hls-';
const MAX_HLS_SESSIONS = 16;

export function detectFfmpeg(customPath) {
  const candidates = customPath ? [customPath] : ['ffmpeg', '/usr/bin/ffmpeg', '/usr/local/bin/ffmpeg'];
  for (const bin of candidates) {
    try {
      execFileSync(bin, ['-version'], { stdio: 'ignore', timeout: 3000 });
      return bin;
    } catch {
      // try next candidate
    }
  }
  return null;
}

export class FfmpegHlsManager {
  constructor({ ffmpegPath = detectFfmpeg() } = {}) {
    this.ffmpegPath = ffmpegPath;
    /** @type {Map<string, { id: string, dir: string, proc: import('node:child_process').ChildProcess, lastAccess: number, stderrTail: string }>} */
    this.sessions = new Map();
    this.cleanupTimer = setInterval(() => this.cleanupIdle(), 60_000);
    this.cleanupTimer.unref?.();
  }

  isAvailable() {
    return Boolean(this.ffmpegPath);
  }

  cleanupIdle() {
    const now = Date.now();
    for (const [id, sess] of this.sessions.entries()) {
      if (now - sess.lastAccess > SESSION_IDLE_MS) {
        this.stopSession(id);
      }
    }
  }

  stopSession(id) {
    const sess = this.sessions.get(id);
    if (!sess) return false;
    this.sessions.delete(id);
    try {
      if (!sess.proc.killed) {
        sess.proc.kill('SIGTERM');
        setTimeout(() => {
          try {
            if (!sess.proc.killed) sess.proc.kill('SIGKILL');
          } catch {
            // ignore
          }
        }, 1500).unref?.();
      }
    } catch {
      // ignore
    }
    try {
      fs.rmSync(sess.dir, { recursive: true, force: true });
    } catch {
      // ignore
    }
    return true;
  }

  stopAll() {
    for (const id of [...this.sessions.keys()]) {
      this.stopSession(id);
    }
    clearInterval(this.cleanupTimer);
  }

  async startSession({ url, headers = {}, startSec = 0, mode = 'remux', allowPrivate = true }) {
    if (!this.ffmpegPath) {
      throw new Error('ffmpeg is not installed on this machine');
    }
    if (this.sessions.size >= MAX_HLS_SESSIONS) {
      // Evict oldest idle session to bound disk/memory.
      const oldest = [...this.sessions.values()].sort((a, b) => a.lastAccess - b.lastAccess)[0];
      if (oldest) this.stopSession(oldest.id);
    }
    const cleanUrl = validateHttpUrl(url, { allowPrivate });
    if (!cleanUrl) {
      throw new Error('Invalid stream URL');
    }

    const safeHeaders = sanitizeForwardHeaders(headers);
    const id = crypto.randomBytes(12).toString('hex');
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), SEGMENT_DIR_PREFIX));
    const playlistPath = path.join(dir, 'index.m3u8');
    const segPattern = path.join(dir, 'seg_%04d.ts');

    const args = ['-hide_banner', '-loglevel', 'warning'];
    const headerLines = Object.entries(safeHeaders)
      .map(([k, v]) => `${k}: ${v}`)
      .join('\r\n');
    if (headerLines) {
      args.push('-headers', `${headerLines}\r\n`);
    }
    if (Number.isFinite(startSec) && startSec > 0) {
      args.push('-ss', String(Math.floor(startSec)));
    }

    args.push('-reconnect', '1', '-reconnect_streamed', '1', '-reconnect_delay_max', '5');
    args.push('-i', cleanUrl);
    args.push('-map', '0:v:0?', '-map', '0:a:0?');

    if (mode === 'transcode') {
      args.push(
        '-c:v', 'libx264',
        '-preset', 'veryfast',
        '-crf', '22',
        '-pix_fmt', 'yuv420p',
        '-c:a', 'aac',
        '-ac', '2',
        '-b:a', '192k',
      );
    } else {
      args.push(
        '-c:v', 'copy',
        '-c:a', 'aac',
        '-ac', '2',
        '-b:a', '192k',
      );
    }

    args.push(
      '-f', 'hls',
      '-hls_time', '3',
      '-hls_list_size', '0',
      '-hls_flags', 'independent_segments',
      '-hls_segment_filename', segPattern,
      playlistPath,
    );

    const proc = spawn(this.ffmpegPath, args, { stdio: ['ignore', 'ignore', 'pipe'] });
    const session = {
      id,
      dir,
      proc,
      lastAccess: Date.now(),
      stderrTail: '',
      exited: false,
      exitCode: null,
    };
    this.sessions.set(id, session);

    proc.stderr?.on('data', (chunk) => {
      session.stderrTail = (session.stderrTail + chunk.toString('utf8')).slice(-2000);
    });
    proc.on('exit', (code) => {
      session.exited = true;
      session.exitCode = code;
    });

    const deadline = Date.now() + 18_000;
    while (Date.now() < deadline) {
      if (fs.existsSync(playlistPath) && fs.existsSync(path.join(dir, 'seg_0000.ts'))) {
        const content = fs.readFileSync(playlistPath, 'utf8');
        if (content.includes('seg_0000.ts')) {
          return {
            sessionId: id,
            playlistUrl: `/api/hls/${id}/index.m3u8`,
            mode,
          };
        }
      }
      if (session.exited && session.exitCode !== 0) {
        const msg = session.stderrTail.trim() || `ffmpeg exited with code ${session.exitCode}`;
        this.stopSession(id);
        throw new Error(msg);
      }
      await new Promise((r) => setTimeout(r, 250));
    }

    const timeoutMsg = session.stderrTail.trim() || 'Timed out waiting for ffmpeg HLS output';
    this.stopSession(id);
    throw new Error(timeoutMsg);
  }

  getFile(id, fileName) {
    if (!/^[a-f0-9]{24}$/.test(id)) return null;
    if (!/^(index\.m3u8|seg_\d{4}\.ts)$/.test(fileName)) return null;
    const sess = this.sessions.get(id);
    if (!sess) return null;
    sess.lastAccess = Date.now();
    const fullPath = path.join(sess.dir, fileName);
    if (!fs.existsSync(fullPath)) return null;
    return {
      path: fullPath,
      contentType: fileName.endsWith('.m3u8')
        ? 'application/vnd.apple.mpegurl; charset=utf-8'
        : 'video/mp2t',
    };
  }
}
