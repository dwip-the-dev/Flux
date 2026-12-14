package com.dwip.flux.data

/**
 * The stream page served by [FluxLanServer] at `/`. Intentionally minimal:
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
        val audioLabel = if (audioToPhone) "Sound: phone speaker" else "Sound: PC speaker"
        return PAGE
            .replace("__TOKEN__", token)
            .replace("__TITLE__", escapeHtml(stream.title.ifBlank { "Flux stream" }))
            .replace("__STARTMS__", stream.resumeMs.coerceAtLeast(0L).toString())
            .replace("__SUBOFFSET__", subtitleOffsetMs.coerceAtLeast(0L).toString())
            .replace("__SUBFONTSIZE__", fontSizePx.toString())
            .replace("__SUBBG__", String.format(java.util.Locale.US, "%.2f", bgAlpha.coerceIn(0f, 1f)))
            .replace("__SUBCOLOR__", textColorCss)
            .replace("__AUDIOPHONE__", if (audioToPhone) "1" else "0")
            .replace("__ISHLS__", if (stream.isHls) "1" else "0")
            .replace("__STREAMSEQ__", streamSeq.toString())
            .replace("__AUDIOLABEL__", audioLabel)
            .replace("__HLS_SCRIPT__", hlsScript)
    }

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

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
</style>
__HLS_SCRIPT__
</head>
<body>
<header><h1>__TITLE__</h1><span id="am">__AUDIOLABEL__</span></header>
<div class="wrap">
  <video id="v" controls playsinline preload="auto"></video>
  <div id="subs"></div>
</div>
<script>
(function(){
  var token = "__TOKEN__";
  var startMs = __STARTMS__;
  var subOffsetMs = __SUBOFFSET__;
  var suppressUntil = 0;
  var suppressNextSeek = false;
  var mirrorPrimed = false;
  var lastPhonePosMs = -1;
  var lastPhoneWall = 0;
  var lastPhoneSpeed = 1;
  var lastPhonePaused = true;
  var mySeq = __STREAMSEQ__;
  var v = document.getElementById('v');
  var subs = document.getElementById('subs');
  var cues = [];
  var seekDone = false;
  v.muted = ('__AUDIOPHONE__' === '1');

  function seekStart(){
    if (seekDone) return;
    seekDone = true;
    if (startMs > 0) { try { v.currentTime = startMs / 1000; } catch (e) {} }
    suppressUntil = Date.now() + 1200;
    var p = v.play();
    if (p && p.catch) { p.catch(function(){}); }
  }
  function parseTime(s){
    s = s.trim().replace(',', '.');
    var parts = s.split(':');
    if (parts.length === 2) return (+parts[0]) * 60 + (+parts[1]);
    if (parts.length === 3) return (+parts[0]) * 3600 + (+parts[1]) * 60 + (+parts[2]);
    return parseFloat(s) || 0;
  }
  function stripTags(s){ return s.replace(/<[^>]*>/g, ''); }
  function parseCues(txt){
    var out = [];
    if (!txt) return out;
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
      var en = parseTime(seg[1].trim().split(' ')[0]);
      var cleaned = [];
      for (var k = ti + 1; k < lines.length; k++){ cleaned.push(stripTags(lines[k])); }
      var text = cleaned.join('<br>');
      if (text) out.push({ s: st, e: en, t: text });
    }
    return out;
  }
  function loadSubtitle(){
    fetch('/subtitle?t=' + token).then(function(r){ return r.ok ? r.text() : ''; })
      .then(function(txt){ cues = parseCues(txt); }).catch(function(){});
  }
  setInterval(function(){
    var t = v.currentTime + subOffsetMs / 1000;
    var cur = '';
    for (var i = 0; i < cues.length; i++){
      if (t >= cues[i].s && t <= cues[i].e) { cur = '<div>' + cues[i].t + '</div>'; break; }
    }
    if (subs.innerHTML !== cur) subs.innerHTML = cur;
  }, 200);

  // Mirror mode: the phone timeline is master; this page follows it.
  function applyMirror(st){
    if (typeof st.subOffsetMs !== 'undefined') subOffsetMs = st.subOffsetMs;
    v.muted = !!st.audioToPhone;
    if (typeof st.phonePosMs === 'undefined') return;
    var baseRate = (typeof st.phoneSpeed === 'number' && isFinite(st.phoneSpeed) && st.phoneSpeed > 0) ? st.phoneSpeed : 1;
    var nowWall = Date.now();
    var predictedMs = lastPhonePosMs >= 0
      ? (lastPhonePaused ? lastPhonePosMs : lastPhonePosMs + (nowWall - lastPhoneWall) * lastPhoneSpeed)
      : st.phonePosMs;
    lastPhonePosMs = st.phonePosMs;
    lastPhoneWall = nowWall;
    lastPhoneSpeed = baseRate;
    lastPhonePaused = !!st.phonePaused;
    var targetMs = Math.max(0, predictedMs - subOffsetMs);
    if (!mirrorPrimed) {
      // First state after (re)load: jump straight to the phone's live
      // position instead of playing from the stale start snapshot and
      // seeking later (which discards the freshly built buffer).
      mirrorPrimed = true;
      suppressNextSeek = true;
      setTimeout(function(){ suppressNextSeek = false; }, 2500);
      try { v.currentTime = targetMs / 1000; } catch (e) {}
    }
    try {
      if (typeof h !== 'undefined' && h) {
        if (!st.audioToPhone && st.audioLangHint && h.audioTracks && h.audioTracks.length > 0) {
          var wantA = String(st.audioLangHint).toLowerCase();
          for (var ai = 0; ai < h.audioTracks.length; ai++) {
            var alang = (h.audioTracks[ai].lang || '').toLowerCase();
            if (alang && (alang === wantA || wantA.indexOf(alang) === 0)) {
              if (h.audioTrack !== ai) h.audioTrack = ai;
              break;
            }
          }
        }
        if (h.subtitleTracks && h.subtitleTracks.length > 0) {
          var si = -1;
          if (st.subtitleLangHint) {
            var wantS = String(st.subtitleLangHint).toLowerCase();
            for (var sj = 0; sj < h.subtitleTracks.length; sj++) {
              var slang = (h.subtitleTracks[sj].lang || '').toLowerCase();
              if (slang && (slang === wantS || wantS.indexOf(slang) === 0)) { si = sj; break; }
            }
          }
          if (h.subtitleTrack !== si) h.subtitleTrack = si;
        }
      }
    } catch (e) {}
    if (st.phonePaused) {
      if (!v.paused) { suppressUntil = Date.now() + 1200; v.pause(); }
      if (v.playbackRate !== baseRate) v.playbackRate = baseRate;
      return;
    }
    if (v.paused) { suppressUntil = Date.now() + 1200; var p = v.play(); if (p && p.catch) { p.catch(function(){}); } }
    if (!isFinite(v.duration)) return;
    if (v.readyState < 3) return;
    var drift = v.currentTime * 1000 - targetMs;
    if (drift > 2000 || drift < -2000) {
      suppressUntil = Date.now() + 1200;
      suppressNextSeek = true;
      setTimeout(function(){ suppressNextSeek = false; }, 2500);
      try { v.currentTime = targetMs / 1000; } catch (e) {}
      v.playbackRate = baseRate;
    } else if (drift > 120) {
      v.playbackRate = Math.max(baseRate * 0.97, baseRate * (1 - drift / 10000));
    } else if (drift < -120) {
      v.playbackRate = Math.min(baseRate * 1.03, baseRate * (1 - drift / 10000));
    } else if (v.playbackRate !== baseRate) {
      v.playbackRate = baseRate;
    }
  }
  // PC-side transport controls post back to the phone (bidirectional mirror);
  // mirror-applied changes are suppressed above so they don't echo back.
  function postControl(action, posMs, playing){
    var bodyObj = { action: action, posMs: posMs };
    if (typeof playing !== 'undefined') bodyObj.playing = playing;
    var body = JSON.stringify(bodyObj);
    fetch('/control?t=' + token, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: body }).catch(function(){});
  }
  v.addEventListener('play', function(){ postControl('pcState', 0, true); if (Date.now() > suppressUntil) postControl('play', 0); });
  v.addEventListener('pause', function(){ postControl('pcState', 0, false); if (Date.now() > suppressUntil) postControl('pause', 0); });
  v.addEventListener('seeked', function(){
    if (suppressNextSeek) { suppressNextSeek = false; return; }
    postControl('seek', Math.round(v.currentTime * 1000) + subOffsetMs);
  });
  setInterval(function(){
    fetch('/state?t=' + token).then(function(r){ return r.json(); }).then(applyMirror).catch(function(){});
  }, 500);

  setInterval(function(){
    fetch('/state?t=' + token).then(function(r){ return r.json(); }).then(function(st){
      if (typeof st.subOffsetMs !== 'undefined') subOffsetMs = st.subOffsetMs;
      if (typeof st.streamSeq !== 'undefined' && st.streamSeq !== mySeq) { location.reload(); return; }
      v.muted = !!st.audioToPhone;
      var el = document.getElementById('am');
      if (el) el.textContent = st.transcodeError ? ('Transcode failed: ' + st.transcodeError) : (st.transcodeAudioNote ? ('Audio: ' + st.transcodeAudioNote) : (st.audioToPhone ? 'Sound: phone speaker' : 'Sound: PC speaker'));
    }).catch(function(){});
  }, 2000);

  if ('__ISHLS__' === '1'){
    if (window.Hls && window.Hls.isSupported()){
      var h = new Hls({ maxBufferLength: 180, maxMaxBufferLength: 240, maxBufferSize: 268435456, backBufferLength: 120, capLevelToPlayerSize: false });
      h.loadSource('/hls/master.m3u8?t=' + token);
      h.attachMedia(v);
      h.on(Hls.Events.ERROR, function(ev, data){ if (data && data.fatal){ var el=document.getElementById('am'); if (el) el.textContent='Playback failed — try another source'; } });
      h.on(Hls.Events.MANIFEST_PARSED, function(){ seekStart(); try { if (h.levels && h.levels.length > 1) h.currentLevel = h.levels.length - 1; } catch (e) {} });
    } else {
      v.src = '/hls/master.m3u8?t=' + token;
      v.addEventListener('loadedmetadata', seekStart);
    }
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
