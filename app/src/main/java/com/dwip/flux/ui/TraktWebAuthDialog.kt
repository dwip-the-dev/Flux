@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.dwip.flux.data.TraktClient
import com.dwip.flux.data.TraktTokenPoll
import kotlinx.coroutines.launch
import java.net.URLEncoder

/**
 * 1-Tap Trakt Sign-In Sheet: lets normal users log into `app.trakt.tv` cleanly without manually
 * registering developer API keys. Automatically captures either the SPA Bearer + API key from
 * `api.trakt.tv` requests / storage OR seamlessly automates Trakt OAuth app authorization.
 */
/**
 * Only https Trakt hosts may load in the Trakt auth WebView or call the JS
 * bridge. Plain http is rejected even for a Trakt hostname: a downgrade
 * page must never be able to feed tokens/credentials to the bridge. Every
 * page this dialog loads itself (trakt.tv/login, oauth pages, SPA API
 * calls) is https, so the SPA capture and OAuth provisioning flows are
 * unaffected. Pure string parsing (no Android Uri) so it is unit-testable.
 */
internal fun isTraktHost(url: String?): Boolean {
    val host = traktHttpsHost(url) ?: return false
    return host == "trakt.tv" || host == "www.trakt.tv" || host == "app.trakt.tv" || host == "api.trakt.tv"
}

private fun traktHttpsHost(url: String?): String? {
    val trimmed = url?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return null
    if (!trimmed.substring(0, schemeEnd).equals("https", ignoreCase = true)) return null
    val authority = trimmed.substring(schemeEnd + 3)
        .takeWhile { it != '/' && it != '?' && it != '#' }
    // Strip userinfo (https://trakt.tv@evil.example/) before the host check.
    val hostPort = authority.substringAfterLast('@')
    if (hostPort.startsWith("[")) return null // IP-literal hosts never match anyway.
    return hostPort.substringBefore(':').trim().lowercase().takeIf { it.isNotBlank() }
}

/**
 * Sanity bound for values arriving over the JS bridge (`FluxTraktBridge`).
 * Any script running in any frame of a Trakt page can call the bridge (the
 * interface carries no frame-origin information), and malformed calls pass
 * null for missing/non-string arguments — Kotlin's non-null parameters would
 * throw inside the bridge invocation. Tokens/client IDs/codes here are short
 * opaque strings, so anything blank, oversized, or containing whitespace or
 * control characters is rejected before it can reach a state write, a token
 * exchange, or a `loadUrl` (huge values also risk binder transaction limits
 * on the WebView IPC path). Returns the trimmed value or null.
 */
