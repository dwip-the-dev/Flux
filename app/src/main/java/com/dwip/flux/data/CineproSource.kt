package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Built-in port of four [cinepro-org/core](https://github.com/cinepro-org/core)
 * provider extractors (OMSS providers), reimplemented clean-room in Kotlin
 * from their observed HTTP behaviour. All four are TMDB-keyed: upstream
 * providers receive a TMDB id (plus season/episode for TV), never a title
 * search, so [findForMeta] needs the caller's TMDB id ([tmdbId], e.g.
 * FluxViewModel's `moviedbId`) and returns empty without one.
 *
 * Extractors (nested objects, in the order [findForMeta] tries them):
 * 1. [VidApi] — VidSrc/VidApi `api.php` backend. Legacy plain-JSON endpoint
 *    first, then the current vsembed.ru token chain
 *    (`vs_src.php` -> landing `CFG.playerUrl` -> player `window.CONFIG`
 *    single-use `apiToken` -> `&stream_urls&api_token=`). Yields direct
 *    mp4/mkv/hls file links plus `default_subs`. When the backend answers
 *    with protection on, `stream_urls` is a ChaCha20 string only the site's
 *    per-window WASM decryptor (vsdec.wasm) can open; that path is detected
 *    and skipped (empty result), plain-array responses are parsed.
 *    Live-verified 2026-12-12: metadata + token chain + encrypted payload
 *    shapes; legacy host currently 404s.
 * 2. [VidRock] — item id AES-CBC-encrypted into `vidrock.net/api/...`;
 *    named-server JSON, optional `hls2.vdrk.site` second hop behind
 *    `proxy.vidrock.store/`, subtitles from `sub.vdrk.site`.
 *    Live-verified: routes/shape + a real subtitle entry; server URLs were
 *    empty for every tested title (fails closed).
 * 3. [CineSu] — direct HLS manifest by TMDB id, HEAD-verified before use.
 *    Live-verified: `cine.su` now redirects to koddo.to and the upstream
 *    `/v1/stream/master/...` path 404s there, so this currently yields
 *    nothing; kept as the documented upstream pattern, fail-closed.
 * 4. [Icefy] — `streams.icefy.top/{movie|tv}/...` returns `{"stream": ...}`.
 *    Live-verified: every tested id answered 404
 *    `{"error":"No suitable backup"}` (degraded upstream, fails closed).
 *
 * No auth/keys are required by any ported extractor (the VidApi token is
 * minted anonymously per play page render). Everything is GET/HEAD through
 * [Http]; failures degrade to an empty list. Deliberately NOT a
 * [Source]: wiring (a `SourceId`, a prefs toggle, a fetch job) is left to
 * the integrator, who calls [findForMeta] next to the HDHub4u/4KHDHub jobs.
 *
 * Only use results for content you have the right to access.
 */
object CineproSource {

    internal const val MAX_STREAMS = 50
    internal const val MAX_SUBS = 50
    internal const val MAX_SERVERS = 32
    internal const val MAX_CDN_RESOLVES = 4
    internal const val MAX_LABEL_CHARS = 512

    /**
     * All CinePro extractors for one title/episode, fail-closed per extractor.
     *
     * @param tmdbId numeric TMDB id (also accepts `"tmdb:27205"` / `"tmdb/27205"`);
     *   when absent it is resolved from [imdbId] (TMDB `/find`) or
     *   [title]/[year] search via [VidSrcMoonGetterSource.resolveTmdbId] —
     *   without that, titles whose meta lacks `moviedb_id` made this whole
     *   source invisible.
     * @param isSeries true for TV; season/episode are then required — a
     *   series call without them returns empty rather than a movie stream.
     *   Season 0 specials are valid.
     */
    suspend fun findForMeta(
        imdbId: String? = null,
        tmdbId: String? = null,
        title: String = "",
        year: String? = null,
        isSeries: Boolean = false,
        season: Int? = null,
        episode: Int? = null,
    ): List<FileLink> = findForMetaStreaming(imdbId, tmdbId, title, year, isSeries, season, episode) {}

    /**
     * Streaming variant of [findForMeta]: [onBatch] fires per extractor as
     * soon as it returns, so a slow later extractor (or the caller's job
     * timeout) can never discard earlier extractors' results — the old
     * all-or-nothing return lost everything when the budget expired.
     * Returns the same deduped/sorted aggregate as [findForMeta].
     */
    suspend fun findForMetaStreaming(
        imdbId: String? = null,
        tmdbId: String? = null,
        title: String = "",
        year: String? = null,
        isSeries: Boolean = false,
        season: Int? = null,
        episode: Int? = null,
        onBatch: suspend (List<FileLink>) -> Unit,
    ): List<FileLink> {
        val tmdb = normalizeTmdbId(tmdbId)
            ?: VidSrcMoonGetterSource.resolveTmdbId(null, imdbId, title, year, isSeries)?.toString()
            ?: return emptyList()
        val tv = isSeries || season != null
        if (tv && (season == null || episode == null || season < 0 || episode < 1)) {
            return emptyList()
        }
        val s = if (tv) season else null
        val e = if (tv) episode else null

        val out = mutableListOf<FileLink>()
        suspend fun collect(block: suspend () -> List<FileLink>) {
            val res = try {
                block()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                // Fail closed per extractor: one dead upstream must not
                // lose the fields the others returned.
                emptyList()
            }
            if (res.isNotEmpty()) {
                out += res
                onBatch(res)
            }
        }

        collect { VidApi.fetch(tmdb, tv, s, e) }
        collect { VidRock.fetch(tmdb, tv, s, e) }
        collect { CineSu.fetch(tmdb, tv, s, e) }
        collect { Icefy.fetch(tmdb, tv, s, e) }
        if (out.isEmpty()) return emptyList()

        val deduped = Util.deduplicateStreams(out)
        return Util.sortStreams(deduped, DeviceCapabilities.current.decodes4kHevcMain10)
    }

    /** Bare numeric TMDB id from `"27205"`, `"tmdb:27205"` or `"tmdb/27205"`; else null. */
    internal fun normalizeTmdbId(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.startsWith("tt", ignoreCase = true)) return null
        val match = TMDB_ID_REGEX.matchEntire(trimmed) ?: return null
        return match.groupValues[1].takeIf { it.isNotBlank() }
    }

    private val TMDB_ID_REGEX = Regex("(?i)^(?:tmdb[/:])?(\\d{1,12})$")

    internal fun isHttpUrl(raw: String?): Boolean {
        val v = raw?.trim().orEmpty()
        return (v.startsWith("https://", ignoreCase = true) || v.startsWith("http://", ignoreCase = true)) &&
            Http.isAcceptableContentUrl(v)
    }

    /** Tolerant scalar read: strings as-is, numbers via toString (status_code arrives both ways). */
    internal fun scalarString(obj: JSONObject, key: String): String? = when (val v = obj.opt(key)) {
        null, JSONObject.NULL -> null
        is String -> v.takeIf { it.isNotBlank() && it != "null" }
        is Number -> v.toString()
        is Boolean -> v.toString()
        else -> null
    }

    internal fun encodeQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    internal fun pathBeforeQuery(url: String): String =
        url.substringBefore('?').substringBefore('#')

    /** `scheme://host[:port]` of [url], or "" when unparsable. */
    internal fun originOf(url: String): String {
        val trimmed = url.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd < 0) return ""
        val rest = trimmed.substring(schemeEnd + 3)
        val hostPort = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (hostPort.isBlank()) return ""
        return trimmed.substring(0, schemeEnd + 3) + hostPort
    }

    internal fun cleanLabel(raw: String): String =
        Util.cleanLabel(raw).take(MAX_LABEL_CHARS)

    // ------------------------------------------------------------------
    // VidApi / VidSrc backend (api.php)
    // ------------------------------------------------------------------

    internal object VidApi {
        const val SOURCE_LABEL = "CinePro · VidSrc"

        private const val LEGACY_API = "https://streamdata.vaplayer.ru/api.php"
        private const val LEGACY_REFERER = "https://brightpathsignals.com/"
        private const val VS_EMBED = "https://vsembed.ru"

        suspend fun fetch(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): List<FileLink> {
            // Legacy plain endpoint: one GET, discarded when it 404s (it
            // currently does) in favour of the live token chain below.
            val legacyPage = runCatching {
                Http.get(
                    buildLegacyUrl(tmdbId, isSeries, season, episode),
                    referer = LEGACY_REFERER,
                    origin = LEGACY_REFERER.trimEnd('/'),
                    acceptJson = true,
                )
            }.getOrNull()
            if (legacyPage != null && legacyPage.code in 200..299 && legacyPage.body.isNotBlank()) {
                val legacy = parseStreamUrlsJson(legacyPage.body, LEGACY_REFERER)
                if (legacy.isNotEmpty()) return legacy
            }

            // Live chain (each hop verified 2026-12-12):
            // 1. vs_src.php mints a per-title gate URL on a pool host.
            val vsSrc = runCatching {
                Http.get(
                    buildVsSrcUrl(tmdbId, isSeries, season, episode),
                    referer = buildEmbedUrl(tmdbId, isSeries, season, episode),
                    acceptJson = true,
                )
            }.getOrNull() ?: return emptyList()
            if (vsSrc.code !in 200..299 || vsSrc.body.isBlank()) return emptyList()
            val gateUrl = parseVsSrcJson(vsSrc.body) ?: return emptyList()

            // 2. Landing page carries window.CFG with the real player URL.
            val landing = runCatching {
                Http.get(gateUrl, referer = "$VS_EMBED/", acceptJson = true)
            }.getOrNull() ?: return emptyList()
            if (landing.code !in 200..299 || landing.body.isBlank()) return emptyList()
            val playerRelative = extractJsObject(landing.body, "CFG")
                ?.let { scalarString(it, "playerUrl") }
                ?.takeIf { it.isNotBlank() } ?: return emptyList()
            val playerUrl = resolveAgainst(gateUrl, playerRelative)

            // 3. Player page carries window.CONFIG: the stream API URL and a
            //    single-use, IP/episode-bound apiToken.
            val player = runCatching {
                Http.get(playerUrl, referer = gateUrl, acceptJson = true)
            }.getOrNull() ?: return emptyList()
            if (player.code !in 200..299 || player.body.isBlank()) return emptyList()
            val config = extractJsObject(player.body, "CONFIG") ?: return emptyList()
            val api = scalarString(config, "api")?.takeIf { isHttpUrl(it) } ?: return emptyList()
            val token = scalarString(config, "apiToken")?.takeIf { it.isNotBlank() } ?: return emptyList()
            val separator = if (api.contains('?')) "&" else "?"
            val streamUrl = api + separator + "api_token=" + encodeQuery(token)

            val streamPage = runCatching {
                Http.get(streamUrl, referer = playerUrl, acceptJson = true)
            }.getOrNull() ?: return emptyList()
            if (streamPage.code !in 200..299 || streamPage.body.isBlank()) return emptyList()
            return parseStreamUrlsJson(streamPage.body, playerUrl)
        }

        internal fun buildLegacyUrl(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): String = buildString {
            append(LEGACY_API)
            append("?tmdb=").append(encodeQuery(tmdbId))
            if (isSeries) {
                append("&type=tv")
                if (season != null && episode != null) {
                    append("&season=").append(season)
                    append("&episode=").append(episode)
                }
            } else {
                append("&type=movie")
            }
        }

        /** Embed page URL, sent as the Referer for the vs_src.php mint call. */
        internal fun buildEmbedUrl(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): String = if (isSeries) {
            "$VS_EMBED/embed/tv?tmdb=${encodeQuery(tmdbId)}&season=${season ?: 1}&episode=${episode ?: 1}"
        } else {
            "$VS_EMBED/embed/movie?tmdb=${encodeQuery(tmdbId)}"
        }

        internal fun buildVsSrcUrl(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): String = if (isSeries) {
            "$VS_EMBED/vs_src.php?type=tv&id=${encodeQuery(tmdbId)}&season=${season ?: 1}&episode=${episode ?: 1}"
        } else {
            "$VS_EMBED/vs_src.php?type=movie&id=${encodeQuery(tmdbId)}"
        }

        /** `{"src": "https://<pool>/embed/..."}` gate response; null when absent/non-http. */
        internal fun parseVsSrcJson(json: String): String? = runCatching {
            val root = JSONObject(json)
            scalarString(root, "src")?.trim()?.takeIf { isHttpUrl(it) }
        }.getOrNull()

        /**
         * The balanced-brace JSON object assigned to `window.<varName> = {...};`
         * in a player/landing page. String-aware so braces inside quoted
         * values (and `\uXXXX` escapes, which JSONObject then decodes) are safe.
         */
        internal fun extractJsObject(html: String, varName: String): JSONObject? {
            if (html.isBlank() || varName.isBlank()) return null
            val marker = Regex("window\\.${Regex.escape(varName)}\\s*=\\s*\\{")
            val match = marker.find(html) ?: return null
            var depth = 0
            var inString = false
            var escaped = false
            val start = match.range.last // index of '{'
            var i = start
            while (i < html.length) {
                val c = html[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                } else when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return runCatching { JSONObject(html.substring(start, i + 1)) }.getOrNull()
                        }
                    }
                }
                i++
            }
            return null
        }

        internal fun resolveAgainst(baseUrl: String, value: String): String {
            val v = value.trim()
            if (isHttpUrl(v)) return v
            val origin = originOf(baseUrl)
            if (origin.isEmpty()) return v
            return if (v.startsWith("/")) origin + v else "$origin/$v"
        }

        /**
         * `api.php?...&stream_urls` response -> direct file links.
         *
         * Shapes (all live/upstream verified):
         * - `{"status_code":404}` (numeric, no data) -> empty.
         * - metadata only (no `stream_urls`, e.g. without the flag) -> empty.
         * - `data.stream_urls` **array** of http URLs (legacy/plain) -> links,
         *   quality from `file_name`, subtitles from top-level `default_subs`.
         * - `data.stream_urls` **string** (protection on: ChaCha20-WASM
         *   encrypted, with sibling `vs.wasm_url`) -> empty; see class KDoc.
         */
        internal fun parseStreamUrlsJson(json: String, referer: String): List<FileLink> {
            val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
            if (scalarString(root, "status_code") != "200") return emptyList()
            val data = root.optJSONObject("data") ?: return emptyList()
            val urls = when (val su = data.opt("stream_urls")) {
                is JSONArray -> (0 until minOf(su.length(), MAX_STREAMS)).mapNotNull { i ->
                    su.optString(i).trim().takeIf { isHttpUrl(it) }
                }
                else -> return emptyList() // encrypted string / missing: fail closed
            }.distinct().take(MAX_STREAMS)
            if (urls.isEmpty()) return emptyList()

            val fileName = scalarString(data, "file_name").orEmpty()
            val title = scalarString(data, "title").orEmpty()
            val filePart = fileName.substringAfterLast('/').trim()
            val label = cleanLabel(filePart.ifBlank { title }.ifBlank { "VidSrc stream" })
            val quality = Util.qualityOf(fileName) ?: Util.qualityOf(title)
            val subs = parseDefaultSubs(root.optJSONArray("default_subs"))
            val headers = if (referer.isBlank()) {
                emptyMap()
            } else {
                mapOf("Referer" to referer.take(2048))
            }

            return urls.map { url ->
                FileLink(
                    label = label,
                    url = url,
                    quality = quality ?: Util.qualityOf(url),
                    host = Util.hostOf(url),
                    sourceLabel = SOURCE_LABEL,
                    likelyHevc10Bit = Util.isLikelyHevc10Bit("$label $fileName"),
                    directUrl = url,
                    directHeaders = headers,
                    directIsHls = pathBeforeQuery(url).endsWith(".m3u8", ignoreCase = true),
                    subtitles = subs,
                )
            }
        }

        /** Top-level `default_subs: [{lang, code, url}]` (`code` preferred, e.g. "en"). */
        internal fun parseDefaultSubs(arr: JSONArray?): List<SubtitleTrack> {
            if (arr == null) return emptyList()
            val out = mutableListOf<SubtitleTrack>()
            for (i in 0 until minOf(arr.length(), MAX_SUBS)) {
                val sub = arr.optJSONObject(i) ?: continue
                val url = scalarString(sub, "url")?.trim() ?: continue
                if (!isHttpUrl(url)) continue
                val lang = scalarString(sub, "code")?.trim()?.lowercase()
                    ?.takeIf { it.isNotBlank() }
                    ?: scalarString(sub, "lang")?.trim()?.lowercase()?.take(3)
                    ?: "en"
                out += SubtitleTrack(url = url, lang = lang, source = SOURCE_LABEL)
            }
            return out
        }
    }

    // ------------------------------------------------------------------
    // VidRock
    // ------------------------------------------------------------------

    internal object VidRock {
        const val SOURCE_LABEL = "CinePro · VidRock"

        private const val BASE = "https://vidrock.net"
        private const val SUB_BASE = "https://sub.vdrk.site"
        private const val PROXY_PREFIX = "https://proxy.vidrock.store/"
        private const val CDN_HOST = "hls2.vdrk.site"

        // 32-byte AES passphrase; IV is its first 16 bytes (upstream encrypt.ts).
        private val PASSPHRASE = "x7k9mPqT2rWvY8zA5bC3nF6hJ2lK4mN9".toByteArray(Charsets.UTF_8)

        internal data class RockServer(
            val name: String,
            val url: String,
            val language: String,
            val type: String,
        )

        suspend fun fetch(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): List<FileLink> {
            val page = runCatching {
                Http.get(
                    buildStreamsUrl(tmdbId, isSeries, season, episode),
                    referer = "$BASE/",
                    origin = BASE,
                    acceptJson = true,
                )
            }.getOrNull() ?: return emptyList()
            if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
            val servers = parseServersJson(page.body)
            if (servers.isEmpty()) return emptyList()

            val links = mutableListOf<FileLink>()
            var cdnResolves = 0
            for (server in servers) {
                if (links.size >= MAX_STREAMS) break
                if (Util.hostOf(server.url).contains(CDN_HOST, ignoreCase = true)) {
                    if (cdnResolves >= MAX_CDN_RESOLVES) continue
                    cdnResolves++
                    val cdnPage = runCatching {
                        Http.get(server.url, referer = "$BASE/", acceptJson = true)
                    }.getOrNull() ?: continue
                    if (cdnPage.code !in 200..299 || cdnPage.body.isBlank()) continue
                    for ((cdnUrl, resolution) in parseCdnJson(cdnPage.body)) {
                        if (links.size >= MAX_STREAMS) break
                        val resolved = unwrapProxyUrl(cdnUrl)
                        if (!isHttpUrl(resolved)) continue
                        val label = cleanLabel(
                            listOf(server.name, server.language, resolution)
                                .filter { it.isNotBlank() }
                                .joinToString(" "),
                        ).ifBlank { "VidRock stream" }
                        links += FileLink(
                            label = label,
                            url = resolved,
                            quality = qualityFromResolution(resolution),
                            host = Util.hostOf(resolved),
                            sourceLabel = SOURCE_LABEL,
                            likelyHevc10Bit = Util.isLikelyHevc10Bit(label),
                            directUrl = resolved,
                            directHeaders = mapOf(
                                "Referer" to "https://lok-lok.cc/",
                                "Origin" to "https://lok-lok.cc",
                            ),
                            directIsHls = pathBeforeQuery(resolved)
                                .endsWith(".m3u8", ignoreCase = true),
                        )
                    }
                } else {
                    val label = cleanLabel(
                        listOf(server.name, server.language, server.type)
                            .filter { it.isNotBlank() }
                            .joinToString(" "),
                    ).ifBlank { "VidRock stream" }
                    links += FileLink(
                        label = label,
                        url = server.url,
                        quality = Util.qualityOf(server.url) ?: qualityFromResolution(server.type),
                        host = Util.hostOf(server.url),
                        sourceLabel = SOURCE_LABEL,
                        likelyHevc10Bit = Util.isLikelyHevc10Bit(label),
                        directUrl = server.url,
                        directHeaders = mapOf("Referer" to "$BASE/"),
                        directIsHls = pathBeforeQuery(server.url)
                            .endsWith(".m3u8", ignoreCase = true),
                    )
                }
            }
            if (links.isEmpty()) return emptyList()

            val subs = fetchSubtitles(tmdbId, isSeries, season, episode)
            if (subs.isEmpty()) return links
            return links.map { it.copy(subtitles = subs) }
        }

        private suspend fun fetchSubtitles(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): List<SubtitleTrack> {
            val page = runCatching {
                Http.get(
                    buildSubtitlesUrl(tmdbId, isSeries, season, episode),
                    referer = "$BASE/",
                    acceptJson = true,
                )
            }.getOrNull() ?: return emptyList()
            if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
            return parseSubtitlesJson(page.body)
        }

        internal fun buildItemId(tmdbId: String, isSeries: Boolean, season: Int?, episode: Int?): String =
            if (isSeries) "${tmdbId}_${season ?: 1}_${episode ?: 1}" else tmdbId

        internal fun buildStreamsUrl(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): String {
            val kind = if (isSeries) "tv" else "movie"
            return "$BASE/api/$kind/${encryptItemId(buildItemId(tmdbId, isSeries, season, episode))}"
        }

        internal fun buildSubtitlesUrl(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): String = if (isSeries) {
            "$SUB_BASE/v2/tv/${encodeQuery(tmdbId)}/${season ?: 1}/${episode ?: 1}"
        } else {
            "$SUB_BASE/v2/movie/${encodeQuery(tmdbId)}"
        }

        /**
         * AES-256-CBC (PKCS7 padding == PKCS5 for AES), key = passphrase bytes,
         * IV = first 16 passphrase bytes; base64url without padding.
         * Verified against the live route: encryptItemId("27205") is accepted
         * by `GET /api/movie/<enc>` (200 JSON).
         */
        internal fun encryptItemId(itemId: String): String {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(PASSPHRASE, "AES"),
                IvParameterSpec(PASSPHRASE.copyOf(16)),
            )
            val encrypted = cipher.doFinal(itemId.toByteArray(Charsets.UTF_8))
            return base64Encode(encrypted)
                .replace('+', '-')
                .replace('/', '_')
                .trimEnd('=')
        }

        /** `{"Nova":{"url":...,"language":...,"type":...}, ...}`; blank urls skipped, name-sorted. */
        internal fun parseServersJson(json: String): List<RockServer> {
            val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
            val out = mutableListOf<RockServer>()
            val keys = mutableListOf<String>()
            root.keys().forEachRemaining { keys += it }
            for (name in keys.sorted().take(MAX_SERVERS)) {
                val entry = root.optJSONObject(name) ?: continue
                val url = scalarString(entry, "url")?.trim().orEmpty()
                if (!isHttpUrl(url)) continue
                out += RockServer(
                    name = name.take(64),
                    url = url,
                    language = scalarString(entry, "language").orEmpty().take(64),
                    type = scalarString(entry, "type").orEmpty().take(64),
                )
            }
            return out
        }

        /** CDN second hop: `[{"url": ..., "resolution": "1080"}, ...]`. */
        internal fun parseCdnJson(json: String): List<Pair<String, String>> {
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
            val out = mutableListOf<Pair<String, String>>()
            for (i in 0 until minOf(arr.length(), MAX_STREAMS)) {
                val entry = arr.optJSONObject(i) ?: continue
                val url = scalarString(entry, "url")?.trim() ?: continue
                if (!isHttpUrl(url)) continue
                val resolution = scalarString(entry, "resolution")
                    ?: scalarString(entry, "quality").orEmpty()
                out += url to resolution.trim()
            }
            return out
        }

        /**
         * `https://proxy.vidrock.store/<percent-encoded real url>` unwrapping;
         * anything else passes through. Uses decodeURIComponent semantics
         * (`+` stays literal, unlike form decoding).
         */
        internal fun unwrapProxyUrl(url: String): String {
            val trimmed = url.trim()
            if (!trimmed.startsWith(PROXY_PREFIX, ignoreCase = true)) return trimmed
            val encoded = trimmed.substring(PROXY_PREFIX.length).trimStart('/')
            if (encoded.isBlank()) return trimmed
            return runCatching {
                URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
            }.getOrDefault(encoded)
        }

        /** `[{"label": "English", "file": "https://.../English.vtt"}, ...]` (live-verified shape). */
        internal fun parseSubtitlesJson(json: String): List<SubtitleTrack> {
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
            val out = mutableListOf<SubtitleTrack>()
            for (i in 0 until minOf(arr.length(), MAX_SUBS)) {
                val entry = arr.optJSONObject(i) ?: continue
                val file = scalarString(entry, "file")?.trim()
                    ?: scalarString(entry, "url")?.trim()
                    ?: continue
                if (!isHttpUrl(file)) continue
                val label = scalarString(entry, "label")?.trim().orEmpty()
                val lang = label.lowercase().substringBefore(' ').trim()
                    .filter { it.isLetter() }
                    .take(3)
                    .takeIf { it.length >= 2 } ?: "en"
                out += SubtitleTrack(
                    url = file,
                    lang = lang,
                    source = if (label.isBlank()) SOURCE_LABEL else "$SOURCE_LABEL · $label",
                )
            }
            return out
        }

        /** `"1080"` / `"1080p"` -> normalized Flux quality ("1080p", 2160p -> "4K"). */
        internal fun qualityFromResolution(raw: String): String? {
            val digits = raw.filter { it.isDigit() }
            if (digits.isBlank()) return Util.qualityOf(raw)
            return Util.qualityOf("${digits}p") ?: "${digits}p"
        }

        private fun base64Encode(bytes: ByteArray): String {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            val sb = StringBuilder((bytes.size + 2) / 3 * 4)
            var i = 0
            while (i < bytes.size) {
                val b0 = bytes[i].toInt() and 0xFF
                val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else 0
                val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xFF else 0
                sb.append(alphabet[b0 ushr 2])
                sb.append(alphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
                sb.append(if (i + 1 < bytes.size) alphabet[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
                sb.append(if (i + 2 < bytes.size) alphabet[b2 and 0x3F] else '=')
                i += 3
            }
            return sb.toString()
        }
    }

    // ------------------------------------------------------------------
    // CineSu (direct HLS manifest by TMDB id)
    // ------------------------------------------------------------------

    internal object CineSu {
        const val SOURCE_LABEL = "CinePro · CineSu"

        private const val BASE = "https://cine.su"
        private const val REFERER = "https://cine.su/en/watch"

        suspend fun fetch(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): List<FileLink> {
            if (isSeries && (season == null || episode == null)) return emptyList()
            val url = buildManifestUrl(tmdbId, isSeries, season, episode)
            val head = runCatching { Http.head(url, referer = REFERER) }.getOrNull()
                ?: return emptyList()
            if (head.code != 200) return emptyList()
            return listOf(
                FileLink(
                    label = "1080p HLS",
                    url = url,
                    quality = "1080p",
                    host = Util.hostOf(url),
                    sourceLabel = SOURCE_LABEL,
                    directUrl = url,
                    directHeaders = mapOf("Referer" to REFERER, "Origin" to BASE),
                    directIsHls = true,
                ),
            )
        }

        internal fun buildManifestUrl(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): String = if (isSeries) {
            "$BASE/v1/stream/master/tv/${encodeQuery(tmdbId)}/${season ?: 1}/${episode ?: 1}.m3u8"
        } else {
            "$BASE/v1/stream/master/movie/${encodeQuery(tmdbId)}.m3u8"
        }
    }

    // ------------------------------------------------------------------
    // Icefy (TMDB -> {"stream": url})
    // ------------------------------------------------------------------

    internal object Icefy {
        const val SOURCE_LABEL = "CinePro · Icefy"

        private const val BASE = "https://streams.icefy.top"

        suspend fun fetch(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): List<FileLink> {
            if (isSeries && (season == null || episode == null)) return emptyList()
            val page = runCatching {
                Http.get(
                    buildApiUrl(tmdbId, isSeries, season, episode),
                    referer = BASE,
                    origin = BASE,
                    acceptJson = true,
                )
            }.getOrNull() ?: return emptyList()
            if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
            val stream = parseStreamJson(page.body) ?: return emptyList()
            return listOf(
                FileLink(
                    label = "1080p HLS",
                    url = stream,
                    quality = "1080p",
                    host = Util.hostOf(stream),
                    sourceLabel = SOURCE_LABEL,
                    directUrl = stream,
                    directHeaders = mapOf("Referer" to BASE, "Origin" to BASE),
                    directIsHls = pathBeforeQuery(stream).endsWith(".m3u8", ignoreCase = true),
                ),
            )
        }

        internal fun buildApiUrl(
            tmdbId: String,
            isSeries: Boolean,
            season: Int?,
            episode: Int?,
        ): String = if (isSeries) {
            "$BASE/tv/${encodeQuery(tmdbId)}/${season ?: 1}/${episode ?: 1}"
        } else {
            "$BASE/movie/${encodeQuery(tmdbId)}"
        }

        /** `{"stream": "https://..."}`; the degraded-upstream error shape yields null. */
        internal fun parseStreamJson(json: String): String? = runCatching {
            val root = JSONObject(json)
            scalarString(root, "stream")?.trim()?.takeIf { isHttpUrl(it) }
        }.getOrNull()
    }
}
