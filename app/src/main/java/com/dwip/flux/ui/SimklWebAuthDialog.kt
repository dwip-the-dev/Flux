package com.dwip.flux.ui

import android.annotation.SuppressLint
import android.net.Uri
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

/** Only these hosts may load in the Simkl auth WebView. */
private fun isSimklHost(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull() ?: return false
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

    fun captureFromUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (!url.startsWith(SimklAndListsClient.SIMKL_REDIRECT_URI)) return false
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
        DisposableEffect(Unit) {
            onDispose {
                simklWebView?.let { wv ->
                    runCatching {
                        wv.stopLoading()
                        wv.removeJavascriptInterface("FluxSimklBridge")
                        wv.loadUrl("about:blank")
                        wv.destroy()
                    }
                }
            }
        }
    }
}
