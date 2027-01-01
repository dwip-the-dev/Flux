import React, { useEffect, useMemo, useRef, useState } from 'react';
import { ArrowLeft, Bookmark, Check, ChevronLeft, ChevronRight, Eye, Layers, Play, RotateCcw } from 'lucide-react';
import {
  CINEMETA_META_BASE,
  enrichCastMembers,
  fetchCatalog,
  fetchDirectStreams,
  fetchMetaDetail,
  fetchStreams,
  fetchSubtitles,
  resolveDebridTorrent,
  resolveProviderStreams,
  resolveStreamflixNative,
} from '../lib/api';
import { useFluxStore } from '../store/fluxStore';
import type {
  CastMember,
  EpisodeItem,
  MediaDetail,
  MediaKind,
  MediaSummary,
  PlayerTarget,
  StreamCandidate,
} from '../types/flux';
import { MediaRow } from '../components/MediaRow';
import { SmartImage } from '../components/SmartImage';
import { StreamPickerModal } from '../components/StreamPickerModal';
import { safeHref } from '../lib/safeHref';

interface TitleViewProps {
  type: MediaKind;
  id: string;
  initialSeason?: number;
  initialEpisode?: number;
  onBack: () => void;
  onPlay: (target: PlayerTarget) => void;
  onOpenAddons: () => void;
  onOpenPerson: (name: string) => void;
  onOpenTitle: (item: MediaSummary) => void;
}

function initialsOf(name: string): string {
  return name
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((p) => p[0]?.toUpperCase() || '')
    .join('');
}

