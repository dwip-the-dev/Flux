import React, { useEffect, useMemo, useState } from 'react';
import { Search } from 'lucide-react';
import { CINEMETA_META_BASE, fetchCatalog } from '../lib/api';
import { useFluxStore } from '../store/fluxStore';
import type { MediaKind, MediaSummary } from '../types/flux';
import { MediaCard } from '../components/MediaCard';

interface SearchViewProps {
  query: string;
  onQueryChange: (q: string) => void;
  onOpenTitle: (item: MediaSummary) => void;
}

export const SearchView: React.FC<SearchViewProps> = ({
  query,
  onQueryChange,
  onOpenTitle,
}) => {
  const { state, setLiveError } = useFluxStore();
  const [filter, setFilter] = useState<'all' | MediaKind>('all');
  const [results, setResults] = useState<MediaSummary[]>([]);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    const q = query.trim();
    if (!q) {
      setResults([]);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(async () => {
      setLoading(true);
      try {
        const tasks: Promise<MediaSummary[]>[] = [
          fetchCatalog(CINEMETA_META_BASE, 'movie', 'top', { search: q }).catch(() => []),
          fetchCatalog(CINEMETA_META_BASE, 'series', 'top', { search: q }).catch(() => []),
        ];

        for (const addon of state.addons) {
          if (!addon.enabled || !Array.isArray(addon.catalogs)) continue;
          for (const cat of addon.catalogs) {
            if (cat.supportsSearch && addon.id !== 'com.linvo.cinemeta') {
              tasks.push(
                fetchCatalog(addon.baseUrl, cat.type, cat.id, { search: q }).catch(() => [])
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
        if (!cancelled) setResults([...dedup.values()]);
      } catch (err) {
        if (!cancelled) setLiveError(err instanceof Error ? err.message : 'Search failed');
      } finally {
        if (!cancelled) setLoading(false);
      }
    }, 280);

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [query, state.addons, setLiveError]);

  const filtered = useMemo(() => {
    if (filter === 'all') return results;
    return results.filter((r) => r.type === filter);
  }, [results, filter]);

  return (
    <main className="page-pad stack">
      <div className="searchbox" style={{ padding: '10px 16px' }}>
        <Search size={16} className="muted" />
        <input
          type="search"
          style={{ width: '100%', fontSize: 15 }}
          value={query}
          placeholder="Search movies, series, anime…"
          onChange={(e) => onQueryChange(e.target.value)}
        />
      </div>

      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 12 }}>
        <h1 style={{ margin: 0, fontSize: 24 }}>
          {query.trim() ? `Results for “${query.trim()}”` : 'Search Flux'}
        </h1>
        <div className="chip-row">
          {(['all', 'movie', 'series', 'anime'] as const).map((kind) => (
            <button
              key={kind}
              type="button"
              className={`chip ${filter === kind ? 'active' : ''}`}
              onClick={() => setFilter(kind)}
            >
              {kind === 'all' ? 'All' : kind === 'movie' ? 'Movies' : kind === 'series' ? 'Series' : 'Anime'}
            </button>
          ))}
        </div>
      </div>

      {loading && (
        <div className="grid">
          {Array.from({ length: 10 }).map((_, i) => (
            <div key={i} className="skeleton-card" style={{ width: 'auto' }}>
              <div className="img-shimmer" />
            </div>
          ))}
        </div>
      )}

      {!loading && query.trim() && filtered.length === 0 && (
        <div className="glass-card muted">No matching titles found.</div>
      )}

      <div className="grid">
        {filtered.map((item) => (
          <MediaCard key={`${item.type}-${item.id}`} item={item} onOpen={onOpenTitle} />
        ))}
      </div>
    </main>
  );
};
