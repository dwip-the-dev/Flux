import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { DEFAULT_FLUX_ADDONS, traktSyncWatchlistItem } from '../lib/api';
import { applyTransferPayloadToState } from './applyTransfer';
import type {
  CustomListConfig,
  EpisodeItem,
  FavoritePin,
  FluxAccounts,
  FluxSettings,
  FluxStoreState,
  GenericSiteEntry,
  HistoryEntry,
  ImportedPluginConfig,
  LibraryEntry,
  MediaSummary,
  ProviderUrlsConfig,
  StremioAddonConfig,
  TransferPayload,
  WatchedRecord,
} from '../types/flux';

const SCHEMA_VERSION = 3;
const MAX_HISTORY = 500;

const KEYS = {
  schema: 'fluxweb.schema',
  defaultsSeeded: 'fluxweb.defaultsSeeded',
  addons: 'fluxweb.addons',
  plugins: 'fluxweb.plugins',
  accounts: 'fluxweb.accounts',
  settings: 'fluxweb.settings',
  extras: 'fluxweb.extras',
  library: 'fluxweb.library',
  watchlist: 'fluxweb.watchlist',
  history: 'fluxweb.history',
} as const;

export const DEFAULT_ACCOUNTS: FluxAccounts = {
  realDebridKey: '',
  torBoxKey: '',
  allDebridKey: '',
  premiumizeKey: '',
  torrServeUrl: '',
  tmdbApiKey: '',
  subdlApiKey: '',
  auddApiToken: '',
  mdblistApiKey: '',
  traktUsername: '',
  traktAccessToken: '',
  traktRefreshToken: '',
  traktClientId: '',
  traktClientSecret: '',
  simklClientId: '',
  simklAccessToken: '',
  anilistAccessToken: '',
  stremioCoreAuthKey: '',
  stremioCoreEmail: '',
};

interface SyncedExtrasBlob {
  providerUrls?: ProviderUrlsConfig;
  genericSites?: GenericSiteEntry[];
  customLists?: CustomListConfig[];
  smartPlaylists?: Array<Record<string, unknown>>;
  favoritePins?: FavoritePin[];
  subscribedSeriesKeys?: string[];
  shuffleSeriesKeys?: string[];
  dismissedContinueWatchingKeys?: string[];
  watchedIds?: string[];
  watchedEpisodes?: Record<string, string[]>;
  watchedRecords?: WatchedRecord[];
  userRatings?: Record<string, number>;
}

export const DEFAULT_SETTINGS: FluxSettings = {
  subtitleLang: 'en',
  subtitleFontSizePx: 22,
  autoplay: true,
  preferFfmpegTranscode: false,
  streamIncludeText: '',
  streamExcludeText: '',
  defaultLanguage: 'en',
};

function readJsonKey<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

