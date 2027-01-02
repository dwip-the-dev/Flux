package com.dwip.flux.data

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Cinejoy (cinejoy.pk) as a built-in source.
 *
 * The site is a SvelteKit SPA over TMDB metadata; the real stream resolver
 * lives on `https://api.wing.st` and the seal/unseal helper on
 * `https://enc-dec.app`. Live-verified chain (2027-01-02):
 *
 *  1. `GET https://api.wing.st/servers` -> `{servers:[{name,status,4k}]}`
 *  2. Seal the resolver URL: `GET https://enc-dec.app/api/enc-cinejoy?url=<enc>`
 *     -> `{result:{data,state}}`
 *  3. `POST https://api.wing.st/g` with the base64url-decoded `data` bytes
 *     (octet-stream) -> encrypted bytes
 *  4. `POST https://enc-dec.app/api/dec-cinejoy` `{text:<b64url(bytes)>,state}`
 *     -> `{result:{data:{stream:[{type:"hls",playlist:"https://lightspeed.st/…/master.m3u8", captions:[…]}]}}}`
 *  5. The final playlist needs `Origin`/`Referer: https://cinejoy.pk/`.
 *
 * Catalogue [home]/[search] delegate to [TmdbSource] (same TMDB catalogue the
 * site browses); playback is [findForStreams] keyed by TMDB id, wired like the
 * other TMDB-keyed sources in the ViewModel. Off by default
 * ([Prefs.cinejoySourceEnabled]); the base URL is the site origin
 * (`https://cinejoy.pk`) exposed as an override in Settings → Indexers.
 */
object CinejoySource : Source {
    override val id = SourceId.CINEJOY

    const val SOURCE_LABEL = "Cinejoy"
    const val DEFAULT_BASE = "https://cinejoy.pk"
    const val DEFAULT_API = "https://api.wing.st"
    const val ENC_BASE = "https://enc-dec.app"
    private const val ORIGIN = "https://cinejoy.pk"
    private const val MAX_LINKS = 12
    private const val MAX_LABEL_CHARS = 120
    private const val MAX_SUBS = 24

    @Volatile
    private var overrideBase: String = ""

    /** Site origin override (Settings → Indexers); blank = default. */
    fun setOverrideBase(url: String) {
        overrideBase = url.trim().trimEnd('/')
    }

    private fun origin(): String = overrideBase.ifBlank { ORIGIN }.trimEnd('/')

    private fun apiBase(): String = DEFAULT_API

    private fun headers(): Map<String, String> = mapOf(
        "User-Agent" to Http.UA,
        "Origin" to origin(),
        "Referer" to origin() + "/",
        "Accept" to "*/*",
    )

    override suspend fun home(): List<MediaItem> =
        runCatching { TmdbSource.home() }.getOrDefault(emptyList())
            .map { it.copy(source = SourceId.CINEJOY) }

