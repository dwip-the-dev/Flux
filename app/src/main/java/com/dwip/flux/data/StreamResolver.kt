package com.dwip.flux.data

import com.dwip.flux.FluxApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.decodeBase64
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLDecoder

class StreamResolver {

    private data class Hop(val url: String, val referer: String?, val depth: Int)

    // SQLite-backed resolution cache. Resolvers have no Context field, so this is
    // reached lazily via FluxApp.instance (set in FluxApp.onCreate before any
    // resolver use in production); runCatching keeps cache access a no-op rather
    // than a crash when that is unavailable (e.g. plain unit tests).
    private val localDb: FluxLocalDb? by lazy {
        runCatching { FluxLocalDb(FluxApp.instance) }.getOrNull()
    }

    companion object {
        private val DEAD_HUBCLOUD_HOSTS = setOf(
            "hubcloud.ink",
            "hubcloud.co",
            "hubcloud.cc",
            "hubcloud.me",
            "hubcloud.xyz",
        )

        private const val MAX_TOTAL_TIME_SECONDS = 10L
        private const val MAX_RESOLVE_TIME_MS = 120_000L
        private const val MAX_HOP_DEPTH = 12
        private const val MAX_INLINE_SUBREQUESTS = 12
        private const val WP_HTTP_MAX_RETRIES = 5
        private const val WP_HTTP_RETRY_DELAY_MS = 2000L
        private const val HUBCLOUD_RETRY_DELAY_MS = 2500L

        private val EXTRACTION_PATTERNS = listOf(
            Regex("s\\(\\s*['\"]o['\"]\\s*,\\s*['\"]([^'\"]+)['\"]"),
            Regex("ck\\(\\s*['\"]_wp_http_\\d+['\"]\\s*,\\s*['\"]([^'\"]+)['\"]"),
            Regex("localStorage\\.setItem\\(\\s*['\"]o['\"]\\s*,\\s*['\"]([^'\"]+)['\"]"),
            Regex("['\"]o['\"]\\s*[:=]\\s*['\"]([A-Za-z0-9+/=]{40,})['\"]"),
        )
        private val LONG_B64_RE = Regex("[A-Za-z0-9+/=]{120,}")
        private val HUB_URL_RE = Regex("https?://[^\\s\"'<>]*(?:hubcloud|hubdrive|hubcdn|gdflix)[^\\s\"'<>]*", RegexOption.IGNORE_CASE)
    }

