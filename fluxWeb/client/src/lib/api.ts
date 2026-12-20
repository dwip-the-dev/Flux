import type {
  CastMember,
  DebridCloudItem,
  EpisodeItem,
  FluxAccounts,
  HistoryEntry,
  IntroSkipSegment,
  MediaDetail,
  MediaKind,
  MediaSummary,
  PersonDetail,
  StremioAddonConfig,
  StreamCandidate,
  SubtitleTrack,
  TransferPayload,
} from '../types/flux';

export interface ServerInfo {
  port: number;
  lanIps: string[];
  urls: string[];
  tvUrls?: string[];
  ffmpegAvailable: boolean;
}

// Cinemeta catalogs & metadata live on v3-cinemeta.strem.io
export const CINEMETA_META_BASE = 'https://v3-cinemeta.strem.io';

export const DEFAULT_FLUX_ADDONS: StremioAddonConfig[] = [
  {
    id: 'com.linvo.cinemeta',
    name: 'Cinemeta',
    baseUrl: 'https://v3-cinemeta.strem.io',
    manifestUrl: 'https://v3-cinemeta.strem.io/manifest.json',
    description: 'Official Stremio movies & series catalog, logos, episodes & ratings.',
    enabled: true,
    builtIn: true,
    supportsMeta: true,
    supportsStreams: false,
    catalogs: [
      { type: 'movie', id: 'top', name: 'Trending Movies', supportsSearch: true },
      { type: 'series', id: 'top', name: 'Trending Series', supportsSearch: true },
      { type: 'movie', id: 'imdbRating', name: 'Top Rated Movies' },
      { type: 'series', id: 'imdbRating', name: 'Top Rated Series' },
    ],
  },
  {
    id: 'pw.ers.netflix-catalog',
    name: 'Streaming Catalogs',
    baseUrl: 'https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club',
    manifestUrl: 'https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/manifest.json',
    description: 'Netflix, Prime Video, Disney+, HBO Max & Apple TV+ curated rows.',
    enabled: true,
    builtIn: true,
    supportsMeta: false,
    supportsStreams: false,
    catalogs: [
      { type: 'movie', id: 'nfx', name: 'Netflix Movies' },
      { type: 'series', id: 'nfx', name: 'Netflix Series' },
      { type: 'movie', id: 'amp', name: 'Prime Video' },
      { type: 'movie', id: 'dnp', name: 'Disney+' },
      { type: 'series', id: 'hbm', name: 'HBO Max Series' },
      { type: 'series', id: 'atp', name: 'Apple TV+' },
    ],
  },
  {
    id: 'community.anime.kitsu',
    name: 'Anime Kitsu',
    baseUrl: 'https://anime-kitsu.strem.fun',
    manifestUrl: 'https://anime-kitsu.strem.fun/manifest.json',
    description: 'Trending, top airing & popular anime catalogs + Kitsu metadata.',
    enabled: true,
    builtIn: true,
    supportsMeta: true,
    supportsStreams: false,
    catalogs: [
      { type: 'anime', id: 'kitsu-anime-trending', name: 'Kitsu Trending Anime' },
      { type: 'anime', id: 'kitsu-anime-airing', name: 'Top Airing Anime' },
      { type: 'anime', id: 'kitsu-anime-popular', name: 'Most Popular Anime' },
      { type: 'anime', id: 'kitsu-anime-list', name: 'Kitsu Anime', supportsSearch: true },
    ],
  },
  {
    id: 'com.tmdb.addon',
    name: 'TMDB Catalogs',
    baseUrl: 'https://94c8cb9f702d-tmdb-addon.baby-beamup.club',
    manifestUrl: 'https://94c8cb9f702d-tmdb-addon.baby-beamup.club/manifest.json',
    description: 'The Movie Database trending, latest releases, cast photos & trailers.',
    enabled: true,
    builtIn: true,
    supportsMeta: true,
    supportsStreams: false,
    catalogs: [
      { type: 'movie', id: 'tmdb.trending', name: 'TMDB Trending' },
      { type: 'series', id: 'tmdb.trending', name: 'Trending TV' },
    ],
  },
  {
    id: 'pw.ers.rottentomatoes',
    name: 'Rotten Tomatoes',
    baseUrl: 'https://7a82163c306e-rottentomatoes.baby-beamup.club',
    manifestUrl: 'https://7a82163c306e-rottentomatoes.baby-beamup.club/manifest.json',
    description: 'Certified Fresh movies & Fresh TV picks.',
    enabled: true,
    builtIn: true,
    supportsMeta: false,
    supportsStreams: false,
    catalogs: [
      { type: 'movie', id: 'rtfresh_movie', name: 'RT Certified Fresh' },
      { type: 'series', id: 'rtfresh_series', name: 'RT Fresh Series' },
    ],
  },
  {
    id: 'org.imdbcatalogs',
    name: 'IMDb Catalogs',
    baseUrl: 'https://1fe84bc728af-imdb-catalogs.baby-beamup.club',
    manifestUrl: 'https://1fe84bc728af-imdb-catalogs.baby-beamup.club/manifest.json',
    description: 'Curated IMDb movie & series charts.',
    enabled: true,
    builtIn: true,
    supportsMeta: false,
    supportsStreams: false,
    catalogs: [
      { type: 'movie', id: 'imdb-movie-catalog', name: 'IMDb Popular Movies' },
      { type: 'series', id: 'imdb-series-catalog', name: 'IMDb Popular Series' },
    ],
  },
  {
    id: 'com.stremio.torrentio.addon',
    name: 'Torrentio',
    baseUrl: 'https://torrentio.strem.fun',
    manifestUrl: 'https://torrentio.strem.fun/manifest.json',
    description: 'Stremio torrent & debrid streams (works with Real-Debrid, TorBox, AllDebrid, Premiumize or TorrServe).',
    enabled: true,
    builtIn: false,
    supportsMeta: false,
    supportsStreams: true,
    catalogs: [],
  },
];