    override suspend fun search(query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        return runCatching { TmdbSource.search(query) }.getOrDefault(emptyList())
            .map { it.copy(source = SourceId.CINEJOY) }
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        val files = if (item.kind == MediaKind.SERIES) {
            emptyList()
        } else {
            findForStreams(
                tmdbId = tmdbIdOf(item),
                imdbId = item.imdbId,
                title = item.title,
                year = item.year,
                isSeries = false,
                season = null,
                episode = null,
            )
        }
        return MediaDetail(
            item = item.copy(source = SourceId.CINEJOY),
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
        imdbId: String? = null,
        title: String? = null,
        year: String? = null,
        isSeries: Boolean = false,
        season: Int? = null,
        episode: Int? = null,
    ): List<FileLink> {
        val id = normalizeNumericId(tmdbId) ?: return emptyList()
        if (isSeries && (episode == null || episode < 1)) return emptyList()
        if (isSeries && season != null && season < 0) return emptyList()

        val server = pickServers().firstOrNull() ?: return emptyList()
        return resolveWithServer(
            server = server,
            tmdbId = id,
            imdbId = normalizeImdbId(imdbId),
            title = title.orEmpty(),
            year = year.orEmpty(),
            isSeries = isSeries,
            season = season ?: if (isSeries) 1 else null,
            episode = episode,
        )
    }

    /** Server names from `GET /servers` (status ok/blank), 4K servers first. */
    internal suspend fun pickServers(): List<String> {
        val res = runCatching {
            Http.get("${apiBase()}/servers", referer = origin() + "/", origin = origin(), acceptJson = true, totalTimeoutMs = 8_000L)
        }.getOrNull() ?: return emptyList()
        if (res.code !in 200..299 || res.body.isBlank()) return emptyList()
        return parseServers(res.body)
    }

    internal fun parseServers(rawJson: String): List<String> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("servers") ?: return emptyList()
        val ok = mutableListOf<Pair<String, Boolean>>()
        for (i in 0 until minOf(arr.length(), 32)) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            if (name.isBlank()) continue
            val status = o.optString("status").trim().lowercase()
            if (status.isNotEmpty() && status != "ok") continue
            ok += name to o.optBoolean("4k", false)
        }
        return ok.sortedByDescending { it.second }.map { it.first }
    }

    /** Builds the resolver URL the seal step encrypts. */
    internal fun buildResolverUrl(
        server: String,
        title: String,
        year: String,
        imdbId: String?,
        tmdbId: String,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
    ): String {
        val type = if (isSeries) "series" else "movie"
        return buildString {
            append(apiBase()).append("/?title=").append(encode(title))
                .append("&type=").append(type)
                .append("&year=").append(encode(year))
                .append("&imdb=").append(encode(imdbId.orEmpty()))
                .append("&tmdb=").append(encode(tmdbId))
                .append("&server=").append(encode(server))
            if (isSeries) {
                append("&season=").append(season ?: 1)
                    .append("&episode=").append(episode ?: 1)
            }
        }
    }

    private suspend fun resolveWithServer(
        server: String,
        tmdbId: String,
        imdbId: String?,
        title: String,
        year: String,
        isSeries: Boolean,
        season: Int?,
        episode: Int?,
    ): List<FileLink> {
        val resolverUrl = buildResolverUrl(server, title, year, imdbId, tmdbId, isSeries, season, episode)
        val enc = runCatching { seal(resolverUrl) }.getOrNull() ?: return emptyList()
        val raw = runCatching { postSealed(enc.first) }.getOrNull() ?: return emptyList()
        val decrypted = runCatching { unseal(raw, enc.second) }.getOrNull() ?: return emptyList()
        return parseStreams(decrypted, server)
    }

    /** Step 2: `enc-cinejoy?url=<encoded resolver URL>` -> (sealed bytes, state). */
    private suspend fun seal(resolverUrl: String): Pair<ByteArray, String>? {
        val enc = encode(resolverUrl)
        val res = Http.request(
            "${ENC_BASE}/api/enc-cinejoy?url=$enc",
            headers = headers() + ("Accept" to "application/json"),
        )
        if (res.code !in 200..299 || res.body.isBlank()) return null
        val root = runCatching { JSONObject(res.body) }.getOrNull() ?: return null
        if (root.optInt("status", 0) != 200) return null
        val result = root.optJSONObject("result") ?: return null
        val data = result.optString("data").trim()
        if (data.isBlank()) return null
        val state = result.optJSONObject("state")?.toString() ?: return null
        val bytes = runCatching { base64UrlDecode(data) }.getOrNull() ?: return null
        return bytes to state
    }

    /** Step 3: `POST api.wing.st/g` with the sealed bytes (octet-stream). */
    private suspend fun postSealed(sealed: ByteArray): String? {
        val res = Http.request(
            "${apiBase()}/g",
            method = "POST",
            headers = headers() + ("Content-Type" to "application/octet-stream"),
            bodyBytes = sealed,
            contentType = "application/octet-stream",
        )
        if (res.code !in 200..299 || res.body.isBlank()) return null
        return res.body
    }

    /** Step 4: `POST dec-cinejoy` with `{text:<b64url(bytes)>, state}`. */
    private suspend fun unseal(encrypted: String, stateJson: String): String? {
        val stateObj = runCatching { JSONObject(stateJson) }.getOrNull() ?: return null
        val payload = JSONObject().apply {
            put("text", encrypted.trim())
            put("state", stateObj)
        }.toString()
        val res = Http.request(
            "${ENC_BASE}/api/dec-cinejoy",
            method = "POST",
            headers = headers() + ("Content-Type" to "application/json"),
            body = payload,
            contentType = "application/json",
        )
        if (res.code !in 200..299 || res.body.isBlank()) return null
        val root = runCatching { JSONObject(res.body) }.getOrNull() ?: return null
        if (root.optInt("status", 0) != 200) return null
        return res.body
    }

    /**
     * Parses the decrypted payload `{result:{data:{stream:[{type:"hls",
     * playlist, captions:[{url,language}]}]}}}` into playable FileLinks.
     */
    internal fun parseStreams(decryptedJson: String, server: String): List<FileLink> {
        val root = runCatching { JSONObject(decryptedJson) }.getOrNull() ?: return emptyList()
        val result = root.optJSONObject("result") ?: return emptyList()
        val data = result.optJSONObject("data") ?: return emptyList()
        val streams = data.optJSONArray("stream") ?: return emptyList()
        val out = mutableListOf<FileLink>()
        val seen = HashSet<String>()
        for (i in 0 until minOf(streams.length(), MAX_LINKS * 2)) {
            val st = streams.optJSONObject(i) ?: continue
            val playlist = st.optString("playlist").trim()
            if (playlist.isEmpty() || !Http.isAcceptableContentUrl(playlist)) continue
            if (!seen.add(playlist)) continue
            val label = listOf(SOURCE_LABEL, server, "HLS").joinToString(" · ")
            val subs = parseCaptions(st)
            out += FileLink(
                label = label.take(MAX_LABEL_CHARS),
                url = playlist,
                quality = null,
                host = Util.hostOf(playlist),
                sourceLabel = SOURCE_LABEL,
                directUrl = playlist,
                directHeaders = streamHeaders(),
                directIsHls = true,
                subtitles = subs,
            )
            if (out.size >= MAX_LINKS) break
        }
        return out
    }

    private fun parseCaptions(streamObj: JSONObject): List<SubtitleTrack> {
        val arr = streamObj.optJSONArray("captions") ?: return emptyList()
        val out = mutableListOf<SubtitleTrack>()
        val seen = HashSet<String>()
        for (i in 0 until minOf(arr.length(), MAX_SUBS)) {
            val c = arr.optJSONObject(i) ?: continue
            val url = c.optString("url").trim()
            if (url.isEmpty() || !Http.isAcceptableContentUrl(url)) continue
            if (!seen.add(url)) continue
            val lang = c.optString("language").ifBlank { c.optString("id") }.trim()
            out += SubtitleTrack(
                url = url,
                lang = lang.ifBlank { "en" },
                id = lang.ifBlank { null },
                source = SOURCE_LABEL,
                format = "vtt",
            )
        }
        return out
    }

    private fun streamHeaders(): Map<String, String> = mapOf(
        "Referer" to origin() + "/",
        "Origin" to origin(),
        "User-Agent" to Http.UA,
    )

    // ------------------------------------------------------------------ helpers

    internal fun tmdbIdOf(item: MediaItem): String? =
        normalizeNumericId(item.id.trim().removePrefix("tmdb:").substringBefore(":").trim())

    internal fun normalizeNumericId(raw: String?): String? {
        val trimmed = raw?.trim()?.removePrefix("tmdb:")?.substringBefore(":")?.trim() ?: return null
        if (!Regex("^\\d{1,12}$").matches(trimmed)) return null
        return trimmed.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
    }

    internal fun normalizeImdbId(raw: String?): String? {
        val t = raw?.trim() ?: return null
        return if (t.startsWith("tt", ignoreCase = true) && t.length in 9..15 && t.substring(2).all { it.isDigit() }) t else null
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun base64UrlDecode(input: String): ByteArray {
        var s = input.trim().replace('-', '+').replace('_', '/')
        val pad = (4 - s.length % 4) % 4
        if (pad > 0) s += "=".repeat(pad)
        return android.util.Base64.decode(s, android.util.Base64.DEFAULT)
    }

    private fun base64UrlEncode(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
}
