package com.dwip.flux.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.dwip.flux.data.StremioCoreSync

/**
 * Only https Stremio hosts may load in the login WebView or call the JS
 * bridge. Plain http is rejected even for a Stremio hostname: a downgrade
 * (MITM) page on http://app.strem.io must never be able to feed a stored
 * session to the bridge. app.strem.io itself is loaded over https and
 * serves its login over https, so this does not affect the login flow.
 * Pure string parsing (no Android Uri) so it is unit-testable.
 */
internal fun isStremioHost(url: String?): Boolean {
    val host = stremioHttpsHost(url) ?: return false
    return host == "strem.io" || host.endsWith(".strem.io")
}

private fun stremioHttpsHost(url: String?): String? {
    val trimmed = url?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return null
    if (!trimmed.substring(0, schemeEnd).equals("https", ignoreCase = true)) return null
    val authority = trimmed.substring(schemeEnd + 3)
        .takeWhile { it != '/' && it != '?' && it != '#' }
    // Strip userinfo (https://app.strem.io@evil.example/) before the host check.
    val hostPort = authority.substringAfterLast('@')
    if (hostPort.startsWith("[")) return null // IP-literal hosts never match anyway.
    return hostPort.substringBefore(':').trim().lowercase().takeIf { it.isNotBlank() }
}

// Builds a {key: value} dump of localStorage and hands it to the bridge,
// but only once some stored value mentions an authKey — guest profiles
// never match, so nothing is captured for them. Current stremio-core web
// builds keep the session inside a nested profile blob under a
// core-managed key (not flat `user`/`authKey` keys), so the whole storage
// has to be scanned; Kotlin extracts the session from the dump.
private const val STREMIO_SESSION_JS =
    "(function(){try{" +
        // Dump localStorage + sessionStorage; current stremio-web stores the
        // session under 'profile' as {auth:{key, user}} (no 'authKey' text).
        "var dump={};var txt='';" +
        "try{for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);try{var v=localStorage.getItem(k)||'';dump[k]=v;txt+=v;}catch(e){}}}catch(e){}" +
        "try{for(var s=0;s<sessionStorage.length;s++){var sk=sessionStorage.key(s);try{var sv=sessionStorage.getItem(sk)||'';dump['session:'+sk]=sv;txt+=sv;}catch(e){}}}catch(e){}" +
        "var hit=txt.indexOf('authKey')>=0||txt.indexOf('auth_key')>=0||txt.indexOf('\"auth\"')>=0;" +
        "var send=function(extra){try{if(extra)dump['___indexeddb']=extra;}catch(e){}" +
        "if(window.FluxStremioBridge){window.FluxStremioBridge.onStoredSession(JSON.stringify(dump),'');}};" +
        "if(hit){send(null);return;}" +
        // No web-storage hit: stremio-core may persist in IndexedDB instead.
        // Scan databases (bounded) and hand any auth-bearing text to Kotlin.
        "if(window.indexedDB&&indexedDB.databases){" +
        "indexedDB.databases().then(function(dbs){" +
        "var pending=(dbs&&dbs.length)||0;var foundText='';" +
        "if(!pending)return;" +
        "var doneDb=function(){if(--pending===0&&foundText){send(foundText);}};" +
        "(dbs||[]).forEach(function(info){" +
        "try{var req=indexedDB.open(info.name);req.onerror=function(){doneDb();};" +
        "req.onsuccess=function(){var db=req.result;try{" +
        "var stores=[];try{stores=Array.from(db.objectStoreNames);}catch(e){}" +
        "if(!stores.length){db.close();doneDb();return;}" +
        "var remaining=stores.length;" +
        "var storeDone=function(){if(--remaining===0){try{db.close();}catch(e){}doneDb();}};" +
        "stores.forEach(function(sn){try{" +
        "var gr=db.transaction(sn,'readonly').objectStore(sn).getAll();" +
        "gr.onsuccess=function(){try{var vals=gr.result||[];for(var vi=0;vi<Math.min(vals.length,200);vi++){var sv=typeof vals[vi]==='string'?vals[vi]:JSON.stringify(vals[vi]);if(sv&&sv.indexOf('auth')>=0)foundText+=sv;}}catch(e){}storeDone();};" +
        "gr.onerror=function(){storeDone();};" +
        "}catch(e){storeDone();}});" +
        "}catch(e){try{db.close();}catch(e2){}doneDb();}};" +
        "}catch(e){doneDb();}});" +
        "}).catch(function(){});}" +
        "}catch(e){}})()"