export const SUGGESTED_ADDONS = [
  {
    name: 'Torrentio',
    description: 'Popular Stremio torrent & debrid stream addon.',
    manifestUrl: 'https://torrentio.strem.fun/manifest.json',
  },
  {
    name: 'Comet',
    description: 'Fast ElfHosted Stremio torrent & debrid stream indexer.',
    manifestUrl: 'https://comet.elfhosted.com/manifest.json',
  },
  {
    name: 'MediaFusion',
    description: 'Multi-indexer torrent, regional & debrid stream addon.',
    manifestUrl: 'https://mediafusion.elfhosted.com/manifest.json',
  },
  {
    name: 'Top Seeded',
    description: 'Most popular streamed movies, series & anime right now.',
    manifestUrl: 'https://torrent-catalogs.strem.fun/manifest.json',
  },
  {
    name: 'MCU Chronology',
    description: 'Complete Marvel Cinematic Universe movies & series in order.',
    manifestUrl: 'https://0f9587522331-mcu-timeline-stremio-addon.baby-beamup.club/manifest.json',
  },
  {
    name: 'MUBI Cinema',
    description: 'Curated international, festival & auteur cinema catalog.',
    manifestUrl: 'https://mubi2stremio.adiba.ro/manifest.json',
  },
];

/**
 * Strips HTML markup & decodes common HTML entities returned by addons like MUBI.
 */
