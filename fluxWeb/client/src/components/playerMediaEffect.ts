import React from 'react';
import Hls from 'hls.js';
import { proxyStreamUrl, startFfmpegHls, stopFfmpegHls } from '../lib/api';
import type { PlayerTarget } from '../types/flux';

interface Args {
  target: PlayerTarget;
  mode: 'direct' | 'remux' | 'transcode';
  setMode: React.Dispatch<React.SetStateAction<'direct' | 'remux' | 'transcode'>>;
  videoRef: React.RefObject<HTMLVideoElement | null>;
  hlsRef: React.MutableRefObject<Hls | null>;
  ffmpegSessionRef: React.MutableRefObject<string | null>;
  cleanupPlayback: () => void;
  currentTime: number;
  autoplay: boolean;
  setLiveError: (msg: string | null) => void;
  setStatusText: React.Dispatch<React.SetStateAction<string>>;
  onHlsLevels?: (levels: Hls['levels']) => void;
  onHlsLevelSwitched?: (level: number) => void;
}

export function usePlayerMediaEffect(args: Args): void {
  const {
    target,
    mode,
    setMode,
    videoRef,
    hlsRef,
    ffmpegSessionRef,
    cleanupPlayback,
    currentTime,
    autoplay,
    setLiveError,
    setStatusText,
    onHlsLevels,
    onHlsLevelSwitched,
  } = args;

  React.useEffect(() => {
    if (target.embedUrl) return;
    let cancelled = false;
    const video = videoRef.current;
    const sourceUrl = target.url;
    if (!video || !sourceUrl) return;

    cleanupPlayback();

    const attachMediaSource = (mediaUrl: string, isHlsUrl: boolean) => {
      if (cancelled) return;
      if (isHlsUrl && Hls.isSupported()) {
        const hls = new Hls({
          enableWorker: true,
          lowLatencyMode: false,
        });
        hlsRef.current = hls;
        hls.loadSource(mediaUrl);
        hls.attachMedia(video);
        hls.on(Hls.Events.MANIFEST_PARSED, () => {
          setStatusText('');
          if (onHlsLevels) onHlsLevels(hls.levels);
          if (autoplay) {
            void video.play().catch(() => {});
          }
        });
        hls.on(Hls.Events.LEVELS_UPDATED, (_, data) => {
          if (onHlsLevels) onHlsLevels(data.levels as unknown as Hls['levels']);
        });
        hls.on(Hls.Events.LEVEL_SWITCHED, (_, data) => {
          if (onHlsLevelSwitched) onHlsLevelSwitched(data.level);
        });
        hls.on(Hls.Events.ERROR, (_, data) => {
          if (data.fatal) {
            if (mode === 'direct') {
              setMode('remux');
            } else if (mode === 'remux') {
              setMode('transcode');
            } else {
              setLiveError(`Playback error: ${data.details}`);
            }
          }
        });
      } else {
        video.src = mediaUrl;
        setStatusText('');
        if (autoplay) {
          void video.play().catch(() => {});
        }
      }
    };

    const start = async () => {
      if (mode === 'direct') {
        const proxied = proxyStreamUrl(sourceUrl, target.headers);
        const isHls = /\.m3u8(\?|$)/i.test(sourceUrl);
        setStatusText('Loading stream…');
        attachMediaSource(proxied, isHls);
      } else {
        setStatusText(
          mode === 'transcode'
            ? 'Starting ffmpeg H.264 transcode…'
            : 'Starting ffmpeg HLS remux…'
        );
        try {
          const sess = await startFfmpegHls({
            url: sourceUrl,
            headers: target.headers,
            startSec: currentTime > 5 ? currentTime : 0,
            mode,
          });
          if (cancelled) {
            void stopFfmpegHls(sess.sessionId);
            ffmpegSessionRef.current = null;
            return;
          }
          ffmpegSessionRef.current = sess.sessionId;
          attachMediaSource(sess.playlistUrl, true);
        } catch (err) {
          if (!cancelled) {
            const msg = err instanceof Error ? err.message : 'ffmpeg failed';
            if (mode === 'remux') {
              setMode('transcode');
            } else {
              setStatusText(`Playback failed: ${msg}`);
              setLiveError(msg);
            }
          }
        }
      }
    };

    void start();
    return () => {
      cancelled = true;
      cleanupPlayback();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [target.url, target.embedUrl, mode]);
}