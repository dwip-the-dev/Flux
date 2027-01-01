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

type EdgeKey = 'left' | 'right' | 'top' | 'bottom';
type Edge = [number, number, number, number]; // r, g, b, alpha (0..1)

function makeEdges(): Record<EdgeKey, Edge> {
  return {
    left: [0, 0, 0, 0],
    right: [0, 0, 0, 0],
    top: [0, 0, 0, 0],
    bottom: [0, 0, 0, 0],
  };
}

/**
 * Ambient glow ("Ambilight") for the FluxWeb player.
 *
 * The video is rendered with `object-fit: contain`, so most of the time it is
 * letterboxed or pillarboxed inside `.player-video-wrap`. This hook:
 *  1. Computes the visible picture rect from the video's intrinsic size and
 *     the wrap's size (or uses the video element's own getBoundingClientRect
 *     when the browser already gives us the content box).
 *  2. Samples the picture's four edges into a tiny offscreen canvas.
 *  3. Smooths each edge with a frame-rate independent exponential filter so
 *     colours crossfade instead of snapping.
 *  4. Paints the glow ONLY outside the picture rect, as soft gradients that
 *     are strongest next to the picture and fade to transparent at the screen
 *     edge, so the frame itself is never covered or fogged.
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

    const edges = makeEdges();
    const samples = makeEdges();
    let last = performance.now();

    const readEdges = () => {
      try {
        const vw = video.videoWidth;
        const vh = video.videoHeight;
        if (vw <= 0 || vh <= 0) return;
        const buf = getSampleCanvas();
        const bctx = buf.getContext('2d', { willReadFrequently: true });
        if (!bctx) return;
        bctx.drawImage(video, 0, 0, SAMPLE_W, SAMPLE_H);
        const data = bctx.getImageData(0, 0, SAMPLE_W, SAMPLE_H).data;
        const accum = (x0: number, x1: number, y0: number, y1: number, out: Edge) => {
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
            const alpha = clamp((luma - 0.04) / 0.4, 0, 1);
            const boost = 1 + 0.25 * alpha;
            out[0] = clamp((rr - luma) * boost + luma, 0, 1);
            out[1] = clamp((gg - luma) * boost + luma, 0, 1);
            out[2] = clamp((bb - luma) * boost + luma, 0, 1);
            out[3] = alpha;
          }
        };
        accum(0, 4, 2, SAMPLE_H - 2, samples.left);
        accum(SAMPLE_W - 4, SAMPLE_W, 2, SAMPLE_H - 2, samples.right);
        accum(2, SAMPLE_W - 2, 0, 3, samples.top);
        accum(2, SAMPLE_W - 2, SAMPLE_H - 3, SAMPLE_H, samples.bottom);
      } catch {
        // Cross-origin / tainted video: silently skip sampling.
      }
    };

    const draw = (now: number) => {
      if (!alive) return;
      const dt = Math.min(400, Math.max(16, now - last));
      last = now;
      const step = dt / 90;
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

      // Canvas covers the full player overlay in CSS pixels (DPR-scaled).
      const dpr = Math.min(2, window.devicePixelRatio || 1);
      const cw = canvas.clientWidth || window.innerWidth;
      const ch = canvas.clientHeight || window.innerHeight;
      const bw = Math.max(1, Math.round(cw * dpr));
      const bh = Math.max(1, Math.round(ch * dpr));
      if (canvas.width !== bw || canvas.height !== bh) {
        canvas.width = bw;
        canvas.height = bh;
      }
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, cw, ch);

      // Picture rect in canvas-local CSS pixels.
      const vRect = video.getBoundingClientRect();
      const cRect = canvas.getBoundingClientRect();
      let vx = vRect.left - cRect.left;
      let vy = vRect.top - cRect.top;
      let vw = vRect.width;
      let vh = vRect.height;
      if (vw <= 0 || vh <= 0) {
        const iw = video.videoWidth || 16;
        const ih = video.videoHeight || 9;
        const scale = Math.min(cw / iw, ch / ih);
        vw = iw * scale;
        vh = ih * scale;
        vx = (cw - vw) / 2;
        vy = (ch - vh) / 2;
      }

      const fill = (col: Edge, x: number, y: number, w: number, h: number) => {
        const a = col[3] * 0.9;
        if (a <= 0.01 || w <= 0 || h <= 0) return;
        const r = Math.round(col[0] * 255);
        const g = Math.round(col[1] * 255);
        const b = Math.round(col[2] * 255);
        ctx.fillStyle = `rgba(${r},${g},${b},${a})`;
        ctx.fillRect(x, y, w, h);
      };

      // Left pillarbox: 0 at screen edge → peak at picture edge.
      if (vx > 1) {
        const grad = ctx.createLinearGradient(0, 0, vx, 0);
        grad.addColorStop(0, toRgba(edges.left, 0));
        grad.addColorStop(0.65, toRgba(edges.left, 0.8));
        grad.addColorStop(1, toRgba(edges.left, 0.95));
        ctx.fillStyle = grad;
        ctx.fillRect(0, 0, vx, ch);
      }
      // Right pillarbox: peak at picture edge → 0 at screen edge.
      if (vx + vw < cw - 1) {
        const grad = ctx.createLinearGradient(vx + vw, 0, cw, 0);
        grad.addColorStop(0, toRgba(edges.right, 0.95));
        grad.addColorStop(0.35, toRgba(edges.right, 0.8));
        grad.addColorStop(1, toRgba(edges.right, 0));
        ctx.fillStyle = grad;
        ctx.fillRect(vx + vw, 0, cw - (vx + vw), ch);
      }
      // Top letterbox: 0 at screen edge → peak at picture edge.
      if (vy > 1) {
        const grad = ctx.createLinearGradient(0, 0, 0, vy);
        grad.addColorStop(0, toRgba(edges.top, 0));
        grad.addColorStop(0.65, toRgba(edges.top, 0.8));
        grad.addColorStop(1, toRgba(edges.top, 0.95));
        ctx.fillStyle = grad;
        ctx.fillRect(0, 0, cw, vy);
      }
      // Bottom letterbox: peak at picture edge → 0 at screen edge.
      if (vy + vh < ch - 1) {
        const grad = ctx.createLinearGradient(0, vy + vh, 0, ch);
        grad.addColorStop(0, toRgba(edges.bottom, 0.95));
        grad.addColorStop(0.35, toRgba(edges.bottom, 0.8));
        grad.addColorStop(1, toRgba(edges.bottom, 0));
        ctx.fillStyle = grad;
        ctx.fillRect(0, vy + vh, cw, ch - (vy + vh));
      }
      void fill;
      raf = requestAnimationFrame(draw);
    };
    raf = requestAnimationFrame(draw);
    return () => {
      alive = false;
      cancelAnimationFrame(raf);
    };
  }, [videoRef, canvasRef, enabled]);
}

function toRgba(col: Edge, alpha: number): string {
  const a = clamp(col[3] * alpha, 0, 1);
  const r = Math.round(col[0] * 255);
  const g = Math.round(col[1] * 255);
  const b = Math.round(col[2] * 255);
  return `rgba(${r},${g},${b},${a})`;
}
