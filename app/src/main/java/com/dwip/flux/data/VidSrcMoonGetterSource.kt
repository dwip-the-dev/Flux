package com.dwip.flux.data

import com.ead.lib.moongetter.MoonFactory
import com.ead.lib.moongetter.MoonGetter
import com.ead.lib.moongetter.doodstream.factory.DoodstreamFactory
import com.ead.lib.moongetter.facebook.factory.FacebookFactory
import com.ead.lib.moongetter.filemoon.factory.FilemoonFactory
import com.ead.lib.moongetter.fireload.factory.FireloadFactory
import com.ead.lib.moongetter.goodstream.factory.GoodStreamFactory
import com.ead.lib.moongetter.googledrive.factory.GoogleDriveFactory
import com.ead.lib.moongetter.hexload.factory.HexloadFactory
import com.ead.lib.moongetter.lamovie.factory.LaMovieFactory
import com.ead.lib.moongetter.lulustream.factory.LulustreamFactory
import com.ead.lib.moongetter.mailru.factory.MailruFactory
import com.ead.lib.moongetter.mediafire.factory.MediafireFactory
import com.ead.lib.moongetter.mixdrop.factory.MixdropFactory
import com.ead.lib.moongetter.models.Server
import com.ead.lib.moongetter.models.Video
import com.ead.lib.moongetter.models.builder.Engine
import com.ead.lib.moongetter.mp4upload.factory.Mp4UploadFactory
import com.ead.lib.moongetter.okru.factory.OkruFactory
import com.ead.lib.moongetter.onecloudfile.factory.OneCloudFileFactory
import com.ead.lib.moongetter.onefichier.factory.OnefichierFactory
import com.ead.lib.moongetter.pixeldrain.factory.PixeldrainFactory
import com.ead.lib.moongetter.rpmstream.factory.RpmstreamFactory
import com.ead.lib.moongetter.savefiles.factory.SavefilesFactory
import com.ead.lib.moongetter.senvid.factory.SenvidFactory
import com.ead.lib.moongetter.streamtape.factory.StreamtapeFactory
import com.ead.lib.moongetter.streamwish.factory.StreamwishFactory
import com.ead.lib.moongetter.uqload.factory.UqloadFactory
import com.ead.lib.moongetter.vihide.factory.VihideFactory
import com.ead.lib.moongetter.vimeos.factory.VimeosFactory
import com.ead.lib.moongetter.vk.factory.VKFactory
import com.ead.lib.moongetter.voe.factory.VoeFactory
import com.ead.lib.moongetter.xtwitter.factory.XTwitterFactory
import com.ead.lib.moongetter.yourupload.factory.YourUploadFactory
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import java.util.Locale

/**
 * VidSrc embed -> host iframe -> MoonGetter direct-stream pipeline.
 *
 * Search already happened elsewhere (TMDB catalog/search gives us a numeric
 * TMDB id, in Flux carried as [MediaDetail.moviedbId]); this source owns
 * steps 2–3 of the pipeline:
 *
 * 1. Build the VidSrc-style embed URL from the TMDB id
 *    (`<base>/embed/movie?tmdb={id}` or
 *    `<base>/embed/tv?tmdb={id}&season={s}&episode={e}`).
 * 2. Fetch the embed page and find the underlying video-host URL: a static
 *    `<iframe src>` when the provider serves one, or the JS-gated
 *    `data-api` (`vs_src.php`) endpoint whose JSON `src` is the gate/player
 *    URL (the shape vsembed/vidsrc serves today).
 * 3. Hand that URL to MoonGetter, which identifies the host (Streamtape,
 *    Filemoon, Voe, Mp4Upload, Doodstream, …) and returns direct playback
 *    requests. Videos map to instant-play [FileLink]s (directUrl + headers),
 *    so they drop into the existing stream sheet/player unchanged.
 *
 * Everything fails closed to an empty list (house graceful-degradation
 * rule): no TMDB id, a partial season/episode pair, a bot-check embed page,
 * or a host MoonGetter cannot extract all yield no links. When the embed
 * turns out to be the JS-gated VidSrc backend itself, resolution falls back
 * to the already-proven [CineproSource.VidApi] chain, which mints direct
 * CDN URLs for that backend without MoonGetter.
 *
 * Opt-in like the other TMDB-keyed embed sources (off by default, see
 * [Prefs.vidsrcMoonGetterEnabled]). Only use results for content you have
 * the right to access.
 */
