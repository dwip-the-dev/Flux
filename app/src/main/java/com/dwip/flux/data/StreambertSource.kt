package com.dwip.flux.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Streambert embed providers as a built-in source (clean-room port of the
 * behaviour observed in truelockmc/streambert `src/utils/api.js`).
 *
 * What upstream actually is (verified 2026-12-12): Streambert (an Electron
 * app) does NOT have a search/stream-file API of its own. Its catalogue is
 * TMDB (caller's own TMDB key, `Authorization: Bearer`) and playback is a
 * registry of third-party iframe embed providers addressed by TMDB id
 * (mostly), IMDb id (DeVideoSrc) or Kinopoisk id (KinoHub, movies only).
 * So this source deliberately does not invent a catalogue search: [home] /
 * [search] delegate to [TmdbSource] (Flux's existing TMDB catalogue), and
 * the playable surface is [findForMeta], mirroring the Hdhub4uSource /
 * YtsSource job pattern the ViewModel already uses for built-in sources.
 *
 * Live verification (python requests, no auth on any embed host, all 200
 * `text/html`): vsembed.su, vidfast.vc, aether.ist, embed.vidrift.net,
 * vidnest.fun, devideosrc.co, frembed.uno (redirects to frembed.rest) and
 * on.kinohub.vip all serve embed pages without credentials. TMDB itself
 * returns 401 without a key. Of the probed providers only Vidrift exposed
 * direct `.m3u8` URLs in its static HTML; the rest are JS-driven players.
 *
 * Honest [FileLink] shape, therefore:
 * - When an embed page statically exposes direct media URLs
 *   ([parseDirectMediaUrls]), the returned links carry a real
 *   [FileLink.directUrl] (+ [FileLink.directHeaders] Referer/Origin,
 *   quality/size parsed tolerantly from label/URL when present).
 * - Otherwise the link is the embed page itself (`url` = embed URL,
 *   `directUrl == null`, `externalUrl == null`): it passes
 *   [Util.isPlayableVideoSource] so the generic StreamResolver hop runs on
 *   pick (exactly like HDHub file-host pages), and it is NOT marked
 *   external-only, which `publishBatch` would filter out before display.
 *   JS-obfuscated/encrypted players (see EmbedLinkExtractor for the static
 *   packed-JS cases) fall through to the in-app WebView embed player, which
 *   runs the page's own JS and hands the captured stream to the native
 *   player; if capture never fires the WebView itself keeps playing.
 *   Do NOT add this source to the ViewModel's `directFileSources` set —
 *   that set means "detail() files are directly playable", which embeds
 *   are not; wire a job like the YTS one instead (see integrator report).
 *
 * ID resolution: most providers need a TMDB id and [findForMeta] receives
 * an IMDb id. Resolution order: explicit `tmdbIdOverride` (the ViewModel's
 * `moviedbId`, no network) -> one Wikidata SPARQL query by IMDb id
 * (P345 -> P4947 TMDB movie / P4983 TMDB TV / P2603 Kinopoisk; no auth,
 * verified live for tt0133093 -> 603/301 and tt0944947 -> 1399/464963).
 * Positive results are cached in-memory. Title/year alone cannot address
 * an embed, so id-less calls fail closed to an empty list.
 *
 * Only use results for content you have the right to access.
 */
object StreambertSource : Source {
    override val id = SourceId.STREAMBERT

    internal enum class IdType { TMDB, IMDB, KINOPOISK }

    internal data class EmbedProvider(
        val id: String,
        val label: String,
        val idType: IdType,
        /** Provider origin, also used as Referer/Origin for media requests. */
        val origin: String,
        val moviePath: String,
        /** TV path template, or null for movie-only providers. */
        val tvPath: String?,
        val params: Map<String, String> = emptyMap(),
    )

    // Preference order mirrors the observed upstream registry. The upstream
    // "hianime" entry is intentionally excluded: it is an async placeholder
    // whose URL is just the hianime.at homepage with no id route.
    internal val PROVIDERS: List<EmbedProvider> = listOf(
        EmbedProvider(
            "vidsrc", "VidSrc", IdType.TMDB, "https://vsembed.su",
            moviePath = "/embed/movie/{id}",
            tvPath = "/embed/tv/{id}/{s}/{e}",
            params = mapOf("autoplay" to "1"),
        ),
        EmbedProvider(
            "vidfast", "Vidfast", IdType.TMDB, "https://vidfast.vc",
            moviePath = "/movie/{id}",
            tvPath = "/tv/{id}/{s}/{e}",
            params = mapOf(
                "autoPlay" to "true", "poster" to "true",
                "title" to "true", "pip" to "hide",
            ),
        ),
        EmbedProvider(
            "vidlove", "Vidlove", IdType.TMDB, "https://player.vidlove.cc",
            moviePath = "/embed/movie/{id}",
            tvPath = "/embed/tv/{id}/{s}/{e}",
            params = mapOf(
                "autoplay" to "true", "autonext" to "false", "tour" to "true",
                "showNextEpisode" to "false", "hideautonext" to "true",
                "hidenextbutton" to "true",
            ),
        ),
        EmbedProvider(
            "aether", "Aether", IdType.TMDB, "https://aether.ist",
            moviePath = "/media/tmdb-movie-{id}",
            tvPath = "/media/tmdb-tv-{id}/{s}/{e}",
        ),
        EmbedProvider(
            "vidrift", "Vidrift", IdType.TMDB, "https://embed.vidrift.net",
            moviePath = "/embed/movie/{id}",
            tvPath = "/embed/tv/{id}/{s}/{e}",
            params = mapOf("title" to "true", "hide" to "next,episodes,cast"),
        ),
        EmbedProvider(
            "vidnest", "Vidnest", IdType.TMDB, "https://vidnest.fun",
            moviePath = "/movie/{id}",
            tvPath = "/tv/{id}/{s}/{e}",
        ),
        EmbedProvider(
            "devideosrc", "DeVideoSrc", IdType.IMDB, "https://devideosrc.co",
            moviePath = "/custom/movie/{id}",
            tvPath = "/custom/serial/{id}/{s}/{e}",
            params = mapOf("autoplay" to "1", "muted" to "0"),
        ),
        EmbedProvider(
            "frembed", "Frembed", IdType.TMDB, "https://frembed.uno",
            moviePath = "/embed/movie/{id}",
            tvPath = "/embed/serie/{id}?sa={s}&epi={e}",
        ),
        EmbedProvider(
            "kinohub", "KinoHub", IdType.KINOPOISK, "https://on.kinohub.vip",
            moviePath = "/movie/{id}",
            tvPath = null,
        ),
    )

    private const val SOURCE_LABEL = "Streambert"
    private const val MAX_MEDIA_URLS = 20
    private const val EXTRACTION_TIMEOUT_MS = 6_000L
    private const val WIKIDATA_TIMEOUT_MS = 8_000L
    private const val WIKIDATA_SPARQL = "https://query.wikidata.org/sparql"

    // Descriptive UA: Wikidata throttles generic/browser UAs (429 observed
    // live with a Chrome UA; 200 with this shape and for the same query).
    private const val WIKIDATA_UA = "Flux/0.1 (Android; Streambert embed source)"

    private val IMDB_REGEX = Regex("^tt\\d{7,8}$")
    private val NUMERIC_ID_REGEX = Regex("^\\d{1,12}$")
    private val MEDIA_URL_REGEX = Regex(
        "https?://[^\\s\"'<>\\\\]+?\\.(?:m3u8|mp4|mkv|webm|mpd)(?:\\?[^\\s\"'<>\\\\]*)?",
        RegexOption.IGNORE_CASE,
    )
    private val PROTOCOL_RELATIVE_MEDIA_REGEX = Regex(
        "(?<![A-Za-z0-9:])//[^\\s\"'<>\\\\]+?\\.(?:m3u8|mp4|mkv|webm|mpd)(?:\\?[^\\s\"'<>\\\\]*)?",
        RegexOption.IGNORE_CASE,
    )

    /** Positive IMDb -> (TMDB, Kinopoisk) resolutions, session-scoped. */
    private val resolvedIdCache = ConcurrentHashMap<String, ResolvedIds>()

    internal data class ResolvedIds(
        val tmdbId: String? = null,
        val kinopoiskId: String? = null,
    )

    fun clearIdCache() {
        resolvedIdCache.clear()
    }

    // ------------------------------------------------------------ Source API

    /** Catalogue is TMDB upstream; delegate instead of duplicating it. */
    override suspend fun home(): List<MediaItem> = TmdbSource.home()

    override suspend fun search(query: String): List<MediaItem> = TmdbSource.search(query)

    /**
     * Movie items resolve to embed links immediately. Series items return
     * no files here (embed TV routes are per-episode); the ViewModel job
     * calls [findForMeta] with the concrete season/episode at play time.
     */
    override suspend fun detail(item: MediaItem): MediaDetail {
        val files = if (item.kind == MediaKind.SERIES) {
            emptyList()
        } else {
            findForMeta(
                imdbId = item.imdbId,
                title = item.title,
                year = item.year,
                tmdbIdOverride = tmdbIdOf(item),
            )
        }
        return MediaDetail(
            item = item.copy(source = SourceId.STREAMBERT),
            synopsis = item.overview,
            backdrop = item.backdrop ?: item.poster,
            files = files,
        )
    }

    // ------------------------------------------------------------- findForMeta

    /**
     * Embed [FileLink]s for one title/episode. [title]/[year] are only used
     * for display labels (providers are addressed purely by id); a series
     * call without an episode fails closed because every TV route needs one.
     */
    suspend fun findForMeta(
        imdbId: String?,
        title: String,
        year: String?,
        season: Int? = null,
        episode: Int? = null,
        tmdbIdOverride: String? = null,
    ): List<FileLink> {
        val isSeries = season != null || episode != null
        if (isSeries) {
            if (episode == null || episode < 1) return emptyList()
            if (season != null && season < 0) return emptyList()
        }
        val cleanImdb = normalizeImdbId(imdbId)
        val overrideTmdb = normalizeNumericId(tmdbIdOverride)
        if (cleanImdb == null && overrideTmdb == null) return emptyList()

        val ids = resolveIds(cleanImdb, isSeries, overrideTmdb)
        val seasonEff = if (isSeries) (season ?: 1) else null
        val candidates = PROVIDERS.mapNotNull { provider ->
            buildEmbedUrl(provider, ids.tmdbId, cleanImdb, ids.kinopoiskId, isSeries, seasonEff, episode)
                ?.let { provider to it }
        }
        if (candidates.isEmpty()) return emptyList()

        // Best-effort static extraction per provider, in parallel and
        // time-boxed so one slow/bot-walled embed cannot stall the job;
        // providers without static media keep their embed-page link.
        val extracted: List<List<String>> = coroutineScope {
            candidates.map { (provider, embedUrl) ->
                async {
                    withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) {
                        val page = runCatching {
                            Http.get(embedUrl, referer = provider.origin + "/")
                        }.getOrNull() ?: return@withTimeoutOrNull emptyList()
                        if (page.code !in 200..299 || page.body.isBlank()) {
                            emptyList()
                        } else {
                            // Static regex first, then the generic embed
                            // extractor (packed-JS unpacking included) for
                            // players that hide the playlist in obfuscated JS.
                            (parseDirectMediaUrls(page.body, page.url.ifBlank { embedUrl }) +
                                EmbedLinkExtractor.extract(page.body, page.url.ifBlank { embedUrl }))
                                .distinctBy { it.substringBefore('?') }
                        }
                    } ?: emptyList()
                }
            }.awaitAll()
        }

        val cleanTitle = Util.cleanTitle(title).take(80)
        val out = mutableListOf<FileLink>()
        candidates.forEachIndexed { index, (provider, embedUrl) ->
            val mediaUrls = extracted.getOrElse(index) { emptyList() }
            if (mediaUrls.isNotEmpty()) {
                out += mediaFileLinks(provider, embedUrl, mediaUrls, cleanTitle)
            } else {
                out += embedFileLink(provider, embedUrl, cleanTitle)
            }
        }
        return out
    }

    private fun embedFileLink(provider: EmbedProvider, embedUrl: String, cleanTitle: String): FileLink {
        val label = listOf(cleanTitle, provider.label, "embed")
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        return FileLink(
            label = label,
            url = embedUrl,
            host = Util.hostOf(embedUrl),
            sourceLabel = SOURCE_LABEL,
            directHeaders = headersFor(provider, embedUrl),
            // Embed pages are external-only (browser flow), not playable
            // video sources: without this they passed isPlayableVideoSource
            // and silently failed when tapped in the player.
            externalUrl = embedUrl,
        )
    }

    internal fun mediaFileLinks(
        provider: EmbedProvider,
        embedUrl: String,
        mediaUrls: List<String>,
        cleanTitle: String,
    ): List<FileLink> = mediaUrls.take(MAX_MEDIA_URLS).map { mediaUrl ->
        val format = when {
            mediaUrl.contains(".m3u8", ignoreCase = true) -> "HLS"
            mediaUrl.contains(".mpd", ignoreCase = true) -> "DASH"
            else -> "Direct"
        }
        val quality = Util.qualityOf("$cleanTitle ${provider.label} $mediaUrl")
        val label = listOf(cleanTitle, provider.label, quality, format)
            .filter { !it.isNullOrBlank() }
            .joinToString(" · ")
        FileLink(
            label = label,
            url = embedUrl,
            size = (Util.sizeOf(label) ?: Util.sizeOf(mediaUrl))?.take(32),
            quality = quality,
            host = Util.hostOf(mediaUrl),
            sourceLabel = SOURCE_LABEL,
            directUrl = mediaUrl,
            directHeaders = headersFor(provider, embedUrl),
            directIsHls = mediaUrl.substringBefore('?').lowercase().endsWith(".m3u8"),
        )
    }

    internal fun headersFor(provider: EmbedProvider, embedUrl: String): Map<String, String> =
        mapOf(
            "Referer" to embedUrl,
            "Origin" to provider.origin,
        )

    // ------------------------------------------------------------ URL builders

    internal fun buildEmbedUrl(
        provider: EmbedProvider,
        tmdbId: String?,
        imdbId: String?,
        kinopoiskId: String?,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
    ): String? {
        val rawId = (when (provider.idType) {
            IdType.TMDB -> normalizeNumericId(tmdbId)
            IdType.IMDB -> normalizeImdbId(imdbId)
            IdType.KINOPOISK -> normalizeNumericId(kinopoiskId)
        }) ?: return null

        val template = if (isSeries) {
            val ep = episode?.takeIf { it >= 1 } ?: return null
            val se = (season ?: 1).takeIf { it >= 1 } ?: return null
            val tpl = provider.tvPath ?: return null
            tpl.replace("{id}", rawId).replace("{s}", se.toString()).replace("{e}", ep.toString())
        } else {
            provider.moviePath.replace("{id}", rawId)
        }

        val path = provider.origin + template
        if (provider.params.isEmpty()) return path
        val sep = if (path.contains('?')) "&" else "?"
        val query = provider.params.entries.joinToString("&") { (k, v) ->
            "${encode(k)}=${encode(v)}"
        }
        return path + sep + query
    }

    internal fun buildWikidataSparqlUrl(imdbId: String): String {
        // Callers pass a regex-validated id (see normalizeImdbId); interpolating
        // it into the SPARQL string is therefore safe from quote breakout.
        val query = "SELECT ?tmdbM ?tmdbT ?kp WHERE { " +
            "?item wdt:P345 \"$imdbId\" . " +
            "OPTIONAL { ?item wdt:P4947 ?tmdbM } " +
            "OPTIONAL { ?item wdt:P4983 ?tmdbT } " +
            "OPTIONAL { ?item wdt:P2603 ?kp } } LIMIT 1"
        return "$WIKIDATA_SPARQL?format=json&query=${encode(query)}"
    }

    // ------------------------------------------------------------------- parsers

    /**
     * Absolute direct-media URLs statically present in [html], tolerant of
     * JSON-escaped slashes (`https:\/\/host\/x.m3u8`) and protocol-relative
     * URLs. Deduped by URL-before-query (CDN switch params such as
     * `?cdn=e1` / `?cdn=pl` on the same playlist collapse to the first),
     * capped at [MAX_MEDIA_URLS], document order preserved.
     */
    internal fun parseDirectMediaUrls(html: String, pageUrl: String): List<String> {
        if (html.isBlank()) return emptyList()
        val unescaped = html.replace("\\/", "/").take(2_000_000)
        val scheme = pageUrl.substringBefore("://", "https").takeIf {
            it.equals("http", true) || it.equals("https", true)
        } ?: "https"

        val found = mutableListOf<Pair<Int, String>>()
        MEDIA_URL_REGEX.findAll(unescaped).forEach { found += (it.range.first to it.value) }
        PROTOCOL_RELATIVE_MEDIA_REGEX.findAll(unescaped).forEach {
            found += (it.range.first to "$scheme:${it.value}")
        }
        if (found.isEmpty()) return emptyList()

        val seenPaths = HashSet<String>()
        val out = mutableListOf<String>()
        for ((_, url) in found.sortedBy { it.first }) {
            val clean = url.trim().trimEnd(',', ';', '"', '\'', ')', ']')
            if (clean.isBlank()) continue
            if (!seenPaths.add(clean.substringBefore('?'))) continue
            out += clean
            if (out.size >= MAX_MEDIA_URLS) break
        }
        return out
    }

    /**
     * Parses a Wikidata SPARQL result (`results.bindings[0]` with
     * `tmdbM`/`tmdbT`/`kp` = `{value: "..."}`), tolerantly: bare string or
     * numeric binding values are accepted too. Movie calls read `tmdbM`,
     * series calls `tmdbT`, each falling back to the other key; non-numeric
     * or non-positive values degrade to null instead of throwing.
     */
    internal fun parseWikidataIds(json: String, isSeries: Boolean): ResolvedIds {
        val first = runCatching {
            JSONObject(json)
                .optJSONObject("results")
                ?.optJSONArray("bindings")
                ?.optJSONObject(0)
        }.getOrNull() ?: return ResolvedIds()

        fun binding(key: String): String? {
            val raw = first.opt(key) ?: return null
            val value = if (raw is JSONObject) {
                raw.optString("value").takeIf { it.isNotBlank() }
            } else {
                raw.toString().takeIf { it.isNotBlank() && it != "null" }
            }
            return normalizeNumericId(value)
        }

        val tmdb = if (isSeries) binding("tmdbT") ?: binding("tmdbM")
        else binding("tmdbM") ?: binding("tmdbT")
        return ResolvedIds(tmdbId = tmdb, kinopoiskId = binding("kp"))
    }

    // ------------------------------------------------------------ id resolution

    private suspend fun resolveIds(
        imdbId: String?,
        isSeries: Boolean,
        tmdbOverride: String?,
    ): ResolvedIds {
        if (imdbId == null) return ResolvedIds(tmdbId = tmdbOverride)
        val cacheKey = "$imdbId:${if (isSeries) "tv" else "movie"}"
        resolvedIdCache[cacheKey]?.let { cached ->
            return ResolvedIds(
                tmdbId = tmdbOverride ?: cached.tmdbId,
                kinopoiskId = cached.kinopoiskId,
            )
        }

        val parsed = withTimeoutOrNull(WIKIDATA_TIMEOUT_MS) {
            val res = runCatching {
                Http.request(
                    url = buildWikidataSparqlUrl(imdbId),
                    headers = mapOf(
                        "User-Agent" to WIKIDATA_UA,
                        "Accept" to "application/sparql-results+json",
                    ),
                )
            }.getOrNull() ?: return@withTimeoutOrNull null
            if (res.code !in 200..299 || res.body.isBlank()) {
                null
            } else {
                parseWikidataIds(res.body, isSeries)
            }
        } ?: ResolvedIds()

        if (parsed.tmdbId != null || parsed.kinopoiskId != null) {
            resolvedIdCache[cacheKey] = parsed
        }
        return ResolvedIds(
            tmdbId = tmdbOverride ?: parsed.tmdbId,
            kinopoiskId = parsed.kinopoiskId,
        )
    }

    // ------------------------------------------------------------------ helpers

    internal fun normalizeImdbId(raw: String?): String? {
        val trimmed = raw?.trim()?.lowercase() ?: return null
        return trimmed.takeIf { IMDB_REGEX.matches(it) }
    }

    internal fun normalizeNumericId(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (!NUMERIC_ID_REGEX.matches(trimmed)) return null
        return trimmed.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
    }

    /** TMDB id carried by a TMDB-sourced item id (`tmdb:123:...` / bare numeric). */
    internal fun tmdbIdOf(item: MediaItem): String? =
        normalizeNumericId(
            item.id.trim().removePrefix("tmdb:").substringBefore(":").trim()
        )

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
