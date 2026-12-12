package com.dwip.flux.data

import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.regex.Pattern

/**
 * Cinextma (github.com/wisnuwirayuda15/cinextma) as a built-in source.
 *
 * Upstream is a Next.js streaming front-end, not an addon and not a
 * scraper API: its catalog is TMDB (behind its own server-side TMDB
 * token) and its playback "sources" are third-party embed-player pages
 * addressed by numeric TMDB id (`vidlink.pro/movie/{tmdbId}`,
 * `vidsrc.to/embed/tv/{tmdbId}/{season}/{episode}`, ...). There is no
 * direct file, size, quality or subtitle metadata to port — the embed
 * page is the stream — so links are produced in the same external-only
 * shape PublicDomainReviewSource uses for iframe embeds
 * (`externalUrl == url`, `directUrl == null`), in upstream provider
 * order (recommended providers first, as listed upstream).
 *
 * TMDB-id resolution (the embed templates cannot be keyed by IMDb id
 * or title): an explicit TMDB id wins; then an IMDb id is mapped
 * through TMDB `/find` using Flux's own configured TMDB credential
 * ([TmdbSource.apiKeyProvider], the same key TmdbSource uses); then a
 * TMDB title search filtered by year. Upstream's hosted TMDB proxy is
 * deliberately not used: it rejects cross-origin callers and does not
 * expose `/find` at all (both verified live). With no TMDB credential
 * configured and no explicit TMDB id, [findForMeta] returns empty
 * rather than fabricating URLs keyed by the wrong id space.
 *
 * [home]/[search] delegate to [TmdbSource] (the same catalog upstream
 * browses) and only re-label the source; they are empty while no TMDB
 * credential is configured, exactly like TmdbSource itself.
 *
 * Only use results for content you have the right to access.
 */
object CinextmaSource : Source {
    override val id = SourceId.CINEXTMA

    const val SOURCE_LABEL = "Cinextma"

    private const val TMDB_API_BASE = "https://api.themoviedb.org/3"
    private const val MAX_ITEMS = 1000

    private val IMDB_ID_REGEX = Regex("(?i)^tt\\d{7,}$")

    /**
     * One upstream embed provider: display name plus the movie/TV URL
     * templates keyed by TMDB id (and season/episode). Templates are
     * the upstream `players.ts` shapes, reimplemented here.
     */
    internal data class EmbedProvider(
        val name: String,
        val recommended: Boolean = false,
        val movieUrl: (tmdbId: Int) -> String,
        val tvUrl: (tmdbId: Int, season: Int, episode: Int) -> String,
    )