object VidSrcMoonGetterSource {

    const val SOURCE_LABEL = "VidSrc · MoonGetter"

    const val DEFAULT_EMBED_BASE = "https://vidsrc.net"

    private const val MAX_LINKS = 20
    private const val MAX_LABEL_CHARS = 120
    private const val MAX_HEADER_VALUE_CHARS = 2048
    private const val MOON_TIMEOUT_MS = 60_000L

    /**
     * MoonGetter server bundle minus Mega/Abyss/Vidguard/GoFile. Those
     * modules are excluded in `app/build.gradle.kts` (Mega/Abyss pull
     * ktor-client-okhttp -> OkHttp 5, overriding the app's OkHttp 4.12, and
     * need a local proxy server lifecycle; deprecated Vidguard pulls Rhino,
     * whose MethodHandle use needs API 26+; GoFile references a Vidguard
     * util class, which R8 reports missing), so the upstream `serverBundle`
     * array — which references their factories — cannot be used; the rest is
     * listed explicitly, mirroring upstream's bundle order.
     */
    private val MOON_FACTORIES: Array<Server.Factory> = arrayOf(
        OnefichierFactory,
        FireloadFactory,
        OneCloudFileFactory,
        DoodstreamFactory,
        FacebookFactory,
        FilemoonFactory,
        GoodStreamFactory,
        GoogleDriveFactory,
        HexloadFactory,
        LaMovieFactory,
        LulustreamFactory,
        MailruFactory,
        RpmstreamFactory,
        MediafireFactory,
        MixdropFactory,
        Mp4UploadFactory,
        OkruFactory,
        PixeldrainFactory,
        SavefilesFactory,
        SenvidFactory,
        StreamtapeFactory,
        StreamwishFactory,
        UqloadFactory,
        VKFactory,
        VihideFactory,
        VimeosFactory,
        VoeFactory,
        XTwitterFactory,
        YourUploadFactory,
    )

    @Volatile
    private var moonGetterInitialized = false

    // ------------------------------------------------------------- embed URLs

