/* Flux browser hub — served by the phone. Token bootstraps from the
   embedded value (when opened via the paired link) into localStorage. */
function storeGet(k) { try { return localStorage.getItem(k) || ''; } catch (e) { return ''; } }
function storeSet(k, v) { try { localStorage.setItem(k, v); } catch (e) {} }
function storeRemove(k) { try { localStorage.removeItem(k); } catch (e) {} }
/* The token may arrive embedded in index.html (window var, replaced by
   the server on the root route) or in this file's own placeholder
   (replaced when app.js itself is fetched with ?t=). A leftover
   placeholder means neither happened (e.g. static file preview). The
   sentinel is built by concatenation so the server's blanket placeholder
   replacement cannot rewrite this comparison itself. */
var EMBEDDED_TOKEN = window.__FLUX_EMBEDDED_TOKEN__ || "__TOKEN__";
if (EMBEDDED_TOKEN === '__' + 'TOKEN__') EMBEDDED_TOKEN = '';
var token = storeGet('flux_token');
if (EMBEDDED_TOKEN) {
  token = EMBEDDED_TOKEN;
  storeSet('flux_token', token);
  if (location.search.indexOf('t=') >= 0) {
    history.replaceState(null, '', location.pathname + location.hash);
  }
}
var requested = {};
try { requested = JSON.parse(storeGet('flux_requested') || '{}'); } catch (e) { requested = {}; }
var pendingAfterPair = null;
var homeData = null;
var ICON = {
  star: '<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2l2.9 6.6 7.1.6-5.4 4.7 1.6 7L12 17.3 5.8 20.9l1.6-7L2 9.2l7.1-.6z"/></svg>',
  check: '<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M9 16.2l-3.5-3.5L4 14.2l5 5 11-11-1.4-1.4z"/></svg>',
  back: '<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20z"/></svg>',
  play: '<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5v14l11-7z"/></svg>',
  calendar: '<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M19 3h-1V1h-2v2H8V1H6v2H5a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V5a2 2 0 0 0-2-2zm0 18H5V9h14z"/></svg>',
  pin: '<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2a7 7 0 0 0-7 7c0 5.25 7 13 7 13s7-7.75 7-13a7 7 0 0 0-7-7zm0 9.5A2.5 2.5 0 1 1 14.5 9 2.5 2.5 0 0 1 12 11.5z"/></svg>',
  person: '<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 12a5 5 0 1 0-5-5 5 5 0 0 0 5 5zm0 2c-4 0-8 2-8 5v3h16v-3c0-3-4-5-8-5z"/></svg>'
};

function $(id) { return document.getElementById(id); }
function esc(s) {
  return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}
function authed(path) {
  if (!token) return path;
  return path + (path.indexOf('?') >= 0 ? '&' : '?') + 't=' + encodeURIComponent(token);
}
var apiCache = {};
var apiCacheOrder = [];
var API_CACHE_MAX = 80;
function apiCacheGet(key, ttlMs) {
  var entry = apiCache[key];
  if (!entry) return null;
  if (Date.now() - entry.at >= ttlMs) {
    delete apiCache[key];
    return null;
  }
  return entry.data;
}
function apiCacheSet(key, data) {
  if (!apiCache[key]) apiCacheOrder.push(key);
  apiCache[key] = { data: data, at: Date.now() };
  while (apiCacheOrder.length > API_CACHE_MAX) {
    var oldKey = apiCacheOrder.shift();
    delete apiCache[oldKey];
  }
}
function api(path, opts) {
  return fetch(authed(path), opts).then(function (r) {
    if (!r.ok) throw new Error('HTTP ' + r.status);
    return r.json();
  });
}
function apiCached(path, ttlMs) {
  var hit = apiCacheGet(path, ttlMs);
  if (hit !== null) return Promise.resolve(hit);
  return api(path).then(function (data) {
    apiCacheSet(path, data);
    return data;
  });
}

/* Image src for hub JSON: already /img-proxied when the phone rewrote it;
   keep absolute/relative server paths, blank otherwise. */
function imgSrc(u) {
  if (!u) return '';
  var s = String(u);
  return /^(https?:)?\/\//i.test(s) || s.charAt(0) === '/' ? s : '';
}
function fmtTime(ms) {
  if (!isFinite(ms) || ms < 0) ms = 0;
  var s = Math.round(ms / 1000);
  var h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
  function p2(n) { return (n < 10 ? '0' : '') + n; }
  return h > 0 ? h + ':' + p2(m) + ':' + p2(sec) : m + ':' + p2(sec);
}
function metaLine(item) {
  var parts = [];
  if (item.year) parts.push(esc(item.year));
  if (item.rating) parts.push(ICON.star + ' ' + esc(item.rating));
  return parts.join(' · ');
}
function saveRequested() { storeSet('flux_requested', JSON.stringify(requested)); }
function clearToken() { token = ''; storeRemove('flux_token'); refreshPairButton(); }

