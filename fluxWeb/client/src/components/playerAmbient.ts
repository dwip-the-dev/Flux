import React from 'react';

export const AMBIENT_SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 2] as const;

export function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

/**
 * Samples the playing video into a low-res canvas so it can be blurred into an
 * Ambilight-style glow behind the player. Runs only when enabled and when the
 * user has not requested reduced motion.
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
    const w = canvas.width;
    const h = canvas.height;
    let raf = 0;
    let alive = true;

    const draw = () => {
      if (!alive) return;
      if (!video.paused && !video.ended && video.readyState >= 2) {
        try {
          ctx.imageSmoothingEnabled = true;
          ctx.imageSmoothingQuality = 'low';
          ctx.drawImage(video, 0, 0, w, h);
        } catch {
          // Cross-origin / tainted canvas: silently skip sampling.
        }
      }
      raf = requestAnimationFrame(draw);
    };
    raf = requestAnimationFrame(draw);
    return () => {
      alive = false;
      cancelAnimationFrame(raf);
    };
  }, [videoRef, canvasRef, enabled]);
}