export function cleanText(raw: unknown): string | undefined {
  if (typeof raw !== 'string') return undefined;
  const trimmed = raw.trim();
  if (!trimmed) return undefined;
  const stripped = trimmed
    .replace(/<br\s*\/?>/gi, ' ')
    .replace(/<\/p>/gi, ' · ')
    .replace(/<[^>]+>/g, '')
    .replace(/&amp;/g, '&')
    .replace(/&quot;/g, '"')
    .replace(/&#39;|&apos;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&nbsp;/g, ' ')
    .replace(/\s+/g, ' ')
    .replace(/^(?:\s*·\s*)+|(?:\s*·\s*)+$/g, '')
    .trim();
  return stripped || undefined;
}

/**
 * Fast artwork resolution: load HTTPS URLs directly in the browser (CDN + HTTP/2 + disk cache),
 * and only route cleartext HTTP URLs through `/api/img` to avoid mixed-content blocks.
 */
export function directOrProxyImgUrl(url?: string): string | undefined {
  if (!url) return undefined;
  const clean = url.trim();
  if (/^https:\/\//i.test(clean)) return clean;
  if (/^http:\/\//i.test(clean)) return `/api/img?url=${encodeURIComponent(clean)}`;
  return undefined;
}

export function metahubFallbackUrl(
  id: string,
  imdbId?: string,
  kind: 'poster' | 'background' | 'logo' = 'poster'
): string | undefined {
  const tt = imdbId?.startsWith('tt') ? imdbId : id.startsWith('tt') ? id : '';
  if (!tt) return undefined;
  const size = kind === 'background' ? 'medium' : 'medium';
  return `https://images.metahub.space/${kind}/${size}/${tt}/img`;
}

export function proxyImgUrl(url?: string): string | undefined {
  if (!url || !/^https?:\/\//i.test(url)) return undefined;
  return `/api/img?url=${encodeURIComponent(url)}`;
}

export function proxyStreamUrl(url: string, headers?: Record<string, string>): string {
  const h =
    headers && Object.keys(headers).length > 0
      ? `&headers=${encodeURIComponent(JSON.stringify(headers))}`
      : '';
  return `/api/stream?url=${encodeURIComponent(url)}${h}`;
}

async function fetchJson<T>(url: string, init?: RequestInit): Promise<T> {
  const res = await fetch(url, init);
  const text = await res.text();
  let data: unknown = {};
  try {
    data = text ? JSON.parse(text) : {};
  } catch {
    throw new Error(`Invalid server response (${res.status})`);
  }
  if (!res.ok) {
    const errObj = data as { error?: string };
    throw new Error(errObj?.error || `Request failed (${res.status})`);
  }
  return data as T;
}

export function normalizeMetaItem(
  raw: Record<string, unknown>,
  fallbackType: MediaKind = 'movie'
): MediaSummary | null {
  const id = typeof raw.id === 'string' ? raw.id.trim() : '';
  const title =
    (typeof raw.name === 'string' && cleanText(raw.name)) ||
    (typeof raw.title === 'string' && cleanText(raw.title)) ||
    '';
  if (!id || !title) return null;
  const rawType = typeof raw.type === 'string' ? raw.type.toLowerCase() : fallbackType;
  const type: MediaKind =
    rawType === 'anime'
      ? 'anime'
      : rawType === 'series' || rawType === 'tv'
        ? 'series'
        : 'movie';
  const year =
    typeof raw.releaseInfo === 'string'
      ? raw.releaseInfo
      : typeof raw.releaseInfo === 'number'
        ? String(raw.releaseInfo)
        : typeof raw.year === 'number' || typeof raw.year === 'string'
          ? String(raw.year)
          : undefined;
  const rating =
    raw.imdbRating !== undefined && raw.imdbRating !== null && String(raw.imdbRating).trim() !== ''
      ? String(raw.imdbRating)
      : undefined;
  const imdbId =
    typeof raw.imdb_id === 'string' && raw.imdb_id.startsWith('tt')
      ? raw.imdb_id
      : id.startsWith('tt')
        ? id
        : undefined;

  return {
    id,
    type,
    title,
    poster: typeof raw.poster === 'string' ? raw.poster : metahubFallbackUrl(id, imdbId, 'poster'),
    backdrop:
      typeof raw.background === 'string'
        ? raw.background
        : metahubFallbackUrl(id, imdbId, 'background'),
    logo: typeof raw.logo === 'string' ? raw.logo : metahubFallbackUrl(id, imdbId, 'logo'),
    year,
    rating,
    overview: cleanText(raw.description),
    genres: Array.isArray(raw.genres)
      ? raw.genres.filter((g): g is string => typeof g === 'string')
      : undefined,
    imdbId,
  };
}

export async function getServerInfo(): Promise<ServerInfo> {
  return fetchJson<ServerInfo>('/api/server-info');
}

export async function initTransferSession(): Promise<{ id: string; expiresAt: number }> {
  return fetchJson('/api/transfer/init', { method: 'POST' });
}

export async function pollTransferSession(
  id: string
): Promise<{ status: 'waiting' | 'ready' | 'expired' | 'invalid'; payload?: TransferPayload }> {
  const res = await fetch(`/api/transfer/${encodeURIComponent(id)}`);
  if (res.status === 404) return { status: 'expired' };
  return res.json();
}

export async function fetchAddonManifest(rawUrl: string): Promise<StremioAddonConfig> {
  const { manifestUrl, manifest } = await fetchJson<{
    manifestUrl: string;
    manifest: Record<string, unknown>;
  }>(`/api/addon/manifest?url=${encodeURIComponent(rawUrl)}`);

  const id = typeof manifest.id === 'string' ? manifest.id : manifestUrl;
  const name = typeof manifest.name === 'string' ? manifest.name : 'Stremio Addon';
  const description = cleanText(manifest.description) || '';
  const logo = typeof manifest.logo === 'string' ? manifest.logo : null;
  const resources = Array.isArray(manifest.resources) ? manifest.resources : [];
  const resNames = resources.map((r) => (typeof r === 'string' ? r : (r as { name?: string })?.name));

  const catalogs = Array.isArray(manifest.catalogs)
    ? manifest.catalogs
        .map((c) => {
          const obj = c as Record<string, unknown>;
          const extra = Array.isArray(obj.extra) ? obj.extra : [];
          const supportsSearch = extra.some((e) => (e as { name?: string })?.name === 'search');
          if (typeof obj.type !== 'string' || typeof obj.id !== 'string') return null;
          return {
            type: obj.type,
            id: obj.id,
            name: typeof obj.name === 'string' && obj.name ? obj.name : obj.id,
            supportsSearch,
          };
        })
        .filter((x): x is NonNullable<typeof x> => x !== null)
    : [];

  return {
    id,
    name,
    baseUrl: manifestUrl.replace(/\/manifest\.json(\?.*)?$/i, ''),
    manifestUrl,
    description,
    logo,
    enabled: true,
    supportsMeta: resNames.includes('meta'),
    supportsStreams: resNames.includes('stream'),
    supportsSubtitles: resNames.includes('subtitles'),
    catalogs,
  };
}

export async function fetchCatalog(
  baseUrl: string,
  type: MediaKind | string,
  catalogId: string,
  options?: { search?: string; skip?: number }
): Promise<MediaSummary[]> {
  const params = new URLSearchParams({
    baseUrl,
    type,
    id: catalogId,
  });
  if (options?.search) params.set('search', options.search);
  if (options?.skip) params.set('skip', String(options.skip));

  const data = await fetchJson<{ metas?: Record<string, unknown>[] }>(
    `/api/addon/catalog?${params.toString()}`
  );
  const metas = Array.isArray(data.metas) ? data.metas : [];
  const fallback: MediaKind = type === 'anime' ? 'anime' : type === 'series' ? 'series' : 'movie';
  return metas
    .map((m) => normalizeMetaItem(m, fallback))
    .filter((x): x is MediaSummary => x !== null);
}

export async function fetchMetaDetail(
  type: MediaKind,
  id: string,
  addons: StremioAddonConfig[] = []
): Promise<MediaDetail> {
  const metaType = type === 'anime' && id.startsWith('kitsu:') ? 'anime' : type === 'anime' ? 'series' : type;
  const metaBase =
    id.startsWith('kitsu:')
      ? 'https://anime-kitsu.strem.fun'
      : addons.find((a) => a.enabled && a.supportsMeta && a.id === 'com.linvo.cinemeta')?.baseUrl ||
        CINEMETA_META_BASE;

  const params = new URLSearchParams({ baseUrl: metaBase, type: metaType, id });
  const data = await fetchJson<{ meta?: Record<string, unknown> }>(`/api/addon/meta?${params.toString()}`);
  const meta = data.meta || {};
  const base = normalizeMetaItem(meta, type) || {
    id,
    type,
    title: id,
  };

  const videos: EpisodeItem[] = Array.isArray(meta.videos)
    ? meta.videos
        .map((v): EpisodeItem | null => {
          const obj = v as Record<string, unknown>;
          const vid = typeof obj.id === 'string' ? obj.id : '';
          if (!vid) return null;
          return {
            id: vid,
            title:
              (typeof obj.title === 'string' && cleanText(obj.title)) ||
              (typeof obj.name === 'string' && cleanText(obj.name)) ||
              `Episode ${obj.episode ?? ''}`,
            season: Number(obj.season ?? 0),
            episode: Number(obj.episode ?? obj.number ?? 0),
            overview: cleanText(obj.overview),
            thumbnail: typeof obj.thumbnail === 'string' ? obj.thumbnail : undefined,
            released: typeof obj.released === 'string' ? obj.released : undefined,
          };
        })
        .filter((x): x is EpisodeItem => x !== null)
    : [];

  const creditsCast = Array.isArray(meta.credits_cast)
    ? meta.credits_cast
        .map((c): CastMember | null => {
          const obj = c as Record<string, unknown>;
          const name = typeof obj.name === 'string' ? obj.name.trim() : '';
          if (!name) return null;
          return {
            name,
            role: typeof obj.character === 'string' ? obj.character.trim() : undefined,
          };
        })
        .filter((x): x is CastMember => x !== null)
    : [];

  const cast: CastMember[] | undefined =
    creditsCast.length > 0
      ? creditsCast
      : Array.isArray(meta.cast)
        ? meta.cast
            .filter((c): c is string => typeof c === 'string' && c.trim().length > 0)
            .map((name) => ({ name: name.trim() }))
        : undefined;

  return {
    ...base,
    runtime: typeof meta.runtime === 'string' ? meta.runtime : undefined,
    moviedbId:
      meta.moviedb_id !== undefined && meta.moviedb_id !== null
        ? String(meta.moviedb_id)
        : undefined,
    cast,
    director: Array.isArray(meta.director)
      ? meta.director.filter((d): d is string => typeof d === 'string')
      : undefined,
    videos,
  };
}

export async function enrichCastMembers(params: {
  cast: CastMember[];
  imdbId?: string;
  moviedbId?: string;
  mediaType?: string;
  tmdbKey?: string;
}): Promise<CastMember[]> {
  if (!params.cast?.length && !params.imdbId && !params.moviedbId) return [];
  const res = await fetchJson<{ cast: CastMember[] }>('/api/cast/enrich', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
  return Array.isArray(res.cast) ? res.cast : params.cast;
}

export async function fetchIntroSkipSegments(params: {
  imdbId?: string;
  season?: number;
  episode?: number;
}): Promise<IntroSkipSegment[]> {
  if (!params.imdbId) return [];
  const q = new URLSearchParams({ imdbId: params.imdbId });
  if (params.season != null && params.episode != null) {
    q.set('season', String(params.season));
    q.set('episode', String(params.episode));
  }
  try {
    const raw = await fetchJson<Record<string, Record<string, number>>>(`/api/introskip?${q.toString()}`);
    const out: IntroSkipSegment[] = [];
    const defs: Array<[string, IntroSkipSegment['kind'], string]> = [
      ['intro', 'intro', 'Skip Intro'],
      ['recap', 'recap', 'Skip Recap'],
      ['outro', 'outro', 'Skip Credits'],
      ['post_credits', 'post_credits', 'Skip Post-Credits'],
    ];
    for (const [key, kind, label] of defs) {
      const obj = raw?.[key];
      if (!obj) continue;
      const startSec =
        typeof obj.start_ms === 'number'
          ? obj.start_ms / 1000
          : typeof obj.start_sec === 'number'
            ? obj.start_sec
            : -1;
      const endSec =
        typeof obj.end_ms === 'number'
          ? obj.end_ms / 1000
          : typeof obj.end_sec === 'number'
            ? obj.end_sec
            : -1;
      if (startSec >= 0 && endSec > startSec) {
        out.push({ kind, startSec, endSec, label });
      }
    }
    return out;
  } catch {
    return [];
  }
}

export async function fetchDirectStreams(params: {
  imdbId?: string;
  moviedbId?: string;
  type: MediaKind;
  season?: number;
  episode?: number;
}): Promise<StreamCandidate[]> {
  const res = await fetchJson<{ streams: StreamCandidate[] }>('/api/direct/streams', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
  return Array.isArray(res.streams) ? res.streams : [];
}

export async function fetchPersonDetail(name: string, tmdbKey = ''): Promise<PersonDetail> {
  const params = new URLSearchParams({ name });
  if (tmdbKey) params.set('tmdbKey', tmdbKey);
  return fetchJson<PersonDetail>(`/api/person?${params.toString()}`);
}

export async function fetchStreams(
  addons: StremioAddonConfig[],
  type: MediaKind,
  id: string
): Promise<{ streams: StreamCandidate[]; errors: Array<{ addonName: string; error: string }> }> {
  const streamAddons = addons.filter((a) => a.enabled && a.supportsStreams);
  if (streamAddons.length === 0) return { streams: [], errors: [] };
  const streamType = type === 'anime' && !id.startsWith('kitsu:') ? 'series' : type;
  const data = await fetchJson<{
    results: Array<{
      addonId: string;
      addonName: string;
      streams: StreamCandidate[];
      error: string | null;
    }>;
  }>('/api/addon/streams', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ addons: streamAddons, type: streamType, id }),
  });

  const streams: StreamCandidate[] = [];
  const errors: Array<{ addonName: string; error: string }> = [];
  for (const r of data.results || []) {
    if (r.error) {
      errors.push({ addonName: r.addonName, error: r.error });
    }
    for (const s of r.streams || []) {
      streams.push({
        ...s,
        addonId: r.addonId,
        addonName: r.addonName,
      });
    }
  }
  return { streams, errors };
}

export async function fetchSubtitles(
  addons: StremioAddonConfig[],
  type: MediaKind,
  id: string
): Promise<SubtitleTrack[]> {
  const subAddons = addons.filter((a) => a.enabled && a.supportsSubtitles);
  if (subAddons.length === 0) return [];
  const data = await fetchJson<{ subtitles: SubtitleTrack[] }>('/api/addon/subtitles', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ addons: subAddons, type: type === 'anime' ? 'series' : type, id }),
  });
  return Array.isArray(data.subtitles) ? data.subtitles : [];
}

