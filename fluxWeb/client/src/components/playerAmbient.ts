import React from 'react';

export const AMBIENT_SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 2] as const;

export function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

/**
 * videoglow defaults (github.com/brunos3d/video-ambilight):
 *   blur 80px, opacity 0.5, saturate 3x, scale 1.15
 */
const GLOW_BLUR = 80;
const GLOW_OPACITY = 0.5;
const GLOW_SATURATION = 3;
const GLOW_SCALE = 1.15;
const GLOW_RESOLUTION = 160; // long edge of the internal buffer, like @videoglow/core
const GLOW_FPS = 30;

/**
 * Ambilight glow for the FluxWeb player, following the videoglow approach:
 * the video frame is drawn into a small canvas (long edge 160px) placed
 * behind the video, scaled 1.15x around the picture rect and blurred with a
 * CSS filter (blur 80px, saturate 300%, opacity 0.5) so the compositor does
 * the blur. Pixels are never read back, so cross-origin video works too.
 *
 * The glow canvas is positioned to the video's *contained* picture rect (the
 * video element may be letterboxed inside the wrap), so the glow hugs the
 * video's own aspect ratio and never paints over the picture area.
 */
export function useAmbientGlow(
  videoRef: React.RefObject<HTMLVideoElement | null>,
  canvasRef: React.RefObject<HTMLCanvasElement | null>,
  enabled: boolean
): void {
  React.useEffect(() => {
    if (!enabled) return;
    const video = videoRef.current;
    const canvas = canvasRef.current;
    if (!video || !canvas) return;
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;

    const ctx = canvas.getContext('2d', { alpha: true });
    if (!ctx) return;
    let raf = 0;
    let alive = true;
    let last = 0;
    const interval = 1000 / GLOW_FPS;

    const layout = () => {
      const vw = video.videoWidth;
      const vh = video.videoHeight;
      if (vw <= 0 || vh <= 0) return false;
      // Contain-fit the picture inside the video element's box (object-fit: contain).
      // Coordinates are relative to the positioned ancestor (.player-video-wrap)
      // because the canvas is absolute inside it.
      const rect = video.getBoundingClientRect();
      const parent = canvas.offsetParent as HTMLElement | null;
      const pr = parent ? parent.getBoundingClientRect() : { left: 0, top: 0 };
      const boxW = rect.width;
      const boxH = rect.height;
      if (boxW <= 0 || boxH <= 0) return false;
      const scale = Math.min(boxW / vw, boxH / vh);
      const pw = vw * scale;
      const ph = vh * scale;
      const px = rect.left - pr.left + (boxW - pw) / 2;
      const py = rect.top - pr.top + (boxH - ph) / 2;
      // The glow layer is the picture rect scaled 1.15x around its center.
      const innerW = pw * GLOW_SCALE;
      const innerH = ph * GLOW_SCALE;
      // The canvas itself keeps the picture's aspect; CSS scale/position it
      // so the scaled layer is centered on the picture.
      const left = px + (pw - innerW) / 2;
      const top = py + (ph - innerH) / 2;
      const bufLong = Math.min(GLOW_RESOLUTION, Math.max(vw, vh));
      const bufScale = bufLong / Math.max(vw, vh);
      const bw = Math.max(2, Math.round(vw * bufScale));
      const bh = Math.max(2, Math.round(vh * bufScale));
      if (canvas.width !== bw || canvas.height !== bh) {
        canvas.width = bw;
        canvas.height = bh;
      }
      const cs = canvas.style;
      cs.left = `${left}px`;
      cs.top = `${top}px`;
      cs.width = `${innerW}px`;
      cs.height = `${innerH}px`;
      cs.filter = `blur(${GLOW_BLUR}px) saturate(${GLOW_SATURATION * 100}%)`;
      cs.opacity = `${GLOW_OPACITY}`;
      return true;
    };

    const draw = (now: number) => {
      if (!alive) return;
      raf = requestAnimationFrame(draw);
      if (now - last < interval) return;
      last = now;
      if (video.readyState < 2 || video.paused || video.ended) return;
      try {
        const wasZero = canvas.width === 0 || canvas.height === 0;
        if (wasZero) {
          // First frame: ensure size/layout is set before drawing.
          if (!layout()) return;
        } else {
          layout();
        }
        ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
      } catch {
        // Cross-origin / tainted video: silently skip sampling.
      }
    };

    // Keep layout in sync when the window resizes or the video metadata loads.
    const onResize = () => layout();
    window.addEventListener('resize', onResize);
    video.addEventListener('loadedmetadata', onResize);
    layout();
    raf = requestAnimationFrame(draw);
    return () => {
      alive = false;
      cancelAnimationFrame(raf);
      window.removeEventListener('resize', onResize);
      video.removeEventListener('loadedmetadata', onResize);
    };
  }, [videoRef, canvasRef, enabled]);
}