/* ---------------- pairing ---------------- */
function openPair(after) {
  pendingAfterPair = after || null;
  $('pairModal').hidden = false;
  $('pairError').textContent = '';
  setTimeout(function () { $('pairInput').focus(); }, 50);
}
function closePair() { $('pairModal').hidden = true; pendingAfterPair = null; }
function refreshPairButton() { $('pairBtn').hidden = !!token; }
function requirePair(after) {
  if (token) { after(); return true; }
  openPair(after);
  return false;
}
$('pairBtn').addEventListener('click', function () { openPair(null); });
$('pairCancel').addEventListener('click', closePair);
$('pairModal').addEventListener('click', function (e) { if (e.target === $('pairModal')) closePair(); });
function submitPair() {
  var v = $('pairInput').value.trim();
  if (!v) { $('pairError').textContent = 'Enter the link code from the phone.'; return; }
  /* Accept a pasted share link too: pull its ?t= token out instead of
     storing the whole URL as a (never-valid) token. */
  var tm = v.match(/[?&]t=([^&#\s]+)/);
  if (tm) { try { v = decodeURIComponent(tm[1]); } catch (e) { v = tm[1]; } }
  token = v;
  storeSet('flux_token', v);
  refreshPairButton();
  var after = pendingAfterPair;
  closePair();
  if (after) after();
}
$('pairConnect').addEventListener('click', submitPair);
$('pairInput').addEventListener('keydown', function (e) { if (e.key === 'Enter') submitPair(); });

/* ---------------- request ---------------- */
function doRequest(item, episodeLabel, btn) {
  requirePair(function () {
    var body = { id: item.id, type: item.type || 'movie', title: item.title || '', year: item.year || null, episodeLabel: episodeLabel || null };
    fetch(authed('/api/request'), { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); })
      .then(function () {
        var key = item.id + '|' + (episodeLabel || '');
        requested[key] = true; saveRequested();
        if (btn) { btn.innerHTML = ICON.check + ' Requested'; btn.disabled = true; btn.classList.add('requested'); }
        // Temporary status: back to the normal Request button after 5s.
        setTimeout(function () {
          delete requested[key]; saveRequested();
          if (btn) {
            btn.innerHTML = (btn.classList.contains('ep-request') ? 'Request' : 'Request this show');
            btn.disabled = false;
            btn.classList.remove('requested');
          }
        }, 5000);
      })
      .catch(function (e) {
        if (e && /403/.test(e.message || '')) {
          /* Stored token rejected: drop it and re-pair instead of
             failing forever with the same dead token. */
          clearToken();
          if (btn) btn.textContent = 'Try again';
          openPair(null);
          $('pairError').textContent = 'That pairing token was rejected. Enter the current token from the Flux share link on the phone.';
        } else if (btn) btn.textContent = 'Try again';
      });
  });
}
function requestButton(item, episodeLabel, label) {
  var key = item.id + '|' + (episodeLabel || '');
  var done = !!requested[key];
  return '<button class="btn-glass ep-request' + (done ? ' requested' : '') + '" data-request-id="' + esc(item.id) + '" data-request-type="' + esc(item.type || 'movie') + '" data-request-title="' + esc(item.title || '') + '" data-request-year="' + esc(item.year || '') + '" data-episode="' + esc(episodeLabel || '') + '"' + (done ? ' disabled' : '') + '>' + (done ? ICON.check + ' Requested' : esc(label || 'Request')) + '</button>';
}
document.addEventListener('click', function (e) {
  var b = e.target && e.target.closest ? e.target.closest('[data-request-id]') : null;
  if (!b) return;
  doRequest({ id: b.getAttribute('data-request-id'), type: b.getAttribute('data-request-type'), title: b.getAttribute('data-request-title'), year: b.getAttribute('data-request-year') }, b.getAttribute('data-episode') || null, b);
});

/* ---------------- live errors ---------------- */
/* One visible place for failures (API down, catalogue empty, search
   failed): previously they only replaced one section's text, so a broken
   endpoint looked like a blank page. The hub itself auto-updates from the
   phone's version.json, so fixes reach the PC without reinstalling. */
function showLiveError(msg) {
  var box = $('liveError');
  var txt = $('liveErrorText');
  if (!box || !txt) return;
  txt.textContent = msg;
  box.hidden = false;
}
function clearLiveError() {
  var box = $('liveError');
  if (box) box.hidden = true;
}
document.addEventListener('DOMContentLoaded', function () {
  var x = $('liveErrorDismiss');
  if (x) x.addEventListener('click', clearLiveError);
});

/* ---------------- home ---------------- */
function cardHtml(item) {
  var art = item.backdrop || item.poster || '';
  var meta = metaLine(item);
  return '<button class="card" tabindex="0" data-open="' + esc(item.type || 'movie') + '/' + esc(item.id) + '" aria-label="' + esc(item.title) + '">' +
    (art ? '<img loading="lazy" src="' + esc(art) + '" alt="" onerror="this.style.display=\'none\'">' : '') +
    '<span class="card-grad"></span>' +
    (item.rating ? '<span class="card-badge">' + ICON.star + ' ' + esc(item.rating) + '</span>' : '') +
    '<span class="card-info"><span class="card-title">' + esc(item.title) + '</span>' +
    (meta ? '<span class="card-meta">' + meta + '</span>' : '') + '</span></button>';
}

var heroItems = [];
var heroIdx = 0;
var heroHover = false;
var heroReqGen = 0;
var heroPreloadMap = {};
function preloadImg(url) {
  if (!url || heroPreloadMap[url]) return;
  heroPreloadMap[url] = true;
  var p = new Image();
  p.src = url;
}
function setHeroItem(idx) {
  if (!heroItems.length) return;
  heroIdx = ((idx % heroItems.length) + heroItems.length) % heroItems.length;
  var item = heroItems[heroIdx];
  var gen = ++heroReqGen;
  var img = $('heroImg');
  var nextSrc = item.backdrop || item.poster || '';
  if (img && nextSrc && img.getAttribute('src') !== nextSrc) {
    var loader = new Image();
    loader.onload = function () {
      if (gen !== heroReqGen) return;
      img.src = nextSrc;
      img.style.opacity = '1';
    };
    loader.onerror = function () {
      if (gen !== heroReqGen) return;
      img.style.opacity = '0.35';
    };
    loader.src = nextSrc;
    // If already decoded in cache, swap right away with no fade gap.
    if (loader.complete) {
      img.src = nextSrc;
      img.style.opacity = '1';
    }
  } else if (img && nextSrc) {
    img.style.opacity = '1';
  }
  // Silently preload the next slide so auto-advance is instant.
  if (heroItems.length > 1) {
    var upcoming = heroItems[(heroIdx + 1) % heroItems.length];
    preloadImg(upcoming.backdrop || upcoming.poster || '');
  }
  var kickerEl = $('heroKicker');
  if (kickerEl) kickerEl.textContent = (item.type === 'series' ? 'Series' : 'Film') + (item.year ? ' · ' + item.year : '');
  var logoEl = $('heroLogo');
  var titleEl = $('heroTitle');
  if (item.logo && logoEl) {
    logoEl.style.display = 'block';
    titleEl.style.display = 'none';
    logoEl.src = item.logo;
    logoEl.alt = item.title || '';
    logoEl.onerror = function () { logoEl.style.display = 'none'; titleEl.style.display = 'block'; };
  } else {
    if (logoEl) logoEl.style.display = 'none';
    titleEl.style.display = 'block';
    titleEl.textContent = item.title || '';
  }
  var ovEl = $('heroOverview');
  if (ovEl) ovEl.textContent = item.overview || '';
  var meta = '';
  if (item.rating) meta += '<span>' + ICON.star + ' ' + esc(item.rating) + '</span>';
  (item.genres || []).slice(0, 4).forEach(function (g) { meta += '<span>' + esc(g) + '</span>'; });
  var metaEl = $('heroMeta');
  if (metaEl) metaEl.innerHTML = meta;
  var playEl = $('heroPlay');
  if (playEl) playEl.onclick = function () { location.hash = '#/title/' + (item.type || 'movie') + '/' + item.id; };
  var rb = $('heroRequest');
  var key = item.id + '|';
  rb.innerHTML = requested[key] ? (ICON.check + ' Requested') : 'Request this show';
  rb.classList.toggle('requested', !!requested[key]);
  rb.disabled = !!requested[key];
  rb.onclick = function () { doRequest(item, null, rb); };
  var dots = $('heroDots');
  if (dots) {
    var all = dots.querySelectorAll('button');
    for (var i = 0; i < all.length; i++) all[i].classList.toggle('active', i === heroIdx);
  }
}
setInterval(function () {
  if (heroHover || document.hidden || !$('homeView').offsetParent || heroItems.length < 2) return;
  if (location.hash && location.hash !== '#/') return;
  setHeroItem(heroIdx + 1);
}, 6000);
document.addEventListener('DOMContentLoaded', function () {
  var hero = $('hero');
  if (!hero) return;
  hero.addEventListener('mouseenter', function () { heroHover = true; });
  hero.addEventListener('mouseleave', function () { heroHover = false; });
  hero.addEventListener('focusin', function () { heroHover = true; });
  hero.addEventListener('focusout', function () { heroHover = false; });
});

function renderHome(data) {
  homeData = data;
  var rows = (data && data.rows) || [];
  heroItems = [];
  var seen = {};
  rows.forEach(function (row) {
    (row.items || []).forEach(function (it) {
      if (it.backdrop && !seen[it.id] && heroItems.length < 8) { seen[it.id] = true; heroItems.push(it); }
    });
  });
  if (!heroItems.length && rows.length && rows[0].items && rows[0].items.length) heroItems = [rows[0].items[0]];
  var hero = $('hero');
  hero.hidden = !heroItems.length;
  var dots = $('heroDots');
  if (dots) {
    dots.innerHTML = '';
    heroItems.forEach(function (it, i) {
      var b = document.createElement('button');
      b.setAttribute('aria-label', 'Featured ' + (i + 1) + ': ' + (it.title || ''));
      b.addEventListener('click', function () { setHeroItem(i); });
      dots.appendChild(b);
    });
  }
  if (heroItems.length) setHeroItem(0);
  var html = '';
  rows.forEach(function (row) {
    if (!row.items || !row.items.length) return;
    html += '<section class="row"><h2 class="section-title">' + esc(row.title) + '</h2><div class="row-scroll">';
    row.items.forEach(function (it) { html += cardHtml(it); });
    html += '</div></section>';
  });
  $('rows').innerHTML = html;
  enhanceRows($('rows'));
  $('homeStatus').textContent = html ? '' : 'No catalogue loaded — check the phone is online and try again.';
}
function loadHome() {
  $('homeStatus').textContent = 'Loading…';
  apiCached('/api/home', 300000).then(function (d) {
    clearLiveError();
    renderHome(d);
  }).catch(function (e) {
    $('homeStatus').textContent = 'Could not load the catalogue.';
    showLiveError('Could not load the catalogue from the phone (' + (e && e.message ? e.message : 'network error') + '). Check both devices are on the same Wi-Fi.');
  });
}

/* ---------------- row scrolling (PC: wheel, drag, arrows, keys) ----------------
   Rows are overflow-x:auto with hidden scrollbars. A mouse wheel normally
   scrolls the PAGE vertically, so without this block a desktop user has no
   way to move along a category except trackpad swipe. Enhancements:
   - wheel over a row converts vertical delta to horizontal scroll (only
     while the row can still move that way; at the edge the page scrolls);
   - pointer drag with click suppression past a small threshold;
   - hover chevron buttons scrolling by ~a pageful;
   - ArrowLeft/ArrowRight while focus is inside a row. */
function closestRowScroller(target) {
  return target && target.closest ? target.closest('.row-scroll, .cast-row') : null;
}
document.addEventListener('wheel', function (e) {
  var el = closestRowScroller(e.target);
  if (!el) return;
  var dx = Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.deltaY;
  if (!dx) return;
  var max = el.scrollWidth - el.clientWidth;
  if (max <= 0) return;
  var next = el.scrollLeft + dx;
  if ((dx < 0 && el.scrollLeft <= 0) || (dx > 0 && el.scrollLeft >= max)) return;
  e.preventDefault();
  el.scrollLeft = Math.max(0, Math.min(max, next));
}, { passive: false });

var rowDrag = null;
var rowDragRaf = 0;
var rowDragTargetLeft = 0;
var suppressRowClick = false;
document.addEventListener('pointerdown', function (e) {
  if (e.pointerType !== 'mouse' && e.pointerType !== 'pen') return;
  if (e.button !== 0) return;
  var el = closestRowScroller(e.target);
  if (!el || el.scrollWidth <= el.clientWidth) return;
  if (e.target.closest && e.target.closest('.row-arrow')) return;
  rowDrag = { el: el, x: e.clientX, left: el.scrollLeft, moved: false };
});
document.addEventListener('pointermove', function (e) {
  if (!rowDrag) return;
  var dx = e.clientX - rowDrag.x;
  if (!rowDrag.moved && Math.abs(dx) > 6) {
    rowDrag.moved = true;
    rowDrag.el.classList.add('dragging');
  }
  if (rowDrag.moved) {
    rowDragTargetLeft = rowDrag.left - dx;
    if (!rowDragRaf) {
      rowDragRaf = requestAnimationFrame(function () {
        rowDragRaf = 0;
        if (rowDrag && rowDrag.moved) rowDrag.el.scrollLeft = rowDragTargetLeft;
      });
    }
  }
});
function endRowDrag() {
  if (rowDragRaf) {
    try { cancelAnimationFrame(rowDragRaf); } catch (e) {}
    rowDragRaf = 0;
  }
  if (!rowDrag) return;
  if (rowDrag.moved) {
    suppressRowClick = true;
    rowDrag.el.classList.remove('dragging');
    setTimeout(function () { suppressRowClick = false; }, 80);
  }
  rowDrag = null;
}
document.addEventListener('pointerup', endRowDrag);
document.addEventListener('pointercancel', endRowDrag);
document.addEventListener('click', function (e) {
  if (suppressRowClick) {
    suppressRowClick = false;
    e.stopPropagation();
    e.preventDefault();
  }
}, true);

document.addEventListener('keydown', function (e) {
  if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
  var el = closestRowScroller(e.target);
  if (!el) return;
  var step = Math.max(200, el.clientWidth * 0.8);
  el.scrollBy({ left: e.key === 'ArrowLeft' ? -step : step, behavior: 'smooth' });
  e.preventDefault();
});

function enhanceRows(root) {
  var scope = root || document;
  var rows = scope.querySelectorAll('.row');
  for (var i = 0; i < rows.length; i++) {
    (function (row) {
      if (row.querySelector('.row-arrow')) return;
      var sc = row.querySelector('.row-scroll');
      if (!sc) return;
      [['prev', 'Scroll left', '‹'], ['next', 'Scroll right', '›']].forEach(function (cfg) {
        var b = document.createElement('button');
        b.type = 'button';
        b.className = 'row-arrow row-arrow-' + cfg[0];
        b.setAttribute('aria-label', cfg[1]);
        b.textContent = cfg[2];
        b.addEventListener('click', function () {
          var dir = cfg[0] === 'prev' ? -1 : 1;
          sc.scrollBy({ left: dir * sc.clientWidth * 0.8, behavior: 'smooth' });
        });
        row.appendChild(b);
      });
    })(rows[i]);
  }
}

/* ---------------- streaming now ---------------- */
var nowInFlight = false;
var nowTimer = 0;
function schedulePollNow(delayMs) {
  if (nowTimer) { clearTimeout(nowTimer); nowTimer = 0; }
  nowTimer = setTimeout(pollNow, delayMs);
}
function pollNow() {
  nowTimer = 0;
  if (document.hidden || nowInFlight) { schedulePollNow(5000); return; }
  nowInFlight = true;
  fetch('/api/now').then(function (r) { return r.json(); }).then(function (st) {
    nowInFlight = false;
    var sec = $('nowSection');
    if (!st || !st.playing) { sec.hidden = true; $('navNow').hidden = true; schedulePollNow(5000); return; }
    sec.hidden = false; $('navNow').hidden = false;
    var art = st.backdrop || st.poster || '';
    var nowImg = $('nowImg');
    if (nowImg.getAttribute('src') !== art) nowImg.src = art;
    nowImg.style.display = art ? 'block' : 'none';
    $('nowTitle').textContent = st.title || 'Now playing';
    var remain = (st.durationMs > 0) ? (st.durationMs - st.positionMs) : 0;
    $('nowSub').textContent = fmtTime(st.positionMs) + ' of ' + fmtTime(st.durationMs) + (remain > 0 ? ' · ' + fmtTime(remain) + ' left' : '');
    $('nowBar').style.width = Math.round((st.progress || 0) * 100) + '%';
    schedulePollNow(4000);
  }).catch(function () {
    nowInFlight = false;
    schedulePollNow(6000);
  });
}
function goWatch() {
  requirePair(function () { location.href = authed('/watch'); });
}
$('nowCard').addEventListener('click', goWatch);
$('navNow').addEventListener('click', goWatch);
document.addEventListener('visibilitychange', function () {
  if (!document.hidden && !nowInFlight) schedulePollNow(150);
});

/* ---------------- details ---------------- */
function showView(which) {
  $('homeView').hidden = which !== 'home';
  $('detailsView').hidden = which !== 'details';
  $('personView').hidden = which !== 'person';
  $('searchView').hidden = which !== 'search';
  if (which === 'home') { $('navHome').classList.add('active'); } else { $('navHome').classList.remove('active'); }
}
function initialsOf(name) {
  return String(name || '')
    .split(/\s+/).filter(Boolean).slice(0, 2)
    .map(function (p) { return p.charAt(0).toUpperCase(); })
    .join('');
}
function episodeRowHtml(item, ep) {
  var label = 'S' + ep.season + ' E' + ep.episode;
  var thumb = ep.thumbnail
    ? '<div class="ep-thumb-wrap"><img loading="lazy" src="' + esc(ep.thumbnail) + '" alt=""></div>'
    : '';
  return '<div class="ep-row">' + thumb +
    '<span class="ep-num">' + esc(ep.episode) + '</span>' +
    '<div class="ep-info"><div class="ep-title">' + esc(ep.title) + '</div>' +
    (ep.overview ? '<div class="ep-overview">' + esc(ep.overview) + '</div>' : '') +
    '<div class="ep-overview">' + esc(label) + (ep.released ? ' · ' + esc(ep.released) : '') + '</div></div>' +
    requestButton(item, label, 'Request') + '</div>';
}
function castCardHtml(c) {
  var photo = c.photo
    ? '<img loading="lazy" src="' + esc(c.photo) + '" alt="" onerror="this.parentNode.innerHTML=\'<span class=&quot;cast-initials&quot;>' + esc(initialsOf(c.name)) + '</span>\'">'
    : '<span class="cast-initials">' + esc(initialsOf(c.name)) + '</span>';
  return '<button type="button" class="cast-card" data-person="' + esc(c.name) + '">' +
    '<div class="cast-avatar">' + photo + '</div>' +
    '<div class="cast-name">' + esc(c.name) + '</div>' +
    (c.role ? '<div class="cast-role">' + esc(c.role) + '</div>' : '') +
    '</button>';
}
function renderDetails(d) {
  var item = { id: d.id, type: d.type, title: d.title, year: d.year };
  var meta = '';
  if (d.type) meta += '<span class="badge">' + esc(String(d.type).toUpperCase()) + '</span>';
  if (d.year) meta += '<span>' + esc(d.year) + '</span>';
  if (d.runtime) meta += '<span>' + esc(d.runtime) + '</span>';
  if (d.rating) meta += '<span class="star">' + ICON.star + ' ' + esc(d.rating) + '</span>';
  if (d.ageRating) meta += '<span class="badge">' + esc(d.ageRating) + '</span>';
  var genres = (d.genres || []).map(function (g) { return '<span class="genre-chip">' + esc(g) + '</span>'; }).join('');
  var cast = (d.cast || []).slice(0, 24).map(castCardHtml).join('');
  var crew = [];
  if ((d.directors || []).length) crew.push('Director: ' + d.directors.join(', '));
  if ((d.writers || []).length) crew.push('Writers: ' + d.writers.join(', '));

  var facts = '';
  function fact(label, value, mono) {
    if (!value) return;
    facts += '<div class="fact-pill"><span class="muted">' + esc(label) + '</span><strong' + (mono ? ' class="mono"' : '') + '>' + esc(value) + '</strong></div>';
  }
  fact('Director', (d.directors || []).join(', '));
  fact('Runtime', d.runtime);
  fact('Released', d.year);
  fact('IMDb', /^tt\d+$/.test(d.id || '') ? d.id : null, true);

  var epsBySeason = {};
  (d.episodes || []).forEach(function (ep) { (epsBySeason[ep.season] = epsBySeason[ep.season] || []).push(ep); });
  var seasons = Object.keys(epsBySeason).map(function (s) { return parseInt(s, 10); }).sort(function (a, b) { return a - b; });
  var epsHtml = '';
  if (seasons.length) {
    var selSeason = seasons[0];
    var pills = seasons.map(function (s) {
      return '<button class="season-pill' + (s === selSeason ? ' active' : '') + '" data-season="' + s + '">' + (s === 0 ? 'Specials' : 'Season ' + s) + '</button>';
    }).join('');
    var list = epsBySeason[selSeason].map(function (ep) { return episodeRowHtml(item, ep); }).join('');
    epsHtml = '<div class="details-section"><h3>Episodes</h3><div class="season-select" id="seasonPills">' + pills + '</div><div id="episodeList">' + list + '</div></div>';
  }

  var key = d.id + '|';
  var reqDone = !!requested[key];
  var logo = imgSrc(d.logo);
  $('detailsView').innerHTML =
    '<button class="backbtn" id="backBtn" aria-label="Back">' + ICON.back + '</button>' +
    '<section class="details-hero">' +
      (d.backdrop ? '<img class="bg" src="' + esc(d.backdrop) + '" alt="">' : '') +
      '<div class="scrim"></div>' +
      '<div class="details-inner">' +
        (d.poster ? '<div class="details-poster-wrap"><img class="details-poster" src="' + esc(d.poster) + '" alt=""></div>' : '') +
        '<div class="details-head">' +
          (logo
            ? '<img class="details-logo" src="' + esc(logo) + '" alt="' + esc(d.title) + '" onerror="this.style.display=\'none\';var t=document.getElementById(\'detailsTitle\');if(t)t.hidden=false"><h1 id="detailsTitle" hidden>' + esc(d.title) + '</h1>'
            : '<h1 id="detailsTitle">' + esc(d.title) + '</h1>') +
          '<div class="meta-line">' + meta + '</div>' +
          (genres ? '<div class="genres">' + genres + '</div>' : '') +
          (d.overview ? '<p class="overview" style="-webkit-line-clamp:5">' + esc(d.overview) + '</p>' : '') +
          '<div class="hero-actions">' +
            '<button id="detailsRequest" class="btn-primary"' + (reqDone ? ' disabled' : '') + '>' + (reqDone ? (ICON.check + ' Requested') : 'Request this show') + '</button>' +
          '</div>' +
        '</div>' +
      '</div>' +
    '</section>' +
    '<section class="details-body">' +
      (facts ? '<div class="details-section details-facts">' + facts + '</div>' : '') +
      (cast ? '<div class="details-section"><h3>Cast &amp; Crew</h3><div class="cast-wrap">' +
          '<button type="button" class="row-arrow row-arrow-prev" aria-label="Scroll cast left">‹</button>' +
          '<div class="cast-row" id="castRow">' + cast + '</div>' +
          '<button type="button" class="row-arrow row-arrow-next" aria-label="Scroll cast right">›</button>' +
          '</div></div>' : '') +
      (crew.length ? '<div class="details-section"><h3>Crew</h3><p class="overview">' + esc(crew.join(' · ')) + '</p></div>' : '') +
      epsHtml +
    '</section>';
  showView('details');
  window.scrollTo(0, 0);
  var bb = $('backBtn');
  if (bb) bb.addEventListener('click', function () { history.back(); });
  var dr = $('detailsRequest');
  if (dr) dr.addEventListener('click', function () { doRequest(item, null, dr); });
  var pillsEl = $('seasonPills');
  if (pillsEl) {
    pillsEl.addEventListener('click', function (e) {
      var b = e.target && e.target.closest ? e.target.closest('[data-season]') : null;
      if (!b) return;
      var s = parseInt(b.getAttribute('data-season'), 10);
      var listEl = $('episodeList');
      if (listEl) listEl.innerHTML = (epsBySeason[s] || []).map(function (ep) { return episodeRowHtml(item, ep); }).join('');
      var all = pillsEl.querySelectorAll('.season-pill');
      for (var i = 0; i < all.length; i++) all[i].classList.toggle('active', parseInt(all[i].getAttribute('data-season'), 10) === s);
    });
  }
}
var detailsReqGen = 0;
function loadDetails(type, id) {
  var gen = ++detailsReqGen;
  var path = '/api/title?id=' + encodeURIComponent(id) + '&type=' + encodeURIComponent(type);
  var cached = apiCacheGet(path, 300000);
  if (cached) { clearLiveError(); renderDetails(cached); return; }
  $('detailsView').innerHTML = '<div class="status-line" style="padding-top:140px">Loading…</div>';
  showView('details');
  apiCached(path, 300000)
    .then(function (d) { if (gen !== detailsReqGen) return; clearLiveError(); renderDetails(d); })
    .catch(function (e) {
      if (gen !== detailsReqGen) return;
      $('detailsView').innerHTML = '<div class="status-line" style="padding-top:140px">Could not load this title.</div>';
      showLiveError('Could not load this title (' + (e && e.message ? e.message : 'network error') + ').');
    });
}

/* ---------------- person (actor) ---------------- */
function renderPerson(p) {
  var personTab = 'popular';
  var popular = p.popularCredits || [];
  var latest = p.latestCredits || [];
  function cardsFor(credits) {
    return credits.map(function (c) {
      return '<button class="card" data-open="' + esc(c.type || 'movie') + '/' + esc(c.id) + '" aria-label="' + esc(c.title) + '">' +
        (c.poster ? '<img loading="lazy" src="' + esc(c.poster) + '" alt="" onerror="this.style.display=\'none\'">' : '') +
        '<span class="card-grad"></span>' +
        '<span class="card-info"><span class="card-title">' + esc(c.title) + '</span>' +
        '<span class="card-meta">' + esc(c.character || (c.type === 'series' ? 'Series' : 'Movie')) + (c.year ? ' · ' + esc(c.year) : '') + '</span></span></button>';
    }).join('');
  }
  function filmographyHtml() {
    var credits = personTab === 'popular' ? popular : latest;
    return '<div class="hero-actions" style="justify-content:space-between;margin-bottom:14px">' +
        '<h2 class="person-film-head">Filmography (' + credits.length + ')</h2>' +
        '<div class="chip-row">' +
          '<button type="button" class="chip' + (personTab === 'popular' ? ' active' : '') + '" data-ptab="popular">Popular</button>' +
          '<button type="button" class="chip' + (personTab === 'latest' ? ' active' : '') + '" data-ptab="latest">Latest</button>' +
        '</div></div>' +
      (credits.length ? '<div class="grid">' + cardsFor(credits) + '</div>' :
        '<div class="glass-card muted">No credits found for ' + esc(p.name) + '.</div>');
  }
  $('personView').innerHTML =
    '<div class="person-shell">' +
      '<div class="person-topline"><button class="iconpill" id="personBack" aria-label="Back">' + ICON.back + '</button>' +
      '<span class="muted small">Cast &amp; Filmography</span></div>' +
      '<section class="glass-card person-header">' +
        '<div class="person-avatar">' + (p.photo
          ? '<img loading="lazy" src="' + esc(p.photo) + '" alt="" onerror="this.parentNode.innerHTML=\'<span class=&quot;cast-initials&quot;>' + esc(initialsOf(p.name)) + '</span>\'">'
          : '<span class="cast-initials">' + esc(initialsOf(p.name)) + '</span>') + '</div>' +
        '<div class="person-head-info">' +
          '<div class="person-name-line"><h1>' + esc(p.name) + '</h1>' + (p.knownFor ? '<span class="badge badge-accent">' + esc(p.knownFor) + '</span>' : '') + '</div>' +
          '<div class="hero-meta person-meta">' +
            (p.birthdayLine ? '<span>' + ICON.calendar + ' ' + esc(p.birthdayLine) + '</span>' : '') +
            (p.birthPlace ? '<span>' + ICON.pin + ' ' + esc(p.birthPlace) + '</span>' : '') +
          '</div>' +
          (p.biography
            ? '<p class="muted bio clamped" id="personBio">' + esc(p.biography) + '</p>' +
              (p.biography.length > 220 ? '<button class="readmore" id="bioMore">Read more</button>' : '')
            : '') +
        '</div>' +
      '</section>' +
      '<div id="personFilmography">' + filmographyHtml() + '</div>' +
    '</div>';
  showView('person');
  window.scrollTo(0, 0);
  var pb = $('personBack');
  if (pb) pb.addEventListener('click', function () { history.back(); });
  var bm = $('bioMore');
  if (bm) bm.addEventListener('click', function () {
    var bio = $('personBio');
    if (!bio) return;
    var expanded = bio.classList.toggle('expanded');
    bm.textContent = expanded ? 'Show less' : 'Read more';
  });
  var filmEl = $('personFilmography');
  if (filmEl) filmEl.addEventListener('click', function (e) {
    var b = e.target && e.target.closest ? e.target.closest('[data-ptab]') : null;
    if (!b) return;
    personTab = b.getAttribute('data-ptab');
    filmEl.innerHTML = filmographyHtml();
  });
}
var personReqGen = 0;
function loadPerson(name) {
  var gen = ++personReqGen;
  var path = '/api/person?name=' + encodeURIComponent(name);
  var cached = apiCacheGet(path, 300000);
  if (cached) { clearLiveError(); renderPerson(cached); return; }
  $('personView').innerHTML = '<div class="status-line" style="padding-top:140px">Loading…</div>';
  showView('person');
  apiCached(path, 300000)
    .then(function (p) { if (gen !== personReqGen) return; clearLiveError(); renderPerson(p); })
    .catch(function (e) {
      if (gen !== personReqGen) return;
      $('personView').innerHTML = '<div class="status-line" style="padding-top:140px">Could not load this person.</div>';
      showLiveError('Could not load this person (' + (e && e.message ? e.message : 'network error') + ').');
    });
}

/* ---------------- search ---------------- */
var searchReqGen = 0;
var searchDebounceTimer = 0;
function doSearch(q) {
  var trimmed = q.trim();
  if (!trimmed) { showView('home'); return; }
  var gen = ++searchReqGen;
  var path = '/api/search?q=' + encodeURIComponent(trimmed);
  showView('search');
  $('searchTitle').textContent = 'Results for “' + trimmed + '”';
  var cached = apiCacheGet(path, 120000);
  if (cached) {
    var cachedItems = (cached && cached.items) || [];
    $('searchGrid').innerHTML = cachedItems.map(function (it) { return cardHtml(it); }).join('');
    $('searchStatus').textContent = cachedItems.length ? '' : 'No results found.';
    return;
  }
  $('searchStatus').textContent = 'Searching…';
  $('searchGrid').innerHTML = '';
  apiCached(path, 120000).then(function (data) {
    if (gen !== searchReqGen) return;
    var items = (data && data.items) || [];
    $('searchGrid').innerHTML = items.map(function (it) { return cardHtml(it); }).join('');
    $('searchStatus').textContent = items.length ? '' : 'No results found.';
  }).catch(function (e) {
    if (gen !== searchReqGen) return;
    $('searchStatus').textContent = 'Search failed.';
    showLiveError('Search failed (' + (e && e.message ? e.message : 'network error') + ').');
  });
}
$('searchInput').addEventListener('keydown', function (e) {
  if (e.key === 'Enter') {
    if (searchDebounceTimer) { clearTimeout(searchDebounceTimer); searchDebounceTimer = 0; }
    location.hash = '#/search/' + encodeURIComponent($('searchInput').value.trim());
  }
});
$('searchInput').addEventListener('input', function () {
  var val = $('searchInput').value.trim();
  if (searchDebounceTimer) { clearTimeout(searchDebounceTimer); searchDebounceTimer = 0; }
  if (!val) {
    if (location.hash.indexOf('#/search/') === 0) location.hash = '#/';
    return;
  }
  if (val.length < 2) return;
  searchDebounceTimer = setTimeout(function () {
    searchDebounceTimer = 0;
    var targetHash = '#/search/' + encodeURIComponent(val);
    if (location.hash !== targetHash) location.hash = targetHash;
  }, 280);
});

/* ---------------- routing ---------------- */
function decodeSafe(s) { try { return decodeURIComponent(s); } catch (e) { return s; } }
function route() {
  var h = location.hash || '';
  var m = h.match(/^#\/title\/([^\/]+)\/(.+)$/);
  if (m) { loadDetails(decodeSafe(m[1]), decodeSafe(m[2])); return; }
  m = h.match(/^#\/person\/(.+)$/);
  if (m) { loadPerson(decodeSafe(m[1])); return; }
  m = h.match(/^#\/search\/(.*)$/);
  if (m) { doSearch(decodeSafe(m[1])); return; }
  showView('home');
}
document.addEventListener('click', function (e) {
  var c = e.target && e.target.closest ? e.target.closest('[data-open]') : null;
  if (c) { location.hash = '#/title/' + c.getAttribute('data-open'); }
  var p = e.target && e.target.closest ? e.target.closest('[data-person]') : null;
  if (p) { location.hash = '#/person/' + encodeURIComponent(p.getAttribute('data-person')); }
  var ca = e.target && e.target.closest ? e.target.closest('.cast-wrap .row-arrow') : null;
  if (ca) {
    var rowEl = ca.parentNode ? ca.parentNode.querySelector('.cast-row') : null;
    if (rowEl) {
      var dir = ca.classList.contains('row-arrow-prev') ? -1 : 1;
      rowEl.scrollBy({ left: dir * Math.max(280, rowEl.clientWidth * 0.72), behavior: 'smooth' });
    }
  }
});
$('logoBtn').addEventListener('click', function () { location.hash = '#/'; showView('home'); });
$('navHome').addEventListener('click', function () { location.hash = '#/'; showView('home'); });
window.addEventListener('hashchange', route);

refreshPairButton();
route();
pollNow();
if (!homeData) loadHome();
/* Surface uncaught hub errors in the banner instead of dying silently. */
window.addEventListener('error', function (e) {
  showLiveError('Hub error: ' + (e && e.message ? e.message : 'unknown') + ' — the phone may have restarted the server.');
});
window.addEventListener('unhandledrejection', function (e) {
  var r = e && e.reason;
  showLiveError('Hub error: ' + (r && r.message ? r.message : String(r || 'unknown')) + '.');
});

/* ---------------- enhancements: toasts, offline, recent, focus, keys, ambient ---------------- */
(function () {
  /* Toast system */
  var toastHost = null;
  function ensureToastHost() {
    if (toastHost && document.body && document.body.contains(toastHost)) return toastHost;
    toastHost = document.createElement('div');
    toastHost.id = 'fluxToastHost';
    toastHost.setAttribute('aria-live', 'polite');
    toastHost.style.cssText = 'position:fixed;right:16px;bottom:16px;z-index:9999;display:flex;flex-direction:column;gap:8px;max-width:360px;';
    if (document.body) document.body.appendChild(toastHost);
    return toastHost;
  }
  function showToast(msg, opts) {
    opts = opts || {};
    var host = ensureToastHost();
    if (!host) return null;
    var t = document.createElement('div');
    t.className = 'flux-toast';
    t.style.cssText = 'background:rgba(20,20,24,.96);color:#fff;border:1px solid rgba(255,255,255,.12);border-radius:10px;padding:10px 12px;font-size:13px;box-shadow:0 8px 24px rgba(0,0,0,.4);display:flex;align-items:center;gap:10px;';
    var span = document.createElement('span');
    span.style.cssText = 'flex:1;';
    span.textContent = msg;
    t.appendChild(span);
    var dismissed = false;
    function dismiss() {
      if (dismissed) return;
      dismissed = true;
      if (t.parentNode) t.parentNode.removeChild(t);
    }
    if (opts.retry) {
      var rb = document.createElement('button');
      rb.type = 'button';
      rb.textContent = 'Retry';
      rb.style.cssText = 'background:#fff;color:#000;border:none;border-radius:6px;padding:4px 10px;font-size:12px;font-weight:600;cursor:pointer;';
      rb.addEventListener('click', function () { try { opts.retry(); } catch (e) {} dismiss(); });
      t.appendChild(rb);
    }
    var cb = document.createElement('button');
    cb.type = 'button';
    cb.textContent = '\u00D7';
    cb.setAttribute('aria-label', 'Dismiss');
    cb.style.cssText = 'background:transparent;color:#aaa;border:none;font-size:16px;cursor:pointer;padding:0 4px;';
    cb.addEventListener('click', dismiss);
    t.appendChild(cb);
    host.appendChild(t);
    if (opts.duration !== 0) {
      setTimeout(dismiss, opts.duration || 6000);
    }
    return { dismiss: dismiss };
  }

  /* Offline banner */
  var offlineBanner = null;
  function ensureOfflineBanner() {
    if (offlineBanner && document.body && document.body.contains(offlineBanner)) return offlineBanner;
    offlineBanner = document.createElement('div');
    offlineBanner.id = 'fluxOfflineBanner';
    offlineBanner.style.cssText = 'position:fixed;top:64px;left:50%;transform:translateX(-50%);background:rgba(180,40,40,.95);color:#fff;padding:8px 14px;border-radius:8px;font-size:13px;z-index:9998;display:none;max-width:90%;text-align:center;';
    offlineBanner.textContent = 'You appear to be offline \u2014 some features may not work.';
    if (document.body) document.body.appendChild(offlineBanner);
    return offlineBanner;
  }
  function setOffline(flag) {
    var b = ensureOfflineBanner();
    if (b) b.style.display = flag ? 'block' : 'none';
  }
  window.addEventListener('online', function () { setOffline(false); });
  window.addEventListener('offline', function () { setOffline(true); });
  if (typeof navigator !== 'undefined' && !navigator.onLine) setOffline(true);

  /* Recent history / Continue Watching */
  function recentKey() { return 'flux_recent'; }
  function getRecent() {
    try { return JSON.parse(localStorage.getItem(recentKey()) || '[]'); } catch (e) { return []; }
  }
  function saveRecent(list) {
    try { localStorage.setItem(recentKey(), JSON.stringify((list || []).slice(0, 20))); } catch (e) {}
  }
  function addToRecent(item) {
    if (!item || !item.id) return;
    var list = getRecent();
    var filtered = [];
    for (var i = 0; i < list.length; i++) { if (list[i].id !== item.id) filtered.push(list[i]); }
    filtered.unshift({
      id: item.id, type: item.type || 'movie', title: item.title || '',
      year: item.year || null, rating: item.rating || null,
      poster: item.poster || item.backdrop || '', backdrop: item.backdrop || item.poster || '',
      ts: Date.now()
    });
    saveRecent(filtered);
  }

  function renderContinueWatching() {
    var list = getRecent();
    var rows = $('rows');
    if (!rows) return;
    var existing = document.getElementById('continueRow');
    if (existing && existing.parentNode) existing.parentNode.removeChild(existing);
    if (!list.length) return;
    var section = document.createElement('section');
    section.id = 'continueRow';
    section.className = 'row';
    var h2 = document.createElement('h2');
    h2.className = 'section-title';
    h2.textContent = 'Continue Watching';
    section.appendChild(h2);
    var scroll = document.createElement('div');
    scroll.className = 'row-scroll';
    var html = '';
    for (var i = 0; i < Math.min(list.length, 12); i++) {
      html += cardHtml(list[i]);
    }
    scroll.innerHTML = html;
    section.appendChild(scroll);
    if (rows.firstChild) rows.insertBefore(section, rows.firstChild);
    else rows.appendChild(section);
    if (typeof enhanceRows === 'function') enhanceRows(section);
  }

  /* Wrap renderHome to render continue watching */
  if (typeof renderHome === 'function') {
    var _origRenderHome = renderHome;
    renderHome = function (data) {
      _origRenderHome(data);
      setTimeout(renderContinueWatching, 60);
    };
  }
  /* Wrap renderDetails to record recent + add compare button */
  if (typeof renderDetails === 'function') {
    var _origRenderDetails = renderDetails;
    renderDetails = function (d) {
      _origRenderDetails(d);
      addToRecent({ id: d.id, type: d.type, title: d.title, year: d.year, rating: d.rating, poster: d.poster, backdrop: d.backdrop });
      setTimeout(function () {
        try {
          var actions = document.querySelector('#detailsView .hero-actions');
          if (actions && !document.getElementById('compareBtn')) {
            var cb2 = document.createElement('button');
            cb2.id = 'compareBtn';
            cb2.className = 'btn-glass';
            cb2.textContent = 'Compare';
            cb2.addEventListener('click', function () {
              var recent = getRecent();
              if (recent.length < 2) { showToast('Open a couple of titles first to compare.'); return; }
              // pick the most recent other title
              var other = null;
              for (var i = 0; i < recent.length; i++) {
                if (recent[i].id !== d.id) { other = recent[i]; break; }
              }
              if (!other) { showToast('No other title to compare with.'); return; }
              if (typeof window.FluxCompare === 'function') window.FluxCompare(d, other);
            });
            actions.appendChild(cb2);
          }
        } catch (e) {}
      }, 80);
    };
  }

  /* Focus management */
  var lastFocused = null;
  function trapFocus(modal) {
    if (!modal) return;
    modal.addEventListener('keydown', function (e) {
      if (e.key !== 'Tab') return;
      var focusable = modal.querySelectorAll('button, input, [tabindex]:not([tabindex="-1"])');
      if (!focusable.length) return;
      var first = focusable[0], last = focusable[focusable.length - 1];
      if (e.shiftKey) {
        if (document.activeElement === first) { e.preventDefault(); last.focus(); }
      } else {
        if (document.activeElement === last) { e.preventDefault(); first.focus(); }
      }
    });
  }
  var pm = document.getElementById('pairModal');
  if (pm) trapFocus(pm);

  if (typeof openPair === 'function') {
    var _origOpenPair = openPair;
    openPair = function (after) {
      lastFocused = document.activeElement;
      _origOpenPair(after);
    };
  }
  if (typeof closePair === 'function') {
    var _origClosePair = closePair;
    closePair = function () {
      _origClosePair();
      if (lastFocused && lastFocused.focus) { try { lastFocused.focus(); } catch (e) {} }
    };
  }

  function focusPrimary(view) {
    setTimeout(function () {
      try {
        if (view === 'details') {
          var bb = $('backBtn'); if (bb) { bb.focus(); return; }
        } else if (view === 'search') {
          var first = document.querySelector('#searchGrid .card'); if (first) { first.focus(); return; }
        } else if (view === 'person') {
          var pb = $('personBack'); if (pb) { pb.focus(); return; }
        }
      } catch (e) {}
    }, 60);
  }
  if (typeof showView === 'function') {
    var _origShowView = showView;
    showView = function (which) {
      _origShowView(which);
      focusPrimary(which);
    };
  }

  /* Ambient player hook */
  function attachAmbient(videoEl) {
    if (!videoEl) return;
    try {
      if (window.FluxAmbient && typeof window.FluxAmbient.attach === 'function') {
        window.FluxAmbient.attach(videoEl);
      }
    } catch (e) {}
  }
  try {
    var obs = new MutationObserver(function (mutations) {
      for (var mi = 0; mi < mutations.length; mi++) {
        var m = mutations[mi];
        if (m.removedNodes) {
          for (var ri2 = 0; ri2 < m.removedNodes.length; ri2++) {
            var rn = m.removedNodes[ri2];
            if (!rn || rn.nodeType !== 1) continue;
            if (rn.tagName === 'VIDEO') detachAmbient(rn);
          }
        }
        if (!m.addedNodes) continue;
        for (var ni = 0; ni < m.addedNodes.length; ni++) {
          var n = m.addedNodes[ni];
          if (!n || n.nodeType !== 1) continue;
          if (n.tagName === 'VIDEO') attachAmbient(n);
          if (n.querySelectorAll) {
            var vids = n.querySelectorAll('video');
            for (var vi = 0; vi < vids.length; vi++) attachAmbient(vids[vi]);
          }
        }
      }
    });
    obs.observe(document.body || document.documentElement, { childList: true, subtree: true });
  } catch (e) {}
  var existingVids = document.querySelectorAll('video');
  for (var ei = 0; ei < existingVids.length; ei++) attachAmbient(existingVids[ei]);
  window.FluxAttachAmbient = attachAmbient;

  /* Keyboard shortcuts */
  document.addEventListener('keydown', function (e) {
    var target = e.target || null;
    var tag = target && target.tagName ? String(target.tagName).toLowerCase() : '';
    var typing = (tag === 'input' || tag === 'textarea' || (target && target.isContentEditable));
    if (e.key === 'Escape') {
      var pm2 = $('pairModal');
      if (pm2 && !pm2.hidden) { closePair(); e.preventDefault(); return; }
      var inp = $('searchInput');
      if (inp && document.activeElement === inp && inp.value) { inp.value = ''; e.preventDefault(); return; }
      if (location.hash && location.hash !== '#/') { location.hash = '#/'; e.preventDefault(); return; }
      return;
    }
    if (typing) return;
    if (e.key === '/') {
      var si = $('searchInput');
      if (si) { si.focus(); e.preventDefault(); }
      return;
    }
    if (e.key === ' ' || e.code === 'Space') {
      var vid = document.querySelector('video');
      if (vid) {
        if (vid.paused) { var pp = vid.play(); if (pp && pp.catch) pp.catch(function(){}); }
        else vid.pause();
        e.preventDefault();
        return;
      }
      var focused = document.activeElement;
      if (focused && focused.classList && focused.classList.contains('card')) {
        focused.click();
        e.preventDefault();
      }
      return;
    }
    if (e.key === 'f' || e.key === 'F') {
      var el = document.documentElement;
      if (el.requestFullscreen) { try { el.requestFullscreen(); } catch (ex) {} }
      else if (el.webkitRequestFullscreen) { try { el.webkitRequestFullscreen(); } catch (ex) {} }
      e.preventDefault();
      return;
    }
    if (e.key === 'm' || e.key === 'M') {
      var videos = document.querySelectorAll('video');
      for (var mi2 = 0; mi2 < videos.length; mi2++) videos[mi2].muted = !videos[mi2].muted;
      e.preventDefault();
      return;
    }
    if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
      var cur = document.activeElement;
      if (cur && cur.classList && cur.classList.contains('card')) {
        var cards = Array.prototype.slice.call(document.querySelectorAll('.card'));
        var idx = cards.indexOf(cur);
        var next = e.key === 'ArrowRight' ? idx + 1 : idx - 1;
        if (next >= 0 && next < cards.length) {
          cards[next].focus();
          e.preventDefault();
        }
      }
    }
  });

  /* Comparison modal */
  window.FluxCompare = function (a, b) {
    a = a || {}; b = b || {};
    var modal = document.createElement('div');
    modal.style.cssText = 'position:fixed;inset:0;background:rgba(0,0,0,.7);z-index:10000;display:flex;align-items:center;justify-content:center;padding:16px;';
    var card = document.createElement('div');
    card.style.cssText = 'background:#1a1a1f;color:#fff;border-radius:12px;max-width:720px;width:100%;max-height:80vh;overflow:auto;padding:20px;';
    function col(item) {
      return '<div style="flex:1;min-width:0">' +
        (item.backdrop || item.poster ? '<img src="' + esc(item.backdrop || item.poster) + '" style="width:100%;border-radius:8px;margin-bottom:8px" alt="">' : '') +
        '<h3 style="margin:0 0 6px">' + esc(item.title) + '</h3>' +
        '<div style="font-size:12px;opacity:.7;margin-bottom:8px">' + esc((item.year || '') + (item.rating ? ' \u00B7 \u2605 ' + item.rating : '')) + '</div>' +
        '<div style="font-size:13px;line-height:1.4">' + esc(item.overview || '') + '</div>' +
        '</div>';
    }
    card.innerHTML = '<div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px"><h2 style="margin:0">Compare</h2><button id="cmpClose" style="background:transparent;color:#fff;border:none;font-size:20px;cursor:pointer">\u00D7</button></div>' +
      '<div style="display:flex;gap:16px">' + col(a) + col(b) + '</div>';
    modal.appendChild(card);
    document.body.appendChild(modal);
    var closeBtn = modal.querySelector('#cmpClose');
    if (closeBtn) closeBtn.addEventListener('click', function () { if (modal.parentNode) modal.parentNode.removeChild(modal); });
    modal.addEventListener('click', function (e) { if (e.target === modal && modal.parentNode) modal.parentNode.removeChild(modal); });
  };

  /* Wrap showLiveError to also toast with retry */
  if (typeof showLiveError === 'function') {
    var _origShowLiveError = showLiveError;
    showLiveError = function (msg) {
      _origShowLiveError(msg);
      var retry = (typeof window.FluxRetry === 'function') ? window.FluxRetry : null;
      showToast(msg, { retry: retry, duration: 8000 });
      try { if (typeof navigator !== 'undefined' && !navigator.onLine) setOffline(true); } catch (e) {}
    };
  }

  /* Wire liveError retry button */
  var retryBtn = document.getElementById('liveErrorRetry');
  if (!retryBtn) {
    var box = document.getElementById('liveError');
    if (box) {
      retryBtn = document.createElement('button');
      retryBtn.id = 'liveErrorRetry';
      retryBtn.className = 'live-error-retry';
      retryBtn.textContent = 'Retry';
      retryBtn.style.cssText = 'margin-left:8px;background:#fff;color:#000;border:none;border-radius:6px;padding:2px 8px;font-size:12px;cursor:pointer;';
      box.appendChild(retryBtn);
    }
  }
  if (retryBtn) {
    retryBtn.addEventListener('click', function () {
      if (typeof window.FluxRetry === 'function') window.FluxRetry();
    });
  }

  /* Wrap load functions to set FluxRetry context */
  if (typeof loadHome === 'function') {
    var _origLoadHome = loadHome;
    loadHome = function () {
      window.FluxRetry = loadHome;
      _origLoadHome();
    };
  }
  if (typeof loadDetails === 'function') {
    var _origLoadDetails = loadDetails;
    loadDetails = function (type, id) {
      window.FluxRetry = function () { loadDetails(type, id); };
      _origLoadDetails(type, id);
    };
  }
  if (typeof loadPerson === 'function') {
    var _origLoadPerson = loadPerson;
    loadPerson = function (name) {
      window.FluxRetry = function () { loadPerson(name); };
      _origLoadPerson(name);
    };
  }
  if (typeof doSearch === 'function') {
    var _origDoSearch = doSearch;
    doSearch = function (q) {
      window.FluxRetry = function () { doSearch(q); };
      _origDoSearch(q);
    };
  }

  /* Wrap route to render continue watching on home */
  if (typeof route === 'function') {
    var _origRoute = route;
    route = function () {
      _origRoute();
      if (!location.hash || location.hash === '#/' || location.hash === '#') {
        setTimeout(renderContinueWatching, 120);
      }
    };
  }

  /* Expose helpers */
  window.FluxToast = showToast;
  window.FluxRecent = { get: getRecent, add: addToRecent };
  window.FluxOffline = { set: setOffline };

  /* Initial render */
  setTimeout(renderContinueWatching, 900);
  setTimeout(ensureToastHost, 0);
})();
