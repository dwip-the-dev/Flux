package com.dwip.flux.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object Http {
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    val cookieJar: CookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val host = url.host.lowercase()
            val list = cookieStore.getOrPut(host) { mutableListOf() }
            synchronized(list) {
                for (cookie in cookies) {
                    list.removeAll { it.name == cookie.name && it.path == cookie.path }
                    list.add(cookie)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val host = url.host.lowercase()
            val now = System.currentTimeMillis()
            val matched = mutableListOf<Cookie>()
            for ((domain, list) in cookieStore) {
                if (host == domain || host.endsWith(".$domain")) {
                    synchronized(list) {
                        list.removeAll { it.expiresAt < now }
                        matched.addAll(list.filter { it.matches(url) })
                    }
                }
            }
            return matched
        }
    }

    fun setCookie(url: String, rawCookie: String) {
        val parsed = url.toHttpUrlOrNull() ?: return
        val cookie = Cookie.parse(parsed, rawCookie) ?: return
        cookieJar.saveFromResponse(parsed, listOf(cookie))
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val playerClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    data class Page(
        val url: String,
        val body: String,
        val code: Int,
        val contentType: String? = null,
        val directUrl: String? = null,
    )

    data class HeadInfo(
        val code: Int,
        val finalUrl: String,
        val contentType: String? = null,
        val contentLength: Long? = null,
    )

    private data class Raw(
        val code: Int,
        val location: String?,
        val contentType: String?,
        val contentDisposition: String?,
        val body: String?,
        val finalUrl: String,
    )

    suspend fun get(
        url: String,
        referer: String? = null,
        origin: String? = null,
        cookie: String? = null,
        acceptJson: Boolean = false,
    ): Page = withContext(Dispatchers.IO) {
        var current = url.trim().replace(" ", "%20")
        var ref = referer
        var lastCode = 0
        var lastType: String? = null

        for (attempt in 0 until 8) {
            val parsed = current.toHttpUrlOrNull() ?: return@withContext Page(current, "", 0)
            val request = Request.Builder()
                .url(parsed)
                .header("User-Agent", UA)
                .header(
                    "Accept",
                    if (acceptJson) {
                        "application/json, text/plain, */*"
                    } else {
                        "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
                    },
                )
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "cross-site")
                .header("Upgrade-Insecure-Requests", "1")
                .apply {
                    ref?.let { header("Referer", it) }
                    origin?.let { header("Origin", it) }
                    cookie?.let { header("Cookie", it) }
                }
                .get()
                .build()

            val raw = client.newCall(request).execute().use { response ->
                lastCode = response.code
                lastType = response.header("Content-Type")
                val disposition = response.header("Content-Disposition")
                val location = response.header("Location")
                val type = lastType?.lowercase().orEmpty()
                val binary = type.startsWith("video/") ||
                    type.startsWith("audio/") ||
                    type.contains("octet-stream") ||
                    type.contains("matroska") ||
                    (disposition?.contains("attachment", ignoreCase = true) == true && !type.contains("text/html"))

                when {
                    response.code in 300..399 && !location.isNullOrBlank() -> {
                        Raw(response.code, location, lastType, disposition, null, response.request.url.toString())
                    }

                    binary -> {
                        Raw(response.code, null, lastType, disposition, null, response.request.url.toString())
                    }

                    else -> {
                        val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                        Raw(response.code, null, lastType, disposition, body, response.request.url.toString())
                    }
                }
            }

            if (raw.location != null) {
                val next = parsed.resolve(raw.location)?.toString()
                    ?: return@withContext Page(current, "", raw.code, lastType)
                if (Util.isDirectMedia(next)) {
                    return@withContext Page(next, "", raw.code, lastType, directUrl = next)
                }
                current = next
                ref = parsed.toString()
                continue
            }

            if (raw.body == null) {
                return@withContext Page(raw.finalUrl, "", raw.code, lastType, directUrl = raw.finalUrl)
            }

            return@withContext Page(raw.finalUrl, raw.body, raw.code, lastType)
        }

        Page(current, "", lastCode, lastType)
    }

    suspend fun head(
        url: String,
        referer: String? = null,
    ): HeadInfo = withContext(Dispatchers.IO) {
        var current = url.trim().replace(" ", "%20")
        var ref = referer
        var lastCode = 0
        var lastType: String? = null
        var lastLength: Long? = null

        for (attempt in 0 until 6) {
            val parsed = current.toHttpUrlOrNull() ?: return@withContext HeadInfo(0, current)
            val request = Request.Builder()
                .url(parsed)
                .header("User-Agent", UA)
                .header("Accept", "*/*")
                .apply { ref?.let { header("Referer", it) } }
                .head()
                .build()

            var location: String? = null
            client.newCall(request).execute().use { response ->
                lastCode = response.code
                lastType = response.header("Content-Type")
                lastLength = response.header("Content-Length")?.toLongOrNull()
                if (response.code in 300..399) {
                    location = response.header("Location")
                }
            }

            if (!location.isNullOrBlank()) {
                val next = parsed.resolve(location!!)?.toString() ?: break
                current = next
                ref = parsed.toString()
                continue
            }

            return@withContext HeadInfo(lastCode, current, lastType, lastLength)
        }

        HeadInfo(lastCode, current, lastType, lastLength)
    }

    data class ApiResponse(
        val code: Int,
        val url: String,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
    )

    /**
     * Flexible HTTP request helper (GET/POST/PUT/DELETE with custom headers & body)
     * used by Debrid APIs and Nuvio JS plugin fetch().
     */
    suspend fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String = "application/x-www-form-urlencoded",
    ): ApiResponse = withContext(Dispatchers.IO) {
        val parsed = url.trim().toHttpUrlOrNull() ?: return@withContext ApiResponse(0, url, "")
        val reqMethod = method.trim().uppercase().ifBlank { "GET" }
        val reqBody = when {
            reqMethod == "GET" || reqMethod == "HEAD" -> null
            body != null -> body.toRequestBody(contentType.toMediaTypeOrNull())
            else -> "".toRequestBody(null)
        }
        val reqBuilder = Request.Builder()
            .url(parsed)
            .header("User-Agent", UA)
            .header("Accept", "*/*")
        for ((k, v) in headers) {
            if (k.isNotBlank()) reqBuilder.header(k, v)
        }
        reqBuilder.method(reqMethod, reqBody)

        playerClient.newCall(reqBuilder.build()).execute().use { res ->
            val hMap = mutableMapOf<String, String>()
            for (name in res.headers.names()) {
                hMap[name.lowercase()] = res.headers[name].orEmpty()
            }
            val text = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
            ApiResponse(res.code, res.request.url.toString(), text, hMap)
        }
    }
}