    internal val providers: List<EmbedProvider> = listOf(
        EmbedProvider(
            "VidLink", recommended = true,
            movieUrl = { id -> "https://vidlink.pro/movie/$id?player=jw&primaryColor=006fee&secondaryColor=a2a2a2&iconColor=eefdec&autoplay=false&startAt=" },
            tvUrl = { id, s, e -> "https://vidlink.pro/tv/$id/$s/$e?player=jw&primaryColor=f5a524&secondaryColor=a2a2a2&iconColor=eefdec&autoplay=false&startAt=" },
        ),
        EmbedProvider(
            "VidLink 2", recommended = true,
            movieUrl = { id -> "https://vidlink.pro/movie/$id?primaryColor=006fee&autoplay=false&startAt=" },
            tvUrl = { id, s, e -> "https://vidlink.pro/tv/$id/$s/$e?primaryColor=f5a524&autoplay=false&startAt=" },
        ),
        EmbedProvider(
            "VidKing", recommended = true,
            movieUrl = { id -> "https://www.vidking.net/embed/movie/$id?color=006fee&autoplay=false" },
            tvUrl = { id, s, e -> "https://www.vidking.net/embed/tv/$id/$s/$e?color=f5a524&autoplay=false" },
        ),
        EmbedProvider(
            "<Embed>",
            movieUrl = { id -> "https://embed.su/embed/movie/$id" },
            tvUrl = { id, s, e -> "https://embed.su/embed/tv/$id/$s/$e" },
        ),
        EmbedProvider(
            "SuperEmbed",
            movieUrl = { id -> "https://multiembed.mov/directstream.php?video_id=$id&tmdb=1" },
            tvUrl = { id, s, e -> "https://multiembed.mov/directstream.php?video_id=$id&tmdb=1&s=$s&e=$e" },
        ),
        EmbedProvider(
            "FilmKu",
            movieUrl = { id -> "https://filmku.stream/embed/$id" },
            tvUrl = { id, s, e -> "https://filmku.stream/embed/series?tmdb=$id&sea=$s&epi=$e" },
        ),
        EmbedProvider(
            "NontonGo",
            movieUrl = { id -> "https://www.nontongo.win/embed/movie/$id" },
            tvUrl = { id, s, e -> "https://www.nontongo.win/embed/tv/$id/$s/$e" },
        ),
        EmbedProvider(
            "AutoEmbed 1",
            movieUrl = { id -> "https://autoembed.co/movie/tmdb/$id" },
            tvUrl = { id, s, e -> "https://autoembed.co/tv/tmdb/$id-$s-$e" },
        ),
        EmbedProvider(
            "AutoEmbed 2",
            movieUrl = { id -> "https://player.autoembed.cc/embed/movie/$id" },
            tvUrl = { id, s, e -> "https://player.autoembed.cc/embed/tv/$id/$s/$e" },
        ),
        EmbedProvider(
            "2Embed",
            movieUrl = { id -> "https://www.2embed.cc/embed/$id" },
            tvUrl = { id, s, e -> "https://www.2embed.cc/embedtv/$id&s=$s&e=$e" },
        ),
        EmbedProvider(
            "VidSrc 1",
            movieUrl = { id -> "https://vidsrc.xyz/embed/movie/$id" },
            tvUrl = { id, s, e -> "https://vidsrc.xyz/embed/tv/$id/$s/$e" },
        ),
        EmbedProvider(
            "VidSrc 2",
            movieUrl = { id -> "https://vidsrc.to/embed/movie/$id" },
            tvUrl = { id, s, e -> "https://vidsrc.to/embed/tv/$id/$s/$e" },
        ),
        EmbedProvider(
            "VidSrc 3",
            movieUrl = { id -> "https://vidsrc.icu/embed/movie/$id" },
            tvUrl = { id, s, e -> "https://vidsrc.icu/embed/tv/$id/$s/$e" },
        ),
        EmbedProvider(
            "VidSrc 4",
            movieUrl = { id -> "https://vidsrc.cc/v2/embed/movie/$id?autoPlay=false" },
            tvUrl = { id, s, e -> "https://vidsrc.cc/v2/embed/tv/$id/$s/$e?autoPlay=false" },
        ),
        EmbedProvider(
            "VidSrc 5", recommended = true,
            movieUrl = { id -> "https://vidsrc.cc/v3/embed/movie/$id?autoPlay=false" },
            tvUrl = { id, s, e -> "https://vidsrc.cc/v3/embed/tv/$id/$s/$e?autoPlay=false" },
        ),
        EmbedProvider(
            "MoviesAPI",
            movieUrl = { id -> "https://moviesapi.club/movie/$id" },
            tvUrl = { id, s, e -> "https://moviesapi.club/tv/$id-$s-$e" },
        ),
    )

    // ------------------------------------------------------------- Source API

    override suspend fun home(): List<MediaItem> =
        runCatching { TmdbSource.home() }.getOrDefault(emptyList())
            .map { it.copy(source = SourceId.CINEXTMA) }

    override suspend fun search(query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        return runCatching { TmdbSource.search(query) }.getOrDefault(emptyList())
            .map { it.copy(source = SourceId.CINEXTMA) }
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        // Metadata (and its fallback) comes from TmdbSource, re-labelled;
        // files are the movie embeds. Series have no single embed URL —
        // a season/episode is required — so their files stay empty here
        // and episode playback goes through [findForMeta] instead.
        val base = runCatching { TmdbSource.detail(item) }.getOrNull()
            ?: return MediaDetail(
                item = item.copy(source = SourceId.CINEXTMA),
                synopsis = item.overview,
                backdrop = item.backdrop ?: item.poster,
                files = emptyList(),
            )
        val enriched = base.item.copy(source = SourceId.CINEXTMA)
        val series = enriched.kind == MediaKind.SERIES ||
            enriched.rawType?.trim()?.lowercase(Locale.US) in setOf("series", "tv", "anime")
        // Series skip resolution entirely: no embed is built without an episode.
        val tmdbId = if (series) {
            null
        } else {
            resolveTmdbId(
                explicit = parseTmdbIdArg(base.moviedbId) ?: parseTmdbIdArg(enriched.id),
                imdbId = enriched.imdbId ?: item.imdbId,
                title = enriched.title,
                year = enriched.year ?: item.year,
                wantSeries = false,
            )
        }
        return base.copy(
            item = enriched,
            files = if (series || tmdbId == null) {
                emptyList()
            } else {
                buildEmbedLinks(tmdbId, season = null, episode = null)
            },
        )
    }

    // ------------------------------------------------------------ findForMeta

