package com.dwip.flux.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * MovieBox stream resolver ported from AnyFilm's `MovieBoxWebContract` /
 * `MovieBoxLocalRouter`. The mobile play-info API now returns only a 23-second
 * anti-piracy placeholder; the public web API (with a guest bearer + a spoofed
 * web X-Client-Token and Referer) returns the real full-length streams.
 *
 * Resolves titles by name via the web search endpoint, so no MovieBox account
 * or detail URL is required. Every result is a direct URL with the CDN's
 * required Referer/Cookie, so playback never opens a WebView embed.
 */
object FluxMovieBoxResolver {

    private const val WEB_API = "https://h5-api.aoneroom.com"
    private const val ORIGIN = "https://movieboxhd.net"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val MEDIA_UA = "MovieBoxPro/16.2.1 (Android 14; com.community.mbox.in)"
    private const val MEDIA_COOKIE = "Referer=$ORIGIN/;Origin=$ORIGIN"

    private val DUMMY_MARKERS = listOf(
        "macdn.aoneroom.com", "b164fbfb4347792950bdfbfb563d39d9", "please_update", "update_app",
    )

    @Volatile
    private var cachedBearer: String? = null
    @Volatile
    private var bearerExpiresAtMs = 0L

    /** Guest bearer from /home; cached 30 minutes, refreshed on 401. */
    private suspend fun bearer(forceNew: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceNew && !cachedBearer.isNullOrBlank() && now < bearerExpiresAtMs) return cachedBearer
        val res = runCatching {
            Http.request(
                "$WEB_API/wefeed-h5api-bff/home",
                headers = baseHeaders() + mapOf(
                    "X-Client-Token" to clientToken(),
                    "X-Client-Info" to "{\"timezone\":\"Asia/Kolkata\"}",
                    "X-Request-Lang" to "en",
                    "x-site-domain" to "",
                ),
            )
        }.getOrNull() ?: return null
        if (res.code !in 200..299) return null
        val user = res.headers.entries.firstOrNull { it.key.equals("x-user", true) }?.value ?: return null
        val token = runCatching { JSONObject(user).optString("token") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return null
        cachedBearer = token
        bearerExpiresAtMs = now + 30 * 60_000L
        return token
    }

    private fun baseHeaders(): Map<String, String> = mapOf(
        "Accept" to "application/json",
        "Content-Type" to "application/json",
        "Referer" to "$ORIGIN/",
        "Origin" to ORIGIN,
        "User-Agent" to UA,
    )

    private fun clientToken(nowMs: Long = System.currentTimeMillis()): String {
        val seconds = (nowMs / 1000L).toString()
        val md5 = MessageDigest.getInstance("MD5").digest(seconds.reversed().toByteArray())
        return "$seconds,${md5.joinToString("") { "%02x".format(it) }}"
    }

    private suspend fun webJson(
        path: String,
        detailPath: String? = null,
        postBody: String? = null,
        allowRetry: Boolean = true,
    ): JSONObject? {
        var token = bearer() ?: return null
        for (attempt in 0..1) {
            val headers = baseHeaders() + mapOf(
                "Authorization" to "Bearer $token",
                "X-Client-Info" to "{\"timezone\":\"Asia/Kolkata\"}",
                "X-Request-Lang" to "en",
                "x-site-domain" to "",
                "Referer" to (if (detailPath.isNullOrBlank()) "$ORIGIN/" else "$ORIGIN/detail/$detailPath"),
            )
            val res = runCatching {
                if (postBody != null) {
                    Http.request("$WEB_API$path", method = "POST", headers = headers, body = postBody, contentType = "application/json")
                } else {
                    Http.request("$WEB_API$path", headers = headers)
                }
            }.getOrNull() ?: return null
            if ((res.code == 401 || res.code == 403) && allowRetry) {
                token = bearer(forceNew = true) ?: return null
                continue
            }
            if (res.code !in 200..299 || res.body.isBlank()) return null
            return runCatching { JSONObject(res.body) }.getOrNull()
        }
        return null
    }

    /** Public description of one provider, for the catalog/UI. */
    data class CatalogEntry(val id: String, val name: String, val host: String, val note: String)

