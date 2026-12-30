import type {
  CustomListConfig,
  FavoritePin,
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
import { parseAnyImportPayload } from './parseImportPayload';

const MAX_HISTORY = 500;

export interface TransferCounts {
  importedAddons: number;
  importedPlugins: number;
  importedWatched: number;
  importedWatchlist: number;
  importedHistory: number;
  importedCustomLists: number;
}

export function applyTransferPayloadToState(
  prev: FluxStoreState,
  rawPayload: TransferPayload
): { next: FluxStoreState; counts: TransferCounts } {
  const payload = parseAnyImportPayload(rawPayload);
  let importedAddons = 0;
  let importedPlugins = 0;
  let importedWatched = 0;
  let importedWatchlist = 0;
  let importedHistory = 0;
  let importedCustomLists = 0;

  // Merge addons without duplicates
  const addonMap = new Map<string, StremioAddonConfig>();
  for (const a of prev.addons) addonMap.set(a.manifestUrl || a.id, a);
  if (Array.isArray(payload.addons)) {
    for (const a of payload.addons) {
      if (a && typeof a.baseUrl === 'string' && a.baseUrl) {
        const key = a.manifestUrl || a.baseUrl;
        addonMap.set(key, {
          ...a,
          manifestUrl:
            a.manifestUrl ||
            `${a.baseUrl.replace(/\/+$/, '')}/manifest.json${typeof a.querySuffix === 'string' ? a.querySuffix : ''}`,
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

  const nextProviderUrls: ProviderUrlsConfig = { ...prev.providerUrls };
  if (payload.providerUrls && typeof payload.providerUrls === 'object') {
    for (const [k, v] of Object.entries(payload.providerUrls)) {
      if (typeof v === 'string' && v.trim() !== '') {
        (nextProviderUrls as Record<string, string>)[k] = v.trim();
      }
    }
  }

  const siteMap = new Map<string, GenericSiteEntry>();
  for (const s of prev.genericSites) siteMap.set(s.url, s);
  if (Array.isArray(payload.genericSites)) {
    for (const s of payload.genericSites) {
      if (s && typeof s.url === 'string' && s.url.trim()) {
        siteMap.set(s.url.trim(), { name: String(s.name || s.url), url: s.url.trim() });
      }
    }
  }

  const customListMap = new Map<string, CustomListConfig>();
  for (const c of prev.customLists) customListMap.set(c.id || c.urlOrSlug, c);
  if (Array.isArray(payload.customLists)) {
    for (const c of payload.customLists) {
      if (c && c.urlOrSlug) {
        customListMap.set(c.id || c.urlOrSlug, c);
        importedCustomLists++;
      }
    }
  }

  const smartMap = new Map<string, Record<string, unknown>>();
  for (const sp of prev.smartPlaylists) smartMap.set(String(sp.name || ''), sp);
  if (Array.isArray(payload.smartPlaylists)) {
    for (const sp of payload.smartPlaylists) {
      if (sp && typeof sp === 'object' && typeof sp.name === 'string' && sp.name.trim()) {
        smartMap.set(sp.name.trim(), sp);
        importedCustomLists++;
      }
    }
  }

  const pinMap = new Map<string, FavoritePin>();
  for (const pin of prev.favoritePins) pinMap.set(`${pin.type}:${pin.value}`, pin);
  if (Array.isArray(payload.favoritePins)) {
    for (const pin of payload.favoritePins) {
      if (pin && pin.type && pin.value) pinMap.set(`${pin.type}:${pin.value}`, pin);
    }
  }

  const subscribed = new Set<string>(prev.subscribedSeriesKeys);
  if (Array.isArray(payload.subscribedSeriesKeys)) {
    for (const k of payload.subscribedSeriesKeys) if (typeof k === 'string' && k) subscribed.add(k);
  }
  const shuffled = new Set<string>(prev.shuffleSeriesKeys);
  if (Array.isArray(payload.shuffleSeriesKeys)) {
    for (const k of payload.shuffleSeriesKeys) if (typeof k === 'string' && k) shuffled.add(k);
  }
  const dismissedCw = new Set<string>(prev.dismissedContinueWatchingKeys);
  if (Array.isArray(payload.dismissedContinueWatchingKeys)) {
    for (const k of payload.dismissedContinueWatchingKeys) if (typeof k === 'string' && k) dismissedCw.add(k);
  }

  const watchedIdSet = new Set<string>(prev.watchedIds);
  if (Array.isArray(payload.watchedIds)) {
    for (const id of payload.watchedIds) {
      if (typeof id === 'string' && id) {
        watchedIdSet.add(id);
        importedWatched++;
      }
    }
  }

  const nextWatchedEpisodes: Record<string, string[]> = { ...prev.watchedEpisodes };
  if (payload.watchedEpisodes && typeof payload.watchedEpisodes === 'object') {
    for (const [seriesId, eps] of Object.entries(payload.watchedEpisodes)) {
      if (!Array.isArray(eps)) continue;
      const merged = new Set<string>([...(nextWatchedEpisodes[seriesId] || []), ...eps.filter((x) => typeof x === 'string')]);
      nextWatchedEpisodes[seriesId] = [...merged];
    }
  }

  const watchedRecMap = new Map<string, WatchedRecord>();
  for (const r of prev.watchedRecords) {
    const key = r.item?.imdbId || r.item?.id;
    if (key) watchedRecMap.set(key, r);
  }
  if (Array.isArray(payload.watchedRecords)) {
    for (const r of payload.watchedRecords) {
      const key = r?.item?.imdbId || r?.item?.id;
      if (key && r.item?.title) {
        watchedRecMap.set(key, r);
      }
    }
  }
  if (watchedRecMap.size > 0 && importedWatched === 0) {
    importedWatched = watchedRecMap.size;
  }

  const nextRatings: Record<string, number> = { ...prev.userRatings };
  if (payload.userRatings && typeof payload.userRatings === 'object') {
    for (const [k, v] of Object.entries(payload.userRatings)) {
      if (typeof v === 'number' && Number.isFinite(v) && v > 0) {
        nextRatings[k] = v;
      }
    }
  }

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
      if (w && typeof w === 'object' && w.id && w.title) {
        watchMap.set(w.id, w);
        importedWatchlist++;
      }
    }
  }

  const histMap = new Map<string, HistoryEntry>();
  for (const h of prev.history) histMap.set(`${h.id}|${h.episodeId || ''}`, h);
  if (Array.isArray(payload.history)) {
    for (const h of payload.history) {
      if (h && h.id && h.title) {
        histMap.set(`${h.id}|${h.episodeId || ''}`, h);
        importedHistory++;
      }
    }
  }
  const mergedHistory = [...histMap.values()]
    .sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0))
    .slice(0, MAX_HISTORY);

  const next: FluxStoreState = {
    ...prev,
    addons: [...addonMap.values()],
    plugins: [...pluginMap.values()],
    accounts: nextAccounts,
    settings: nextSettings,
    providerUrls: nextProviderUrls,
    genericSites: [...siteMap.values()],
    customLists: [...customListMap.values()],
    smartPlaylists: [...smartMap.values()],
    favoritePins: [...pinMap.values()],
    subscribedSeriesKeys: [...subscribed],
    shuffleSeriesKeys: [...shuffled],
    dismissedContinueWatchingKeys: [...dismissedCw],
    watchedIds: [...watchedIdSet],
    watchedEpisodes: nextWatchedEpisodes,
    watchedRecords: [...watchedRecMap.values()],
    userRatings: nextRatings,
    library: [...libMap.values()],
    watchlist: [...watchMap.values()],
    history: mergedHistory,
  };

  return {
    next,
    counts: {
      importedAddons,
      importedPlugins,
      importedWatched,
      importedWatchlist,
      importedHistory,
      importedCustomLists,
    },
  };
}