function loadStateFromStorage(): FluxStoreState {
  const schema = Number(localStorage.getItem(KEYS.schema) || SCHEMA_VERSION);
  let addons = readJsonKey<StremioAddonConfig[]>(KEYS.addons, []);
  const seeded = localStorage.getItem(KEYS.defaultsSeeded) === '1';

  // Seed Flux's built-in catalog & stream defaults on first run (or upgrade from v1)
  if (!seeded || addons.length === 0) {
    const existingKeys = new Set(addons.map((a) => a.id || a.baseUrl));
    const merged = [...addons];
    for (const def of DEFAULT_FLUX_ADDONS) {
      if (!existingKeys.has(def.id) && !existingKeys.has(def.baseUrl)) {
        merged.push(def);
      }
    }
    addons = merged;
    try {
      localStorage.setItem(KEYS.addons, JSON.stringify(addons));
      localStorage.setItem(KEYS.defaultsSeeded, '1');
      localStorage.setItem(KEYS.schema, String(SCHEMA_VERSION));
    } catch {
      // ignore quota
    }
  }

  const extras = readJsonKey<SyncedExtrasBlob>(KEYS.extras, {});

  return {
    schema,
    addons,
    plugins: readJsonKey<ImportedPluginConfig[]>(KEYS.plugins, []),
    accounts: { ...DEFAULT_ACCOUNTS, ...readJsonKey<Partial<FluxAccounts>>(KEYS.accounts, {}) },
    settings: { ...DEFAULT_SETTINGS, ...readJsonKey<Partial<FluxSettings>>(KEYS.settings, {}) },
    providerUrls: extras.providerUrls || {},
    genericSites: Array.isArray(extras.genericSites) ? extras.genericSites : [],
    customLists: Array.isArray(extras.customLists) ? extras.customLists : [],
    smartPlaylists: Array.isArray(extras.smartPlaylists) ? extras.smartPlaylists : [],
    favoritePins: Array.isArray(extras.favoritePins) ? extras.favoritePins : [],
    subscribedSeriesKeys: Array.isArray(extras.subscribedSeriesKeys) ? extras.subscribedSeriesKeys : [],
    shuffleSeriesKeys: Array.isArray(extras.shuffleSeriesKeys) ? extras.shuffleSeriesKeys : [],
    dismissedContinueWatchingKeys: Array.isArray(extras.dismissedContinueWatchingKeys)
      ? extras.dismissedContinueWatchingKeys
      : [],
    watchedIds: Array.isArray(extras.watchedIds) ? extras.watchedIds : [],
    watchedEpisodes:
      extras.watchedEpisodes && typeof extras.watchedEpisodes === 'object' ? extras.watchedEpisodes : {},
    watchedRecords: Array.isArray(extras.watchedRecords) ? extras.watchedRecords : [],
    userRatings: extras.userRatings && typeof extras.userRatings === 'object' ? extras.userRatings : {},
    library: readJsonKey<LibraryEntry[]>(KEYS.library, []),
    watchlist: readJsonKey<MediaSummary[]>(KEYS.watchlist, []),
    history: readJsonKey<HistoryEntry[]>(KEYS.history, []),
  };
}

function writeKeyWithQuotaGuard(key: string, value: unknown, onQuotaError?: (msg: string) => void) {
  const serialized = JSON.stringify(value);
  try {
    localStorage.setItem(key, serialized);
  } catch {
    // Drop oldest history entries first to recover quota
    try {
      const existingHistory = readJsonKey<HistoryEntry[]>(KEYS.history, []);
      if (existingHistory.length > 20) {
        const trimmed = existingHistory.slice(0, Math.floor(existingHistory.length / 2));
        localStorage.setItem(KEYS.history, JSON.stringify(trimmed));
        localStorage.setItem(key, serialized);
        return;
      }
    } catch {
      // fall through to banner
    }
    onQuotaError?.('Browser storage quota exceeded. Export and clear old history in Settings.');
  }
}

function persistAll(state: FluxStoreState, onError?: (msg: string) => void) {
  localStorage.setItem(KEYS.schema, String(SCHEMA_VERSION));
  writeKeyWithQuotaGuard(KEYS.addons, state.addons, onError);
  writeKeyWithQuotaGuard(KEYS.plugins, state.plugins, onError);
  writeKeyWithQuotaGuard(KEYS.accounts, state.accounts, onError);
  writeKeyWithQuotaGuard(KEYS.settings, state.settings, onError);
  writeKeyWithQuotaGuard(
    KEYS.extras,
    {
      providerUrls: state.providerUrls,
      genericSites: state.genericSites,
      customLists: state.customLists,
      smartPlaylists: state.smartPlaylists,
      favoritePins: state.favoritePins,
      subscribedSeriesKeys: state.subscribedSeriesKeys,
      shuffleSeriesKeys: state.shuffleSeriesKeys,
      dismissedContinueWatchingKeys: state.dismissedContinueWatchingKeys,
      watchedIds: state.watchedIds,
      watchedEpisodes: state.watchedEpisodes,
      watchedRecords: state.watchedRecords,
      userRatings: state.userRatings,
    } satisfies SyncedExtrasBlob,
    onError
  );
  writeKeyWithQuotaGuard(KEYS.library, state.library, onError);
  writeKeyWithQuotaGuard(KEYS.watchlist, state.watchlist, onError);
  writeKeyWithQuotaGuard(KEYS.history, state.history.slice(0, MAX_HISTORY), onError);
}

/**
 * Converts either a FluxWeb export/transfer payload OR a Flux Android `flux-backup` document
 * into normalized TransferPayload data.
 */