/**
 * In-app browser-window Stremio sign-in fallback.
 *
 * Direct API login (`POST api.strem.io/api/login`) is bot-protected:
 * Cloudflare answers many clients with 403. The official web app at
 * app.strem.io runs in a real Chromium WebView here instead; once the
 * user signs in there, the session the web app stores in localStorage
 * (`user` / `authKey`, same keys the official client uses) is captured
 * through the JS bridge and handed to Flux. Guest mode stores no user,
 * so it is never captured.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StremioWebLoginDialog(
    onSuccess: (authKey: String, email: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var statusLabel by remember { mutableStateOf("Sign in with your Stremio account") }
    var capturedDone by remember { mutableStateOf(false) }
    var stremioWebView by remember { mutableStateOf<WebView?>(null) }
    var stremioPollRunnable by remember { mutableStateOf<Runnable?>(null) }

    fun finish(authKey: String, email: String?) {
        if (capturedDone || authKey.isBlank()) return
        capturedDone = true
        onSuccess(authKey, email)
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
                    text = "Connect Stremio",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFB0B3BE),
                )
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
                        stremioWebView = this
                        val hostWebView = this
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // Keep the default WebView UA: a real Chromium engine is
                        // exactly what gets past Stremio's bot protection.

                        val bridge = object {
                            @JavascriptInterface
                            fun onStoredSession(userJson: String, authKeyRaw: String) {
                                if (!isStremioHost(hostWebView.url)) return
                                if (capturedDone) return
                                post {
                                    // userJson is a whole-localStorage dump on modern
                                    // builds; the legacy parsers stay as fallbacks.
                                    val session = StremioCoreSync.parseStoredLocalStorageDump(userJson)
                                        ?: StremioCoreSync.parseStoredUserJson(userJson)
                                    val authKey = session?.authKey
                                        ?: StremioCoreSync.parseStoredAuthKeyRaw(authKeyRaw)
                                    if (!authKey.isNullOrBlank()) {
                                        statusLabel = "Signed in! Finishing…"
                                        finish(authKey, session?.email)
                                    } else {
                                        statusLabel =
                                            "Found browser storage, but no signed-in Stremio session yet — finish logging in above, or paste your AuthKey in Settings."
                                    }
                                }
                            }
                        }
                        addJavascriptInterface(bridge, "FluxStremioBridge")

                        var pollStarted = false
                        val pollRunnable = object : Runnable {
                            override fun run() {
                                if (capturedDone) return
                                runCatching { hostWebView.evaluateJavascript(STREMIO_SESSION_JS, null) }
                                hostWebView.postDelayed(this, 1_500L)
                            }
                        }
                        stremioPollRunnable = pollRunnable

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                return if (isStremioHost(target)) {
                                    false
                                } else {
                                    // Block any navigation/redirect away from Stremio hosts.
                                    view?.stopLoading()
                                    true
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (!isStremioHost(url)) {
                                    view?.removeJavascriptInterface("FluxStremioBridge")
                                    return
                                }
                                // Re-register in case a previous non-Stremio page
                                // (above) removed it: removal is permanent here.
                                view?.addJavascriptInterface(bridge, "FluxStremioBridge")
                                if (!capturedDone) {
                                    statusLabel = "Log in above — you're signed in automatically once done."
                                }
                                if (!pollStarted) {
                                    pollStarted = true
                                    view?.postDelayed(pollRunnable, 800L)
                                }
                            }
                        }

                        loadUrl("https://app.strem.io/")
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stremioWebView?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    stremioPollRunnable?.let { wv.removeCallbacks(it) }
                    wv.removeJavascriptInterface("FluxStremioBridge")
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
            }
        }
    }
}
