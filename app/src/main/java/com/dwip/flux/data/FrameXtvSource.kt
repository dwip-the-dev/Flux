package com.dwip.flux.data

import org.json.JSONObject
import org.json.JSONObject
import java.net.URLEncoder

/**
 * frameXTV (framextv.fun) as a built-in source.
 *
 * The site is a React SPA over its own JSON API; the public host
 * framextv.fun serves the UI only (its /api paths return index.html), and
 * the SPA calls `https://api.framextv.tech` (sibling mirrors .xyz/.cc/.pro/
 * .fun exist; .tech is the SPA's own default). Live-verified endpoints
 * (2026-12-17, JSON, no auth):
 *  - `/api/home` catalogue rows
 *  - `/api/search?q=&type=movie|tv`
 *  - `/api/details?id=&type=`
 *  - `/api/stream?id=&type=[&season=&episode=]` -> `{sources:[{url,
 *    quality, type, server}]}` (HLS through their edge proxy)
 *
 * Ids are TMDB ids. Catalogue [home]/[search] delegate to [TmdbSource] (the
 * same catalogue upstream browses), and playback is [findForStreams] keyed
 * by TMDB id, wired like the other TMDB-keyed sources in the ViewModel.
 * Off by default ([Prefs.framextvSourceEnabled]). Only use results for
 * content you have the right to access.
 */
object FrameXtvSource : Source {
    override val id = SourceId.FRAMEXTV

    const val SOURCE_LABEL = "frameXTV"
    const val API_BASE = "https://api.framextv.tech"
    private const val ORIGIN = "https://framextv.fun"
    private const val MAX_LINKS = 20
    private const val MAX_LABEL_CHARS = 120

    /** User override (Settings → Indexers); blank means the default. */
    @Volatile
    private var overrideBase: String = ""

    fun setOverrideBase(url: String) {
        overrideBase = url.trim().trimEnd('/')
    }

    private fun apiBase(): String = overrideBase.ifBlank { API_BASE }

