@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.dwip.flux.data.EmbedLinkExtractor
import com.dwip.flux.data.Http
import com.dwip.flux.data.Util
import com.dwip.flux.ui.glass.LiquidGlassOrb
import com.kashif_e.backdrop.Backdrop
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app player for embed/external sources (VidSrc-style JS players, SPA
 * embeds, encrypted stream APIs — everything static extraction cannot see).
 *
 * The page's own JS runs in a WebView; two detectors watch for the real
 * stream and hand it to [onMediaFound] so playback continues in the native
 * Exo/MPV player with full Flux controls:
 *  1. network interception — playlist requests (.m3u8/.mpd) as the page's
 *     player makes them, with the request's Referer/Origin captured;
 *  2. a JS poll of the top frame's <video> element + resource timings.
 * If neither fires (capture-proof player), the WebView itself keeps playing
 * the embed fullscreen — still in-app, with an Open-in-browser escape hatch.
 *
 * Main-frame navigations are confined to the embed host and hosts the page
 * itself has already loaded subresources from, which stops ad click-throughs
 * from hijacking the screen while letting legitimate landing->player
 * redirects through.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EmbedPlayerScreen(
    session: EmbedSession,
    backdrop: Backdrop,
    onClose: () -> Unit,
    onMediaFound: (url: String, headers: Map<String, String>) -> Unit,
    onNextProvider: (() -> Unit)? = null,
    onEmbedFailed: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestOnMediaFound by rememberUpdatedState(onMediaFound)
    val latestOnClose by rememberUpdatedState(onClose)
    val latestOnEmbedFailed by rememberUpdatedState(onEmbedFailed)
    val failedOnce = remember(session.embedUrl) { AtomicBoolean(false) }
    var pageLoaded by remember(session.embedUrl) { mutableStateOf(false) }
    val found = remember(session.embedUrl) { AtomicBoolean(false) }
    val seenHosts = remember(session.embedUrl) { ConcurrentHashMap.newKeySet<String>() }
    val initialHost = remember(session.embedUrl) { Util.hostOf(session.embedUrl).lowercase() }
    var pendingPromotion by remember(session.embedUrl) { mutableStateOf<String?>(null) }
    var handoffBlocked by remember(session.embedUrl) { mutableStateOf(false) }
    var webView by remember(session.embedUrl) { mutableStateOf<WebView?>(null) }
    var customView by remember(session.embedUrl) { mutableStateOf<View?>(null) }
    var customViewCallback by remember(session.embedUrl) { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    // Every media-ish URL any detector saw (url -> isPlaylist), for the
    // manual "Play in Flux" fallback. Auto-handoff needs a playlist;
    // direct files recorded here can still be handed off on tap.
    val candidates = remember(session.embedUrl) { mutableStateMapOf<String, Boolean>() }

    fun recordCandidate(url: String) {
        if (EmbedLinkExtractor.shouldCapture(url) && url !in candidates) {
            candidates[url] = EmbedLinkExtractor.isPlaylist(url)
        }
    }

    fun reportMedia(url: String, headers: Map<String, String>, force: Boolean = false) {
        recordCandidate(url)
        // force (Accept-header playlist at intercept time, or the page's
        // own <video> element source at poll time) bypasses the extension
        // policy but never the ad/blob guards.
        val blocked = url.isBlank() || url.startsWith("blob:", ignoreCase = true) ||
            EmbedLinkExtractor.isAdLikeUrl(url) ||
            EmbedLinkExtractor.isBumperUrl(url)
        if (blocked) return
        // Never let untrusted embed JS hand a loopback/link-local/metadata
        // URL to the app's privileged OkHttp stack.
        if (!Http.isAcceptableContentUrl(url)) return
        if (!force && !EmbedLinkExtractor.shouldCapture(url)) return
        if (!force && !EmbedLinkExtractor.isPlaylist(url)) return
        if (!found.compareAndSet(false, true)) return
        // Some CDNs gate segments on cookies the page earned (clearance /
        // session); carry them into the native player when present.
        val merged = headers.toMutableMap()
        if (merged.keys.none { it.equals("Cookie", ignoreCase = true) }) {
            runCatching { CookieManager.getInstance().getCookie(url) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { merged["Cookie"] = it }
        }
        // Validate the captured URL from the native HTTP stack BEFORE closing
        // the WebView. Cloudflare-gated embed CDNs (e.g. VidSrc's
        // stellarconductornexus -> ...master.m3u8) serve 200 to the browser
        // but 403 to OkHttp; previously we closed the working WebView and
        // handed off to a native player that failed every source.
        scope.launch {
            val ok = withContext(Dispatchers.IO) { nativeCanFetch(url, merged) }
            if (ok) latestOnMediaFound(url, merged)
            else {
                handoffBlocked = true
                // Allow future captures instead of latching `found` forever.
                found.set(false)
            }
        }
    }

    // JS bridge: the document-start hook (injected into EVERY frame,
    // including cross-origin player iframes the top-frame poll cannot see)
    // reports fetch/XHR/video URLs here. Runs on the JavaBridge thread, so
    // bounce to the WebView's main-thread queue before touching state.
    val bridge = remember(session.embedUrl) {
        object {
            @JavascriptInterface
            fun capture(url: String?, frameUrl: String?) {
                val clean = url?.trim().orEmpty()
                if (clean.isBlank()) return
                webView?.post {
                    recordCandidate(clean)
                    if (EmbedLinkExtractor.isPlaylist(clean)) {
                        // The hook runs in the frame that made the request:
                        // for a cross-origin player iframe this is the REAL
                        // player page, not the top-level embed wrapper. CDNs
                        // hotlink-check that Referer/Origin.
                        val referer = frameUrl?.trim()
                            ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                            ?: session.embedUrl
                        val origin = Regex("^https?://[^/]+", RegexOption.IGNORE_CASE)
                            .find(referer)?.value.orEmpty()
                        val headers = buildMap {
                            put("Referer", referer)
                            if (origin.isNotBlank()) put("Origin", origin)
                        }
                        reportMedia(clean, headers)
                    }
                }
            }

            /**
             * Android WebView exposes JS interfaces only to the main frame, so
             * a VidSrc-style player living in a cross-origin iframe can never
             * reach the bridge. Promote that iframe to a main-frame navigation
             * (allowed once below) so the document-start hook runs where the
             * bridge exists — otherwise the WebView just keeps playing with no
             * handoff and the user is stuck in the embed player.
             */
            @JavascriptInterface
            fun promote(url: String?) {
                val clean = url?.trim().orEmpty()
                if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) return
                if (!Http.isAcceptableContentUrl(clean)) return
                webView?.post { pendingPromotion = clean }
            }
        }
    }

    BackHandler { latestOnClose() }

    // JS poll (top frame): <video>.currentSrc + resource timings. A URL
    // from the page's own <video> element is force-handed off even when it
    // is a direct file (it IS the playing element's source — an ad's mp4
    // cannot be the <video> src); resource-timing hits keep playlist-only
    // auto-handoff. The first poll also taps the player's own play button
    // once: most embeds ship autoplay=false, and JW/hls.js only fetch the
    // playlist after that tap, which is what makes capture possible.
    LaunchedEffect(session.embedUrl) {
        var clickedPlay = false
        while (!found.get()) {
            delay(3_000L)
            val view = webView ?: continue
            if (!clickedPlay) {
                clickedPlay = true
                view.evaluateJavascript(
                    "(function(){try{var sels=['.jw-display-icon-container','.jw-big-play-button'," +
                        "'.vjs-big-play-button','.jwplayer .jw-display-controls button'];" +
                        "for(var i=0;i<sels.length;i++){var b=document.querySelector(sels[i]);" +
                        "if(b){b.click();return 'clicked';}}" +
                        "var v=document.querySelector('video');if(v&&v.paused){var p=v.play();" +
                        "if(p&&p.catch)p.catch(function(){});return 'played';}return '';}" +
                        "catch(e){return '';}})()",
                    null,
                )
            }
            view.evaluateJavascript(
                "(function(){var v=document.querySelector('video');" +
                    "if(v){var s=v.currentSrc||v.src||'';" +
                    "if(s&&s.indexOf('blob:')!==0)return 'V:'+s;}" +
                    "var e=performance.getEntriesByType('resource');" +
                    "for(var i=e.length-1;i>=0;i--){var n=e[i].name;" +
                    "if(n.indexOf('m3u8')>=0||n.indexOf('/hls/')>=0||n.indexOf('playlist')>=0||n.indexOf('.mpd')>=0)return n;}" +
                    "return '';})()",
            ) { raw ->
                val text = raw?.trim()?.removeSurrounding("\"")?.replace("\\/", "/").orEmpty()
                val fromVideo = text.startsWith("V:")
                val url = if (fromVideo) text.substring(2) else text
                if (url.isNotBlank()) {
                    reportMedia(
                        url,
                        mapOf(
                            "Referer" to session.embedUrl,
                            "Origin" to Regex("^https?://[^/]+", RegexOption.IGNORE_CASE)
                                .find(session.embedUrl)?.value.orEmpty(),
                        ),
                        force = fromVideo,
                    )
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val root = FrameLayout(ctx)
                val wv = WebView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    keepScreenOn = true
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    settings.userAgentString = Http.UA
                    settings.mixedContentMode = if (session.embedUrl.startsWith("https://", true)) {
                        WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    } else {
                        WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    }
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false

                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            url?.let { Util.hostOf(it).lowercase().takeIf { h -> h.isNotBlank() }?.let(seenHosts::add) }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            pageLoaded = true
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? {
                            val url = request?.url?.toString().orEmpty()
                            // Subresource/iframe hosts must never become
                            // navigable: an ad iframe could otherwise add its
                            // own host and then top-navigate to a phishing page.
                            view?.post { recordCandidate(url) }
                            // Playlists only at intercept time: direct files
                            // are confirmed via the <video> poll so an ad's
                            // mp4 cannot win the race. Returning null lets
                            // the page keep loading/playing regardless.
                            // Extensionless master playlists (JW/hls.js) are
                            // recognized by their mpegurl/dash Accept header.
                            val reqHeaders = request?.requestHeaders.orEmpty()
                            val accept = reqHeaders.entries
                                .firstOrNull { it.key.equals("Accept", true) }?.value
                            if (EmbedLinkExtractor.shouldCapture(url) &&
                                EmbedLinkExtractor.isPlaylistRequest(url, accept)
                            ) {
                                val headers = reqHeaders.filterKeys { key ->
                                    key.equals("Referer", true) || key.equals("Origin", true) ||
                                        key.equals("User-Agent", true)
                                }
                                view?.post {
                                    reportMedia(
                                        url,
                                        headers,
                                        force = !EmbedLinkExtractor.isPlaylist(url),
                                    )
                                }
                            }
                            return null
                        }

                        @Deprecated("Deprecated in Java")
                        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                            val target = url.orEmpty()
                            if (pendingPromotion == target) {
                                pendingPromotion = null
                                return false
                            }
                            return decideNavigation(target, initialHost, seenHosts)
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            if (request?.isForMainFrame != true) return false
                            val target = request.url?.toString().orEmpty()
                            if (pendingPromotion == target) {
                                pendingPromotion = null
                                return false
                            }
                            return decideNavigation(target, initialHost, seenHosts)
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?,
                        ) {
                            handler?.cancel()
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: android.webkit.WebResourceError?,
                        ) {
                            // Main-frame failure (dead provider): advance to
                            // the next queued embed instead of a blank page.
                            if (request?.isForMainFrame == true &&
                                failedOnce.compareAndSet(false, true)
                            ) {
                                view?.post { latestOnEmbedFailed() }
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: android.webkit.WebResourceResponse?,
                        ) {
                            if (request?.isForMainFrame == true &&
                                (errorResponse?.statusCode ?: 0) >= 400 &&
                                failedOnce.compareAndSet(false, true)
                            ) {
                                view?.post { latestOnEmbedFailed() }
                            }
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (customView != null) {
                                callback?.onCustomViewHidden()
                                return
                            }
                            customView = view
                            customViewCallback = callback
                            if (view != null && view.parent !is FrameLayout) {
                                root.addView(
                                    view,
                                    FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    ),
                                )
                            }
                            view?.systemUiVisibility =
                                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        }

                        override fun onHideCustomView() {
                            val view = customView ?: return
                            (view.parent as? android.view.ViewGroup)?.removeView(view)
                            customViewCallback?.onCustomViewHidden()
                            customView = null
                            customViewCallback = null
                            root.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
                        }
                    }
                }
                root.addView(wv)
                webView = wv
                // Capture hook in every frame (cross-origin player iframes
                // included): wrap fetch/XHR before page scripts run and
                // report media URLs over the JS bridge. Best-effort on
                // very old WebViews (document-start needs a new-enough
                // WebView; the intercept + poll detectors still apply).
                wv.addJavascriptInterface(bridge, "FluxEmbedBridge")
                runCatching {
                    WebViewCompat.addDocumentStartJavaScript(wv, EMBED_HOOK_JS, setOf("*"))
                }
                val loadHeaders = session.headers.filterKeys { key ->
                    key.equals("Referer", true) || key.equals("User-Agent", true)
                }
                wv.loadUrl(session.embedUrl, loadHeaders)
                root
            },
            onRelease = { root ->
                val webViews = (0 until root.childCount)
                    .map { root.getChildAt(it) }
                    .filterIsInstance<WebView>()
                root.removeAllViews()
                webViews.forEach { wv ->
                    runCatching { wv.stopLoading() }
                    runCatching { wv.destroy() }
                }
            },
        )

        if (!pageLoaded && customView == null) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).size(36.dp),
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(14.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            LiquidGlassOrb(onClick = { latestOnClose() }, backdrop = backdrop, size = 44.dp) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
            }
            if (session.fallbackEmbeds.isNotEmpty() && onNextProvider != null) {
                LiquidGlassOrb(
                    onClick = { onNextProvider.invoke() },
                    backdrop = backdrop,
                    size = 44.dp,
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next provider", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            LiquidGlassOrb(
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(session.embedUrl))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                backdrop = backdrop,
                size = 44.dp,
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open in browser", tint = Color.White, modifier = Modifier.size(19.dp))
            }
        }

        if (customView == null) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (candidates.isNotEmpty() && !handoffBlocked) {
                    // A stream was observed but auto-handoff criteria were
                    // not met (extensionless playlist, direct file, …):
                    // let the user send the best candidate to the native
                    // player explicitly while the WebView keeps playing.
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White)
                            .clickable {
                                val best = candidates.entries
                                    .firstOrNull { it.value }
                                    ?.key ?: candidates.keys.firstOrNull()
                                if (best != null) {
                                    val origin = Regex("^https?://[^/]+", RegexOption.IGNORE_CASE)
                                        .find(session.embedUrl)?.value.orEmpty()
                                    reportMedia(
                                        best,
                                        buildMap {
                                            put("Referer", session.embedUrl)
                                            if (origin.isNotBlank()) put("Origin", origin)
                                        },
                                        force = true,
                                    )
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 11.dp),
                    ) {
                        Text(
                            text = "▶  Play in Flux player",
                            color = Color.Black,
                            style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = if (handoffBlocked) {
                            "This stream host blocks Flux's native player — playing here instead."
                        } else {
                            "Tap play inside the player — Flux switches to the native player when the stream is detected."
                        },
                        color = Color.White,
                        style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    DisposableEffect(session.embedUrl) {
        onDispose {
            customViewCallback?.onCustomViewHidden()
            customView = null
            customViewCallback = null
            // Silence callbacks first; AndroidView.onRelease owns destroy()
            // so the WebView is torn down exactly once.
            webView?.let { view ->
                runCatching { view.stopLoading() }
                runCatching { view.removeJavascriptInterface("FluxEmbedBridge") }
                runCatching { view.evaluateJavascript("window.__fluxEmbedGone = true;", null) }
                runCatching { view.webChromeClient = null }
                runCatching { view.webViewClient = WebViewClient() }
            }
            webView = null
        }
    }
}

/**
 * Document-start hook injected into EVERY frame (top page + cross-origin
 * player iframes): wraps fetch/XHR before page scripts run and reports
 * media-ish URLs to the FluxEmbedBridge. Also polls each frame's <video>
 * element (currentSrc is a blob: URL under MSE, so those reports are
 * filtered out app-side; the fetch/XHR reports are the useful ones).
 * The bridge name in quotes: Kotlin raw-string interpolation is avoided by
 * keeping the script free of `$` sequences (regex-free, string concat only).
 */
private val EMBED_HOOK_JS = """
(function () {
  if (window.__fluxEmbedHook) return;
  window.__fluxEmbedHook = true;
  var found = false;
  function post(kind, url) {
    try {
      if (!window.FluxEmbedBridge) return;
      if (kind === 'p') window.FluxEmbedBridge.promote(String(url));
      else window.FluxEmbedBridge.capture(String(url), String(location.href));
    } catch (e) {}
  }
  function isHttp(u) {
    return typeof u === 'string' && /^https?:\/\//i.test(u);
  }
  var SKIP_RE = /\.(jpe?g|png|gif|webp|svg|ico|css|woff2?|js|vtt|srt|ts|m4s|aac)($|\?)/i;
  var VIDEO_RE = /\.(m3u8|mpd|mp4|webm|mkv)($|\?)/i;
  var HINT_RE = /m3u8|mpegurl|\.mpd($|\?)/i;
  var AD_RE = /doubleclick|googlesyndication|googleadservices|preroll|adservice|adsterra|exoclick|popads/i;
  function looksLikeStream(u) {
    return VIDEO_RE.test(u) || HINT_RE.test(u) || /\/hls\//i.test(u) || /playlist/i.test(u);
  }
  function emit(u, source) {
    if (found || !isHttp(u) || SKIP_RE.test(u) || AD_RE.test(u) || !looksLikeStream(u)) return;
    found = true;
    post('c', u);
  }
  function inspect(text, base) {
    if (found || !text || typeof text !== 'string') return;
    if (text.indexOf('#EXTM3U') >= 0) { emit(base, 'm3u-body'); return; }
    var n = 0, m;
    var re = /https?:\/\/[^"'<>\s\\]+?\.(?:m3u8|mpd|mp4|webm|mkv)(?:\?[^"'<>\s\\]*)?/gi;
    while ((m = re.exec(text)) !== null && n < 6) {
      emit(m[0].replace(/\\\//g, '/'), 'body'); n++;
    }
    // VidLink / Vidstack / JW hand the real stream inside a JSON response
    // (playlist, url, file, source, hls) instead of on the request URL.
    var fre = /"(?:playlist|url|file|source|hls|link|src)"\s*:\s*"([^"]+)"/gi;
    while (!found && (m = fre.exec(text)) !== null && n < 10) {
      var ju = String(m[1]).replace(/\\\//g, '/').replace(/\\u002F/gi, '/');
      n++;
      if (!isHttp(ju) || AD_RE.test(ju)) continue;
      if (looksLikeStream(ju)) { emit(ju, 'json'); continue; }
      // VidSrc-style APIs return {"src":"https://player/embed/..."} — a
      // player page, not a stream. Promote it to the main frame so the
      // document-start hook can catch the real playlist there.
      post('p', ju);
    }
  }

  // XHR / fetch: inspect BOTH the request URL and the response body.
  var oo = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function () {
    this.addEventListener('load', function () {
      try {
        var ru = this.responseURL || '';
        emit(ru, 'xhr');
        inspect(typeof this.responseText === 'string' ? this.responseText : '', ru);
      } catch (e) {}
    });
    return oo.apply(this, arguments);
  };
  var of = window.fetch;
  if (of) {
    window.fetch = function () {
      var a0 = arguments[0];
      var reqUrl = typeof a0 === 'string' ? a0 : (a0 && a0.url);
      return of.apply(this, arguments).then(function (res) {
        try {
          var finalUrl = (res && res.url) || reqUrl || '';
          emit(finalUrl, 'fetch');
          if (!found && res && res.clone && res.text) {
            res.clone().text().then(function (t) { inspect(t, finalUrl); }).catch(function () {});
          }
        } catch (e) {}
        return res;
      });
    };
  }

  // <video>.src setter / setAttribute (MSE blob URLs are filtered app-side).
  try {
    var mp = window.HTMLMediaElement && window.HTMLMediaElement.prototype;
    if (mp) {
      var d = Object.getOwnPropertyDescriptor(mp, 'src');
      if (d && d.set) {
        Object.defineProperty(mp, 'src', {
          configurable: true, enumerable: d.enumerable,
          get: function () { return d.get.call(this); },
          set: function (v) { emit(String(v || ''), 'video.src'); d.set.call(this, v); },
        });
      }
      var sa = mp.setAttribute;
      mp.setAttribute = function (name, value) {
        if (String(name).toLowerCase() === 'src') emit(String(value || ''), 'video.attr');
        return sa.apply(this, arguments);
      };
    }
  } catch (e) {}

  // ScreenScape/video.js sets player.src([{src,type}]) instead of <video>.src;
  // the MIME tells us an extensionless URL is really HLS/MP4.
  function hookVideoJs() {
    try {
      var vjs = window.videojs;
      if (!vjs || vjs.__fluxVjsHooked) return;
      var P = vjs.getComponent && vjs.getComponent('Player');
      if (!P || !P.prototype || typeof P.prototype.src !== 'function') return;
      vjs.__fluxVjsHooked = true;
      var orig = P.prototype.src;
      P.prototype.src = function (s) {
        var list = Array.isArray(s) ? s : [s];
        for (var i = 0; i < list.length; i++) {
          var it = list[i];
          var u = typeof it === 'string' ? it : (it && (it.src || it.url));
          var mime = (it && typeof it === 'object') ? String(it.type || '') : '';
          if (!u) continue;
          emit(String(u), 'videojs.src');
          if (!found && isHttp(String(u)) && !SKIP_RE.test(String(u)) && /mpegurl|m3u8|mp4|dash|mpd/i.test(mime)) {
            found = true;
            post('c', String(u));
          }
        }
        return orig.apply(this, arguments);
      };
    } catch (e) {}
  }

  // Cross-origin iframes cannot reach the JS bridge. Promote the real player
  // iframe to a main-frame navigation so the hook + bridge work there.
  var PLAYER_RE = /\/embed|\/player|\/watch|\/tv\/|\/movie\/|nxsha|videasy|vidfast|vidsrc|cinesrc|screenscape|vidlink|jwplayer/i;
  function promoteIframe() {
    if (found) return;
    var count = 0;
    try { count = parseInt(window.name, 10) || 0; } catch (e) {}
    if (count >= 3) return;
    var frames = document.querySelectorAll('iframe');
    var best = null, bestScore = 0;
    for (var i = 0; i < frames.length; i++) {
      var f = frames[i];
      var src = f.src || f.getAttribute('src') || '';
      if (!src || src === 'about:blank') continue;
      try { src = new URL(src, location.href).href; } catch (e) { continue; }
      var score = PLAYER_RE.test(src) ? 10 : 0;
      var area = (f.offsetWidth || 0) * (f.offsetHeight || 0);
      if (area > 40000) score += 2;
      if (score > bestScore) { bestScore = score; best = src; }
    }
    if (best && bestScore >= 10 && best !== location.href) {
      count++;
      try { window.name = String(count); } catch (e) {}
      post('p', best);
    }
  }

  function tapPlay() {
    if (found) return;
    var sels = ['.jw-display-icon-container', '.jw-big-play-button', '.vjs-big-play-button',
      '.jwplayer .jw-display-controls button', 'button[aria-label="Play"]'];
    for (var i = 0; i < sels.length; i++) {
      var b = document.querySelector(sels[i]);
      if (b) { try { b.click(); } catch (e) {} return; }
    }
    var v = document.querySelector('video');
    if (v && v.paused) { var p = v.play(); if (p && p.catch) p.catch(function () {}); }
    try {
      if (window.videojs && typeof window.videojs.getPlayers === 'function') {
        var players = window.videojs.getPlayers();
        for (var k in players) { if (players[k] && players[k].play) players[k].play(); }
      }
    } catch (e) {}
    try { if (typeof window.jwplayer === 'function') { var jw = window.jwplayer(); if (jw && jw.play) jw.play(); } } catch (e) {}
  }

  hookVideoJs();
  setTimeout(function () { tapPlay(); promoteIframe(); }, 2500);
  setInterval(function () {
    if (found) return;
    hookVideoJs();
    tapPlay();
    promoteIframe();
  }, 3000);
})();
""".trimIndent()

/**
 * Probes a captured stream with the same OkHttp stack the native player uses,
 * carrying the WebView's Referer/Origin/Cookie. Returns false on non-2xx or
 * an invalid playlist body so the WebView can keep playing instead of
 * handing off to a native player that would fail.
 */
private fun nativeCanFetch(url: String, headers: Map<String, String>): Boolean {
    if (!Http.isAcceptableContentUrl(url)) return false
    val builder = Request.Builder().url(url).header("User-Agent", Http.UA)
    headers.forEach { (name, value) ->
        if (Http.isValidHeader(name, value)) builder.header(name, value)
    }
    val client = Http.playerClient.newBuilder()
        .callTimeout(6, TimeUnit.SECONDS)
        .build()
    return runCatching {
        client.newCall(builder.build()).execute().use { res ->
            if (res.code !in 200..299) return false
            if (!EmbedLinkExtractor.isPlaylist(url)) return true
            val buf = okio.Buffer()
            res.body?.source()?.read(buf, 8192L)
            val head = runCatching { buf.readUtf8() }.getOrDefault("")
            head.contains("#EXTM3U", true) || head.contains("#EXTINF", true) ||
                head.contains("<MPD", true)
        }
    }.getOrDefault(false)
}

/**
 * Main-frame navigation policy for the embed player: allow http(s) only,
 * and only to the embed's own host (or a subdomain) or a host the page has
 * already loaded subresources from (its landing->player redirect targets).
 * Everything else — ad click-throughs, intent:// schemes, popunder hosts —
 * is blocked.
 */
internal fun decideNavigation(
    url: String,
    initialHost: String,
    seenHosts: Set<String>,
): Boolean {
    val trimmed = url.trim()
    if (trimmed.isBlank() || trimmed.equals("about:blank", true)) return false
    val scheme = trimmed.substringBefore("://", "").lowercase()
    if (scheme != "http" && scheme != "https") return true
    val host = Util.hostOf(trimmed).lowercase()
    if (host.isBlank()) return true
    if (host == initialHost) return false
    if (initialHost.isNotBlank() && host.endsWith(".$initialHost")) return false
    if (host in seenHosts) return false
    return true
}