    suspend fun resolve(
        fileUrl: String,
        referer: String? = null,
        hintPrefersMpv: Boolean = false,
        onLog: (String) -> Unit = {},
    ): ResolveResult = withContext(Dispatchers.IO) {
        val log = mutableListOf<String>()
        fun note(line: String) {
            log += line
            onLog(line)
        }

        // Cache hit: skip the whole hop chain. This applies regardless of
        // hintPrefersMpv because cached options already carry the prefersMpv
        // flag stored per-option at serialization time. Any cache/deserialize
        // failure (or a miss) falls through to the live resolution below.
        val cachedOptions = runCatching {
            deserializeOptions(localDb?.getStreamCache(fileUrl))
        }.getOrNull().orEmpty()
        if (cachedOptions.isNotEmpty() && cachedOptions.all { it.url.isNotBlank() }) {
            return@withContext ResolveResult.Success(
                cachedOptions,
                listOf("cache · ${cachedOptions.size} stream(s)"),
            )
        }

        val options = LinkedHashMap<String, StreamOption>()
        val queue = ArrayDeque<Hop>()
        queue.add(Hop(fileUrl, referer, 0))
        val visited = HashSet<String>()
        var lastHubCloud: String? = null
        var retriedGamer = false
        val resolveStartMs = System.currentTimeMillis()

        while (queue.isNotEmpty() && visited.size < 35) {
            // Overall deadline + per-hop depth cap: with 60s per-hop timeouts an unbounded
            // chain could otherwise spin for many minutes after the user cancels/leaves.
            if (System.currentTimeMillis() - resolveStartMs > MAX_RESOLVE_TIME_MS) {
                note("timeout · giving up after ${MAX_RESOLVE_TIME_MS / 1000}s")
                break
            }
            val hop = queue.removeFirst()
            if (hop.depth > MAX_HOP_DEPTH) continue
            val url = hop.url.trim().replace(" ", "%20")
            if (url.isBlank()) continue
            if (!visited.add(url)) continue

            val host = Util.hostOf(url).lowercase()
            if (isDeadHubCloudHost(host)) {
                note("skip dead · $host")
                continue
            }
            // Only http(s) targets may be fetched/queued. Note the initial
            // (depth 0) fileUrl is exempt so users can still paste LAN /
            // loopback media; every later hop (attacker-decoded) must resolve
            // only to public hosts already validated by Http guards.
            if (hop.depth > 0) {
                // Attacker-decoded hops must be public http(s): reject
                // loopback/link-local/metadata and non-http schemes.
                if (!Http.isAcceptableContentUrl(url)) continue
            }

            if (Util.isDirectMedia(url)) {
                addOption(options, StreamOption(labelForDirect(url), url, prefersMpv = hintPrefersMpv || shouldPreferMpv(url)))
                note("direct · $host")
                continue
            }

            note("hop · $host")

            try {
                when {
                    Util.isRedirectorHost(url) -> {
                        var page = Http.get(url, referer = hop.referer)
                        if (page.directUrl != null) {
                            addOption(options, StreamOption(labelForDirect(page.directUrl), page.directUrl, prefersMpv = hintPrefersMpv || shouldPreferMpv(page.directUrl)))
                            note("direct · ${Util.hostOf(page.directUrl)}")
                            continue
                        }
                        if (page.body.length < 300 && hop.referer != null) {
                            runCatching { Http.get(hop.referer) }
                            page = Http.get(url, referer = hop.referer)
                            // The re-fetch can itself redirect straight to media;
                            // without this check its directUrl was discarded and
                            // the (empty) body fell through to HTML extraction.
                            page.directUrl?.let { direct ->
                                addOption(options, StreamOption(labelForDirect(direct), direct, prefersMpv = hintPrefersMpv || shouldPreferMpv(direct)))
                                note("direct · ${Util.hostOf(direct)}")
                            }
                            if (page.directUrl != null) continue
                        }
                        val target = resolveRedirectorHtml(
                            page.body,
                            page.url,
                            ::note,
                            deadlineMs = resolveStartMs + MAX_RESOLVE_TIME_MS,
                        )
                        if (target != null) {
                            note("-> ${Util.hostOf(target)}")
                            queue.add(Hop(target, refererTo(target, page.url), hop.depth + 1))
                        } else {
                            extractRedirect(page.body, page.url)?.let {
                                queue.add(Hop(it, refererTo(it, page.url), hop.depth + 1))
                            }
                        }
                    }

                    host.contains("hblinks") -> {
                        val page = Http.get(url, referer = hop.referer)
                        page.directUrl?.let {
                            addOption(options, StreamOption(labelForDirect(it), it, prefersMpv = hintPrefersMpv || shouldPreferMpv(it)))
                        }
                        val links = Jsoup.parse(page.body, page.url)
                            .select("a[href]")
                            .map { it.absUrl("href").ifBlank { it.attr("href") } }
                            .filter { Util.isHubHost(it) || Util.hostOf(it).lowercase().contains("gdflix") }
                            .distinct()
                            // Same queue bound as the generic branch below: an
                            // unbounded link farm page must not grow the hop
                            // queue far past what the visited cap will process.
                            .take(12)
                        note("hblinks · ${links.size} servers")
                        links.forEach { queue.add(Hop(it, refererTo(it, page.url), hop.depth + 1)) }
                    }

                    host.contains("hubdrive") -> {
                        val page = Http.get(url, referer = hop.referer)
                        page.directUrl?.let {
                            addOption(options, StreamOption(labelForDirect(it), it, prefersMpv = hintPrefersMpv || shouldPreferMpv(it)))
                        }
                        val doc = Jsoup.parse(page.body, page.url)
                        val hub = doc.select("a[href]")
                            .firstOrNull { anchor ->
                                val h = anchor.absUrl("href").ifBlank { anchor.attr("href") }
                                h.contains("hubcloud", ignoreCase = true) ||
                                    h.contains("gdflix", ignoreCase = true) ||
                                    anchor.text().contains("HubCloud", ignoreCase = true)
                            }
                            ?.let { it.absUrl("href").ifBlank { it.attr("href") } }
                        if (!hub.isNullOrBlank()) {
                            queue.add(Hop(hub, refererTo(hub, page.url), hop.depth + 1))
                        } else {
                            extractRedirect(page.body, page.url)?.let {
                                queue.add(Hop(it, refererTo(it, page.url), hop.depth + 1))
                            }
                        }
                    }

                    host.contains("hubcdn") -> {
                        val page = Http.get(url, referer = hop.referer)
                        page.directUrl?.let {
                            addOption(options, StreamOption(labelForDirect(it), it, prefersMpv = hintPrefersMpv || shouldPreferMpv(it)))
                        }
                        val target = decodeHubCdn(page.body, page.url)
                        if (target != null) {
                            if (Util.isDirectMedia(target)) {
                                addOption(options, StreamOption("HubCloud · CDN", target, prefersMpv = hintPrefersMpv || shouldPreferMpv(target)))
                                note("hubcdn -> ${Util.hostOf(target)}")
                            } else {
                                queue.add(Hop(target, refererTo(target, page.url), hop.depth + 1))
                            }
                        } else {
                            extractVideoFromHtml(page.body)?.let {
                                addOption(options, StreamOption("HubCloud · CDN", it, prefersMpv = hintPrefersMpv || shouldPreferMpv(it)))
                            }
                        }
                    }

                    host.contains("gdflix") -> {
                        val page = Http.get(url, referer = hop.referer)
                        page.directUrl?.let {
                            addOption(options, StreamOption("GDFlix · Direct", it, prefersMpv = hintPrefersMpv || shouldPreferMpv(it)))
                        }
                        val gdOptions = parseGdflixPage(page.body, page.url)
                        if (gdOptions.isNotEmpty()) {
                            note("gdflix · ${gdOptions.size} options")
                            for (opt in gdOptions.take(MAX_INLINE_SUBREQUESTS)) {
                                if (System.currentTimeMillis() - resolveStartMs > MAX_RESOLVE_TIME_MS) break
                                if (Util.isDirectMedia(opt.url)) {
                                    addOption(options, opt.copy(prefersMpv = hintPrefersMpv || shouldPreferMpv(opt.url)))
                                } else {
                                    val resolved = resolveFinalOrQueue(opt.url, page.url)
                                    if (resolved != null && Util.isDirectMedia(resolved)) {
                                        addOption(options, opt.copy(url = resolved, isHls = resolved.contains(".m3u8", ignoreCase = true), prefersMpv = hintPrefersMpv || shouldPreferMpv(resolved)))
                                    } else {
                                        queue.add(Hop(resolved ?: opt.url, refererTo(resolved ?: opt.url, page.url), hop.depth + 1))
                                    }
                                }
                            }
                        } else {
                            extractVideoFromHtml(page.body)?.let {
                                addOption(options, StreamOption("GDFlix", it, prefersMpv = hintPrefersMpv || shouldPreferMpv(it)))
                            }
                        }
                    }

                    host.contains("hubcloud") -> {
                        lastHubCloud = url
                        val page = Http.get(url, referer = hop.referer)
                        page.directUrl?.let {
                            addOption(options, StreamOption(labelForDirect(it), it, prefersMpv = hintPrefersMpv || shouldPreferMpv(it)))
                        }
                        if (url.contains("t3dl.php", ignoreCase = true) && page.directUrl != null) {
                            continue
                        }

                        val rawRedirect = extractHubCloudRedirect(page.body, page.url)
                        if (!rawRedirect.isNullOrBlank()) {
                            val redirectUrl = page.url.toHttpUrlOrNull()?.resolve(rawRedirect)?.toString() ?: rawRedirect
                            extractStckCookieName(page.body)?.let { cookieName ->
                                Http.setCookie(redirectUrl, "$cookieName=s4t; Path=/")
                            }
                            queue.add(Hop(redirectUrl, refererTo(redirectUrl, page.url), hop.depth + 1))
                        }
                    }

                    host.contains("gamerxyt") || url.contains("hubcloud.php", ignoreCase = true) -> {
                        // Seed the cookie into the host-scoped jar instead of
                        // passing it as Http.get's `cookie` header: that header
                        // is re-sent on every redirect hop inside Http.get,
                        // leaking `xla=s4t` to whatever host the chain
                        // redirects to. The jar only sends it to this host
                        // (mirrors the stck cookie handling in the hubcloud
                        // branch above).
                        Http.setCookie(url, "xla=s4t; Path=/")
                        val page = Http.get(url, referer = hop.referer ?: lastHubCloud)
                        if (page.directUrl != null) {
                            addOption(options, StreamOption(labelForDirect(page.directUrl), page.directUrl, prefersMpv = hintPrefersMpv || shouldPreferMpv(page.directUrl)))
                            continue
                        }
                        val doc = Jsoup.parse(page.body, page.url)
                        val titleHint = doc.title()
                        val valid = hasValidHubCloudDownloadContent(doc)
                        val expired = page.body.contains("Token Expired", ignoreCase = true) ||
                            page.body.contains("Token Link has been expired", ignoreCase = true)

                        val parsed = if (valid) parseServerPage(page.body, page.url) else emptyList()

                        if (parsed.isNotEmpty()) {
                            for (option in parsed.take(MAX_INLINE_SUBREQUESTS)) {
                                if (System.currentTimeMillis() - resolveStartMs > MAX_RESOLVE_TIME_MS) break
                                resolveServerOption(option, page.url)?.let { resolvedOpt ->
                                    val mpvFlag = hintPrefersMpv || shouldPreferMpv("$titleHint ${resolvedOpt.url}")
                                    addOption(options, resolvedOpt.copy(prefersMpv = mpvFlag))
                                }
                            }
                        } else if ((!valid || expired) && !retriedGamer && lastHubCloud != null) {
                            retriedGamer = true
                            note("token refresh · retrying")
                            delay(HUBCLOUD_RETRY_DELAY_MS)
                            visited.remove(lastHubCloud)
                            // Also un-mark the current GamerXYT hop: if the refreshed HubCloud
                            // page yields the same URL string, the dequeue visited-check
                            // would otherwise silently drop the retry.
                            visited.remove(url)
                            queue.add(Hop(lastHubCloud, null, 0))
                        } else {
                            extractRedirect(page.body, page.url)?.let {
                                queue.add(Hop(it, refererTo(it, page.url), hop.depth + 1))
                            }
                        }
                    }

                    host.contains("pixeldrain") -> {
                        val id = pixelDrainFileId(url).orEmpty()
                        val pdHost = if (host.contains("pixeldrain.dev")) "pixeldrain.dev" else "pixeldrain.com"
                        if (id.isNotBlank()) {
                            val apiUrl = "https://$pdHost/api/file/$id?download"
                            val head = runCatching { Http.head(apiUrl, referer = url) }.getOrNull()
                            if (head == null || head.code in 200..399) {
                                addOption(
                                    options,
                                    StreamOption(
                                        "PixelServer",
                                        apiUrl,
                                        headers = mapOf("Referer" to url),
                                        prefersMpv = hintPrefersMpv || shouldPreferMpv(apiUrl),
                                    ),
                                )
                            } else {
                                note("pixeldrain · ${head.code} dead")
                            }
                        }
                    }

                    else -> {
                        val page = Http.get(url, referer = hop.referer)
                        val direct = page.directUrl
                        if (direct != null) {
                            addOption(options, StreamOption(labelForDirect(direct), direct, prefersMpv = hintPrefersMpv || shouldPreferMpv(direct)))
                            continue
                        }
                        val decodedTarget = resolveRedirectorHtml(
                            page.body,
                            page.url,
                            ::note,
                            deadlineMs = resolveStartMs + MAX_RESOLVE_TIME_MS,
                        )
                        if (decodedTarget != null) {
                            queue.add(Hop(decodedTarget, refererTo(decodedTarget, page.url), hop.depth + 1))
                            continue
                        }
                        val doc = Jsoup.parse(page.body, page.url)
                        doc.select("a[href]")
                            .map { it.absUrl("href").ifBlank { it.attr("href") } }
                            .filter { Util.isHubHost(it) || Util.isFileHost(it) }
                            .distinct()
                            .take(12)
                            .forEach { queue.add(Hop(it, refererTo(it, page.url), hop.depth + 1)) }
                        extractVideoFromHtml(page.body)?.let {
                            // Media lifted out of a page usually sits behind
                            // hotlink protection keyed to that page; without
                            // the Referer the player gets a 403 on the file.
                            addOption(
                                options,
                                StreamOption(
                                    "Direct", it,
                                    headers = mapOf("Referer" to page.url),
                                    prefersMpv = hintPrefersMpv || shouldPreferMpv(it),
                                ),
                            )
                        }
                        // Generic embed-player pages (packed JS, JSON blobs):
                        // the host-specific parsers above do not know these
                        // players, so fall back to static media extraction.
                        // Hotlink protection is keyed to this page, hence the
                        // Referer/Origin headers on every lifted option.
                        val embedHeaders = buildMap {
                            put("Referer", page.url)
                            val origin = Regex("^https?://[^/]+", RegexOption.IGNORE_CASE)
                                .find(page.url)?.value.orEmpty()
                            if (origin.isNotBlank()) put("Origin", origin)
                        }
                        EmbedLinkExtractor.extract(page.body, page.url).forEach { media ->
                            addOption(
                                options,
                                StreamOption(
                                    labelForDirect(media), media,
                                    headers = embedHeaders,
                                    prefersMpv = hintPrefersMpv || shouldPreferMpv(media),
                                ),
                            )
                        }
                        // Player iframes embedded in the page are hops too:
                        // some file pages only expose the stream one frame
                        // deep, and that frame's static HTML may carry it.
                        doc.select("iframe[src]")
                            .map { it.absUrl("src").ifBlank { it.attr("src") } }
                            .filter { it.startsWith("http", ignoreCase = true) && !EmbedLinkExtractor.isAdLikeUrl(it) }
                            .distinct()
                            .take(3)
                            .forEach { queue.add(Hop(it, refererTo(it, page.url), hop.depth + 1)) }
                    }
                }
            } catch (e: CancellationException) {
                // Cancellation must propagate: swallowing it kept hopping/networking after cancel.
                throw e
            } catch (e: Exception) {
                note("  ! ${e.message ?: e.javaClass.simpleName}")
            }
        }

        val finalList = options.values
            .sortedBy { optionPriority(it.label) }
            .toList()

        if (finalList.isEmpty()) {
            ResolveResult.Failure("No playable stream found. The chain may have changed.", log)
        } else {
            // Best-effort 30-minute cache write; a failure here must never
            // affect the result returned below.
            runCatching {
                localDb?.putStreamCache(fileUrl, serializeOptions(finalList), ttlMs = 30 * 60_000L)
            }
            ResolveResult.Success(finalList, log)
        }
    }

