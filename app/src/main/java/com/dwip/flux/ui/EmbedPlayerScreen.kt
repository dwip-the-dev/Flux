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
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.OpenInNew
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
import kotlinx.coroutines.delay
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
    val latestOnMediaFound by rememberUpdatedState(onMediaFound)
    val latestOnClose by rememberUpdatedState(onClose)
    val latestOnEmbedFailed by rememberUpdatedState(onEmbedFailed)
    val failedOnce = remember(session.embedUrl) { AtomicBoolean(false) }
    var pageLoaded by remember(session.embedUrl) { mutableStateOf(false) }
    val found = remember(session.embedUrl) { AtomicBoolean(false) }
    val seenHosts = remember(session.embedUrl) { ConcurrentHashMap.newKeySet<String>() }
    val initialHost = remember(session.embedUrl) { Util.hostOf(session.embedUrl).lowercase() }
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
            EmbedLinkExtractor.isAdLikeUrl(url)
        if (blocked) return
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
        // shouldInterceptRequest runs on a background thread; the VM
        // callback must land on the main thread.
        webView?.post { latestOnMediaFound(url, merged) } ?: latestOnMediaFound(url, merged)
    }

    // JS bridge: the document-start hook (injected into EVERY frame,
    // including cross-origin player iframes the top-frame poll cannot see)
    // reports fetch/XHR/video URLs here. Runs on the JavaBridge thread, so
    // bounce to the WebView's main-thread queue before touching state.
    val bridge = remember(session.embedUrl) {
        object {
            @JavascriptInterface
            fun capture(url: String?) {
                val clean = url?.trim().orEmpty()
                if (clean.isBlank()) return
                webView?.post {
                    recordCandidate(clean)
                    if (EmbedLinkExtractor.isPlaylist(clean)) {
                        reportMedia(clean, emptyMap())
                    }
                }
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
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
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
                            Util.hostOf(url).lowercase().takeIf { h -> h.isNotBlank() }?.let(seenHosts::add)
                            recordCandidate(url)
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
                            return decideNavigation(url.orEmpty(), initialHost, seenHosts)
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            if (request?.isForMainFrame != true) return false
                            return decideNavigation(request.url?.toString().orEmpty(), initialHost, seenHosts)
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?,
                        ) {
                            // Embed CDNs frequently rotate certs/hosts; the
                            // alternative is a permanently blank player for
                            // user-picked sources. The stream is handed to
                            // the native player (strict TLS) once captured.
                            handler?.proceed()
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
                            (view.parent as? FrameLayout)?.removeView(view)
                            customViewCallback?.onCustomViewHidden()
                            customView = null
                            customViewCallback = null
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
                (0 until root.childCount)
                    .map { root.getChildAt(it) }
                    .filterIsInstance<WebView>()
                    .forEach { it.destroy() }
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
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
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
                Icon(Icons.Rounded.OpenInNew, contentDescription = "Open in browser", tint = Color.White, modifier = Modifier.size(19.dp))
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
                if (candidates.isNotEmpty()) {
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
                                if (best != null) reportMedia(best, emptyMap(), force = true)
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
                        text = "Tap play inside the player — Flux switches to the native player when the stream is detected.",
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
  function send(u) {
    try {
      if (u && window.FluxEmbedBridge) window.FluxEmbedBridge.capture(String(u));
    } catch (e) {}
  }
  var of = window.fetch;
  if (of) {
    window.fetch = function () {
      try {
        var a0 = arguments[0];
        send(a0 && a0.url ? a0.url : a0);
      } catch (e) {}
      return of.apply(this, arguments);
    };
  }
  var oo = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (m, u) {
    try { send(u); } catch (e) {}
    return oo.apply(this, arguments);
  };
  function scan() {
    try {
      var v = document.querySelector('video');
      if (v && (v.currentSrc || v.src)) send(v.currentSrc || v.src);
    } catch (e) {}
  }
  function scanHtml() {
    try {
      var html = document.documentElement ? document.documentElement.innerHTML : '';
      if (!html) return;
      var re = /https?:\/\/[^\s"'<>\\]+\.(?:m3u8|mpd|mp4|webm)(?:\?[^\s"'<>\\]*)?/gi;
      var m; var n = 0;
      while ((m = re.exec(html)) !== null && n < 8) { send(m[0]); n++; }
    } catch (e) {}
  }
  setInterval(scan, 2000);
  setInterval(scanHtml, 4000);
})();
""".trimIndent()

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