interface FluxStoreContextValue {
  state: FluxStoreState;
  liveError: string | null;
  setLiveError: (msg: string | null) => void;
  addAddon: (addon: StremioAddonConfig) => void;
  toggleAddon: (id: string) => void;
  removeAddon: (id: string) => void;
  moveAddon: (id: string, dir: -1 | 1) => void;
  restoreDefaultAddons: () => void;
  togglePlugin: (id: string) => void;
  removePlugin: (id: string) => void;
  updateAccounts: (patch: Partial<FluxAccounts>) => void;
  updateSettings: (patch: Partial<FluxSettings>) => void;
  updateProviderUrls: (patch: Partial<ProviderUrlsConfig>) => void;
  toggleLibrary: (item: MediaSummary) => void;
  isInLibrary: (id: string) => boolean;
  toggleWatchlist: (item: MediaSummary) => void;
  isInWatchlist: (id: string) => boolean;
  recordHistory: (entry: HistoryEntry) => void;
  advanceNextUp: (item: MediaSummary, season: number, episode: number, episodes: EpisodeItem[]) => void;
  removeHistory: (id: string, episodeId?: string) => void;
  mergeSyncedLists: (data: { watchlist?: MediaSummary[]; history?: HistoryEntry[] }) => void;
  applyTransferPayload: (payload: TransferPayload) => {
    importedAddons: number;
    importedPlugins: number;
    importedWatched: number;
    importedWatchlist: number;
    importedHistory: number;
    importedCustomLists: number;
  };
  exportAllJson: () => string;
  clearAllData: () => void;
}

const FluxStoreContext = createContext<FluxStoreContextValue | null>(null);