export async function resolveDebridTorrent(params: {
  infoHash?: string;
  url?: string;
  title?: string;
  fileIdx?: number;
  trackers?: string[];
  debrid: Partial<FluxAccounts>;
}): Promise<{ url: string; provider: string }> {
  return fetchJson('/api/debrid/resolve', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}

export async function startFfmpegHls(params: {
  url: string;
  headers?: Record<string, string>;
  startSec?: number;
  mode?: 'remux' | 'transcode';
}): Promise<{ sessionId: string; playlistUrl: string; mode: string }> {
  return fetchJson('/api/hls/start', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}

export async function stopFfmpegHls(sessionId: string): Promise<void> {
  await fetch(`/api/hls/${encodeURIComponent(sessionId)}/stop`, { method: 'POST' }).catch(() => {});
}

// ---------- Integrations: Trakt, Simkl, AniList, MDBList, Debrid Cloud ----------

export async function resolveStreamflixNative(params: {
  tmdbId?: string;
  type: MediaKind;
  season?: number;
  episode?: number;
  title?: string;
  year?: string;
  imdbId?: string;
  sourceId?: string;
}): Promise<{
  id: string; name: string; kind: string; url: string;
  headers?: Record<string, string>;
  subtitles?: Array<{ label: string; file: string }>;
} | null> {
  try {
    const res = await fetchJson<{ stream?: {
      id: string; name: string; kind: string; url: string;
      headers?: Record<string, string>;
      subtitles?: Array<{ label: string; file: string }>;
    } }>('/api/streamflix/resolve', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(params),
    });
    return res.stream || null;
  } catch {
    return null;
  }
}

export async function resolveProviderStreams(provider: string, params: {
  title?: string; year?: string; season?: number; episode?: number;
}): Promise<Array<{
  name: string; url: string; kind: string; headers?: Record<string, string>;
  subtitles?: Array<{ label: string; file: string }>;
}>> {
  try {
    const res = await fetchJson<{ streams?: Array<{
      name: string; url: string; kind: string; headers?: Record<string, string>;
      subtitles?: Array<{ label: string; file: string }>;
    }> }>('/api/providers/resolve', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ ...params, provider }),
    });
    return Array.isArray(res.streams) ? res.streams : [];
  } catch {
    return [];
  }
}

