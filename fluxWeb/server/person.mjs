const TMDB_API = 'https://api.themoviedb.org/3';
const TMDB_IMG = 'https://image.tmdb.org/t/p/w500';
const CINEMETA = 'https://v3-cinemeta.strem.io';

const personCache = new Map();
const castPhotoCache = new Map();
const CACHE_TTL_MS = 15 * 60 * 1000;

function getCached(map, key) {
  const entry = map.get(key);
  if (entry && entry.expiresAt > Date.now()) return entry.value;
  return null;
}

function setCached(map, key, value, maxSize = 300) {
  if (map.size >= maxSize) {
    const oldest = map.keys().next().value;
    if (oldest) map.delete(oldest);
  }
  map.set(key, { value, expiresAt: Date.now() + CACHE_TTL_MS });
}

async function fetchJsonSafe(url, { timeoutMs = 4500, headers = {} } = {}) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      signal: ctrl.signal,
      headers: {
        Accept: 'application/json',
        'User-Agent': 'FluxWebApp/1.0 (https://github.com/dwip-the-dev/Flux)',
        ...headers,
      },
    });
    if (!res.ok) return null;
    return await res.json();
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

function isJwt(key) {
  return key.split('.').length === 3 && key.length > 40;
}

async function tmdbFetch(pathWithQuery, rawKey) {
  const key = (rawKey || '').trim();
  if (!key) return null;
  const headers = {};
  let url = `${TMDB_API}${pathWithQuery}`;
  if (isJwt(key)) {
    headers.Authorization = `Bearer ${key}`;
  } else {
    url += (url.includes('?') ? '&' : '?') + `api_key=${encodeURIComponent(key)}`;
  }
  return fetchJsonSafe(url, { timeoutMs: 5500, headers });
}

