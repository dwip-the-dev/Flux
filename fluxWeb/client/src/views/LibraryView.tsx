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

export const LibraryView: React.FC<LibraryViewProps> = ({ onOpenTitle, onPlayDirect }) => {
  const {
    state,
    toggleLibrary,
    toggleWatchlist,
    removeHistory,
    mergeSyncedLists,
    setLiveError,
  } = useFluxStore();
  const [tab, setTab] = useState<'library' | 'watchlist' | 'history' | 'cloud'>('library');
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

  return (
    <main className="page-pad stack" style={{ gap: 20 }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 14 }}>
        <div className="chip-row">
          <button
            type="button"
            className={`chip ${tab === 'library' ? 'active' : ''}`}
            onClick={() => setTab('library')}
          >
            Library ({state.library.length})
          </button>
          <button
            type="button"
            className={`chip ${tab === 'watchlist' ? 'active' : ''}`}
            onClick={() => setTab('watchlist')}
          >
            Watchlist ({state.watchlist.length})
          </button>
          <button
            type="button"
            className={`chip ${tab === 'history' ? 'active' : ''}`}
            onClick={() => setTab('history')}
          >
            Continue Watching ({state.history.length})
          </button>
          <button
            type="button"
            className={`chip ${tab === 'cloud' ? 'active' : ''}`}
            onClick={() => setTab('cloud')}
          >
            <Cloud size={13} style={{ marginRight: 5, verticalAlign: '-2px' }} />
            Debrid Cloud
          </button>
        </div>

        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
          {hasAnyTracker && tab !== 'cloud' && (
            <button
              type="button"
              className="btn-glass btn-sm"
              disabled={syncing}
              onClick={() => void handleSyncAll()}
            >
              {syncing ? <Loader2 size={14} /> : <RefreshCw size={14} />}
              {syncing ? 'Syncing…' : 'Sync Trackers'}
            </button>
          )}
          {tab !== 'cloud' && (
            <div className="chip-row">
              {(['all', 'movie', 'series', 'anime'] as const).map((k) => (
                <button
                  key={k}
                  type="button"
                  className={`chip ${kindFilter === k ? 'active' : ''}`}
                  onClick={() => setKindFilter(k)}
                >
                  {k === 'all' ? 'All' : k === 'movie' ? 'Movies' : k === 'series' ? 'Series' : 'Anime'}
                </button>
              ))}
            </div>
          )}
        </div>
      </div>

      {tab === 'cloud' ? (
        !hasDebrid ? (
          <div className="glass-card muted">
            Add a Real-Debrid, TorBox, or AllDebrid API key in Settings (or transfer via QR) to browse your Debrid cloud.
          </div>
        ) : loadingCloud ? (
          <div className="muted" style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <Loader2 size={15} /> Loading Debrid cloud files…
          </div>
        ) : cloudItems.length === 0 ? (
          <div className="glass-card muted">No cloud files returned.</div>
        ) : (
          <div className="stack" style={{ gap: 10 }}>
            {cloudItems.map((c) => (
              <button
                key={c.id}
                type="button"
                className="stream-card"
                disabled={playingCloudId !== null}
                onClick={() => void handlePlayCloud(c)}
              >
                <div style={{ minWidth: 0 }}>
                  <div style={{ fontWeight: 700, fontSize: 14.5, wordBreak: 'break-word' }}>
                    {c.filename}
                  </div>
                  <div className="muted" style={{ fontSize: 12.5, marginTop: 4, display: 'flex', gap: 10 }}>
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
        <div className="glass-card muted">
          Nothing here yet. Save titles from Home or Search, sync Trakt/Simkl/AniList, or import via QR.
        </div>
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
