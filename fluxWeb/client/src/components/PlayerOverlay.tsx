import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import Hls from 'hls.js';
import './player.css';
import {
  AlertTriangle,
  ChevronDown,
  Cpu,
  ExternalLink,
  FastForward,
  Gauge,
  Maximize,
  Minimize,
  Pause,
  PictureInPicture2,
  Play,
  RefreshCw,
  RotateCcw,
  RotateCw,
  ShieldCheck,
  ShieldOff,
  SkipForward,
  Subtitles,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import {
  fetchDirectStreams,
  fetchIntroSkipSegments,
  fetchStreams,
  proxyStreamUrl,
  resolveDebridTorrent,
  simklScrobble,
  stopFfmpegHls,
  traktScrobble,
} from '../lib/api';
import { useFluxStore } from '../store/fluxStore';
import { safeHref } from '../lib/safeHref';
import type { IntroSkipSegment, PlayerTarget } from '../types/flux';
import { SmartImage } from './SmartImage';
import { formatTime, looksUnfriendlyForBrowser, getNextEpisode, SPEED_OPTIONS, clampNumber } from './playerHelpers';
import { usePlayerMediaEffect } from './playerMediaEffect';
import { useAmbientGlow } from './playerAmbient';

interface PlayerOverlayProps {
  target: PlayerTarget;
  onPlayTarget: (nextTarget: PlayerTarget) => void;
  onClose: () => void;
}

type PlaybackMode = 'direct' | 'remux' | 'transcode';

export const PlayerOverlay: React.FC<PlayerOverlayProps> = ({ target, onPlayTarget, onClose }) => {
  const { state, recordHistory, advanceNextUp, setLiveError } = useFluxStore();
  const containerRef = useRef<HTMLDivElement>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  const hlsRef = useRef<Hls | null>(null);
  const ffmpegSessionRef = useRef<string | null>(null);
  const hideTimerRef = useRef<number | null>(null);
  const pauseCurtainTimerRef = useRef<number | null>(null);
  const advancedNextRef = useRef(false);
  const ambientCanvasRef = useRef<HTMLCanvasElement | null>(null);
  const lastTapRef = useRef<{ time: number; x: number } | null>(null);
  const speedMenuRef = useRef<HTMLDivElement | null>(null);
  const qualityMenuRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    return () => {
      if (hideTimerRef.current) window.clearTimeout(hideTimerRef.current);
      if (pauseCurtainTimerRef.current) window.clearTimeout(pauseCurtainTimerRef.current);
    };
  }, []);

  const initialMode: PlaybackMode =
    target.url &&
    (state.settings.preferFfmpegTranscode ||
      looksUnfriendlyForBrowser(target.url, target.notWebReady))
      ? 'remux'
      : 'direct';

  const [mode, setMode] = useState<PlaybackMode>(initialMode);

  // Reset playback mode when the target or transcode preference changes.
  useEffect(() => {
    setMode(initialMode);
  }, [target.url, target.notWebReady, state.settings.preferFfmpegTranscode]);
  const [statusText, setStatusText] = useState<string>('Preparing stream…');
  const [playing, setPlaying] = useState(false);
  const [muted, setMuted] = useState(false);
  const [currentTime, setCurrentTime] = useState(0);
  const [duration, setDuration] = useState(0);
  const [speed, setSpeed] = useState(1);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [chromeVisible, setChromeVisible] = useState(true);
  const [showPauseCurtain, setShowPauseCurtain] = useState(false);
  const [curtainLogoLoaded, setCurtainLogoLoaded] = useState(false);
  const [selectedSubUrl, setSelectedSubUrl] = useState<string>('');
  const [adShieldOn, setAdShieldOn] = useState(false);
  const safeEmbedUrl = safeHref(target.embedUrl);
  const [skipSegments, setSkipSegments] = useState<IntroSkipSegment[]>([]);
  const [resumedBannerSec, setResumedBannerSec] = useState<number | null>(null);
  const [loadingNextEp, setLoadingNextEp] = useState(false);
  const [autoAdvanceCount, setAutoAdvanceCount] = useState(0);
  const [showStillWatching, setShowStillWatching] = useState(false);
  const [buffering, setBuffering] = useState(false);
  const [fatalError, setFatalError] = useState<string | null>(null);
  const [ambientOn, setAmbientOn] = useState(false);
  const [hlsLevels, setHlsLevels] = useState<Hls['levels']>([]);
  const [currentLevel, setCurrentLevel] = useState(-1);
  const [qualityMenuOpen, setQualityMenuOpen] = useState(false);
  const [speedMenuOpen, setSpeedMenuOpen] = useState(false);
  const [volume, setVolume] = useState(1);
  const [seekFlash, setSeekFlash] = useState<{ side: 'left' | 'right'; key: number } | null>(null);

  const nextEpisode = useMemo(() => getNextEpisode(target), [target]);

  useAmbientGlow(videoRef, ambientCanvasRef, ambientOn && !target.embedUrl);

  const activeSkipSegment = useMemo(() => {
    return skipSegments.find((seg) => currentTime >= seg.startSec && currentTime <= seg.endSec) || null;
  }, [skipSegments, currentTime]);

  const showNextEpisodePill = useMemo(() => {
    if (!nextEpisode) return false;
    const outroSeg = skipSegments.find((s) => s.kind === 'outro');
    if (outroSeg && activeSkipSegment?.kind === 'outro') return true;
    return duration > 60 && currentTime >= duration - 60;
  }, [nextEpisode, skipSegments, activeSkipSegment, duration, currentTime]);

  const cleanupPlayback = useCallback(() => {
    if (hlsRef.current) {
      hlsRef.current.destroy();
      hlsRef.current = null;
    }
    if (ffmpegSessionRef.current) {
      const id = ffmpegSessionRef.current;
      ffmpegSessionRef.current = null;
      void stopFfmpegHls(id);
    }
  }, []);

  // Buffering state tracking
  useEffect(() => {
    const v = videoRef.current;
    if (!v || target.embedUrl) return;
    const onWaiting = () => setBuffering(true);
    const onPlaying = () => { setBuffering(false); setFatalError(null); };
    const onCanPlay = () => setBuffering(false);
    const onError = () => {
      if (mode === 'direct') setMode('remux');
      else if (mode === 'remux') setMode('transcode');
      else setFatalError('Unable to decode this stream in browser.');
    };
    v.addEventListener('waiting', onWaiting);
    v.addEventListener('playing', onPlaying);
    v.addEventListener('canplay', onCanPlay);
    v.addEventListener('error', onError);
    return () => {
      v.removeEventListener('waiting', onWaiting);
      v.removeEventListener('playing', onPlaying);
      v.removeEventListener('canplay', onCanPlay);
      v.removeEventListener('error', onError);
    };
  }, [target.embedUrl, mode]);

  // Fullscreen state sync
  useEffect(() => {
    const onChange = () => setIsFullscreen(Boolean(document.fullscreenElement));
    document.addEventListener('fullscreenchange', onChange);
    return () => document.removeEventListener('fullscreenchange', onChange);
  }, []);

  // Close menus on outside click
  useEffect(() => {
    const onDocClick = (e: MouseEvent) => {
      if (speedMenuRef.current && !speedMenuRef.current.contains(e.target as Node)) setSpeedMenuOpen(false);
      if (qualityMenuRef.current && !qualityMenuRef.current.contains(e.target as Node)) setQualityMenuOpen(false);
    };
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, []);

  useEffect(() => {
    if (videoRef.current) videoRef.current.volume = volume;
  }, [volume]);

  // Apply subtitle styling from settings
  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;
    const cfg = state.settings.subtitleStyle;
    const size = state.settings.subtitleFontSizePx || 18;
    container.style.setProperty('--sub-font-size', `${size}px`);
    if (cfg?.textColorHex != null) {
      // textColorHex is ARGB-ish number; best-effort hex
    }
    container.style.setProperty('--sub-color', '#ffffff');
    const opacity = cfg?.backgroundOpacity != null ? cfg.backgroundOpacity : 0.72;
    container.style.setProperty('--sub-bg', `rgba(0,0,0,${opacity})`);
  }, [state.settings.subtitleFontSizePx, state.settings.subtitleStyle]);

  const persistProgress = useCallback(() => {
    const v = videoRef.current;
    const pos = target.embedUrl ? 10 : v && Number.isFinite(v.currentTime) ? Math.floor(v.currentTime) : 0;
    const dur = v && Number.isFinite(v.duration) ? Math.floor(v.duration) : 0;
    if (!target.embedUrl && pos < 2) return;

    recordHistory({
      id: target.media.id,
      imdbId: target.media.imdbId,
      type: target.media.type,
      title: target.media.title,
      poster: target.media.poster,
      backdrop: target.media.backdrop,
      episodeId: target.episodeId,
      episodeLabel: target.episodeLabel,
      season: target.season,
      episode: target.episode,
      isNextUp: false,
      positionSec: pos,
      durationSec: dur,
      updatedAt: Date.now(),
      lastStream: {
        streamTitle: target.streamTitle,
        url: target.url,
        embedUrl: target.embedUrl,
        headers: target.headers,
        notWebReady: target.notWebReady,
      },
    });

    // Advance Continue Watching to Next Up when >= 85% watched
    if (
      !advancedNextRef.current &&
      dur > 60 &&
      pos / dur >= 0.85 &&
      target.season != null &&
      target.episode != null &&
      target.episodes &&
      target.episodes.length > 0
    ) {
      advancedNextRef.current = true;
      advanceNextUp(target.media, target.season, target.episode, target.episodes);
    }
  }, [recordHistory, advanceNextUp, target]);

  const bumpChrome = useCallback(() => {
    setShowPauseCurtain(false);
    setChromeVisible(true);
    if (hideTimerRef.current) window.clearTimeout(hideTimerRef.current);
    hideTimerRef.current = window.setTimeout(() => {
      if (videoRef.current && !videoRef.current.paused) {
        setChromeVisible(false);
      }
    }, 3200);
  }, []);

  // Fetch IntroDB skip segments for this title/episode
  useEffect(() => {
    advancedNextRef.current = false;
    const imdbId = target.media.imdbId || (target.media.id.startsWith('tt') ? target.media.id : undefined);
    if (!imdbId || target.embedUrl) {
      setSkipSegments([]);
      return;
    }
    let cancelled = false;
    void fetchIntroSkipSegments({
      imdbId,
      season: target.season,
      episode: target.episode,
    }).then((segs) => {
      if (!cancelled) setSkipSegments(segs);
    });
    return () => {
      cancelled = true;
    };
  }, [target.media.id, target.media.imdbId, target.season, target.episode, target.embedUrl]);

  // 5-Second Apple TV+ / Netflix Pause Detail Curtain ("You're watching...")
  useEffect(() => {
    if (target.embedUrl) return;
    if (pauseCurtainTimerRef.current) window.clearTimeout(pauseCurtainTimerRef.current);
    if (playing || showStillWatching) {
      setShowPauseCurtain(false);
      return;
    }
    pauseCurtainTimerRef.current = window.setTimeout(() => {
      if (videoRef.current && videoRef.current.paused) {
        setShowPauseCurtain(true);
        setChromeVisible(false);
      }
    }, 5000);
    return () => {
      if (pauseCurtainTimerRef.current) window.clearTimeout(pauseCurtainTimerRef.current);
    };
  }, [playing, chromeVisible, showStillWatching, target.embedUrl]);

  usePlayerMediaEffect({
    target,
    mode,
    setMode,
    videoRef,
    hlsRef,
    ffmpegSessionRef,
    cleanupPlayback,
    currentTime,
    autoplay: state.settings.autoplay,
    setLiveError,
    setStatusText,
    onHlsLevels: (levels) => setHlsLevels(levels || []),
    onHlsLevelSwitched: (level) => setCurrentLevel(level),
  });

  // Save watch progress every 5s while playing (and stamp embed history on open)
  useEffect(() => {
    if (target.embedUrl) {
      persistProgress();
    }
    const t = window.setInterval(persistProgress, 5000);
    return () => {
      window.clearInterval(t);
      persistProgress();
    };
  }, [persistProgress, target.embedUrl]);

  // Auto-resume from saved position unless startOver is requested
  useEffect(() => {
    if (target.embedUrl || target.startOver) return;
    const prev = state.history.find(
      (h) => (h.imdbId || h.id) === (target.media.imdbId || target.media.id) &&
        !h.isNextUp &&
        (h.episodeId || '') === (target.episodeId || '')
    );
    const resumeFrom = target.resumeSec ?? prev?.positionSec ?? 0;
    const v = videoRef.current;
    if (!v || resumeFrom < 5) return;
    const onLoaded = () => {
      if (!v.duration || resumeFrom < v.duration - 15) {
        v.currentTime = resumeFrom;
        setResumedBannerSec(resumeFrom);
        window.setTimeout(() => setResumedBannerSec(null), 6500);
      }
    };
    v.addEventListener('loadedmetadata', onLoaded, { once: true });
    return () => v.removeEventListener('loadedmetadata', onLoaded);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [target.media.id, target.episodeId, target.embedUrl, target.resumeSec, target.startOver]);

  const handlePlayNextEpisode = useCallback(async () => {
    if (!nextEpisode || loadingNextEp) return;
    if (autoAdvanceCount >= 3) {
      videoRef.current?.pause();
      setShowStillWatching(true);
      return;
    }
    setLoadingNextEp(true);
    try {
      const imdbId = target.media.imdbId || (target.media.id.startsWith('tt') ? target.media.id : undefined);
      const hasDebrid = Boolean(
        state.accounts.realDebridKey ||
          state.accounts.torBoxKey ||
          state.accounts.allDebridKey ||
          state.accounts.premiumizeKey ||
          state.accounts.torrServeUrl
      );
      const [addonRes, directStreams] = await Promise.all([
        fetchStreams(state.addons, target.media.type, nextEpisode.id).catch(() => ({ streams: [] })),
        fetchDirectStreams({
          imdbId,
          type: target.media.type,
          season: nextEpisode.season,
          episode: nextEpisode.episode,
        }).catch(() => []),
      ]);

      const directHttp = addonRes.streams.find((s) => Boolean(s.url));
      const debridCand = hasDebrid ? addonRes.streams.find((s) => !s.url && Boolean(s.infoHash)) : undefined;
      const directNative = directStreams.find((s) => Boolean(s.url));
      const directEmbed = directStreams.find((s) => Boolean(s.embedUrl));

      const chosen = directHttp || directNative || debridCand || directEmbed;
      if (!chosen) {
        throw new Error('No playable stream found for the next episode');
      }

      let nextUrl = chosen.url;
      if (!nextUrl && chosen.infoHash) {
        const resolved = await resolveDebridTorrent({
          infoHash: chosen.infoHash,
          url: chosen.url,
          title: target.media.title,
          fileIdx: chosen.fileIdx,
          trackers: chosen.sources,
          debrid: state.accounts,
        });
        nextUrl = resolved.url;
      }

      setAutoAdvanceCount((c) => c + 1);
      onPlayTarget({
        media: target.media,
        episodeId: nextEpisode.id,
        episodeLabel: `S${nextEpisode.season} E${nextEpisode.episode} · ${nextEpisode.title}`,
        season: nextEpisode.season,
        episode: nextEpisode.episode,
        episodes: target.episodes,
        resumeSec: 0,
        startOver: true,
        streamTitle: chosen.name || chosen.addonName || 'Next Episode',
        url: nextUrl,
        embedUrl: chosen.embedUrl,
        headers: chosen.behaviorHints?.proxyHeaders?.request,
        notWebReady: chosen.behaviorHints?.notWebReady,
      });
    } catch (err) {
      setLiveError(err instanceof Error ? err.message : 'Unable to start next episode');
    } finally {
      setLoadingNextEp(false);
    }
  }, [
    nextEpisode,
    loadingNextEp,
    autoAdvanceCount,
    target,
    state.accounts,
    state.addons,
    onPlayTarget,
    setLiveError,
  ]);

  const togglePlay = useCallback(() => {
    const v = videoRef.current;
    if (!v) return;
    if (v.paused) void v.play().catch(() => {});
    else v.pause();
    bumpChrome();
  }, [bumpChrome]);

  const seekBy = useCallback(
    (delta: number) => {
      const v = videoRef.current;
      if (!v) return;
      v.currentTime = Math.max(0, Math.min(v.duration || 0, v.currentTime + delta));
      bumpChrome();
    },
    [bumpChrome]
  );

  const flashSeek = useCallback((side: 'left' | 'right') => {
    setSeekFlash({ side, key: Date.now() });
    window.setTimeout(() => setSeekFlash(null), 720);
  }, []);

  const toggleFullscreen = useCallback(() => {
    const el = containerRef.current;
    if (!el) return;
    if (!document.fullscreenElement) {
      void el.requestFullscreen?.().catch(() => {});
      setIsFullscreen(true);
    } else {
      void document.exitFullscreen?.().catch(() => {});
      setIsFullscreen(false);
    }
  }, []);

  const togglePip = useCallback(() => {
    const v = videoRef.current;
    if (!v || !document.pictureInPictureEnabled) return;
    if (document.pictureInPictureElement) {
      void document.exitPictureInPicture().catch(() => {});
    } else {
      void v.requestPictureInPicture().catch(() => {});
    }
  }, []);

  const sendScrobble = useCallback(
    (action: 'start' | 'pause' | 'stop') => {
      const imdbId = target.media.imdbId || (target.media.id.startsWith('tt') ? target.media.id : '');
      if (!imdbId) return;
      const v = videoRef.current;
      const progress =
        v && Number.isFinite(v.duration) && v.duration > 0
          ? Math.round((v.currentTime / v.duration) * 100)
          : 0;
      const epMatch = target.episodeLabel?.match(/S(\d+)\s*E(\d+)/i);
      const season = target.season ?? (epMatch ? Number(epMatch[1]) : undefined);
      const episode = target.episode ?? (epMatch ? Number(epMatch[2]) : undefined);

      if (state.accounts.traktAccessToken && state.accounts.traktClientId) {
        void traktScrobble({
          clientId: state.accounts.traktClientId,
          accessToken: state.accounts.traktAccessToken,
          action,
          type: target.media.type,
          imdbId,
          season,
          episode,
          progress,
        });
      }
      if (state.accounts.simklAccessToken && state.accounts.simklClientId) {
        void simklScrobble({
          clientId: state.accounts.simklClientId,
          accessToken: state.accounts.simklAccessToken,
          action,
          type: target.media.type,
          imdbId,
          season,
          episode,
          progress,
        });
      }
    },
    [
      state.accounts.traktAccessToken,
      state.accounts.traktClientId,
      state.accounts.simklAccessToken,
      state.accounts.simklClientId,
      target,
    ]
  );

  const handleClose = useCallback(() => {
    sendScrobble('stop');
    persistProgress();
    cleanupPlayback();
    onClose();
  }, [sendScrobble, persistProgress, cleanupPlayback, onClose]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName?.toLowerCase();
      if (tag === 'input' || tag === 'textarea' || tag === 'select') return;
      if (e.key === 'Escape') {
        if (document.fullscreenElement) {
          void document.exitFullscreen?.().catch(() => {});
        } else {
          handleClose();
        }
        return;
      }
      if (target.embedUrl) return;
      const v = videoRef.current;
      if (e.key === ' ' || e.key.toLowerCase() === 'k') {
        e.preventDefault();
        togglePlay();
      } else if (e.key === 'ArrowLeft' || e.key.toLowerCase() === 'j') {
        seekBy(-10);
        flashSeek('left');
      } else if (e.key === 'ArrowRight' || e.key.toLowerCase() === 'l') {
        seekBy(10);
        flashSeek('right');
      } else if (e.key === 'ArrowUp') {
        if (v) { v.volume = clampNumber(v.volume + 0.1, 0, 1); setVolume(v.volume); }
      } else if (e.key === 'ArrowDown') {
        if (v) { v.volume = clampNumber(v.volume - 0.1, 0, 1); setVolume(v.volume); }
      } else if (e.key.toLowerCase() === 'f') {
        toggleFullscreen();
      } else if (e.key.toLowerCase() === 'm') {
        if (v) { v.muted = !v.muted; setMuted(v.muted); }
      } else if (/^[0-9]$/.test(e.key)) {
        if (v && v.duration) {
          const pct = Number(e.key) / 10;
          v.currentTime = v.duration * pct;
          setCurrentTime(v.currentTime);
        }
      } else if (e.key.toLowerCase() === 'c') {
        // toggle subtitles off/on
        if (target.subtitles && target.subtitles.length > 0) {
          setSelectedSubUrl((prev) => (prev ? '' : target.subtitles![0].url));
        }
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [handleClose, seekBy, toggleFullscreen, togglePlay, target.embedUrl, target.subtitles, flashSeek]);

  // Web embed iframe player (no sandbox attribute by default so hosts never trigger "Please Disable Sandbox")
  if (target.embedUrl) {
    return (
      <div ref={containerRef} className="player-overlay">
        <div
          className="player-chrome-top"
          style={{
            position: 'relative',
            background: '#09090e',
            borderBottom: '1px solid rgba(255,255,255,0.1)',
            padding: '12px 20px',
          }}
        >
          <div>
            <div style={{ fontWeight: 800, fontSize: 16.5 }}>
              {target.media.title}
              {target.episodeLabel ? ` · ${target.episodeLabel}` : ''}
            </div>
            <div className="muted" style={{ fontSize: 12 }}>
              {target.streamTitle} · {adShieldOn ? 'Strict Sandbox Active' : 'Compatible Embed Mode'}
            </div>
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
            {nextEpisode && (
              <button
                type="button"
                className="btn-glass btn-sm"
                disabled={loadingNextEp}
                onClick={() => void handlePlayNextEpisode()}
              >
                <SkipForward size={14} />
                Next · S{nextEpisode.season} E{nextEpisode.episode}
              </button>
            )}
            <button
              type="button"
              className={`btn-glass btn-sm ${adShieldOn ? 'active' : ''}`}
              title="Strict popup sandbox (off by default — hosts like VidFast show 'Please Disable Sandbox' when enabled)"
              onClick={() => setAdShieldOn((v) => !v)}
            >
              {adShieldOn ? <ShieldCheck size={14} /> : <ShieldOff size={14} />}
              Sandbox: {adShieldOn ? 'ON' : 'OFF'}
            </button>
            <button type="button" className="iconpill" aria-label="Fullscreen" onClick={toggleFullscreen}>
              {isFullscreen ? <Minimize size={16} /> : <Maximize size={16} />}
            </button>
            <a
              href={safeHref(target.embedUrl)}
              target="_blank"
              rel="noopener noreferrer"
              className="btn-glass btn-sm"
            >
              <ExternalLink size={14} />
              Pop Out
            </a>
            <button type="button" className="iconpill" aria-label="Close player" onClick={handleClose}>
              <X size={18} />
            </button>
          </div>
        </div>
        {safeEmbedUrl !== '#' && (
        <iframe
          key={`${safeEmbedUrl}-${adShieldOn ? 'shielded' : 'open'}`}
          src={safeEmbedUrl}
          title={target.streamTitle}
          style={{ flex: 1, width: '100%', border: 0, background: '#000' }}
          sandbox={
            adShieldOn
              ? 'allow-scripts allow-same-origin allow-forms allow-presentation'
              : undefined
          }
          allow="autoplay; encrypted-media; picture-in-picture; fullscreen"
          allowFullScreen
          referrerPolicy="origin"
        />
        )}
      </div>
    );
  }

  return (
    <div
      ref={containerRef}
      className="player-overlay"
      onMouseMove={bumpChrome}
      onClick={bumpChrome}
    >
      <div className="player-video-wrap" style={{ position: 'relative' }}>
        <canvas ref={ambientCanvasRef} className="player-ambient-canvas" width={64} height={36} aria-hidden="true" />
        <video
          ref={videoRef}
          className="player-video"
          playsInline
          crossOrigin="anonymous"
          onPlay={() => {
            setPlaying(true);
            setShowPauseCurtain(false);
            sendScrobble('start');
          }}
          onPause={() => {
            setPlaying(false);
            setChromeVisible(true);
            sendScrobble('pause');
          }}
          onTimeUpdate={(e) => setCurrentTime(e.currentTarget.currentTime)}
          onDurationChange={(e) => setDuration(e.currentTarget.duration || 0)}
          onEnded={() => {
            persistProgress();
            if (nextEpisode && state.settings.autoplay) {
              void handlePlayNextEpisode();
            }
          }}
          onClick={(e) => {
            e.stopPropagation();
            const rect = (e.currentTarget as HTMLVideoElement).getBoundingClientRect();
            const x = (e.clientX - rect.left) / rect.width;
            const now = Date.now();
            const last = lastTapRef.current;
            if (last && now - last.time < 320 && Math.abs(x - last.x) < 0.18) {
              lastTapRef.current = null;
              if (x < 0.35) {
                seekBy(-10);
                flashSeek('left');
              } else if (x > 0.65) {
                seekBy(10);
                flashSeek('right');
              } else {
                togglePlay();
              }
              return;
            }
            lastTapRef.current = { time: now, x };
            window.setTimeout(() => {
              const l = lastTapRef.current;
              if (l && l.time === now) {
                if (showPauseCurtain) {
                  setShowPauseCurtain(false);
                  setChromeVisible(true);
                } else {
                  togglePlay();
                }
                lastTapRef.current = null;
              }
            }, 320);
          }}
        >
          {selectedSubUrl && (
            <track
              kind="subtitles"
              src={proxyStreamUrl(selectedSubUrl)}
              default
              label="Selected subtitle"
            />
          )}
        </video>

        {buffering && !fatalError && (
          <div className="player-buffering" aria-live="polite" aria-label="Buffering">
            <div className="player-spinner" />
          </div>
        )}

        {seekFlash && (
          <div
            key={seekFlash.key}
            className={`player-seek-flash ${seekFlash.side}`}
            aria-hidden="true"
          >
            <span>{seekFlash.side === 'left' ? '⏪ 10s' : '10s ⏩'}</span>
          </div>
        )}

        {fatalError && (
          <div className="player-error-panel" role="alertdialog" aria-label="Playback error">
            <div className="player-error-card">
              <AlertTriangle size={32} style={{ color: '#fca5a5', marginBottom: 12 }} />
              <h3 style={{ margin: '0 0 8px', fontSize: 18 }}>Playback failed</h3>
              <p className="muted" style={{ margin: '0 0 16px', fontSize: 13 }}>{fatalError}</p>
              <div style={{ display: 'flex', gap: 10, justifyContent: 'center' }}>
                <button
                  type="button"
                  className="btn-primary"
                  onClick={() => {
                    setFatalError(null);
                    setMode('direct');
                    setStatusText('Loading stream…');
                  }}
                >
                  <RefreshCw size={14} />
                  Retry
                </button>
                <button type="button" className="btn-glass" onClick={handleClose}>
                  Close
                </button>
              </div>
            </div>
          </div>
        )}

        {statusText && (
          <div
            className="glass-card"
            style={{ position: 'absolute', padding: '12px 20px', pointerEvents: 'none' }}
          >
            {statusText}
          </div>
        )}

        {/* Resumed from MM:SS · Start Over Pill */}
        <AnimatePresence>
          {resumedBannerSec !== null && !showPauseCurtain && (
            <motion.div
              className="player-resume-pill"
              initial={{ opacity: 0, y: -12 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, y: -12 }}
              onClick={(e) => e.stopPropagation()}
            >
              <span>Resumed from {formatTime(resumedBannerSec)}</span>
              <button
                type="button"
                className="btn-glass btn-sm"
                style={{ padding: '4px 11px', fontSize: 12 }}
                onClick={() => {
                  if (videoRef.current) videoRef.current.currentTime = 0;
                  setResumedBannerSec(null);
                }}
              >
                <RotateCcw size={12} />
                Start Over
              </button>
            </motion.div>
          )}
        </AnimatePresence>

        {/* Skip Intro / Recap / Credits + Next Episode Floating Pills */}
        <AnimatePresence>
          {(activeSkipSegment || showNextEpisodePill) && !showPauseCurtain && !showStillWatching && (
            <motion.div
              className="player-floating-pills"
              style={{ bottom: chromeVisible ? 124 : 30 }}
              initial={{ opacity: 0, scale: 0.92, y: 8 }}
              animate={{ opacity: 1, scale: 1, y: 0 }}
              exit={{ opacity: 0, scale: 0.92, y: 8 }}
              onClick={(e) => e.stopPropagation()}
            >
              {activeSkipSegment && (
                <button
                  type="button"
                  className="btn-glass"
                  onClick={() => {
                    if (videoRef.current) {
                      const targetSec = Math.min(activeSkipSegment.endSec, duration || activeSkipSegment.endSec);
                      videoRef.current.currentTime = targetSec;
                      setCurrentTime(targetSec);
                    }
                  }}
                >
                  <FastForward size={16} />
                  {activeSkipSegment.label}
                </button>
              )}
              {showNextEpisodePill && nextEpisode && (
                <button
                  type="button"
                  className="btn-primary"
                  disabled={loadingNextEp}
                  onClick={() => void handlePlayNextEpisode()}
                >
                  <SkipForward size={16} />
                  Next · S{nextEpisode.season} E{nextEpisode.episode}
                </button>
              )}
            </motion.div>
          )}
        </AnimatePresence>

        {/* "Are you still watching?" Binge Check */}
        <AnimatePresence>
          {showStillWatching && (
            <motion.div
              className="modal"
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              onClick={(e) => e.stopPropagation()}
            >
              <div className="modal-card stack" style={{ textAlign: 'center', alignItems: 'center' }}>
                <h3 style={{ margin: 0, fontSize: 22 }}>Are you still watching?</h3>
                <p className="muted" style={{ margin: 0 }}>
                  {target.media.title}
                  {nextEpisode ? ` · Up next: S${nextEpisode.season} E${nextEpisode.episode}` : ''}
                </p>
                <div style={{ display: 'flex', gap: 10 }}>
                  <button type="button" className="btn-glass" onClick={handleClose}>
                    Exit Player
                  </button>
                  <button
                    type="button"
                    className="btn-primary"
                    onClick={() => {
                      setAutoAdvanceCount(0);
                      setShowStillWatching(false);
                      void handlePlayNextEpisode();
                    }}
                  >
                    Continue Watching
                  </button>
                </div>
              </div>
            </motion.div>
          )}
        </AnimatePresence>

        {/* Apple TV+ / Netflix 5-Second Pause Detail Curtain */}
        <AnimatePresence>
          {showPauseCurtain && (
            <motion.div
              className="pause-curtain"
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={{ duration: 0.35, ease: 'easeOut' }}
              onClick={(e) => {
                e.stopPropagation();
                setShowPauseCurtain(false);
                setChromeVisible(true);
              }}
            >
              {(target.media.backdrop || target.media.poster) && (
                <SmartImage
                  src={target.media.backdrop || target.media.poster}
                  id={target.media.id}
                  imdbId={target.media.imdbId}
                  kind="background"
                  alt=""
                  className="pause-curtain-bg"
                  eager
                  hideOnFail
                />
              )}
              <div className="pause-curtain-scrim" />
              <motion.div
                className="pause-curtain-info"
                initial={{ opacity: 0, y: 18 }}
                animate={{ opacity: 1, y: 0 }}
                transition={{ duration: 0.4, ease: [0.22, 1, 0.36, 1] }}
              >
                <div className="hero-kicker">You&apos;re Watching</div>
                {target.media.logo && (
                  <SmartImage
                    src={target.media.logo}
                    id={target.media.id}
                    imdbId={target.media.imdbId}
                    kind="logo"
                    alt={target.media.title}
                    className="hero-logo"
                    eager
                    hideOnFail
                    onLoadSuccess={() => setCurtainLogoLoaded(true)}
                    onAllFailed={() => setCurtainLogoLoaded(false)}
                  />
                )}
                {(!target.media.logo || !curtainLogoLoaded) && (
                  <h2 className="pause-curtain-title">{target.media.title}</h2>
                )}
                {target.episodeLabel && (
                  <div style={{ fontSize: 18, fontWeight: 700, color: '#9ad1ff', marginBottom: 8 }}>
                    {target.episodeLabel}
                  </div>
                )}
                <div className="hero-meta">
                  <span className="badge">{target.media.type.toUpperCase()}</span>
                  {target.media.year && <span>{target.media.year}</span>}
                  {target.media.rating && (
                    <span style={{ color: '#f5c518', fontWeight: 700 }}>★ {target.media.rating}</span>
                  )}
                  {target.media.genres?.slice(0, 3).map((g) => (
                    <span key={g} className="muted">
                      {g}
                    </span>
                  ))}
                </div>
                {target.media.overview && (
                  <p className="hero-overview" style={{ marginBottom: 18 }}>
                    {target.media.overview}
                  </p>
                )}
                <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
                  <button
                    type="button"
                    className="btn-primary"
                    onClick={(e) => {
                      e.stopPropagation();
                      togglePlay();
                    }}
                  >
                    <Play size={16} fill="currentColor" />
                    Resume
                  </button>
                  <span className="muted" style={{ fontSize: 13 }}>
                    Paused at {formatTime(currentTime)}
                  </span>
                </div>
              </motion.div>
            </motion.div>
          )}
        </AnimatePresence>

        <div className="player-chrome-top" style={{ opacity: chromeVisible && !showPauseCurtain ? 1 : 0 }}>
          <div>
            <div style={{ fontWeight: 800, fontSize: 18 }}>
              {target.media.title}
              {target.episodeLabel ? ` · ${target.episodeLabel}` : ''}
            </div>
            <div className="muted" style={{ fontSize: 12.5 }}>
              {target.streamTitle}
            </div>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            {hlsLevels.length > 0 && (
              <div ref={qualityMenuRef} style={{ position: 'relative' }}>
                <button
                  type="button"
                  className="btn-glass btn-sm"
                  aria-haspopup="menu"
                  aria-expanded={qualityMenuOpen}
                  onClick={(e) => {
                    e.stopPropagation();
                    setQualityMenuOpen((v) => !v);
                  }}
                >
                  <Gauge size={14} />
                  {currentLevel >= 0 && hlsLevels[currentLevel]
                    ? `${hlsLevels[currentLevel].height || '?'}p`
                    : 'Auto'}
                  <ChevronDown size={12} />
                </button>
                {qualityMenuOpen && (
                  <div className="player-quality-menu" role="menu">
                    <button
                      type="button"
                      role="menuitem"
                      className={currentLevel === -1 ? 'active' : ''}
                      onClick={(e) => {
                        e.stopPropagation();
                        if (hlsRef.current) hlsRef.current.currentLevel = -1;
                        setCurrentLevel(-1);
                        setQualityMenuOpen(false);
                      }}
                    >
                      Auto
                    </button>
                    {hlsLevels.map((lvl, idx) => (
                      <button
                        key={lvl.id ?? idx}
                        type="button"
                        role="menuitem"
                        className={currentLevel === idx ? 'active' : ''}
                        onClick={(e) => {
                          e.stopPropagation();
                          if (hlsRef.current) hlsRef.current.currentLevel = idx;
                          setCurrentLevel(idx);
                          setQualityMenuOpen(false);
                        }}
                      >
                        {lvl.height ? `${lvl.height}p` : lvl.name || `Level ${idx + 1}`}
                        {lvl.bitrate ? ` · ${Math.round(lvl.bitrate / 1000)}kbps` : ''}
                      </button>
                    ))}
                  </div>
                )}
              </div>
            )}
            <button
              type="button"
              className="btn-glass btn-sm"
              title="Ambient edge glow"
              onClick={(e) => {
                e.stopPropagation();
                setAmbientOn((v) => !v);
              }}
            >
              ✨ {ambientOn ? 'On' : 'Off'}
            </button>
            <button
              type="button"
              className="btn-glass btn-sm"
              title="Switch playback pipeline (Direct / ffmpeg Remux / ffmpeg Transcode)"
              onClick={(e) => {
                e.stopPropagation();
                setMode((m) =>
                  m === 'direct' ? 'remux' : m === 'remux' ? 'transcode' : 'direct'
                );
              }}
            >
              <Cpu size={14} />
              Mode: {mode}
            </button>
            <button
              type="button"
              className="iconpill"
              aria-label="Close player"
              onClick={(e) => {
                e.stopPropagation();
                handleClose();
              }}
            >
              <X size={18} />
            </button>
          </div>
        </div>

        <div
          className="player-chrome-bottom player-glass-bar"
          style={{ opacity: chromeVisible && !showPauseCurtain ? 1 : 0 }}
          onClick={(e) => e.stopPropagation()}
        >
          <input
            type="range"
            className="seekbar"
            aria-label="Seek"
            min={0}
            max={duration || 100}
            value={Math.min(currentTime, duration || 100)}
            onChange={(e) => {
              const v = videoRef.current;
              if (v) {
                v.currentTime = Number(e.target.value);
                setCurrentTime(Number(e.target.value));
              }
            }}
          />

          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', gap: 10 }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
              <button type="button" className="iconpill" aria-label={playing ? 'Pause' : 'Play'} onClick={togglePlay}>
                {playing ? <Pause size={17} /> : <Play size={17} />}
              </button>
              <button type="button" className="iconpill" aria-label="Rewind 10 seconds" onClick={() => seekBy(-10)}>
                <RotateCcw size={16} />
              </button>
              <button type="button" className="iconpill" aria-label="Forward 10 seconds" onClick={() => seekBy(10)}>
                <RotateCw size={16} />
              </button>
              <button
                type="button"
                className="iconpill"
                aria-label={muted ? 'Unmute' : 'Mute'}
                onClick={() => {
                  const v = videoRef.current;
                  if (v) {
                    v.muted = !v.muted;
                    setMuted(v.muted);
                  }
                }}
              >
                {muted ? <VolumeX size={16} /> : <Volume2 size={16} />}
              </button>
              <input
                type="range"
                min={0}
                max={1}
                step={0.01}
                value={muted ? 0 : volume}
                className="player-vol-slider"
                aria-label="Volume"
                onChange={(e) => {
                  const val = Number(e.target.value);
                  setVolume(val);
                  const v = videoRef.current;
                  if (v) {
                    v.volume = val;
                    v.muted = val === 0;
                    setMuted(v.muted);
                  }
                }}
                style={{ width: 80 }}
              />
              <span className="mono" style={{ fontSize: 13 }}>
                {formatTime(currentTime)} / {formatTime(duration)}
              </span>
            </div>

            <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
              {target.subtitles && target.subtitles.length > 0 && (
                <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12.5 }}>
                  <Subtitles size={15} />
                  <select
                    className="input"
                    style={{ width: 'auto', padding: '5px 10px', fontSize: 12.5 }}
                    value={selectedSubUrl}
                    onChange={(e) => setSelectedSubUrl(e.target.value)}
                  >
                    <option value="" style={{ background: '#13131a' }}>
                      Subtitles: Off
                    </option>
                    {target.subtitles.slice(0, 30).map((s, idx) => (
                      <option key={`${s.url}-${idx}`} value={s.url} style={{ background: '#13131a' }}>
                        {s.lang || 'Unknown'} {s.addonName ? `(${s.addonName})` : ''}
                      </option>
                    ))}
                  </select>
                </label>
              )}

              <div ref={speedMenuRef} style={{ position: 'relative' }}>
                <button
                  type="button"
                  className="btn-glass btn-sm"
                  aria-haspopup="menu"
                  aria-expanded={speedMenuOpen}
                  onClick={(e) => {
                    e.stopPropagation();
                    setSpeedMenuOpen((v) => !v);
                  }}
                >
                  {speed}x <ChevronDown size={12} />
                </button>
                {speedMenuOpen && (
                  <div className="player-speed-menu" role="menu">
                    {SPEED_OPTIONS.map((s) => (
                      <button
                        key={s}
                        type="button"
                        role="menuitem"
                        className={speed === s ? 'active' : ''}
                        onClick={(e) => {
                          e.stopPropagation();
                          setSpeed(s);
                          if (videoRef.current) videoRef.current.playbackRate = s;
                          setSpeedMenuOpen(false);
                        }}
                      >
                        {s}x
                      </button>
                    ))}
                  </div>
                )}
              </div>

              {typeof document !== 'undefined' && document.pictureInPictureEnabled && (
                <button type="button" className="iconpill" aria-label="Picture in Picture" onClick={togglePip}>
                  <PictureInPicture2 size={16} />
                </button>
              )}

              <button type="button" className="iconpill" aria-label="Fullscreen" onClick={toggleFullscreen}>
                {isFullscreen ? <Minimize size={16} /> : <Maximize size={16} />}
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