export const TitleView: React.FC<TitleViewProps> = ({
  type,
  id,
  initialSeason,
  initialEpisode,
  onBack,
  onPlay,
  onOpenAddons,
  onOpenPerson,
  onOpenTitle,
}) => {
  const { state, isInLibrary, toggleLibrary, isInWatchlist, toggleWatchlist, setLiveError } =
    useFluxStore();
  const [detail, setDetail] = useState<MediaDetail | null>(null);
  const [cast, setCast] = useState<CastMember[]>([]);
  const [related, setRelated] = useState<MediaSummary[]>([]);
  const [loadingDetail, setLoadingDetail] = useState(true);
  const [logoLoaded, setLogoLoaded] = useState(false);
  const [selectedSeason, setSelectedSeason] = useState<number>(1);
  const [activeEpisode, setActiveEpisode] = useState<EpisodeItem | null>(null);
  const [streams, setStreams] = useState<StreamCandidate[]>([]);
  const [streamErrors, setStreamErrors] = useState<Array<{ addonName: string; error: string }>>([]);
  const [loadingStreams, setLoadingStreams] = useState(false);
  const [streamModalOpen, setStreamModalOpen] = useState(false);
  const [resolvingIdx, setResolvingIdx] = useState<number | null>(null);
  const castScrollRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    let cancelled = false;
    setLoadingDetail(true);
    setLogoLoaded(false);
    setStreams([]);
    setCast([]);
    setActiveEpisode(null);
    fetchMetaDetail(type, id, state.addons)
      .then((d) => {
        if (cancelled) return;
        setDetail(d);
        setCast(d.cast || []);
        if (d.videos && d.videos.length > 0) {
          const histMatch = state.history.find((h) => (h.imdbId || h.id) === (d.imdbId || d.id));
          const seasons = [...new Set(d.videos.map((v) => v.season))].sort((a, b) => a - b);
          const targetSeason =
            initialSeason ?? histMatch?.season ?? seasons.find((s) => s > 0) ?? seasons[0];
          setSelectedSeason(seasons.includes(targetSeason) ? targetSeason : seasons[0]);
          const targetEpNum = initialEpisode ?? histMatch?.episode;
          const matchedEp =
            (targetEpNum != null
              ? d.videos.find((v) => v.season === targetSeason && v.episode === targetEpNum)
              : null) ||
            d.videos.find((v) => v.season === targetSeason) ||
            d.videos[0];
          setActiveEpisode(matchedEp);
        }
        // Enrich actor portraits & full cast list asynchronously
        void enrichCastMembers({
          cast: d.cast || [],
          imdbId: d.imdbId || (d.id.startsWith('tt') ? d.id : undefined),
          moviedbId: d.moviedbId,
          mediaType: d.type === 'series' ? 'series' : 'movie',
          tmdbKey: state.accounts.tmdbApiKey,
        })
          .then((enriched) => {
            if (!cancelled && enriched.length > 0) setCast(enriched);
          })
          .catch(() => {});
        const relType = d.type === 'anime' ? 'series' : d.type;
        void fetchCatalog(CINEMETA_META_BASE, relType, 'top')
          .then((items) => {
            if (!cancelled) setRelated(items.filter((i) => i.id !== d.id).slice(0, 18));
          })
          .catch(() => {});
      })
      .catch((err) => {
        if (!cancelled) setLiveError(err instanceof Error ? err.message : 'Failed to load details');
      })
      .finally(() => {
        if (!cancelled) setLoadingDetail(false);
      });
    return () => {
      cancelled = true;
    };
  }, [type, id, state.addons, state.accounts.tmdbApiKey, setLiveError]);

  const targetStreamId = useMemo(() => {
    if ((type === 'series' || type === 'anime') && activeEpisode) return activeEpisode.id;
    return detail?.imdbId || id;
  }, [type, activeEpisode, detail, id]);

  const hasDebrid = useMemo(
    () =>
      Boolean(
        state.accounts.realDebridKey ||
          state.accounts.torBoxKey ||
          state.accounts.allDebridKey ||
          state.accounts.premiumizeKey ||
          state.accounts.torrServeUrl
      ),
    [state.accounts]
  );

  const loadStreams = async (streamId: string, curDetail: MediaDetail, ep: EpisodeItem | null) => {
    setLoadingStreams(true);
    try {
      const [addonRes, directStreams, streamflix, providerStreams] = await Promise.all([
        fetchStreams(state.addons, type, streamId).catch(() => ({ streams: [], errors: [] })),
        fetchDirectStreams({
          imdbId: curDetail.imdbId || (curDetail.id.startsWith('tt') ? curDetail.id : undefined),
          moviedbId: curDetail.moviedbId,
          type,
          season: ep?.season,
          episode: ep?.episode,
        }).catch(() => []),
        resolveStreamflixNative({
          tmdbId: curDetail.moviedbId || (curDetail.id.startsWith('tmdb:') ? curDetail.id.split(':')[1] : ''),
          type,
          season: ep?.season,
          episode: ep?.episode,
          title: curDetail.title,
          year: curDetail.year,
          imdbId: curDetail.imdbId,
        }).catch(() => null),
        Promise.all(['moviebox', 'anifam', 'mxplayer', 'castle', 'pikashow'].map((p) =>
          resolveProviderStreams(p, {
            title: curDetail.title, year: curDetail.year,
            season: ep?.season, episode: ep?.episode,
          }).catch(() => []),
        )).then((lists) => lists.flat()).catch(() => []),
      ]);
      // Put direct playable streams (Vidrift HLS, VidLink, VidFast...) cleanly alongside addon streams
      const directHttp = addonRes.streams.filter((s) => Boolean(s.url));
      const debridOnly = addonRes.streams.filter((s) => !s.url && Boolean(s.infoHash));
      // Streamflix resolvers return a native HLS/MP4 URL with its own headers:
      // render it as a normal direct stream so it plays in-place (never lands
      // in the embedded WebView player).
      const streamflixNative: StreamCandidate[] = streamflix?.url ? [{
        name: `${streamflix.name} (Streamflix)`,
        title: streamflix.name,
        url: streamflix.url,
        behaviorHints: { proxyHeaders: { request: streamflix.headers || {} } },
      }] : [];
      const providerCandidates: StreamCandidate[] = providerStreams.filter((s) => /^https?:\/\//i.test(s.url)).map((s) => ({
        name: s.name,
        title: s.name,
        url: s.url,
        behaviorHints: { proxyHeaders: { request: s.headers || {} } },
      }));
      setStreams([...directHttp, ...debridOnly, ...directStreams, ...streamflixNative, ...providerCandidates]);
      setStreamErrors(addonRes.errors);
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Failed to fetch streams');
    } finally {
      setLoadingStreams(false);
    }
  };

  useEffect(() => {
    if (!detail) return;
    if ((type === 'series' || type === 'anime') && detail.videos && detail.videos.length > 0 && !activeEpisode) return;
    void loadStreams(targetStreamId, detail, activeEpisode);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail?.id, targetStreamId, state.addons]);

  const seasons = useMemo(() => {
    if (!detail?.videos) return [];
    return [...new Set(detail.videos.map((v) => v.season))].sort((a, b) => a - b);
  }, [detail]);

  const seasonEpisodes = useMemo(() => {
    if (!detail?.videos) return [];
    return detail.videos
      .filter((v) => v.season === selectedSeason)
      .sort((a, b) => a.episode - b.episode);
  }, [detail, selectedSeason]);

  const { filteredStreams, hiddenDebridCount } = useMemo(() => {
    const inc = state.settings.streamIncludeText.trim().toLowerCase();
    const exc = state.settings.streamExcludeText.trim().toLowerCase();
    let hidden = 0;
    const list = streams.filter((s) => {
      const isDebridOnly = !s.url && !s.embedUrl && Boolean(s.infoHash);
      if (isDebridOnly && !hasDebrid) {
        hidden++;
        return false;
      }
      const text = `${s.name || ''} ${s.title || ''} ${s.description || ''}`.toLowerCase();
      if (inc && !text.includes(inc)) return false;
      if (exc && text.includes(exc)) return false;
      return true;
    });
    return { filteredStreams: list, hiddenDebridCount: hidden };
  }, [streams, hasDebrid, state.settings.streamIncludeText, state.settings.streamExcludeText]);

  const savedResume = useMemo(() => {
    if (!detail) return null;
    const key = detail.imdbId || detail.id;
    const entry = state.history.find((h) => (h.imdbId || h.id) === key);
    if (!entry || entry.isNextUp || entry.positionSec < 5) return null;
    if (entry.durationSec > 0 && entry.positionSec / entry.durationSec >= 0.88) return null;
    if (activeEpisode && entry.episode != null && (entry.season !== activeEpisode.season || entry.episode !== activeEpisode.episode)) {
      return null;
    }
    return entry;
  }, [detail, state.history, activeEpisode]);

  const handlePlayStream = async (s: StreamCandidate, idx: number, startOver = false) => {
    if (!detail) return;
    if (s.embedUrl && safeHref(s.embedUrl) !== '#') {
      setStreamModalOpen(false);
      onPlay({
        media: detail,
        episodeId: activeEpisode?.id,
        episodeLabel: activeEpisode
          ? `S${activeEpisode.season} E${activeEpisode.episode} · ${activeEpisode.title}`
          : undefined,
        season: activeEpisode?.season,
        episode: activeEpisode?.episode,
        episodes: detail.videos,
        startOver,
        resumeSec: startOver ? 0 : savedResume?.positionSec,
        streamTitle: s.name || s.addonName || 'Flux Direct',
        embedUrl: s.embedUrl,
      });
      return;
    }
    if (s.externalUrl && !s.url && !s.infoHash) {
      const safeExternal = safeHref(s.externalUrl);
      if (safeExternal !== '#') window.open(safeExternal, '_blank', 'noopener,noreferrer');
      return;
    }
    setResolvingIdx(idx);
    try {
      let playUrl = s.url;
      if (!playUrl && s.infoHash) {
        const resolved = await resolveDebridTorrent({
          infoHash: s.infoHash,
          url: s.url,
          title: detail.title,
          fileIdx: s.fileIdx,
          trackers: s.sources,
          debrid: state.accounts,
        });
        playUrl = resolved.url;
      }
      if (!playUrl) {
        throw new Error('This stream has no playable URL or torrent infoHash');
      }
      const subs = await fetchSubtitles(state.addons, type, targetStreamId).catch(() => []);
      setStreamModalOpen(false);
      onPlay({
        media: detail,
        episodeId: activeEpisode?.id,
        episodeLabel: activeEpisode
          ? `S${activeEpisode.season} E${activeEpisode.episode} · ${activeEpisode.title}`
          : undefined,
        season: activeEpisode?.season,
        episode: activeEpisode?.episode,
        episodes: detail.videos,
        startOver,
        resumeSec: startOver ? 0 : savedResume?.positionSec,
        streamTitle: s.title || s.description || s.name || s.addonName || 'Stream',
        url: playUrl,
        infoHash: s.infoHash,
        fileIdx: s.fileIdx,
        headers: s.behaviorHints?.proxyHeaders?.request,
        notWebReady: s.behaviorHints?.notWebReady,
        subtitles: subs,
      });
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Unable to start stream');
    } finally {
      setResolvingIdx(null);
    }
  };

  if (loadingDetail && !detail) {
    return (
      <main className="page-pad stack" style={{ gap: 20 }} aria-busy="true" aria-label="Loading title details">
        <div className="glass-card" style={{ height: 360, position: 'relative', overflow: 'hidden' }}>
          <div className="img-shimmer" />
        </div>
        <div className="grid" style={{ gridTemplateColumns: 'repeat(auto-fill, minmax(120px, 1fr))' }}>
          {Array.from({ length: 6 }).map((_, i) => (
            <div key={i} className="skeleton-card" style={{ width: 'auto', aspectRatio: '2/3' }}>
              <div className="img-shimmer" />
            </div>
          ))}
        </div>
      </main>
    );
  }

  if (!detail) {
    return <main className="page-pad muted">Title not found.</main>;
  }

  return (
    <main>
      <button
        type="button"
        className="iconpill"
        aria-label="Back"
        style={{ position: 'fixed', top: 16, left: 16, zIndex: 60 }}
        onClick={onBack}
      >
        <ArrowLeft size={18} />
      </button>

      <section className="details-hero">
        <SmartImage
          src={detail.backdrop || detail.poster}
          id={detail.id}
          imdbId={detail.imdbId}
          kind="background"
          alt={detail.title}
          className="bg"
          eager
        />
        <div className="details-scrim" />
        <div className="details-inner">
          <div className="details-poster-wrap">
            <SmartImage
              src={detail.poster || detail.backdrop}
              id={detail.id}
              imdbId={detail.imdbId}
              kind="poster"
              alt={detail.title}
              className="details-poster"
              eager
            />
          </div>
          <div className="details-head">
            {detail.logo && (
              <SmartImage
                src={detail.logo}
                id={detail.id}
                imdbId={detail.imdbId}
                kind="logo"
                alt={detail.title}
                className="hero-logo"
                eager
                hideOnFail
                onLoadSuccess={() => setLogoLoaded(true)}
                onAllFailed={() => setLogoLoaded(false)}
              />
            )}
            {(!detail.logo || !logoLoaded) && <h1>{detail.title}</h1>}
            <div className="hero-meta" style={{ gap: 8 }}>
              <span className="badge badge-accent">{detail.type.toUpperCase()}</span>
              {detail.year && <span className="badge">{detail.year}</span>}
              {detail.runtime && <span className="badge">{detail.runtime}</span>}
              {detail.rating && (
                <span className="badge" style={{ color: '#f5c518', borderColor: 'rgba(245,197,24,0.45)' }}>
                  ★ {detail.rating}
                </span>
              )}
              {detail.imdbId && <span className="badge mono">{detail.imdbId}</span>}
            </div>
            {detail.genres && detail.genres.length > 0 && (
              <div className="chip-row" style={{ marginBottom: 14 }}>
                {detail.genres.map((g) => (
                  <span key={g} className="chip">
                    {g}
                  </span>
                ))}
              </div>
            )}
            {detail.overview && (
              <p className="hero-overview" style={{ WebkitLineClamp: 5 }}>
                {detail.overview}
              </p>
            )}
            <div className="hero-actions">
              <button
                type="button"
                className="btn-primary"
                onClick={() => {
                  if (savedResume?.lastStream && (savedResume.lastStream.url || savedResume.lastStream.embedUrl)) {
                    onPlay({
                      media: detail,
                      episodeId: activeEpisode?.id || savedResume.episodeId,
                      episodeLabel:
                        activeEpisode
                          ? `S${activeEpisode.season} E${activeEpisode.episode} · ${activeEpisode.title}`
                          : savedResume.episodeLabel,
                      season: activeEpisode?.season ?? savedResume.season,
                      episode: activeEpisode?.episode ?? savedResume.episode,
                      episodes: detail.videos,
                      resumeSec: savedResume.positionSec,
                      streamTitle: savedResume.lastStream.streamTitle,
                      url: savedResume.lastStream.url,
                      embedUrl: savedResume.lastStream.embedUrl,
                      headers: savedResume.lastStream.headers,
                      notWebReady: savedResume.lastStream.notWebReady,
                    });
                  } else if (filteredStreams[0]) {
                    void handlePlayStream(filteredStreams[0], 0, false);
                  } else {
                    setStreamModalOpen(true);
                  }
                }}
              >
                <Play size={16} fill="currentColor" />
                {savedResume
                  ? `Resume ${Math.floor(savedResume.positionSec / 60)}:${String(savedResume.positionSec % 60).padStart(2, '0')}`
                  : filteredStreams[0]
                    ? 'Play Now'
                    : loadingStreams
                      ? 'Loading Streams…'
                      : 'Watch'}
              </button>
              {savedResume && (
                <button
                  type="button"
                  className="btn-glass"
                  onClick={() => {
                    if (filteredStreams[0]) {
                      void handlePlayStream(filteredStreams[0], 0, true);
                    } else {
                      setStreamModalOpen(true);
                    }
                  }}
                >
                  <RotateCcw size={15} />
                  Start Over
                </button>
              )}
              <button
                type="button"
                className="btn-glass"
                onClick={() => setStreamModalOpen(true)}
              >
                <Layers size={16} />
                Sources {filteredStreams.length > 0 ? `(${filteredStreams.length})` : ''}
              </button>
              <button
                type="button"
                className={`btn-glass ${isInLibrary(detail.id) ? 'active' : ''}`}
                onClick={() => toggleLibrary(detail)}
              >
                {isInLibrary(detail.id) ? <Check size={16} /> : <Bookmark size={16} />}
                {isInLibrary(detail.id) ? 'In Library' : 'Library'}
              </button>
              <button
                type="button"
                className={`btn-glass ${isInWatchlist(detail.id) ? 'active' : ''}`}
                onClick={() => toggleWatchlist(detail)}
              >
                <Eye size={16} />
                {isInWatchlist(detail.id) ? 'Watchlisted' : 'Watchlist'}
              </button>
            </div>
          </div>
        </div>
      </section>

      <section className="details-body stack" style={{ gap: 34 }}>
        {(detail.director?.length || detail.runtime || detail.imdbId) && (
          <div className="details-section details-facts">
            {detail.director && detail.director.length > 0 && (
              <div className="fact-pill">
                <span className="muted">Director</span>
                <strong>{detail.director.join(', ')}</strong>
              </div>
            )}
            {detail.runtime && (
              <div className="fact-pill">
                <span className="muted">Runtime</span>
                <strong>{detail.runtime}</strong>
              </div>
            )}
            {detail.year && (
              <div className="fact-pill">
                <span className="muted">Released</span>
                <strong>{detail.year}</strong>
              </div>
            )}
            {detail.imdbId && (
              <div className="fact-pill">
                <span className="muted">IMDb</span>
                <strong className="mono">{detail.imdbId}</strong>
              </div>
            )}
          </div>
        )}

        {cast.length > 0 && (
          <div className="details-section stack" style={{ gap: 14 }}>
            <h3 style={{ margin: 0, fontSize: 20 }}>Cast &amp; Crew</h3>
            <div className="cast-wrap">
              <button
                type="button"
                className="row-arrow row-arrow-prev"
                aria-label="Scroll cast left"
                onClick={() =>
                  castScrollRef.current?.scrollBy({
                    left: -Math.max(280, castScrollRef.current.clientWidth * 0.72),
                    behavior: 'smooth',
                  })
                }
              >
                <ChevronLeft size={20} />
              </button>
              <div ref={castScrollRef} className="cast-row">
                {cast.slice(0, 24).map((c) => (
                  <button
                    key={c.name}
                    type="button"
                    className="cast-card"
                    onClick={() => onOpenPerson(c.name)}
                  >
                    <div className="cast-avatar">
                      {c.photo ? (
                        <SmartImage src={c.photo} alt={c.name} className="cast-avatar-img" hideOnFail />
                      ) : (
                        <span className="cast-initials">{initialsOf(c.name)}</span>
                      )}
                    </div>
                    <div className="cast-name">{c.name}</div>
                    {c.role && <div className="cast-role">{c.role}</div>}
                  </button>
                ))}
              </div>
              <button
                type="button"
                className="row-arrow row-arrow-next"
                aria-label="Scroll cast right"
                onClick={() =>
                  castScrollRef.current?.scrollBy({
                    left: Math.max(280, castScrollRef.current.clientWidth * 0.72),
                    behavior: 'smooth',
                  })
                }
              >
                <ChevronRight size={20} />
              </button>
            </div>
          </div>
        )}

        {seasons.length > 0 && (
          <div className="details-section stack" style={{ gap: 14 }}>
            <h3 style={{ margin: 0, fontSize: 20 }}>Episodes</h3>
            <div className="chip-row">
              {seasons.map((s) => (
                <button
                  key={s}
                  type="button"
                  className={`chip ${selectedSeason === s ? 'active' : ''}`}
                  onClick={() => setSelectedSeason(s)}
                >
                  {s === 0 ? 'Specials' : `Season ${s}`}
                </button>
              ))}
            </div>
            <div>
              {seasonEpisodes.map((ep) => {
                const selected = activeEpisode?.id === ep.id;
                return (
                  <button
                    key={ep.id}
                    type="button"
                    className={`ep-row ${selected ? 'selected' : ''}`}
                    onClick={() => {
                      setActiveEpisode(ep);
                      setStreamModalOpen(true);
                    }}
                  >
                    <span className="muted" style={{ fontWeight: 800, minWidth: 26, textAlign: 'center' }}>
                      {ep.episode}
                    </span>
                    {ep.thumbnail && (
                      <div className="ep-thumb-wrap">
                        <SmartImage src={ep.thumbnail} alt={ep.title} className="ep-thumb" />
                      </div>
                    )}
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ fontWeight: 700, fontSize: 15, display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                        <span>{ep.title}</span>
                        {ep.released && !Number.isNaN(new Date(ep.released).getTime()) && (
                          <span className="muted" style={{ fontSize: 12, fontWeight: 500 }}>
                            {new Date(ep.released).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' })}
                          </span>
                        )}
                      </div>
                      {ep.overview && (
                        <div className="muted" style={{ fontSize: 13, marginTop: 3, display: '-webkit-box', WebkitLineClamp: 2, WebkitBoxOrient: 'vertical', overflow: 'hidden' }}>
                          {ep.overview}
                        </div>
                      )}
                    </div>
                    <span className="btn-glass btn-sm" style={{ flexShrink: 0 }}>
                      <Play size={13} fill="currentColor" />
                      Streams
                    </span>
                  </button>
                );
              })}
            </div>
          </div>
        )}

        {related.length > 0 && (
          <MediaRow title="More Like This" items={related} onOpen={onOpenTitle} />
        )}
      </section>

      <StreamPickerModal
        open={streamModalOpen}
        title={detail.title}
        subtitle={
          activeEpisode ? `S${activeEpisode.season} E${activeEpisode.episode} · ${activeEpisode.title}` : detail.year
        }
        streams={filteredStreams}
        loading={loadingStreams}
        resolvingIdx={resolvingIdx}
        hiddenDebridCount={hiddenDebridCount}
        errors={streamErrors}
        onSelect={(s, idx) => void handlePlayStream(s, idx)}
        onOpenAddons={onOpenAddons}
        onClose={() => setStreamModalOpen(false)}
      />
    </main>
  );
};
