const TRAKT_API = 'https://api.trakt.tv';
const SIMKL_API = 'https://api.simkl.com';
const ANILIST_API = 'https://graphql.anilist.co';
const MDBLIST_API = 'https://api.mdblist.com';

async function apiJson(url, { method = 'GET', headers = {}, body, timeoutMs = 12_000 } = {}) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      method,
      signal: ctrl.signal,
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
        'User-Agent': 'FluxWeb/1.0',
        ...headers,
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    const text = await res.text();
    let json = null;
    try {
      json = text ? JSON.parse(text) : {};
    } catch {
      json = { raw: text };
    }
    return { ok: res.ok, status: res.status, data: json };
  } finally {
    clearTimeout(timer);
  }
}

function traktHeaders(clientId, accessToken) {
  const h = {
    'trakt-api-version': '2',
    'trakt-api-key': String(clientId || '').trim(),
  };
  if (accessToken) h.Authorization = `Bearer ${String(accessToken).trim()}`;
  return h;
}

function simklHeaders(clientId, accessToken) {
  const h = {
    'simkl-api-key': String(clientId || '').trim(),
  };
  if (accessToken) h.Authorization = `Bearer ${String(accessToken).trim()}`;
  return h;
}

function metahubPoster(imdbId) {
  return imdbId && imdbId.startsWith('tt')
    ? `https://images.metahub.space/poster/medium/${imdbId}/img`
    : undefined;
}

function metahubBackdrop(imdbId) {
  return imdbId && imdbId.startsWith('tt')
    ? `https://images.metahub.space/background/medium/${imdbId}/img`
    : undefined;
}

// ======================= TRAKT =======================

export async function traktDeviceCode(clientId) {
  const cid = String(clientId || '').trim();
  if (!cid) throw new Error('Enter Trakt Client ID first.');
  const res = await apiJson(`${TRAKT_API}/oauth/device/code`, {
    method: 'POST',
    headers: traktHeaders(cid),
    body: { client_id: cid },
  });
  if (!res.ok) throw new Error(`Trakt device code error (HTTP ${res.status})`);
  return res.data;
}

export async function traktDevicePoll({ clientId, clientSecret = '', code }) {
  const cid = String(clientId || '').trim();
  if (!cid || !code) throw new Error('Missing Trakt Client ID or device code');
  const body = { code, client_id: cid };
  if (clientSecret && clientSecret.trim()) body.client_secret = clientSecret.trim();

  const res = await apiJson(`${TRAKT_API}/oauth/device/token`, {
    method: 'POST',
    headers: traktHeaders(cid),
    body,
  });
  if (res.status === 400) return { status: 'pending' };
  if (res.status === 404 || res.status === 410) return { status: 'expired' };
  if (res.status === 409) return { status: 'already_used' };
  if (res.status === 418) return { status: 'denied' };
  if (res.status === 429) return { status: 'slow_down' };
  if (!res.ok) throw new Error(`Trakt poll error (HTTP ${res.status})`);

  const accessToken = res.data?.access_token;
  const refreshToken = res.data?.refresh_token || '';
  if (!accessToken) return { status: 'pending' };

  const me = await apiJson(`${TRAKT_API}/users/settings`, {
    headers: traktHeaders(cid, accessToken),
  });
  const username = me.ok ? me.data?.user?.username || me.data?.user?.ids?.slug || '' : '';
  return {
    status: 'success',
    accessToken,
    refreshToken,
    username,
  };
}

export async function traktRefresh({ clientId, clientSecret = '', refreshToken }) {
  const cid = String(clientId || '').trim();
  if (!cid || !refreshToken) throw new Error('Missing Trakt refresh credentials');
  const body = {
    refresh_token: refreshToken,
    client_id: cid,
    grant_type: 'refresh_token',
    redirect_uri: 'urn:ietf:wg:oauth:2.0:oob',
  };
  if (clientSecret && clientSecret.trim()) body.client_secret = clientSecret.trim();

  const res = await apiJson(`${TRAKT_API}/oauth/token`, {
    method: 'POST',
    headers: traktHeaders(cid),
    body,
  });
  if (!res.ok || !res.data?.access_token) {
    throw new Error(`Trakt token refresh failed (HTTP ${res.status})`);
  }
  return {
    accessToken: res.data.access_token,
    refreshToken: res.data.refresh_token || refreshToken,
  };
}

