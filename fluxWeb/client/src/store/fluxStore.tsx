import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { DEFAULT_FLUX_ADDONS, traktSyncWatchlistItem } from '../lib/api';
import type {
  EpisodeItem,
  FluxAccounts,
  FluxSettings,
  FluxStoreState,
  HistoryEntry,
  ImportedPluginConfig,
  LibraryEntry,
  MediaSummary,
  StremioAddonConfig,
  TransferPayload,
} from '../types/flux';

const SCHEMA_VERSION = 2;
const MAX_HISTORY = 500;

const KEYS = {
  schema: 'fluxweb.schema',
  defaultsSeeded: 'fluxweb.defaultsSeeded',
  addons: 'fluxweb.addons',
  plugins: 'fluxweb.plugins',
  accounts: 'fluxweb.accounts',
  settings: 'fluxweb.settings',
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
  mdblistApiKey: '',
  traktUsername: '',
  traktAccessToken: '',
  traktRefreshToken: '',
  traktClientId: '',
  traktClientSecret: '',
  simklClientId: '',
  simklAccessToken: '',
  anilistAccessToken: '',
};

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

  return {
    schema,
    addons,
    plugins: readJsonKey<ImportedPluginConfig[]>(KEYS.plugins, []),
    accounts: { ...DEFAULT_ACCOUNTS, ...readJsonKey<Partial<FluxAccounts>>(KEYS.accounts, {}) },
    settings: { ...DEFAULT_SETTINGS, ...readJsonKey<Partial<FluxSettings>>(KEYS.settings, {}) },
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
  writeKeyWithQuotaGuard(KEYS.library, state.library, onError);
  writeKeyWithQuotaGuard(KEYS.watchlist, state.watchlist, onError);
  writeKeyWithQuotaGuard(KEYS.history, state.history.slice(0, MAX_HISTORY), onError);
}

/**
 * Converts either a FluxWeb export/transfer payload OR a Flux Android `flux-backup` document
 * into normalized TransferPayload data.
 */
export function parseAnyImportPayload(raw: unknown): TransferPayload {
  if (!raw || typeof raw !== 'object') {
    throw new Error('Import data must be a JSON object');
  }
  const obj = raw as Record<string, unknown>;

  // Support Android BackupRestore JSON ({ app: "flux-backup", entries: [...] })
  if (obj.app === 'flux-backup' && Array.isArray(obj.entries)) {
    const map = new Map<string, unknown>();
    for (const item of obj.entries) {
      if (item && typeof item === 'object' && typeof (item as { k?: string }).k === 'string') {
        map.set((item as { k: string }).k, (item as { v?: unknown }).v);
      }
    }
    const parseJsonStr = (k: string): unknown => {
      const v = map.get(k);
      if (typeof v !== 'string') return null;
      try {
        return JSON.parse(v);
      } catch {
        return null;
      }
    };

    const rawAddons = parseJsonStr('stremio_addons_v3') || parseJsonStr('stremio_addons_v2');
    const addons: StremioAddonConfig[] = Array.isArray(rawAddons)
      ? rawAddons
          .filter((a): a is Record<string, unknown> => Boolean(a && typeof a === 'object'))
          .map((a) => ({
            id: String(a.id || a.baseUrl || ''),
            name: String(a.name || 'Addon'),
            baseUrl: String(a.baseUrl || ''),
            manifestUrl: `${String(a.baseUrl || '').replace(/\/+$/, '')}/manifest.json${typeof a.querySuffix === 'string' ? a.querySuffix : ''}`,
            description: typeof a.description === 'string' ? a.description : '',
            logo: typeof a.logo === 'string' ? a.logo : null,
            enabled: a.enabled !== false,
            supportsMeta: Boolean(a.supportsMeta),
            supportsStreams: Boolean(a.supportsStreams),
            supportsSubtitles: Boolean(a.supportsSubtitles),
            catalogs: Array.isArray(a.catalogs) ? (a.catalogs as StremioAddonConfig['catalogs']) : [],
          }))
          .filter((a) => a.baseUrl)
      : [];

    const nuvioRaw = parseJsonStr('nuvio_plugins_v1');
    const plugins: ImportedPluginConfig[] = Array.isArray(nuvioRaw)
      ? nuvioRaw
          .filter((p): p is Record<string, unknown> => Boolean(p && typeof p === 'object'))
          .map((p) => ({
            id: String(p.id || p.scriptUrl || ''),
            name: String(p.name || 'Plugin'),
            kind: 'nuvio' as const,
            repoName: typeof p.repoName === 'string' ? p.repoName : undefined,
            url: String(p.scriptUrl || ''),
            enabled: Boolean(p.enabled),
            description: typeof p.description === 'string' ? p.description : '',
          }))
          .filter((p) => p.url)
      : [];

    return {
      v: 1,
      addons,
      plugins,
      accounts: {
        realDebridKey: String(map.get('rd_api_key') || ''),
        torBoxKey: String(map.get('torbox_api_key') || ''),
        allDebridKey: String(map.get('alldebrid_api_key') || ''),
        premiumizeKey: String(map.get('premiumize_api_key') || ''),
        torrServeUrl: String(map.get('torrserve_url') || ''),
        subdlApiKey: String(map.get('subdl_api_key') || ''),
        traktUsername: String(map.get('trakt_username') || ''),
        traktAccessToken: String(map.get('trakt_access_token') || ''),
        traktRefreshToken: String(map.get('trakt_refresh_token') || ''),
        traktClientId: String(map.get('trakt_client_id') || ''),
        traktClientSecret: String(map.get('trakt_client_secret') || ''),
        simklClientId: String(map.get('simkl_client_id') || ''),
        simklAccessToken: String(map.get('simkl_access_token') || ''),
        anilistAccessToken: String(map.get('anilist_access_token') || ''),
      },
      settings: {
        subtitleLang: String(map.get('preferred_subtitle_lang_v1') || 'en'),
        autoplay: map.get('auto_play_best') !== false,
        streamIncludeText: String(map.get('stream_include_text_v1') || ''),
        streamExcludeText: String(map.get('stream_exclude_text_v1') || ''),
        defaultLanguage: String(map.get('default_language_v1') || 'en'),
      },
    };
  }

  return obj as TransferPayload;
}