    /**
     * Serializes [options] as a JSON array of `{label, url, isHls, prefersMpv,
     * headers}` objects for [FluxLocalDb]'s stream cache. Headers ARE kept:
     * options resolved from hotlink-protected hosts (e.g. a PixelDrain or
     * GDFlix Referer) 403 on replay without them, and the cache TTL (30 min)
     * bounds how stale a Referer can be. `subtitles` stay dropped (resolved
     * options carry none). Options with a blank url are skipped.
     */
    internal fun serializeOptions(options: List<StreamOption>): String {
        val array = JSONArray()
        for (option in options) {
            if (option.url.isBlank()) continue
            array.put(JSONObject().apply {
                put("label", option.label)
                put("url", option.url)
                put("isHls", option.isHls)
                put("prefersMpv", option.prefersMpv)
                put("headers", JSONObject(option.headers))
            })
        }
        return array.toString()
    }

    /**
     * Inverse of [serializeOptions]; tolerant of a null/blank/malformed payload
     * (returns an empty list) and skips entries with a missing/blank url.
     * Legacy cache entries written before `headers` was serialized deserialize
     * with empty headers. Deserialized options always have empty `subtitles`.
     */
    internal fun deserializeOptions(json: String?): List<StreamOption> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            val result = mutableListOf<StreamOption>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val url = obj.optString("url").trim()
                if (url.isBlank()) continue
                // Never replay a cached entry that points at a non-public
                // host: cache is keyed only on fileUrl, so an attacker-
                // influenced first resolution (incl. private-IP directs from
                // earlier SSRF paths) must not be replayed to the player.
                val parsed = url.toHttpUrlOrNull() ?: continue
                if (parsed.scheme != "http" && parsed.scheme != "https") continue
                // Never replay a cached entry pointing at a non-public host
                // (loopback/link-local/metadata), even if an earlier SSRF path
                // produced it.
                if (Http.isNonPublicHost(parsed.host)) continue
                val headers = mutableMapOf<String, String>()
                obj.optJSONObject("headers")?.let { h ->
                    h.keys().forEachRemaining { k ->
                        val v = h.optString(k)
                        if (v.isNotBlank()) headers[k] = v
                    }
                }
                result += StreamOption(
                    label = obj.optString("label").ifBlank { labelForDirect(url) },
                    url = url,
                    isHls = obj.optBoolean("isHls", url.contains(".m3u8", ignoreCase = true)),
                    prefersMpv = obj.optBoolean("prefersMpv", false),
                    headers = headers,
                )
            }
            result.toList()
        }.getOrDefault(emptyList())
    }

    private fun shouldPreferMpv(text: String): Boolean {
        return DeviceCapabilities.prefersMpvFor(text, Util.isLikelyHevc10Bit(text)) ||
            (!DeviceCapabilities.current.decodes4kHevcMain10 &&
                Util.qualityOf(text).equals("4K", ignoreCase = true))
    }

    private fun refererTo(nextUrl: String, prevReferer: String?): String? {
        if (prevReferer.isNullOrBlank()) return null
        val next = nextUrl.toHttpUrlOrNull() ?: return prevReferer
        val prev = prevReferer.toHttpUrlOrNull() ?: return prevReferer
        // Reduce to origin on cross-host hops so query tokens in the previous
        // URL never leak to the next, attacker-chosen host.
        return if (prev.host == next.host) prev.toString() else Http.originOf(prev)
    }

    private suspend fun resolveServerOption(option: StreamOption, referer: String): StreamOption? {
        val url = option.url
        val lower = url.lowercase()

        if (option.label.contains("PixelServer", ignoreCase = true)) {
            val head = runCatching { Http.head(url, referer = referer) }.getOrNull()
            if (head != null && head.code >= 400) return null
            return option
        }

        if (lower.contains("t3dl.php") ||
            lower.contains("gpdl.hubcloud") ||
            lower.contains("pixel.hubcloud") ||
            lower.contains("workers.dev")
        ) {
            val resolved = resolveFinalOrQueue(url, referer) ?: return option
            return option.copy(url = resolved, isHls = resolved.contains(".m3u8", ignoreCase = true))
        }

        return option
    }

    private suspend fun resolveFinalOrQueue(url: String, referer: String): String? {
        val head = runCatching { Http.head(url, referer = referer) }.getOrNull()
        if (head != null) {
            val finalUrl = head.finalUrl
            finalUrl.toHttpUrlOrNull()?.queryParameter("link")?.takeIf { it.startsWith("http") && Http.isAcceptableContentUrl(it) }?.let {
                return it
            }
            if ((Util.isDirectMedia(finalUrl) || head.contentType?.startsWith("video/") == true || head.contentType?.contains("octet-stream") == true) &&
                Http.isAcceptableContentUrl(finalUrl)) {
                return finalUrl
            }
            if (finalUrl != url && Http.isAcceptableContentUrl(finalUrl)) return finalUrl
        }
        val page = runCatching { Http.get(url, referer = referer) }.getOrNull()
        page?.directUrl?.takeIf { Http.isAcceptableContentUrl(it) }?.let { return it }
        page?.url?.toHttpUrlOrNull()?.queryParameter("link")?.takeIf { it.startsWith("http") && Http.isAcceptableContentUrl(it) }?.let {
            return it
        }
        return page?.body?.let { extractVideoFromHtml(it) }?.takeIf { Http.isAcceptableContentUrl(it) }
    }

    /**
     * Whether [host] is (or is a subdomain of) a dead HubCloud domain.
     * The hop dispatch matches hosts by `contains`, so an exact-set
     * membership test let `www.hubcloud.ink`-style hosts slip past the
     * dead check into the hubcloud branch; the dot-boundary suffix test
     * also keeps look-alikes such as `hubcloud.ink.evil.com` or
     * `fakehubcloud.ink` out of the dead set.
     */
    internal fun isDeadHubCloudHost(host: String): Boolean {
        val normalized = host.trim().lowercase()
        if (normalized.isBlank()) return false
        return DEAD_HUBCLOUD_HOSTS.any { dead -> normalized == dead || normalized.endsWith(".$dead") }
    }

    /**
     * Whether [url]'s final path segment ends in `.zip`. Checking the
     * whole URL string (the previous test) also rejected playable
     * streams whose signed query merely contained the substring
     * `.zip` (e.g. `movie.mkv?next=file.zip`), silently dropping an
     * otherwise direct-media option in [addOption].
     */
    internal fun isZipUrl(url: String): Boolean {
        val lastSegment = (url.toHttpUrlOrNull()?.pathSegments?.lastOrNull { it.isNotBlank() }
            ?: url.substringBefore('?').substringBefore('#').substringAfterLast('/'))
            .lowercase()
        return lastSegment.endsWith(".zip")
    }

    private fun addOption(map: LinkedHashMap<String, StreamOption>, option: StreamOption) {
        if (option.url.isBlank()) return
        if (isZipUrl(option.url)) return
        // Only http(s) media URLs: an attacker-controlled redirector page can
        // lift arbitrary schemes/hosts into options without a fetch.
        val parsed = option.url.toHttpUrlOrNull() ?: return
        if (parsed.scheme != "http" && parsed.scheme != "https") return
        // Drop options pointing at non-public hosts (loopback/link-local/
        // metadata), keeping RFC1918 content hosts (TorrServe, local debrid).
        if (Http.isNonPublicHost(parsed.host)) return
        if (!map.containsKey(option.url)) map[option.url] = option
    }

    private fun labelForDirect(url: String): String {
        val host = Util.hostOf(url).lowercase()
        return when {
            host.contains("pixeldrain") -> "PixelServer"
            host.endsWith("r2.cloudflarestorage.com") -> "HubCloud · FSL"
            host.endsWith(".r2.dev") -> "HubCloud · R2 CDN"
            host.contains("googleusercontent") -> "CDN · GDrive"
            url.contains(".m3u8", ignoreCase = true) -> "HLS Stream"
            else -> "Direct"
        }
    }

    internal fun parseServerPage(html: String, baseUrl: String): List<StreamOption> {
        val doc = Jsoup.parse(html, baseUrl)
        val result = mutableListOf<StreamOption>()

        for (anchor in doc.select("a[href]")) {
            val label = anchor.text().trim()
            val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
            if (href.isBlank() || isZipUrl(href)) continue

            when {
                label.contains("FSLv2", ignoreCase = true) -> {
                    result += StreamOption("HubCloud · FSLv2", href)
                }

                label.contains("FSL", ignoreCase = true) -> {
                    result += StreamOption("HubCloud · FSL", href)
                }

                label.contains("T3 Server", ignoreCase = true) || href.contains("t3dl.php", ignoreCase = true) -> {
                    result += StreamOption("HubCloud · T3 Server", href)
                }

                label.contains("PixelServer", ignoreCase = true) -> {
                    val host = Util.hostOf(href).lowercase().let {
                        if (it.contains("pixeldrain.dev")) "pixeldrain.dev" else "pixeldrain.com"
                    }
                    val id = pixelDrainFileId(href)
                    if (!id.isNullOrBlank()) {
                        result += StreamOption(
                            "PixelServer",
                            "https://$host/api/file/$id?download",
                            headers = mapOf("Referer" to href),
                        )
                    }
                }

                label.contains("10Gbps", ignoreCase = true) -> {
                    result += StreamOption("HubCloud · 10Gbps", href)
                }

                label.contains("PDL", ignoreCase = true) -> {
                    val host = Util.hostOf(href).lowercase().let {
                        if (it.contains("pixeldrain.dev")) "pixeldrain.dev" else "pixeldrain.com"
                    }
                    val id = pixelDrainFileId(href)
                    if (!id.isNullOrBlank()) {
                        result += StreamOption(
                            "PixelServer · PDL",
                            "https://$host/api/file/$id?download",
                            headers = mapOf("Referer" to href),
                        )
                    }
                }

                label.contains("Download File", ignoreCase = true) -> {
                    result += StreamOption("HubCloud · Direct", href)
                }

                label.contains("Watch Online", ignoreCase = true) -> {
                    val encoded = href.toHttpUrlOrNull()?.queryParameter("u")
                    val decoded = encoded?.decodeBase64()?.utf8()
                    if (!decoded.isNullOrBlank() && decoded.startsWith("http")) {
                        result += StreamOption("Watch Online", decoded)
                    }
                }
            }
        }

        return result.distinctBy { it.url }
            .sortedBy { optionPriority(it.label) }
    }

    private fun parseGdflixPage(html: String, baseUrl: String): List<StreamOption> {
        val doc = Jsoup.parse(html, baseUrl)
        val result = mutableListOf<StreamOption>()
        for (anchor in doc.select("a[href]")) {
            val text = anchor.text().trim()
            val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
            if (href.isBlank() || isZipUrl(href)) continue
            when {
                text.contains("Instant DL", ignoreCase = true) ||
                    text.contains("Fast Cloud", ignoreCase = true) ||
                    text.contains("Cloud Download", ignoreCase = true) ||
                    text.contains("DIRECT DL", ignoreCase = true) ||
                    href.contains("workers.dev", ignoreCase = true) ||
                    href.contains("r2.cloudflarestorage.com", ignoreCase = true) ||
                    href.contains("googleusercontent.com", ignoreCase = true) -> {
                    result += StreamOption("GDFlix · ${text.ifBlank { "Fast" }}", href)
                }

                text.contains("PixelDrain", ignoreCase = true) || href.contains("pixeldrain", ignoreCase = true) -> {
                    val id = pixelDrainFileId(href).orEmpty()
                    val host = if (href.contains("pixeldrain.dev")) "pixeldrain.dev" else "pixeldrain.com"
                    if (id.isNotBlank()) {
                        result += StreamOption("GDFlix · PixelDrain", "https://$host/api/file/$id?download")
                    }
                }

                href.contains("hubcloud", ignoreCase = true) -> {
                    result += StreamOption("GDFlix · HubCloud", href)
                }
            }
        }
        return result.distinctBy { it.url }
    }

    private fun pixelDrainFileId(url: String): String? =
        url.toHttpUrlOrNull()?.pathSegments?.lastOrNull { it.isNotBlank() }

    private fun optionPriority(label: String): Int = when {
        label.contains("FSLv2", ignoreCase = true) -> 0
        label.contains("FSL", ignoreCase = true) -> 1
        label.contains("T3", ignoreCase = true) -> 2
        label.contains("PixelServer", ignoreCase = true) -> 3
        label.contains("10Gbps", ignoreCase = true) -> 4
        label.contains("R2 CDN", ignoreCase = true) || label.contains("CDN", ignoreCase = true) -> 5
        label.contains("PDL", ignoreCase = true) -> 6
        label.contains("Watch", ignoreCase = true) -> 7
        else -> 8
    }

    private fun hasValidHubCloudDownloadContent(doc: Document): Boolean {
        if (doc.select("#size").isNotEmpty() ||
            doc.select("a:contains(FSL)").isNotEmpty() ||
            doc.select("a:contains(PixelServer)").isNotEmpty() ||
            doc.select("a:contains(T3 Server)").isNotEmpty()
        ) {
            return true
        }
        val selectors = listOf(
            "a#download",
            "a[href*=hubcloud.php]",
            "a[href*=gamerxyt.com]",
            "a[href*=t3dl.php]",
            "a[href*=workers.dev]",
            "a[href*=r2.cloudflarestorage.com]",
            "a[href*=hubcdn]",
            ".download-btn",
            "a.btn.btn-primary",
            ".btn-success",
            ".btn-danger",
        )
        return selectors.any { doc.select(it).isNotEmpty() }
    }

    private fun extractHubCloudRedirect(html: String, baseUrl: String): String? {
        val doc = Jsoup.parse(html, baseUrl)
        doc.select("a[href]")
            .firstOrNull {
                val h = it.absUrl("href")
                h.contains("gamerxyt", ignoreCase = true) ||
                    h.contains("hubcloud.php", ignoreCase = true) ||
                    it.text().contains("Generate", ignoreCase = true) ||
                    it.text().contains("Direct Download", ignoreCase = true)
            }
            ?.absUrl("href")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        val strategies = listOf(
            Regex("var\\s+url\\s*=\\s*['\"](.*?)['\"]"),
            Regex("window\\.location(?:\\.href)?\\s*=\\s*['\"](.*?)['\"]"),
            Regex("location\\.replace\\(['\"](.*?)['\"]\\)"),
            Regex("<meta[^>]*http-equiv=[\"']?refresh[\"']?[^>]*content=[\"']?\\d+;\\s*url=(.*?)[\"']", RegexOption.IGNORE_CASE),
            Regex("document\\.location(?:\\.href)?\\s*=\\s*['\"](.*?)['\"]"),
            Regex("location\\.href\\s*=\\s*['\"](.*?)['\"]"),
            Regex("location\\.assign\\(['\"](.*?)['\"]\\)"),
            Regex("window\\.open\\(['\"](.*?)['\"]"),
            Regex("data-(?:url|href|link)\\s*=\\s*['\"](.*?)['\"]"),
            Regex("var\\s+\\w+\\s*=\\s*['\"]([^'\"]*(?:hubcloud|gamerxyt|hubdrive|hubcdn)[^'\"]*)['\"]"),
            Regex("https?://(?:hubcloud\\.[a-z.]+|hubdrive\\.[a-z.]+|gamerxyt\\.com|hubcdn)[^\\s'\"<>)]+"),
        )

        for (pattern in strategies) {
            val match = pattern.find(html)
            val value = if (match != null && match.groupValues.size > 1 && match.groupValues[1].isNotBlank()) {
                match.groupValues[1]
            } else {
                match?.value
            }
            if (!value.isNullOrBlank()) return value.trim()
        }
        return null
    }

    private fun extractStckCookieName(html: String): String? =
        Regex("stck\\(\\s*['\"](\\w+)['\"]\\s*,").find(html)?.groupValues?.get(1)

    private fun urlWithQueryParam(baseUrl: String, name: String, value: String): String =
        baseUrl.toHttpUrlOrNull()?.newBuilder()?.addQueryParameter(name, value)?.build()?.toString()
            ?: "$baseUrl?$name=${java.net.URLEncoder.encode(value, "UTF-8")}"

    /**
     * [deadlineMs] is an epoch-ms budget for the network legs below
     * (blog_url fetch, wp_http1 timer wait + retries): once it passes,
     * those legs are skipped instead of started, so a redirector page
     * cannot outlive the caller's overall resolve deadline (which the
     * hop loop only re-checks between hops). Pure local decoding (`o`
     * payloads) is unaffected. The default imposes no deadline.
     */
    internal suspend fun resolveRedirectorHtml(
        html: String,
        pageUrl: String,
        note: (String) -> Unit = {},
        deadlineMs: Long = Long.MAX_VALUE,
    ): String? {
        // Pattern-anchored candidates first, then long base64 runs: a decoy
        // blob must not shadow the real payload, and a decodable JSON with
        // none of o/blog_url/wp_http1 must not stop the search.
        for (candidate in extractEncryptedCandidates(html)) {
            val decoded = decodeChain(candidate)
            if (decoded != null) {
                val o = decoded.optString("o").trim()
                if (o.isNotBlank()) {
                    val direct = o.decodeBase64()?.utf8()?.trim()
                    if (!direct.isNullOrBlank() && direct.startsWith("http") && Http.isAcceptableContentUrl(direct)) return direct
                }

                val data = decoded.optString("data").trim()

                val blogUrl = decoded.optString("blog_url").trim()
                if (blogUrl.isNotBlank() && data.isNotBlank() && Http.isAcceptableContentUrl(blogUrl) &&
                    System.currentTimeMillis() < deadlineMs) {
                    note("redirector · blog_url")
                    // Percent-encode the token: raw base64 '+'/'&' in a query string corrupts it server-side.
                    val res = runCatching { Http.get(urlWithQueryParam(blogUrl, "re", data), referer = pageUrl) }.getOrNull()
                    val target = res?.body?.trim()?.takeIf { it.startsWith("http") && Http.isAcceptableContentUrl(it) }
                    if (target != null) return target
                }

                val wpHttp1 = decoded.optString("wp_http1").trim()
                if (wpHttp1.isNotBlank() && data.isNotBlank() && Http.isAcceptableContentUrl(wpHttp1)) {
                    val totalTime = decoded.optString("total_time").toLongOrNull() ?: 0L
                    val capped = totalTime.coerceIn(0L, MAX_TOTAL_TIME_SECONDS)
                    val waitMs = (capped + 3L) * 1000L
                    note("timer · waiting ${(waitMs / 1000)}s")
                    // Never sleep past the caller's deadline, and stop
                    // issuing retries once it has passed. With the default
                    // Long.MAX_VALUE deadline both checks are inert
                    // (remainingMs stays huge, min() keeps waitMs).
                    val remainingMs = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(0L)
                    delay(minOf(waitMs, remainingMs))

                    val token = java.util.Base64.getEncoder().encodeToString(data.toByteArray(Charsets.UTF_8))
                    val retryUrl = urlWithQueryParam(wpHttp1, "re", token)
                    for (attempt in 0 until WP_HTTP_MAX_RETRIES) {
                        if (System.currentTimeMillis() >= deadlineMs) break
                        val res = runCatching { Http.get(retryUrl, referer = pageUrl) }.getOrNull()
                        val body = res?.body.orEmpty()
                        if (body.isNotBlank() && !body.contains("Invalid Request", ignoreCase = true)) {
                            Regex("var\\s+reurl\\s*=\\s*[\"']([^\"']+)[\"']").find(body)?.groupValues?.get(1)
                                ?.takeIf { it.startsWith("http") && Http.isAcceptableContentUrl(it) }?.let { return it }
                            val trimmed = body.trim()
                            if (trimmed.startsWith("http") && Http.isAcceptableContentUrl(trimmed)) return trimmed
                        }
                        if (attempt < WP_HTTP_MAX_RETRIES - 1) {
                            // Never sleep past the deadline (the loop-top check
                            // would only fire after a full retry delay elapsed).
                            val remainingRetryMs = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(0L)
                            if (remainingRetryMs <= 0L) break
                            delay(minOf(WP_HTTP_RETRY_DELAY_MS, remainingRetryMs))
                        }
                    }
                }
            }
            // Decoded JSON had no usable o/blog_url/wp_http1 target: try next candidate.
        }

        Regex("var\\s+reurl\\s*=\\s*[\"']([^\"']+)[\"']").find(html)?.groupValues?.get(1)
            ?.takeIf { it.startsWith("http") && Http.isAcceptableContentUrl(it) }?.let { return it }

        val hubMatches = HUB_URL_RE.findAll(html).toList()
        return hubMatches.lastOrNull()?.value?.takeIf { Http.isAcceptableContentUrl(it) }
    }

    internal fun extractEncryptedCandidates(html: String): List<String> {
        // Pattern order first (document order within each pattern), then long
        // base64 runs in document order; LinkedHashSet gives distinctness and
        // excludes long runs already captured by a pattern.
        val seen = LinkedHashSet<String>()
        for (pattern in EXTRACTION_PATTERNS) {
            for (match in pattern.findAll(html)) {
                if (match.groupValues.size > 1) {
                    val value = match.groupValues[1]
                    if (value.isNotBlank()) seen.add(value)
                }
            }
        }
        for (match in LONG_B64_RE.findAll(html)) {
            val value = match.value
            // Skip mega-runs (bundled JS/CSS base64): decodeChain would burn
            // three decode+parse attempts on megabytes of noise per candidate.
            // Real redirector payloads are small JSONs (hundreds of chars).
            if (value.isNotBlank() && value.length <= 8192) seen.add(value)
        }
        // Bound total work: this also runs on arbitrary pages via the generic
        // hop branch, where a JS-heavy page can carry hundreds of candidates.
        return seen.toList().take(48)
    }

    internal fun extractEncryptedString(html: String): String? =
        extractEncryptedCandidates(html).firstOrNull()

    internal fun decodeChain(payload: String): JSONObject? {
        fun attempt(transform: () -> String): JSONObject? =
            runCatching { JSONObject(transform()) }.getOrNull()

        return attempt { atob(rot13(atob(atob(payload)))) }
            ?: attempt { atob(atob(payload)) }
            ?: attempt { atob(atob(atob(payload))) }
    }

    private fun atob(value: String): String {
        // Accept base64url transport (-_ instead of +/) and missing padding;
        // undecodable input still yields "" per the existing contract.
        val normalized = value.replace('-', '+').replace('_', '/')
        val padded = when (val remainder = normalized.length % 4) {
            0 -> normalized
            else -> normalized + "=".repeat(4 - remainder)
        }
        return padded.decodeBase64()?.utf8().orEmpty()
    }

    private fun rot13(value: String): String = buildString(value.length) {
        for (char in value) {
            append(
                when (char) {
                    in 'a'..'z' -> 'a' + (char - 'a' + 13) % 26
                    in 'A'..'Z' -> 'A' + (char - 'A' + 13) % 26
                    else -> char
                },
            )
        }
    }

    private fun resolveUrlAgainstBase(baseUrl: String?, value: String): String {
        if (baseUrl.isNullOrBlank()) return value
        if (value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) return value
        return baseUrl.toHttpUrlOrNull()?.resolve(value)?.toString() ?: value
    }

    internal fun decodeHubCdn(html: String): String? = decodeHubCdn(html, null)

    internal fun decodeHubCdn(html: String, baseUrl: String?): String? {
        val reurlRaw = Regex("var\\s+reurl\\s*=\\s*[\"']([^\"']+)[\"']")
            .find(html)?.groupValues?.get(1)

        if (!reurlRaw.isNullOrBlank()) {
            val reurl = resolveUrlAgainstBase(baseUrl, reurlRaw)
            if (reurl.contains("/dl/?link=")) {
                reurl.toHttpUrlOrNull()?.queryParameter("link")?.takeIf { it.isNotBlank() }
                    ?.let { return resolveUrlAgainstBase(baseUrl, it) }
            }

            // Extract ?r= from the raw value: resolving first could canonicalize
            // (percent-encode) base64 characters in the query and corrupt it.
            val encoded = Regex("[?&]r=([A-Za-z0-9+/=_-]+)").find(reurlRaw)?.groupValues?.get(1)
            if (encoded != null) {
                val decoded = atob(encoded)
                val link = decoded.toHttpUrlOrNull()?.queryParameter("link")?.takeIf { it.isNotBlank() }
                    ?: Regex("[?&]link=(.+)$").find(decoded)?.groupValues?.get(1)
                        ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                val target = resolveUrlAgainstBase(baseUrl, link ?: decoded)
                if (target.startsWith("http")) return target
            }

            if (reurl.startsWith("http") && !reurl.contains("/dl/?link=")) return reurl
        }

        Regex("<a\\s+id=[\"']vd[\"']\\s+href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.let { return resolveUrlAgainstBase(baseUrl, it) }

        return Regex("https?://[^\\s\"'<>]*googleusercontent\\.com[^\\s\"'<>]*")
            .find(html)?.value
    }

    private fun extractRedirect(html: String, baseUrl: String): String? {
        val patterns = listOf(
            Regex("var\\s+url\\s*=\\s*['\"]([^'\"]+)['\"]"),
            Regex("window\\.location(?:\\.href)?\\s*=\\s*['\"]([^'\"]+)['\"]"),
            Regex("location\\.replace\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)"),
            Regex("document\\.location(?:\\.href)?\\s*=\\s*['\"]([^'\"]+)['\"]"),
            Regex("location\\.href\\s*=\\s*['\"]([^'\"]+)['\"]"),
            Regex("<meta[^>]*http-equiv=[\"']?refresh[\"']?[^>]*content=[\"']?\\d+;\\s*url=([^\"'>]+)", RegexOption.IGNORE_CASE),
        )

        val base = baseUrl.toHttpUrlOrNull()
        for (pattern in patterns) {
            val raw = pattern.find(html)?.groupValues?.get(1)?.trim() ?: continue
            if (raw.startsWith("http")) return raw
            val resolved = base?.resolve(raw)?.toString()
            if (resolved != null) return resolved
        }
        return null
    }

    private fun extractVideoFromHtml(html: String): String? {
        Regex("https?://[^\"'\\s<>]+\\.(?:mp4|m3u8|mkv)[^\"'\\s<>]*", RegexOption.IGNORE_CASE)
            .find(html)?.value?.let { return it }

        return Regex("https?://[^\"'\\s<>]*(?:r2\\.cloudflarestorage\\.com|googleusercontent\\.com|\\.r2\\.dev)[^\"'\\s<>]*")
            .find(html)?.value
    }
}