export async function traktFetchSync({ clientId, accessToken }) {
  const headers = traktHeaders(clientId, accessToken);
  const [settingsRes, watchlistRes, playbackRes, watchedMoviesRes, watchedShowsRes] =
    await Promise.all([
      apiJson(`${TRAKT_API}/users/settings`, { headers }),
      apiJson(`${TRAKT_API}/sync/watchlist?extended=full`, { headers }),
      apiJson(`${TRAKT_API}/sync/playback`, { headers }),
      apiJson(`${TRAKT_API}/sync/watched/movies`, { headers }),
      apiJson(`${TRAKT_API}/sync/watched/shows`, { headers }),
    ]);

  if (watchlistRes.status === 401 || playbackRes.status === 401) {
    throw Object.assign(new Error('Trakt token expired or unauthorized'), { statusCode: 401 });
  }

  const username = settingsRes.ok
    ? settingsRes.data?.user?.username || settingsRes.data?.user?.ids?.slug || ''
    : '';

  const watchlist = Array.isArray(watchlistRes.data)
    ? watchlistRes.data
        .map((entry) => {
          const isShow = entry.type === 'show' || Boolean(entry.show);
          const m = isShow ? entry.show : entry.movie;
          const imdb = m?.ids?.imdb;
          if (!m?.title || !imdb) return null;
          return {
            id: imdb,
            imdbId: imdb,
            type: isShow ? 'series' : 'movie',
            title: m.title,
            year: m.year ? String(m.year) : undefined,
            rating: typeof m.rating === 'number' ? m.rating.toFixed(1) : undefined,
            overview: m.overview || undefined,
            poster: metahubPoster(imdb),
            backdrop: metahubBackdrop(imdb),
          };
        })
        .filter(Boolean)
    : [];

  const history = Array.isArray(playbackRes.data)
    ? playbackRes.data
        .map((p) => {
          const isShow = p.type === 'episode' || Boolean(p.show);
          const m = isShow ? p.show : p.movie;
          const imdb = m?.ids?.imdb;
          if (!m?.title || !imdb) return null;
          const ep = p.episode;
          const pct = Number(p.progress || 0);
          return {
            id: imdb,
            type: isShow ? 'series' : 'movie',
            title: m.title,
            poster: metahubPoster(imdb),
            backdrop: metahubBackdrop(imdb),
            episodeId: ep ? `${imdb}:${ep.season}:${ep.number}` : undefined,
            episodeLabel: ep ? `S${ep.season} E${ep.number}${ep.title ? ` · ${ep.title}` : ''}` : undefined,
            positionSec: Math.round(pct),
            durationSec: 100,
            updatedAt: p.paused_at ? Date.parse(p.paused_at) || Date.now() : Date.now(),
          };
        })
        .filter(Boolean)
    : [];

  const watchedIds = [];
  if (Array.isArray(watchedMoviesRes.data)) {
    for (const w of watchedMoviesRes.data) {
      if (w?.movie?.ids?.imdb) watchedIds.push(w.movie.ids.imdb);
    }
  }
  if (Array.isArray(watchedShowsRes.data)) {
    for (const w of watchedShowsRes.data) {
      if (w?.show?.ids?.imdb) watchedIds.push(w.show.ids.imdb);
    }
  }

  return { username, watchlist, history, watchedIds };
}

export async function traktModifyWatchlist({ clientId, accessToken, item, add = true }) {
  const headers = traktHeaders(clientId, accessToken);
  const imdb = item?.imdbId || item?.id;
  if (!imdb || !String(imdb).startsWith('tt')) {
    throw new Error('Item requires an IMDb ID to sync with Trakt');
  }
  const key = item.type === 'series' || item.type === 'anime' ? 'shows' : 'movies';
  const body = { [key]: [{ ids: { imdb } }] };
  const endpoint = add ? '/sync/watchlist' : '/sync/watchlist/remove';
  const res = await apiJson(`${TRAKT_API}${endpoint}`, { method: 'POST', headers, body });
  if (!res.ok) throw new Error(`Trakt watchlist sync failed (HTTP ${res.status})`);
  return { ok: true };
}

