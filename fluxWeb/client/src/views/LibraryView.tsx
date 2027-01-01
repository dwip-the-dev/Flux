import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Cloud, Loader2, Play, RefreshCw, Trash2 } from 'lucide-react';
import {
  anilistSyncNow,
  fetchDebridCloud,
  simklSyncNow,
  traktSyncNow,
  unrestrictDebridCloud,
} from '../lib/api';
import { useFluxStore } from '../store/fluxStore';
import type { DebridCloudItem, MediaKind, MediaSummary, PlayerTarget } from '../types/flux';
import { MediaCard } from '../components/MediaCard';

interface LibraryViewProps {
  onOpenTitle: (item: MediaSummary) => void;
  onPlayDirect: (target: PlayerTarget) => void;
}

function formatBytes(bytes: number): string {
  if (!bytes || bytes <= 0) return '';
  const gb = bytes / (1024 * 1024 * 1024);
  if (gb >= 1) return `${gb.toFixed(2)} GB`;
  return `${Math.round(bytes / (1024 * 1024))} MB`;
}

type Tab = 'library' | 'watchlist' | 'history' | 'cloud';

export const LibraryView: React.FC<LibraryViewProps> = ({ onOpenTitle, onPlayDirect }) => {
  const {
    state,
    toggleLibrary,
    toggleWatchlist,
    removeHistory,
    mergeSyncedLists,
    setLiveError,
  } = useFluxStore();
  const [tab, setTab] = useState<Tab>('library');
  const [kindFilter, setKindFilter] = useState<'all' | MediaKind>('all');
  const [cloudItems, setCloudItems] = useState<DebridCloudItem[]>([]);
  const [loadingCloud, setLoadingCloud] = useState(false);
  const [playingCloudId, setPlayingCloudId] = useState<string | null>(null);
  const [syncing, setSyncing] = useState(false);

  const hasAnyTracker = Boolean(
    (state.accounts.traktAccessToken && state.accounts.traktClientId) ||
      (state.accounts.simklAccessToken && state.accounts.simklClientId) ||
      state.accounts.anilistAccessToken
  );

  const hasDebrid = Boolean(
    state.accounts.realDebridKey || state.accounts.torBoxKey || state.accounts.allDebridKey
  );

  const loadCloud = useCallback(async () => {
    if (!hasDebrid) {
      setCloudItems([]);
      return;
    }
    setLoadingCloud(true);
    try {
      const items = await fetchDebridCloud(state.accounts);
      setCloudItems(items);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Failed to load Debrid cloud');
    } finally {
      setLoadingCloud(false);
    }
  }, [hasDebrid, state.accounts, setLiveError]);

  useEffect(() => {
    if (tab === 'cloud') {
      void loadCloud();
    }
  }, [tab, loadCloud]);

  const handleSyncAll = async () => {
    setSyncing(true);
    try {
      const tasks: Array<Promise<void>> = [];
      if (state.accounts.traktAccessToken && state.accounts.traktClientId) {
        tasks.push(
          traktSyncNow({
            clientId: state.accounts.traktClientId,
            accessToken: state.accounts.traktAccessToken,
          }).then((r) => mergeSyncedLists({ watchlist: r.watchlist, history: r.history }))
        );
      }
      if (state.accounts.simklAccessToken && state.accounts.simklClientId) {
        tasks.push(
          simklSyncNow({
            clientId: state.accounts.simklClientId,
            accessToken: state.accounts.simklAccessToken,
          }).then((r) => mergeSyncedLists({ watchlist: r.watchlist }))
        );
      }
      if (state.accounts.anilistAccessToken) {
        tasks.push(
          anilistSyncNow(state.accounts.anilistAccessToken).then((r) =>
            mergeSyncedLists({ watchlist: r.watchlist })
          )
        );
      }
      await Promise.all(tasks);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Sync failed');
    } finally {
      setSyncing(false);
    }
  };

  const handlePlayCloud = async (item: DebridCloudItem) => {
    setPlayingCloudId(item.id);
    try {
      const resolved = await unrestrictDebridCloud({ item, debrid: state.accounts });
      onPlayDirect({
        media: {
          id: item.id,
          type: 'movie',
          title: item.filename,
        },
        streamTitle: `${item.provider} Cloud`,
        url: resolved.url,
      });
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Unable to play cloud file');
    } finally {
      setPlayingCloudId(null);
    }
  };

  const items = useMemo(() => {
    if (tab === 'library') {
      return state.library.filter((i) => kindFilter === 'all' || i.type === kindFilter);
    }
    if (tab === 'watchlist') {
      return state.watchlist.filter((i) => kindFilter === 'all' || i.type === kindFilter);
    }
    if (tab === 'history') {
      return state.history.filter((i) => kindFilter === 'all' || i.type === kindFilter);
    }
    return [];
  }, [tab, kindFilter, state.library, state.watchlist, state.history]);

  const tabs: Array<{ id: Tab; label: string; count: number }> = [
    { id: 'library', label: 'Library', count: state.library.length },
    { id: 'watchlist', label: 'Watchlist', count: state.watchlist.length },
    { id: 'history', label: 'Continue Watching', count: state.history.length },
    { id: 'cloud', label: 'Debrid Cloud', count: cloudItems.length },
  ];

  const emptyMessage =
    tab === 'library'
      ? 'Save titles from Home or Search to build your library.'
      : tab === 'watchlist'
        ? 'Add titles to your watchlist to track what to watch next.'
        : tab === 'history'
          ? 'Start watching something to see continue-watching entries here.'
          : hasDebrid
            ? 'No cloud files returned from your Debrid provider.'
            : 'Add a Real-Debrid, TorBox, or AllDebrid API key in Settings (or transfer via QR) to browse your Debrid cloud.';

  return (
    <main className="page-pad stack" style={{ gap: 20 }}>
      <div
        style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          flexWrap: 'wrap',
          gap: 14,
        }}
      >
        <h1 style={{ margin: 0, fontSize: 24 }}>Library</h1>
        {hasAnyTracker && tab !== 'cloud' && (
          <button
            type="button"
            className="btn-glass btn-sm"
            disabled={syncing}
            onClick={() => void handleSyncAll()}
            aria-busy={syncing}
          >
            {syncing ? <Loader2 size={14} /> : <RefreshCw size={14} />}
            {syncing ? 'Syncing…' : 'Sync Trackers'}
          </button>
        )}
      </div>

      <div className="chip-row" role="tablist" aria-label="Library sections">
        {tabs.map((t) => (
          <button
            key={t.id}
            type="button"
            role="tab"
            aria-selected={tab === t.id}
            className={`chip ${tab === t.id ? 'active' : ''}`}
            onClick={() => setTab(t.id)}
          >
            {t.id === 'cloud' && <Cloud size={13} style={{ marginRight: 5, verticalAlign: '-2px' }} aria-hidden="true" />}
            {t.label}
            <span style={{ marginLeft: 6, opacity: 0.7, fontSize: 12 }}>{t.count}</span>
          </button>
        ))}
      </div>

      {tab !== 'cloud' && (
        <div className="chip-row" role="group" aria-label="Filter by type">
          {(['all', 'movie', 'series', 'anime'] as const).map((k) => (
            <button
              key={k}
              type="button"
              className={`chip ${kindFilter === k ? 'active' : ''}`}
              aria-pressed={kindFilter === k}
              onClick={() => setKindFilter(k)}
            >
              {k === 'all' ? 'All' : k === 'movie' ? 'Movies' : k === 'series' ? 'Series' : 'Anime'}
            </button>
          ))}
        </div>
      )}

      {tab === 'cloud' ? (
        !hasDebrid ? (
          <div className="glass-card muted">{emptyMessage}</div>
        ) : loadingCloud ? (
          <div className="stack" style={{ gap: 10 }} aria-busy="true" aria-label="Loading cloud files">
            {Array.from({ length: 4 }).map((_, i) => (
              <div key={i} className="glass-card" style={{ height: 72, position: 'relative', overflow: 'hidden' }}>
                <div className="img-shimmer" />
              </div>
            ))}
          </div>
        ) : cloudItems.length === 0 ? (
          <div className="glass-card muted">{emptyMessage}</div>
        ) : (
          <div className="stack" style={{ gap: 10 }}>
            {cloudItems.map((c) => (
              <button
                key={c.id}
                type="button"
                className="stream-card"
                disabled={playingCloudId !== null}
                onClick={() => void handlePlayCloud(c)}
                aria-busy={playingCloudId === c.id}
              >
                <div style={{ minWidth: 0 }}>
                  <div style={{ fontWeight: 700, fontSize: 14.5, wordBreak: 'break-word' }}>
                    {c.filename}
                  </div>
                  <div className="muted" style={{ fontSize: 12.5, marginTop: 4, display: 'flex', gap: 10, flexWrap: 'wrap' }}>
                    <span className="badge badge-accent">{c.provider}</span>
                    {c.sizeBytes > 0 && <span>{formatBytes(c.sizeBytes)}</span>}
                  </div>
                </div>
                <span className="btn-primary btn-sm" style={{ flexShrink: 0 }}>
                  {playingCloudId === c.id ? <Loader2 size={14} /> : <Play size={14} fill="currentColor" />}
                  Play
                </span>
              </button>
            ))}
          </div>
        )
      ) : items.length === 0 ? (
        <div className="glass-card muted">{emptyMessage}</div>
      ) : (
        <div className="grid">
          {items.map((item) => {
            const isHist = 'positionSec' in item;
            const pct =
              isHist && item.durationSec > 0
                ? Math.round((item.positionSec / item.durationSec) * 100)
                : undefined;
            const summary: MediaSummary = {
              id: item.id,
              type: item.type,
              title: item.title,
              poster: item.poster,
              backdrop: item.backdrop,
            };
            return (
              <div key={`${item.id}-${isHist ? item.episodeId || '' : tab}`} style={{ position: 'relative' }}>
                <MediaCard
                  item={summary}
                  progressPct={pct}
                  subLabel={isHist ? item.episodeLabel : undefined}
                  onOpen={onOpenTitle}
                />
                <button
                  type="button"
                  className="iconpill"
                  title="Remove"
                  aria-label={`Remove ${item.title}`}
                  style={{ position: 'absolute', top: 8, left: 8, zIndex: 5, width: 30, height: 30 }}
                  onClick={(e) => {
                    e.stopPropagation();
                    if (tab === 'library') toggleLibrary(summary);
                    else if (tab === 'watchlist') toggleWatchlist(summary);
                    else if (isHist) removeHistory(item.id, item.episodeId);
                  }}
                >
                  <Trash2 size={13} />
                </button>
              </div>
            );
          })}
        </div>
      )}
    </main>
  );
};