    /**
     * VidSrc-style embed URL for a numeric TMDB id, or null when the id or
     * episode identity cannot form one honestly: non-positive ids, a series
     * without both season (≥0; specials are season 0) and episode (≥1), or a
     * non-http(s) [baseUrl]. TMDB id shapes Flux carries (`"550"`,
     * `"tmdb:550"`) are normalized by callers via
     * [CinextmaSource.parseTmdbIdArg] before they get here.
     */
    internal fun buildEmbedUrl(
        tmdbId: Int,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        baseUrl: String = DEFAULT_EMBED_BASE,
    ): String? {
        if (tmdbId <= 0) return null
        val base = baseUrl.trim().trimEnd('/')
        if (!base.startsWith("http://", ignoreCase = true) &&
            !base.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        return if (isSeries) {
            if (season == null || episode == null || season < 0 || episode < 1) {
                null
            } else {
                "$base/embed/tv?tmdb=$tmdbId&season=$season&episode=$episode"
            }
        } else {
            "$base/embed/movie?tmdb=$tmdbId"
        }
    }

    // ------------------------------------------------------------- page mining

    /**
     * Player `<iframe src>` in [html], absolutized against [pageUrl].
     * Blank/placeholder frames (`about:blank`, `javascript:`, `data:`,
     * src-less) are skipped. Embed pages routinely carry ad/tracker frames
     * before the player, so a frame whose id/class mentions "player" wins
     * over document order; with no player-marked frame, the first usable
     * http(s) frame wins. Null when the page carries no static player frame
     * (the JS-gated shape — see [extractDataApiUrl]).
     */
    internal fun extractIframeSrc(html: String, pageUrl: String): String? {
        if (html.isBlank()) return null
        val doc = runCatching { Jsoup.parse(html, pageUrl) }.getOrNull() ?: return null
        val usable = mutableListOf<Pair<Boolean, String>>()
        for (frame in doc.select("iframe[src]")) {
            val raw = frame.attr("src").trim()
            if (!isUsableFrameSrc(raw)) continue
            val resolved = absolutize(pageUrl, frame.absUrl("src").ifBlank { raw })
            if (!isUsableHttpUrl(resolved)) continue
            val marked = frame.attr("id").lowercase(Locale.US).contains("player") ||
                frame.attr("class").lowercase(Locale.US).contains("player")
            usable += marked to resolved
        }
        return (usable.firstOrNull { it.first } ?: usable.firstOrNull())?.second
    }

    /**
     * The `data-api` gate endpoint (`vs_src.php?…`) some embed pages carry
     * instead of a static iframe, absolutized against [pageUrl]. The JSON at
     * that endpoint is `{"src": "<gate/player url>"}` (see
     * [CineproSource.VidApi.parseVsSrcJson]).
     */
    internal fun extractDataApiUrl(html: String, pageUrl: String): String? {
        if (html.isBlank()) return null
        val doc = runCatching { Jsoup.parse(html, pageUrl) }.getOrNull() ?: return null
        val element = doc.select("[data-api]").firstOrNull() ?: return null
        val raw = element.attr("data-api").trim().takeIf { it.isNotBlank() } ?: return null
        val resolved = absolutize(pageUrl, element.absUrl("data-api").ifBlank { raw })
        return resolved.takeIf { isUsableHttpUrl(it) }
    }

    private fun isUsableFrameSrc(raw: String): Boolean {
        if (raw.isBlank()) return false
        val lower = raw.lowercase(Locale.US)
        return !lower.startsWith("about:") &&
            !lower.startsWith("javascript:") &&
            !lower.startsWith("data:") &&
            !lower.startsWith("#")
    }

    private fun isUsableHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank() || trimmed.any { it.isWhitespace() || it.code < 0x20 }) return false
        if (trimmed.length > 8192) return false
        val parsed = runCatching { trimmed.toHttpUrlOrNull() }.getOrNull() ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false
        if (parsed.username.isNotEmpty() || trimmed.contains('\\')) return false
        // Skip loopback/link-local/metadata/ULA targets mined out of pages;
        // those are never legitimate embed player frames or API endpoints.
        return !Http.isNonPublicHost(parsed.host)
    }

    /** Absolutizes [raw] against [pageUrl] for the common relative shapes. */
    private fun absolutize(pageUrl: String, raw: String): String {
        val value = raw.trim()
        if (value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
        ) {
            return value
        }
        if (value.startsWith("//")) {
            val scheme = pageUrl.substringBefore("://", "https")
            return "$scheme:$value"
        }
        if (value.startsWith("/")) {
            return CineproSource.originOf(pageUrl) + value
        }
        return value
    }

    // ------------------------------------------------------------- MoonGetter

    /**
     * Initializes the MoonGetter singleton once, over Flux's OkHttp-backed
     * [FluxMoonClient] and the server bundle minus Mega/Abyss (see
     * [MOON_FACTORIES]; Streamtape, Mp4Upload, Filemoon, Voe, Doodstream, …).
     * Unknown-host resolution fallback stays
     * at its default (enabled): it is what lets rotated host mirrors resolve.
     */
    @Synchronized
    internal fun ensureMoonGetterInitialized() {
        if (moonGetterInitialized) return
        MoonGetter.start(
            MoonFactory.Builder()
                .setClient(FluxMoonClient())
                .setTimeout(MOON_TIMEOUT_MS)
                .setEngine(Engine.Builder().onCore(MOON_FACTORIES).build())
        )
        moonGetterInitialized = true
    }

    private suspend fun extractViaMoonGetter(hostUrl: String): List<FileLink> {
        ensureMoonGetterInitialized()
        val server = guarded { MoonGetter.get(hostUrl) } ?: return emptyList()
        val serverName = runCatching { MoonGetter.identifier(hostUrl) }.getOrNull()
            ?.trim()?.takeIf { it.isNotBlank() }
            ?: server.name
        return videosToFileLinks(serverName, server.videos, referer = hostUrl)
    }

    /**
     * Universal entry point used by [UniversalEmbedResolver]: resolve an
     * arbitrary embed/host page URL (any provider, not just VidSrc mirrors)
     * to direct streams via MoonGetter. Empty when the host is unknown to
     * every extractor — callers fall back to the WebView embed player.
     */
    internal suspend fun resolveHostUrl(hostUrl: String): List<FileLink> =
        extractViaMoonGetter(hostUrl)

    /**
     * Maps MoonGetter [Video]s to instant-play [FileLink]s. Only GET videos
     * with usable http(s) URLs survive (the player cannot replay a POST);
     * duplicates collapse by URL and the result is capped at [MAX_LINKS].
     * Playback headers are preserved through [Http] header validation, and
     * the embed [referer] is added when the extractor did not supply one —
     * most hosts gate the direct file on it.
     */
    internal fun videosToFileLinks(
        serverName: String,
        videos: List<Video>,
        referer: String,
    ): List<FileLink> {
        val cleanServer = serverName.trim()
        val seen = HashSet<String>()
        val out = mutableListOf<FileLink>()
        for (video in videos) {
            if (out.size >= MAX_LINKS) break
            if (!video.request.method.equals("GET", ignoreCase = true)) continue
            val url = video.request.url.trim()
            if (!isUsableHttpUrl(url) || !seen.add(url)) continue
            val quality = video.quality?.trim()?.takeIf { it.isNotBlank() }
                ?: Util.qualityOf(url)
            val label = listOfNotNull(cleanServer.takeIf { it.isNotBlank() }, quality)
                .joinToString(" · ")
                .ifBlank { "VidSrc stream" }
            val headers = LinkedHashMap<String, String>()
            video.request.headers.orEmpty().forEach { (name, value) ->
                val cleanValue = value.trim()
                if (Http.isValidHeader(name, cleanValue)) {
                    headers[name] = cleanValue.take(MAX_HEADER_VALUE_CHARS)
                }
            }
            if (headers.keys.none { it.equals("Referer", ignoreCase = true) } &&
                isUsableHttpUrl(referer)
            ) {
                headers["Referer"] = referer.trim().take(MAX_HEADER_VALUE_CHARS)
            }
            out += FileLink(
                label = Util.cleanLabel(label).take(MAX_LABEL_CHARS),
                url = url,
                quality = quality,
                host = Util.hostOf(url),
                sourceLabel = SOURCE_LABEL,
                likelyHevc10Bit = Util.isLikelyHevc10Bit(label),
                directUrl = url,
                directHeaders = headers,
                directIsHls = url.substringBefore('?').substringBefore('#')
                    .endsWith(".m3u8", ignoreCase = true),
            )
        }
        return out
    }

    // ------------------------------------------------------------- TMDB id resolution

    private val IMDB_ID_REGEX = Regex("(?i)^tt\\d{7,}$")

    /**
     * Pure picking order for TMDB id resolution: an explicit id wins, then
     * the IMDb `/find` result, then the best title-search hit (kind/year
     * aware, via [CinextmaSource.pickTmdbIdFromSearch]). Null when no
     * candidate carries an id — callers fail closed rather than guessing.
     */
    internal fun pickTmdbId(
        explicit: Int?,
        imdbFindId: Int?,
        searchHits: List<MediaItem>,
        title: String,
        year: String?,
        wantSeries: Boolean,
    ): Int? =
        explicit ?: imdbFindId ?: CinextmaSource.pickTmdbIdFromSearch(searchHits, title, year, wantSeries)

    /**
     * Resolves a TMDB id for [fetchStreams]: explicit [tmdbId] first, then
     * IMDb id through TMDB `/find` (Flux's own configured TMDB credential,
     * same as [CinextmaSource]), then a title search. Returns null (fail
     * closed) when nothing resolves — wrong-id embeds would play the wrong
     * title, which is worse than no source at all.
     */
    internal suspend fun resolveTmdbId(
        explicit: Int?,
        imdbId: String?,
        title: String?,
        year: String?,
        wantSeries: Boolean,
    ): Int? {
        explicit?.let { return it }
        val imdb = imdbId?.trim()?.lowercase(Locale.US)?.takeIf { IMDB_ID_REGEX.matches(it) }
        val findId = imdb?.let { guarded { resolveTmdbIdByImdb(it, wantSeries) } }
        if (findId != null) return findId
        val hits = if (!title.isNullOrBlank()) {
            guarded { TmdbSource.search(title) } ?: emptyList()
        } else {
            emptyList()
        }
        return pickTmdbId(null, null, hits, title.orEmpty(), year, wantSeries)
    }

    private suspend fun resolveTmdbIdByImdb(imdbId: String, wantSeries: Boolean): Int? {
        val key = TmdbSource.apiKeyProvider().trim()
        if (key.isBlank()) return null
        val url = CinextmaSource.buildFindUrl(imdbId, key)
        val body = if (TmdbSource.canUseBoundedGet(key)) {
            val page = guarded { Http.get(url, acceptJson = true) } ?: return null
            if (page.code !in 200..299 || page.body.isBlank()) return null
            page.body
        } else {
            val headers = TmdbSource.authHeaders(key) + mapOf("Accept" to "application/json")
            val res = guarded { Http.request(url, headers = headers) } ?: return null
            if (res.code !in 200..299 || res.body.isBlank()) return null
            res.body
        }
        return CinextmaSource.parseFindJson(body, wantSeries)
    }

    // ------------------------------------------------------------- pipeline

    /**
     * Direct streams for a title keyed by TMDB id ([tmdbId] accepts the
     * shapes Flux items carry: `"550"`, `"tmdb:550"`, `MediaDetail.moviedbId`).
     * When no explicit TMDB id is carried, it is resolved from [imdbId]
     * (TMDB `/find`) or [title]/[year] search — see [resolveTmdbId]; when
     * nothing resolves, the result is empty. Series require both [season]
     * and [episode]. See class KDoc for the two shapes handled and the
     * [CineproSource.VidApi] fallback.
     */
    suspend fun fetchStreams(
        tmdbId: String?,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
        imdbId: String? = null,
        title: String? = null,
        year: String? = null,
    ): List<FileLink> {
        val id = resolveTmdbId(
            explicit = CinextmaSource.parseTmdbIdArg(tmdbId),
            imdbId = imdbId,
            title = title,
            year = year,
            wantSeries = isSeries,
        ) ?: return emptyList()
        val embedUrl = buildEmbedUrl(id, isSeries, season, episode) ?: return emptyList()

        val candidates = mutableListOf<String>()
        val page = guarded { Http.get(embedUrl, referer = CineproSource.originOf(embedUrl) + "/") }
        if (page != null && page.code in 200..299 && page.body.isNotBlank()) {
            extractIframeSrc(page.body, embedUrl)?.let { candidates += it }
            val dataApi = extractDataApiUrl(page.body, embedUrl)
            if (dataApi != null) {
                val gatePage = guarded {
                    Http.get(dataApi, referer = embedUrl, acceptJson = true)
                }
                if (gatePage != null && gatePage.code in 200..299 && gatePage.body.isNotBlank()) {
                    CineproSource.VidApi.parseVsSrcJson(gatePage.body)?.let { candidates += it }
                }
            }
        }

        for (candidate in candidates.distinct()) {
            val links = extractViaMoonGetter(candidate)
            if (links.isNotEmpty()) return links
        }

        // JS-gated VidSrc backend (or an embed host MoonGetter does not
        // know): the existing Cinepro chain resolves that backend to direct
        // CDN URLs. It is its own bounded chain; the caller job timeout
        // still applies on top.
        return guarded {
            CineproSource.VidApi.fetch(id.toString(), isSeries, season, episode)
        } ?: emptyList()
    }

    /** Runs [block], swallowing failures to null — but never swallowing cancellation. */
    private suspend fun <T> guarded(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
}
