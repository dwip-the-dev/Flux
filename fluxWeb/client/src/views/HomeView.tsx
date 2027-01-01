import React, { useEffect, useMemo, useRef, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import { Bookmark, Check, ChevronLeft, ChevronRight, Info, Play, X } from 'lucide-react';
import { CINEMETA_META_BASE, fetchCatalog } from '../lib/api';
import { useFluxStore } from '../store/fluxStore';
import type { HistoryEntry, MediaSummary } from '../types/flux';
import { MediaCard } from '../components/MediaCard';
import { MediaRow, MediaRowSkeleton } from '../components/MediaRow';
import { SmartImage } from '../components/SmartImage';

interface CatalogRowData {
  id: string;
  title: string;
  priority: number;
  items: MediaSummary[];
}

const HOME_CACHE_KEY = 'fluxweb.homeCache.v2';

function readHomeCache(): CatalogRowData[] {
  try {
    const raw = localStorage.getItem(HOME_CACHE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as { savedAt?: number; rows?: CatalogRowData[] };
    if (!Array.isArray(parsed.rows)) return [];
    return parsed.rows;
  } catch {
    return [];
  }
}

function writeHomeCache(rows: CatalogRowData[]) {
  try {
    const compact = rows.slice(0, 12).map((r) => ({
      ...r,
      items: r.items.slice(0, 24),
    }));
    localStorage.setItem(HOME_CACHE_KEY, JSON.stringify({ savedAt: Date.now(), rows: compact }));
  } catch {
    // ignore quota
  }
}

interface HomeViewProps {
  onOpenTitle: (item: MediaSummary) => void;
  onResumeHistory: (entry: HistoryEntry) => void;
  onOpenQr: () => void;
}

function formatRemaining(posSec: number, durSec: number): string {
  if (!durSec || durSec <= posSec) return '';
  const mins = Math.max(1, Math.round((durSec - posSec) / 60));
  return `${mins}m left`;
}

export const HomeView: React.FC<HomeViewProps> = ({ onOpenTitle, onResumeHistory, onOpenQr }) => {
  const { state, isInLibrary, toggleLibrary, removeHistory } = useFluxStore();
  const [rows, setRows] = useState<CatalogRowData[]>(() => readHomeCache());
  const [loading, setLoading] = useState<boolean>(() => readHomeCache().length === 0);
  const [heroIdx, setHeroIdx] = useState(0);
  const [heroLogoLoaded, setHeroLogoLoaded] = useState(false);
  const continueScrollRef = useRef<HTMLDivElement>(null);
  const top10ScrollRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    let cancelled = false;

    interface CatalogTask {
      id: string;
      baseUrl: string;
      type: string;
      catId: string;
      title: string;
      priority: number;
    }

    const tasks: CatalogTask[] = [];
    const seen = new Set<string>();

    const pushTask = (t: CatalogTask) => {
      const k = `${t.baseUrl}|${t.type}|${t.catId}`;
      if (seen.has(k)) return;
      seen.add(k);
      tasks.push(t);
    };

    // Prioritize Cinemeta first so Hero & core Trending rows land immediately
    pushTask({
      id: 'cinemeta-movie-top',
      baseUrl: CINEMETA_META_BASE,
      type: 'movie',
      catId: 'top',
      title: 'Trending Movies',
      priority: 0,
    });
    pushTask({
      id: 'cinemeta-series-top',
      baseUrl: CINEMETA_META_BASE,
      type: 'series',
      catId: 'top',
      title: 'Trending Series',
      priority: 1,
    });

    let p = 2;
    for (const addon of state.addons) {
      if (!addon.enabled || !Array.isArray(addon.catalogs)) continue;
      for (const c of addon.catalogs) {
        if (tasks.length >= 14) break;
        const isCinemeta = addon.id === 'com.linvo.cinemeta';
        pushTask({
          id: `${addon.id}-${c.type}-${c.id}`,
          baseUrl: addon.baseUrl,
          type: c.type,
          catId: c.id,
          title: isCinemeta ? c.name : `${addon.name} · ${c.name}`,
          priority: p++,
        });
      }
    }

    const liveMap = new Map<string, CatalogRowData>();
    if (rows.length === 0) setLoading(true);

    let remaining = tasks.length;
    for (const task of tasks) {
      fetchCatalog(task.baseUrl, task.type, task.catId)
        .then((items) => {
          if (cancelled || items.length === 0) return;
          liveMap.set(task.id, {
            id: task.id,
            title: task.title,
            priority: task.priority,
            items,
          });
          const sorted = [...liveMap.values()].sort((a, b) => a.priority - b.priority);
          setRows(sorted);
          writeHomeCache(sorted);
        })
        .catch(() => {
          // Individual dead catalog degrades silently without blocking other rows
        })
        .finally(() => {
          remaining -= 1;
          if (!cancelled && remaining <= 0) {
            setLoading(false);
          }
        });
    }

    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [state.addons]);

  const heroItems = useMemo(() => {
    const preferred =
      rows.find((r) => r.id === 'cinemeta-movie-top')?.items ||
      rows.find((r) => r.items.some((i) => i.backdrop))?.items ||
      rows[0]?.items ||
      [];
    return preferred.filter((i) => i.backdrop || i.poster).slice(0, 6);
  }, [rows]);

  useEffect(() => {
    if (heroItems.length <= 1) return;
    const t = window.setInterval(() => {
      setHeroIdx((i) => (i + 1) % heroItems.length);
    }, 8000);
    return () => window.clearInterval(t);
  }, [heroItems.length]);

  const hero = heroItems[heroIdx % Math.max(1, heroItems.length)] || null;

  useEffect(() => {
    setHeroLogoLoaded(false);
  }, [hero?.id]);

  return (
    <main>
      {hero ? (
        <section className="hero">
          <AnimatePresence mode="wait">
            <motion.div
              key={hero.id}
              style={{ position: 'absolute', inset: 0 }}
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={{ duration: 0.65, ease: 'easeOut' }}
            >
              <SmartImage
                src={hero.backdrop || hero.poster}
                id={hero.id}
                imdbId={hero.imdbId}
                kind="background"
                alt={hero.title}
                className="hero-bg"
                eager
              />
              <div className="hero-ambient" aria-hidden="true">
                <SmartImage
                  src={hero.backdrop || hero.poster}
                  id={hero.id}
                  imdbId={hero.imdbId}
                  kind="background"
                  alt=""
                  className="hero-ambient-img"
                  eager
                />
              </div>
            </motion.div>
          </AnimatePresence>
          <div className="hero-scrim" />

          <motion.div
            key={`hero-text-${hero.id}`}
            className="hero-content"
            initial={{ opacity: 0, y: 16 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.45, ease: [0.22, 1, 0.36, 1] }}
          >
            <div className="hero-kicker">Featured</div>
            {hero.logo && (
              <SmartImage
                src={hero.logo}
                id={hero.id}
                imdbId={hero.imdbId}
                kind="logo"
                alt={hero.title}
                className="hero-logo"
                eager
                hideOnFail
                onLoadSuccess={() => setHeroLogoLoaded(true)}
                onAllFailed={() => setHeroLogoLoaded(false)}
              />
            )}
            {(!hero.logo || !heroLogoLoaded) && (
              <h1 className="hero-title">{hero.title}</h1>
            )}
            <div className="hero-meta">
              <span className="badge">{hero.type.toUpperCase()}</span>
              {hero.year && <span>{hero.year}</span>}
              {hero.rating && (
                <span style={{ color: '#f5c518', fontWeight: 700 }}>★ {hero.rating}</span>
              )}
              {hero.genres?.slice(0, 3).map((g) => (
                <span key={g} className="muted">
                  {g}
                </span>
              ))}
            </div>
            {hero.overview && <p className="hero-overview">{hero.overview}</p>}
            <div className="hero-actions">
              <button type="button" className="btn-primary" onClick={() => onOpenTitle(hero)}>
                <Play size={16} fill="currentColor" />
                Watch Now
              </button>
              <button
                type="button"
                className={`btn-glass ${isInLibrary(hero.id) ? 'active' : ''}`}
                onClick={() => toggleLibrary(hero)}
              >
                {isInLibrary(hero.id) ? <Check size={16} /> : <Bookmark size={16} />}
                {isInLibrary(hero.id) ? 'Saved' : 'Library'}
              </button>
              <button type="button" className="btn-glass" onClick={() => onOpenTitle(hero)}>
                <Info size={16} />
                Details
              </button>
            </div>
          </motion.div>

          {heroItems.length > 1 && (
            <div className="hero-dots" role="tablist" aria-label="Featured titles">
              {heroItems.map((item, idx) => (
                <button
                  key={item.id}
                  type="button"
                  aria-label={`Show ${item.title}`}
                  className={idx === heroIdx % heroItems.length ? 'active' : ''}
                  onClick={() => setHeroIdx(idx)}
                />
              ))}
            </div>
          )}
        </section>
      ) : (
        <div style={{ height: 92 }} />
      )}

      <div className="rows-wrap">
        {state.history.length > 0 && (
          <section className="row-block">
            <div className="section-header">
              <h2 className="section-title">Continue Watching</h2>
            </div>
            <button
              type="button"
              className="row-arrow row-arrow-prev"
              aria-label="Scroll Continue Watching left"
              onClick={() =>
                continueScrollRef.current?.scrollBy({
                  left: -Math.max(360, continueScrollRef.current.clientWidth * 0.78),
                  behavior: 'smooth',
                })
              }
            >
              <ChevronLeft size={22} />
            </button>
            <div ref={continueScrollRef} className="row-scroll">
              {state.history.slice(0, 15).map((h) => {
                const pct =
                  h.isNextUp
                    ? 0
                    : h.durationSec > 0
                      ? Math.round((h.positionSec / h.durationSec) * 100)
                      : 5;
                const rem = !h.isNextUp ? formatRemaining(h.positionSec, h.durationSec) : '';
                const badge = h.isNextUp
                  ? 'Next Up'
                  : h.lastStream
                    ? `Resume${rem ? ` · ${rem}` : ''}`
                    : rem || undefined;
                return (
                  <div key={`${h.id}-${h.episodeId || ''}`} className="cw-card-wrap">
                    <MediaCard
                      variant="landscape"
                      progressPct={pct}
                      badge={badge}
                      subLabel={h.episodeLabel || (h.type === 'series' ? 'Series' : 'Movie')}
                      item={{
                        id: h.id,
                        imdbId: h.imdbId,
                        type: h.type,
                        title: h.title,
                        poster: h.poster,
                        backdrop: h.backdrop,
                      }}
                      onOpen={() => onResumeHistory(h)}
                    />
                    <button
                      type="button"
                      className="cw-dismiss"
                      title="Remove from Continue Watching"
                      aria-label={`Remove ${h.title} from Continue Watching`}
                      onClick={(e) => {
                        e.stopPropagation();
                        removeHistory(h.id);
                      }}
                    >
                      <X size={13} />
                    </button>
                  </div>
                );
              })}
            </div>
            <button
              type="button"
              className="row-arrow row-arrow-next"
              aria-label="Scroll Continue Watching right"
              onClick={() =>
                continueScrollRef.current?.scrollBy({
                  left: Math.max(360, continueScrollRef.current.clientWidth * 0.78),
                  behavior: 'smooth',
                })
              }
            >
              <ChevronRight size={22} />
            </button>
          </section>
        )}

        {loading && rows.length === 0 && (
          <>
            <MediaRowSkeleton title="Trending Movies" />
            <MediaRowSkeleton title="Trending Series" />
          </>
        )}

        {rows.find((r) => r.id === 'cinemeta-movie-top')?.items && (
          <section className="row-block">
            <div className="section-header">
              <h2 className="section-title">Top 10 Today</h2>
            </div>
            <button
              type="button"
              className="row-arrow row-arrow-prev"
              aria-label="Scroll Top 10 left"
              onClick={() =>
                top10ScrollRef.current?.scrollBy({
                  left: -Math.max(360, top10ScrollRef.current.clientWidth * 0.78),
                  behavior: 'smooth',
                })
              }
            >
              <ChevronLeft size={22} />
            </button>
            <div ref={top10ScrollRef} className="row-scroll top10-scroll">
              {rows
                .find((r) => r.id === 'cinemeta-movie-top')!
                .items.slice(0, 10)
                .map((item, idx) => (
                  <div key={`top10-${item.id}`} className="top10-item">
                    <span className="top10-rank" aria-hidden="true">
                      {idx + 1}
                    </span>
                    <MediaCard item={item} variant="poster" onOpen={onOpenTitle} />
                  </div>
                ))}
            </div>
            <button
              type="button"
              className="row-arrow row-arrow-next"
              aria-label="Scroll Top 10 right"
              onClick={() =>
                top10ScrollRef.current?.scrollBy({
                  left: Math.max(360, top10ScrollRef.current.clientWidth * 0.78),
                  behavior: 'smooth',
                })
              }
            >
              <ChevronRight size={22} />
            </button>
          </section>
        )}

        {rows.map((row) => (
          <MediaRow key={row.id} title={row.title} items={row.items} onOpen={onOpenTitle} />
        ))}

        {!loading && rows.length === 0 && (
          <section className="empty-state" role="status">
            <div className="empty-state-icon" aria-hidden="true">🎬</div>
            <h2 className="empty-state-title">Nothing to show yet</h2>
            <p className="empty-state-text">
              Add a Stremio addon or pair your phone to start browsing titles.
            </p>
            <button type="button" className="btn-primary" onClick={onOpenQr}>
              Pair Phone
            </button>
          </section>
        )}

        {!loading && rows.length > 0 && (
          <div className="kbd-hint" aria-hidden="true">
            <span>Tip:</span> use ← → to scroll rows · Enter to open · Esc to go back
          </div>
        )}
      </div>
    </main>
  );
};
