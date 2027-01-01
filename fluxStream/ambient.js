/* FluxStream ambient light (Ambilight-style) edge glow.
   Vanilla JS, ES5-compatible. Exposes window.FluxAmbient. */
(function () {
  'use strict';
  if (typeof window === 'undefined' || typeof document === 'undefined') return;

  var SAMPLE_W = 32;
  var SAMPLE_H = 18;
  var SAMPLE_INTERVAL = 1000 / 12; // ~12 fps
  var GLOW_OPACITY = 0.55;

  var attachedVideo = null;
  var canvas = null;
  var ctx = null;
  var glows = { top: null, bottom: null, left: null, right: null };
  var rafId = 0;
  var lastSample = 0;
  var crossOriginBlocked = false;
  var enabled = true;

  function prefersReducedMotion() {
    try {
      return !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
    } catch (e) {
      return false;
    }
  }

  function ensureCanvas() {
    if (canvas) return;
    canvas = document.createElement('canvas');
    canvas.width = SAMPLE_W;
    canvas.height = SAMPLE_H;
    canvas.style.display = 'none';
    canvas.setAttribute('aria-hidden', 'true');
    try { document.body.appendChild(canvas); } catch (e) {}
    try { ctx = canvas.getContext('2d'); } catch (e) { ctx = null; }
  }

  function makeGlow(side) {
    var el = document.createElement('div');
    el.setAttribute('data-flux-ambient', side);
    el.style.position = 'fixed';
    el.style.pointerEvents = 'none';
    el.style.zIndex = '1';
    el.style.filter = 'blur(60px)';
    el.style.opacity = '0';
    el.style.transition = 'background-color 0.4s ease, opacity 0.4s ease';
    el.style.willChange = 'background-color, opacity';
    el.style.background = 'transparent';
    if (side === 'top') {
      el.style.top = '-60px';
      el.style.left = '0';
      el.style.right = '0';
      el.style.height = '120px';
    } else if (side === 'bottom') {
      el.style.bottom = '-60px';
      el.style.left = '0';
      el.style.right = '0';
      el.style.height = '120px';
    } else if (side === 'left') {
      el.style.left = '-60px';
      el.style.top = '0';
      el.style.bottom = '0';
      el.style.width = '120px';
    } else {
      el.style.right = '-60px';
      el.style.top = '0';
      el.style.bottom = '0';
      el.style.width = '120px';
    }
    return el;
  }

  function ensureGlows() {
    var sides = ['top', 'bottom', 'left', 'right'];
    for (var i = 0; i < sides.length; i++) {
      var s = sides[i];
      if (!glows[s]) {
        glows[s] = makeGlow(s);
        try { document.body.appendChild(glows[s]); } catch (e) {}
      }
    }
  }

  function setGlowsOpacity(v) {
    var sides = ['top', 'bottom', 'left', 'right'];
    for (var i = 0; i < sides.length; i++) {
      var el = glows[sides[i]];
      if (el) el.style.opacity = String(v);
    }
  }

  function hideGlows() { setGlowsOpacity(0); }
  function showGlows() {
    if (enabled && !prefersReducedMotion() && !crossOriginBlocked) {
      setGlowsOpacity(GLOW_OPACITY);
    }
  }

  function avgRegion(data, w, h, x0, y0, x1, y1) {
    var r = 0, g = 0, b = 0, n = 0;
    for (var y = y0; y < y1; y++) {
      for (var x = x0; x < x1; x++) {
        var idx = (y * w + x) * 4;
        r += data[idx];
        g += data[idx + 1];
        b += data[idx + 2];
        n++;
      }
    }
    if (!n) return [0, 0, 0];
    return [Math.round(r / n), Math.round(g / n), Math.round(b / n)];
  }

  function sample() {
    if (!ctx || !attachedVideo) return;
    var video = attachedVideo;
    try {
      ctx.drawImage(video, 0, 0, SAMPLE_W, SAMPLE_H);
    } catch (e) {
      crossOriginBlocked = true;
      hideGlows();
      return;
    }
    var data;
    try {
      data = ctx.getImageData(0, 0, SAMPLE_W, SAMPLE_H).data;
    } catch (e) {
      crossOriginBlocked = true;
      hideGlows();
      return;
    }
    var qW = Math.max(1, Math.floor(SAMPLE_W / 4));
    var qH = Math.max(1, Math.floor(SAMPLE_H / 4));
    var left = avgRegion(data, SAMPLE_W, SAMPLE_H, 0, 0, qW, SAMPLE_H);
    var right = avgRegion(data, SAMPLE_W, SAMPLE_H, SAMPLE_W - qW, 0, SAMPLE_W, SAMPLE_H);
    var top = avgRegion(data, SAMPLE_W, SAMPLE_H, 0, 0, SAMPLE_W, qH);
    var bottom = avgRegion(data, SAMPLE_W, SAMPLE_H, 0, SAMPLE_H - qH, SAMPLE_W, SAMPLE_H);
    if (glows.left) glows.left.style.backgroundColor = 'rgb(' + left[0] + ',' + left[1] + ',' + left[2] + ')';
    if (glows.right) glows.right.style.backgroundColor = 'rgb(' + right[0] + ',' + right[1] + ',' + right[2] + ')';
    if (glows.top) glows.top.style.backgroundColor = 'rgb(' + top[0] + ',' + top[1] + ',' + top[2] + ')';
    if (glows.bottom) glows.bottom.style.backgroundColor = 'rgb(' + bottom[0] + ',' + bottom[1] + ',' + bottom[2] + ')';
  }

  function loop(ts) {
    rafId = requestAnimationFrame(loop);
    if (!attachedVideo || !enabled || prefersReducedMotion()) {
      hideGlows();
      return;
    }
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') {
      hideGlows();
      return;
    }
    var v = attachedVideo;
    if (v.paused || v.ended || (v.readyState || 0) < 2) {
      return;
    }
    if (crossOriginBlocked) {
      hideGlows();
      return;
    }
    var now = (typeof ts === 'number') ? ts : Date.now();
    if (!lastSample || (now - lastSample) >= SAMPLE_INTERVAL) {
      lastSample = now;
      showGlows();
      sample();
    }
  }

  function onVisibility() {
    if (typeof document === 'undefined') return;
    if (document.visibilityState === 'hidden') {
      if (rafId) { cancelAnimationFrame(rafId); rafId = 0; }
      hideGlows();
    } else if (attachedVideo && enabled && !prefersReducedMotion() && !rafId) {
      rafId = requestAnimationFrame(loop);
    }
  }

  function attach(videoEl) {
    detach();
    if (!videoEl) return;
    attachedVideo = videoEl;
    crossOriginBlocked = false;
    lastSample = 0;
    ensureCanvas();
    ensureGlows();
    try { document.addEventListener('visibilitychange', onVisibility); } catch (e) {}
    if (enabled && !prefersReducedMotion()) {
      try { rafId = requestAnimationFrame(loop); } catch (e) { rafId = 0; }
    } else {
      hideGlows();
    }
  }

  function detach() {
    if (rafId) {
      try { cancelAnimationFrame(rafId); } catch (e) {}
      rafId = 0;
    }
    try { document.removeEventListener('visibilitychange', onVisibility); } catch (e) {}
    var sides = ['top', 'bottom', 'left', 'right'];
    for (var i = 0; i < sides.length; i++) {
      var el = glows[sides[i]];
      if (el && el.parentNode) {
        try { el.parentNode.removeChild(el); } catch (e) {}
      }
      glows[sides[i]] = null;
    }
    if (canvas && canvas.parentNode) {
      try { canvas.parentNode.removeChild(canvas); } catch (e) {}
    }
    canvas = null;
    ctx = null;
    attachedVideo = null;
    crossOriginBlocked = false;
    lastSample = 0;
  }

  function setEnabled(bool) {
    enabled = !!bool;
    if (!enabled) {
      if (rafId) {
        try { cancelAnimationFrame(rafId); } catch (e) {}
        rafId = 0;
      }
      hideGlows();
      return;
    }
    if (attachedVideo && !prefersReducedMotion() &&
        (typeof document === 'undefined' || document.visibilityState !== 'hidden') && !rafId) {
      try { rafId = requestAnimationFrame(loop); } catch (e) { rafId = 0; }
    }
  }

  window.FluxAmbient = {
    attach: attach,
    detach: detach,
    setEnabled: setEnabled
  };
})();