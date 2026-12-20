package com.dwip.flux.data

/**
 * The stream page served by [FluxLanServer] at `/watch` (the browse hub
 * lives at `/`). Intentionally minimal:
 * a video element (the PC display), a subtitle overlay fed by `/subtitle`,
 * playback beacons to `/sync` (the phone uses them as the sync master when
 * audio is routed to the phone speaker), and a `/state` poll that follows
 * the audio-routing toggle and reloads when the phone switches streams.
 *
 * Values are injected by placeholder replacement (`__TOKEN__` etc.), never
 * Kotlin string interpolation — the JS below deliberately contains no `$`
 * characters, which keeps the raw template safe.
 */
internal object LanCastPage {

    fun html(
        token: String,
        stream: LanStream,
        audioToPhone: Boolean,
        streamSeq: Int,
        subtitleOffsetMs: Long = 0L,
        fontSizePx: Int = 26,
        bgAlpha: Float = 0.55f,
        textColorCss: String = "#ffffff",
    ): String {
        val hlsScript = if (stream.isHls) {
            """<script src="https://cdn.jsdelivr.net/npm/hls.js@1.5.13/dist/hls.min.js"></script>""" + "\n"
        } else {
            ""
        }
        val audioLabel = if (audioToPhone) "Sound: this phone" else "Sound: this device"
        // Expand __HLS_SCRIPT__ FIRST, before any stream-influenced value
        // (title/token/audio hint) is inserted: String.replace rescans
        // the whole document, so a hint literally containing
        // "__HLS_SCRIPT__" would otherwise re-expand into a raw script
        // tag inside the JS string and terminate the inline script.
        return PAGE
            .replace("__HLS_SCRIPT__", hlsScript)
            .replace("__TOKEN__", token)
            .replace("__TITLE__", escapeHtml(stream.title.ifBlank { "Flux stream" }))
            .replace("__STARTMS__", stream.resumeMs.coerceAtLeast(0L).toString())
            .replace("__SUBOFFSET__", subtitleOffsetMs.toString())
            .replace("__SUBFONTSIZE__", fontSizePx.toString())
            .replace("__SUBBG__", String.format(java.util.Locale.US, "%.2f", bgAlpha.coerceIn(0f, 1f)))
            .replace("__SUBCOLOR__", textColorCss)
            .replace("__AUDIOPHONE__", if (audioToPhone) "1" else "0")
            .replace("__SUBOVERLAY__", if (stream.subtitleUrl != null) "1" else "0")
            .replace("__ISHLS__", if (stream.isHls) "1" else "0")
            .replace("__STREAMSEQ__", streamSeq.toString())
            .replace("__AUDIOLABEL__", audioLabel)
            .replace(
                "__AUDIOLANG__",
                // Script-context escaping (see escapeJsString): an
                // attacker-controlled track label can never close the
                // inline <script> element or the JS string it sits in.
                escapeJsString(stream.audioLangHint ?: ""),
            )
    }

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    /**
     * Escapes a value for a double-quoted JS string literal inside an
     * inline `<script>` block: backslash/quote for the string itself,
     * `<`/`>` and the U+2028/U+2029 line separators so the value can
     * never close the script element, and every C0 control character
     * (including `\n` and `\r`, which would otherwise terminate the
     * string literal) as a `\u00XX` escape.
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
<title>__TITLE__ — Flux</title>
<style>
  html,body{margin:0;padding:0;background:#000;color:#fff;font-family:system-ui,sans-serif;height:100%}
  header{position:fixed;top:0;left:0;right:0;padding:10px 14px;display:flex;gap:12px;align-items:baseline;background:linear-gradient(#000c,transparent);z-index:3}
  header h1{font-size:15px;margin:0;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  header span{font-size:12px;color:#9ad1ff;white-space:nowrap}
  .wrap{position:relative;height:100%}
  video{width:100%;height:100%;background:#000}
  #subs{position:absolute;left:50%;transform:translateX(-50%);bottom:9%;max-width:88%;text-align:center;z-index:2;pointer-events:none}
  #subs div{display:inline-block;background:rgba(0,0,0,__SUBBG__);color:__SUBCOLOR__;font-size:__SUBFONTSIZE__px;line-height:1.35;padding:4px 12px;border-radius:8px;text-shadow:0 1px 3px #000}
  #banner{position:absolute;top:64px;left:50%;transform:translateX(-50%);background:rgba(20,20,20,.88);color:#fff;padding:8px 14px;border-radius:8px;font-size:14px;z-index:4;display:none;max-width:88%;text-align:center}
</style>
__HLS_SCRIPT__
</head>
<body>
<header><h1>__TITLE__</h1><span id="am">__AUDIOLABEL__</span></header>
<div class="wrap">
  <video id="v" controls playsinline preload="auto"></video>
  <div id="banner"></div>
  <div id="subs"></div>
</div>
<script>
(function(){
  var token = "__TOKEN__";
  var startMs = __STARTMS__;
  var subOffsetMs = __SUBOFFSET__;
  var audioLangHint = "__AUDIOLANG__";
  // Seek suppression is matched by target position + deadline, never a
  // blind timer/flag: a user scrub arriving while a mirror seek is in
  // flight must still post to the phone, and a slow mirror seek must not
  // echo its stale target back seconds later.
  var suppressSeekTargetMs = -1;
  var suppressSeekDeadline = 0;
  // Expected mirror-caused play/pause events (consumed one-shot), so a
  // genuine user click inside the window is never swallowed.
  var expectPlayUntil = 0;
  var expectPauseUntil = 0;
  // Genuine PC transport intent, held until /state reflects it (bounded):
  // mirror polls with the pre-command phone state must not revert it.
  var intentPaused = null;
  var intentUntil = 0;
  var intentSeekPosMs = -1;
  var intentSeekUntil = 0;
  var mirrorPrimed = false;
  var lastPhonePosMs = -1;
  var lastPhoneWall = 0;
  var lastPhoneSpeed = 1;
  var lastPhonePaused = true;
  var lastStateSeq = -1;
  var lastManualMs = 0;
  var lastStateOkWall = Date.now();
  var pcBufferingLatched = false;
  var smoothedDriftMs = 0;
  var rateAdjustActive = false;
  var healthInFlight = false;
  var lastHealthSentWall = 0;
  var lastHealthKey = '';
  var lastSubEtag = '';
  var lastSubText = null;
  var cueMaxEnd = [];
  var subRafId = 0;
  var pollTimer = 0;
  var pollInFlight = false;
  var mySeq = __STREAMSEQ__;
  var v = document.getElementById('v');
  var subs = document.getElementById('subs');
  var banner = document.getElementById('banner');
  var cues = [];
  var seekDone = false;
  var h = null;
  // Start muted regardless of routing so autoplay is never blocked;
  // unmute on the first user gesture when sound belongs on the PC.
  var lastAudioToPhone = ('__AUDIOPHONE__' === '1');
  var loadedAudioToPhone = lastAudioToPhone;
  var routingReloadDone = false;
  var loadedSubtitleOverlay = ('__SUBOVERLAY__' === '1');
  var subtitleReloadDone = false;
  var userGestured = false;
  v.muted = true;

  function showBanner(msg){
    if (!banner) return;
    banner.textContent = msg;
    banner.style.display = msg ? 'block' : 'none';
  }
  function armSeekSuppress(targetMs){
    suppressSeekTargetMs = targetMs;
    suppressSeekDeadline = Date.now() + 4000;
  }
  function applyAudioRouting(st){
    if (typeof st.audioToPhone === 'undefined') return;
    if (!!st.audioToPhone !== lastAudioToPhone) {
      lastAudioToPhone = !!st.audioToPhone;
      v.muted = lastAudioToPhone || !userGestured;
    }
  }
  function noteGesture(){
    userGestured = true;
    if (!lastAudioToPhone) v.muted = false;
  }
  v.addEventListener('pointerdown', noteGesture);
  v.addEventListener('keydown', noteGesture);
  document.addEventListener('keydown', noteGesture);

  function seekStart(){
    if (seekDone) return;
    seekDone = true;
    if (startMs > 0) {
      var targetMs = Math.max(0, startMs - subOffsetMs);
      armSeekSuppress(targetMs);
      try { v.currentTime = targetMs / 1000; } catch (e) {}
    }
    expectPlayUntil = Date.now() + 1500;
    var p = v.play();
    // A rejected autoplay is expected on strict browsers: the user's first
    // pointer/key gesture (noteGesture above) retries playback. No banner.
    if (p && p.catch) { p.catch(function(){}); }
  }
  function parseTime(s){
    s = s.trim().replace(',', '.');
    var parts = s.split(':');
    if (parts.length === 2) return (+parts[0]) * 60 + (+parts[1]);
    if (parts.length === 3) return (+parts[0]) * 3600 + (+parts[1]) * 60 + (+parts[2]);
    return parseFloat(s) || 0;
  }
  function stripTags(s){
    // Loop until stable: one pass over `<<b>img …>` reassembles a live
    // tag from the leftovers. Real line breaks (<br> variants) survive
    // as newlines; everything else becomes plain text rendered via DOM
    // text nodes below, never innerHTML.
    var prev = null;
    var cur = s.replace(/<br\s*\/?>/gi, '\n');
    while (prev !== cur) { prev = cur; cur = cur.replace(/<[^>]*>/g, ''); }
    return cur;
  }
  function cueTextLines(raw){
    var lines = stripTags(raw).split('\n');
    var cleaned = [];
    for (var i = 0; i < lines.length; i++){ if (lines[i].trim()) cleaned.push(lines[i].trim()); }
    return cleaned;
  }
  function parseAssCues(txt){
    var out = [];
    var lines = txt.replace(/\r\n/g, '\n').split('\n');
    for (var i = 0; i < lines.length; i++){
      var line = lines[i].trim();
      if (line.toLowerCase().indexOf('dialogue:') !== 0) continue;
      // JS split(limit) truncates and discards the rest; ASS dialogue
      // text may itself contain commas, so split fully and re-join
      // everything from field 9 onward as the cue text.
      var fields = line.substring(9).split(',');
      if (fields.length < 10) continue;
      var text = fields.slice(9).join(',').replace(/\{[^}]*\}/g, '').replace(/\\N/gi, '\n').replace(/\\n/gi, '\n');
      var cleaned = cueTextLines(text);
      if (cleaned.length) out.push({ s: parseTime(fields[1]), e: parseTime(fields[2]), t: cleaned });
    }
    return out;
  }
  function parseCues(txt){
    if (!txt) return [];
    if (txt.indexOf('Dialogue:') >= 0) return parseAssCues(txt);
    var out = [];
    var blocks = txt.replace(/\r\n/g, '\n').split('\n\n');
    for (var i = 0; i < blocks.length; i++){
      var lines = blocks[i].split('\n');
      var ti = -1;
      for (var j = 0; j < lines.length; j++){
        if (lines[j].indexOf('-->') >= 0) { ti = j; break; }
      }
      if (ti < 0) continue;
      var seg = lines[ti].split('-->');
      var st = parseTime(seg[0]);
      var en = parseTime(seg[1].trim().split(/\s+/)[0]);
      var rawLines = [];
      for (var k = ti + 1; k < lines.length; k++){ rawLines.push(lines[k]); }
      var cleaned = cueTextLines(rawLines.join('\n'));
      if (cleaned.length) out.push({ s: st, e: en, t: cleaned });
    }
    return out;
  }
  var subGen = 0;
  function loadSubtitle(){
    var gen = ++subGen;
    var opts = lastSubEtag ? { headers: { 'If-None-Match': lastSubEtag } } : undefined;
    fetch('/subtitle?t=' + token, opts).then(function(r){
      if (r.status === 304) return null;
      // 404 means "no subtitle selected" — clear stale cues. Other
      // failures are transient and keep what's on screen.
      if (!r.ok) return r.status === 404 ? { text: '', etag: '' } : null;
      var etag = r.headers && r.headers.get ? (r.headers.get('ETag') || '') : '';
      return r.text().then(function(txt){ return { text: txt, etag: etag }; });
    }).then(function(res){
      if (!res || gen !== subGen) return;
      lastSubEtag = res.etag || '';
      if (res.text === lastSubText) return;
      lastSubText = res.text;
      var parsed = parseCues(res.text);
      parsed.sort(function(a, b){ return a.s - b.s; });
      var maxEnds = new Array(parsed.length);
      var running = -1;
      for (var i = 0; i < parsed.length; i++){
        if (parsed[i].e > running) running = parsed[i].e;
        maxEnds[i] = running;
      }
      cues = parsed;
      cueMaxEnd = maxEnds;
      lastSubSig = '';
      renderSubs();
      syncSubLoop();
    }).catch(function(){});
  }
  var lastSubSig = '';
  function renderSubs(){
    if (!cues.length) {
      if (lastSubSig !== '') { lastSubSig = ''; subs.textContent = ''; }
      return;
    }
    var t = v.currentTime + subOffsetMs / 1000;
    // Binary search for the rightmost cue with start <= t, then walk
    // backward only while cueMaxEnd[j] >= t (exact even with overlaps).
    var lo = 0;
    var hi = cues.length - 1;
    var idx = -1;
    while (lo <= hi) {
      var mid = (lo + hi) >> 1;
      if (cues[mid].s <= t) { idx = mid; lo = mid + 1; }
      else { hi = mid - 1; }
    }
    var active = [];
    for (var j = idx; j >= 0; j--) {
      if (cueMaxEnd[j] < t) break;
      if (t <= cues[j].e) active.push(cues[j]);
    }
    active.reverse();
    var sig = '';
    for (var s = 0; s < active.length; s++) sig += active[s].s + ':' + active[s].e + '|';
    if (sig === lastSubSig) return;
    lastSubSig = sig;
    subs.textContent = '';
    for (var a = 0; a < active.length; a++){
      var box = document.createElement('div');
      for (var l = 0; l < active[a].t.length; l++){
        if (l > 0) box.appendChild(document.createElement('br'));
        box.appendChild(document.createTextNode(active[a].t[l]));
      }
      subs.appendChild(box);
      if (a < active.length - 1) subs.appendChild(document.createElement('br'));
    }
  }
  function stopSubLoop(){
    if (subRafId) {
      try { cancelAnimationFrame(subRafId); } catch (e) {}
      subRafId = 0;
    }
  }
  function subTick(){
    subRafId = 0;
    if (v.paused || !cues.length || document.hidden) return;
    renderSubs();
    try { subRafId = requestAnimationFrame(subTick); } catch (e) {}
  }
  function syncSubLoop(){
    if (!v.paused && cues.length && !document.hidden) {
      if (!subRafId) {
        try { subRafId = requestAnimationFrame(subTick); } catch (e) {}
      }
    } else {
      stopSubLoop();
    }
  }
  v.addEventListener('timeupdate', renderSubs);
  v.addEventListener('seeked', renderSubs);
  v.addEventListener('play', syncSubLoop);
  v.addEventListener('pause', stopSubLoop);
  v.addEventListener('ended', stopSubLoop);
  document.addEventListener('visibilitychange', syncSubLoop);

  // Mirror mode: the phone timeline is master; this page follows it.
  function applyMirror(st, rttMs){
    if (typeof st.streamSeq !== 'undefined' && st.streamSeq !== mySeq) { location.reload(); return; }
    if (typeof st.phoneStateSeq === 'number') {
      if (st.phoneStateSeq < lastStateSeq) return;
      lastStateSeq = st.phoneStateSeq;
    }
    lastStateOkWall = Date.now();
    if (banner && banner.textContent.indexOf('phone') >= 0) showBanner('');
    var amEl = document.getElementById('am');
    if (amEl) {
      amEl.textContent = st.transcodeError
        ? ('Transcode failed: ' + st.transcodeError)
        : (st.transcodeAudioNote
          ? ('Audio: ' + st.transcodeAudioNote)
          : (st.audioToPhone ? 'Sound: this phone' : 'Sound: this device'));
    }
    if (typeof st.subOffsetMs !== 'undefined') subOffsetMs = st.subOffsetMs;
    // If the page loaded in phone-audio mode, the server stripped the
    // separate audio renditions from the master it fetched — switching
    // routing to the PC afterwards needs a fresh master, so reload once.
    if (!routingReloadDone && loadedAudioToPhone && st.audioToPhone === false &&
        '__ISHLS__' === '1') {
      routingReloadDone = true;
      location.reload();
      return;
    }
    // Same for subtitles: loaded in external-overlay mode, the server
    // stripped embedded subtitle renditions from the fetched master.
    // Switching the phone to an embedded track (overlay off) needs a
    // fresh master to select from. (Transcoded pages serve extracted
    // cues via the overlay either way, so they don't reload.)
    if (!subtitleReloadDone && loadedSubtitleOverlay && st.subtitleOverlay === false &&
        !st.transcoding && '__ISHLS__' === '1') {
      subtitleReloadDone = true;
      location.reload();
      return;
    }
    applyAudioRouting(st);
    if (typeof st.phonePosMs === 'undefined') return;
    var baseRate = (typeof st.phoneSpeed === 'number' && isFinite(st.phoneSpeed) && st.phoneSpeed > 0) ? st.phoneSpeed : 1;
    var nowWall = Date.now();
    // Compensate for half the HTTP round-trip so Wi-Fi latency spikes don't
    // appear as fake backward jumps in the phone timeline.
    var halfRtt = (typeof rttMs === 'number' && isFinite(rttMs)) ? Math.min(250, Math.max(0, rttMs / 2)) : 0;
    var predictedMs = st.phonePaused ? st.phonePosMs : (st.phonePosMs + halfRtt * baseRate);
    lastPhonePosMs = st.phonePosMs;
    lastPhoneWall = nowWall;
    lastPhoneSpeed = baseRate;
    lastPhonePaused = !!st.phonePaused;
    // Health heartbeat: buffering flag (phone holds its timeline back in
    // phone-audio mode while this page buffers) + delay sample (where
    // this picture actually is, for the server's audio-delay estimate).
    // The flag LATCHES until genuinely recovered (readyState>=3 and not
    // seeking): once the phone holds, the mirror pauses this page, and
    // an unlatched "!paused && buffering" would read healthy again and
    // flap the hold on/off.
    if (v.readyState < 3 || v.seeking) pcBufferingLatched = true;
    else if (v.readyState >= 3) pcBufferingLatched = false;
    var pcBuffering = pcBufferingLatched;
    var pcSampled = !v.paused && v.readyState >= 3 && !v.seeking;
    maybePostPcHealth(pcBuffering, pcSampled ? Math.round(v.currentTime * 1000) + Math.round(subOffsetMs) : 0, pcSampled);
    // Phone-audio lag estimate from the server: used ONLY to boost the
    // catch-up rate below. The target stays the raw phone timeline —
    // subtracting the lag would aim at the already-behind browser
    // position and preserve the offset forever instead of closing it.
    var delayMs = (st.audioToPhone && typeof st.audioDelayMs === 'number' && isFinite(st.audioDelayMs))
      ? Math.max(0, Math.min(st.audioDelayMs, 10000)) : 0;
    var manualMs = (st.audioToPhone && typeof st.manualSyncMs === 'number' && isFinite(st.manualSyncMs))
      ? Math.max(-3000, Math.min(st.manualSyncMs, 3000)) : 0;
    var manualChanged = manualMs !== lastManualMs;
    var manualShiftMs = manualMs - lastManualMs;
    lastManualMs = manualMs;
    var targetMs = Math.max(0, predictedMs - subOffsetMs + manualMs);
    var wasPrimed = mirrorPrimed;
    if (!mirrorPrimed) {
      // First state after (re)load: jump straight to the phone's live
      // position instead of playing from the stale start snapshot and
      // seeking later (which discards the freshly built buffer).
      mirrorPrimed = true;
      armSeekSuppress(targetMs);
      try { v.currentTime = targetMs / 1000; } catch (e) {}
    } else if (manualChanged && Math.abs(manualShiftMs) >= 100 && v.readyState >= 2 && !v.seeking) {
      // Manual sync trim: jump straight to the shifted target so EVERY
      // 100ms step is visible immediately, instead of crawling there at
      // the catch-up rate cap (or vanishing into the drift deadband).
      // Clamp to the seekable range first — near a live edge or short
      // buffer the raw target can be outside what exists yet.
      var seekMs = targetMs;
      if (isFinite(v.duration) && v.duration > 0) seekMs = Math.min(seekMs, v.duration * 1000);
      try {
        if (v.seekable && v.seekable.length > 0) {
          seekMs = Math.min(seekMs, v.seekable.end(v.seekable.length - 1) * 1000);
        }
      } catch (e) {}
      armSeekSuppress(seekMs);
      try { v.currentTime = seekMs / 1000; } catch (e) {}
    }
    try {
      if (typeof h !== 'undefined' && h) {
        if (!st.audioToPhone && st.audioLangHint && h.audioTracks && h.audioTracks.length > 0) {
          for (var ai = 0; ai < h.audioTracks.length; ai++) {
            if (langMatches(st.audioLangHint, h.audioTracks[ai].lang, h.audioTracks[ai].name)) {
              if (h.audioTrack !== ai) h.audioTrack = ai;
              break;
            }
          }
        }
        if (h.subtitleTracks && h.subtitleTracks.length > 0) {
          // External subtitle active on the phone: our overlay carries it,
          // so embedded renditions must stay OFF even though the hint
          // language would match one (fresh loads strip them server-side;
          // mid-cast switches rely on this).
          if (st.subtitleOverlay) {
            if (h.subtitleTrack !== -1) h.subtitleTrack = -1;
          }
          var si = -1;
          if (!st.subtitleOverlay && st.subtitleLangHint) {
            for (var sj = 0; sj < h.subtitleTracks.length; sj++) {
              if (langMatches(st.subtitleLangHint, h.subtitleTracks[sj].lang, h.subtitleTracks[sj].name)) { si = sj; break; }
            }
          }
          if (h.subtitleTrack !== si) h.subtitleTrack = si;
        }
      }
    } catch (e) {}
    // Hold mirror transport while a genuine PC command is still awaiting
    // acknowledgement in /state (bounded, so a lost command can't wedge).
    if (intentPaused !== null) {
      if (!!st.phonePaused === intentPaused) {
        intentPaused = null;
      } else if (Date.now() < intentUntil) {
        return;
      } else {
        intentPaused = null;
      }
    }
    if (st.phonePaused) {
      if (!v.paused) { expectPauseUntil = Date.now() + 1500; v.pause(); }
      if (v.playbackRate !== baseRate) v.playbackRate = baseRate;
      return;
    }
    if (v.paused) {
      expectPlayUntil = Date.now() + 1500;
      var p = v.play();
      if (p && p.catch) { p.catch(function(){}); }
    }
    if (v.readyState < 3 || v.seeking) return;
    // Clamp to what this source can actually seek to; seeking past the
    // transcoder frontier every poll would thrash the buffer.
    if (isFinite(v.duration) && v.duration > 0) {
      var durMs = v.duration * 1000;
      if (targetMs > durMs) targetMs = durMs;
    }
    try {
      if (v.seekable && v.seekable.length > 0) {
        var seekEndMs = v.seekable.end(v.seekable.length - 1) * 1000;
        if (targetMs > seekEndMs + 2000) return;
        if (targetMs > seekEndMs) targetMs = seekEndMs;
      }
    } catch (e) {}
    // A PC scrub posts to the phone; until /state reflects it, don't let
    // a mirror poll seek this page straight back to the old position.
    if (intentSeekPosMs >= 0) {
      if (Math.abs(st.phonePosMs - intentSeekPosMs) < 1000) {
        intentSeekPosMs = -1;
      } else if (Date.now() < intentSeekUntil) {
        return;
      } else {
        intentSeekPosMs = -1;
      }
    }
    var drift = v.currentTime * 1000 - targetMs;
    if (!wasPrimed) {
      smoothedDriftMs = 0;
      rateAdjustActive = false;
    } else {
      smoothedDriftMs = smoothedDriftMs * 0.65 + drift * 0.35;
    }
    if (drift > 2500 || drift < -2500) {
      armSeekSuppress(targetMs);
      try { v.currentTime = targetMs / 1000; } catch (e) {}
      v.playbackRate = baseRate;
      smoothedDriftMs = 0;
      rateAdjustActive = false;
    } else {
      var absSmooth = Math.abs(smoothedDriftMs);
      if (rateAdjustActive && absSmooth < 80) rateAdjustActive = false;
      else if (!rateAdjustActive && absSmooth > 180) rateAdjustActive = true;
      if (rateAdjustActive) {
        if (smoothedDriftMs > 0) {
          v.playbackRate = Math.max(baseRate * 0.98, baseRate * (1 - smoothedDriftMs / 12000));
        } else {
          var capRate = baseRate * 1.02;
          if (delayMs > 400) capRate = baseRate * (1.02 + Math.min(0.04, delayMs / 30000));
          v.playbackRate = Math.min(capRate, baseRate * (1 - smoothedDriftMs / 12000));
        }
      } else if (v.playbackRate !== baseRate) {
        v.playbackRate = baseRate;
      }
    }
  }
  // Canonical language for track matching: names ("English"), 639-1
  // ("en") and 639-2 ("eng") all collapse to one code, so the phone's
  // preferred/default language wins over a manifest's own DEFAULT
  // (which is often not English) instead of missing the match.
  var LANG_ALIASES = { eng:'en', english:'en', spa:'es', spanish:'es', fra:'fr', fre:'fr', french:'fr', deu:'de', ger:'de', german:'de', hin:'hi', hindi:'hi', ara:'ar', arabic:'ar', por:'pt', portuguese:'pt', jpn:'ja', japanese:'ja', kor:'ko', korean:'ko', rus:'ru', russian:'ru', ita:'it', italian:'it', ben:'bn', bengali:'bn', zho:'zh', chi:'zh', chinese:'zh', tur:'tr', turkish:'tr', tam:'ta', tamil:'ta', tel:'te', telugu:'te', mal:'ml', malayalam:'ml', mar:'mr', marathi:'mr', pan:'pa', punjabi:'pa', urd:'ur', urdu:'ur' };
  function canonLang(raw){
    if (!raw) return '';
    var p = String(raw).toLowerCase().trim().split(/[\s\-_]/)[0];
    return LANG_ALIASES[p] || p;
  }
  function langMatches(hint, trackLang, trackName){
    var want = canonLang(hint);
    if (!want) return false;
    if (canonLang(trackLang) === want) return true;
    if (canonLang(trackName) === want) return true;
    var tl = String(trackLang || '').toLowerCase();
    return !!tl && String(hint).toLowerCase().indexOf(tl) === 0;
  }
  // PC-side transport controls post back to the phone (bidirectional mirror);
  // mirror-applied changes are suppressed above so they don't echo back.
  function maybePostPcHealth(buffering, sampledPosMs, sampled){
    var key = (v.paused ? '0' : '1') + (buffering ? '1' : '0');
    var now = Date.now();
    if (healthInFlight) return;
    if (key === lastHealthKey && now - lastHealthSentWall < 1000) return;
    lastHealthKey = key;
    lastHealthSentWall = now;
    healthInFlight = true;
    var body = JSON.stringify({ action: 'pcState', playing: !v.paused, posMs: sampledPosMs, buffering: !!buffering, sampled: !!sampled });
    fetch('/control?t=' + token, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: body })
      .catch(function(){})
      .then(function(){ healthInFlight = false; }, function(){ healthInFlight = false; });
  }
  function postControl(action, posMs, playing){
    var bodyObj = { action: action, posMs: posMs };
    if (typeof playing !== 'undefined') bodyObj.playing = playing;
    var body = JSON.stringify(bodyObj);
    fetch('/control?t=' + token, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: body }).catch(function(){});
  }
  v.addEventListener('play', function(){
    postControl('pcState', 0, true);
    // NOTE: no noteGesture() here — programmatic play() (autoplay,
    // mirror) fires this too and must not unmute before a real gesture.
    if (Date.now() < expectPlayUntil) { expectPlayUntil = 0; return; }
    intentPaused = false;
    intentUntil = Date.now() + 2500;
    postControl('play', 0);
  });
  v.addEventListener('pause', function(){
    postControl('pcState', 0, false);
    if (Date.now() < expectPauseUntil) { expectPauseUntil = 0; return; }
    intentPaused = true;
    intentUntil = Date.now() + 2500;
    postControl('pause', 0);
  });
  v.addEventListener('seeked', function(){
    renderSubs();
    var hereMs = v.currentTime * 1000;
    if (suppressSeekTargetMs >= 0 && Date.now() < suppressSeekDeadline &&
        Math.abs(hereMs - suppressSeekTargetMs) < 1500) {
      suppressSeekTargetMs = -1;
      return;
    }
    suppressSeekTargetMs = -1;
    var posMs = Math.round(hereMs) + subOffsetMs;
    intentSeekPosMs = posMs;
    intentSeekUntil = Date.now() + 2000;
    postControl('seek', posMs);
  });
  function nextPollDelayMs(){
    if (document.hidden) return 2500;
    if (lastPhonePaused || v.paused) return 1500;
    return 600;
  }
  function scheduleStatePoll(delayMs){
    if (pollTimer) { clearTimeout(pollTimer); pollTimer = 0; }
    pollTimer = setTimeout(pollStateOnce, delayMs);
  }
  function pollStateOnce(){
    pollTimer = 0;
    if (pollInFlight) return;
    pollInFlight = true;
    var reqStart = Date.now();
    var ctrl = (typeof AbortController !== 'undefined') ? new AbortController() : null;
    var abortTimer = ctrl ? setTimeout(function(){ try { ctrl.abort(); } catch (e) {} }, 4000) : 0;
    var opts = ctrl ? { signal: ctrl.signal } : undefined;
    fetch('/state?t=' + token, opts).then(function(r){
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    }).then(function(st){
      if (abortTimer) clearTimeout(abortTimer);
      pollInFlight = false;
      applyMirror(st, Date.now() - reqStart);
      scheduleStatePoll(nextPollDelayMs());
    }).catch(function(){
      if (abortTimer) clearTimeout(abortTimer);
      pollInFlight = false;
      if (Date.now() - lastStateOkWall > 5000) showBanner('Connection to phone lost — retrying…');
      scheduleStatePoll(Math.min(2500, nextPollDelayMs() + 500));
    });
  }
  document.addEventListener('visibilitychange', function(){
    if (!document.hidden && !pollInFlight) scheduleStatePoll(100);
  });
  scheduleStatePoll(50);

  function initHls(){
    var cfg = {
      enableWorker: true,
      lowLatencyMode: false,
      maxBufferLength: 30,
      maxMaxBufferLength: 60,
      maxBufferSize: 67108864,
      backBufferLength: 30,
      startFragPrefetch: true,
      fragLoadingMaxRetry: 4,
      fragLoadingRetryDelay: 300,
      manifestLoadingRetryDelay: 300,
      levelLoadingRetryDelay: 300,
      capLevelToPlayerSize: false
    };
    if (audioLangHint) cfg.audioPreference = { lang: canonLang(audioLangHint) || audioLangHint };
    h = new Hls(cfg);
    h.loadSource('/hls/master.m3u8?t=' + token);
    h.attachMedia(v);
    h.on(Hls.Events.ERROR, function(ev, data){
      if (!data || !data.fatal) return;
      var now = Date.now();
      if (now - lastRecoverWall > 30000) recoverCount = 0;
      if (recoverCount >= 3) {
        showBanner('Playback failed — try reloading the page');
        return;
      }
      recoverCount += 1;
      lastRecoverWall = now;
      showBanner('Playback problem — retrying…');
      try {
        if (data.type === Hls.ErrorTypes.NETWORK_ERROR) { h.startLoad(); }
        else if (data.type === Hls.ErrorTypes.MEDIA_ERROR) { h.recoverMediaError(); }
        else { h.destroy(); initHls(); }
      } catch (e) { showBanner('Playback failed — try reloading the page'); }
    });
    h.on(Hls.Events.MANIFEST_PARSED, function(){ seekStart(); try { if (h.levels && h.levels.length > 1) h.currentLevel = h.levels.length - 1; } catch (e) {} });
    return h;
  }
  var recoverCount = 0;
  var lastRecoverWall = 0;
  if ('__ISHLS__' === '1'){
    if (window.Hls && window.Hls.isSupported()){
      initHls();
    } else if (v.canPlayType && v.canPlayType('application/vnd.apple.mpegurl')) {
      v.src = '/hls/master.m3u8?t=' + token;
      v.addEventListener('loadedmetadata', seekStart);
    } else {
      showBanner('This browser cannot play HLS — try Chrome or Edge');
    }
    v.addEventListener('error', function(){ showBanner('Playback failed — try reloading the page'); });
  } else {
    v.src = '/stream?t=' + token;
    v.addEventListener('loadedmetadata', seekStart);
  }
  loadSubtitle();
  setInterval(loadSubtitle, 15000);
})();
</script>
</body>
</html>
"""
}