    val catalog = listOf(
        CatalogEntry("moviebox", "MovieBox", "api6.aoneroom.com", "Web API h5-api.aoneroom.com, Referer movieboxhd.net — full-length MP4/HLS"),
        CatalogEntry("castle", "Castle", "api.hwnou.com", "AES-encrypted API; keys from /v0.1/system/getSecurityKey/{1,6}; HLS /hls_mps/"),
        CatalogEntry("anifam", "AniFam", "anifam.net", "Anime streams via /api/v1/app/episodes/{id}/play and /resolve"),
        CatalogEntry("pikashow", "PikaShow", "manoda.co", "Embed scraper (quske451vub.com etc.) + CSRF /playlist/*.txt → m3u8"),
        CatalogEntry("mxplayer", "MX Player", "api.mxplayer.in", "HLS/DASH from d3sgzbosmwirao.cloudfront.net / qqcdn.mxplay.com"),
    )

    suspend fun resolve(
        title: String,
        year: String?,
        season: Int?,
        episode: Int?,
    ): List<FileLink> = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext emptyList()
        val searchTerms = linkedSetOf(title.trim(), title.trim().replace(Regex("\\s*[\\[(][^\\])]*[\\])]"), " ").trim())
            .filter { it.isNotBlank() }.take(3)
        val verbose = System.getenv("FLUX_LIVE_TESTS") == "1"
        fun dbg(msg: String) { if (verbose) println("MOVIEBOX_DBG $msg") }
        var subjectId = ""
        var detailPath = ""
        for (term in searchTerms) {
            val body = JSONObject().put("keyword", term).put("page", 1).put("perPage", 24).put("subjectType", 0).toString()
            val root = webJson("/wefeed-h5api-bff/subject/search", postBody = body)
            dbg("search=${term.take(30)} root=${root?.toString()?.take(80)}")
            if (root == null) continue
            val data = root.optJSONObject("data") ?: root
            val items = data.optJSONArray("items") ?: data.optJSONArray("list") ?: continue
            var bestScore = -1
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val id = txt(item.opt("subjectId")).ifEmpty { txt(item.opt("id")) }
                if (id.isBlank() || id.length > 64 || !id.all(Char::isDigit)) continue
                val name = item.optString("title").ifBlank { item.optString("name") }
                val itemYear = item.optString("year").ifBlank { item.optString("releaseYear") }
                var score = 0
                if (name.equals(title, true)) score += 10
                else if (name.contains(title, true) || title.contains(name, true)) score += 4
                if (!year.isNullOrBlank() && itemYear.contains(year)) score += 3
                if (score > bestScore) {
                    bestScore = score
                    subjectId = id
                    detailPath = detailPathFrom(item.optString("detailPath").ifBlank { item.optString("detailUrl") })
                }
            }
            if (subjectId.isNotBlank() && bestScore >= 4) break
        }
        if (subjectId.isBlank()) { dbg("no subjectId"); return@withContext emptyList() }
        dbg("subjectId=$subjectId detailPath=$detailPath")

        val se = (season ?: 0).coerceAtLeast(0)
        val ep = (episode ?: 0).coerceAtLeast(0)
        val path = "/wefeed-h5api-bff/subject/play?subjectId=${enc(subjectId)}&se=$se&ep=$ep" +
            "&detailPath=${enc(detailPath)}&streamSignType=1"
        val playRoot = webJson(path, detailPath.ifBlank { null })
        dbg("playRoot=${playRoot?.toString()?.take(100)}")
        val data = playRoot?.optJSONObject("data") ?: playRoot ?: run {
            dbg("no play data"); return@withContext emptyList()
        }
        dbg("data keys=${data.keys().asSequence().take(12).joinToString()}")
        if (isTrue(data, "limited") || isTrue(data, "vipLocked") || data.has("hasResource") && !data.optBoolean("hasResource", true)) {
            return@withContext emptyList()
        }
        val streams = data.optJSONArray("streams") ?: run {
            dbg("no streams array"); return@withContext emptyList()
        }
        dbg("streams=${streams.length()}")
        val headers = mapOf(
            "Referer" to "$ORIGIN/", "Origin" to ORIGIN, "Cookie" to MEDIA_COOKIE, "User-Agent" to MEDIA_UA,
        )
        val out = mutableListOf<FileLink>()
        var firstId = ""
        for (i in 0 until streams.length()) {
            val s = streams.optJSONObject(i) ?: continue
            if (isTrue(s, "vipLocked") || s.has("drm") && !s.isNull("drm")) continue
            val codec = s.optString("codecName").lowercase()
            if (codec.isNotBlank() && codec !in setOf("h264", "avc", "h265", "hevc")) continue
            val url = (s.optString("url").ifBlank { s.optString("playUrl") }.ifBlank { s.optString("src") }).trim()
            dbg("stream url=${url.take(60)} https=${isHttps(url)} dummy=${isPlaceholder(url)}")
            if (!isHttps(url) || isPlaceholder(url)) continue
            val resolution = resolutionOf(s)
            val label = resolution?.let { "${it}p" } ?: s.optString("quality").ifBlank { s.optString("label") }.ifBlank { "MovieBox" }
            if (firstId.isBlank()) firstId = txt(s.opt("id"))
            out += FileLink(
                label = "MovieBox · $label",
                url = url,
                quality = label,
                host = Util.hostOf(url),
                sourceLabel = "MovieBox",
                directUrl = url,
                directHeaders = headers,
                directIsHls = url.contains(".m3u8", true),
            )
        }
        // Captions for the first stream (best quality) via the web caption API.
        if (firstId.isNotBlank()) {
            val capRoot = webJson(
                "/wefeed-h5api-bff/subject/caption?subjectId=${enc(subjectId)}&id=${enc(firstId)}",
                detailPath.ifBlank { null },
            )
            val caps = capRoot?.let { it.optJSONObject("data") ?: it }?.optJSONArray("captions")
            val subs = mutableListOf<SubtitleTrack>()
            for (i in 0 until (caps?.length() ?: 0)) {
                val cap = caps?.optJSONObject(i) ?: continue
                val u = cap.optString("url").ifBlank { cap.optString("src") }.trim()
                if (isHttps(u)) subs += SubtitleTrack(
                    url = u,
                    lang = cap.optString("lan").ifBlank { cap.optString("lang") }.ifBlank { "und" },
                    source = "MovieBox",
                )
            }
            if (subs.isNotEmpty() && out.isNotEmpty()) {
                return@withContext out.map { it.copy(subtitles = subs) }
            }
        }
        out.take(8)
    }

    private fun detailPathFrom(raw: String?): String {
        val r = raw?.trim().orEmpty()
        if (r.isBlank()) return ""
        val after = if (r.contains("/detail/")) r.substringAfter("/detail/") else r.substringAfterLast('/')
        val path = after.substringBefore('?').substringBefore('#').trim('/')
        if (path.length > 240) return ""
        return path.takeIf { it.isNotBlank() && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } } ?: ""
    }

    private fun txt(v: Any?): String = when (v) {
        null -> ""
        is Number -> v.toLong().toString()
        else -> v.toString().trim()
    }

    private fun isTrue(o: JSONObject, key: String): Boolean = when (val v = o.opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() == 1
        is String -> v.equals("true", true) || v == "1"
        else -> false
    }

    private fun isPlaceholder(url: String): Boolean {
        val lower = url.lowercase()
        return DUMMY_MARKERS.any { lower.contains(it) }
    }

    private fun isHttps(url: String): Boolean =
        url.length in 1..4096 && url.startsWith("https://", true) && !url.contains(' ')

    private fun resolutionOf(s: JSONObject): Int? {
        s.optInt("resolution", 0).takeIf { it in 1..4320 }?.let { return it }
        s.optString("resolutions").split(',').mapNotNull { it.trim().trimEnd('p', 'P').toIntOrNull() }
            .filter { it in 1..4320 }.maxOrNull()?.let { return it }
        s.optString("quality").trim().trimEnd('p', 'P').toIntOrNull()?.takeIf { it in 1..4320 }?.let { return it }
        return null
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
}
