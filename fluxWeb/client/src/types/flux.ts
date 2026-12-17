export type MediaKind = 'movie' | 'series' | 'anime';

export interface StremioCatalogRef {
  type: string;
  id: string;
  name: string;
  supportsSearch?: boolean;
}

export interface StremioAddonConfig {
  id: string;
  name: string;
  baseUrl: string;
  manifestUrl: string;
  description?: string;
  logo?: string | null;
  enabled: boolean;
  builtIn?: boolean;
  supportsMeta?: boolean;
  supportsStreams?: boolean;
  supportsSubtitles?: boolean;
  catalogs?: StremioCatalogRef[];
}

export interface ImportedPluginConfig {
  id: string;
  name: string;
  kind: 'nuvio' | 'cloudstream';
  repoName?: string;
  url: string;
  enabled: boolean;
  description?: string;
}

export interface FluxAccounts {
  realDebridKey: string;
  torBoxKey: string;
  allDebridKey: string;
  premiumizeKey: string;
  torrServeUrl: string;
  tmdbApiKey: string;
  subdlApiKey: string;
  mdblistApiKey: string;
  traktUsername: string;
  traktAccessToken: string;
  traktRefreshToken: string;
  traktClientId: string;
  traktClientSecret: string;
  simklClientId: string;
  simklAccessToken: string;
  anilistAccessToken: string;
}

export interface FluxSettings {
  subtitleLang: string;
  subtitleFontSizePx: number;
  autoplay: boolean;
  preferFfmpegTranscode: boolean;
  streamIncludeText: string;
  streamExcludeText: string;
  defaultLanguage: string;
}

export interface MediaSummary {
  id: string;
  type: MediaKind;
  title: string;
  poster?: string;
  backdrop?: string;
  logo?: string;
  year?: string;
  rating?: string;
  overview?: string;
  genres?: string[];
  imdbId?: string;
}

export interface EpisodeItem {
  id: string;
  title: string;
  season: number;
  episode: number;
  overview?: string;
  thumbnail?: string;
  released?: string;
}

export interface CastMember {
  name: string;
  role?: string;
  photo?: string;
}

export interface MediaDetail extends MediaSummary {
  runtime?: string;
  moviedbId?: string;
  cast?: CastMember[];
  director?: string[];
  videos?: EpisodeItem[];
}

export interface PersonCreditItem extends MediaSummary {
  character?: string;
  releaseDate?: string;
}

export interface PersonDetail {
  name: string;
  photo?: string;
  birthdayLine?: string;
  birthPlace?: string;
  knownFor?: string;
  biography?: string;
  popularCredits: PersonCreditItem[];
  latestCredits: PersonCreditItem[];
}

export interface LibraryEntry extends MediaSummary {
  addedAt: number;
}

export interface PersistedStreamRef {
  streamTitle: string;
  url?: string;
  embedUrl?: string;
  headers?: Record<string, string>;
  notWebReady?: boolean;
}

export interface HistoryEntry {
  id: string;
  imdbId?: string;
  type: MediaKind;
  title: string;
  poster?: string;
  backdrop?: string;
  episodeId?: string;
  episodeLabel?: string;
  season?: number;
  episode?: number;
  episodeTitle?: string;
  isNextUp?: boolean;
  positionSec: number;
  durationSec: number;
  updatedAt: number;
  lastStream?: PersistedStreamRef;
}

export interface StreamCandidate {
  addonId?: string;
  addonName?: string;
  name?: string;
  title?: string;
  description?: string;
  url?: string;
  embedUrl?: string;
  externalUrl?: string;
  infoHash?: string;
  fileIdx?: number;
  sources?: string[];
  behaviorHints?: {
    proxyHeaders?: { request?: Record<string, string> };
    notWebReady?: boolean;
    filename?: string;
    bingeGroup?: string;
  };
}

export interface SubtitleTrack {
  id?: string;
  url: string;
  lang: string;
  addonName?: string;
}

export interface IntroSkipSegment {
  kind: 'intro' | 'recap' | 'outro' | 'post_credits';
  startSec: number;
  endSec: number;
  label: string;
}

export interface PlayerTarget {
  media: MediaSummary;
  episodeId?: string;
  episodeLabel?: string;
  season?: number;
  episode?: number;
  episodes?: EpisodeItem[];
  resumeSec?: number;
  startOver?: boolean;
  streamTitle: string;
  url?: string;
  embedUrl?: string;
  infoHash?: string;
  fileIdx?: number;
  trackers?: string[];
  headers?: Record<string, string>;
  notWebReady?: boolean;
  subtitles?: SubtitleTrack[];
}

export interface DebridCloudItem {
  id: string;
  provider: string;
  filename: string;
  sizeBytes: number;
  url?: string;
  torrentId?: number | string;
  fileId?: number | string;
  rawLink?: string;
  createdAt?: string;
}
export interface TransferPayload {
  v?: number;
  sentAt?: number;
  addons?: StremioAddonConfig[];
  plugins?: ImportedPluginConfig[];
  accounts?: Partial<FluxAccounts>;
  settings?: Partial<FluxSettings>;
  library?: LibraryEntry[];
  watchlist?: MediaSummary[];
  history?: HistoryEntry[];
}

export interface FluxStoreState {
  schema: number;
  addons: StremioAddonConfig[];
  plugins: ImportedPluginConfig[];
  accounts: FluxAccounts;
  settings: FluxSettings;
  library: LibraryEntry[];
  watchlist: MediaSummary[];
  history: HistoryEntry[];
}
