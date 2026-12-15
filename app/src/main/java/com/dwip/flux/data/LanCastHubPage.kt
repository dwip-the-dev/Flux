package com.dwip.flux.data

/**
 * The browse hub page served by [FluxLanServer] at `/` (and `/index.html`):
 * a self-contained dark, streaming-service-style SPA (hero, catalogue
 * rows, search, title details with request/episode actions, a
 * "Streaming now" card and a pairing prompt) with no external assets -
 * everything, artwork included, comes from the phone itself.
 *
 * Values are injected by placeholder replacement (`__TOKEN__` only),
 * never Kotlin string interpolation - the markup/script below
 * deliberately contains no dollar characters and no template literals,
 * which keeps the raw template safe. All remote artwork URLs arrive
 * from the server already rewritten to the local `/img` proxy.
 */
internal object LanCastHubPage {

    fun html(token: String): String =
        PAGE.replace("__TOKEN__", escapeJsString(token))

    /**
     * Escapes a value for a double-quoted JS string literal inside an
     * inline script block: backslash/quote for the string itself,
     * `<`/`>` and the U+2028/U+2029 line separators so the value can
     * never close the script element, and every C0 control character
     * (including newline/carriage return, which would otherwise
     * terminate the string literal) as a unicode escape.
     */
    private fun escapeJsString(text: String): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '<' -> append("\\u003c")
                '>' -> append("\\u003e")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> if (c.code < 0x20) {
                    append("\\u")
                    append(c.code.toString(16).padStart(4, '0'))
                } else {
                    append(c)
                }
            }
        }
    }

    private const val PAGE = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Flux</title>