export async function listEmbedServers(): Promise<Array<{ id: string; name: string; url: string }>> {
  try {
    const res = await fetchJson<{ servers: Array<{ id: string; name: string; url: string }> }>('/api/servers');
    return res.servers || [];
  } catch {
    return [];
  }
}

export async function buildServerEmbedUrl(serverId: string, params: {
  type: MediaKind; tmdbId: string; imdbId?: string; season?: number; episode?: number; title?: string;
}): Promise<string | null> {
  try {
    const res = await fetchJson<{ url?: string }>('/api/servers/embed', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ ...params, serverId }),
    });
    return res.url || null;
  } catch {
    return null;
  }
}

export async function traktStartDeviceAuth(clientId: string): Promise<{
  device_code: string;
  user_code: string;
  verification_url: string;
  expires_in: number;
  interval: number;
}> {
  return fetchJson('/api/trakt/device/code', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ clientId }),
  });
}

export async function traktPollDeviceAuth(params: {
  clientId: string;
  clientSecret?: string;
  code: string;
}): Promise<{
  status: string;
  accessToken?: string;
  refreshToken?: string;
  username?: string;
}> {
  return fetchJson('/api/trakt/device/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}

export async function traktSyncNow(params: {
  clientId: string;
  accessToken: string;
}): Promise<{
  username: string;
  watchlist: MediaSummary[];
  history: HistoryEntry[];
  watchedIds: string[];
}> {
  return fetchJson('/api/trakt/sync', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}

export async function traktSyncWatchlistItem(params: {
  clientId: string;
  accessToken: string;
  item: MediaSummary;
  add: boolean;
}): Promise<void> {
  await fetchJson('/api/trakt/watchlist', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}

export async function traktScrobble(params: {
  clientId: string;
  accessToken: string;
  action: 'start' | 'pause' | 'stop';
  type: MediaKind;
  imdbId: string;
  season?: number;
  episode?: number;
  progress: number;
}): Promise<void> {
  await fetch('/api/trakt/scrobble', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  }).catch(() => {});
}

export async function simklStartPinAuth(clientId: string): Promise<{
  user_code: string;
  verification_url: string;
  expires_in: number;
  interval: number;
}> {
  return fetchJson('/api/simkl/pin', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ clientId }),
  });
}