    /**
     * Embed links for a title, resolved to a TMDB id first (see class
     * doc). [season]/[episode] must be supplied together: every TV
     * embed template needs both, so a partial pair fails closed to an
     * empty list instead of guessing season 1. [tmdbId] accepts the
     * shapes Flux items carry (`"550"`, `"tmdb:550"`,
     * [MediaDetail.moviedbId]) and, when present, skips resolution.
     */
    suspend fun findForMeta(
        imdbId: String?,
        title: String,
        year: String?,
        season: Int? = null,
        episode: Int? = null,
        tmdbId: String? = null,
    ): List<FileLink> {
        if ((season == null) != (episode == null)) return emptyList()
        val resolved = resolveTmdbId(
            explicit = parseTmdbIdArg(tmdbId),
            imdbId = imdbId,
            title = title,
            year = year,
            wantSeries = season != null,
        ) ?: return emptyList()
        return buildEmbedLinks(resolved, season, episode)
    }

    private suspend fun resolveTmdbId(
        explicit: Int?,
        imdbId: String?,
        title: String,
        year: String?,
        wantSeries: Boolean,
    ): Int? {
        explicit?.let { return it }
        val imdb = imdbId?.trim()?.lowercase(Locale.US)
            ?.takeIf { IMDB_ID_REGEX.matches(it) }
        if (imdb != null) {
            resolveTmdbIdByImdb(imdb, wantSeries)?.let { return it }
        }
        val hits = runCatching { TmdbSource.search(title) }.getOrDefault(emptyList())
        return pickTmdbIdFromSearch(hits, title, year, wantSeries)
    }

    private suspend fun resolveTmdbIdByImdb(imdbId: String, wantSeries: Boolean): Int? {
        val key = TmdbSource.apiKeyProvider().trim()
        if (key.isBlank()) return null
        val url = buildFindUrl(imdbId, key)
        val body = if (TmdbSource.canUseBoundedGet(key)) {
            val page = runCatching { Http.get(url, acceptJson = true) }.getOrNull() ?: return null
            if (page.code !in 200..299 || page.body.isBlank()) return null
            page.body
        } else {
            val headers = TmdbSource.authHeaders(key) + mapOf("Accept" to "application/json")
            val res = runCatching { Http.request(url, headers = headers) }.getOrNull() ?: return null
            if (res.code !in 200..299 || res.body.isBlank()) return null
            res.body
        }
        return parseFindJson(body, wantSeries)
    }

    // ------------------------------------------------------------- URL builders

    /**
     * TMDB `/find` URL for an IMDb id. The v3 key (if any) rides the
     * query via [TmdbSource.authQuery]; a JWT-shaped v4 token never
     * enters the URL (it travels as a Bearer header instead).
     */
    internal fun buildFindUrl(imdbId: String, key: String): String {
        val base = "$TMDB_API_BASE/find/${encode(imdbId.trim())}" +
            "?external_source=imdb_id&language=en-US"
        val query = TmdbSource.authQuery(key)
        return if (query.isBlank()) base else "$base&$query"
    }

    internal fun movieEmbedUrl(provider: EmbedProvider, tmdbId: Int): String =
        provider.movieUrl(tmdbId)

    internal fun tvEmbedUrl(provider: EmbedProvider, tmdbId: Int, season: Int, episode: Int): String =
        provider.tvUrl(tmdbId, season, episode)

    // ------------------------------------------------------------- pure helpers

    /** Numeric TMDB id from `"550"` / `"tmdb:550"` / `"tmdb:550:tv"` shapes, else null. */
    internal fun parseTmdbIdArg(raw: String?): Int? =
        raw?.trim()?.removePrefix("tmdb:")?.substringBefore(":")?.trim()
            ?.toIntOrNull()?.takeIf { it > 0 }

