@file:Suppress("DEPRECATION")

package com.dwip.flux.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.dwip.flux.data.SimklAndListsClient

/**
 * Only https simkl.com hosts may load in the Simkl auth WebView. Pure string
 * parsing (no Android Uri) so it is unit-testable, mirroring TraktWebAuthDialog:
 * an http downgrade page on a real Simkl hostname must not load in the auth
 * WebView, userinfo (`https://simkl.com@evil.example/`) is stripped before the
 * host check, and IP-literal authorities never match.
 */
internal fun isSimklHost(url: String?): Boolean {
    val trimmed = url?.trim()?.takeIf { it.isNotBlank() } ?: return false
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return false
    if (!trimmed.substring(0, schemeEnd).equals("https", ignoreCase = true)) return false
    val authority = trimmed.substring(schemeEnd + 3)
        .takeWhile { it != '/' && it != '?' && it != '#' }
    val hostPort = authority.substringAfterLast('@')
    if (hostPort.startsWith("[")) return false
    val host = hostPort.substringBefore(':').trim().lowercase()
    return host == "simkl.com" || host == "www.simkl.com"
}

/**
 * One-tap Simkl sign-in sheet: loads the Simkl OAuth authorize page in a
 * WebView and captures the authorization code from the
 * `flux://simkl-auth` redirect, handing it to [onCodeCaptured] (which
 * exchanges it for an access token). No code/token pasting required.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SimklWebAuthDialog(
    clientId: String,
    onCodeCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var simklWebView by remember { mutableStateOf<WebView?>(null) }
    var captured by remember { mutableStateOf(false) }
    // Set on dispose: late WebViewClient callbacks must not capture codes (or
    // touch the destroyed view) after teardown has begun.
    var webViewDisposed by remember { mutableStateOf(false) }

    fun captureFromUrl(url: String?): Boolean {
        if (url.isNullOrBlank() || webViewDisposed) return false
        // Require a boundary after the redirect URI so lookalike hosts
        // (flux://simkl-auth.evil/…, flux://simkl-auth-evil…) cannot feed an
        // attacker-chosen code into the exchange (mirrors the Trakt VM gate).
        val base = SimklAndListsClient.SIMKL_REDIRECT_URI
        val trimmed = url.trim()
        val isCallback = trimmed.equals(base, ignoreCase = true) ||
            trimmed.startsWith("$base?", ignoreCase = true) ||
            trimmed.startsWith("$base/", ignoreCase = true) ||
            trimmed.startsWith("$base#", ignoreCase = true)
        if (!isCallback) return false
        if (!captured) {
            val code = SimklAndListsClient.parseRedirectCode(url)
            if (code != null) {
                captured = true
                onCodeCaptured(code)
            }
        }
        return true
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
                    "Connect Simkl",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CircularProgressIndicator(color = Color(0xFFE50914), strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                    Text("Sign in with your Simkl account", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB0B3BE))
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }

        if (clientId.isBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    "Enter your Simkl Client ID first",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.size(12.dp))
                TextButton(onClick = onDismiss) {
                    Text("Close", color = Color.White)
                }
            }
        } else {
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
                            simklWebView = this
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            // This WebView only ever loads https Simkl pages
                            // that must never reach device files/content
                            // providers or spawn windows: pin those defaults
                            // off explicitly.
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.allowFileAccessFromFileURLs = false
                            settings.allowUniversalAccessFromFileURLs = false
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    if (captureFromUrl(target)) {
                                        view?.stopLoading()
                                        return true
                                    }
                                    return if (isSimklHost(target)) {
                                        false
                                    } else {
                                        // Block any navigation/redirect away from Simkl hosts.
                                        view?.stopLoading()
                                        true
                                    }
                                }

                                @Deprecated("Deprecated in Java")
                                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                    if (captureFromUrl(url)) {
                                        view?.stopLoading()
                                        return true
                                    }
                                    return if (isSimklHost(url)) {
                                        false
                                    } else {
                                        view?.stopLoading()
                                        true
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    if (webViewDisposed) return
                                    // Redirect may only surface here on some builds.
                                    if (captureFromUrl(url)) {
                                        view?.stopLoading()
                                        return
                                    }
                                    // Non-Simkl, non-flux pages: no JS interface is
                                    // added in this dialog, so nothing to remove.
                                }
                            }

                            loadUrl(SimklAndListsClient.buildAuthorizeUrl(clientId.trim()))
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Actually destroy the WebView on dispose (mirrors TraktWebAuthDialog).
        // Each step is isolated so one failure cannot skip destroy(), and the
        // view is detached from its parent before destroy() (required teardown).
        DisposableEffect(Unit) {
            onDispose {
                webViewDisposed = true
                simklWebView?.let { wv ->
                    try {
                        runCatching { wv.stopLoading() }
                        // No purge-all on View (removeCallbacksAndMessages is a
                        // Handler API); destroy() below detaches the view.
                        runCatching { wv.removeJavascriptInterface("FluxSimklBridge") }
                        runCatching { wv.webViewClient = WebViewClient() }
                        runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
                        runCatching { wv.clearHistory() }
                        runCatching { wv.loadUrl("about:blank") }
                    } finally {
                        runCatching { wv.destroy() }
                    }
                }
                simklWebView = null
            }
        }
    }
}
