package com.dwip.flux.data

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okio.Buffer
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object Http {
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    // Bound for text bodies read into memory (get/request String returns).
    private const val MAX_TEXT_BODY_BYTES: Long = 8L * 1024 * 1024
    private const val MAX_COOKIES_PER_DOMAIN = 100
    private const val MAX_COOKIE_DOMAINS = 500
    private const val MAX_REQUEST_REDIRECTS = 10
    private const val REQUEST_TOTAL_TIMEOUT_MS = 120_000L
    private const val SCRAPE_TOTAL_TIMEOUT_MS = 120_000L
    private const val SCRAPE_HOP_TIMEOUT_MS = 60_000L
    private val REQUEST_REDIRECT_CODES = intArrayOf(301, 302, 303, 307, 308)
    private val DROPPED_REQUEST_HEADERS = setOf(
        "host", "content-length", "connection", "transfer-encoding", "keep-alive",
        "proxy-connection", "te", "trailer", "upgrade",
    )

    /**
     * Coroutine context marker that instructs [get] and [request] to send
     * HTTP cache-bypass headers (used by manual hard refresh).
     */
    object NoCacheContext : AbstractCoroutineContextElement(Key) {
        object Key : CoroutineContext.Key<NoCacheContext>
    }

    private fun Char.isTokenChar(): Boolean {
        val c = code
        return c in 0x30..0x39 || c in 0x41..0x5A || c in 0x61..0x7A ||
            this in "!#$%&'*+-.^_`|~"
    }

    internal fun isValidHeaderName(name: String): Boolean =
        name.isNotEmpty() && name.all { it.isTokenChar() }

    internal fun isValidHeaderValue(value: String): Boolean =
        value.all { it.code == 0x09 || it.code in 0x20..0x7E }

    internal fun isValidHeader(name: String, value: String): Boolean =
        isValidHeaderName(name) && isValidHeaderValue(value)

    internal fun isValidMethod(method: String): Boolean =
        method.isNotEmpty() && method.all { it.isTokenChar() }

    internal fun isSensitiveHeader(name: String): Boolean {
        val n = name.lowercase()
        return n == "cookie" || n == "cookie2" || n.contains("authorization") ||
            n.contains("token") || n.contains("secret") || n.contains("password") ||
            n.contains("api-key") || n.contains("apikey") ||
            n.contains("auth") || n.contains("session") || n.contains("cred")
    }

    // Caller headers OkHttp would otherwise throw on (CRLF/control chars) or
    // that must never be caller-controlled on the wire (Host, Content-Length,
    // hop-by-hop). Invalid entries are dropped instead of crashing the call.
    internal fun cleanRequestHeaders(headers: Map<String, String>): Map<String, String> =
        headers.entries
            .filter { (k, v) -> isValidHeader(k, v) && k.lowercase() !in DROPPED_REQUEST_HEADERS }
            .associate { it.key to it.value }

    internal fun isIpLiteral(host: String): Boolean {
        val h = host.lowercase().removeSuffix(".")
        if (h.contains(':')) return true
        return parseIpv4Literal(h) != null
    }

    private fun parseIpv4Literal(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) {
            // inet_aton short forms ("2130706433", "127.1", "0x7f000001"):
            // OkHttp keeps these as host strings, but Java/Python/socket
            // resolvers fold them to the dotted quad — classify by the
            // folded address or a decimal loopback bypasses the guard.
            return parseInetAtonShortForm(parts)
        }
        val out = IntArray(4)
        for (i in parts.indices) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 3 || !p.all { it.isDigit() }) return null
            out[i] = p.toIntOrNull() ?: return null
            if (out[i] > 255) return null
        }
        return out
    }

    private fun parseAtonPart(p: String): Long? = when {
        p.isEmpty() -> null
        p.startsWith("0x", ignoreCase = true) -> p.substring(2).toLongOrNull(16)
        p.length > 1 && p[0] == '0' && p.all { it in '0'..'7' } -> p.toLongOrNull(8)
        p.all { it.isDigit() } -> p.toLongOrNull()
        else -> null
    }

    private fun parseInetAtonShortForm(parts: List<String>): IntArray? {
        fun quad(v: Long) = intArrayOf(
            ((v shr 24) and 0xFF).toInt(), ((v shr 16) and 0xFF).toInt(),
            ((v shr 8) and 0xFF).toInt(), (v and 0xFF).toInt(),
        )
        return when (parts.size) {
            1 -> parseAtonPart(parts[0])?.takeIf { it in 0..0xFFFF_FFFFL }?.let { quad(it) }
            2 -> {
                val a = parseAtonPart(parts[0])?.takeIf { it in 0..255L } ?: return null
                val b = parseAtonPart(parts[1])?.takeIf { it in 0..0xFF_FFFFL } ?: return null
                quad((a shl 24) or b)
            }
            3 -> {
                val a = parseAtonPart(parts[0])?.takeIf { it in 0..255L } ?: return null
                val b = parseAtonPart(parts[1])?.takeIf { it in 0..255L } ?: return null
                val c = parseAtonPart(parts[2])?.takeIf { it in 0..0xFFFFL } ?: return null
                quad((a shl 24) or (b shl 16) or c)
            }
            else -> null
        }
    }

    private fun isNonPublicIpv4(b: IntArray): Boolean {
        val a = b[0]
        val second = b[1]
        val third = b[2]
        return a == 0 || a == 10 || a == 127 ||
            (a == 100 && second in 64..127) ||
            (a == 169 && second == 254) ||
            (a == 172 && second in 16..31) ||
            (a == 192 && second == 168) ||
            (a == 192 && second == 0 && (third == 0 || third == 2)) ||
            (a == 198 && second in 18..19) ||
            (a == 198 && second == 51 && third == 100) ||
            (a == 203 && second == 0 && third == 113) ||
            a >= 224
    }

    private fun isNonPublicIpv6(host: String): Boolean {
        // Avoid DNS resolution for arbitrary colon-containing names: only
        // resolve genuine IPv6 literals (hex + colons) or dotted-quad IPv4.
        val isIpv6Literal = host.contains(':') && host.matches(Regex("^[0-9a-fA-F:]+$"))
        val isIpv4Literal = !host.contains(':') && host.count { it == '.' } == 3
        if (!isIpv6Literal && !isIpv4Literal) return true
        val bytes = try {
            InetAddress.getByName(host).address
        } catch (_: Exception) {
            // Fail closed: an unparseable colon-host is not provably public.
            return true
        }
        if (bytes.size == 4) {
            return isNonPublicIpv4(IntArray(4) { bytes[it].toInt() and 0xFF })
        }
        if (bytes.size != 16) return true
        fun u(i: Int) = bytes[i].toInt() and 0xFF
        if ((0 until 10).all { u(it) == 0 } && u(10) == 0xFF && u(11) == 0xFF) {
            return isNonPublicIpv4(intArrayOf(u(12), u(13), u(14), u(15)))
        }
        // NAT64 64:ff9b::/96 embeds an IPv4 in the last 4 bytes.
        if (u(0) == 0x00 && u(1) == 0x64 && u(2) == 0xFF && u(3) == 0x9B &&
            (4 until 12).all { u(it) == 0 }
        ) {
            return isNonPublicIpv4(intArrayOf(u(12), u(13), u(14), u(15)))
        }
        // 6to4 2002::/16 embeds an IPv4 in bytes 2..5.
        if (u(0) == 0x20 && u(1) == 0x02) {
            return isNonPublicIpv4(intArrayOf(u(2), u(3), u(4), u(5)))
        }
        if ((0 until 16).all { u(it) == 0 }) return true
        if ((0 until 15).all { u(it) == 0 } && u(15) == 1) return true
        return u(0) == 0xFF ||
            (u(0) and 0xFE) == 0xFC ||
            (u(0) == 0xFE && (u(1) and 0xC0) == 0x80) ||
            (u(0) == 0x20 && u(1) == 0x01 && u(2) == 0x0D && u(3) == 0xB8)
    }

    // Literal-host check only (no DNS): a public URL redirecting to a LAN /
    // loopback / link-local literal is the redirect-SSRF shape. Initial URLs
    // are not blocked here: user-configured LAN servers (TorrServe, Plex) are
    // a deliberate feature reachable through these paths.
    internal fun isNonPublicHost(host: String): Boolean {
        val h = host.lowercase().removeSuffix(".")
        if (h.isEmpty()) return true
        if (h == "localhost" || h.endsWith(".localhost")) return true
        if (h == "metadata.google.internal" || h == "metadata.google.com" ||
            h == "instance-data" || h.endsWith(".metadata.oraclecloud.com")
        ) {
            return true
        }
        if (h.contains(':')) return isNonPublicIpv6(h)
        val v4 = parseIpv4Literal(h) ?: return false
        return isNonPublicIpv4(v4)
    }

    /**
     * Validates a content URL (media/stream/subtitle/poster) that an addon or
     * source hands us to fetch or play. http(s)-only, host required, no
     * userinfo/backslash, length cap, and literal loopback/metadata/link-local
     * hosts rejected. RFC1918 LAN hosts (TorrServe, local debrid) pass by
     * design; DNS-rebinding is out of scope for this literal check.
     */
    internal fun isAcceptableContentUrl(url: String, maxLen: Int = 4096): Boolean {
        if (url.isBlank() || url.length > maxLen) return false
        if (url.contains('\\') || url.any { it.isWhitespace() || it.code < 0x20 }) return false
        if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true)
        ) return false
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.host.isNotBlank() &&
            parsed.username.isEmpty() &&
            !isUnsafeContentHost(parsed.host)
    }

    /**
     * Like [isNonPublicHost] but allows RFC1918/ULA LAN addresses: content URLs
     * legitimately point at the user's own TorrServe / local debrid / NAS, while
     * loopback (the app's own torrent server), link-local, metadata, and
     * multicast targets stay rejected.
     */
    private fun isUnsafeContentHost(host: String): Boolean {
        val h = host.lowercase().removeSuffix(".")
        if (h.isEmpty()) return true
        if (h == "localhost" || h.endsWith(".localhost")) return true
        if (h == "metadata.google.internal" || h == "metadata.google.com" ||
            h == "instance-data" || h.endsWith(".metadata.oraclecloud.com")
        ) {
            return true
        }
        if (h.contains(':')) {
            val bytes = runCatching { InetAddress.getByName(h).address }.getOrNull() ?: return true
            if (bytes.size != 16) return isNonPublicIpv6(h)
            fun u(i: Int) = bytes[i].toInt() and 0xFF
            // Loopback/link-local/metadata/multicast still unsafe; ULA (fc00::/7)
            // and other routable/LAN v6 are acceptable.
            if ((0 until 15).all { u(it) == 0 } && u(15) == 1) return true
            if ((0 until 16).all { u(it) == 0 }) return true
            if ((u(0) and 0xFE) == 0xFC) return false
            return isNonPublicIpv6(h)
        }
        val v4 = parseIpv4Literal(h) ?: return false
        val a = v4[0]
        val second = v4[1]
        val third = v4[2]
        return a == 0 || a == 127 ||
            (a == 100 && second in 64..127) ||
            (a == 169 && second == 254) ||
            (a == 192 && second == 0 && (third == 0 || third == 2)) ||
            (a == 198 && second in 18..19) ||
            (a == 198 && second == 51 && third == 100) ||
            (a == 203 && second == 0 && third == 113) ||
            a >= 224
    }

    internal fun isPublicSuffixDomain(domain: String): Boolean {
        val url = "http://$domain".toHttpUrlOrNull() ?: return false
        return try {
            url.topPrivateDomain() == null
        } catch (_: Exception) {
            false
        }
    }

    internal fun originOf(url: HttpUrl): String =
        url.newBuilder().username("").password("").encodedPath("/")
            .query(null).fragment(null).build().toString()

    internal fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port

    internal fun mayForwardCredentials(from: HttpUrl, to: HttpUrl): Boolean =
        from.host == to.host &&
            !(from.scheme == "https" && to.scheme == "http") &&
            // Same connection, or a same-host http->https upgrade (port
            // 80 -> 443): forwarding into the encrypted hop is safe.
            (from.port == to.port || (from.scheme == "http" && to.scheme == "https"))

    internal fun refererForNextHop(previous: HttpUrl, next: HttpUrl): String =
        if (sameOrigin(previous, next)) previous.toString() else originOf(previous)

    internal fun isPublicToNonPublicRedirect(from: HttpUrl, to: HttpUrl): Boolean =
        !isNonPublicHost(from.host) && isNonPublicHost(to.host)

    // Raw backslash / control chars are where OkHttp's WHATWG parsing and
    // Android Uri.parse in callers can disagree on the host; reject them at
    // the Http boundary instead of fetching a differently-parsed URL.
    internal fun isAcceptableUrlInput(url: String): Boolean =
        !url.contains('\\') && url.none { it.code < 0x20 || it.code == 0x7F }

    private fun parseUrlInput(raw: String): HttpUrl? {
        val trimmed = raw.trim()
        if (!isAcceptableUrlInput(trimmed)) return null
        return trimmed.replace(" ", "%20").toHttpUrlOrNull()
    }

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    val cookieJar: CookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val now = System.currentTimeMillis()
            val host = url.host.lowercase()
            for (cookie in cookies) {
                // Key by the cookie's own domain (Domain attribute, or host for
                // host-only cookies), not the request host, so a Domain cookie
                // set from a subdomain is also sent to sibling subdomains.
                val domain = cookie.domain.lowercase().removePrefix(".")
                if (domain.isBlank()) continue
                // Defense in depth (Cookie.parse already ensures this on the
                // network path): a cookie must not be stored for a domain the
                // setting host does not domain-match, and a Domain cookie for
                // a public suffix (e.g. Domain=com) must never be stored — it
                // would otherwise be sent to every host under that suffix.
                if (host != domain && !host.endsWith(".$domain")) continue
                if (!cookie.hostOnly && !isIpLiteral(domain) && isPublicSuffixDomain(domain)) continue
                val list = cookieStore.computeIfAbsent(domain) { mutableListOf<Cookie>() }
                // Hold the per-domain list lock across the global cap check:
                // otherwise a concurrent writer could see this brand-new list
                // still empty, pick it as "oldest" (Long.MIN_VALUE) and evict
                // the domain entry, orphaning the list this thread then fills.
                synchronized(list) {
                    // Global domain-key cap: evict the least-recently-expiring
                    // domain when a hostile host mints endless distinct domains.
                    // Never evict the domain being written.
                    while (cookieStore.size > MAX_COOKIE_DOMAINS) {
                        val oldest = cookieStore.entries
                            .filter { it.key != domain }
                            .minByOrNull { (_, l) ->
                                synchronized(l) { l.minOfOrNull { c -> c.expiresAt } ?: Long.MIN_VALUE }
                            }?.key ?: break
                        cookieStore.remove(oldest)
                    }
                    list.removeAll { it.name == cookie.name && it.path == cookie.path }
                    if (cookie.expiresAt > now) {
                        list.add(cookie)
                        // Bound the singleton store: drop oldest beyond the cap.
                        while (list.size > MAX_COOKIES_PER_DOMAIN) list.removeAt(0)
                    }
                    // Expired cookie: deletion — existing entry removed above,
                    // nothing stored.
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
                        // Drop domains whose cookies all expired, or a hostile
                        // host's dead domains pin slots in the global cap.
                        if (list.isEmpty()) cookieStore.remove(domain, list)
                    }
                }
            }
            return matched
        }
    }

    fun setCookie(url: String, rawCookie: String) {
        val parsed = parseUrlInput(url) ?: return
        val cookie = Cookie.parse(parsed, rawCookie) ?: return
        cookieJar.saveFromResponse(parsed, listOf(cookie))
    }

    /**
     * DNS-rebinding guard. A hostname that resolves to a loopback/RFC1918/
     * link-local/metadata address must never be fetched from an untrusted URL
     * (an addon or redirector can point a public name at 127.0.0.1). The
     * literal-host checks elsewhere only cover IPs written in the URL.
     *
     * Exemptions preserve deliberate LAN features: literal-IP URLs (TorrServe,
     * Plex) and mDNS `.local` names are user-configured local services.
     */
    internal fun hasPrivateDnsAnswer(hostname: String, addresses: List<InetAddress>): Boolean {
        val lower = hostname.lowercase().removeSuffix(".")
        val isGenuineIpLiteral = (lower.contains(':') && lower.matches(Regex("^[0-9a-fA-F:]+$"))) ||
            (lower.count { it == '.' } == 3 &&
            lower.split('.').all { it.isNotEmpty() && it.all { c -> c.isDigit() } && it.toIntOrNull() in 0..255 })
        if (isGenuineIpLiteral || lower.endsWith(".local")) return false
        if (addresses.isEmpty()) return true // fail closed: no answer is not a public answer
        return addresses.any { address ->
            val literal = address.hostAddress.orEmpty()
            if (literal.isBlank()) true else isNonPublicIpv6(literal)
        }
    }

    private val validatingDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            if (hasPrivateDnsAnswer(hostname, addresses)) {
                throw UnknownHostException("Blocked $hostname: DNS resolved to a non-public address")
            }
            return addresses
        }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .dns(validatingDns)
        .cookieJar(cookieJar)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // Media path (ExoPlayer/downloads/updater): auto-follow redirects for
    // CDN compatibility, but NEVER https->http downgrades (followSslRedirects
    // off): a redirect must not strip TLS from a credentialed media URL.
    // A network interceptor additionally refuses public->non-public literal
    // redirects (the auto path would otherwise 302 http media URLs into
    // LAN/loopback targets unguarded).
    val playerClient: OkHttpClient = OkHttpClient.Builder()
        .dns(validatingDns)
        .cookieJar(cookieJar)
        .followRedirects(true)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val response = chain.proceed(request)
            if (response.isRedirect) {
                val to = request.url.resolve(response.header("Location") ?: "")
                if (to != null && isPublicToNonPublicRedirect(request.url, to)) {
                    response.close()
                    throw IOException("Refusing redirect to non-public host ${to.host}")
                }
            }
            response
        }
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Bounded client for [request] (short API/scrape calls): derived from
     * [playerClient] so the cookie jar, redirect policy and per-read
     * timeouts match, but with a total call timeout. [playerClient] itself
     * must stay unbounded for media streaming/downloads (ExoPlayer,
     * DownloadService, AppUpdater). Without a call timeout a trickling
     * server could keep a [request] call alive indefinitely — OkHttp's
     * read timeout resets per chunk and the 8MB body cap only bounds size,
     * not arrival rate. 120s is generous for the text-API callers of
     * [request]; large/binary transfers must use [playerClient] directly
     * (they are not representable as [request]'s capped String body anyway).
     */
    internal val requestClient: OkHttpClient = playerClient.newBuilder()
        .dns(validatingDns)
        .callTimeout(120, TimeUnit.SECONDS)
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
        val overCap: Boolean = false,
    )

    // Reads a text body up to [maxBytes]; returns (body, overCap). On over-cap
    // the read is aborted and "" is returned instead of an unbounded string.
    private fun ResponseBody?.readCappedText(
        maxBytes: Long = MAX_TEXT_BODY_BYTES,
    ): Pair<String, Boolean> {
        val body = this ?: return "" to false
        val source = body.source()
        val buffer = Buffer()
        while (true) {
            val read = source.read(buffer, 8192L)
            if (read == -1L) break
            if (buffer.size > maxBytes) return "" to true
        }
        return buffer.readString(Charsets.UTF_8) to false
    }

    suspend fun get(
        url: String,
        referer: String? = null,
        origin: String? = null,
        cookie: String? = null,
        acceptJson: Boolean = false,
        totalTimeoutMs: Long = SCRAPE_TOTAL_TIMEOUT_MS,
        noCache: Boolean = false,
    ): Page = withContext(Dispatchers.IO) {
        val forceNoCache = noCache || coroutineContext[NoCacheContext.Key] != null
        var current = url.trim().replace(" ", "%20")
        var ref = referer?.takeIf { isValidHeaderValue(it) }
        var lastCode = 0
        var lastType: String? = null
        var initial: HttpUrl? = null
        val boundMs = totalTimeoutMs.coerceIn(500L, SCRAPE_TOTAL_TIMEOUT_MS)
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(boundMs)

        for (attempt in 0 until 8) {
            if (!isAcceptableUrlInput(current)) return@withContext Page(current, "", 0)
            val parsed = current.toHttpUrlOrNull() ?: return@withContext Page(current, "", 0)
            val originUrl = initial ?: parsed.also { initial = it }
            val forwardCreds = mayForwardCredentials(originUrl, parsed)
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
                    if (forceNoCache) {
                        header("Cache-Control", "no-cache, no-store, max-age=0")
                        header("Pragma", "no-cache")
                    }
                    ref?.let { header("Referer", it) }
                    // Explicit Cookie/Origin are credentials for the initial
                    // host only: never re-send them on cross-host hops or an
                    // https->http downgrade (jar cookies stay domain-scoped).
                    if (forwardCreds) {
                        origin?.takeIf { isValidHeaderValue(it) }?.let { header("Origin", it) }
                        cookie?.takeIf { isValidHeaderValue(it) }?.let { header("Cookie", it) }
                    }
                }
                .get()
                .build()

            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
            if (remainingMs <= 0) return@withContext Page(current, "", lastCode, lastType)
            val hopClient = client.newBuilder()
                .connectTimeout(minOf(boundMs, 10_000L), TimeUnit.MILLISECONDS)
                .readTimeout(minOf(boundMs, 30_000L), TimeUnit.MILLISECONDS)
                .callTimeout(minOf(SCRAPE_HOP_TIMEOUT_MS, remainingMs), TimeUnit.MILLISECONDS)
                .build()
            val raw = hopClient.newCall(request).execute().use { response ->
                lastCode = response.code
                lastType = response.header("Content-Type")
                val disposition = response.header("Content-Disposition")
                val location = response.header("Location")
                val type = lastType?.lowercase().orEmpty()
                val binary = type.startsWith("video/") ||
                    type.startsWith("audio/") ||
                    type.contains("octet-stream") ||
                    type.contains("matroska") ||
                    // Direct-media URL (extension/host) even if mislabelled
                    // text-ish, missing, zip or octet-stream variant.
                    Util.isDirectMedia(response.request.url.toString()) ||
                    (disposition?.contains("attachment", ignoreCase = true) == true && !type.contains("text/html"))

                when {
                    response.code in 300..399 && !location.isNullOrBlank() -> {
                        Raw(response.code, location, lastType, disposition, null, response.request.url.toString())
                    }

                    binary -> {
                        Raw(response.code, null, lastType, disposition, null, response.request.url.toString())
                    }

                    else -> {
                        val (body, overCap) = runCatching { response.body.readCappedText() }
                            .getOrDefault("" to false)
                        Raw(
                            response.code, null, lastType, disposition, body,
                            response.request.url.toString(), overCap = overCap,
                        )
                    }
                }
            }

            if (raw.location != null) {
                val nextUrl = parsed.resolve(raw.location)
                    ?: return@withContext Page(current, "", raw.code, lastType)
                if (isPublicToNonPublicRedirect(parsed, nextUrl) ||
                    (parsed.scheme.equals("https", true) && nextUrl.scheme.equals("http", true))
                ) {
                    return@withContext Page(current, "", raw.code, lastType)
                }
                val next = nextUrl.toString()
                if (Util.isDirectMedia(next)) {
                    return@withContext Page(next, "", raw.code, lastType, directUrl = next)
                }
                current = next
                ref = refererForNextHop(parsed, nextUrl)
                continue
            }

            if (raw.overCap) {
                val direct = if (Util.isDirectMedia(raw.finalUrl)) raw.finalUrl else null
                return@withContext Page(raw.finalUrl, "", raw.code, lastType, directUrl = direct)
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
        var ref = referer?.takeIf { isValidHeaderValue(it) }
        var lastCode = 0
        var lastType: String? = null
        var lastLength: Long? = null
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(SCRAPE_TOTAL_TIMEOUT_MS)

        for (attempt in 0 until 6) {
            if (!isAcceptableUrlInput(current)) return@withContext HeadInfo(0, current)
            val parsed = current.toHttpUrlOrNull() ?: return@withContext HeadInfo(0, current)
            val request = Request.Builder()
                .url(parsed)
                .header("User-Agent", UA)
                .header("Accept", "*/*")
                .apply { ref?.let { header("Referer", it) } }
                .head()
                .build()

            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
            if (remainingMs <= 0) break
            val hopClient = client.newBuilder()
                .callTimeout(minOf(SCRAPE_HOP_TIMEOUT_MS, remainingMs), TimeUnit.MILLISECONDS)
                .build()
            var location: String? = null
            hopClient.newCall(request).execute().use { response ->
                lastCode = response.code
                lastType = response.header("Content-Type")
                lastLength = response.header("Content-Length")?.toLongOrNull()
                if (response.code in 300..399) {
                    location = response.header("Location")
                }
            }

            if (!location.isNullOrBlank()) {
                val nextUrl = parsed.resolve(location) ?: break
                if (isPublicToNonPublicRedirect(parsed, nextUrl) ||
                    (parsed.scheme.equals("https", true) && nextUrl.scheme.equals("http", true))
                ) break
                current = nextUrl.toString()
                ref = refererForNextHop(parsed, nextUrl)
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
     * used by Debrid APIs and Nuvio JS plugin fetch(). Runs on the bounded
     * [requestClient] (120s total call timeout, body capped at 8MB): short
     * text API calls only — media/downloads go through [playerClient].
     * Redirects are followed manually (bounded, same 120s total deadline):
     * OkHttp's auto-follow strips Authorization cross-host but forwards other
     * credential headers (X-Plex-Token, Cookie, ...), so sensitive headers are
     * dropped permanently on the first cross-origin hop, Referer is reduced
     * to its origin cross-origin, and a public URL never redirects to a
     * non-public literal host (LAN/loopback SSRF via redirect).
     */
    suspend fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String = "application/x-www-form-urlencoded",
        bodyBytes: ByteArray? = null,
    ): ApiResponse = withContext(Dispatchers.IO) {
        val forceNoCache = coroutineContext[NoCacheContext.Key] != null
        val parsed = parseUrlInput(url) ?: return@withContext ApiResponse(0, url, "")
        var currentMethod = method.trim().uppercase().ifBlank { "GET" }
        if (!isValidMethod(currentMethod)) return@withContext ApiResponse(0, url, "")
        // Raw binary bodies (e.g. the sealed Cinejoy request): keep the bytes
        // verbatim on the first hop and fall back to the text body (if any)
        // after a redirect drops the body.
        var currentBytes: ByteArray? =
            if (currentMethod == "GET" || currentMethod == "HEAD") null else bodyBytes
        var currentBody: String? =
            if (currentMethod == "GET" || currentMethod == "HEAD") null else body
        var carried: Map<String, String> = cleanRequestHeaders(headers)
        var currentUrl = parsed
        var lastCode = 0
        var lastHeaders: Map<String, String> = emptyMap()
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(REQUEST_TOTAL_TIMEOUT_MS)

        for (attempt in 0..MAX_REQUEST_REDIRECTS) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
            if (remainingMs <= 0) return@withContext ApiResponse(0, currentUrl.toString(), "")
            val reqBody = when {
                currentMethod == "GET" || currentMethod == "HEAD" -> null
                currentBytes != null ->
                    currentBytes!!.toRequestBody(contentType.toMediaTypeOrNull())
                currentBody != null ->
                    currentBody!!.toRequestBody(contentType.toMediaTypeOrNull())
                else -> "".toRequestBody(null)
            }
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", UA)
                .header("Accept", "*/*")
            if (forceNoCache && (currentMethod == "GET" || currentMethod == "HEAD")) {
                reqBuilder
                    .header("Cache-Control", "no-cache, no-store, max-age=0")
                    .header("Pragma", "no-cache")
            }
            for ((k, v) in carried) {
                reqBuilder.header(k, v)
            }
            reqBuilder.method(currentMethod, reqBody)
            val hopClient = requestClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(remainingMs, TimeUnit.MILLISECONDS)
                .build()

            var redirectCode = 0
            var location: String? = null
            var finalResponse: ApiResponse? = null
            hopClient.newCall(reqBuilder.build()).execute().use { res ->
                lastCode = res.code
                val hMap = mutableMapOf<String, String>()
                for (name in res.headers.names()) {
                    hMap[name.lowercase()] = res.headers[name].orEmpty()
                }
                lastHeaders = hMap
                val loc = res.header("Location")
                if (res.code in REQUEST_REDIRECT_CODES && !loc.isNullOrBlank() &&
                    attempt < MAX_REQUEST_REDIRECTS
                ) {
                    redirectCode = res.code
                    location = loc
                } else {
                    val (text, _) = runCatching { res.body.readCappedText() }
                        .getOrDefault("" to false)
                    finalResponse = ApiResponse(
                        res.code, res.request.url.toString(), text, hMap,
                    )
                }
            }
            finalResponse?.let { return@withContext it }

            val loc = location
                ?: return@withContext ApiResponse(lastCode, currentUrl.toString(), "", lastHeaders)
            val nextUrl = currentUrl.resolve(loc)
                ?: return@withContext ApiResponse(redirectCode, currentUrl.toString(), "", lastHeaders)
            // Re-validate the resolved redirect target: Location may contain
            // backslashes/control chars that parse differently between OkHttp
            // and Uri.parse (open-redirect/SSRF mismatch).
            if (!isAcceptableUrlInput(nextUrl.toString())) {
                return@withContext ApiResponse(redirectCode, currentUrl.toString(), "", lastHeaders)
            }
            if (isPublicToNonPublicRedirect(currentUrl, nextUrl) ||
                (currentUrl.scheme.equals("https", true) && nextUrl.scheme.equals("http", true))
            ) {
                return@withContext ApiResponse(redirectCode, currentUrl.toString(), "", lastHeaders)
            }
            if (!sameOrigin(currentUrl, nextUrl)) {
                carried = carried.filterKeys { !isSensitiveHeader(it) }
                // 307/308 replay the full body; never carry a caller body
                // (may embed tokens) to a different origin.
                if (redirectCode == 307 || redirectCode == 308) {
                    // Keep the raw sealed bytes on the same-origin 301/302/303
                    // GET replay only; drop on 307/308 cross-origin like text.
                    currentBody = null
                }
                val refKey = carried.keys.firstOrNull { it.equals("Referer", ignoreCase = true) }
                if (refKey != null) {
                    val rewritten = carried.toMutableMap()
                    rewritten[refKey] = originOf(currentUrl)
                    carried = rewritten
                }
            }
            if ((redirectCode == 301 || redirectCode == 302 || redirectCode == 303) &&
                currentMethod != "GET" && currentMethod != "HEAD"
            ) {
                currentMethod = "GET"
                currentBody = null
                currentBytes = null
                carried = carried.filterKeys { !it.equals("Content-Type", ignoreCase = true) }
            }
            currentUrl = nextUrl
        }

        ApiResponse(lastCode, currentUrl.toString(), "", lastHeaders)
    }
}
