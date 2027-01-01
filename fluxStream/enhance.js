(function () {
  'use strict';
  if (window.FluxEnhance) return;

  var FE = {};
  window.FluxEnhance = FE;

  function q(id) { try { return document.getElementById(id); } catch (e) { return null; } }
  function on(target, ev, fn, opts) {
    if (target && target.addEventListener) {
      try { target.addEventListener(ev, fn, opts || false); } catch (e) {}
    }
  }
  function safeClosest(el, sel) {
    if (!el) return null;
    if (typeof el.closest === 'function') {
      try { return el.closest(sel); } catch (e) { return null; }
    }
    return null;
  }

  /* ---------- CSS ---------- */
  var css =
    '#flux-enhance-toasts{position:fixed;right:16px;bottom:16px;z-index:9999;display:flex;flex-direction:column;gap:8px;max-width:320px;}' +
    '.fe-toast{padding:10px 14px;border-radius:10px;background:rgba(20,20,24,.92);color:#fff;font-size:14px;box-shadow:0 6px 20px rgba(0,0,0,.35);opacity:1;transform:translateY(0);transition:opacity .2s,transform .2s;cursor:pointer;}' +
    '.fe-toast-success{background:rgba(24,90,50,.95);}' +
    '.fe-toast-error{background:rgba(120,30,30,.95);}' +
    '.fe-toast-warn{background:rgba(120,80,20,.95);}' +
    '.fe-toast-info{background:rgba(30,60,120,.95);}' +
    '.fe-toast-leaving{opacity:0;transform:translateY(6px);}' +
    '.fe-conn{position:fixed;left:50%;transform:translateX(-50%);top:12px;z-index:9998;padding:8px 14px;border-radius:999px;font-size:13px;font-weight:600;box-shadow:0 6px 20px rgba(0,0,0,.35);}' +
    '.fe-conn[hidden]{display:none;}' +
    '.fe-conn-offline{background:rgba(120,30,30,.95);color:#fff;}' +
    '.fe-conn-online{background:rgba(24,90,50,.95);color:#fff;}' +
    '.fe-help{position:fixed;inset:0;background:rgba(0,0,0,.55);z-index:10000;display:flex;align-items:center;justify-content:center;padding:20px;}' +
    '.fe-help[hidden]{display:none;}' +
    '.fe-help-card{background:#1a1a1e;color:#fff;border-radius:14px;padding:20px;max-width:420px;width:100%;position:relative;box-shadow:0 20px 60px rgba(0,0,0,.5);}' +
    '.fe-help-card h2{margin:0 0 12px;font-size:18px;}' +
    '.fe-help-card ul{list-style:none;padding:0;margin:0;font-size:14px;line-height:1.8;}' +
    '.fe-help-card li span{display:inline-block;min-width:120px;font-weight:600;opacity:.85;}' +
    '.fe-help-close{position:absolute;top:8px;right:10px;background:none;border:none;color:#fff;font-size:22px;cursor:pointer;}' +
    '.fe-skeleton-wrap{padding:0 0 20px;}' +
    '.fe-skel-row{margin-bottom:20px;}' +
    '.fe-skel-card{display:inline-block;width:160px;height:240px;margin:0 8px 8px 0;border-radius:12px;background:linear-gradient(90deg,rgba(255,255,255,.06),rgba(255,255,255,.14),rgba(255,255,255,.06));background-size:200% 100%;animation:fe-shimmer 1.4s infinite;}' +
    '@keyframes fe-shimmer{0%{background-position:200% 0}100%{background-position:-200% 0}}' +
    '@media (prefers-reduced-motion:reduce){.fe-skel-card{animation:none;}}' +
    '.fe-install{position:fixed;right:16px;bottom:80px;z-index:9990;padding:8px 12px;border-radius:999px;border:none;background:#2563eb;color:#fff;font-size:13px;font-weight:600;cursor:pointer;box-shadow:0 6px 20px rgba(0,0,0,.35);}' +
    '.fe-install[hidden]{display:none;}' +
    '.fe-pressed{transform:scale(.97);transition:transform .08s;}' +
    '.card:focus-visible,.cast-card:focus-visible,.now-card:focus-visible{outline:2px solid #60a5fa;outline-offset:2px;box-shadow:0 0 0 4px rgba(96,165,250,.25);}' +
    'button:focus-visible{outline:2px solid #60a5fa;outline-offset:2px;}';

  function injectCss() {
    if (q('flux-enhance-css')) return;
    if (!document.head) { on(document, 'DOMContentLoaded', injectCss); return; }
    var st = document.createElement('style');
    st.id = 'flux-enhance-css';
    st.textContent = css;
    document.head.appendChild(st);
  }
  injectCss();

  /* ---------- Toasts ---------- */
  var toastContainer = null;
  function ensureToastContainer() {
    if (toastContainer && document.body && document.body.contains(toastContainer)) return toastContainer;
    if (!document.body) return null;
    toastContainer = document.createElement('div');
    toastContainer.id = 'flux-enhance-toasts';
    toastContainer.className = 'fe-toasts';
    toastContainer.setAttribute('aria-live', 'polite');
    toastContainer.setAttribute('aria-atomic', 'false');
    document.body.appendChild(toastContainer);
    return toastContainer;
  }

  function toast(msg, type) {
    type = type || 'info';
    var c = ensureToastContainer();
    if (!c) {
      setTimeout(function () { toast(msg, type); }, 120);
      return null;
    }
    var t = document.createElement('div');
    t.className = 'fe-toast fe-toast-' + type;
    t.setAttribute('role', type === 'error' ? 'alert' : 'status');
    t.textContent = (msg == null ? '' : String(msg));
    c.appendChild(t);
    var dismissed = false;
    function dismiss() {
      if (dismissed) return;
      dismissed = true;
      t.classList.add('fe-toast-leaving');
      setTimeout(function () { if (t.parentNode) t.parentNode.removeChild(t); }, 220);
    }
    var timer = setTimeout(dismiss, 3200);
    t.addEventListener('click', function () { clearTimeout(timer); dismiss(); });
    return { dismiss: dismiss };
  }
  FE.toast = toast;

  /* ---------- Connection banner ---------- */
  var connBanner = null;
  var wasOffline = (typeof navigator !== 'undefined' && navigator.onLine === false);
  function ensureConnBanner() {
    if (connBanner && document.body && document.body.contains(connBanner)) return connBanner;
    if (!document.body) return null;
    connBanner = document.createElement('div');
    connBanner.id = 'flux-enhance-conn';
    connBanner.className = 'fe-conn';
    connBanner.setAttribute('role', 'status');
    connBanner.setAttribute('aria-live', 'assertive');
    connBanner.hidden = true;
    document.body.appendChild(connBanner);
    return connBanner;
  }
  function updateConn() {
    var b = ensureConnBanner();
    if (!b) return;
    var online = (typeof navigator === 'undefined') ? true : !!navigator.onLine;
    if (!online) {
      b.textContent = 'You appear to be offline. Reconnecting…';
      b.className = 'fe-conn fe-conn-offline';
      b.hidden = false;
      wasOffline = true;
    } else {
      if (wasOffline) {
        b.textContent = 'Back online';
        b.className = 'fe-conn fe-conn-online';
        b.hidden = false;
        setTimeout(function () { if (connBanner) connBanner.hidden = true; }, 2500);
      } else {
        b.hidden = true;
      }
      wasOffline = false;
    }
  }
  on(window, 'online', updateConn);
  on(window, 'offline', updateConn);

  /* ---------- Help overlay ---------- */
  var helpOverlay = null;
  function ensureHelp() {
    if (helpOverlay && document.body && document.body.contains(helpOverlay)) return helpOverlay;
    if (!document.body) return null;
    helpOverlay = document.createElement('div');
    helpOverlay.id = 'flux-enhance-help';
    helpOverlay.className = 'fe-help';
    helpOverlay.hidden = true;
    helpOverlay.setAttribute('role', 'dialog');
    helpOverlay.setAttribute('aria-modal', 'true');
    helpOverlay.setAttribute('aria-label', 'Keyboard shortcuts');
    helpOverlay.innerHTML =
      '<div class="fe-help-card">' +
        '<button class="fe-help-close" aria-label="Close">×</button>' +
        '<h2>Keyboard shortcuts</h2>' +
        '<ul>' +
          '<li><span>?</span> or <span>k</span> Toggle this help</li>' +
          '<li><span>/</span> Focus search</li>' +
          '<li><span>Esc</span> Close overlays</li>' +
          '<li><span>← → ↑ ↓</span> Move card focus</li>' +
          '<li><span>Enter</span> Open focused card</li>' +
        '</ul>' +
      '</div>';
    document.body.appendChild(helpOverlay);
    var closeBtn = helpOverlay.querySelector('.fe-help-close');
    if (closeBtn) closeBtn.addEventListener('click', hideHelp);
    helpOverlay.addEventListener('click', function (e) { if (e.target === helpOverlay) hideHelp(); });
    return helpOverlay;
  }
  function showHelp() { var h = ensureHelp(); if (h) h.hidden = false; }
  function hideHelp() { var h = q('flux-enhance-help'); if (h) h.hidden = true; }
  FE.showHelp = showHelp;
  FE.hideHelp = hideHelp;

  /* ---------- Skeletons ---------- */
  function removeSkeletons() {
    var sk = q('flux-enhance-skeleton');
    if (sk && sk.parentNode) sk.parentNode.removeChild(sk);
  }
  function injectSkeletons() {
    var rows = q('rows');
    if (!rows) return;
    if (rows.children && rows.children.length) { removeSkeletons(); return; }
    if (q('flux-enhance-skeleton')) return;
    var skel = document.createElement('div');
    skel.id = 'flux-enhance-skeleton';
    skel.className = 'fe-skeleton-wrap';
    skel.setAttribute('aria-hidden', 'true');
    var html = '';
    for (var r = 0; r < 3; r++) {
      html += '<section class="row fe-skel-row"><div class="row-scroll">';
      for (var c = 0; c < 6; c++) html += '<div class="fe-skel-card"></div>';
      html += '</div></section>';
    }
    skel.innerHTML = html;
    if (rows.parentNode) rows.parentNode.insertBefore(skel, rows);
  }
  function checkSkeletons() {
    var rows = q('rows');
    if (!rows) return;
    if (rows.children && rows.children.length) removeSkeletons();
    else injectSkeletons();
  }

  var skeletonObserver = null;
  function startObservers() {
    var home = q('homeView');
    if (!home || !window.MutationObserver) {
      checkSkeletons();
      return;
    }
    if (skeletonObserver) return;
    skeletonObserver = new MutationObserver(function () { checkSkeletons(); });
    try { skeletonObserver.observe(home, { childList: true, subtree: true }); } catch (e) {}
    var rows = q('rows');
    if (rows) { try { skeletonObserver.observe(rows, { childList: true }); } catch (e) {} }
    checkSkeletons();
  }

  /* ---------- Card focus ring + smooth scroll ---------- */
  on(document, 'focusin', function (e) {
    var card = safeClosest(e.target, '.card, .cast-card, .now-card');
    if (!card) return;
    try { card.scrollIntoView({ behavior: 'smooth', block: 'nearest', inline: 'nearest' }); } catch (err) {}
  }, true);

  /* ---------- Keyboard shortcuts ---------- */
  function isTyping(target) {
    if (!target) return false;
    var tag = (target.tagName || '').toLowerCase();
    if (tag === 'input' || tag === 'textarea' || tag === 'select') return true;
    try { if (target.isContentEditable) return true; } catch (e) {}
    return false;
  }
  function normKey(e) {
    if (typeof e.key === 'string' && e.key) return e.key;
    var kc = e.keyCode || e.which || 0;
    if (kc === 13) return 'Enter';
    if (kc === 27) return 'Escape';
    if (kc === 37) return 'ArrowLeft';
    if (kc === 38) return 'ArrowUp';
    if (kc === 39) return 'ArrowRight';
    if (kc === 40) return 'ArrowDown';
    if (kc === 191) return '/';
    return '';
  }
  function allCards() {
    try { return Array.prototype.slice.call(document.querySelectorAll('.card, .cast-card')); } catch (e) { return []; }
  }
  function moveCardFocus(dir) {
    var cards = allCards();
    if (!cards.length) return false;
    var active = document.activeElement;
    var idx = -1;
    for (var i = 0; i < cards.length; i++) {
      if (cards[i] === active) { idx = i; break; }
    }
    if (idx === -1) idx = (dir > 0 ? -1 : 0);
    idx = idx + dir;
    if (idx < 0) idx = 0;
    if (idx >= cards.length) idx = cards.length - 1;
    var next = cards[idx];
    if (next && typeof next.focus === 'function') {
      try { next.focus(); } catch (e) {}
      return true;
    }
    return false;
  }

  on(document, 'keydown', function (e) {
    var k = normKey(e);
    if (isTyping(e.target)) {
      if (k === 'Escape') hideHelp();
      return;
    }
    if (k === '?' || k === 'k' || k === 'K') {
      var h = q('flux-enhance-help');
      if (h && !h.hidden) hideHelp(); else showHelp();
      try { e.preventDefault(); } catch (err) {}
      return;
    }
    if (k === '/') {
      var si = q('searchInput');
      if (si) { try { si.focus(); if (si.select) si.select(); } catch (err) {} }
      try { e.preventDefault(); } catch (err) {}
      return;
    }
    if (k === 'Escape') {
      hideHelp();
      var pm = q('pairModal');
      if (pm) pm.hidden = true;
      try { e.preventDefault(); } catch (err) {}
      return;
    }
    if (k === 'ArrowRight' || k === 'ArrowDown') {
      if (moveCardFocus(1)) {
        try { e.preventDefault(); e.stopPropagation(); } catch (err) {}
      }
      return;
    }
    if (k === 'ArrowLeft' || k === 'ArrowUp') {
      if (moveCardFocus(-1)) {
        try { e.preventDefault(); e.stopPropagation(); } catch (err) {}
      }
      return;
    }
    if (k === 'Enter') {
      var ae = document.activeElement;
      if (ae && ae.classList && (ae.classList.contains('card') || ae.classList.contains('cast-card'))) {
        try { ae.click(); } catch (err) {}
        try { e.preventDefault(); } catch (err) {}
      }
      return;
    }
  }, true);

  /* ---------- PWA install prompt ---------- */
  var deferredPrompt = null;
  var installBtn = null;
  function ensureInstallBtn() {
    if (installBtn && document.body && document.body.contains(installBtn)) return installBtn;
    if (!document.body) return null;
    installBtn = document.createElement('button');
    installBtn.id = 'flux-enhance-install';
    installBtn.className = 'fe-install';
    installBtn.type = 'button';
    installBtn.textContent = 'Install app';
    installBtn.hidden = true;
    var ta = null;
    try { ta = document.querySelector('.topactions'); } catch (e) { ta = null; }
    if (ta) ta.appendChild(installBtn); else document.body.appendChild(installBtn);
    installBtn.addEventListener('click', function () {
      if (!deferredPrompt) return;
      try { deferredPrompt.prompt(); } catch (err) {}
      if (deferredPrompt.userChoice && typeof deferredPrompt.userChoice.then === 'function') {
        deferredPrompt.userChoice.then(function () {
          deferredPrompt = null;
          if (installBtn) installBtn.hidden = true;
        }).catch(function () {});
      }
    });
    return installBtn;
  }
  on(window, 'beforeinstallprompt', function (e) {
    try { if (e && typeof e.preventDefault === 'function') e.preventDefault(); } catch (err) {}
    deferredPrompt = e;
    var b = ensureInstallBtn();
    if (b) b.hidden = false;
  });
  on(window, 'appinstalled', function () {
    deferredPrompt = null;
    if (installBtn) installBtn.hidden = true;
    toast('App installed', 'success');
  });

  /* ---------- Micro-interactions via CSS class toggles ---------- */
  on(document, 'pointerdown', function (e) {
    var t = e.target && e.target.closest ? e.target.closest('button, .card, .cast-card, .navpill') : null;
    if (!t) return;
    try { t.classList.add('fe-pressed'); } catch (err) {}
  }, true);
  function clearPressed(e) {
    var t = e.target && e.target.closest ? e.target.closest('.fe-pressed') : null;
    if (t) { try { t.classList.remove('fe-pressed'); } catch (err) {} }
  }
  on(document, 'pointerup', clearPressed, true);
  on(document, 'pointercancel', clearPressed, true);

  FE.isOnline = function () { return (typeof navigator === 'undefined') ? true : !!navigator.onLine; };
  FE.promptInstall = function () {
    if (!deferredPrompt) return false;
    try { deferredPrompt.prompt(); } catch (e) { return false; }
    return true;
  };

  /* ---------- Init ---------- */
  function init() {
    ensureToastContainer();
    updateConn();
    startObservers();
    ensureInstallBtn();
  }
  if (document.readyState === 'loading') on(document, 'DOMContentLoaded', init);
  else init();

  FE.version = 1;
})();