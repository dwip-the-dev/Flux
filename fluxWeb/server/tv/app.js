/* FluxWeb TV / Legacy Compatibility Mode
 * Strictly ES5 (var, function, XMLHttpRequest, zero external dependencies).
 * Designed for old Smart TV browsers (Chrome 38-86, Tizen, webOS, Bravia,
 * Opera TV, NetCast) with full D-pad spatial remote navigation and shared
 * localStorage state with the modern FluxWeb app (fluxweb.* keys).
 */
(function () {
  'use strict';

  var CINEMETA_BASE = 'https://v3-cinemeta.strem.io';
  var CACHE_TTL_MS = 300000;
  var MAX_HISTORY = 500;
  var SCHEMA_VERSION = 3;

  var DEFAULT_ADDONS = window.FLUX_DEFAULT_ADDONS || [];

  var KEYS = {
    schema: 'fluxweb.schema',
    defaultsSeeded: 'fluxweb.defaultsSeeded',
    addons: 'fluxweb.addons',
    plugins: 'fluxweb.plugins',
    accounts: 'fluxweb.accounts',
    settings: 'fluxweb.settings',
    extras: 'fluxweb.extras',
    library: 'fluxweb.library',
    watchlist: 'fluxweb.watchlist',
    history: 'fluxweb.history',
    lowFx: 'fluxweb.tvLowFx'
  };

  /* ---------------- DOM & string helpers ---------------- */
  function $(id) {
    return document.getElementById(id);
  }

  function esc(s) {
    if (s === null || s === undefined) return '';
    return String(s)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function cleanText(raw) {
    if (typeof raw !== 'string') return '';
    var s = raw.replace(/<br\s*\/?>/gi, ' ')
      .replace(/<\/p>/gi, ' \u00B7 ')
      .replace(/<[^>]+>/g, '')
      .replace(/&amp;/g, '&')
      .replace(/&quot;/g, '"')
      .replace(/&#39;|&apos;/g, "'")
      .replace(/&lt;/g, '<')
      .replace(/&gt;/g, '>')
      .replace(/&nbsp;/g, ' ')
      .replace(/\s+/g, ' ')
      .replace(/^\s+|\s+$/g, '')
      .replace(/^(\s*\u00B7\s*)+|(\s*\u00B7\s*)+$/g, '');
    return s;
  }

  function trimStr(s) {
    return String(s === null || s === undefined ? '' : s).replace(/^\s+|\s+$/g, '');
  }

  function safeDecode(s) {
    try { return decodeURIComponent(s); } catch (e) { return s; }
  }

  function hasClass(el, cls) {
    if (!el || !el.className) return false;
    return (' ' + el.className + ' ').indexOf(' ' + cls + ' ') >= 0;
  }

  function addClass(el, cls) {
    if (!el || hasClass(el, cls)) return;
    el.className = trimStr((el.className || '') + ' ' + cls);
  }

  function removeClass(el, cls) {
    if (!el || !el.className) return;
    var re = new RegExp('(^|\\s)' + cls + '(\\s|$)', 'g');
    el.className = trimStr(el.className.replace(re, ' '));
  }

  function closestByAttr(target, attrName) {
    var el = target;
    while (el && el.nodeType === 1) {
      if (el.getAttribute && el.getAttribute(attrName) !== null) return el;
      el = el.parentNode;
    }
    return null;
  }

  function closestByClass(target, cls) {
    var el = target;
    while (el && el.nodeType === 1) {
      if (hasClass(el, cls)) return el;
      el = el.parentNode;
    }
    return null;
  }

  function fmtTime(sec) {
    if (!isFinite(sec) || sec < 0) sec = 0;
    var total = Math.floor(sec);
    var h = Math.floor(total / 3600);
    var m = Math.floor((total % 3600) / 60);
    var s = total % 60;
    var p2 = function (n) { return (n < 10 ? '0' : '') + n; };
    return h > 0 ? (h + ':' + p2(m) + ':' + p2(s)) : (m + ':' + p2(s));
  }

  function initialsOf(name) {
    var parts = trimStr(name).split(/\s+/);
    var out = '';
    for (var i = 0; i < parts.length && out.length < 2; i++) {
      if (parts[i]) out += parts[i].charAt(0).toUpperCase();
    }
    return out || '?';
  }

  function metahubUrl(id, imdbId, kind) {
    var tt = (imdbId && imdbId.indexOf('tt') === 0) ? imdbId : (id && id.indexOf('tt') === 0 ? id : '');
    if (!tt) return '';
    return 'https://images.metahub.space/' + kind + '/medium/' + tt + '/img';
  }

  function safeImgUrl(url) {
    if (!url) return '';
    var s = trimStr(url);
    if (/^https:\/\//i.test(s)) return s;
    if (/^http:\/\//i.test(s)) return '/api/img?url=' + encodeURIComponent(s);
    if (s.charAt(0) === '/') return s;
    return '';
  }

  function isObj(x) {
    return x && typeof x === 'object' && !(x instanceof Array);
  }

  /* ---------------- localStorage store ---------------- */
  function readJson(key, fallback) {
    try {
      var raw = localStorage.getItem(key);
      if (!raw) return fallback;
      var parsed = JSON.parse(raw);
      return parsed === null || parsed === undefined ? fallback : parsed;
    } catch (e) {
      return fallback;
    }
  }

  function writeJson(key, val) {
    try {
      localStorage.setItem(key, JSON.stringify(val));
      return true;
    } catch (e) {
      if (key !== KEYS.history && state.history.length > 50) {
        state.history = state.history.slice(0, 50);
        try { localStorage.setItem(KEYS.history, JSON.stringify(state.history)); } catch (e2) {}
        try { localStorage.setItem(key, JSON.stringify(val)); return true; } catch (e3) {}
      }
      showStatus('Storage full: could not save changes.', false);
      return false;
    }
  }

  var state = {
    addons: [],
    accounts: {},
    settings: {},
    library: [],
    watchlist: [],
    history: [],
    lowFx: false
  };

  function loadStore() {
    state.addons = readJson(KEYS.addons, []);
    var seeded = false;
    try { seeded = localStorage.getItem(KEYS.defaultsSeeded) === '1'; } catch (e) {}
    if (!seeded || !(state.addons instanceof Array) || state.addons.length === 0) {
      if (!(state.addons instanceof Array)) state.addons = [];
      var seen = {};
      var i;
      for (i = 0; i < state.addons.length; i++) {
        var existing = state.addons[i];
        if (existing.id) seen[existing.id] = true;
        if (existing.baseUrl) seen[existing.baseUrl] = true;
      }
      for (i = 0; i < DEFAULT_ADDONS.length; i++) {
        var d = DEFAULT_ADDONS[i];
        if (!seen[d.id] && !seen[d.baseUrl]) {
          state.addons.push(d);
        }
      }
      writeJson(KEYS.addons, state.addons);
      try {
        localStorage.setItem(KEYS.defaultsSeeded, '1');
        localStorage.setItem(KEYS.schema, String(SCHEMA_VERSION));
      } catch (e) {}
    }
    state.accounts = readJson(KEYS.accounts, {});
    if (!isObj(state.accounts)) state.accounts = {};
    state.settings = readJson(KEYS.settings, {});
    if (!isObj(state.settings)) state.settings = {};
    if (typeof state.settings.autoplay === 'undefined') state.settings.autoplay = true;
    if (typeof state.settings.preferFfmpegTranscode === 'undefined') state.settings.preferFfmpegTranscode = false;
    state.library = readJson(KEYS.library, []);
    if (!(state.library instanceof Array)) state.library = [];
    state.watchlist = readJson(KEYS.watchlist, []);
    if (!(state.watchlist instanceof Array)) state.watchlist = [];
    state.history = readJson(KEYS.history, []);
    if (!(state.history instanceof Array)) state.history = [];
    try { state.lowFx = localStorage.getItem(KEYS.lowFx) === '1'; } catch (e) { state.lowFx = false; }
    applyLowFx();
  }

  function applyLowFx() {
    var root = document.body;
    if (state.lowFx) addClass(root, 'tv-low-fx');
    else removeClass(root, 'tv-low-fx');
  }

  function hasDebridOrTorrServe() {
    var a = state.accounts || {};
    return !!(
      trimStr(a.realDebridKey) ||
      trimStr(a.torBoxKey) ||
      trimStr(a.allDebridKey) ||
      trimStr(a.premiumizeKey) ||
      trimStr(a.torrServeUrl)
    );
  }

  function inLibrary(id) {
    for (var i = 0; i < state.library.length; i++) {
      if (state.library[i] && state.library[i].id === id) return true;
    }
    return false;
  }

  function toggleLibrary(item) {
    if (!item || !item.id) return false;
    var found = -1;
    for (var i = 0; i < state.library.length; i++) {
      if (state.library[i] && state.library[i].id === item.id) { found = i; break; }
    }
    if (found >= 0) {
      state.library.splice(found, 1);
      writeJson(KEYS.library, state.library);
      showStatus('Removed from Library.', true);
      return false;
    }
    state.library.unshift({
      id: item.id,
      type: item.type || 'movie',
      title: item.title || item.id,
      poster: item.poster || '',
      backdrop: item.backdrop || '',
      year: item.year || '',
      rating: item.rating || '',
      addedAt: new Date().getTime()
    });
    writeJson(KEYS.library, state.library);
    showStatus('Added to Library.', true);
    return true;
  }

  function inWatchlist(id) {
    for (var i = 0; i < state.watchlist.length; i++) {
      var e = state.watchlist[i];
      if (e === id || (e && e.id === id)) return true;
    }
    return false;
  }

  function toggleWatchlist(item) {
    if (!item || !item.id) return false;
    var found = -1;
    for (var i = 0; i < state.watchlist.length; i++) {
      var e = state.watchlist[i];
      if (e === item.id || (e && e.id === item.id)) { found = i; break; }
    }
    if (found >= 0) {
      state.watchlist.splice(found, 1);
      writeJson(KEYS.watchlist, state.watchlist);
      showStatus('Removed from Watchlist.', true);
      return false;
    }
    state.watchlist.unshift(item.id);
    writeJson(KEYS.watchlist, state.watchlist);
    showStatus('Added to Watchlist.', true);
    return true;
  }

  function historyKey(id, epId) {
    return id + '|' + (epId || '');
  }

  function getHistoryEntry(id, epId) {
    var key = historyKey(id, epId);
    for (var i = 0; i < state.history.length; i++) {
      var h = state.history[i];
      if (!h) continue;
      if (historyKey(h.id, h.episodeId) === key) return h;
    }
    return null;
  }

  function saveProgress(target, posSec, durSec) {
    if (!target || !target.media || !target.media.id) return;
    if (!isFinite(posSec) || posSec < 2) return;
    var m = target.media;
    var key = historyKey(m.id, target.episodeId);
    var out = [{
      id: m.id,
      imdbId: m.imdbId || '',
      type: m.type || 'movie',
      title: m.title || m.id,
      poster: m.poster || '',
      backdrop: m.backdrop || '',
      episodeId: target.episodeId || '',
      episodeLabel: target.episodeLabel || '',
      season: target.season !== undefined ? target.season : null,
      episode: target.episode !== undefined ? target.episode : null,
      positionSec: Math.floor(posSec),
      durationSec: isFinite(durSec) && durSec > 0 ? Math.floor(durSec) : 0,
      at: new Date().getTime(),
      lastStream: {
        streamTitle: target.streamTitle || '',
        url: target.rawUrl || '',
        headers: target.headers || {}
      }
    }];
    for (var i = 0; i < state.history.length && out.length < MAX_HISTORY; i++) {
      var h = state.history[i];
      if (h && historyKey(h.id, h.episodeId) !== key) out.push(h);
    }
    state.history = out;
    writeJson(KEYS.history, state.history);
  }

  /* ---------------- Status toast ---------------- */
  var statusTimer = 0;
  function showStatus(msg, isOk) {
    var el = $('tvStatus');
    if (!el) return;
    el.textContent = msg;
    el.className = 'tv-status' + (isOk ? ' ok' : '');
    el.style.display = 'block';
    if (statusTimer) clearTimeout(statusTimer);
    statusTimer = setTimeout(function () {
      el.style.display = 'none';
      statusTimer = 0;
    }, 4500);
  }

  /* ---------------- XHR JSON helper + TTL cache ---------------- */
  var jsonCache = {};
  function cacheGet(key) {
    var hit = jsonCache[key];
    if (!hit) return null;
    if (new Date().getTime() - hit.at > CACHE_TTL_MS) {
      delete jsonCache[key];
      return null;
    }
    return hit.data;
  }
  function cacheSet(key, data) {
    jsonCache[key] = { at: new Date().getTime(), data: data };
  }

  function xhrJson(method, url, bodyObj, cb, opts) {
    var useCache = opts && opts.cache && method === 'GET';
    if (useCache) {
      var hit = cacheGet(url);
      if (hit !== null) {
        cb(null, hit);
        return null;
      }
    }
    var xhr = new XMLHttpRequest();
    xhr.open(method, url, true);
    xhr.timeout = (opts && opts.timeout) || 14000;
    if (bodyObj !== null && bodyObj !== undefined) {
      xhr.setRequestHeader('Content-Type', 'application/json');
    }
    xhr.onreadystatechange = function () {
      if (xhr.readyState !== 4) return;
      if (xhr.status === 0) {
        cb(new Error('Network error or timeout'), null);
        return;
      }
      var data = null;
      try {
        data = xhr.responseText ? JSON.parse(xhr.responseText) : {};
      } catch (e) {
        cb(new Error('Invalid server response (' + xhr.status + ')'), null);
        return;
      }
      if (xhr.status >= 200 && xhr.status < 300) {
        if (useCache) cacheSet(url, data);
        cb(null, data);
      } else {
        cb(new Error((data && data.error) || ('HTTP ' + xhr.status)), null);
      }
    };
    xhr.ontimeout = function () {
      cb(new Error('Request timed out'), null);
    };
    try {
      xhr.send(bodyObj !== null && bodyObj !== undefined ? JSON.stringify(bodyObj) : null);
    } catch (e) {
      cb(e, null);
    }
    return xhr;
  }

  /* ---------------- Data normalization ---------------- */
  function normalizeMeta(raw, fallbackType) {
    if (!raw || typeof raw !== 'object') return null;
    var id = typeof raw.id === 'string' ? trimStr(raw.id) : '';
    var title = (typeof raw.name === 'string' && cleanText(raw.name)) ||
      (typeof raw.title === 'string' && cleanText(raw.title)) || '';
    if (!id || !title) return null;
    var rawType = typeof raw.type === 'string' ? raw.type.toLowerCase() : (fallbackType || 'movie');
    var type = rawType === 'anime' ? 'anime' : ((rawType === 'series' || rawType === 'tv') ? 'series' : 'movie');
    var year = raw.releaseInfo !== undefined && raw.releaseInfo !== null ? String(raw.releaseInfo) :
      (raw.year !== undefined && raw.year !== null ? String(raw.year) : '');
    var rating = raw.imdbRating !== undefined && raw.imdbRating !== null ? trimStr(String(raw.imdbRating)) : '';
    var imdbId = (typeof raw.imdb_id === 'string' && raw.imdb_id.indexOf('tt') === 0) ? raw.imdb_id :
      (id.indexOf('tt') === 0 ? id : '');
    var genres = [];
    if (raw.genres instanceof Array) {
      for (var i = 0; i < raw.genres.length; i++) {
        if (typeof raw.genres[i] === 'string') genres.push(raw.genres[i]);
      }
    }
    return {
      id: id,
      imdbId: imdbId,
      type: type,
      title: title,
      poster: typeof raw.poster === 'string' ? raw.poster : metahubUrl(id, imdbId, 'poster'),
      backdrop: typeof raw.background === 'string' ? raw.background : metahubUrl(id, imdbId, 'background'),
      logo: typeof raw.logo === 'string' ? raw.logo : metahubUrl(id, imdbId, 'logo'),
      year: year,
      rating: rating,
      overview: cleanText(raw.description),
      genres: genres
    };
  }

  function cardHtml(item, wide, progressPct, subMeta) {
    var img = safeImgUrl(wide ? (item.backdrop || item.poster) : (item.poster || item.backdrop));
    var cls = 'tv-card tv-focusable' + (wide ? ' tv-card-wide' : '');
    var meta = subMeta || (item.year ? item.year : (item.type === 'series' ? 'Series' : (item.type === 'anime' ? 'Anime' : 'Movie')));
    return '<button type="button" class="' + cls + '" data-open-type="' + esc(item.type || 'movie') + '" data-open-id="' + esc(item.id) + '">' +
      '<div class="tv-card-media">' +
      (img ? '<img class="tv-card-img" src="' + esc(img) + '" alt="" onerror="this.style.display=\'none\'">' : '') +
      '<div class="tv-card-fallback">' + esc(initialsOf(item.title)) + '</div>' +
      (item.rating ? '<span class="tv-card-rating">\u2605 ' + esc(item.rating) + '</span>' : '') +
      (progressPct > 0 ? '<div class="tv-card-bar"><div class="tv-card-bar-fill" style="width:' + Math.min(100, Math.round(progressPct)) + '%"></div></div>' : '') +
      '</div>' +
      '<div class="tv-card-info">' +
      '<div class="tv-card-title">' + esc(item.title) + '</div>' +
      '<div class="tv-card-meta">' + esc(meta) + '</div>' +
      '</div></button>';
  }

  /* ---------------- View management ---------------- */
  var currentRoute = 'home';
  var heroItems = [];
  var heroIdx = 0;
  var homeRowsData = [];
  var homeLoaded = false;
  var titleReqGen = 0;
  var personReqGen = 0;
  var searchReqGen = 0;
  var currentDetail = null;
  var currentSeason = 1;
  var modalOpen = false;
  var qrOpen = false;
  var oskOpen = false;
  var playerOpen = false;

  function setNavActive(routeName) {
    var nav = $('tvNav');
    if (!nav) return;
    var btns = nav.getElementsByTagName('button');
    for (var i = 0; i < btns.length; i++) {
      var r = btns[i].getAttribute('data-route');
      if (r === routeName) addClass(btns[i], 'active');
      else removeClass(btns[i], 'active');
    }
  }

  function showOnlyView(name) {
    var map = {
      home: 'tvHomeView',
      search: 'tvSearchView',
      title: 'tvTitleView',
      person: 'tvPersonView',
      library: 'tvLibraryView',
      addons: 'tvAddonsView',
      settings: 'tvSettingsView'
    };
    currentRoute = name;
    for (var k in map) {
      if (map.hasOwnProperty(k)) {
        var el = $(map[k]);
        if (el) el.style.display = (k === name) ? 'block' : 'none';
      }
    }
    setNavActive(name === 'title' || name === 'person' ? '' : name);
    window.scrollTo(0, 0);
  }

  function navigate(hash) {
    if (window.location.hash === hash) route();
    else window.location.hash = hash;
  }

  /* ---------------- Hero ---------------- */
  function setHero(idx) {
    if (!heroItems.length) return;
    heroIdx = ((idx % heroItems.length) + heroItems.length) % heroItems.length;
    var item = heroItems[heroIdx];
    $('tvHero').style.display = 'block';
    var img = $('tvHeroImg');
    var bg = safeImgUrl(item.backdrop || item.poster);
    img.style.display = bg ? 'block' : 'none';
    if (bg) img.src = bg;
    img.onerror = function () { img.style.display = 'none'; };

    var logoEl = $('tvHeroLogo');
    var titleEl = $('tvHeroTitle');
    var logo = safeImgUrl(item.logo);
    if (logo) {
      logoEl.style.display = 'block';
      titleEl.style.display = 'none';
      logoEl.src = logo;
      logoEl.onerror = function () {
        logoEl.style.display = 'none';
        titleEl.style.display = 'block';
      };
    } else {
      logoEl.style.display = 'none';
      titleEl.style.display = 'block';
    }
    titleEl.textContent = item.title;
    $('tvHeroKicker').textContent = (item.type === 'series' ? 'SERIES' : (item.type === 'anime' ? 'ANIME' : 'MOVIE')) + (item.year ? (' \u00B7 ' + item.year) : '');
    var metaParts = [];
    if (item.rating) metaParts.push('\u2605 ' + item.rating);
    if (item.genres && item.genres.length) {
      for (var g = 0; g < item.genres.length && g < 3; g++) metaParts.push(item.genres[g]);
    }
    $('tvHeroMeta').textContent = metaParts.join('  \u00B7  ');
    $('tvHeroOverview').textContent = item.overview || '';
    $('tvHeroLib').textContent = inLibrary(item.id) ? 'In Library' : 'Add to Library';

    $('tvHeroWatch').onclick = function () { openStreamPicker(item, null); };
    $('tvHeroLib').onclick = function () {
      var added = toggleLibrary(item);
      $('tvHeroLib').textContent = added ? 'In Library' : 'Add to Library';
    };
    $('tvHeroDetails').onclick = function () {
      navigate('#/title/' + encodeURIComponent(item.type) + '/' + encodeURIComponent(item.id));
    };

    var dots = $('tvHeroDots');
    var dotHtml = '';
    for (var i = 0; i < heroItems.length; i++) {
      dotHtml += '<button type="button" class="tv-dot tv-focusable' + (i === heroIdx ? ' active' : '') + '" data-hero-idx="' + i + '" aria-label="Slide ' + (i + 1) + '"></button>';
    }
    dots.innerHTML = dotHtml;
  }

  /* ---------------- Home ---------------- */
  function renderHomeRows() {
    var html = '';
    if (state.history.length > 0) {
      html += '<div class="tv-row"><div class="tv-section-title">Continue Watching</div><div class="tv-row-track">';
      var cwCap = Math.min(state.history.length, 15);
      for (var c = 0; c < cwCap; c++) {
        var h = state.history[c];
        if (!h || !h.id) continue;
        var pct = h.durationSec > 0 ? Math.round((h.positionSec / h.durationSec) * 100) : 15;
        var label = (h.episodeLabel ? h.episodeLabel + ' \u00B7 ' : '') + fmtTime(h.positionSec);
        html += '<button type="button" class="tv-card tv-card-wide tv-focusable" data-resume-idx="' + c + '">' +
          '<div class="tv-card-media">' +
          ((safeImgUrl(h.backdrop || h.poster)) ? '<img class="tv-card-img" src="' + esc(safeImgUrl(h.backdrop || h.poster)) + '" alt="" onerror="this.style.display=\'none\'">' : '') +
          '<div class="tv-card-fallback">' + esc(initialsOf(h.title)) + '</div>' +
          '<div class="tv-card-bar"><div class="tv-card-bar-fill" style="width:' + Math.min(100, pct) + '%"></div></div>' +
          '</div>' +
          '<div class="tv-card-info"><div class="tv-card-title">' + esc(h.title) + '</div>' +
          '<div class="tv-card-meta">' + esc(label) + '</div></div></button>';
      }
      html += '</div></div>';
    }
    for (var r = 0; r < homeRowsData.length; r++) {
      var row = homeRowsData[r];
      if (!row || !row.items || !row.items.length) continue;
      html += '<div class="tv-row"><div class="tv-section-title">' + esc(row.title) + '</div><div class="tv-row-track">';
      for (var i = 0; i < row.items.length; i++) {
        html += cardHtml(row.items[i], false, 0, '');
      }
      html += '</div></div>';
    }
    $('tvHomeRows').innerHTML = html;
  }

  function loadHome() {
    if (homeLoaded) {
      renderHomeRows();
      return;
    }
    homeLoaded = true;
    $('tvHomeHint').textContent = 'Loading catalogs...';
    var specs = [];
    for (var a = 0; a < state.addons.length; a++) {
      var addon = state.addons[a];
      if (!addon || addon.enabled === false || !addon.catalogs) continue;
      for (var c = 0; c < addon.catalogs.length && specs.length < 10; c++) {
        var cat = addon.catalogs[c];
        if (!cat || !cat.type || !cat.id) continue;
        specs.push({
          title: addon.name + ' \u00B7 ' + (cat.name || cat.id),
          baseUrl: addon.baseUrl || addon.manifestUrl.replace(/\/manifest\.json(\?.*)?$/i, ''),
          type: cat.type,
          id: cat.id
        });
      }
    }
    if (!specs.length) {
      $('tvHomeHint').textContent = 'No enabled catalogs. Open Addons to enable or add a Stremio addon.';
      return;
    }
    var remaining = specs.length;
    var results = new Array(specs.length);
    for (var i = 0; i < specs.length; i++) {
      (function (idx, spec) {
        var url = '/api/addon/catalog?baseUrl=' + encodeURIComponent(spec.baseUrl) +
          '&type=' + encodeURIComponent(spec.type) +
          '&id=' + encodeURIComponent(spec.id);
        xhrJson('GET', url, null, function (err, data) {
          remaining -= 1;
          if (!err && data && data.metas instanceof Array) {
            var items = [];
            for (var j = 0; j < data.metas.length && items.length < 18; j++) {
              var norm = normalizeMeta(data.metas[j], spec.type === 'anime' ? 'anime' : (spec.type === 'series' ? 'series' : 'movie'));
              if (norm) items.push(norm);
            }
            if (items.length) {
              results[idx] = { title: spec.title, items: items };
            }
          }
          homeRowsData = [];
          for (var r = 0; r < results.length; r++) {
            if (results[r]) homeRowsData.push(results[r]);
          }
          if (!heroItems.length && homeRowsData.length) {
            var seen = {};
            for (var hr = 0; hr < homeRowsData.length && heroItems.length < 6; hr++) {
              var list = homeRowsData[hr].items;
              for (var hi = 0; hi < list.length && heroItems.length < 6; hi++) {
                if (list[hi].backdrop && !seen[list[hi].id]) {
                  seen[list[hi].id] = true;
                  heroItems.push(list[hi]);
                }
              }
            }
            if (heroItems.length) setHero(0);
          }
          renderHomeRows();
          if (remaining <= 0) {
            $('tvHomeHint').textContent = homeRowsData.length ? '' : 'Could not load catalogs. Check your connection and try again.';
            if (currentRoute === 'home' && !getFocusedEl()) focusFirst();
          }
        }, { cache: true, timeout: 10000 });
      })(i, specs[i]);
    }
  }

  /* ---------------- Search ---------------- */
  function runSearch(query) {
    var q = trimStr(query);
    if (!q) {
      $('tvSearchGrid').innerHTML = '';
      renderRecentSearches();
      return;
    }
    saveRecentSearch(q);
    var gen = ++searchReqGen;
    $('tvSearchStatus').textContent = 'Searching for "' + q + '"...';
    $('tvSearchGrid').innerHTML = '';
    var targets = [
      { baseUrl: CINEMETA_BASE, type: 'movie', id: 'top' },
      { baseUrl: CINEMETA_BASE, type: 'series', id: 'top' },
      { baseUrl: 'https://anime-kitsu.strem.fun', type: 'anime', id: 'kitsu-anime-list' }
    ];
    var seen = {};
    var allItems = [];
    var left = targets.length;
    for (var i = 0; i < targets.length; i++) {
      (function (t) {
        var url = '/api/addon/catalog?baseUrl=' + encodeURIComponent(t.baseUrl) +
          '&type=' + encodeURIComponent(t.type) +
          '&id=' + encodeURIComponent(t.id) +
          '&search=' + encodeURIComponent(q);
        xhrJson('GET', url, null, function (err, data) {
          if (gen !== searchReqGen) return;
          left -= 1;
          if (!err && data && data.metas instanceof Array) {
            for (var j = 0; j < data.metas.length; j++) {
              var m = normalizeMeta(data.metas[j], t.type);
              if (m && !seen[m.id]) {
                seen[m.id] = true;
                allItems.push(m);
              }
            }
          }
          var html = '';
          for (var k = 0; k < allItems.length && k < 48; k++) {
            html += cardHtml(allItems[k], false, 0, '');
          }
          $('tvSearchGrid').innerHTML = html;
          if (left <= 0) {
            $('tvSearchStatus').textContent = allItems.length ? (allItems.length + ' result(s)') : 'No results found. Try a different spelling.';
          }
        }, { cache: true, timeout: 10000 });
      })(targets[i]);
    }
  }

  function saveRecentSearch(q) {
    var list = readJson('fluxweb.tvRecentSearches', []);
    if (!(list instanceof Array)) list = [];
    var out = [];
    var seen = {};
    out.push(q);
    seen[q.toLowerCase()] = true;
    for (var i = 0; i < list.length && out.length < 8; i++) {
      if (!seen[String(list[i]).toLowerCase()]) {
        seen[String(list[i]).toLowerCase()] = true;
        out.push(list[i]);
      }
    }
    try { localStorage.setItem('fluxweb.tvRecentSearches', JSON.stringify(out)); } catch (e) {}
  }

  function renderRecentSearches() {
    var list = readJson('fluxweb.tvRecentSearches', []);
    if (!(list instanceof Array) || !list.length) {
      $('tvSearchStatus').textContent = 'Type a movie, series, or anime title and press Search.';
      return;
    }
    var html = '<div class="tv-hint" style="margin-bottom:8px">Recent searches:</div>';
    for (var i = 0; i < list.length; i++) {
      html += '<button type="button" class="tv-btn tv-btn-small tv-btn-glass tv-focusable" data-recent-q="' + esc(list[i]) + '">' + esc(list[i]) + '</button> ';
    }
    $('tvSearchStatus').innerHTML = html;
  }

  /* ---------------- Title detail ---------------- */
  function renderEpisodesForSeason(detail, season) {
    var eps = [];
    var videos = detail.videos || [];
    for (var i = 0; i < videos.length; i++) {
      if (videos[i].season === season) eps.push(videos[i]);
    }
    var html = '';
    for (var j = 0; j < eps.length; j++) {
      var ep = eps[j];
      var thumb = safeImgUrl(ep.thumbnail);
      var hist = getHistoryEntry(detail.id, ep.id);
      var resumeTxt = hist && hist.positionSec > 10 ? (' \u00B7 Resume ' + fmtTime(hist.positionSec)) : '';
      html += '<button type="button" class="tv-ep-row tv-focusable tv-clearfix" data-ep-idx="' + ep.season + ':' + ep.episode + '">' +
        (thumb ? '<div class="tv-ep-thumb"><img src="' + esc(thumb) + '" alt="" onerror="this.style.display=\'none\'"></div>' : '') +
        '<div class="tv-ep-num">S' + esc(ep.season) + ' E' + esc(ep.episode) + esc(resumeTxt) + '</div>' +
        '<div class="tv-ep-title">' + esc(ep.title) + '</div>' +
        (ep.overview ? '<div class="tv-ep-overview">' + esc(ep.overview) + '</div>' : '') +
        '</button>';
    }
    var box = $('tvEpList');
    if (box) box.innerHTML = html || '<div class="tv-hint">No episodes found.</div>';
  }

  function renderDetail(detail) {
    currentDetail = detail;
    var bg = safeImgUrl(detail.backdrop || detail.poster);
    var poster = safeImgUrl(detail.poster);
    var logo = safeImgUrl(detail.logo);
    var metaParts = [detail.type.toUpperCase()];
    if (detail.year) metaParts.push(detail.year);
    if (detail.runtime) metaParts.push(detail.runtime);
    if (detail.rating) metaParts.push('\u2605 ' + detail.rating);

    var genreHtml = '';
    if (detail.genres) {
      for (var g = 0; g < detail.genres.length; g++) {
        genreHtml += '<span class="tv-chip">' + esc(detail.genres[g]) + '</span>';
      }
    }

    var castHtml = '';
    if (detail.cast && detail.cast.length) {
      castHtml += '<div class="tv-section-title" style="margin-top:20px">Cast</div><div class="tv-row-track" style="padding-left:0">';
      for (var c = 0; c < detail.cast.length && c < 24; c++) {
        var member = detail.cast[c];
        var photo = safeImgUrl(member.photo);
        castHtml += '<button type="button" class="tv-cast-card tv-focusable" data-person="' + esc(member.name) + '">' +
          '<div class="tv-cast-avatar">' +
          (photo ? '<img src="' + esc(photo) + '" alt="" onerror="this.style.display=\'none\'">' : esc(initialsOf(member.name))) +
          '</div>' +
          '<div class="tv-cast-name">' + esc(member.name) + '</div>' +
          (member.role ? '<div class="tv-cast-role">' + esc(member.role) + '</div>' : '') +
          '</button>';
      }
      castHtml += '</div>';
    }

    var epSectionHtml = '';
    var seasonNums = [];
    var seasonSeen = {};
    if (detail.videos && detail.videos.length) {
      for (var v = 0; v < detail.videos.length; v++) {
        var s = detail.videos[v].season;
        if (!seasonSeen[s]) { seasonSeen[s] = true; seasonNums.push(s); }
      }
      seasonNums.sort(function (a, b) { return a - b; });
      currentSeason = seasonNums[0];
      for (var si = 0; si < seasonNums.length; si++) {
        if (seasonNums[si] > 0) { currentSeason = seasonNums[si]; break; }
      }
      var pillHtml = '';
      for (var p = 0; p < seasonNums.length; p++) {
        var sn = seasonNums[p];
        pillHtml += '<button type="button" class="tv-btn tv-btn-small tv-focusable ' +
          (sn === currentSeason ? 'tv-btn-primary' : 'tv-btn-glass') +
          '" data-season="' + sn + '">' + (sn === 0 ? 'Specials' : ('Season ' + sn)) + '</button>';
      }
      epSectionHtml = '<div class="tv-section-title" style="margin-top:20px">Episodes</div>' +
        '<div id="tvSeasonBar" class="tv-chip-bar">' + pillHtml + '</div>' +
        '<div id="tvEpList"></div>';
    }

    var playLabel = 'Watch & Sources';
    var savedHist = getHistoryEntry(detail.id, '');
    if (savedHist && savedHist.positionSec > 10 && detail.type === 'movie') {
      playLabel = 'Resume (' + fmtTime(savedHist.positionSec) + ')';
    }

    var html = '<div class="tv-detail-hero">' +
      (bg ? '<img class="tv-detail-bg" src="' + esc(bg) + '" alt="" onerror="this.style.display=\'none\'">' : '') +
      '<div class="tv-detail-inner tv-clearfix">' +
      (poster ? '<div class="tv-detail-poster-wrap"><img class="tv-detail-poster" src="' + esc(poster) + '" alt="" onerror="this.style.display=\'none\'"></div>' : '') +
      '<div class="tv-detail-head">' +
      '<div style="margin-bottom:12px"><button type="button" id="tvDetailBack" class="tv-btn tv-btn-glass tv-btn-small tv-focusable">\u2190 Back</button></div>' +
      (logo ? '<img class="tv-detail-logo" src="' + esc(logo) + '" alt="" onerror="this.style.display=\'none\';var t=document.getElementById(\'tvDT\');if(t)t.style.display=\'block\'"><div id="tvDT" class="tv-detail-title" style="display:none">' + esc(detail.title) + '</div>' : '<div class="tv-detail-title">' + esc(detail.title) + '</div>') +
      '<div class="tv-detail-meta">' + esc(metaParts.join('  \u00B7  ')) + '</div>' +
      (genreHtml ? '<div>' + genreHtml + '</div>' : '') +
      (detail.overview ? '<div class="tv-detail-overview">' + esc(detail.overview) + '</div>' : '') +
      '<div class="tv-detail-actions">' +
      '<button type="button" id="tvDetailWatch" class="tv-btn tv-btn-primary tv-focusable">' + esc(playLabel) + '</button>' +
      '<button type="button" id="tvDetailLib" class="tv-btn tv-btn-glass tv-focusable">' + (inLibrary(detail.id) ? 'In Library' : 'Add to Library') + '</button>' +
      '<button type="button" id="tvDetailWl" class="tv-btn tv-btn-glass tv-focusable">' + (inWatchlist(detail.id) ? 'In Watchlist' : 'Watchlist') + '</button>' +
      '</div></div></div></div>' +
      '<div class="tv-detail-body">' +
      '<div id="tvCastSlot">' + castHtml + '</div>' +
      epSectionHtml +
      '</div>';

    $('tvTitleView').innerHTML = html;
    showOnlyView('title');
    if (seasonNums.length) renderEpisodesForSeason(detail, currentSeason);

    $('tvDetailBack').onclick = goBack;
    $('tvDetailWatch').onclick = function () {
      if (detail.videos && detail.videos.length) {
        var firstEp = null;
        for (var i = 0; i < detail.videos.length; i++) {
          if (detail.videos[i].season === currentSeason) { firstEp = detail.videos[i]; break; }
        }
        openStreamPicker(detail, firstEp || detail.videos[0]);
      } else {
        openStreamPicker(detail, null);
      }
    };
    $('tvDetailLib').onclick = function () {
      $('tvDetailLib').textContent = toggleLibrary(detail) ? 'In Library' : 'Add to Library';
    };
    $('tvDetailWl').onclick = function () {
      $('tvDetailWl').textContent = toggleWatchlist(detail) ? 'In Watchlist' : 'Watchlist';
    };
    focusEl($('tvDetailWatch'));
  }

  function loadTitle(type, id) {
    var gen = ++titleReqGen;
    showOnlyView('title');
    $('tvTitleView').innerHTML = '<div class="tv-pad"><div class="tv-hint">Loading title details...</div></div>';
    var metaType = (type === 'anime' && id.indexOf('kitsu:') === 0) ? 'anime' : (type === 'anime' ? 'series' : type);
    var metaBase = id.indexOf('kitsu:') === 0 ? 'https://anime-kitsu.strem.fun' : CINEMETA_BASE;
    var url = '/api/addon/meta?baseUrl=' + encodeURIComponent(metaBase) +
      '&type=' + encodeURIComponent(metaType) +
      '&id=' + encodeURIComponent(id);
    xhrJson('GET', url, null, function (err, data) {
      if (gen !== titleReqGen) return;
      if (err || !data || !data.meta) {
        $('tvTitleView').innerHTML = '<div class="tv-pad"><div class="tv-hint">Could not load title.</div><button type="button" id="tvErrBack" class="tv-btn tv-btn-glass tv-focusable">Back</button></div>';
        $('tvErrBack').onclick = goBack;
        focusEl($('tvErrBack'));
        return;
      }
      var meta = data.meta;
      var base = normalizeMeta(meta, type) || { id: id, type: type, title: id, genres: [] };
      var videos = [];
      if (meta.videos instanceof Array) {
        for (var i = 0; i < meta.videos.length; i++) {
          var v = meta.videos[i];
          if (!v || !v.id) continue;
          videos.push({
            id: v.id,
            season: Number(v.season || 0),
            episode: Number(v.episode || v.number || 0),
            title: cleanText(v.title || v.name || ('Episode ' + (v.episode || i + 1))),
            overview: cleanText(v.overview),
            thumbnail: typeof v.thumbnail === 'string' ? v.thumbnail : ''
          });
        }
      }
      var cast = [];
      if (meta.credits_cast instanceof Array && meta.credits_cast.length) {
        for (var cc = 0; cc < meta.credits_cast.length; cc++) {
          if (meta.credits_cast[cc] && meta.credits_cast[cc].name) {
            cast.push({
              name: trimStr(meta.credits_cast[cc].name),
              role: trimStr(meta.credits_cast[cc].character || ''),
              photo: ''
            });
          }
        }
      } else if (meta.cast instanceof Array) {
        for (var c = 0; c < meta.cast.length; c++) {
          if (typeof meta.cast[c] === 'string' && trimStr(meta.cast[c])) {
            cast.push({ name: trimStr(meta.cast[c]), role: '', photo: '' });
          }
        }
      }
      base.runtime = typeof meta.runtime === 'string' ? meta.runtime : '';
      base.moviedbId = meta.moviedb_id !== undefined && meta.moviedb_id !== null ? String(meta.moviedb_id) : '';
      base.cast = cast;
      base.videos = videos;
      renderDetail(base);

      // Enrich cast photos asynchronously without blocking title view
      if (cast.length || base.imdbId || base.moviedbId) {
        xhrJson('POST', '/api/cast/enrich', {
          cast: cast,
          imdbId: base.imdbId,
          moviedbId: base.moviedbId,
          mediaType: base.type,
          tmdbKey: state.accounts.tmdbApiKey || ''
        }, function (e2, res) {
          if (gen !== titleReqGen || e2 || !res || !(res.cast instanceof Array) || !res.cast.length) return;
          base.cast = res.cast;
          var slot = $('tvCastSlot');
          if (!slot) return;
          var ch = '<div class="tv-section-title" style="margin-top:20px">Cast</div><div class="tv-row-track" style="padding-left:0">';
          for (var k = 0; k < base.cast.length && k < 24; k++) {
            var m = base.cast[k];
            var ph = safeImgUrl(m.photo);
            ch += '<button type="button" class="tv-cast-card tv-focusable" data-person="' + esc(m.name) + '">' +
              '<div class="tv-cast-avatar">' +
              (ph ? '<img src="' + esc(ph) + '" alt="" onerror="this.style.display=\'none\'">' : esc(initialsOf(m.name))) +
              '</div><div class="tv-cast-name">' + esc(m.name) + '</div>' +
              (m.role ? '<div class="tv-cast-role">' + esc(m.role) + '</div>' : '') +
              '</button>';
          }
          ch += '</div>';
          slot.innerHTML = ch;
        }, { timeout: 12000 });
      }
    }, { cache: true, timeout: 12000 });
  }

  /* ---------------- Person page ---------------- */
  function loadPerson(name) {
    var gen = ++personReqGen;
    showOnlyView('person');
    $('tvPersonView').innerHTML = '<div class="tv-hint">Loading actor profile...</div>';
    var url = '/api/person?name=' + encodeURIComponent(name) +
      (state.accounts.tmdbApiKey ? ('&tmdbKey=' + encodeURIComponent(state.accounts.tmdbApiKey)) : '');
    xhrJson('GET', url, null, function (err, p) {
      if (gen !== personReqGen) return;
      if (err || !p || !p.name) {
        $('tvPersonView').innerHTML = '<div class="tv-hint">Could not load actor profile.</div><button type="button" id="tvPersonBack" class="tv-btn tv-btn-glass tv-focusable">Back</button>';
        $('tvPersonBack').onclick = goBack;
        focusEl($('tvPersonBack'));
        return;
      }
      var photo = safeImgUrl(p.photo);
      var credits = (p.popularCredits instanceof Array && p.popularCredits.length) ? p.popularCredits : (p.latestCredits || []);
      var grid = '';
      for (var i = 0; i < credits.length && i < 30; i++) {
        grid += cardHtml(credits[i], false, 0, credits[i].character || credits[i].year || '');
      }
      $('tvPersonView').innerHTML =
        '<div style="margin-bottom:16px"><button type="button" id="tvPersonBack" class="tv-btn tv-btn-glass tv-btn-small tv-focusable">\u2190 Back</button></div>' +
        '<div class="tv-panel tv-person-head tv-clearfix">' +
        '<div class="tv-person-avatar">' + (photo ? '<img src="' + esc(photo) + '" alt="" onerror="this.style.display=\'none\'">' : esc(initialsOf(p.name))) + '</div>' +
        '<div class="tv-person-info">' +
        '<div class="tv-page-title" style="margin-bottom:6px">' + esc(p.name) + '</div>' +
        (p.knownFor ? '<div class="tv-badge tv-badge-accent" style="margin-bottom:8px">' + esc(p.knownFor) + '</div>' : '') +
        ((p.birthdayLine || p.birthPlace) ? '<div class="tv-muted" style="margin-bottom:8px">' + esc((p.birthdayLine || '') + (p.birthdayLine && p.birthPlace ? ' \u00B7 ' : '') + (p.birthPlace || '')) + '</div>' : '') +
        (p.biography ? '<div style="font-size:16px;color:#dfe3ef;max-height:110px;overflow:hidden">' + esc(p.biography) + '</div>' : '') +
        '</div></div>' +
        '<div class="tv-section-title">Filmography</div>' +
        '<div class="tv-grid">' + (grid || '<div class="tv-hint">No credits found.</div>') + '</div>';
      $('tvPersonBack').onclick = goBack;
      focusEl($('tvPersonBack'));
    }, { cache: true, timeout: 12000 });
  }

  /* ---------------- Stream picker ---------------- */
  var pickerItem = null;
  var pickerEp = null;
  var pickerStreams = [];
  var pickerFilter = 'all';
  var hiddenTorrentCount = 0;

  function classifyStream(s) {
    var txt = ((s.title || '') + ' ' + (s.name || '') + ' ' + (s.description || '')).toUpperCase();
    var isTorrent = !!(s.infoHash || (s.url && s.url.indexOf('magnet:') === 0));
    var q = 'other';
    if (txt.indexOf('2160P') >= 0 || txt.indexOf('4K') >= 0 || txt.indexOf('UHD') >= 0) q = '4k';
    else if (txt.indexOf('1080P') >= 0) q = '1080p';
    else if (txt.indexOf('720P') >= 0) q = '720p';
    return { isTorrent: isTorrent, quality: q };
  }

  function renderStreamPickerList() {
    var filters = ['all', 'direct', '4k', '1080p', '720p'];
    var fHtml = '';
    for (var fi = 0; fi < filters.length; fi++) {
      var f = filters[fi];
      var lbl = f === 'all' ? 'All' : (f === 'direct' ? 'Direct' : f.toUpperCase());
      fHtml += '<button type="button" class="tv-btn tv-btn-small tv-focusable ' +
        (pickerFilter === f ? 'tv-btn-primary' : 'tv-btn-glass') +
        '" data-sfilter="' + f + '">' + lbl + '</button>';
    }
    $('tvStreamFilters').innerHTML = fHtml;

    var shown = [];
    for (var i = 0; i < pickerStreams.length; i++) {
      var s = pickerStreams[i];
      var info = classifyStream(s);
      if (pickerFilter === 'direct' && info.isTorrent) continue;
      if ((pickerFilter === '4k' || pickerFilter === '1080p' || pickerFilter === '720p') && info.quality !== pickerFilter) continue;
      shown.push({ idx: i, stream: s, info: info });
    }
    var listHtml = '';
    for (var j = 0; j < shown.length; j++) {
      var row = shown[j];
      var s2 = row.stream;
      var title = s2.name || s2.addonName || 'Stream';
      var desc = s2.title || s2.description || '';
      listHtml += '<button type="button" class="tv-stream-row tv-focusable" data-play-idx="' + row.idx + '">' +
        '<div class="tv-stream-top">' +
        (row.info.isTorrent ? '<span class="tv-badge tv-badge-accent">DEBRID</span>' : '<span class="tv-badge">DIRECT</span>') +
        (row.info.quality !== 'other' ? '<span class="tv-badge">' + row.info.quality.toUpperCase() + '</span>' : '') +
        esc(title) + '</div>' +
        (desc ? '<div class="tv-stream-meta">' + esc(desc.replace(/\n/g, ' \u00B7 ')) + '</div>' : '') +
        '</button>';
    }
    if (!shown.length) {
      listHtml = '<div class="tv-hint">No playable streams matched.' +
        (hiddenTorrentCount > 0 ? (' (' + hiddenTorrentCount + ' torrent/debrid stream(s) hidden because no Debrid key or TorrServe URL is configured.)') : '') +
        '</div>';
    }
    $('tvStreamList').innerHTML = listHtml;
  }

  function closeStreamPicker() {
    modalOpen = false;
    $('tvStreamModal').style.display = 'none';
    if (!playerOpen) focusFirst();
  }

  function openStreamPicker(item, ep) {
    pickerItem = item;
    pickerEp = ep || null;
    pickerStreams = [];
    hiddenTorrentCount = 0;
    pickerFilter = 'all';
    modalOpen = true;
    $('tvStreamModal').style.display = 'block';
    $('tvStreamModalTitle').textContent = item.title || 'Select Stream';
    $('tvStreamModalSub').textContent = ep ? ('S' + ep.season + ' E' + ep.episode + ' \u00B7 ' + ep.title) : (item.year || '');
    $('tvStreamNote').textContent = 'Searching direct sources & addons...';
    $('tvStreamList').innerHTML = '';
    $('tvStreamFilters').innerHTML = '';
    focusEl($('tvStreamClose'));

    var debridOk = hasDebridOrTorrServe();
    var streamAddons = [];
    for (var i = 0; i < state.addons.length; i++) {
      var a = state.addons[i];
      if (a && a.enabled !== false && a.supportsStreams) streamAddons.push(a);
    }
    var streamId = ep ? ep.id : item.id;
    var pending = 1 + (streamAddons.length ? 1 : 0);

    function appendStreams(arr) {
      if (!(arr instanceof Array)) return;
      for (var k = 0; k < arr.length; k++) {
        var s = arr[k];
        if (!s) continue;
        // Skip iframe-only embeds on old TV browsers unless nothing else exists
        if (s.embedUrl && !s.url && !s.infoHash) continue;
        var cls = classifyStream(s);
        if (cls.isTorrent && !debridOk) {
          hiddenTorrentCount += 1;
          continue;
        }
        pickerStreams.push(s);
      }
      renderStreamPickerList();
    }

    function doneOne() {
      pending -= 1;
      if (pending <= 0) {
        var note = pickerStreams.length + ' playable stream(s) found.';
        if (hiddenTorrentCount > 0) note += ' ' + hiddenTorrentCount + ' torrent stream(s) hidden (no Debrid/TorrServe).';
        $('tvStreamNote').textContent = note;
        var first = $('tvStreamList').getElementsByTagName('button')[0];
        if (first && modalOpen) focusEl(first);
      }
    }

    // Direct HTTP/HLS sources
    xhrJson('POST', '/api/direct/streams', {
      imdbId: item.imdbId || '',
      moviedbId: item.moviedbId || '',
      type: item.type || 'movie',
      season: ep ? ep.season : undefined,
      episode: ep ? ep.episode : undefined
    }, function (err, data) {
      if (!err && data && data.streams) appendStreams(data.streams);
      doneOne();
    }, { timeout: 14000 });

    // Stremio stream addons
    if (streamAddons.length) {
      xhrJson('POST', '/api/addon/streams', {
        addons: streamAddons,
        type: item.type === 'anime' && streamId.indexOf('kitsu:') !== 0 ? 'series' : (item.type || 'movie'),
        id: streamId
      }, function (err, data) {
        if (!err && data && data.results instanceof Array) {
          for (var r = 0; r < data.results.length; r++) {
            var res = data.results[r];
            if (res && res.streams instanceof Array) {
              for (var s = 0; s < res.streams.length; s++) {
                res.streams[s].addonName = res.addonName;
              }
              appendStreams(res.streams);
            }
          }
        }
        doneOne();
      }, { timeout: 18000 });
    }
  }

  /* ---------------- Player ---------------- */
  var activePlayerTarget = null;
  var activeHlsSessionId = '';
  var hudHideTimer = 0;
  var pauseCardTimer = 0;
  var progressSaveTimer = 0;
  var hudVisible = true;
  var lastPlayerFocus = null;
  var HUD_TIMEOUT_MS = 5000;
  var playerRetryCount = 0;
  var playerReconnectTimer = 0;
  var bufferingTimer = 0;
  var PLAYER_MAX_RETRIES = 3;
  var videoEl = $('tvVideo');

  function isPlayerFullscreen() {
    return !!(document.fullscreenElement || document.webkitFullscreenElement ||
      document.msFullscreenElement || document.mozFullScreenElement);
  }

  function updateFullscreenBtn() {
    var btn = $('tvBtnFullscreen');
    if (!btn) return;
    btn.textContent = isPlayerFullscreen() ? 'Exit Fullscreen' : 'Fullscreen';
  }

  function toggleFullscreen() {
    var targetEl = $('tvPlayer') || videoEl;
    if (isPlayerFullscreen()) {
      var exitFn = document.exitFullscreen || document.webkitExitFullscreen ||
        document.msExitFullscreen || document.mozCancelFullScreen;
      if (exitFn) { try { exitFn.call(document); } catch (e) {} }
    } else {
      var reqFn = targetEl.requestFullscreen || targetEl.webkitRequestFullscreen ||
        targetEl.webkitRequestFullScreen || targetEl.msRequestFullscreen ||
        targetEl.mozRequestFullScreen;
      if (reqFn) {
        try {
          var res = reqFn.call(targetEl);
          if (res && res.catch) res.catch(function () {});
        } catch (e) {}
      } else {
        showPlayerMsg('Fullscreen is not supported on this device.');
      }
    }
    updateFullscreenBtn();
  }

  function clearHudTimer() {
    if (hudHideTimer) { clearTimeout(hudHideTimer); hudHideTimer = 0; }
  }

  function armHudTimer() {
    clearHudTimer();
    if (!playerOpen || videoEl.paused) return;
    hudHideTimer = setTimeout(function () {
      if (playerOpen && !videoEl.paused) setHudVisible(false);
    }, HUD_TIMEOUT_MS);
  }

  function rememberPlayerFocus() {
    var f = getFocusedEl();
    if (f && f.id !== 'tvVideo') lastPlayerFocus = f;
  }

  function setHudVisible(vis) {
    if (!vis) {
      rememberPlayerFocus();
      hudVisible = false;
      clearHudTimer();
      $('tvPlayerHud').style.display = 'none';
      if (lastFocused && hasClass(lastFocused, 'tv-focusable')) {
        removeClass(lastFocused, 'tv-focused');
      }
      return;
    }
    hudVisible = true;
    hidePauseCard();
    $('tvPlayerHud').style.display = 'block';
    clearHudTimer();
    var focusTarget = lastPlayerFocus;
    if (!focusTarget || !isElementVisible(focusTarget)) focusTarget = $('tvBtnPlay');
    if (playerOpen) focusEl(focusTarget);
    armHudTimer();
  }

  function pokeHud() {
    if (!hudVisible) { setHudVisible(true); return; }
    hidePauseCard();
    armHudTimer();
  }

  function toggleHud() {
    if (hudVisible) setHudVisible(false);
    else setHudVisible(true);
  }

  function showPlayerMsg(msg) {
    var el = $('tvPlayerMsg');
    if (!msg) { el.style.display = 'none'; return; }
    el.textContent = msg;
    el.style.display = 'block';
  }

  function stopHlsSession() {
    if (!activeHlsSessionId) return;
    var sid = activeHlsSessionId;
    activeHlsSessionId = '';
    xhrJson('POST', '/api/hls/' + encodeURIComponent(sid) + '/stop', {}, function () {}, { timeout: 4000 });
  }

  function hidePauseCard() {
    if (pauseCardTimer) { clearTimeout(pauseCardTimer); pauseCardTimer = 0; }
    $('tvPauseCard').style.display = 'none';
  }

  function armPauseCard() {
    hidePauseCard();
    if (!activePlayerTarget) return;
    pauseCardTimer = setTimeout(function () {
      if (!playerOpen || !videoEl.paused) return;
      var m = activePlayerTarget.media;
      $('tvPauseTitle').textContent = m.title || '';
      $('tvPauseSub').textContent = activePlayerTarget.episodeLabel || m.year || '';
      $('tvPauseDesc').textContent = m.overview || '';
      $('tvPauseProgress').textContent = fmtTime(videoEl.currentTime) +
        (videoEl.duration > 0 ? (' / ' + fmtTime(videoEl.duration)) : '');
      $('tvPauseCard').style.display = 'block';
    }, 5000);
  }

  function startStreamPlayback(target, forceTranscode) {
    stopHlsSession();
    hidePauseCard();
    activePlayerTarget = target;
    playerOpen = true;
    modalOpen = false;
    $('tvStreamModal').style.display = 'none';
    $('tvPlayer').style.display = 'block';
    $('tvPlayerTitle').textContent = target.media.title || 'Playing';
    $('tvPlayerEp').textContent = target.episodeLabel || target.streamTitle || '';
    $('tvBtnPlay').textContent = 'Pause';
    lastPlayerFocus = $('tvBtnPlay');
    updateFullscreenBtn();
    setHudVisible(true);
    focusEl($('tvBtnPlay'));

    var hasHeaders = false;
    if (target.headers) {
      for (var hk in target.headers) {
        if (target.headers.hasOwnProperty(hk)) { hasHeaders = true; break; }
      }
    }

    var startSec = target.resumeSec > 5 ? Math.floor(target.resumeSec) : 0;
    var useFfmpeg = !!forceTranscode || !!state.settings.preferFfmpegTranscode;
    $('tvBtnTranscode').textContent = useFfmpeg ? 'Direct Stream' : 'Compat Stream';

    function attachUrl(srcUrl, seekAfterLoad) {
      showPlayerMsg('');
      videoEl.src = srcUrl;
      videoEl.load();
      videoEl.onloadedmetadata = function () {
        if (seekAfterLoad > 0) {
          try { videoEl.currentTime = seekAfterLoad; } catch (e) {}
        }
        var pr = videoEl.play();
        if (pr && pr.catch) pr.catch(function () {});
      };
    }

    if (useFfmpeg) {
      showPlayerMsg('Starting compatibility stream...');
      xhrJson('POST', '/api/hls/start', {
        url: target.rawUrl,
        headers: target.headers || {},
        startSec: startSec,
        mode: 'transcode'
      }, function (err, res) {
        if (!playerOpen) return;
        if (err || !res || !res.playlistUrl) {
          showPlayerMsg('Compat stream unavailable — trying direct...');
          var directFallback = hasHeaders
            ? ('/api/stream?url=' + encodeURIComponent(target.rawUrl) + '&headers=' + encodeURIComponent(JSON.stringify(target.headers)))
            : target.rawUrl;
          attachUrl(directFallback, startSec);
          return;
        }
        activeHlsSessionId = res.sessionId || '';
        attachUrl(res.playlistUrl, 0);
      }, { timeout: 25000 });
    } else {
      var playUrl = (hasHeaders || /\.m3u8(\?|$)/i.test(target.rawUrl))
        ? ('/api/stream?url=' + encodeURIComponent(target.rawUrl) + (hasHeaders ? ('&headers=' + encodeURIComponent(JSON.stringify(target.headers))) : ''))
        : target.rawUrl;
      showPlayerMsg('Loading video...');
      attachUrl(playUrl, startSec);
    }

    if (progressSaveTimer) clearInterval(progressSaveTimer);
    progressSaveTimer = setInterval(function () {
      if (playerOpen && !videoEl.paused && activePlayerTarget) {
        saveProgress(activePlayerTarget, videoEl.currentTime, videoEl.duration);
      }
    }, 5000);
  }

  function closePlayer() {
    if (progressSaveTimer) { clearInterval(progressSaveTimer); progressSaveTimer = 0; }
    if (bufferingTimer) { clearTimeout(bufferingTimer); bufferingTimer = 0; }
    if (playerReconnectTimer) { clearTimeout(playerReconnectTimer); playerReconnectTimer = 0; }
    playerRetryCount = 0;
    if (activePlayerTarget && videoEl.currentTime > 2) {
      saveProgress(activePlayerTarget, videoEl.currentTime, videoEl.duration);
    }
    clearHudTimer();
    hidePauseCard();
    stopHlsSession();
    try { videoEl.pause(); } catch (e) {}
    videoEl.removeAttribute('src');
    try { videoEl.load(); } catch (e) {}
    playerOpen = false;
    lastPlayerFocus = null;
    if (isPlayerFullscreen()) toggleFullscreen();
    $('tvPlayer').style.display = 'none';
    showPlayerMsg('');
    if (currentRoute === 'home') renderHomeRows();
    focusFirst();
  }

  function launchStreamEntry(stream, item, ep, resumeSec) {
    var headers = {};
    if (stream.behaviorHints && stream.behaviorHints.proxyHeaders && stream.behaviorHints.proxyHeaders.request) {
      headers = stream.behaviorHints.proxyHeaders.request;
    } else if (stream.headers) {
      headers = stream.headers;
    }
    var epLabel = ep ? ('S' + ep.season + ' E' + ep.episode + ' \u00B7 ' + ep.title) : '';
    var saved = resumeSec;
    if (saved === undefined || saved === null) {
      var h = getHistoryEntry(item.id, ep ? ep.id : '');
      saved = (h && h.positionSec > 5) ? h.positionSec : 0;
    }

    var isTorrent = !!(stream.infoHash || (stream.url && stream.url.indexOf('magnet:') === 0));
    if (isTorrent) {
      $('tvStreamNote').textContent = 'Resolving debrid stream...';
      xhrJson('POST', '/api/debrid/resolve', {
        infoHash: stream.infoHash || '',
        url: stream.url || '',
        title: item.title || '',
        fileIdx: stream.fileIdx,
        debrid: state.accounts
      }, function (err, res) {
        if (err || !res || !res.url) {
          showStatus('Debrid resolve failed: ' + (err ? err.message : 'no URL'), false);
          $('tvStreamNote').textContent = 'Could not resolve torrent stream.';
          return;
        }
        startStreamPlayback({
          media: item,
          episodeId: ep ? ep.id : '',
          episodeLabel: epLabel,
          season: ep ? ep.season : null,
          episode: ep ? ep.episode : null,
          streamTitle: stream.name || stream.addonName || '',
          rawUrl: res.url,
          headers: headers,
          resumeSec: saved
        }, false);
      }, { timeout: 25000 });
      return;
    }
    if (!stream.url) {
      showStatus('Stream has no playable URL.', false);
      return;
    }
    startStreamPlayback({
      media: item,
      episodeId: ep ? ep.id : '',
      episodeLabel: epLabel,
      season: ep ? ep.season : null,
      episode: ep ? ep.episode : null,
      streamTitle: stream.name || stream.addonName || '',
      rawUrl: stream.url,
      headers: headers,
      resumeSec: saved
    }, false);
  }

  function clonePlayerTarget(t) {
    if (!t) return null;
    return {
      media: t.media,
      episodeId: t.episodeId,
      episodeLabel: t.episodeLabel,
      season: t.season,
      episode: t.episode,
      streamTitle: t.streamTitle,
      rawUrl: t.rawUrl,
      headers: t.headers,
      resumeSec: (videoEl.currentTime > 5 ? Math.floor(videoEl.currentTime) : (t.resumeSec || 0))
    };
  }

  function retryCurrentStream() {
    if (!playerOpen || !activePlayerTarget) return;
    if (playerRetryCount > PLAYER_MAX_RETRIES) return;
    var forceTranscode = !activeHlsSessionId;
    // alternate strategy on each retry
    if (playerRetryCount === 2) forceTranscode = true;
    var nextTarget = clonePlayerTarget(activePlayerTarget);
    stopHlsSession();
    activeHlsSessionId = '';
    startStreamPlayback(nextTarget, forceTranscode);
  }

  videoEl.addEventListener('playing', function () {
    if (!playerOpen) return;
    if (bufferingTimer) { clearTimeout(bufferingTimer); bufferingTimer = 0; }
    if (playerReconnectTimer) { clearTimeout(playerReconnectTimer); playerReconnectTimer = 0; }
    playerRetryCount = 0;
    showPlayerMsg('');
    hidePauseCard();
    $('tvBtnPlay').textContent = 'Pause';
    if (hudVisible) setHudVisible(true);
  });
  videoEl.addEventListener('pause', function () {
    if (!playerOpen) return;
    $('tvBtnPlay').textContent = 'Play';
    setHudVisible(true);
    if (activePlayerTarget && videoEl.currentTime > 2) {
      saveProgress(activePlayerTarget, videoEl.currentTime, videoEl.duration);
    }
    armPauseCard();
  });
  videoEl.addEventListener('click', function () {
    if (playerOpen) toggleHud();
  });
  if (window.addEventListener) {
    window.addEventListener('mousemove', function () {
      if (playerOpen) pokeHud();
    });
    window.addEventListener('touchstart', function () {
      if (playerOpen) pokeHud();
    });
  }
  $('tvPlayerHud').addEventListener('click', function (e) {
    if (!playerOpen) return;
    if (closestByClass(e.target, 'tv-btn')) { pokeHud(); return; }
    toggleHud();
  });
  videoEl.addEventListener('waiting', function () {
    if (!playerOpen) return;
    showPlayerMsg('Buffering...');
    if (bufferingTimer) clearTimeout(bufferingTimer);
    bufferingTimer = setTimeout(function () {
      if (!playerOpen) return;
      if (playerRetryCount >= PLAYER_MAX_RETRIES) {
        showPlayerMsg('Playback stalled. Try another source.');
        setHudVisible(true);
        return;
      }
      playerRetryCount += 1;
      showPlayerMsg('Reconnecting... (' + playerRetryCount + '/' + PLAYER_MAX_RETRIES + ')');
      setHudVisible(true);
      retryCurrentStream();
    }, 12000);
  });
  videoEl.addEventListener('error', function () {
    if (!playerOpen) return;
    setHudVisible(true);
    if (playerRetryCount >= PLAYER_MAX_RETRIES) {
      if (!activeHlsSessionId && activePlayerTarget && activePlayerTarget.rawUrl) {
        showPlayerMsg('Format not supported natively — try "Compat Stream" below.');
      } else {
        showPlayerMsg('Playback failed. Try another source.');
      }
      return;
    }
    playerRetryCount += 1;
    showPlayerMsg('Playback error — retrying (' + playerRetryCount + '/' + PLAYER_MAX_RETRIES + ')...');
    if (playerReconnectTimer) clearTimeout(playerReconnectTimer);
    playerReconnectTimer = setTimeout(function () {
      if (playerOpen) retryCurrentStream();
    }, 1500);
  });
  videoEl.addEventListener('timeupdate', function () {
    var cur = videoEl.currentTime || 0;
    var dur = videoEl.duration || 0;
    $('tvTimeCur').textContent = fmtTime(cur);
    $('tvTimeDur').textContent = fmtTime(dur);
    $('tvProgressFill').style.width = (dur > 0 ? Math.min(100, (cur / dur) * 100) : 0) + '%';
  });

  /* ---------------- Library ---------------- */
  var libFilter = 'all';
  function renderLibrary() {
    var tabs = ['all', 'movies', 'series', 'history'];
    var tHtml = '';
    for (var ti = 0; ti < tabs.length; ti++) {
      var t = tabs[ti];
      var label = t === 'all' ? 'All Saved' : (t === 'movies' ? 'Movies' : (t === 'series' ? 'Series & Anime' : 'History'));
      tHtml += '<button type="button" class="tv-btn tv-btn-small tv-focusable ' +
        (libFilter === t ? 'tv-btn-primary' : 'tv-btn-glass') +
        '" data-lfilter="' + t + '">' + label + '</button>';
    }
    var gridHtml = '';
    if (libFilter === 'history') {
      for (var hi = 0; hi < state.history.length; hi++) {
        var h = state.history[hi];
        if (!h || !h.id) continue;
        var pct = h.durationSec > 0 ? Math.round((h.positionSec / h.durationSec) * 100) : 0;
        gridHtml += cardHtml(h, false, pct, (h.episodeLabel ? (h.episodeLabel + ' \u00B7 ') : '') + fmtTime(h.positionSec));
      }
    } else {
      for (var i = 0; i < state.library.length; i++) {
        var it = state.library[i];
        if (!it || !it.id) continue;
        if (libFilter === 'movies' && it.type !== 'movie') continue;
        if (libFilter === 'series' && it.type === 'movie') continue;
        gridHtml += cardHtml(it, false, 0, '');
      }
    }
    $('tvLibraryView').innerHTML =
      '<div class="tv-page-title">Library</div>' +
      '<div class="tv-chip-bar">' + tHtml + '</div>' +
      '<div class="tv-grid">' + (gridHtml || '<div class="tv-hint">Nothing saved here yet.</div>') + '</div>';
  }

  /* ---------------- Addons ---------------- */
  function renderAddons() {
    var rows = '';
    for (var i = 0; i < state.addons.length; i++) {
      var a = state.addons[i];
      if (!a) continue;
      rows += '<div class="tv-list-row tv-clearfix">' +
        '<div class="tv-list-row-left">' +
        '<div class="tv-list-name">' + esc(a.name || a.id) + (a.enabled === false ? ' <span class="tv-badge">DISABLED</span>' : '') + '</div>' +
        '<div class="tv-list-desc">' + esc(a.description || a.manifestUrl || a.baseUrl) + '</div>' +
        '</div>' +
        '<div class="tv-list-row-right">' +
        '<button type="button" class="tv-btn tv-btn-small tv-focusable ' + (a.enabled === false ? 'tv-btn-glass' : 'tv-btn-active') + '" data-addon-toggle="' + i + '">' + (a.enabled === false ? 'Enable' : 'Enabled') + '</button>' +
        '<button type="button" class="tv-btn tv-btn-small tv-btn-danger tv-focusable" data-addon-rm="' + i + '">Remove</button>' +
        '</div></div>';
    }
    $('tvAddonsView').innerHTML =
      '<div class="tv-page-title">Addons</div>' +
      '<div class="tv-panel">' +
      '<div class="tv-panel-title">Install Addon by URL</div>' +
      '<input id="tvAddonUrl" class="tv-input tv-focusable" type="text" placeholder="https://example.com/manifest.json">' +
      '<button type="button" id="tvAddonOsk" class="tv-btn tv-btn-glass tv-focusable">Keyboard</button>' +
      '<button type="button" id="tvAddonAddBtn" class="tv-btn tv-btn-primary tv-focusable">Install</button>' +
      '</div>' +
      (rows || '<div class="tv-hint">No addons installed.</div>');
    $('tvAddonOsk').onclick = function () {
      openOsk($('tvAddonUrl'), 'Addon Manifest URL', true, null);
    };
    $('tvAddonAddBtn').onclick = function () {
      var raw = trimStr($('tvAddonUrl').value);
      if (!raw) return;
      showStatus('Installing addon...', true);
      xhrJson('GET', '/api/addon/manifest?url=' + encodeURIComponent(raw), null, function (err, res) {
        if (err || !res || !res.manifest) {
          showStatus('Addon install failed: ' + (err ? err.message : 'invalid manifest'), false);
          return;
        }
        var m = res.manifest;
        var resArr = m.resources instanceof Array ? m.resources : [];
        var supportsStreams = false;
        var supportsMeta = false;
        for (var r = 0; r < resArr.length; r++) {
          var rn = typeof resArr[r] === 'string' ? resArr[r] : (resArr[r] && resArr[r].name);
          if (rn === 'stream') supportsStreams = true;
          if (rn === 'meta') supportsMeta = true;
        }
        var cats = [];
        if (m.catalogs instanceof Array) {
          for (var c = 0; c < m.catalogs.length; c++) {
            var cat = m.catalogs[c];
            if (cat && cat.type && cat.id) {
              cats.push({ type: cat.type, id: cat.id, name: cat.name || cat.id });
            }
          }
        }
        state.addons.push({
          id: m.id || res.manifestUrl,
          name: m.name || 'Addon',
          baseUrl: res.manifestUrl.replace(/\/manifest\.json(\?.*)?$/i, ''),
          manifestUrl: res.manifestUrl,
          description: cleanText(m.description),
          enabled: true,
          supportsMeta: supportsMeta,
          supportsStreams: supportsStreams,
          catalogs: cats
        });
        writeJson(KEYS.addons, state.addons);
        homeLoaded = false;
        showStatus('Installed ' + (m.name || 'addon') + '.', true);
        renderAddons();
      }, { timeout: 12000 });
    };
  }

  /* ---------------- Settings ---------------- */
  function renderSettings() {
    var transcodeOn = !!state.settings.preferFfmpegTranscode;
    var lowFxOn = !!state.lowFx;
    $('tvSettingsView').innerHTML =
      '<div class="tv-page-title">TV Mode Settings</div>' +
      '<div class="tv-panel">' +
      '<div class="tv-panel-title">Compatibility &amp; Performance</div>' +
      '<div class="tv-list-row tv-clearfix">' +
      '<div class="tv-list-row-left"><div class="tv-list-name">Prefer FFmpeg Compat Transcode</div>' +
      '<div class="tv-list-desc">Transcodes MKV/HEVC/AC3 on the Node server into universal HLS for older TVs.</div></div>' +
      '<div class="tv-list-row-right"><button type="button" id="tvSetTranscode" class="tv-btn tv-btn-small tv-focusable ' + (transcodeOn ? 'tv-btn-active' : 'tv-btn-glass') + '">' + (transcodeOn ? 'ON' : 'OFF') + '</button></div></div>' +
      '<div class="tv-list-row tv-clearfix">' +
      '<div class="tv-list-row-left"><div class="tv-list-name">Low-Effects Safe Mode</div>' +
      '<div class="tv-list-desc">Disables CSS transitions for ultra-slow Smart TV browsers.</div></div>' +
      '<div class="tv-list-row-right"><button type="button" id="tvSetLowFx" class="tv-btn tv-btn-small tv-focusable ' + (lowFxOn ? 'tv-btn-active' : 'tv-btn-glass') + '">' + (lowFxOn ? 'ON' : 'OFF') + '</button></div></div>' +
      '<div class="tv-list-row tv-clearfix">' +
      '<div class="tv-list-row-left"><div class="tv-list-name">Pair from Flux Phone (QR)</div>' +
      '<div class="tv-list-desc">Scan a one-time QR to import addons, plugins, accounts, lists &amp; history.</div></div>' +
      '<div class="tv-list-row-right"><button type="button" id="tvSetPair" class="tv-btn tv-btn-small tv-btn-primary tv-focusable">Show QR</button></div></div>' +
      '<div class="tv-list-row tv-clearfix">' +
      '<div class="tv-list-row-left"><div class="tv-list-name">Switch to Modern UI</div>' +
      '<div class="tv-list-desc">Open the full React desktop/mobile FluxWeb interface.</div></div>' +
      '<div class="tv-list-row-right"><a class="tv-btn tv-btn-small tv-btn-primary tv-focusable" href="/?modern=1">Open Modern UI</a></div></div>' +
      '</div>' +
      '<div class="tv-panel">' +
      '<div class="tv-panel-title">Server &amp; Cache</div>' +
      '<div id="tvServerInfo" class="tv-hint">Checking server...</div>' +
      '<button type="button" id="tvClearCache" class="tv-btn tv-btn-glass tv-focusable">Refresh Catalog Cache</button>' +
      '<button type="button" id="tvExportBtn" class="tv-btn tv-btn-glass tv-focusable">Show Backup JSON</button>' +
      '<div id="tvExportSlot"></div>' +
      '</div>' +
      '<div class="tv-panel"><div class="tv-panel-title">Remote Controls</div>' +
      '<div class="tv-muted">Arrows: Move focus &nbsp;\u00B7&nbsp; Enter / OK: Select &nbsp;\u00B7&nbsp; Back / Escape: Previous screen &nbsp;\u00B7&nbsp; In Player: Left/Right seek, OK play/pause.</div></div>';

    $('tvSetPair').onclick = openQrModal;
    $('tvSetTranscode').onclick = function () {
      state.settings.preferFfmpegTranscode = !state.settings.preferFfmpegTranscode;
      writeJson(KEYS.settings, state.settings);
      renderSettings();
      focusEl($('tvSetTranscode'));
    };
    $('tvSetLowFx').onclick = function () {
      state.lowFx = !state.lowFx;
      try { localStorage.setItem(KEYS.lowFx, state.lowFx ? '1' : '0'); } catch (e) {}
      applyLowFx();
      renderSettings();
      focusEl($('tvSetLowFx'));
    };
    $('tvClearCache').onclick = function () {
      jsonCache = {};
      homeLoaded = false;
      heroItems = [];
      homeRowsData = [];
      showStatus('Catalog cache cleared.', true);
    };
    $('tvExportBtn').onclick = function () {
      var payload = JSON.stringify({
        v: 2,
        addons: state.addons,
        library: state.library,
        watchlist: state.watchlist,
        history: state.history,
        settings: state.settings
      });
      $('tvExportSlot').innerHTML = '<textarea class="tv-textarea tv-focusable" readonly>' + esc(payload) + '</textarea>';
    };
    xhrJson('GET', '/api/server-info', null, function (err, info) {
      var el = $('tvServerInfo');
      if (!el) return;
      if (err || !info) { el.textContent = 'Could not load server info.'; return; }
      el.textContent = 'FFmpeg compat transcode: ' + (info.ffmpegAvailable ? 'Available' : 'Not installed') +
        (info.urls && info.urls.length ? ('  \u00B7  LAN: ' + info.urls.join(', ')) : '');
    }, { timeout: 5000 });
  }

  /* ---------------- QR Pairing (server-rendered PNG, zero deps) ---------------- */
  var qrPollTimer = 0;
  var qrSessionId = '';
  var qrUrls = [];
  var qrSelectedUrl = '';

  function stopQrPolling() {
    if (qrPollTimer) { clearInterval(qrPollTimer); qrPollTimer = 0; }
  }

  function renderQrForSelectedUrl() {
    var img = $('tvQrImg');
    var ph = $('tvQrPlaceholder');
    if (!qrSessionId || !qrSelectedUrl) {
      img.style.display = 'none';
      ph.style.display = 'block';
      return;
    }
    var base = qrSelectedUrl.replace(/\/+$/, '');
    var target = base + '/api/transfer/' + qrSessionId;
    var deepLink = 'flux://web-setup?id=' + encodeURIComponent(qrSessionId) + '&url=' + encodeURIComponent(target);
    img.src = '/api/qr.png?data=' + encodeURIComponent(deepLink);
    img.onload = function () {
      ph.style.display = 'none';
      img.style.display = 'block';
    };
    img.onerror = function () {
      img.style.display = 'none';
      ph.textContent = 'QR render failed';
      ph.style.display = 'block';
    };

    var urlBar = $('tvQrUrls');
    if (qrUrls.length > 1) {
      var uHtml = '';
      for (var i = 0; i < qrUrls.length; i++) {
        uHtml += '<button type="button" class="tv-btn tv-btn-small tv-focusable ' +
          (qrUrls[i] === qrSelectedUrl ? 'tv-btn-active' : 'tv-btn-glass') +
          '" data-qr-url-idx="' + i + '">' + esc(qrUrls[i]) + '</button>';
      }
      urlBar.innerHTML = uHtml;
    } else if (qrUrls.length === 1) {
      urlBar.innerHTML = '<span class="tv-muted">' + esc(qrUrls[0]) + '</span>';
    } else {
      urlBar.innerHTML = '';
    }
  }

  function importAddonsFromTransfer(payload) {
    var imported = 0;
    if (!(payload.addons instanceof Array)) return 0;
    var seenAddon = {};
    for (var i = 0; i < state.addons.length; i++) {
      if (state.addons[i] && state.addons[i].manifestUrl) seenAddon[state.addons[i].manifestUrl] = true;
      if (state.addons[i] && state.addons[i].id) seenAddon[state.addons[i].id] = true;
    }
    for (var i = 0; i < payload.addons.length; i++) {
      var a = payload.addons[i];
      if (!a || typeof a !== 'object') continue;
      var mUrl = typeof a.manifestUrl === 'string' ? trimStr(a.manifestUrl) : (typeof a.url === 'string' ? trimStr(a.url) : '');
      if (!mUrl && typeof a.baseUrl !== 'string') continue;
      var baseUrl = (typeof a.baseUrl === 'string' && a.baseUrl) ? a.baseUrl : mUrl.replace(/\/manifest\.json(\?.*)?$/i, '');
      var id = a.id || mUrl || baseUrl;
      if (seenAddon[mUrl] || seenAddon[id]) continue;
      seenAddon[mUrl] = true;
      seenAddon[id] = true;
      state.addons.push({
        id: id,
        name: a.name || 'Addon',
        baseUrl: baseUrl,
        manifestUrl: mUrl || (baseUrl + '/manifest.json'),
        description: cleanText(a.description),
        enabled: a.enabled !== false,
        supportsMeta: !!a.supportsMeta,
        supportsStreams: a.supportsStreams !== false,
        catalogs: (a.catalogs instanceof Array) ? a.catalogs : []
      });
      imported += 1;
    }
    writeJson(KEYS.addons, state.addons);
    return imported;
  }

  function importPluginsFromTransfer(payload) {
    if (!(payload.plugins instanceof Array)) return 0;
    writeJson(KEYS.plugins, payload.plugins);
    return payload.plugins.length;
  }

  function importAccountsFromTransfer(payload) {
    if (!isObj(payload.accounts)) return;
    for (var ak in payload.accounts) {
      if (payload.accounts.hasOwnProperty(ak) && payload.accounts[ak] !== undefined && payload.accounts[ak] !== null && payload.accounts[ak] !== '') {
        state.accounts[ak] = payload.accounts[ak];
      }
    }
    writeJson(KEYS.accounts, state.accounts);
  }

  function importSettingsFromTransfer(payload) {
    if (!isObj(payload.settings)) return;
    for (var sk in payload.settings) {
      if (payload.settings.hasOwnProperty(sk)) {
        state.settings[sk] = payload.settings[sk];
      }
    }
    writeJson(KEYS.settings, state.settings);
  }

  function importExtrasFromTransfer(payload) {
    var extras = readJson(KEYS.extras, {});
    if (!isObj(extras)) extras = {};
    var extraKeys = [
      'providerUrls', 'genericSites', 'customLists', 'smartPlaylists',
      'favoritePins', 'subscribedSeriesKeys', 'shuffleSeriesKeys',
      'dismissedContinueWatchingKeys', 'watchedIds', 'watchedEpisodes',
      'watchedRecords', 'userRatings'
    ];
    for (var i = 0; i < extraKeys.length; i++) {
      var ek = extraKeys[i];
      if (payload[ek] !== undefined && payload[ek] !== null) {
        extras[ek] = payload[ek];
      }
    }
    writeJson(KEYS.extras, extras);
  }

  function importLibraryFromTransfer(payload) {
    var imported = 0;
    if (!(payload.library instanceof Array)) return 0;
    var seenLib = {};
    for (var i = 0; i < state.library.length; i++) {
      if (state.library[i] && state.library[i].id) seenLib[state.library[i].id] = true;
    }
    for (var i = 0; i < payload.library.length; i++) {
      var li = payload.library[i];
      if (!li || !li.id || seenLib[li.id]) continue;
      seenLib[li.id] = true;
      state.library.push(li);
      imported += 1;
    }
    writeJson(KEYS.library, state.library);
    return imported;
  }

  function importWatchlistFromTransfer(payload) {
    var imported = 0;
    if (!(payload.watchlist instanceof Array)) return 0;
    var seenWl = {};
    for (var i = 0; i < state.watchlist.length; i++) {
      var existingWl = state.watchlist[i];
      var wId = typeof existingWl === 'string' ? existingWl : (existingWl && existingWl.id);
      if (wId) seenWl[wId] = true;
    }
    for (var i = 0; i < payload.watchlist.length; i++) {
      var nw = payload.watchlist[i];
      var nwId = typeof nw === 'string' ? nw : (nw && nw.id);
      if (!nwId || seenWl[nwId]) continue;
      seenWl[nwId] = true;
      state.watchlist.push(nw);
      imported += 1;
    }
    writeJson(KEYS.watchlist, state.watchlist);
    return imported;
  }

  function importHistoryFromTransfer(payload) {
    var imported = 0;
    if (!(payload.history instanceof Array)) return 0;
    var hMap = {};
    for (var i = 0; i < state.history.length; i++) {
      var eh = state.history[i];
      if (eh && eh.id) hMap[historyKey(eh.id, eh.episodeId)] = eh;
    }
    for (var i = 0; i < payload.history.length; i++) {
      var nh = payload.history[i];
      if (!nh || !nh.id) continue;
      var hKey = historyKey(nh.id, nh.episodeId);
      if (!hMap[hKey] || (nh.at || 0) > (hMap[hKey].at || 0)) {
        hMap[hKey] = {
          id: nh.id,
          imdbId: nh.imdbId || '',
          type: nh.type || 'movie',
          title: nh.title || nh.id,
          poster: nh.poster || '',
          backdrop: nh.backdrop || '',
          episodeId: nh.episodeId || '',
          episodeLabel: nh.episodeLabel || '',
          season: nh.season !== undefined ? nh.season : null,
          episode: nh.episode !== undefined ? nh.episode : null,
          positionSec: nh.positionSec !== undefined ? nh.positionSec : Math.floor((nh.positionMs || 0) / 1000),
          durationSec: nh.durationSec !== undefined ? nh.durationSec : Math.floor((nh.durationMs || 0) / 1000),
          at: nh.at || new Date().getTime(),
          lastStream: nh.lastStream || null
        };
        imported += 1;
      }
    }
    var mergedHist = [];
    for (var hk in hMap) {
      if (hMap.hasOwnProperty(hk)) mergedHist.push(hMap[hk]);
    }
    mergedHist.sort(function (x, y) { return (y.at || 0) - (x.at || 0); });
    state.history = mergedHist.slice(0, MAX_HISTORY);
    writeJson(KEYS.history, state.history);
    return imported;
  }

  function applyTransferPayload(payload) {
    if (!isObj(payload)) throw new Error('Invalid transfer payload');
    var importedAddons = importAddonsFromTransfer(payload);
    var importedPlugins = importPluginsFromTransfer(payload);
    importAccountsFromTransfer(payload);
    importSettingsFromTransfer(payload);
    importExtrasFromTransfer(payload);
    var importedLibrary = importLibraryFromTransfer(payload);
    var importedWatchlist = importWatchlistFromTransfer(payload);
    var importedHistory = importHistoryFromTransfer(payload);

    homeLoaded = false;
    return 'Imported ' + importedAddons + ' addon(s), ' + importedPlugins + ' plugin(s), ' +
      importedLibrary + ' library, ' + importedWatchlist + ' watchlist, and ' + importedHistory + ' history item(s).';
  }


  function startQrSession() {
    stopQrPolling();
    qrSessionId = '';
    $('tvQrImg').style.display = 'none';
    $('tvQrPlaceholder').textContent = 'Generating QR...';
    $('tvQrPlaceholder').style.display = 'block';
    $('tvQrSummary').style.display = 'none';
    $('tvQrState').className = 'tv-qr-state';
    $('tvQrState').textContent = 'Preparing transfer session...';

    var infoDone = false;
    var initDone = false;
    var initErr = null;

    function maybeStartPolling() {
      if (!infoDone || !initDone) return;
      if (initErr || !qrSessionId) {
        $('tvQrPlaceholder').textContent = 'Error';
        $('tvQrState').className = 'tv-qr-state err';
        $('tvQrState').textContent = 'Could not start transfer session.';
        return;
      }
      renderQrForSelectedUrl();
      $('tvQrState').textContent = 'Waiting for phone scan (single-use, 5 min)...';
      qrPollTimer = setInterval(function () {
        if (!qrOpen || !qrSessionId) { stopQrPolling(); return; }
        xhrJson('GET', '/api/transfer/' + encodeURIComponent(qrSessionId), null, function (err, res) {
          if (!qrOpen) return;
          if (err && /404/.test(err.message || '')) {
            stopQrPolling();
            $('tvQrImg').style.display = 'none';
            $('tvQrPlaceholder').textContent = 'QR expired';
            $('tvQrPlaceholder').style.display = 'block';
            $('tvQrState').className = 'tv-qr-state err';
            $('tvQrState').textContent = 'Session expired. Press "New QR" to try again.';
            return;
          }
          if (err || !res) return;
          if (res.status === 'ready' && res.payload) {
            stopQrPolling();
            try {
              var msg = applyTransferPayload(res.payload);
              $('tvQrState').className = 'tv-qr-state ok';
              $('tvQrState').textContent = 'Sync Complete!';
              $('tvQrSummary').textContent = msg;
              $('tvQrSummary').style.display = 'block';
              showStatus('Phone setup imported.', true);
              if (currentRoute === 'home') loadHome();
              else if (currentRoute === 'addons') renderAddons();
              else if (currentRoute === 'library') renderLibrary();
            } catch (e) {
              $('tvQrState').className = 'tv-qr-state err';
              $('tvQrState').textContent = 'Import failed: ' + (e && e.message ? e.message : 'invalid payload');
            }
          } else if (res.status === 'expired' || res.status === 'invalid') {
            stopQrPolling();
            $('tvQrState').className = 'tv-qr-state err';
            $('tvQrState').textContent = 'Session expired. Press "New QR".';
          }
        }, { timeout: 6000 });
      }, 2000);
    }

    xhrJson('GET', '/api/server-info', null, function (err, info) {
      if (!err && info && info.urls instanceof Array && info.urls.length) {
        qrUrls = info.urls;
        if (!qrSelectedUrl) qrSelectedUrl = qrUrls[0];
      } else {
        qrUrls = [window.location.protocol + '//' + window.location.host];
        qrSelectedUrl = qrUrls[0];
      }
      infoDone = true;
      maybeStartPolling();
    }, { timeout: 6000 });

    xhrJson('POST', '/api/transfer/init', {}, function (err, sess) {
      initErr = err;
      if (!err && sess && sess.id) qrSessionId = sess.id;
      initDone = true;
      maybeStartPolling();
    }, { timeout: 8000 });
  }

  function openQrModal() {
    qrOpen = true;
    $('tvQrModal').style.display = 'block';
    focusEl($('tvQrClose'));
    startQrSession();
  }

  function closeQrModal() {
    stopQrPolling();
    qrOpen = false;
    $('tvQrModal').style.display = 'none';
    focusFirst();
  }

  /* ---------------- Optional On-Screen Keyboard (OSK) ---------------- */
  var oskTargetInput = null;
  var oskText = '';
  var oskUrlMode = false;
  var oskShift = false;
  var oskOnDone = null;

  function updateOskPreview() {
    var prev = $('tvOskPreview');
    if (oskText) {
      prev.textContent = oskText;
      prev.className = 'tv-osk-preview';
    } else {
      prev.textContent = oskUrlMode ? 'Enter URL...' : 'Type text...';
      prev.className = 'tv-osk-preview empty';
    }
  }

  function renderOsk() {
    updateOskPreview();

    var rows = oskUrlMode
      ? [
        ['1', '2', '3', '4', '5', '6', '7', '8', '9', '0'],
        ['q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p'],
        ['a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l', ':'],
        ['z', 'x', 'c', 'v', 'b', 'n', 'm', '/', '.', '-'],
        ['_', '?', '=', '&', 'https://', 'manifest.json']
      ]
      : [
        ['1', '2', '3', '4', '5', '6', '7', '8', '9', '0'],
        ['q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p'],
        ['a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l'],
        ['z', 'x', 'c', 'v', 'b', 'n', 'm', '-', "'"]
      ];

    var html = '';
    for (var r = 0; r < rows.length; r++) {
      html += '<div class="tv-osk-row">';
      for (var c = 0; c < rows[r].length; c++) {
        var rawKey = rows[r][c];
        var label = (rawKey.length === 1 && oskShift && /[a-z]/.test(rawKey)) ? rawKey.toUpperCase() : rawKey;
        var extraCls = rawKey.length > 2 ? ' tv-osk-key-wide' : '';
        html += '<button type="button" class="tv-osk-key tv-focusable' + extraCls + '" data-osk-ch="' + esc(label) + '">' + esc(label) + '</button>';
      }
      html += '</div>';
    }
    html += '<div class="tv-osk-row">' +
      '<button type="button" class="tv-osk-key tv-osk-key-wide tv-focusable" data-osk-act="shift">' + (oskShift ? 'ABC' : 'abc') + '</button>' +
      '<button type="button" class="tv-osk-key tv-osk-key-space tv-focusable" data-osk-act="space">Space</button>' +
      '<button type="button" class="tv-osk-key tv-osk-key-wide tv-focusable" data-osk-act="bksp">Backspace</button>' +
      '<button type="button" class="tv-osk-key tv-osk-key-wide tv-focusable" data-osk-act="clear">Clear</button>' +
      '<button type="button" class="tv-osk-key tv-osk-key-done tv-focusable" data-osk-act="done">Done</button>' +
      '</div>';
    $('tvOskKeys').innerHTML = html;
  }

  function openOsk(inputEl, title, urlMode, onDone) {
    oskTargetInput = inputEl;
    oskText = inputEl ? (inputEl.value || '') : '';
    oskUrlMode = !!urlMode;
    oskShift = false;
    oskOnDone = onDone || null;
    oskOpen = true;
    $('tvOskTitle').textContent = title || 'On-Screen Keyboard';
    $('tvOskModal').style.display = 'block';
    renderOsk();
    var firstKey = $('tvOskKeys').getElementsByTagName('button')[0];
    if (firstKey) focusEl(firstKey);
  }

  function closeOsk(commit) {
    oskOpen = false;
    $('tvOskModal').style.display = 'none';
    if (commit && oskTargetInput) {
      oskTargetInput.value = oskText;
      if (oskOnDone) oskOnDone(oskText);
    }
    if (oskTargetInput) focusEl(oskTargetInput);
    else focusFirst();
  }

  /* ---------------- Routing ---------------- */
  function goBack() {
    if (playerOpen) { closePlayer(); return; }
    if (oskOpen) { closeOsk(false); return; }
    if (qrOpen) { closeQrModal(); return; }
    if (modalOpen) { closeStreamPicker(); return; }
    if (currentRoute === 'home') return;
    if (window.history && window.history.length > 1) {
      window.history.back();
    } else {
      navigate('#/home');
    }
  }

  function route() {
    var h = (window.location.hash || '').replace(/^#/, '');
    if (!h || h === '/' || h === '/home') {
      showOnlyView('home');
      loadHome();
      focusFirst();
      return;
    }
    var m = h.match(/^\/title\/([^\/]+)\/(.+)$/);
    if (m) {
      loadTitle(safeDecode(m[1]), safeDecode(m[2]));
      return;
    }
    m = h.match(/^\/person\/(.+)$/);
    if (m) {
      loadPerson(safeDecode(m[1]));
      return;
    }
    m = h.match(/^\/search(?:\/(.*))?$/);
    if (m) {
      showOnlyView('search');
      var q = safeDecode(m[1] || '');
      $('tvSearchInput').value = q;
      if (q) runSearch(q);
      else renderRecentSearches();
      focusEl($('tvSearchInput'));
      return;
    }
    if (h === '/library') {
      showOnlyView('library');
      renderLibrary();
      focusFirst();
      return;
    }
    if (h === '/addons') {
      showOnlyView('addons');
      renderAddons();
      focusFirst();
      return;
    }
    if (h === '/settings') {
      showOnlyView('settings');
      renderSettings();
      focusFirst();
      return;
    }
    showOnlyView('home');
    loadHome();
    focusFirst();
  }

  /* ---------------- Spatial D-pad remote engine ---------------- */
  var lastFocused = null;

  function isElementVisible(el) {
    if (!el || el.disabled) return false;
    if (el.offsetWidth <= 0 && el.offsetHeight <= 0) return false;
    var cur = el;
    while (cur && cur.nodeType === 1) {
      if (cur.style && cur.style.display === 'none') return false;
      cur = cur.parentNode;
    }
    return true;
  }

  function getFocusableList() {
    var scope = playerOpen ? $('tvPlayer') : (oskOpen ? $('tvOskModal') : (qrOpen ? $('tvQrModal') : (modalOpen ? $('tvStreamModal') : $('tvApp'))));
    var all = scope.querySelectorAll('.tv-focusable');
    var list = [];
    for (var i = 0; i < all.length; i++) {
      if (isElementVisible(all[i])) list.push(all[i]);
    }
    return list;
  }

  function getFocusedEl() {
    if (document.activeElement && hasClass(document.activeElement, 'tv-focusable') && isElementVisible(document.activeElement)) {
      return document.activeElement;
    }
    return (lastFocused && isElementVisible(lastFocused)) ? lastFocused : null;
  }

  function focusEl(el) {
    if (!el) return;
    if (lastFocused && lastFocused !== el) removeClass(lastFocused, 'tv-focused');
    lastFocused = el;
    addClass(el, 'tv-focused');
    try { el.focus(); } catch (e) {}
    scrollIntoViewSafe(el);
  }

  function scrollIntoViewSafe(el) {
    if (!el || playerOpen) return;
    // Scroll horizontal row container if inside one
    var track = closestByClass(el, 'tv-row-track');
    if (track) {
      var tr = track.getBoundingClientRect();
      var er = el.getBoundingClientRect();
      if (er.left < tr.left + 20) {
        track.scrollLeft = Math.max(0, track.scrollLeft - (tr.left + 20 - er.left));
      } else if (er.right > tr.right - 20) {
        track.scrollLeft += (er.right - tr.right + 20);
      }
    }
    // Scroll modal list if inside modal
    var mList = closestByClass(el, 'tv-stream-list');
    if (mList) {
      var mr = mList.getBoundingClientRect();
      var em = el.getBoundingClientRect();
      if (em.top < mr.top + 8) mList.scrollTop -= (mr.top + 8 - em.top);
      else if (em.bottom > mr.bottom - 8) mList.scrollTop += (em.bottom - mr.bottom + 8);
      return;
    }
    if (modalOpen) return;
    var rect = el.getBoundingClientRect();
    var topPad = 92;
    var botPad = 48;
    var vh = window.innerHeight || document.documentElement.clientHeight || 720;
    if (rect.top < topPad) {
      window.scrollTo(0, Math.max(0, (window.pageYOffset || document.documentElement.scrollTop || 0) - (topPad - rect.top)));
    } else if (rect.bottom > vh - botPad) {
      window.scrollTo(0, (window.pageYOffset || document.documentElement.scrollTop || 0) + (rect.bottom - (vh - botPad)));
    }
  }

  function focusFirst() {
    var list = getFocusableList();
    if (!list.length) return;
    // Prefer content focus over topbar on home/title
    if (!modalOpen && !playerOpen) {
      for (var i = 0; i < list.length; i++) {
        if (!closestByClass(list[i], 'tv-topbar')) {
          focusEl(list[i]);
          return;
        }
      }
    }
    focusEl(list[0]);
  }

  function moveFocus(dir) {
    var list = getFocusableList();
    if (!list.length) return;
    var cur = getFocusedEl();
    if (!cur) { focusEl(list[0]); return; }
    var cr = cur.getBoundingClientRect();
    var cx = cr.left + cr.width / 2;
    var cy = cr.top + cr.height / 2;
    var best = null;
    var bestScore = 1e12;
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (el === cur) continue;
      var r = el.getBoundingClientRect();
      var ex = r.left + r.width / 2;
      var ey = r.top + r.height / 2;
      var dx = ex - cx;
      var dy = ey - cy;
      var primary = 0;
      var secondary = 0;
      if (dir === 'right') {
        if (dx <= 4) continue;
        primary = dx;
        secondary = Math.abs(dy);
      } else if (dir === 'left') {
        if (dx >= -4) continue;
        primary = -dx;
        secondary = Math.abs(dy);
      } else if (dir === 'down') {
        if (dy <= 4) continue;
        primary = dy;
        secondary = Math.abs(dx);
      } else if (dir === 'up') {
        if (dy >= -4) continue;
        primary = -dy;
        secondary = Math.abs(dx);
      }
      // Strongly prefer aligned neighbors along the movement axis
      var score = primary + secondary * 2.6;
      if (score < bestScore) {
        bestScore = score;
        best = el;
      }
    }
    if (best) focusEl(best);
  }

  /* ---------------- Global events ---------------- */
  document.addEventListener('click', function (e) {
    var target = e.target;
    var recentBtn = closestByAttr(target, 'data-recent-q');
    if (recentBtn) {
      var rq = recentBtn.getAttribute('data-recent-q');
      $('tvSearchInput').value = rq;
      runSearch(rq);
      return;
    }
    var navBtn = closestByAttr(target, 'data-route');
    if (navBtn) { navigate('#/' + navBtn.getAttribute('data-route')); return; }

    var heroDot = closestByAttr(target, 'data-hero-idx');
    if (heroDot) { setHero(parseInt(heroDot.getAttribute('data-hero-idx'), 10)); return; }

    var openCard = closestByAttr(target, 'data-open-id');
    if (openCard) {
      navigate('#/title/' + encodeURIComponent(openCard.getAttribute('data-open-type') || 'movie') + '/' + encodeURIComponent(openCard.getAttribute('data-open-id')));
      return;
    }

    var resumeCard = closestByAttr(target, 'data-resume-idx');
    if (resumeCard) {
      var h = state.history[parseInt(resumeCard.getAttribute('data-resume-idx'), 10)];
      if (h) {
        if (h.lastStream && h.lastStream.url) {
          startStreamPlayback({
            media: { id: h.id, imdbId: h.imdbId, type: h.type, title: h.title, poster: h.poster, backdrop: h.backdrop },
            episodeId: h.episodeId,
            episodeLabel: h.episodeLabel,
            season: h.season,
            episode: h.episode,
            streamTitle: h.lastStream.streamTitle || '',
            rawUrl: h.lastStream.url,
            headers: h.lastStream.headers || {},
            resumeSec: h.positionSec || 0
          }, false);
        } else {
          navigate('#/title/' + encodeURIComponent(h.type || 'movie') + '/' + encodeURIComponent(h.id));
        }
      }
      return;
    }

    var personBtn = closestByAttr(target, 'data-person');
    if (personBtn) {
      navigate('#/person/' + encodeURIComponent(personBtn.getAttribute('data-person')));
      return;
    }

    var seasonBtn = closestByAttr(target, 'data-season');
    if (seasonBtn && currentDetail) {
      currentSeason = parseInt(seasonBtn.getAttribute('data-season'), 10);
      var sb = $('tvSeasonBar');
      if (sb) {
        var sbs = sb.getElementsByTagName('button');
        for (var i = 0; i < sbs.length; i++) {
          var sn = parseInt(sbs[i].getAttribute('data-season'), 10);
          removeClass(sbs[i], 'tv-btn-primary');
          removeClass(sbs[i], 'tv-btn-glass');
          addClass(sbs[i], sn === currentSeason ? 'tv-btn-primary' : 'tv-btn-glass');
        }
      }
      renderEpisodesForSeason(currentDetail, currentSeason);
      return;
    }

    var epBtn = closestByAttr(target, 'data-ep-idx');
    if (epBtn && currentDetail && currentDetail.videos) {
      var parts = epBtn.getAttribute('data-ep-idx').split(':');
      var ss = parseInt(parts[0], 10);
      var ee = parseInt(parts[1], 10);
      for (var j = 0; j < currentDetail.videos.length; j++) {
        if (currentDetail.videos[j].season === ss && currentDetail.videos[j].episode === ee) {
          openStreamPicker(currentDetail, currentDetail.videos[j]);
          return;
        }
      }
      return;
    }

    var sf = closestByAttr(target, 'data-sfilter');
    if (sf) {
      pickerFilter = sf.getAttribute('data-sfilter');
      renderStreamPickerList();
      return;
    }

    var playBtn = closestByAttr(target, 'data-play-idx');
    if (playBtn && pickerItem) {
      var sIdx = parseInt(playBtn.getAttribute('data-play-idx'), 10);
      var sEntry = pickerStreams[sIdx];
      if (sEntry) launchStreamEntry(sEntry, pickerItem, pickerEp, null);
      return;
    }

    var lf = closestByAttr(target, 'data-lfilter');
    if (lf) {
      libFilter = lf.getAttribute('data-lfilter');
      renderLibrary();
      return;
    }

    var at = closestByAttr(target, 'data-addon-toggle');
    if (at) {
      var idx = parseInt(at.getAttribute('data-addon-toggle'), 10);
      if (state.addons[idx]) {
        state.addons[idx].enabled = state.addons[idx].enabled === false;
        writeJson(KEYS.addons, state.addons);
        homeLoaded = false;
        renderAddons();
      }
      return;
    }

    var ar = closestByAttr(target, 'data-addon-rm');
    if (ar) {
      var rIdx = parseInt(ar.getAttribute('data-addon-rm'), 10);
      state.addons.splice(rIdx, 1);
      writeJson(KEYS.addons, state.addons);
      homeLoaded = false;
      renderAddons();
      return;
    }

    var qu = closestByAttr(target, 'data-qr-url-idx');
    if (qu) {
      var uIdx = parseInt(qu.getAttribute('data-qr-url-idx'), 10);
      if (qrUrls[uIdx]) {
        qrSelectedUrl = qrUrls[uIdx];
        renderQrForSelectedUrl();
      }
      return;
    }

    var oc = closestByAttr(target, 'data-osk-ch');
    if (oc) {
      oskText += oc.getAttribute('data-osk-ch');
      updateOskPreview();
      return;
    }

    var oa = closestByAttr(target, 'data-osk-act');
    if (oa) {
      var act = oa.getAttribute('data-osk-act');
      if (act === 'shift') {
        oskShift = !oskShift;
        renderOsk();
        var sameShift = $('tvOskKeys').querySelector('[data-osk-act="shift"]');
        if (sameShift) focusEl(sameShift);
      } else if (act === 'space') {
        oskText += ' ';
        updateOskPreview();
      } else if (act === 'bksp') {
        oskText = oskText.substring(0, Math.max(0, oskText.length - 1));
        updateOskPreview();
      } else if (act === 'clear') {
        oskText = '';
        updateOskPreview();
      } else if (act === 'done') {
        closeOsk(true);
      }
    }
  });

  $('tvPairBtn').onclick = openQrModal;
  $('tvQrClose').onclick = closeQrModal;
  $('tvQrDone').onclick = closeQrModal;
  $('tvQrNew').onclick = startQrSession;
  $('tvOskCancel').onclick = function () { closeOsk(false); };
  $('tvSearchOsk').onclick = function () {
    openOsk($('tvSearchInput'), 'Search Movies, Series & Anime', false, function (val) {
      navigate('#/search/' + encodeURIComponent(trimStr(val)));
    });
  };

  $('tvSearchGo').onclick = function () {
    var q = trimStr($('tvSearchInput').value);
    navigate('#/search/' + encodeURIComponent(q));
  };
  $('tvSearchClear').onclick = function () {
    $('tvSearchInput').value = '';
    $('tvSearchGrid').innerHTML = '';
    $('tvSearchStatus').textContent = '';
    focusEl($('tvSearchInput'));
  };
  $('tvStreamClose').onclick = closeStreamPicker;
  $('tvPlayerBack').onclick = closePlayer;
  $('tvBtnPlay').onclick = function () {
    if (videoEl.paused) { var p = videoEl.play(); if (p && p.catch) p.catch(function () {}); }
    else { try { videoEl.pause(); } catch (e) {} }
    setHudVisible(true);
  };
  $('tvBtnRew').onclick = function () {
    try { videoEl.currentTime = Math.max(0, (videoEl.currentTime || 0) - 10); } catch (e) {}
    setHudVisible(true);
  };
  $('tvBtnFwd').onclick = function () {
    try { videoEl.currentTime = Math.min(videoEl.duration || 1e9, (videoEl.currentTime || 0) + 30); } catch (e) {}
    setHudVisible(true);
  };
  $('tvBtnRestart').onclick = function () {
    try { videoEl.currentTime = 0; } catch (e) {}
    setHudVisible(true);
  };
  $('tvBtnTranscode').onclick = function () {
    if (!activePlayerTarget) return;
    var resume = Math.floor(videoEl.currentTime || 0);
    var nextTarget = {
      media: activePlayerTarget.media,
      episodeId: activePlayerTarget.episodeId,
      episodeLabel: activePlayerTarget.episodeLabel,
      season: activePlayerTarget.season,
      episode: activePlayerTarget.episode,
      streamTitle: activePlayerTarget.streamTitle,
      rawUrl: activePlayerTarget.rawUrl,
      headers: activePlayerTarget.headers,
      resumeSec: resume
    };
    startStreamPlayback(nextTarget, !activeHlsSessionId);
  };
  $('tvBtnSwitchStream').onclick = function () {
    var media = activePlayerTarget ? activePlayerTarget.media : null;
    var ep = (currentDetail && activePlayerTarget && activePlayerTarget.episodeId && currentDetail.videos)
      ? (function () {
        for (var i = 0; i < currentDetail.videos.length; i++) {
          if (currentDetail.videos[i].id === activePlayerTarget.episodeId) return currentDetail.videos[i];
        }
        return null;
      })()
      : null;
    closePlayer();
    if (media) openStreamPicker(media, ep);
  };
  if ($('tvBtnFullscreen')) {
    $('tvBtnFullscreen').onclick = function () {
      toggleFullscreen();
      setHudVisible(true);
    };
  }
  var fsChangeEvents = ['fullscreenchange', 'webkitfullscreenchange', 'msfullscreenchange', 'mozfullscreenchange'];
  for (var fsIdx = 0; fsIdx < fsChangeEvents.length; fsIdx++) {
    document.addEventListener(fsChangeEvents[fsIdx], function () {
      updateFullscreenBtn();
      if (playerOpen) setHudVisible(true);
    });
  }

  /* Keyboard + Smart TV remote key handler (Samsung Tizen 10009, LG webOS 461, media keys) */
  document.addEventListener('keydown', function (e) {
    var code = e.keyCode || e.which || 0;
    var key = e.key || '';
    var active = document.activeElement;
    var isInput = active && (active.tagName === 'INPUT' || active.tagName === 'TEXTAREA');

    // Back keys across desktop, Tizen (10009), webOS (461), Android TV
    if (key === 'Escape' || key === 'GoBack' || key === 'XF86Back' || code === 27 || code === 10009 || code === 461 || (code === 8 && !isInput)) {
      e.preventDefault();
      goBack();
      return;
    }

    // Media transport keys + TV player remote controls
    if (playerOpen) {
      // Any key while hidden brings the HUD back first
      if (!hudVisible) {
        if (code === 37 || code === 38 || code === 39 || code === 40) {
          e.preventDefault();
          setHudVisible(true);
          focusEl($('tvBtnPlay'));
          if (code === 37) moveFocus('left');
          else if (code === 39) moveFocus('right');
          return;
        }
        if (code === 13 || key === 'Enter' || key === 'Select') {
          e.preventDefault();
          setHudVisible(true);
          focusEl($('tvBtnPlay'));
          return;
        }
      }
      pokeHud();

      if (key === 'f' || key === 'F') {
        e.preventDefault();
        toggleFullscreen();
        return;
      }
      if (key === 'MediaPlayPause' || key === ' ' || code === 179 || code === 10252) {
        e.preventDefault();
        $('tvBtnPlay').click();
        return;
      }
      if (key === 'MediaPlay' || code === 415) {
        e.preventDefault();
        var pr = videoEl.play();
        if (pr && pr.catch) pr.catch(function () {});
        setHudVisible(true);
        return;
      }
      if (key === 'MediaPause' || code === 19) {
        e.preventDefault();
        try { videoEl.pause(); } catch (err) {}
        setHudVisible(true);
        return;
      }
      if (key === 'MediaStop' || code === 413) {
        e.preventDefault();
        closePlayer();
        return;
      }
      if (key === 'MediaRewind' || code === 412) {
        e.preventDefault();
        $('tvBtnRew').click();
        return;
      }
      if (key === 'MediaFastForward' || code === 417) {
        e.preventDefault();
        $('tvBtnFwd').click();
        return;
      }
      if (code === 13 || key === 'Enter' || key === 'Select') {
        e.preventDefault();
        var focusedBtn = getFocusedEl();
        if (focusedBtn && focusedBtn.id !== 'tvVideo' && focusedBtn.click) {
          focusedBtn.click();
        } else {
          setHudVisible(true);
          focusEl($('tvBtnPlay'));
        }
        return;
      }
    }

    if (isInput && (code === 37 || code === 39)) return;
    if (isInput && code === 13 && active.id === 'tvSearchInput') {
      e.preventDefault();
      $('tvSearchGo').click();
      return;
    }

    if (code === 37) { e.preventDefault(); moveFocus('left'); return; }
    if (code === 38) { e.preventDefault(); moveFocus('up'); return; }
    if (code === 39) { e.preventDefault(); moveFocus('right'); return; }
    if (code === 40) { e.preventDefault(); moveFocus('down'); return; }
  });

  if (window.addEventListener) {
    window.addEventListener('hashchange', route);
    window.addEventListener('error', function (e) {
      if (e && e.message) showStatus('Error: ' + e.message, false);
    });
  }

  /* Debounced live search + recent chips */
  (function () {
    var input = $('tvSearchInput');
    if (!input || !input.addEventListener) return;
    var timer = 0;
    input.addEventListener('input', function () {
      if (timer) clearTimeout(timer);
      var val = input.value;
      timer = setTimeout(function () {
        if (trimStr(val).length >= 3) runSearch(val);
      }, 500);
    });
  })();

  /* Auto-reconnect when network returns */
  if (window.addEventListener) {
    window.addEventListener('online', function () {
      showStatus('Connection restored.', true);
      if (currentRoute === 'home') { homeLoaded = false; heroItems = []; homeRowsData = []; loadHome(); }
    });
    window.addEventListener('offline', function () {
      showStatus('You are offline. Cached data may still be available.', false);
    });
  }

  /* Auto low-effects for very slow devices (one-time heuristic) */
  try {
    if (localStorage.getItem(KEYS.lowFx) === null) {
      var t0 = new Date().getTime();
      var acc = 0;
      for (var i = 0; i < 200000; i++) acc += i;
      var dt = new Date().getTime() - t0;
      if (dt > 80) {
        state.lowFx = true;
        localStorage.setItem(KEYS.lowFx, '1');
      }
    }
  } catch (e) {}

  /* Boot */
  loadStore();
  route();
})();