internal fun sanitizeBridgeToken(raw: String?, maxLength: Int = 512): String? {
    val value = raw?.trim() ?: return null
    if (value.isBlank() || value.length > maxLength) return null
    if (value.any { it.isWhitespace() || it.isISOControl() }) return null
    return value
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TraktWebAuthDialog(
    onSuccess: (clientId: String, clientSecret: String, accessToken: String, refreshToken: String, username: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var statusLabel by remember { mutableStateOf("Sign in with your Trakt account") }
    var busyProvisioning by remember { mutableStateOf(false) }
    var capturedDone by remember { mutableStateOf(false) }
    var authCaptureStarted by remember { mutableStateOf(false) }
    var provisioningAttempted by remember { mutableStateOf(false) }
    // Set in DisposableEffect before teardown: bridge calls, evaluateJavascript
    // callbacks and the postDelayed provisioning watchdog must all go quiet
    // once the WebView is being destroyed instead of touching it (or writing
    // snapshot state of a disposed composition) afterwards.
    var webViewDisposed by remember { mutableStateOf(false) }

    var savedAppClientId by remember { mutableStateOf("") }
    var savedAppSecret by remember { mutableStateOf("") }
    var traktWebView by remember { mutableStateOf<WebView?>(null) }

    fun finishWithToken(cid: String, secret: String, access: String, refresh: String, user: String?) {
        if (capturedDone || webViewDisposed) return
        capturedDone = true
        onSuccess(cid, secret, access, refresh, user)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF111114))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Connect Trakt.tv",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (busyProvisioning) {
                        CircularProgressIndicator(color = Color(0xFFE50914), strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                    }
                    Text(statusLabel, style = MaterialTheme.typography.labelSmall, color = Color(0xFFB0B3BE))
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            AndroidView(
                factory = { ctx ->
                    CookieManager.getInstance().setAcceptCookie(true)
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setBackgroundColor(android.graphics.Color.BLACK)
                        traktWebView = this
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // This WebView only ever loads https Trakt pages that
                        // must never reach device files/content providers or
                        // spawn windows: pin those defaults off explicitly.
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.allowFileAccessFromFileURLs = false
                        settings.allowUniversalAccessFromFileURLs = false
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.setSupportMultipleWindows(false)
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

                        val bridge = object {
                            // Shared capture path for the header hooks and the
                            // localStorage scan. [refreshToken] is only ever non-blank
                            // when the SPA stored-token blob that yielded the access
                            // token also carried a refresh_token (see the scan below);
                            // header captures (XHR/fetch/interception) have no refresh
                            // token anywhere — API requests carry only the Bearer and
                            // api-key headers — so they pass "". No endpoint is called
                            // to mint one. Note: a blank refresh is passed through to
                            // the VM as-is; it cannot signal "clear any previously
                            // stored refresh token" (FluxViewModel keeps the old one).
                            private fun captureSession(apiKey: String, bearer: String, refreshToken: String) {
                                if (apiKey.isBlank() || bearer.isBlank() || capturedDone || webViewDisposed) return
                                post {
                                    if (webViewDisposed) return@post
                                    // The XHR/fetch hooks and request interception fire
                                    // onAuthHeaders for every SPA API call; claim the
                                    // capture once so we don't fan out duplicate
                                    // fetchUsername launches while the first is in flight
                                    // (capturedDone is only set when it finishes).
                                    if (!capturedDone && !authCaptureStarted) {
                                        authCaptureStarted = true
                                        busyProvisioning = true
                                        statusLabel = "Captured Trakt session! Syncing library…"
                                        scope.launch {
                                            val uname = TraktClient.fetchUsername(apiKey, bearer)
                                            finishWithToken(apiKey, "", bearer, refreshToken.trim(), uname)
                                        }
                                    }
                                }
                            }

                            // Parameters are nullable: JS can pass null/missing
                            // arguments, which must not throw inside the bridge.
                            @JavascriptInterface
                            fun onAuthHeaders(apiKey: String?, bearer: String?) {
                                // Bridge is callable by JS in any frame: only trust Trakt pages.
                                if (webViewDisposed || !isTraktHost(traktWebView?.url)) return
                                val cleanKey = sanitizeBridgeToken(apiKey) ?: return
                                val cleanBearer = sanitizeBridgeToken(bearer) ?: return
                                captureSession(cleanKey, cleanBearer, "")
                            }

                            @JavascriptInterface
                            fun onAuthHeadersWithRefresh(apiKey: String?, bearer: String?, refreshToken: String?) {
                                if (webViewDisposed || !isTraktHost(traktWebView?.url)) return
                                val cleanKey = sanitizeBridgeToken(apiKey) ?: return
                                val cleanBearer = sanitizeBridgeToken(bearer) ?: return
                                captureSession(cleanKey, cleanBearer, sanitizeBridgeToken(refreshToken) ?: "")
                            }

                            @JavascriptInterface
                            fun onAppCredsFound(cid: String?, secret: String?) {
                                if (webViewDisposed || !isTraktHost(traktWebView?.url)) return
                                val cleanCid = sanitizeBridgeToken(cid, 256) ?: return
                                val cleanSecret = sanitizeBridgeToken(secret, 256) ?: return
                                if (!capturedDone) {
                                    savedAppClientId = cleanCid
                                    savedAppSecret = cleanSecret
                                    post {
                                        if (webViewDisposed) return@post
                                        busyProvisioning = true
                                        statusLabel = "Tap Authorize on Trakt to finish…"
                                        loadUrl(
                                            "https://trakt.tv/oauth/authorize?response_type=code&client_id=${URLEncoder.encode(cleanCid, "UTF-8")}&redirect_uri=urn%3Aietf%3Awg%3Aoauth%3A2.0%3Aoob",
                                        )
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun onOobCode(code: String?) {
                                if (webViewDisposed || !isTraktHost(traktWebView?.url)) return
                                val cleanCode = sanitizeBridgeToken(code, 256) ?: return
                                val cid = savedAppClientId
                                val sec = savedAppSecret
                                if (cleanCode.length >= 6 && cid.isNotBlank() && !capturedDone) {
                                    post {
                                        if (webViewDisposed) return@post
                                        busyProvisioning = true
                                        statusLabel = "Completing sign-in…"
                                        scope.launch {
                                            when (val tok = TraktClient.exchangeAuthorizationCode(
                                                cid, sec, cleanCode,
                                                redirectUri = "urn:ietf:wg:oauth:2.0:oob",
                                            )) {
                                                is TraktTokenPoll.Success -> {
                                                    finishWithToken(cid, sec, tok.accessToken, tok.refreshToken, tok.username)
                                                }
                                                else -> {
                                                    busyProvisioning = false
                                                    statusLabel = "Could not verify Trakt code; retry Authorize."
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            @JavascriptInterface
                            fun onProvisioningFailed() {
                                if (webViewDisposed || !isTraktHost(traktWebView?.url)) return
                                post {
                                    if (!capturedDone && !webViewDisposed) {
                                        busyProvisioning = false
                                        statusLabel = "Couldn't auto-configure Trakt. Close this and use Advanced (manual) device pairing in Settings."
                                    }
                                }
                            }
                        }
                        addJavascriptInterface(bridge, "FluxTraktBridge")

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                return if (isTraktHost(target)) {
                                    false
                                } else {
                                    // Block any navigation/redirect away from Trakt hosts.
                                    view?.stopLoading()
                                    true
                                }
                            }

                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                if (isTraktHost(reqUrl) && reqUrl.contains("api.trakt.tv", true)) {
                                    val hdrs = request?.requestHeaders.orEmpty()
                                    val apiKey = hdrs.entries.firstOrNull { it.key.equals("trakt-api-key", true) }?.value.orEmpty()
                                    val auth = hdrs.entries.firstOrNull { it.key.equals("authorization", true) }?.value.orEmpty()
                                    if (apiKey.isNotBlank() && auth.startsWith("Bearer ", true)) {
                                        bridge.onAuthHeaders(apiKey, auth.substringAfter(" ").trim())
                                    }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (webViewDisposed) return
                                val cur = url.orEmpty()
                                if (!isTraktHost(cur)) {
                                    view?.removeJavascriptInterface("FluxTraktBridge")
                                    return
                                }
                                // Re-register in case a previous non-Trakt page (above)
                                // removed it: removal is permanent for this WebView.
                                view?.addJavascriptInterface(bridge, "FluxTraktBridge")
                                // Inject XHR/fetch & localStorage hook on all Trakt pages
                                view?.evaluateJavascript(
                                    """
                                    (function(){
                                      try {
                                        if (!window.__fluxHooked) {
                                          window.__fluxHooked = true;
                                          var origSet = XMLHttpRequest.prototype.setRequestHeader;
                                          XMLHttpRequest.prototype.setRequestHeader = function(k, v) {
                                            if (k.toLowerCase() === 'authorization' && v.toLowerCase().indexOf('bearer ') === 0) this.__bearer = v.slice(7).trim();
                                            if (k.toLowerCase() === 'trakt-api-key') this.__key = v.trim();
                                            if (this.__bearer && this.__key && window.FluxTraktBridge) window.FluxTraktBridge.onAuthHeaders(this.__key, this.__bearer);
                                            return origSet.apply(this, arguments);
                                          };
                                          var origFetch = window.fetch;
                                          window.fetch = function(input, init) {
                                            try {
                                              var hdrs = null;
                                              try {
                                                if (init && init.headers) {
                                                  if (init.headers.forEach) { hdrs = {}; init.headers.forEach(function(v, k) { hdrs[k] = v; }); }
                                                  else hdrs = init.headers;
                                                } else if (input && input.headers && input.headers.forEach) {
                                                  hdrs = {}; input.headers.forEach(function(v, k) { hdrs[k] = v; });
                                                }
                                              } catch(e2) {}
                                              var auth = (hdrs && (hdrs['Authorization'] || hdrs['authorization'])) || '';
                                              var key = (hdrs && (hdrs['trakt-api-key'] || hdrs['Trakt-Api-Key'])) || '';
                                              if (auth.indexOf('Bearer ') === 0 && key && window.FluxTraktBridge) {
                                                window.FluxTraktBridge.onAuthHeaders(key, auth.slice(7).trim());
                                              }
                                            } catch(e){}
                                            return origFetch.apply(this, arguments);
                                          };
                                        }
                                        // Inspect storage for Trakt SPA token (any key shape).
                                        // A refresh token is only taken from the same stored
                                        // blob that yielded the access token + client id
                                        // (refresh_token fields of a stored OAuth token
                                        // response); nothing else is probed — no other
                                        // storage, cookies, or endpoints — and the header
                                        // hooks above never see one.
                                        for (var i = 0; i < localStorage.length; i++) {
                                          var k = localStorage.key(i);
                                          var val = localStorage.getItem(k) || '';
                                          if (val.indexOf('access') < 0) continue;
                                          try {
                                            var parsed = JSON.parse(val);
                                            var tok = parsed.access_token || parsed.accessToken || (parsed.auth && (parsed.auth.access_token || parsed.auth.accessToken)) || '';
                                            var ref = parsed.refresh_token || parsed.refreshToken || (parsed.auth && (parsed.auth.refresh_token || parsed.auth.refreshToken)) || '';
                                            var cid = parsed.client_id || parsed.clientId || parsed.api_key || parsed.apiKey || '';
                                            if (tok && cid && ref && window.FluxTraktBridge && window.FluxTraktBridge.onAuthHeadersWithRefresh) window.FluxTraktBridge.onAuthHeadersWithRefresh(cid, tok, ref);
                                            else if (tok && cid && window.FluxTraktBridge) window.FluxTraktBridge.onAuthHeaders(cid, tok);
                                          } catch(e){}
                                        }
                                      } catch(e) {}
                                    })();
                                    """.trimIndent(),
                                    null,
                                )

                                // Fallback step 1: only provision an OAuth app once the
                                // page itself proves we're logged in (avatar/logout
                                // markers) — URL substrings false-positive on the
                                // logged-out marketing/app shells and loop forever.
                                val landingCandidate = (
                                    (cur.startsWith("https://app.trakt.tv") && !cur.contains("login") && !cur.contains("sign_in") && !cur.contains("auth")) ||
                                        cur.contains("trakt.tv/dashboard") ||
                                        cur.contains("trakt.tv/users/")
                                    ) && !cur.contains("/oauth")
                                if (landingCandidate && !capturedDone && !provisioningAttempted) {
                                    view?.evaluateJavascript(
                                        """
                                        (function(){
                                          try {
                                            var t = document.body ? document.body.innerText : '';
                                            var hasAvatar = !!document.querySelector('img.avatar,[class*=avatar],[data-avatar]');
                                            var hasLogout = /log ?out|sign ?out/i.test(t);
                                            return (hasLogout || hasAvatar) ? 'in' : 'out';
                                          } catch(e) { return 'out'; }
                                        })();
                                        """.trimIndent(),
                                    ) { result ->
                                        if (webViewDisposed) return@evaluateJavascript
                                        val loggedIn = result?.trim()?.trim('"') == "in"
                                        if (loggedIn && !capturedDone && !provisioningAttempted) {
                                            provisioningAttempted = true
                                            busyProvisioning = true
                                            statusLabel = "Configuring secure Flux Trakt connection…"
                                            view.loadUrl("https://trakt.tv/oauth/applications")
                                            view.postDelayed({
                                                // Only fail if still stuck on the applications
                                                // pages; a successful jump to the authorize
                                                // page must not be overwritten 20s later.
                                                // (Purged on dispose via
                                                // removeCallbacksAndMessages; the disposed
                                                // check covers any already-running pass.)
                                                if (!webViewDisposed && !capturedDone && traktWebView?.url?.contains("/oauth/applications") == true) {
                                                    busyProvisioning = false
                                                    statusLabel = "Couldn't auto-configure Trakt. Close this and use Advanced (manual) device pairing in Settings."
                                                }
                                            }, 20_000L)
                                        } else if (!loggedIn && !capturedDone) {
                                            busyProvisioning = false
                                            statusLabel = "Log in to Trakt above — you'll be connected automatically once done."
                                        }
                                    }
                                } else if (cur.endsWith("/oauth/applications") || cur.contains("/oauth/applications/")) {
                                    view?.evaluateJavascript(
                                        """
                                        (function(){
                                          var txt = document.body ? document.body.innerText : '';
                                          var cidMatch = txt.match(/Client ID[:\s]*([a-f0-9]{40,80})/i);
                                          var secMatch = txt.match(/Client Secret[:\s]*([a-f0-9]{40,80})/i);
                                          if (cidMatch && secMatch && window.FluxTraktBridge) {
                                            window.FluxTraktBridge.onAppCredsFound(cidMatch[1], secMatch[1]);
                                            return;
                                          }
                                          var firstApp = document.querySelector('a[href*="/oauth/applications/"]');
                                          if (firstApp && firstApp.getAttribute('href').match(/applications\/\d+/)) {
                                            firstApp.click();
                                            return;
                                          }
                                          var nameInput = document.querySelector('#doorkeeper_application_name, input[name*="name"]');
                                          var redirInput = document.querySelector('#doorkeeper_application_redirect_uri, input[name*="redirect_uri"]');
                                          var form = nameInput && nameInput.closest('form');
                                          if (nameInput && redirInput && form) {
                                            nameInput.value = 'Flux Stream';
                                            redirInput.value = 'urn:ietf:wg:oauth:2.0:oob';
                                            form.submit();
                                          } else if (document.querySelector('a[href="/oauth/applications/new"]')) {
                                            window.location.href = 'https://trakt.tv/oauth/applications/new';
                                          } else if (window.FluxTraktBridge) {
                                            window.FluxTraktBridge.onProvisioningFailed();
                                          }
                                        })();
                                        """.trimIndent(),
                                        null,
                                    )
                                } else if (cur.contains("/oauth/authorize/native") || cur.contains("/oauth/authorize/")) {
                                    view?.evaluateJavascript(
                                        """
                                        (function(){
                                          var codeEl = document.querySelector('#authorization_code, code, .authorization-code');
                                          var txt = (codeEl && codeEl.innerText) || (document.body && document.body.innerText) || '';
                                          var m = txt.match(/\b([a-f0-9]{8,64})\b/i);
                                          if (m && window.FluxTraktBridge) window.FluxTraktBridge.onOobCode(m[1]);
                                        })();
                                        """.trimIndent(),
                                        null,
                                    )
                                }
                            }
                        }

                        loadUrl("https://trakt.tv/login")
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Actually destroy the WebView on dispose (previously leaked per open).
        // Each step is isolated so one failure cannot skip destroy(), the view
        // is detached from its parent before destroy() (required teardown),
        // and pending view callbacks (evaluateJavascript results are dropped
        // with the bridge/client, postDelayed watchdog) are purged first.
        DisposableEffect(Unit) {
            onDispose {
                webViewDisposed = true
                traktWebView?.let { wv ->
                    try {
                        runCatching { wv.stopLoading() }
                        // No purge-all on View (removeCallbacksAndMessages is a
                        // Handler API); destroy() below detaches the view.
                        runCatching { wv.removeJavascriptInterface("FluxTraktBridge") }
                        runCatching { wv.webViewClient = WebViewClient() }
                        runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
                        runCatching { wv.clearHistory() }
                        runCatching { wv.loadUrl("about:blank") }
                    } finally {
                        runCatching { wv.destroy() }
                    }
                }
                traktWebView = null
            }
        }
    }
}