async function fetchActorPhotoZeroKey(name) {
  const key = name.trim().toLowerCase();
  const cached = getCached(castPhotoCache, key);
  if (cached !== null) return cached || null;

  // Try TVMaze first (fast, specifically film/TV actors), then Wikipedia thumbnail
  const tvm = await fetchJsonSafe(
    `https://api.tvmaze.com/search/people?q=${encodeURIComponent(name.trim())}`,
    { timeoutMs: 3500 }
  );
  if (Array.isArray(tvm)) {
    const exact =
      tvm.find((p) => p?.person?.name?.toLowerCase() === key && p?.person?.image) ||
      tvm.find((p) => p?.person?.image);
    const img = exact?.person?.image?.medium || exact?.person?.image?.original || null;
    if (img) {
      const clean = img.replace(/^http:\/\//i, 'https://');
      setCached(castPhotoCache, key, clean);
      return clean;
    }
  }

  const wikiSlug = encodeURIComponent(name.trim().replace(/\s+/g, '_'));
  const wiki = await fetchJsonSafe(`https://en.wikipedia.org/api/rest_v1/page/summary/${wikiSlug}`, {
    timeoutMs: 3500,
  });
  const wikiImg = wiki?.thumbnail?.source || wiki?.originalimage?.source || null;
  const cleanWiki = wikiImg ? wikiImg.replace(/^http:\/\//i, 'https://') : '';
  setCached(castPhotoCache, key, cleanWiki);
  return cleanWiki || null;
}

async function fetchSeriesCastTvMaze(imdbId) {
  if (!imdbId || !String(imdbId).startsWith('tt')) return [];
  const cacheKey = `tvm-show-cast:${imdbId}`;
  const cached = getCached(castPhotoCache, cacheKey);
  if (cached) return cached;

  const show = await fetchJsonSafe(
    `https://api.tvmaze.com/lookup/shows?imdb=${encodeURIComponent(imdbId)}`,
    { timeoutMs: 4500 }
  );
  if (!show?.id) return [];
  const rawCast = await fetchJsonSafe(`https://api.tvmaze.com/shows/${show.id}/cast`, {
    timeoutMs: 4500,
  });
  if (!Array.isArray(rawCast)) return [];
  const mapped = rawCast
    .slice(0, 24)
    .map((entry) => {
      const name = entry?.person?.name?.trim();
      if (!name) return null;
      const role = entry?.character?.name?.trim() || undefined;
      const rawImg = entry?.person?.image?.medium || entry?.person?.image?.original;
      const photo = rawImg ? rawImg.replace(/^http:\/\//i, 'https://') : undefined;
      return { name, role, photo };
    })
    .filter(Boolean);
  if (mapped.length > 0) setCached(castPhotoCache, cacheKey, mapped);
  return mapped;
}

async function fetchMovieCastWikidata(imdbId) {
  if (!imdbId || !String(imdbId).startsWith('tt')) return [];
  const cacheKey = `wd-movie-cast:${imdbId}`;
  const cached = getCached(castPhotoCache, cacheKey);
  if (cached) return cached;

  const cleanImdb = imdbId.replace(/[^A-Za-z0-9]/g, '');
  const sparql = `SELECT ?actorLabel ?img ?roleLabel WHERE {
    ?film wdt:P345 "${cleanImdb}".
    ?film p:P161 ?stmt.
    ?stmt ps:P161 ?actor.
    OPTIONAL { ?actor wdt:P18 ?img. }
    OPTIONAL { ?stmt pq:P453 ?role. }
    SERVICE wikibase:label { bd:serviceParam wikibase:language "en". }
  } LIMIT 24`;

  const data = await fetchJsonSafe(
    `https://query.wikidata.org/sparql?format=json&query=${encodeURIComponent(sparql)}`,
    {
      timeoutMs: 9000,
      headers: { Accept: 'application/sparql-results+json' },
    }
  );
  const bindings = data?.results?.bindings;
  if (!Array.isArray(bindings)) return [];

  const dedup = new Map();
  for (const row of bindings) {
    const name = row?.actorLabel?.value?.trim();
    if (!name || /^Q\d+$/.test(name)) continue;
    const key = name.toLowerCase();
    const img = row?.img?.value?.replace(/^http:\/\//i, 'https://');
    const role = row?.roleLabel?.value?.trim();
    const cleanRole = role && !/^Q\d+$/.test(role) ? role : undefined;
    const existing = dedup.get(key);
    if (!existing) {
      dedup.set(key, { name, role: cleanRole, photo: img });
    } else if (!existing.photo && img) {
      existing.photo = img;
    }
  }
  const list = [...dedup.values()];
  if (list.length > 0) setCached(castPhotoCache, cacheKey, list);
  return list;
}

export async function enrichCastMembers({
  cast = [],
  imdbId,
  moviedbId,
  mediaType = 'movie',
  tmdbKey = '',
}) {
  const seedCast = Array.isArray(cast)
    ? cast
        .slice(0, 20)
        .map((c) =>
          typeof c === 'string'
            ? { name: c.trim(), role: undefined, photo: undefined }
            : { name: String(c?.name || '').trim(), role: c?.role, photo: c?.photo }
        )
        .filter((c) => c.name)
    : [];

  // 1. If TMDB API key & moviedbId are available, fetch full TMDB credits
  if (tmdbKey && moviedbId) {
    const endpoint =
      mediaType === 'series'
        ? `/tv/${encodeURIComponent(moviedbId)}/aggregate_credits`
        : `/movie/${encodeURIComponent(moviedbId)}/credits`;
    const data = await tmdbFetch(endpoint, tmdbKey);
    if (Array.isArray(data?.cast) && data.cast.length > 0) {
      return data.cast
        .slice(0, 24)
        .map((c) => ({
          name: c.name || c.original_name || '',
          role:
            c.character ||
            (Array.isArray(c.roles) && c.roles[0]?.character) ||
            undefined,
          photo: c.profile_path ? `${TMDB_IMG}${c.profile_path}` : undefined,
        }))
        .filter((c) => c.name);
    }
  }

  // 2. Full zero-key cast expansion from TVMaze (series) or Wikidata (movies/fallback)
  let expanded = [];
  if (imdbId && mediaType === 'series') {
    expanded = await fetchSeriesCastTvMaze(imdbId);
  }
  if (expanded.length === 0 && imdbId) {
    expanded = await fetchMovieCastWikidata(imdbId);
  }

  // Merge seedCast (keeps top-billed order from Cinemeta) + expanded cast
  const mergedMap = new Map();
  for (const c of seedCast) {
    mergedMap.set(c.name.toLowerCase(), { ...c });
  }
  for (const c of expanded) {
    const key = c.name.toLowerCase();
    const existing = mergedMap.get(key);
    if (existing) {
      if (!existing.role && c.role) existing.role = c.role;
      if (!existing.photo && c.photo) existing.photo = c.photo;
    } else {
      mergedMap.set(key, c);
    }
  }

  const merged = [...mergedMap.values()].slice(0, 24);
  if (merged.length === 0) return [];

  // 3. Fill any remaining missing photos via TMDB search (if key) or TVMaze/Wikipedia
  const enriched = await Promise.all(
    merged.map(async (c) => {
      if (c.photo) return c;
      if (tmdbKey) {
        const res = await tmdbFetch(`/search/person?query=${encodeURIComponent(c.name)}`, tmdbKey);
        const hit =
          res?.results?.find((r) => r?.name?.toLowerCase() === c.name.toLowerCase()) ||
          res?.results?.[0];
        if (hit?.profile_path) {
          return { ...c, photo: `${TMDB_IMG}${hit.profile_path}` };
        }
      }
      const photo = await fetchActorPhotoZeroKey(c.name);
      return { ...c, photo: photo || undefined };
    })
  );
  return enriched;
}

export async function fetchPersonDetail({ name, tmdbKey = '' }) {
  const cleanName = (name || '').trim();
  if (!cleanName) throw new Error('Missing person name');
  const cacheKey = `${cleanName.toLowerCase()}|${tmdbKey ? '1' : '0'}`;
  const cached = getCached(personCache, cacheKey);
  if (cached) return cached;

  // 1. TMDB API if key is set
  if (tmdbKey) {
    const search = await tmdbFetch(`/search/person?query=${encodeURIComponent(cleanName)}`, tmdbKey);
    const hit =
      search?.results?.find((r) => r?.name?.toLowerCase() === cleanName.toLowerCase()) ||
      search?.results?.[0];
    if (hit?.id) {
      const detail = await tmdbFetch(
        `/person/${hit.id}?append_to_response=combined_credits,external_ids`,
        tmdbKey
      );
      if (detail?.name) {
        const rawCredits = [
          ...(detail.combined_credits?.cast || []),
          ...(detail.combined_credits?.crew || []).filter((c) =>
            ['Director', 'Writer', 'Creator'].includes(c.job)
          ),
        ];
        const dedup = new Map();
        for (const c of rawCredits) {
          const isTv = c.media_type === 'tv' || (!c.title && Boolean(c.name));
          const title = (isTv ? c.name : c.title) || c.title || c.name;
          if (!title) continue;
          const date = (isTv ? c.first_air_date : c.release_date) || '';
          const key = `${isTv ? 'series' : 'movie'}|${title.toLowerCase()}|${date.slice(0, 4)}`;
          if (dedup.has(key)) continue;
          dedup.set(key, {
            id: `tmdb:${c.id}`,
            type: isTv ? 'series' : 'movie',
            title,
            poster: c.poster_path ? `${TMDB_IMG}${c.poster_path}` : undefined,
            backdrop: c.backdrop_path ? `${TMDB_IMG}${c.backdrop_path}` : undefined,
            year: date ? date.slice(0, 4) : undefined,
            rating: typeof c.vote_average === 'number' && c.vote_average > 0 ? c.vote_average.toFixed(1) : undefined,
            character: c.character || c.job || undefined,
            popularity: Number(c.popularity || 0),
            releaseDate: date,
          });
        }
        const all = [...dedup.values()];
        const result = {
          name: detail.name,
          photo: detail.profile_path ? `${TMDB_IMG}${detail.profile_path}` : undefined,
          birthdayLine: detail.birthday
            ? `${detail.birthday}${detail.deathday ? ` – ${detail.deathday}` : ''}`
            : undefined,
          birthPlace: detail.place_of_birth || undefined,
          knownFor: detail.known_for_department || 'Acting',
          biography: detail.biography || undefined,
          popularCredits: [...all].sort((a, b) => b.popularity - a.popularity).slice(0, 24),
          latestCredits: [...all]
            .sort((a, b) => (b.releaseDate || '').localeCompare(a.releaseDate || ''))
            .slice(0, 24),
        };
        setCached(personCache, cacheKey, result);
        return result;
      }
    }
  }

  // 2. Zero-key parallel enrichment: Wikipedia + TVMaze + Cinemeta search
  const wikiSlug = encodeURIComponent(cleanName.replace(/\s+/g, '_'));
  const [wiki, tvmSearch, cmMovies, cmSeries] = await Promise.all([
    fetchJsonSafe(`https://en.wikipedia.org/api/rest_v1/page/summary/${wikiSlug}`, { timeoutMs: 4500 }),
    fetchJsonSafe(`https://api.tvmaze.com/search/people?q=${encodeURIComponent(cleanName)}`, {
      timeoutMs: 4500,
    }),
    fetchJsonSafe(`${CINEMETA}/catalog/movie/top/search=${encodeURIComponent(cleanName)}.json`, {
      timeoutMs: 4500,
    }),
    fetchJsonSafe(`${CINEMETA}/catalog/series/top/search=${encodeURIComponent(cleanName)}.json`, {
      timeoutMs: 4500,
    }),
  ]);

  const tvmHit = Array.isArray(tvmSearch)
    ? tvmSearch.find((p) => p?.person?.name?.toLowerCase() === cleanName.toLowerCase())?.person ||
      tvmSearch[0]?.person
    : null;

  let tvmCredits = [];
  if (tvmHit?.id) {
    const rawCredits = await fetchJsonSafe(
      `https://api.tvmaze.com/people/${tvmHit.id}/castcredits?embed=show`,
      { timeoutMs: 4500 }
    );
    if (Array.isArray(rawCredits)) {
      tvmCredits = rawCredits
        .map((c) => {
          const show = c?._embedded?.show;
          if (!show?.name) return null;
          const imdbId = show?.externals?.imdb;
          return {
            id: imdbId || `tvmaze:${show.id}`,
            imdbId: imdbId || undefined,
            type: 'series',
            title: show.name,
            poster: show.image?.medium?.replace(/^http:\/\//i, 'https://') || undefined,
            backdrop: show.image?.original?.replace(/^http:\/\//i, 'https://') || undefined,
            year: show.premiered ? String(show.premiered).slice(0, 4) : undefined,
            rating:
              typeof show.rating?.average === 'number' ? show.rating.average.toFixed(1) : undefined,
            popularity: Number(show.weight || 0),
            releaseDate: show.premiered || '',
          };
        })
        .filter(Boolean);
    }
  }

  const cmItems = [...(cmMovies?.metas || []), ...(cmSeries?.metas || [])].map((m) => ({
    id: m.id,
    imdbId: typeof m.id === 'string' && m.id.startsWith('tt') ? m.id : undefined,
    type: m.type === 'series' ? 'series' : 'movie',
    title: m.name || m.title,
    poster: m.poster || undefined,
    backdrop: m.background || undefined,
    year: m.releaseInfo ? String(m.releaseInfo) : undefined,
    rating: m.imdbRating ? String(m.imdbRating) : undefined,
    popularity: m.imdbRating ? Number(m.imdbRating) * 10 : 20,
    releaseDate: m.releaseInfo ? String(m.releaseInfo) : '',
  }));

  const dedup = new Map();
  for (const item of [...tvmCredits, ...cmItems]) {
    if (!item?.title) continue;
    const key = `${item.type}|${item.title.toLowerCase()}`;
    if (!dedup.has(key)) dedup.set(key, item);
  }
  const all = [...dedup.values()];

  const wikiPhoto = wiki?.originalimage?.source || wiki?.thumbnail?.source || undefined;
  const tvmPhoto = tvmHit?.image?.original || tvmHit?.image?.medium || undefined;

  const result = {
    name: cleanName,
    photo: (wikiPhoto || tvmPhoto)?.replace(/^http:\/\//i, 'https://'),
    birthdayLine: tvmHit?.birthday
      ? `Born ${tvmHit.birthday}${tvmHit.deathday ? ` · Died ${tvmHit.deathday}` : ''}`
      : wiki?.description || undefined,
    birthPlace: tvmHit?.country?.name || undefined,
    knownFor: 'Acting & Credits',
    biography: wiki?.extract || undefined,
    popularCredits: [...all].sort((a, b) => b.popularity - a.popularity).slice(0, 24),
    latestCredits: [...all]
      .sort((a, b) => (b.releaseDate || '').localeCompare(a.releaseDate || ''))
      .slice(0, 24),
  };

  setCached(personCache, cacheKey, result);
  return result;
}
