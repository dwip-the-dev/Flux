import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Clock, Search, SlidersHorizontal, X } from 'lucide-react';
import { CINEMETA_META_BASE, fetchCatalog } from '../lib/api';
import { useFluxStore } from '../store/fluxStore';
import type { MediaKind, MediaSummary } from '../types/flux';
import { MediaCard } from '../components/MediaCard';

const RECENT_KEY = 'fluxweb.recentSearches';
const RECENT_LIMIT = 8;

function readRecent(): string[] {
  try {
    const raw = localStorage.getItem(RECENT_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : [];
    return Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string').slice(0, RECENT_LIMIT) : [];
  } catch {
    return [];
  }
}

function writeRecent(list: string[]) {
  try {
    localStorage.setItem(RECENT_KEY, JSON.stringify(list.slice(0, RECENT_LIMIT)));
  } catch {
    // ignore quota
  }
}

interface SearchViewProps {
  query: string;
  onQueryChange: (q: string) => void;
  onOpenTitle: (item: MediaSummary) => void;
}

export const SearchView: React.FC<SearchViewProps> = ({ query, onQueryChange, onOpenTitle }) => {
  const { state, setLiveError } = useFluxStore();
  const [filter, setFilter] = useState<'all' | MediaKind>('all');
  const [results, setResults] = useState<MediaSummary[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [recent, setRecent] = useState<string[]>(() => readRecent());

  const trimmed = query.trim();

  useEffect(() => {
    if (!trimmed) {
      setResults([]);
      setLoading(false);
      setError(null);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    const timer = window.setTimeout(async () => {
      try {
        const tasks: Promise<MediaSummary[]>[] = [
          fetchCatalog(CINEMETA_META_BASE, 'movie', 'top', { search: trimmed }).catch(() => []),
          fetchCatalog(CINEMETA_META_BASE, 'series', 'top', { search: trimmed }).catch(() => []),
        ];

        for (const addon of state.addons) {
          if (!addon.enabled || !Array.isArray(addon.catalogs)) continue;
          for (const cat of addon.catalogs) {
            if (cat.supportsSearch && addon.id !== 'com.linvo.cinemeta') {
              tasks.push(
                fetchCatalog(addon.baseUrl, cat.type, cat.id, { search: trimmed }).catch(() => [])
              );
            }
          }
        }

        const batches = await Promise.all(tasks);
        const dedup = new Map<string, MediaSummary>();
        for (const batch of batches) {
          for (const item of batch) {
            const key = `${item.type}|${item.id}`;
            if (!dedup.has(key)) dedup.set(key, item);
          }
        }
        if (cancelled) return;
        const next = [...dedup.values()];
        setResults(next);
        // persist recent search only when we have a result set (or at least attempted)
        setRecent((prev) => {
          const cleaned = prev.filter((r) => r.toLowerCase() !== trimmed.toLowerCase());
          const updated = [trimmed, ...cleaned].slice(0, RECENT_LIMIT);
          writeRecent(updated);
          return updated;
        });
      } catch (err) {
        if (cancelled) return;
        const msg = err instanceof Error ? err.message : 'Search failed';
        setError(msg);
        setLiveError(msg);
      } finally {
        if (!cancelled) setLoading(false);
      }
    }, 260);

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [trimmed, state.addons, setLiveError]);

  const filtered = useMemo(() => {
    if (filter === 'all') return results;
    return results.filter((r) => r.type === filter);
  }, [results, filter]);

  const removeRecent = useCallback((term: string) => {
    setRecent((prev) => {
      const updated = prev.filter((r) => r !== term);
      writeRecent(updated);
      return updated;
    });
  }, []);

  const clearRecent = useCallback(() => {
    setRecent([]);
    writeRecent([]);
  }, []);

  const runRecent = useCallback(
    (term: string) => {
      onQueryChange(term);
    },
    [onQueryChange]
  );

  const kinds: Array<'all' | MediaKind> = ['all', 'movie', 'series', 'anime'];
  const kindLabel = (k: 'all' | MediaKind) =>
    k === 'all' ? 'All' : k === 'movie' ? 'Movies' : k === 'series' ? 'Series' : 'Anime';

  return (
    <main className="page-pad stack" style={{ gap: 22 }}>
      <div
        className="searchbox"
        style={{ padding: '10px 16px', maxWidth: 720 }}
        role="search"
      >
        <Search size={16} className="muted" aria-hidden="true" />
        <input
          type="search"
          style={{ width: '100%', fontSize: 15 }}
          value={query}
          placeholder="Search movies, series, anime…"
          aria-label="Search titles"
          onChange={(e) => onQueryChange(e.target.value)}
        />
        {query && (
          <button
            type="button"
            className="iconpill"
            style={{ width: 26, height: 26 }}
            aria-label="Clear search"
            onClick={() => onQueryChange('')}
          >
            <X size={14} />
          </button>
        )}
      </div>

      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 12 }}>
        <h1 style={{ margin: 0, fontSize: 24 }}>
          {trimmed ? `Results for “${trimmed}”` : 'Search Flux'}
        </h1>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
          <SlidersHorizontal size={14} className="muted" aria-hidden="true" />
          <div className="chip-row" role="group" aria-label="Filter by type">
            {kinds.map((kind) => (
              <button
                key={kind}
                type="button"
                className={`chip ${filter === kind ? 'active' : ''}`}
                aria-pressed={filter === kind}
                onClick={() => setFilter(kind)}
              >
                {kindLabel(kind)}
                {kind !== 'all' && results.length > 0 && (
                  <span style={{ marginLeft: 6, opacity: 0.7 }}>
                    {results.filter((r) => r.type === kind).length}
                  </span>
                )}
              </button>
            ))}
          </div>
        </div>
      </div>

      {loading && (
        <div className="grid" aria-busy="true" aria-label="Loading results">
          {Array.from({ length: 12 }).map((_, i) => (
            <div key={i} className="skeleton-card" style={{ width: 'auto' }}>
              <div className="img-shimmer" />
            </div>
          ))}
        </div>
      )}

      {!loading && error && (
        <div className="glass-card" role="alert" style={{ color: '#fa6863' }}>
          {error}. Please try again.
        </div>
      )}

      {!loading && !trimmed && (
        <section className="stack" style={{ gap: 14 }}>
          {recent.length > 0 ? (
            <>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                <h2 style={{ margin: 0, fontSize: 18, display: 'flex', alignItems: 'center', gap: 8 }}>
                  <Clock size={16} className="muted" aria-hidden="true" />
                  Recent searches
                </h2>
                <button type="button" className="btn-glass btn-sm" onClick={clearRecent}>
                  Clear
                </button>
              </div>
              <div className="chip-row">
                {recent.map((r) => (
                  <span key={r} className="chip" style={{ display: 'inline-flex', alignItems: 'center', gap: 6, paddingRight: 8 }}>
                    <button
                      type="button"
                      style={{ background: 'none', border: 0, color: 'inherit', font: 'inherit', padding: 0, cursor: 'pointer' }}
                      onClick={() => runRecent(r)}
                    >
                      {r}
                    </button>
                    <button
                      type="button"
                      aria-label={`Remove ${r} from recent searches`}
                      style={{ background: 'none', border: 0, color: 'inherit', cursor: 'pointer', opacity: 0.6, padding: 0 }}
                      onClick={() => removeRecent(r)}
                    >
                      <X size={12} />
                    </button>
                  </span>
                ))}
              </div>
            </>
          ) : (
            <div className="glass-card muted">
              Start typing to search across Cinemeta and your installed addons. Results update as you type.
            </div>
          )}
        </section>
      )}

      {!loading && trimmed && filtered.length === 0 && !error && (
        <div className="glass-card muted">
          No matching titles found for “{trimmed}”. Try a different spelling or fewer filters.
        </div>
      )}

      {!loading && filtered.length > 0 && (
        <div className="grid">
          {filtered.map((item) => (
            <MediaCard key={`${item.type}-${item.id}`} item={item} onOpen={onOpenTitle} />
          ))}
        </div>
      )}
    </main>
  );
};