    /**
     * Keyless cast-with-photos from the site's details API (verified live:
     * `cast[]` carries name, character and a TMDB profile URL). Used by the
     * detail screen when no TMDB API key is configured, so cast portraits
     * don't degrade to initials-only circles.
     */
    suspend fun fetchCastPhotos(rawId: String?, isSeries: Boolean): List<CastMember> {
        val id = normalizeNumericId(rawId) ?: rawId?.trim()?.takeIf {
            it.startsWith("tt", ignoreCase = true) && it.length in 9..15 &&
                it.substring(2).all { c -> c.isDigit() }
        } ?: return emptyList()
        val type = if (isSeries) "tv" else "movie"
        val url = "${apiBase()}/api/details?id=${encode(id)}&type=$type"
        val res = runCatching {
            Http.get(url, referer = "$ORIGIN/", acceptJson = true, totalTimeoutMs = 5_000L)
        }.getOrNull() ?: return emptyList()
        if (res.code !in 200..299 || res.body.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(res.body)
            val arr = root.optJSONArray("cast") ?: return@runCatching emptyList()
            val out = mutableListOf<CastMember>()
            for (i in 0 until minOf(arr.length(), MAX_LINKS)) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim().takeIf { it.isNotBlank() && it != "null" } ?: continue
                val role = obj.optString("character").trim().takeIf { it.isNotBlank() && it != "null" }
                val photo = listOf("profile", "profile_path")
                    .map { obj.optString(it).trim() }
                    .firstOrNull { Http.isAcceptableContentUrl(it) }
                out += CastMember(name = name.take(MAX_LABEL_CHARS), role = role?.take(120), photo = photo)
            }
            out
        }.getOrDefault(emptyList())
    }

    private val NUMERIC_ID_REGEX = Regex("^\\d{1,12}$")

    override suspend fun home(): List<MediaItem> =
        runCatching { TmdbSource.home() }.getOrDefault(emptyList())
            .map { it.copy(source = SourceId.FRAMEXTV) }

    override suspend fun search(query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        return runCatching { TmdbSource.search(query) }.getOrDefault(emptyList())
            .map { it.copy(source = SourceId.FRAMEXTV) }
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        // Series need a concrete episode for their stream route: their files
        // stay empty here and episode playback goes through [findForStreams].
        val files = if (item.kind == MediaKind.SERIES) {
            emptyList()
        } else {
            findForStreams(tmdbId = tmdbIdOf(item), isSeries = false, season = null, episode = null)
        }
        return MediaDetail(
            item = item.copy(source = SourceId.FRAMEXTV),
            synopsis = item.overview,
            backdrop = item.backdrop ?: item.poster,
            files = files,
        )
    }

    // ------------------------------------------------------------ streams

    /**
     * Direct HLS links for one title/episode. Series require an episode;
     * a non-positive/unparseable TMDB id fails closed. Headers carry the
     * site Origin/Referer (their edge proxy is called from the page).
     */
    suspend fun findForStreams(
        tmdbId: String?,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
    ): List<FileLink> {
        val id = normalizeNumericId(tmdbId) ?: return emptyList()
        if (isSeries && (episode == null || episode < 1)) return emptyList()
        if (isSeries && season != null && season < 0) return emptyList()

        val url = buildStreamUrl(id, isSeries, season ?: if (isSeries) 1 else null, episode) ?: return emptyList()
        val res = runCatching { Http.get(url, referer = "$ORIGIN/", acceptJson = true) }.getOrNull()
            ?: return emptyList()
        if (res.code !in 200..299 || res.body.isBlank()) return emptyList()
        val parsed = parseStreamsJson(res.body)
        // The API answers with a 15s pre-roll bumper before the feature
        // (its only source, verified live). The bumper is never the movie:
        // the embed page's own player chains bumper -> feature, so offer
        // the embed page instead of a dead-looking native stream.
        val real = parsed.filterNot { (_, streamUrl, _) -> EmbedLinkExtractor.isBumperUrl(streamUrl) }
        if (real.isEmpty()) {
            val embedPage = embedPageUrl(id, isSeries, season, episode) ?: return emptyList()
            return listOf(
                FileLink(
                    label = "$SOURCE_LABEL · embed",
                    url = embedPage,
                    host = Util.hostOf(embedPage),
                    sourceLabel = SOURCE_LABEL,
                    externalUrl = embedPage,
                ),
            )
        }
        return real
            .take(MAX_LINKS)
            .map { (label, streamUrl, quality) ->
                FileLink(
                    label = label.take(MAX_LABEL_CHARS),
                    url = streamUrl,
                    quality = quality,
                    host = Util.hostOf(streamUrl),
                    sourceLabel = SOURCE_LABEL,
                    directUrl = streamUrl,
                    directHeaders = mapOf("Referer" to "$ORIGIN/", "Origin" to ORIGIN),
                    directIsHls = streamUrl.contains(".m3u8", ignoreCase = true) ||
                        EmbedLinkExtractor.isPlaylist(streamUrl),
                )
            }
    }

    /** The site's own watch page for a title (the player the bumper chains into). */
    internal fun embedPageUrl(id: String, isSeries: Boolean, season: Int?, episode: Int?): String? {
        val clean = normalizeNumericId(id) ?: return null
        return if (isSeries) {
            val ep = episode?.takeIf { it >= 1 } ?: return null
            val se = (season ?: 1).takeIf { it >= 0 } ?: return null
            "$ORIGIN/embed/tv/$clean/$se/$ep"
        } else {
            "$ORIGIN/embed/movie/$clean"
        }
    }

    internal fun buildStreamUrl(id: String, isSeries: Boolean, season: Int?, episode: Int?): String? {
        val clean = normalizeNumericId(id) ?: return null
        val type = if (isSeries) "tv" else "movie"
        return buildString {
            append(apiBase()).append("/api/stream?id=").append(encode(clean))
                .append("&type=").append(type)
            if (isSeries) {
                val ep = episode?.takeIf { it >= 1 } ?: return null
                val se = (season ?: 1).takeIf { it >= 0 } ?: return null
                append("&season=").append(se).append("&episode=").append(ep)
            }
        }
    }

    /**
     * `{sources:[{url, quality, type, server}]}` -> (label, url, quality)
     * triples for usable http(s) sources, deduped by URL. Junk entries are
     * skipped; a malformed payload yields an empty list.
     */
    internal fun parseStreamsJson(rawJson: String): List<Triple<String, String, String?>> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val sources = root.optJSONArray("sources") ?: return emptyList()
        val seen = HashSet<String>()
        val out = mutableListOf<Triple<String, String, String?>>()
        for (i in 0 until minOf(sources.length(), MAX_LINKS * 3)) {
            val o = sources.optJSONObject(i) ?: continue
            val url = o.optString("url").trim()
            if (!Http.isAcceptableContentUrl(url, maxLen = 8192)) continue
            if (!seen.add(url)) continue
            val quality = o.optString("quality").trim().takeIf { it.isNotBlank() && !it.equals("auto", true) }
            val server = o.optString("server").trim().takeIf { it.isNotBlank() }
            val label = listOfNotNull("frameXTV", server, quality).joinToString(" · ")
            out += Triple(label, url, quality)
        }
        return out
    }

    // ------------------------------------------------------------------ helpers

    internal fun tmdbIdOf(item: MediaItem): String? =
        normalizeNumericId(item.id.trim().removePrefix("tmdb:").substringBefore(":").trim())

    internal fun normalizeNumericId(raw: String?): String? {
        val trimmed = raw?.trim()?.removePrefix("tmdb:")?.substringBefore(":")?.trim() ?: return null
        if (!NUMERIC_ID_REGEX.matches(trimmed)) return null
        return trimmed.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