export async function simklPollPinAuth(params: {
  clientId: string;
  userCode: string;
}): Promise<{ status: string; accessToken?: string }> {
  return fetchJson('/api/simkl/pin/poll', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}

export async function simklSyncNow(params: {
  clientId: string;
  accessToken: string;
}): Promise<{ watchlist: MediaSummary[] }> {
  return fetchJson('/api/simkl/sync', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}

export async function simklScrobble(params: {
  clientId: string;
  accessToken: string;
  action: 'start' | 'pause' | 'stop';
  type: MediaKind;
  imdbId: string;
  season?: number;
  episode?: number;
  progress: number;
}): Promise<void> {
  await fetch('/api/simkl/scrobble', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  }).catch(() => {});
}

export async function anilistSyncNow(accessToken: string): Promise<{
  username: string;
  watchlist: MediaSummary[];
}> {
  return fetchJson('/api/anilist/sync', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ accessToken }),
  });
}

export async function fetchMdblistList(params: {
  listIdOrUrl: string;
  apiKey?: string;
}): Promise<{ items: MediaSummary[] }> {
  return fetchJson('/api/mdblist/list', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}

export async function fetchDebridCloud(debrid: Partial<FluxAccounts>): Promise<DebridCloudItem[]> {
  const res = await fetchJson<{ items: DebridCloudItem[] }>('/api/debrid/cloud', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ debrid }),
  });
  return Array.isArray(res.items) ? res.items : [];
}

export async function unrestrictDebridCloud(params: {
  item: DebridCloudItem;
  debrid: Partial<FluxAccounts>;
}): Promise<{ url: string; provider: string }> {
  return fetchJson('/api/debrid/unrestrict', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
}