    /**
     * First TMDB id in a `/find` payload (`movie_results[]` /
     * `tv_results[]`), preferring the array for the requested kind.
     * Tolerant: numeric-string ids parse, junk entries are skipped,
     * malformed payloads yield null.
     */
    internal fun parseFindJson(rawJson: String, wantSeries: Boolean): Int? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val preferred = root.optJSONArray(if (wantSeries) "tv_results" else "movie_results")
        val other = root.optJSONArray(if (wantSeries) "movie_results" else "tv_results")
        return firstIdOf(preferred) ?: firstIdOf(other)
    }

    private fun firstIdOf(arr: org.json.JSONArray?): Int? {
        if (arr == null) return null
        for (i in 0 until minOf(arr.length(), MAX_ITEMS)) {
            val id = arr.optJSONObject(i)?.optTolerantInt("id", -1)?.takeIf { it > 0 }
            if (id != null) return id
        }
        return null
    }

    /**
     * Picks a TMDB id from TmdbSource search hits: kind must match
     * [wantSeries] when such a hit exists, year within ±1 when both
     * sides carry one, and the title must match (see [titleMatches]).
     */
    internal fun pickTmdbIdFromSearch(
        hits: List<MediaItem>,
        title: String,
        year: String?,
        wantSeries: Boolean,
    ): Int? {
        val wantYear = year?.trim()?.toIntOrNull()
        val candidates = hits.mapNotNull { hit ->
            val tmdbId = parseTmdbIdArg(hit.id) ?: return@mapNotNull null
            Triple(tmdbId, hit, hit.kind == MediaKind.SERIES)
        }
        val ordered = candidates.sortedBy { candidate ->
            // Kind-matching hits first; stable within each kind group.
            if (candidate.third == wantSeries) 0 else 1
        }
        for ((tmdbId, hit, _) in ordered) {
            val hitYear = hit.year?.trim()?.toIntOrNull()
            if (wantYear != null && hitYear != null && kotlin.math.abs(hitYear - wantYear) > 1) continue
            if (!titleMatches(hit.title, title)) continue
            return tmdbId
        }
        return null
    }

    /**
     * Whether a search-hit title matches the wanted title: substring,
     * or every >2-char word present. Short titles (all words ≤2 chars,
     * e.g. "Up") require a bounded whole-phrase match so the vacuous
     * `all {}` cannot accept the first hit whatever it is.
     */
    internal fun titleMatches(itemTitle: String, title: String): Boolean {
        val wanted = title.trim().take(512)
        if (wanted.isEmpty() || itemTitle.isBlank()) return false
        val longWords = wanted.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }
        if (longWords.isNotEmpty()) {
            return itemTitle.contains(wanted, ignoreCase = true) ||
                longWords.all { itemTitle.contains(it, ignoreCase = true) }
        }
        // Short title: no plain substring check (it would match inside
        // longer words); only a bounded whole-phrase match counts.
        return Regex("(?i)(?<![A-Za-z0-9])${Pattern.quote(wanted)}(?![A-Za-z0-9])")
            .containsMatchIn(itemTitle.take(8192))
    }

    /**
     * Embed [FileLink]s for [tmdbId] in provider order. A TV link set
     * requires both season (≥0, specials are season 0) and episode
     * (≥1); a partial or out-of-range pair, or a non-positive id,
     * yields an empty list. Links carry no quality/size/subtitles —
     * embed providers expose none of that in their page URL.
     */
    internal fun buildEmbedLinks(tmdbId: Int, season: Int?, episode: Int?): List<FileLink> {
        if (tmdbId <= 0) return emptyList()
        if ((season == null) != (episode == null)) return emptyList()
        if (season != null && episode != null && (season < 0 || episode < 1)) return emptyList()
        return providers.map { provider ->
            val url = if (season != null && episode != null) {
                provider.tvUrl(tmdbId, season, episode)
            } else {
                provider.movieUrl(tmdbId)
            }
            FileLink(
                label = if (provider.recommended) "${provider.name} · Recommended" else provider.name,
                url = url,
                host = Util.hostOf(url),
                sourceLabel = SOURCE_LABEL,
                externalUrl = url,
            )
        }
    }

    // ------------------------------------------------------------- probing

    internal fun isUsableProbeCode(code: Int): Boolean = code in 200..399

    /**
     * Filters [links] to those whose url is in [usableUrls]. When
     * nothing probed usable the original list is returned unchanged:
     * embed hosts routinely challenge scripted probes (403) while
     * still playing in a browser, so an all-fail probe must not
     * suppress every provider.
     */
    internal fun probeFiltered(links: List<FileLink>, usableUrls: Set<String>): List<FileLink> {
        if (usableUrls.isEmpty()) return links
        val kept = links.filter { it.url in usableUrls }
        return kept.ifEmpty { links }
    }

    /**
     * Opt-in provider liveness check (HEAD via [Http.head], bounded to
     * [maxProbes] links). Not called by [findForMeta]: probing 16 embed
     * hosts on every playback lookup is slow and, per above, unreliable.
     */
    suspend fun probeProviders(
        links: List<FileLink>,
        maxProbes: Int = 16,
    ): List<FileLink> {
        val usable = HashSet<String>()
        for (link in links.take(maxProbes.coerceAtLeast(0))) {
            val code = runCatching { Http.head(link.url) }.getOrNull()?.code ?: continue
            if (isUsableProbeCode(code)) usable.add(link.url)
        }
        return probeFiltered(links, usable)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
