package com.dwip.flux.data

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.dwip.flux.FluxApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Solves AWS WAF challenges transparently using an offscreen Android WebView
 * when OkHttp receives HTTP 202 on IMDb pages, and syncs cookies back to [Http.cookieJar].
 */
object ImdbWebFetcher {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchParentalGuideHtml(imdbId: String): String? =
        fetchUrlHtml("https://www.imdb.com/title/$imdbId/parentalguide/", requiredTokens = listOf("advisory-violence", "advisory-nudity", "parentsGuide", "ipc-html-content"))

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchUrlHtml(url: String, requiredTokens: List<String> = emptyList()): String? {
        return withTimeoutOrNull(7_500L) {
            withContext(Dispatchers.Main) {
                var webView: WebView? = null
                try {
                    val ctx = FluxApp.instance.applicationContext
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    val wv = WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadsImagesAutomatically = false
                        settings.userAgentString = Http.UA
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                        }
                    }
                    webView = wv
                    wv.loadUrl(url)

                    var capturedHtml: String? = null
                    // Labeled for+break: return@repeat only exited one iteration, so every
                    // fetch burned the full ~7s polling window even after capture.
                    poll@ for (pollIndex in 0 until 28) {
                        delay(250L)
                        var raw = kotlinx.coroutines.suspendCancellableCoroutine<String?> { cont ->
                            wv.evaluateJavascript(
                                "(function(){var h=document.documentElement?document.documentElement.outerHTML:'';return h;})()",
                            ) { res ->
                                if (cont.isActive) cont.resumeWith(Result.success(res))
                            }
                        }
                        if (!raw.isNullOrBlank() && raw != "null") {
                            raw = runCatching { org.json.JSONTokener(raw).nextValue()?.toString() }.getOrNull() ?: raw
                            val isChallenge = raw.contains("Just a moment...", ignoreCase = true)
                            val matchesTokens = requiredTokens.isEmpty() || requiredTokens.any { raw.contains(it, ignoreCase = true) }
                            if (!isChallenge && raw.length > 400 && matchesTokens) {
                                capturedHtml = raw
                                break@poll
                            }
                        }
                    }
                    runCatching {
                        cm.getCookie(url)?.split(";")?.forEach { pair ->
                            val clean = pair.trim()
                            if (clean.contains("=")) Http.setCookie(url, clean)
                        }
                    }
                    capturedHtml
                } catch (_: Throwable) {
                    null
                } finally {
                    runCatching {
                        webView?.stopLoading()
                        webView?.destroy()
                    }
                }
            }
        }
    }
}
