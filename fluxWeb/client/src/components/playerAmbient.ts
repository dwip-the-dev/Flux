import React from 'react';

export const AMBIENT_SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 2] as const;

export function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

const SAMPLE_W = 32;
const SAMPLE_H = 18;

let sampleCanvas: HTMLCanvasElement | null = null;

function getSampleCanvas(): HTMLCanvasElement {
  if (!sampleCanvas) {
    sampleCanvas = document.createElement('canvas');
    sampleCanvas.width = SAMPLE_W;
    sampleCanvas.height = SAMPLE_H;
  }
  return sampleCanvas;
}

/**
 * Samples the playing video into a low-res offscreen canvas, averages the
 * four edge strips, and paints them as soft radial glows around the player.
 *
 * The displayed colors are low-pass filtered each frame (fast attack, slower
 * release) so hue changes crossfade smoothly instead of snapping — the old
 * code copied the whole frame stretched into a blurred canvas, which strobed
 * and bled over the picture. Glows fade to zero at the centre so the video
 * itself stays clean.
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

    // Smoothed edge state: [r, g, b, alpha] in 0..1.
    const edges: Record<'left' | 'right' | 'top' | 'bottom', [number, number, number, number]> = {
      left: [0, 0, 0, 0],
      right: [0, 0, 0, 0],
      top: [0, 0, 0, 0],
      bottom: [0, 0, 0, 0],
    };
    const samples: Record<'left' | 'right' | 'top' | 'bottom', [number, number, number, number]> = {
      left: [0, 0, 0, 0],
      right: [0, 0, 0, 0],
      top: [0, 0, 0, 0],
      bottom: [0, 0, 0, 0],
    };
    let last = performance.now();

    const readEdges = () => {
      try {
        const buf = getSampleCanvas();
        const bctx = buf.getContext('2d', { willReadFrequently: true });
        if (!bctx) return;
        bctx.drawImage(video, 0, 0, SAMPLE_W, SAMPLE_H);
        const data = bctx.getImageData(0, 0, SAMPLE_W, SAMPLE_H).data;
        const accum = (
          x0: number, x1: number, y0: number, y1: number,
          out: [number, number, number, number]
        ) => {
          let r = 0, g = 0, b = 0, n = 0;
          for (let y = y0; y < y1; y++) {
            for (let x = x0; x < x1; x++) {
              const i = (y * SAMPLE_W + x) * 4;
              r += data[i]; g += data[i + 1]; b += data[i + 2]; n++;
            }
          }
          if (n > 0) {
            const rr = r / n / 255;
            const gg = g / n / 255;
            const bb = b / n / 255;
            const luma = rr * 0.2126 + gg * 0.7152 + bb * 0.0722;
            const alpha = Math.min(1, Math.max(0, (luma - 0.04) / 0.42));
            // Slight saturation lift so dim scenes still cast visible light.
            const boost = 1 + 0.2 * alpha;
            out[0] = Math.min(1, (rr - luma) * boost + luma);
            out[1] = Math.min(1, (gg - luma) * boost + luma);
            out[2] = Math.min(1, (bb - luma) * boost + luma);
            out[3] = alpha;
          }
        };
        accum(0, 4, 4, SAMPLE_H - 4, samples.left);
        accum(SAMPLE_W - 4, SAMPLE_W, 4, SAMPLE_H - 4, samples.right);
        accum(4, SAMPLE_W - 4, 0, 3, samples.top);
        accum(4, SAMPLE_W - 4, SAMPLE_H - 3, SAMPLE_H, samples.bottom);
      } catch {
        // Cross-origin / tainted video: silently skip sampling.
      }
    };

    const draw = (now: number) => {
      if (!alive) return;
      const dt = Math.min(400, Math.max(16, now - last));
      last = now;
      const step = dt / 90;
      // Frame-rate independent exponential smoothing: ~55% attack / ~30%
      // release per 90 ms, so bright flashes don't strobe and hue changes
      // crossfade instead of jumping.
      const attack = 1 - Math.pow(0.45, step);
      const release = 1 - Math.pow(0.7, step);

      if (!video.paused && !video.ended && video.readyState >= 2) {
        readEdges();
        (['left', 'right', 'top', 'bottom'] as const).forEach((k) => {
          const src = samples[k];
          const cur = edges[k];
          const f = src[3] >= cur[3] ? attack : release;
          cur[0] += (src[0] - cur[0]) * f;
          cur[1] += (src[1] - cur[1]) * f;
          cur[2] += (src[2] - cur[2]) * f;
          cur[3] += (src[3] - cur[3]) * f;
        });
      }

      ctx.clearRect(0, 0, w, h);
      const paint = (
        col: [number, number, number, number],
        x: number, y: number, rx: number, ry: number
      ) => {
        const a = col[3] * 0.85;
        if (a <= 0.01) return;
        const r = Math.round(col[0] * 255);
        const g = Math.round(col[1] * 255);
        const b = Math.round(col[2] * 255);
        const grad = ctx.createRadialGradient(x, y, 0, x, y, Math.max(rx, ry));
        grad.addColorStop(0, `rgba(${r},${g},${b},${a})`);
        grad.addColorStop(0.45, `rgba(${r},${g},${b},${a * 0.55})`);
        grad.addColorStop(1, `rgba(${r},${g},${b},0)`);
        ctx.fillStyle = grad;
        ctx.fillRect(0, 0, w, h);
      };
      paint(edges.left, 0, h / 2, w * 0.95, h * 0.9);
      paint(edges.right, w, h / 2, w * 0.95, h * 0.9);
      paint(edges.top, w / 2, 0, w * 0.9, h * 1.05);
      paint(edges.bottom, w / 2, h, w * 0.9, h * 1.05);
      raf = requestAnimationFrame(draw);
    };
    raf = requestAnimationFrame(draw);
    return () => {
      alive = false;
      cancelAnimationFrame(raf);
    };
  }, [videoRef, canvasRef, enabled]);
}
