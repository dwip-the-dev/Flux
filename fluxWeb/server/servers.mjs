/**
 * Streaming-server catalog shared with the Flux Android app
 * (FluxServerCatalog.kt, ported from Flick's servers/list.json).
 *
 * Only URL building + metadata live here: every built embed URL is still
 * verified by directSources.mjs before it is shown to the UI, so a dead or
 * XFO-blocked server never appears as a playable source.
 */

export const DEFAULT_MOVIE_URL = '{url}/{type}/{tmdbId}';
export const DEFAULT_TV_URL = '{url}/{type}/{tmdbId}/{season}/{episode}';

const SERVERS = [
  {
    id: 'rive', name: 'Rive', url: 'https://www.rivestream.app',
    movie_url_pattern: '{url}/watch?type=movie&id={tmdbId}',
    tv_url_pattern: '{url}/watch?type=tv&id={tmdbId}&season={season}&episode={episode}',
    scraper_timeout_seconds: 45,
  },
  {
    id: 'vidlink', name: 'VidLink', url: 'https://vidlink.pro',
    movie_url_pattern: '{url}/movie/{tmdbId}?autoplay=true',
    tv_url_pattern: '{url}/tv/{tmdbId}/{season}/{episode}?autoplay=true',
    scraper_timeout_seconds: 45,
  },
  {
    id: 'vidsrc', name: 'VidSrc', url: 'https://vidsrc.sbs',
    movie_url_pattern: '{url}/embed/movie/{tmdbId}?autoplay=true',
    tv_url_pattern: '{url}/embed/tv/{tmdbId}/{season}/{episode}?autoplay=true',
    scraper_timeout_seconds: 45,
  },
  {
    id: 'cinejoy', name: 'CineJoy', url: 'https://cinejoy.to',
    movie_url_pattern: '{url}/watch/{type}/{tmdbId}',
    tv_url_pattern: '{url}/watch/{type}/{tmdbId}/{season}/{episode}',
    movie_alias: 'movie', tv_alias: 'tv', scraper_timeout_seconds: 30,
  },
  { id: 'vidfast', name: 'VidFast', url: 'https://vidfast.vc', scraper_timeout_seconds: 30 },
  { id: 'cinesrc', name: 'CineSrc', url: 'https://cinesrc.st/embed', scraper_timeout_seconds: 30 },
  {
    id: 'cineplay', name: 'CinePlay', url: 'https://www.cineplay.to',
    movie_url_pattern: '{url}/{type}/{tmdbId}?play=true',
    tv_url_pattern: '{url}/{type}/{tmdbId}/{season}/{episode}?play=true',
    scraper_timeout_seconds: 30,
  },
  {
    id: 'screenscape', name: 'ScreenScape', url: 'https://screenscape.me',
    movie_url_pattern: '{url}/embed?tmdb={tmdbId}&type=movie&autoplay=true',
    tv_url_pattern: '{url}/embed?tmdb={tmdbId}&type=tv&s={season}&e={episode}&autoplay=true',
    scraper_timeout_seconds: 45,
  },
  {
    id: 'videasy', name: 'Videasy', url: 'https://player.videasy.to',
    movie_url_pattern: '{url}/{type}/{tmdbId}',
    tv_url_pattern: '{url}/{type}/{tmdbId}/{season}/{episode}',
    scraper_timeout_seconds: 30,
  },
  {
    id: 'sweetfox', name: 'SweetFox', url: 'https://sweetfox.st',
    movie_url_pattern: '{url}/embed/movie/{tmdbId}',
    tv_url_pattern: '{url}/embed/tv/{tmdbId}/{season}/{episode}',
    scraper_timeout_seconds: 45,
  },
];

export function listServers() {
  return SERVERS.map((s) => ({ ...s }));
}

export function getServer(id) {
  return SERVERS.find((s) => s.id === String(id || '').toLowerCase()) || null;
}

export function slugify(title) {
  return String(title || '')
    .normalize('NFKD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '');
}

/** Build the embed URL a scraper should load for the given media. */
export function buildEmbedUrl(server, params) {
  const isTv = ['tv', 'series', 'anime'].includes(String(params.type || '').toLowerCase());
  const custom = isTv ? server.tv_url_pattern : server.movie_url_pattern;
  const pattern = custom && custom.trim()
    ? custom.trim()
    : isTv ? DEFAULT_TV_URL : DEFAULT_MOVIE_URL;
  const typeLabel = isTv
    ? server.tv_alias?.trim() || 'tv'
    : server.movie_alias?.trim() || 'movie';
  const vars = {
    url: String(server.url || '').replace(/\/+$/, ''),
    type: typeLabel,
    tmdbId: String(params.tmdbId || '').trim(),
    imdbId: String(params.imdbId || '').trim(),
    slug: slugify(params.title),
    season: params.season != null ? String(params.season) : '',
    episode: params.episode != null ? String(params.episode) : '',
  };
  const url = pattern.replace(/\{(\w+)\}/g, (_m, key) => vars[key] ?? '');
  if (custom && custom.trim()) return url;
  return url + (url.includes('?') ? '&' : '?') + 'autoplay=true';
}

/** Origins of all built-in servers (used as safe Referer/Origin defaults). */
export function serverOrigins() {
  return [...new Set(SERVERS.map((s) => {
    try { return new URL(s.url).origin; } catch { return s.url; }
  }))];
}