export const FluxStoreProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [state, setState] = useState<FluxStoreState>(() => loadStateFromStorage());
  const [liveError, setLiveError] = useState<string | null>(null);

  useEffect(() => {
    if (!liveError) return;
    const timer = window.setTimeout(() => {
      setLiveError(null);
    }, 5000);
    return () => window.clearTimeout(timer);
  }, [liveError]);

  const updateState = useCallback((updater: (prev: FluxStoreState) => FluxStoreState) => {
    setState((prev) => {
      const next = updater(prev);
      persistAll(next, (msg) => setLiveError(msg));
      return next;
    });
  }, []);

  // Multi-tab localStorage synchronization
  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key && e.key.startsWith('fluxweb.')) {
        setState(loadStateFromStorage());
      }
    };
    window.addEventListener('storage', onStorage);
    return () => window.removeEventListener('storage', onStorage);
  }, []);

  const addAddon = useCallback(
    (addon: StremioAddonConfig) => {
      updateState((prev) => {
        const filtered = prev.addons.filter(
          (a) => a.id !== addon.id && a.manifestUrl !== addon.manifestUrl
        );
        return { ...prev, addons: [...filtered, addon] };
      });
    },
    [updateState]
  );

  const toggleAddon = useCallback(
    (id: string) => {
      updateState((prev) => ({
        ...prev,
        addons: prev.addons.map((a) => (a.id === id ? { ...a, enabled: !a.enabled } : a)),
      }));
    },
    [updateState]
  );

  const removeAddon = useCallback(
    (id: string) => {
      updateState((prev) => ({
        ...prev,
        addons: prev.addons.filter((a) => a.id !== id),
      }));
    },
    [updateState]
  );

  const moveAddon = useCallback(
    (id: string, dir: -1 | 1) => {
      updateState((prev) => {
        const idx = prev.addons.findIndex((a) => a.id === id);
        const target = idx + dir;
        if (idx < 0 || target < 0 || target >= prev.addons.length) return prev;
        const copy = [...prev.addons];
        const [item] = copy.splice(idx, 1);
        copy.splice(target, 0, item);
        return { ...prev, addons: copy };
      });
    },
    [updateState]
  );

  const restoreDefaultAddons = useCallback(() => {
    updateState((prev) => {
      const existing = new Set(prev.addons.map((a) => a.id || a.baseUrl));
      const added = DEFAULT_FLUX_ADDONS.filter((d) => !existing.has(d.id) && !existing.has(d.baseUrl));
      return { ...prev, addons: [...prev.addons, ...added] };
    });
  }, [updateState]);

  const togglePlugin = useCallback(
    (id: string) => {
      updateState((prev) => ({
        ...prev,
        plugins: prev.plugins.map((p) => (p.id === id ? { ...p, enabled: !p.enabled } : p)),
      }));
    },
    [updateState]
  );

  const removePlugin = useCallback(
    (id: string) => {
      updateState((prev) => ({
        ...prev,
        plugins: prev.plugins.filter((p) => p.id !== id),
      }));
    },
    [updateState]
  );

  const updateProviderUrls = useCallback(
    (patch: Partial<ProviderUrlsConfig>) => {
      updateState((prev) => ({
        ...prev,
        providerUrls: { ...prev.providerUrls, ...patch },
      }));
    },
    [updateState]
  );

  const updateAccounts = useCallback(
    (patch: Partial<FluxAccounts>) => {
      updateState((prev) => ({ ...prev, accounts: { ...prev.accounts, ...patch } }));
    },
    [updateState]
  );

  const updateSettings = useCallback(
    (patch: Partial<FluxSettings>) => {
      updateState((prev) => ({ ...prev, settings: { ...prev.settings, ...patch } }));
    },
    [updateState]
  );

  const toggleLibrary = useCallback(
    (item: MediaSummary) => {
      updateState((prev) => {
        const exists = prev.library.some((l) => l.id === item.id);
        const library = exists
          ? prev.library.filter((l) => l.id !== item.id)
          : [{ ...item, addedAt: Date.now() }, ...prev.library];
        return { ...prev, library };
      });
    },
    [updateState]
  );

  const isInLibrary = useCallback(
    (id: string) => state.library.some((l) => l.id === id),
    [state.library]
  );

  const toggleWatchlist = useCallback(
    (item: MediaSummary) => {
      let added = false;
      updateState((prev) => {
        const exists = prev.watchlist.some((w) => w.id === item.id);
        added = !exists;
        const watchlist = exists
          ? prev.watchlist.filter((w) => w.id !== item.id)
          : [item, ...prev.watchlist];
        return { ...prev, watchlist };
      });
      if (state.accounts.traktAccessToken && state.accounts.traktClientId) {
        void traktSyncWatchlistItem({
          clientId: state.accounts.traktClientId,
          accessToken: state.accounts.traktAccessToken,
          item,
          add: added,
        }).catch(() => {});
      }
    },
    [updateState, state.accounts.traktAccessToken, state.accounts.traktClientId]
  );

  const isInWatchlist = useCallback(
    (id: string) => state.watchlist.some((w) => w.id === id),
    [state.watchlist]
  );

  const recordHistory = useCallback(
    (entry: HistoryEntry) => {
      updateState((prev) => {
        const key = entry.imdbId || entry.id;
        // Mirror Flux Android ContinueWatchingPolicy: keep the latest resume/next-up entry per title
        const filtered = prev.history.filter((h) => (h.imdbId || h.id) !== key);
        return {
          ...prev,
          history: [entry, ...filtered].slice(0, MAX_HISTORY),
        };
      });
    },
    [updateState]
  );

  const advanceNextUp = useCallback(
    (item: MediaSummary, season: number, episode: number, episodes: EpisodeItem[]) => {
      updateState((prev) => {
        const key = item.imdbId || item.id;
        const sorted = [...episodes].sort((a, b) => a.season - b.season || a.episode - b.episode);
        const curIdx = sorted.findIndex((e) => e.season === season && e.episode === episode);
        const nextEp =
          curIdx >= 0 && curIdx + 1 < sorted.length
            ? sorted[curIdx + 1]
            : sorted.find((e) => e.season > season || (e.season === season && e.episode > episode));

        const rest = prev.history.filter((h) => (h.imdbId || h.id) !== key);
        if (!nextEp) {
          // Completed the final episode: clear from Continue Watching
          return { ...prev, history: rest };
        }
        const nextEntry: HistoryEntry = {
          id: item.id,
          imdbId: item.imdbId,
          type: item.type,
          title: item.title,
          poster: item.poster,
          backdrop: item.backdrop || nextEp.thumbnail,
          episodeId: nextEp.id,
          episodeLabel: `S${nextEp.season} E${nextEp.episode} · ${nextEp.title}`,
          season: nextEp.season,
          episode: nextEp.episode,
          episodeTitle: nextEp.title,
          isNextUp: true,
          positionSec: 0,
          durationSec: 0,
          updatedAt: Date.now(),
        };
        return {
          ...prev,
          history: [nextEntry, ...rest].slice(0, MAX_HISTORY),
        };
      });
    },
    [updateState]
  );

  const removeHistory = useCallback(
    (id: string, episodeId?: string) => {
      updateState((prev) => ({
        ...prev,
        history: prev.history.filter(
          (h) => !(h.id === id && (episodeId === undefined || h.episodeId === episodeId))
        ),
      }));
    },
    [updateState]
  );

  const mergeSyncedLists = useCallback(
    (data: { watchlist?: MediaSummary[]; history?: HistoryEntry[] }) => {
      updateState((prev) => {
        const watchMap = new Map<string, MediaSummary>();
        for (const w of prev.watchlist) watchMap.set(w.id, w);
        for (const w of data.watchlist || []) {
          if (w && w.id && w.title) watchMap.set(w.id, w);
        }

        const histMap = new Map<string, HistoryEntry>();
        for (const h of prev.history) histMap.set(`${h.id}|${h.episodeId || ''}`, h);
        for (const h of data.history || []) {
          if (h && h.id && h.title) histMap.set(`${h.id}|${h.episodeId || ''}`, h);
        }
        const mergedHistory = [...histMap.values()]
          .sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0))
          .slice(0, MAX_HISTORY);

        return {
          ...prev,
          watchlist: [...watchMap.values()],
          history: mergedHistory,
        };
      });
    },
    [updateState]
  );

  const applyTransferPayload = useCallback(
    (rawPayload: TransferPayload) => {
      let counts: ReturnType<typeof applyTransferPayloadToState>['counts'] | null = null;
      updateState((prev) => {
        const result = applyTransferPayloadToState(prev, rawPayload);
        counts = result.counts;
        return result.next;
      });
      return counts!;
    },
    [updateState]
  );

  const exportAllJson = useCallback(() => {
    return JSON.stringify(
      {
        app: 'fluxweb-export',
        v: SCHEMA_VERSION,
        exportedAt: Date.now(),
        ...state,
      },
      null,
      2
    );
  }, [state]);

  const clearAllData = useCallback(() => {
    for (const k of Object.values(KEYS)) {
      localStorage.removeItem(k);
    }
    setState({
      schema: SCHEMA_VERSION,
      addons: [],
      plugins: [],
      accounts: { ...DEFAULT_ACCOUNTS },
      settings: { ...DEFAULT_SETTINGS },
      providerUrls: {},
      genericSites: [],
      customLists: [],
      smartPlaylists: [],
      favoritePins: [],
      subscribedSeriesKeys: [],
      shuffleSeriesKeys: [],
      dismissedContinueWatchingKeys: [],
      watchedIds: [],
      watchedEpisodes: {},
      watchedRecords: [],
      userRatings: {},
      library: [],
      watchlist: [],
      history: [],
    });
  }, []);

  return (
    <FluxStoreContext.Provider
      value={{
        state,
        liveError,
        setLiveError,
        addAddon,
        toggleAddon,
        removeAddon,
        moveAddon,
        restoreDefaultAddons,
        togglePlugin,
        removePlugin,
        updateAccounts,
        updateSettings,
        updateProviderUrls,
        toggleLibrary,
        isInLibrary,
        toggleWatchlist,
        isInWatchlist,
        recordHistory,
        advanceNextUp,
        removeHistory,
        mergeSyncedLists,
        applyTransferPayload,
        exportAllJson,
        clearAllData,
      }}
    >
      {children}
    </FluxStoreContext.Provider>
  );
};

export { parseAnyImportPayload } from './parseImportPayload';

export function useFluxStore() {
  const ctx = useContext(FluxStoreContext);
  if (!ctx) throw new Error('useFluxStore must be used inside FluxStoreProvider');
  return ctx;
}
