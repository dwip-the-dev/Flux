import type { EpisodeItem, PlayerTarget } from '../types/flux';

export function formatTime(sec: number): string {
  if (!Number.isFinite(sec) || sec < 0) return '0:00';
  const s = Math.floor(sec);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const rem = s % 60;
  if (h > 0) {
    return `${h}:${String(m).padStart(2, '0')}:${String(rem).padStart(2, '0')}`;
  }
  return `${m}:${String(rem).padStart(2, '0')}`;
}

export function looksUnfriendlyForBrowser(url: string, notWebReady?: boolean): boolean {
  if (notWebReady) return true;
  return /\.(mkv|avi|ts|m2ts)(\?|$)/i.test(url);
}

export const SPEED_OPTIONS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2] as const;

export function clampNumber(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

export function getNextEpisode(target: PlayerTarget): EpisodeItem | null {
  if (!target.episodes || target.episodes.length === 0 || target.season == null || target.episode == null) {
    return null;
  }
  const sorted = [...target.episodes].sort((a, b) => a.season - b.season || a.episode - b.episode);
  const idx = sorted.findIndex((e) => e.season === target.season && e.episode === target.episode);
  if (idx >= 0 && idx + 1 < sorted.length) return sorted[idx + 1];
  return sorted.find((e) => e.season > target.season! || (e.season === target.season && e.episode > target.episode!)) || null;
}