export async function traktScrobble({
  clientId,
  accessToken,
  action = 'start',
  type = 'movie',
  imdbId,
  season,
  episode,
  progress = 0,
}) {
  const headers = traktHeaders(clientId, accessToken);
  if (!imdbId || !String(imdbId).startsWith('tt')) return { skipped: true };
  const act = ['start', 'pause', 'stop'].includes(action) ? action : 'start';
  const pct = Math.max(0, Math.min(100, Number(progress || 0)));
  const body =
    (type === 'series' || type === 'anime') && season != null && episode != null
      ? {
          show: { ids: { imdb: imdbId } },
          episode: { season: Number(season), number: Number(episode) },
          progress: pct,
        }
      : {
          movie: { ids: { imdb: imdbId } },
          progress: pct,
        };

  const res = await apiJson(`${TRAKT_API}/scrobble/${act}`, {
    method: 'POST',
    headers,
    body,
  });
  return { ok: res.ok, status: res.status };
}

// ======================= SIMKL =======================

export async function simklRequestPin(clientId) {
  const cid = String(clientId || '').trim();
  if (!cid) throw new Error('Enter Simkl Client ID first.');
  const res = await apiJson(`${SIMKL_API}/oauth/pin?client_id=${encodeURIComponent(cid)}`, {
    headers: simklHeaders(cid),
  });
  if (!res.ok || !res.data?.user_code) {
    throw new Error(`Simkl PIN error (HTTP ${res.status})`);
  }
  return res.data;
}

export async function simklPollPin({ clientId, userCode }) {
  const cid = String(clientId || '').trim();
  if (!cid || !userCode) throw new Error('Missing Simkl Client ID or code');
  const res = await apiJson(
    `${SIMKL_API}/oauth/pin/${encodeURIComponent(userCode)}?client_id=${encodeURIComponent(cid)}`,
    { headers: simklHeaders(cid) }
  );
  if (!res.ok) return { status: 'pending' };
  if (res.data?.result === 'OK' && res.data?.access_token) {
    return { status: 'success', accessToken: res.data.access_token };
  }
  return { status: 'pending' };
}

export async function simklFetchSync({ clientId, accessToken }) {
  const res = await apiJson(`${SIMKL_API}/sync/all-items/?extended=full`, {
    headers: simklHeaders(clientId, accessToken),
  });
  if (!res.ok) throw new Error(`Simkl sync failed (HTTP ${res.status})`);

  const watchlist = [];
  const parseBucket = (arr, type) => {
    if (!Array.isArray(arr)) return;
    for (const entry of arr) {
      const m = entry.movie || entry.show || entry.anime;
      const imdb = m?.ids?.imdb;
      if (!m?.title) continue;
      const id = imdb || (m?.ids?.simkl ? `simkl:${m.ids.simkl}` : null);
      if (!id) continue;
      watchlist.push({
        id,
        imdbId: imdb || undefined,
        type,
        title: m.title,
        year: m.year ? String(m.year) : undefined,
        poster: m.poster
          ? `https://simkl.in/posters/${m.poster}_m.jpg`
          : metahubPoster(imdb),
        backdrop: metahubBackdrop(imdb),
      });
    }
  };
  parseBucket(res.data?.movies, 'movie');
  parseBucket(res.data?.shows, 'series');
  parseBucket(res.data?.anime, 'anime');
  return { watchlist };
}

export async function simklScrobble({
  clientId,
  accessToken,
  action = 'start',
  type = 'movie',
  imdbId,
  season,
  episode,
  progress = 0,
}) {
  if (!imdbId || !String(imdbId).startsWith('tt')) return { skipped: true };
  const act = ['start', 'pause', 'stop'].includes(action) ? action : 'start';
  const pct = Math.max(0, Math.min(100, Number(progress || 0)));
  const body =
    (type === 'series' || type === 'anime') && season != null && episode != null
      ? {
          show: { ids: { imdb: imdbId } },
          episode: { season: Number(season), number: Number(episode) },
          progress: pct,
        }
      : {
          movie: { ids: { imdb: imdbId } },
          progress: pct,
        };
  const res = await apiJson(`${SIMKL_API}/scrobble/${act}`, {
    method: 'POST',
    headers: simklHeaders(clientId, accessToken),
    body,
  });
  return { ok: res.ok, status: res.status };
}