interface FluxStoreContextValue {
  state: FluxStoreState;
  liveError: string | null;
  setLiveError: (msg: string | null) => void;
  addAddon: (addon: StremioAddonConfig) => void;
  toggleAddon: (id: string) => void;
  removeAddon: (id: string) => void;
  moveAddon: (id: string, dir: -1 | 1) => void;
  restoreDefaultAddons: () => void;
  updateAccounts: (patch: Partial<FluxAccounts>) => void;
  updateSettings: (patch: Partial<FluxSettings>) => void;
  toggleLibrary: (item: MediaSummary) => void;
  isInLibrary: (id: string) => boolean;
  toggleWatchlist: (item: MediaSummary) => void;
  isInWatchlist: (id: string) => boolean;
  recordHistory: (entry: HistoryEntry) => void;
  advanceNextUp: (item: MediaSummary, season: number, episode: number, episodes: EpisodeItem[]) => void;
  removeHistory: (id: string, episodeId?: string) => void;
  mergeSyncedLists: (data: { watchlist?: MediaSummary[]; history?: HistoryEntry[] }) => void;
  applyTransferPayload: (payload: TransferPayload) => { importedAddons: number; importedPlugins: number };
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
      const payload = parseAnyImportPayload(rawPayload);
      let importedAddons = 0;
      let importedPlugins = 0;

      updateState((prev) => {
        // Merge addons without duplicates
        const addonMap = new Map<string, StremioAddonConfig>();
        for (const a of prev.addons) addonMap.set(a.manifestUrl || a.id, a);
        if (Array.isArray(payload.addons)) {
          for (const a of payload.addons) {
            if (a && typeof a.baseUrl === 'string' && a.baseUrl) {
              const key = a.manifestUrl || a.baseUrl;
              addonMap.set(key, {
                ...a,
                manifestUrl: a.manifestUrl || `${a.baseUrl.replace(/\/+$/, '')}/manifest.json`,
                enabled: a.enabled !== false,
              });
              importedAddons++;
            }
          }
        }

        const pluginMap = new Map<string, ImportedPluginConfig>();
        for (const p of prev.plugins) pluginMap.set(p.url || p.id, p);
        if (Array.isArray(payload.plugins)) {
          for (const p of payload.plugins) {
            if (p && typeof p.url === 'string' && p.url) {
              pluginMap.set(p.url, p);
              importedPlugins++;
            }
          }
        }

        const nextAccounts = { ...prev.accounts };
        if (payload.accounts && typeof payload.accounts === 'object') {
          for (const [k, v] of Object.entries(payload.accounts)) {
            if (k in nextAccounts && typeof v === 'string' && v.trim() !== '') {
              (nextAccounts as Record<string, string>)[k] = v.trim();
            }
          }
        }

        const nextSettings = {
          ...prev.settings,
          ...(payload.settings && typeof payload.settings === 'object' ? payload.settings : {}),
        };

        const libMap = new Map<string, LibraryEntry>();
        for (const l of prev.library) libMap.set(l.id, l);
        if (Array.isArray(payload.library)) {
          for (const l of payload.library) {
            if (l && l.id && l.title) libMap.set(l.id, { ...l, addedAt: l.addedAt || Date.now() });
          }
        }

        const watchMap = new Map<string, MediaSummary>();
        for (const w of prev.watchlist) watchMap.set(w.id, w);
        if (Array.isArray(payload.watchlist)) {
          for (const w of payload.watchlist) {
            if (w && typeof w === 'object' && w.id && w.title) watchMap.set(w.id, w);
          }
        }

        const histMap = new Map<string, HistoryEntry>();
        for (const h of prev.history) histMap.set(`${h.id}|${h.episodeId || ''}`, h);
        if (Array.isArray(payload.history)) {
          for (const h of payload.history) {
            if (h && h.id && h.title) {
              histMap.set(`${h.id}|${h.episodeId || ''}`, h);
            }
          }
        }
        const mergedHistory = [...histMap.values()]
          .sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0))
          .slice(0, MAX_HISTORY);

        return {
          ...prev,
          addons: [...addonMap.values()],
          plugins: [...pluginMap.values()],
          accounts: nextAccounts,
          settings: nextSettings,
          library: [...libMap.values()],
          watchlist: [...watchMap.values()],
          history: mergedHistory,
        };
      });

      return { importedAddons, importedPlugins };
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
        updateAccounts,
        updateSettings,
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

export function useFluxStore() {
  const ctx = useContext(FluxStoreContext);
  if (!ctx) throw new Error('useFluxStore must be used inside FluxStoreProvider');
  return ctx;
}