<style>
  *{box-sizing:border-box}
  html,body{margin:0;padding:0;background:#0a0a0e;color:#f5f5f7;font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif}
  button{font-family:inherit;cursor:pointer}
  button:focus-visible,input:focus-visible,.card:focus-visible{outline:3px solid #ffffff;outline-offset:2px}
  .topbar{position:sticky;top:0;z-index:50;display:flex;align-items:center;gap:16px;padding:12px 4%;background:rgba(10,10,14,.92);backdrop-filter:blur(12px);border-bottom:1px solid rgba(255,255,255,.08)}
  .logo{background:none;border:0;color:#fff;font-size:26px;font-weight:800;font-style:italic;letter-spacing:.5px;padding:4px 2px}
  .logo span{color:#e50914}
  .search-form{flex:1;display:flex;justify-content:center;min-width:0}
  .search-form input{width:min(480px,100%);padding:9px 16px;border-radius:999px;border:1px solid rgba(255,255,255,.25);background:rgba(255,255,255,.08);color:#fff;font-size:15px}
  .search-form input::placeholder{color:#9a9aa3}
  .pair-btn{flex:none;padding:8px 16px;border-radius:999px;border:0;background:#e50914;color:#fff;font-size:14px;font-weight:600}
  .hero{position:relative;min-height:54vh;display:flex;align-items:flex-end;overflow:hidden;background:linear-gradient(135deg,#15151d,#1d1d2b 55%,#101018)}
  .hero-img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}
  .hero-shade{position:absolute;inset:0;background:linear-gradient(to top,rgba(10,10,14,.97) 4%,rgba(10,10,14,.45) 45%,rgba(10,10,14,.15) 75%),linear-gradient(to right,rgba(10,10,14,.75),transparent 60%)}
  .hero-content{position:relative;padding:48px 4% 40px;max-width:680px}
  .hero-title{margin:0 0 8px;font-size:clamp(28px,5vw,52px);line-height:1.08;font-weight:800;text-shadow:0 2px 14px rgba(0,0,0,.6)}
  .hero-meta{color:#cfcfd6;font-size:14px;margin-bottom:10px}
  .hero-overview{color:#e8e8ec;font-size:15px;line-height:1.5;margin:0 0 20px;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
  .details-btn{padding:11px 26px;border-radius:8px;border:0;background:rgba(255,255,255,.92);color:#0a0a0e;font-size:15px;font-weight:700}
  .details-btn:hover{background:#ffffff}
  .now-section{padding:22px 4% 0}
  .section-heading{margin:0 0 12px;font-size:19px;font-weight:700}
  .now-card{position:relative;overflow:hidden;border-radius:16px;background:linear-gradient(120deg,#1b1b2e,#33241f 60%,#15151d);min-height:150px;display:flex;align-items:flex-end}
  .now-img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}
  .now-shade{position:absolute;inset:0;background:linear-gradient(to top,rgba(8,8,12,.94) 8%,rgba(8,8,12,.35) 60%,rgba(8,8,12,.1))}
  .now-content{position:relative;padding:22px 26px;width:100%;max-width:720px}
  .now-title{font-size:clamp(19px,3vw,27px);font-weight:800;margin-bottom:12px;text-shadow:0 2px 10px rgba(0,0,0,.7)}
  .now-bar{height:6px;border-radius:99px;background:rgba(255,255,255,.25);overflow:hidden;margin-bottom:8px}
  .now-fill{height:100%;width:0;background:#e50914;border-radius:99px;transition:width .6s ease}
  .now-meta{color:#cfcfd6;font-size:13px;margin-bottom:14px}
  .watch-btn{padding:10px 24px;border-radius:8px;border:0;background:#e50914;color:#fff;font-size:15px;font-weight:700}
  .watch-btn:hover{background:#f6121d}
  .status{padding:18px 4% 0;color:#9a9aa3;font-size:14px;min-height:8px}
  .row-section{padding:20px 0 4px 4%}
  .row-title{margin:0 0 10px;font-size:18px;font-weight:700}
  .row-scroller{display:flex;gap:14px;overflow-x:auto;padding:4px 4% 12px 2px;scroll-snap-type:x proximity}
  .row-scroller::-webkit-scrollbar{height:6px}
  .row-scroller::-webkit-scrollbar-thumb{background:rgba(255,255,255,.22);border-radius:99px}
  .row-empty{color:#9a9aa3;font-size:14px;padding:10px 0}
  .card{flex:0 0 158px;width:158px;scroll-snap-align:start;border-radius:10px}
  .card:hover .poster-img{transform:scale(1.04)}
  .poster{position:relative;aspect-ratio:2/3;border-radius:10px;overflow:hidden;background:linear-gradient(160deg,#2b2b3d,#17171f 70%)}
  .poster-img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover;transition:transform .25s ease}
  .poster-fallback{position:absolute;inset:0;display:flex;align-items:center;justify-content:center;font-size:52px;font-weight:800;color:rgba(255,255,255,.35)}
  .card-title{margin-top:8px;font-size:14px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .card-sub{color:#9a9aa3;font-size:12px;margin-top:2px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .search-view,.detail-view{padding:24px 4% 48px}
  .search-heading{margin:0 0 18px;font-size:22px}
  .search-status{color:#9a9aa3;font-size:14px;margin-bottom:14px}
  .grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(150px,1fr));gap:20px 14px}
  .grid .card{width:auto}
  .detail-hero{position:relative;height:44vh;min-height:280px;overflow:hidden;background:linear-gradient(135deg,#15151d,#1d1d2b 55%,#101018)}
  .detail-backdrop{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}
  .detail-hero-shade{position:absolute;inset:0;background:linear-gradient(to top,#0a0a0e 2%,rgba(10,10,14,.35) 55%,rgba(10,10,14,.25))}
  .back-btn{position:absolute;top:16px;left:4%;z-index:2;padding:8px 16px;border-radius:999px;border:1px solid rgba(255,255,255,.35);background:rgba(10,10,14,.55);color:#fff;font-size:14px;font-weight:600}
  .detail-body{max-width:1020px;margin:-70px auto 0;position:relative;padding:0 12px}
  .detail-top{display:flex;gap:26px;align-items:flex-end}
  .detail-poster{position:relative;flex:0 0 180px;width:180px;aspect-ratio:2/3;border-radius:12px;overflow:hidden;background:linear-gradient(160deg,#2b2b3d,#17171f 70%);box-shadow:0 14px 44px rgba(0,0,0,.6)}
  .detail-poster .poster-fallback{font-size:64px}
  .detail-title{margin:0 0 10px;font-size:clamp(24px,4vw,40px);line-height:1.12;font-weight:800}
  .detail-meta{color:#cfcfd6;font-size:14px;margin-bottom:12px}
  .age-badge{display:inline-block;border:1px solid rgba(255,255,255,.5);border-radius:5px;padding:1px 7px;margin-left:8px;font-size:12px;font-weight:700;color:#fff}
  .detail-overview{color:#e8e8ec;font-size:15px;line-height:1.6;margin:0;max-width:640px}
  .primary-request{margin-top:26px;padding:13px 34px;border-radius:10px;border:0;background:#e50914;color:#fff;font-size:16px;font-weight:800}
  .primary-request:hover:not(:disabled){background:#f6121d}
  .request-btn:disabled{cursor:default}
  .primary-request.done,.request-btn.done{background:#2c6e49}
  .detail-status{color:#ffb3b3;font-size:13px;margin-top:10px;min-height:16px}
  .detail-h{margin:34px 0 12px;font-size:18px}
  .cast-chips{display:flex;flex-wrap:wrap;gap:10px}
  .cast-chip{display:flex;align-items:center;gap:10px;background:rgba(255,255,255,.07);border:1px solid rgba(255,255,255,.09);border-radius:999px;padding:5px 16px 5px 6px}
  .cast-photo{flex:none;width:36px;height:36px;border-radius:50%;overflow:hidden;background:linear-gradient(160deg,#3a3a52,#1d1d2b);display:flex;align-items:center;justify-content:center}
  .cast-img{width:100%;height:100%;object-fit:cover}
  .cast-name{font-size:14px;font-weight:600}
  .cast-role{color:#9a9aa3;font-size:12px}
  .detail-credit{color:#cfcfd6;font-size:14px;margin-top:10px}
  .credit-label{color:#8e8e99;font-weight:600}
  .season-title{margin:28px 0 10px;font-size:16px;color:#e8e8ec}
  .episodes{display:flex;flex-direction:column}
  .episode-row{display:flex;gap:16px;align-items:center;padding:12px 0;border-top:1px solid rgba(255,255,255,.08)}
  .ep-thumb{position:relative;flex:0 0 150px;width:150px;aspect-ratio:16/9;border-radius:8px;overflow:hidden;background:linear-gradient(150deg,#2b2b3d,#17171f 70%)}
  .ep-thumb .poster-img{position:absolute;inset:0}
  .ep-info{flex:1;min-width:0}
  .ep-title{font-size:15px;font-weight:600;margin-bottom:3px}
  .ep-overview{color:#9a9aa3;font-size:13px;line-height:1.45;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
  .ep-released{color:#8e8e99;font-size:12px;margin-top:3px}
  .episode-row .request-btn{flex:none;padding:8px 18px;border-radius:8px;border:1px solid rgba(255,255,255,.3);background:rgba(255,255,255,.1);color:#fff;font-size:14px;font-weight:700}
  .episode-row .request-btn.done{background:#2c6e49;border-color:transparent}
  .loading-msg{color:#9a9aa3;font-size:15px;padding:60px 4%}
  .pair-modal{position:fixed;inset:0;z-index:100;display:none;align-items:center;justify-content:center;background:rgba(4,4,8,.72);padding:20px}
  .pair-card{width:min(420px,100%);background:#17171f;border:1px solid rgba(255,255,255,.12);border-radius:18px;padding:28px;box-shadow:0 24px 70px rgba(0,0,0,.65)}
  .pair-card h2{margin:0 0 8px;font-size:21px}
  .pair-msg{color:#b9b9c2;font-size:14px;line-height:1.55;margin:0 0 16px}
  .pair-form{display:flex;flex-direction:column;gap:12px}
  .pair-form input{padding:12px 14px;border-radius:10px;border:1px solid rgba(255,255,255,.25);background:rgba(255,255,255,.06);color:#fff;font-size:15px}
  .pair-actions{display:flex;gap:10px;justify-content:flex-end}
  .pair-connect{padding:10px 22px;border-radius:9px;border:0;background:#e50914;color:#fff;font-size:15px;font-weight:700}
  .pair-cancel{padding:10px 18px;border-radius:9px;border:1px solid rgba(255,255,255,.3);background:transparent;color:#e8e8ec;font-size:15px;font-weight:600}
  @media (max-width:640px){
    .topbar{flex-wrap:wrap;gap:10px;padding:10px 4%}
    .search-form{order:3;flex-basis:100%}
    .hero{min-height:40vh}
    .hero-content{padding:32px 5% 28px}
    .card{flex-basis:116px;width:116px}
    .grid{grid-template-columns:repeat(auto-fill,minmax(112px,1fr))}
    .detail-top{flex-direction:column;align-items:flex-start;gap:16px}
    .detail-poster{flex-basis:128px;width:128px}
    .detail-body{margin-top:-46px}
    .episode-row{flex-wrap:wrap}
    .ep-thumb{flex-basis:118px;width:118px}
    .now-content{padding:18px}
  }
</style>
</head>
<body>
<header class="topbar">
  <button id="homeBtn" type="button" class="logo">Flux<span>.</span></button>
  <form id="searchForm" class="search-form">
    <input id="searchInput" type="search" placeholder="Search movies and shows" autocomplete="off">
  </form>
  <button id="pairBtn" type="button" class="pair-btn" style="display:none">Pair</button>
</header>
<div id="homeView">
  <section id="nowSection" class="now-section" style="display:none">
    <h2 class="section-heading">Streaming now</h2>
    <div class="now-card">
      <img id="nowImg" class="now-img" alt="" style="display:none">
      <div class="now-shade"></div>
      <div class="now-content">
        <div id="nowTitle" class="now-title"></div>
        <div class="now-bar"><div id="nowFill" class="now-fill"></div></div>
        <div id="nowMeta" class="now-meta"></div>
        <button id="watchBtn" type="button" class="watch-btn">Watch now</button>
      </div>
    </div>
  </section>
  <section id="hero" class="hero" style="display:none">
    <img id="heroImg" class="hero-img" alt="">
    <div class="hero-shade"></div>
    <div class="hero-content">
      <h1 id="heroTitle" class="hero-title"></h1>
      <div id="heroMeta" class="hero-meta"></div>
      <p id="heroOverview" class="hero-overview"></p>
      <button id="heroDetailsBtn" type="button" class="details-btn">Details</button>
    </div>
  </section>
  <div id="homeStatus" class="status">Loading catalogue from the phone...</div>
  <div id="rows"></div>
</div>
<div id="searchView" class="search-view" style="display:none">
  <h1 id="searchHeading" class="search-heading">Search</h1>
  <div id="searchStatus" class="search-status"></div>
  <div id="searchGrid" class="grid"></div>
</div>
<div id="detailView" class="detail-view" style="display:none;padding:0"></div>
<div id="pairModal" class="pair-modal">
  <div class="pair-card">
    <h2>Pair this device</h2>
    <p id="pairMsg" class="pair-msg">Enter the token from the Flux share link on the phone to watch and send requests from here.</p>
    <form id="pairForm" class="pair-form">
      <input id="pairInput" type="text" placeholder="Paste pairing token" autocomplete="off">
      <div class="pair-actions">
        <button id="pairCancel" type="button" class="pair-cancel">Cancel</button>
        <button id="pairConnect" type="submit" class="pair-connect">Connect</button>
      </div>
    </form>
  </div>
</div>
<script>
(function(){
  var embeddedToken = "__TOKEN__";
  function lsGet(key){ try { return localStorage.getItem(key); } catch (e) { return null; } }
  function lsSet(key, value){ try { localStorage.setItem(key, value); } catch (e) {} }
  function lsRemove(key){ try { localStorage.removeItem(key); } catch (e) {} }

  var token = lsGet('flux_token') || '';
  if (embeddedToken) {
    token = embeddedToken;
    lsSet('flux_token', token);
    try { history.replaceState(null, '', location.pathname + location.hash); } catch (e) {}
  }

  var requested = {};
  try {
    var parsedRequested = JSON.parse(lsGet('flux_requested') || '{}');
    if (parsedRequested && typeof parsedRequested === 'object') requested = parsedRequested;
  } catch (e) { requested = {}; }
  function saveRequested(){ lsSet('flux_requested', JSON.stringify(requested)); }

  var homeLoaded = false;
  var heroItem = null;
  var currentDetail = null;
  var currentDetailStatus = null;
  var pendingAfterPair = null;
  var detailSeq = 0;
  var searchSeq = 0;

  function el(id){ return document.getElementById(id); }
  function mk(tag, cls, text){
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (typeof text !== 'undefined' && text !== null) n.textContent = text;
    return n;
  }
  function clearNode(node){ while (node.firstChild) node.removeChild(node.firstChild); }
  function initial(title){
    var t = (title || '?').trim();
    return t ? t.charAt(0).toUpperCase() : '?';
  }
  function decodeSafe(s){ try { return decodeURIComponent(s); } catch (e) { return s; } }
  function pad2(n){ return (n < 10 ? '0' : '') + n; }
  function fmtClock(ms){
    var totalSec = Math.max(0, Math.round(ms / 1000));
    var h = Math.floor(totalSec / 3600);
    var m = Math.floor((totalSec % 3600) / 60);
    var s = totalSec % 60;
    return h > 0 ? (h + ':' + pad2(m) + ':' + pad2(s)) : (m + ':' + pad2(s));
  }
  function addImg(parent, src, cls){
    if (!src) return null;
    var img = document.createElement('img');
    if (cls) img.className = cls;
    img.alt = '';
    img.loading = 'lazy';
    img.src = src;
    img.onerror = function(){ img.style.display = 'none'; };
    parent.appendChild(img);
    return img;
  }
  function openTitle(id, type){
    if (!id) return;
    location.hash = '#/title/' + encodeURIComponent(type || 'movie') + '/' + encodeURIComponent(id);
  }
  function fetchJson(url){
    return fetch(url).then(function(r){
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    });
  }

  // ---------------------------------------------------------- pairing
  function updatePairButton(){
    el('pairBtn').style.display = token ? 'none' : 'inline-block';
  }
  function showPair(message){
    el('pairMsg').textContent = message || 'Enter the token from the Flux share link on the phone to watch and send requests from here.';
    el('pairModal').style.display = 'flex';
    var input = el('pairInput');
    input.value = '';
    input.focus();
  }
  function hidePair(){
    el('pairModal').style.display = 'none';
    pendingAfterPair = null;
  }
  function watchNow(){
    if (token) {
      location.href = '/watch?t=' + encodeURIComponent(token);
    } else {
      pendingAfterPair = { kind: 'watch' };
      showPair('Pair this device with the token from the Flux share link on the phone to watch here.');
    }
  }
  function completePairing(){
    var value = el('pairInput').value.trim();
    if (!value) {
      el('pairMsg').textContent = 'Enter the pairing token from the Flux share link on the phone.';
      return;
    }
    token = value;
    lsSet('flux_token', token);
    var pending = pendingAfterPair;
    pendingAfterPair = null;
    el('pairModal').style.display = 'none';
    updatePairButton();
    if (pending && pending.kind === 'watch') {
      location.href = '/watch?t=' + encodeURIComponent(token);
    } else if (pending && pending.kind === 'request') {
      submitRequest(pending.payload, pending.key, pending.btn, pending.defaultText);
    }
  }

  // ---------------------------------------------------------- requests
  function setDetailStatus(message){
    if (currentDetailStatus) currentDetailStatus.textContent = message || '';
  }
  function submitRequest(payload, key, btn, defaultText){
    if (!token) {
      pendingAfterPair = { kind: 'request', payload: payload, key: key, btn: btn, defaultText: defaultText };
      showPair('Pair this device with the token from the Flux share link on the phone to send this request.');
      return;
    }
    btn.disabled = true;
    btn.textContent = 'Requesting...';
    fetch('/api/request?t=' + encodeURIComponent(token), {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    }).then(function(r){
      if (r.status === 403) {
        token = '';
        lsRemove('flux_token');
        updatePairButton();
        btn.disabled = false;
        btn.textContent = defaultText;
        pendingAfterPair = { kind: 'request', payload: payload, key: key, btn: btn, defaultText: defaultText };
        showPair('That pairing token was rejected. Enter the current token from the Flux share link on the phone.');
        return null;
      }
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    }).then(function(data){
      if (data === null) return;
      requested[key] = true;
      saveRequested();
      btn.textContent = 'Requested ✓';
      btn.disabled = true;
      btn.classList.add('done');
    }).catch(function(){
      btn.disabled = false;
      btn.textContent = defaultText;
      setDetailStatus('Request failed. Make sure the phone is reachable, then try again.');
    });
  }
  function makeRequestButton(detail, episodeLabel, defaultText){
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'request-btn';
    var key = detail.id + '|' + (episodeLabel || 'show');
    if (requested[key]) {
      btn.textContent = 'Requested ✓';
      btn.disabled = true;
      btn.classList.add('done');
    } else {
      btn.textContent = defaultText;
    }
    btn.addEventListener('click', function(){
      var payload = {
        id: detail.id,
        type: detail.type || 'movie',
        title: detail.title || '',
        year: detail.year || ''
      };
      if (episodeLabel) payload.episodeLabel = episodeLabel;
      submitRequest(payload, key, btn, defaultText);
    });
    return btn;
  }

  // ---------------------------------------------------------- cards
  function makeCard(item){
    var card = mk('div', 'card');
    card.tabIndex = 0;
    card.setAttribute('role', 'button');
    var posterBox = mk('div', 'poster');
    posterBox.appendChild(mk('div', 'poster-fallback', initial(item.title)));
    if (item.poster) addImg(posterBox, item.poster, 'poster-img');
    card.appendChild(posterBox);
    card.appendChild(mk('div', 'card-title', item.title || 'Untitled'));
    var parts = [];
    if (item.year) parts.push(String(item.year));
    if (item.rating) parts.push('★ ' + String(item.rating));
    if (item.type) parts.push(item.type === 'series' ? 'Series' : 'Movie');
    card.appendChild(mk('div', 'card-sub', parts.join(' · ')));
    function open(){ openTitle(item.id, item.type); }
    card.addEventListener('click', open);
    card.addEventListener('keydown', function(e){
      if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); open(); }
    });
    return card;
  }

  // ---------------------------------------------------------- home
  function renderHero(item){
    var hero = el('hero');
    if (!item) {
      heroItem = null;
      hero.style.display = 'none';
      return;
    }
    heroItem = item;
    hero.style.display = 'flex';
    var img = el('heroImg');
    var src = item.backdrop || item.poster || '';
    if (src) {
      img.style.display = 'block';
      if (img.getAttribute('data-src') !== src) {
        img.setAttribute('data-src', src);
        img.src = src;
      }
    } else {
      img.style.display = 'none';
    }
    el('heroTitle').textContent = item.title || '';
    var parts = [];
    if (item.year) parts.push(String(item.year));
    if (item.rating) parts.push('★ ' + String(item.rating));
    if (item.type) parts.push(item.type === 'series' ? 'Series' : 'Movie');
    el('heroMeta').textContent = parts.join(' · ');
    var overview = item.overview || '';
    el('heroOverview').textContent = overview.length > 260 ? overview.substring(0, 260) + '...' : overview;
  }
  function renderHome(data){
    var rowsEl = el('rows');
    clearNode(rowsEl);
    var rows = (data && data.rows) || [];
    var firstItem = null;
    for (var r = 0; r < rows.length; r++) {
      var row = rows[r];
      var items = row.items || [];
      if (!firstItem && items.length) firstItem = items[0];
      var sec = mk('section', 'row-section');
      sec.appendChild(mk('h2', 'row-title', row.title || ''));
      var scroller = mk('div', 'row-scroller');
      if (!items.length) scroller.appendChild(mk('div', 'row-empty', 'Nothing here right now'));
      for (var i = 0; i < items.length; i++) scroller.appendChild(makeCard(items[i]));
      sec.appendChild(scroller);
      rowsEl.appendChild(sec);
    }
    renderHero(firstItem);
    el('homeStatus').textContent = rows.length
      ? ''
      : 'Catalogue unavailable right now. Check that the phone is online and reload this page.';
  }
  function loadHome(){
    fetchJson('/api/home').then(function(data){
      renderHome(data);
    }).catch(function(){
      renderHome({ rows: [] });
    });
  }
  function renderNow(data){
    var sec = el('nowSection');
    if (!data || !data.playing) {
      sec.style.display = 'none';
      return;
    }
    sec.style.display = 'block';
    el('nowTitle').textContent = data.title || 'Now playing';
    var pos = Number(data.positionMs || 0);
    var dur = Number(data.durationMs || 0);
    var prog = typeof data.progress === 'number' ? data.progress : (dur > 0 ? pos / dur : 0);
    if (!(prog >= 0)) prog = 0;
    if (prog > 1) prog = 1;
    el('nowFill').style.width = (prog * 100) + '%';
    var remain = dur - pos;
    if (remain < 0) remain = 0;
    el('nowMeta').textContent = dur > 0
      ? (fmtClock(remain) + ' remaining · ' + Math.round(prog * 100) + '% watched')
      : '';
    var img = el('nowImg');
    if (data.backdrop) {
      img.style.display = 'block';
      if (img.getAttribute('data-src') !== data.backdrop) {
        img.setAttribute('data-src', data.backdrop);
        img.src = data.backdrop;
      }
    } else if (data.poster) {
      img.style.display = 'block';
      if (img.getAttribute('data-src') !== data.poster) {
        img.setAttribute('data-src', data.poster);
        img.src = data.poster;
      }
    } else {
      img.style.display = 'none';
    }
  }
  function pollNow(){
    fetchJson('/api/now').then(function(data){
      renderNow(data);
    }).catch(function(){
      el('nowSection').style.display = 'none';
    });
  }

  // ---------------------------------------------------------- search
  function showSearchView(){
    el('homeView').style.display = 'none';
    el('detailView').style.display = 'none';
    el('searchView').style.display = 'block';
  }
  function loadSearch(q){
    showSearchView();
    var seq = ++searchSeq;
    el('searchHeading').textContent = q ? ('Results for ' + q) : 'Search';
    var grid = el('searchGrid');
    clearNode(grid);
    if (!q) {
      el('searchStatus').textContent = 'Type a title in the search box above.';
      return;
    }
    el('searchStatus').textContent = 'Searching...';
    fetchJson('/api/search?q=' + encodeURIComponent(q)).then(function(data){
      if (seq !== searchSeq) return;
      var items = (data && data.items) || [];
      clearNode(grid);
      for (var i = 0; i < items.length; i++) grid.appendChild(makeCard(items[i]));
      el('searchStatus').textContent = items.length ? '' : ('No results for ' + q + '. Try another title.');
    }).catch(function(){
      if (seq !== searchSeq) return;
      el('searchStatus').textContent = 'Search failed. Check that the phone is reachable, then try again.';
    });
  }

  // ---------------------------------------------------------- details
  function creditLine(label, values){
    var line = mk('div', 'detail-credit');
    line.appendChild(mk('span', 'credit-label', label + ': '));
    line.appendChild(document.createTextNode(values.join(', ')));
    return line;
  }
  function renderDetail(d){
    currentDetail = d;
    var view = el('detailView');
    clearNode(view);

    var hero = mk('div', 'detail-hero');
    if (d.backdrop) addImg(hero, d.backdrop, 'detail-backdrop');
    hero.appendChild(mk('div', 'detail-hero-shade'));
    var backBtn = mk('button', 'back-btn', '‹ Back');
    backBtn.type = 'button';
    backBtn.addEventListener('click', function(){ location.hash = '#/'; });
    hero.appendChild(backBtn);
    view.appendChild(hero);

    var body = mk('div', 'detail-body');

    var top = mk('div', 'detail-top');
    var posterWrap = mk('div', 'detail-poster');
    posterWrap.appendChild(mk('div', 'poster-fallback', initial(d.title)));
    if (d.poster) addImg(posterWrap, d.poster, 'poster-img');
    top.appendChild(posterWrap);

    var info = mk('div', 'detail-info');
    info.appendChild(mk('h1', 'detail-title', d.title || d.id || 'Untitled'));
    var metaParts = [];
    if (d.year) metaParts.push(String(d.year));
    if (d.runtime) metaParts.push(String(d.runtime));
    if (d.rating) metaParts.push('★ ' + String(d.rating));
    if (d.genres && d.genres.length) metaParts.push(d.genres.join(', '));
    var metaEl = mk('div', 'detail-meta', metaParts.join(' · '));
    if (d.ageRating) metaEl.appendChild(mk('span', 'age-badge', String(d.ageRating)));
    info.appendChild(metaEl);
    if (d.overview) info.appendChild(mk('p', 'detail-overview', d.overview));
    top.appendChild(info);
    body.appendChild(top);

    var status = mk('div', 'detail-status', '');
    currentDetailStatus = status;
    var mainBtn = makeRequestButton(d, null, d.type === 'series' ? 'Request this show' : 'Request this movie');
    mainBtn.classList.add('primary-request');
    body.appendChild(mainBtn);
    body.appendChild(status);

    if (d.cast && d.cast.length) {
      body.appendChild(mk('h3', 'detail-h', 'Cast'));
      var chips = mk('div', 'cast-chips');
      for (var c = 0; c < d.cast.length; c++) {
        var member = d.cast[c];
        var name = typeof member === 'string' ? member : (member && member.name);
        if (!name) continue;
        var chip = mk('div', 'cast-chip');
        if (member && typeof member === 'object' && member.photo) {
          var photoBox = mk('span', 'cast-photo');
          addImg(photoBox, member.photo, 'cast-img');
          chip.appendChild(photoBox);
        }
        var textBox = mk('span', '');
        textBox.appendChild(mk('div', 'cast-name', name));
        if (member && typeof member === 'object' && member.role) {
          textBox.appendChild(mk('div', 'cast-role', String(member.role)));
        }
        chip.appendChild(textBox);
        chips.appendChild(chip);
      }
      body.appendChild(chips);
    }

    if (d.directors && d.directors.length) body.appendChild(creditLine('Directors', d.directors));
    if (d.writers && d.writers.length) body.appendChild(creditLine('Writers', d.writers));

    if (d.episodes && d.episodes.length) {
      body.appendChild(mk('h3', 'detail-h', 'Episodes'));
      var bySeason = {};
      var seasonOrder = [];
      for (var e = 0; e < d.episodes.length; e++) {
        var ep0 = d.episodes[e];
        var s0 = ep0.season;
        if (!bySeason[s0]) { bySeason[s0] = []; seasonOrder.push(s0); }
        bySeason[s0].push(ep0);
      }
      for (var si = 0; si < seasonOrder.length; si++) {
        var season = seasonOrder[si];
        body.appendChild(mk('h4', 'season-title', season === 0 ? 'Specials' : ('Season ' + season)));
        var list = mk('div', 'episodes');
        var eps = bySeason[season];
        for (var ei = 0; ei < eps.length; ei++) {
          var ep = eps[ei];
          var rowEl = mk('div', 'episode-row');
          var thumb = mk('div', 'ep-thumb');
          thumb.appendChild(mk('div', 'poster-fallback', '▶'));
          if (ep.thumbnail) addImg(thumb, ep.thumbnail, 'poster-img');
          rowEl.appendChild(thumb);
          var epInfo = mk('div', 'ep-info');
          epInfo.appendChild(mk('div', 'ep-title', 'E' + ep.episode + ' · ' + (ep.title || '')));
          if (ep.overview) epInfo.appendChild(mk('div', 'ep-overview', ep.overview));
          if (ep.released) epInfo.appendChild(mk('div', 'ep-released', 'Released ' + String(ep.released).substring(0, 10)));
          rowEl.appendChild(epInfo);
          var label = 'S' + ep.season + ' E' + ep.episode;
          rowEl.appendChild(makeRequestButton(d, label, 'Request'));
          list.appendChild(rowEl);
        }
        body.appendChild(list);
      }
    }

    view.appendChild(body);
  }
  function showDetailLoading(){
    var view = el('detailView');
    clearNode(view);
    view.appendChild(mk('div', 'loading-msg', 'Loading details...'));
  }
  function renderDetailError(){
    var view = el('detailView');
    clearNode(view);
    var backBtn = mk('button', 'back-btn', '‹ Back');
    backBtn.type = 'button';
    backBtn.style.position = 'static';
    backBtn.style.margin = '20px 4%';
    backBtn.addEventListener('click', function(){ location.hash = '#/'; });
    view.appendChild(backBtn);
    view.appendChild(mk('div', 'loading-msg', 'Could not load these details. Check that the phone is reachable, then go back and try again.'));
  }
  function loadDetail(type, id){
    var seq = ++detailSeq;
    fetchJson('/api/title?id=' + encodeURIComponent(id) + '&type=' + encodeURIComponent(type)).then(function(data){
      if (seq !== detailSeq) return;
      renderDetail(data);
    }).catch(function(){
      if (seq !== detailSeq) return;
      renderDetailError();
    });
  }

  // ---------------------------------------------------------- routing
  function showHomeView(){
    el('searchView').style.display = 'none';
    el('detailView').style.display = 'none';
    el('homeView').style.display = 'block';
  }
  function showDetailView(){
    el('homeView').style.display = 'none';
    el('searchView').style.display = 'none';
    el('detailView').style.display = 'block';
    currentDetailStatus = null;
  }
  function router(){
    var hash = location.hash || '';
    var parts = hash.split('/');
    if (parts.length >= 4 && parts[1] === 'title') {
      var type = decodeSafe(parts[2]);
      var id = decodeSafe(parts.slice(3).join('/'));
      showDetailView();
      showDetailLoading();
      loadDetail(type, id);
      return;
    }
    if (parts.length >= 3 && parts[1] === 'search') {
      var q = decodeSafe(parts.slice(2).join('/'));
      el('searchInput').value = q;
      loadSearch(q);
      return;
    }
    showHomeView();
    if (!homeLoaded) {
      homeLoaded = true;
      loadHome();
    }
  }

  // ---------------------------------------------------------- init
  updatePairButton();
  el('homeBtn').addEventListener('click', function(){ location.hash = '#/'; });
  el('searchForm').addEventListener('submit', function(e){
    e.preventDefault();
    var q = el('searchInput').value.trim();
    if (!q) {
      location.hash = '#/';
      return;
    }
    location.hash = '#/search/' + encodeURIComponent(q);
  });
  el('pairBtn').addEventListener('click', function(){
    pendingAfterPair = null;
    showPair('');
  });
  el('pairForm').addEventListener('submit', function(e){
    e.preventDefault();
    completePairing();
  });
  el('pairCancel').addEventListener('click', function(){ hidePair(); });
  el('pairModal').addEventListener('click', function(e){
    if (e.target === el('pairModal')) hidePair();
  });
  el('watchBtn').addEventListener('click', watchNow);
  el('heroDetailsBtn').addEventListener('click', function(){
    if (heroItem) openTitle(heroItem.id, heroItem.type);
  });
  el('heroImg').onerror = function(){ el('heroImg').style.display = 'none'; };
  el('nowImg').onerror = function(){ el('nowImg').style.display = 'none'; };
  window.addEventListener('hashchange', router);
  router();
  pollNow();
  setInterval(pollNow, 5000);
})();
</script>
</body>
</html>
"""
}