// ======================= ANILIST =======================

export async function anilistFetchSync(accessToken) {
  const token = String(accessToken || '').trim();
  if (!token) throw new Error('Enter AniList Access Token first.');
  const query = `
    query {
      Viewer { id name }
    }
  `;
  const viewerRes = await apiJson(ANILIST_API, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
    body: { query },
  });
  const viewer = viewerRes.data?.data?.Viewer;
  if (!viewerRes.ok || !viewer?.id) {
    throw new Error('AniList authentication failed (check access token)');
  }

  const listQuery = `
    query ($userId: Int) {
      MediaListCollection(userId: $userId, type: ANIME) {
        lists {
          name
          status
          entries {
            progress
            media {
              id
              title { english romaji native }
              coverImage { large }
              bannerImage
              seasonYear
              averageScore
            }
          }
        }
      }
    }
  `;
  const listRes = await apiJson(ANILIST_API, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
    body: { query: listQuery, variables: { userId: viewer.id } },
  });

  const items = [];
  const lists = listRes.data?.data?.MediaListCollection?.lists || [];
  for (const list of lists) {
    if (!['CURRENT', 'PLANNING', 'REPEATING'].includes(list.status)) continue;
    for (const entry of list.entries || []) {
      const m = entry.media;
      if (!m?.id) continue;
      const title = m.title?.english || m.title?.romaji || m.title?.native;
      if (!title) continue;
      items.push({
        id: `anilist:${m.id}`,
        type: 'anime',
        title,
        poster: m.coverImage?.large || undefined,
        backdrop: m.bannerImage || undefined,
        year: m.seasonYear ? String(m.seasonYear) : undefined,
        rating: typeof m.averageScore === 'number' ? (m.averageScore / 10).toFixed(1) : undefined,
      });
    }
  }

  return { username: viewer.name, watchlist: items };
}

// ======================= MDBLIST =======================

export async function fetchMdblistList({ listIdOrUrl, apiKey = '' }) {
  const raw = String(listIdOrUrl || '').trim();
  if (!raw) throw new Error('Enter an MDBList ID or URL');

  let target;
  if (/^https?:\/\//i.test(raw)) {
    const parsed = new URL(raw);
    if (parsed.hostname.includes('mdblist.com') && !parsed.pathname.endsWith('/json')) {
      target = `${parsed.origin}${parsed.pathname.replace(/\/+$/, '')}/json`;
    } else {
      target = parsed.toString();
    }
  } else {
    target = `${MDBLIST_API}/lists/${encodeURIComponent(raw)}/items`;
  }

  const headers = {};
  if (apiKey && apiKey.trim()) headers['X-API-Key'] = apiKey.trim();

  const res = await apiJson(target, { headers });
  if (!res.ok) throw new Error(`MDBList error (HTTP ${res.status})`);
  const arr = Array.isArray(res.data)
    ? res.data
    : [...(res.data?.movies || []), ...(res.data?.shows || [])];

  return arr
    .map((m) => {
      const imdb = m.imdb_id || (typeof m.id === 'string' && m.id.startsWith('tt') ? m.id : undefined);
      const title = m.title || m.name;
      if (!title) return null;
      const isTv = m.mediatype === 'show' || m.mediatype === 'tv' || m.type === 'series';
      return {
        id: imdb || `tmdb:${m.tmdb_id || m.id}`,
        imdbId: imdb,
        type: isTv ? 'series' : 'movie',
        title,
        year: m.release_year || m.year ? String(m.release_year || m.year) : undefined,
        poster: m.poster || metahubPoster(imdb),
        backdrop: metahubBackdrop(imdb),
        rating: typeof m.score === 'number' ? (m.score / 10).toFixed(1) : undefined,
      };
    })
    .filter(Boolean);
}
