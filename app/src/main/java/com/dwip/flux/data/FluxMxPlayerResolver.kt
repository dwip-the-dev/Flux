package com.dwip.flux.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID

/**
 * MX Player stream resolver ported from AnyFilm's MxPlayerNetworkClient.
 * Search → (movie stream | TV seasons → episodes) → native HLS/DASH URLs.
 * All calls are bounded and failures degrade to an empty list.
 */
object FluxMxPlayerResolver {

    private const val API = "https://api.mxplayer.in/v1/web"
    private const val CLOUDFRONT = "https://d3sgzbosmwirao.cloudfront.net"
    private val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"
    private val HEADERS = mapOf(
        "User-Agent" to UA,
        "Accept" to "application/json, text/plain, */*",
        "Referer" to "https://www.mxplayer.in/",
        "Origin" to "https://www.mxplayer.in",
    )
    private val userId: String = UUID.randomUUID().toString()

    suspend fun resolve(
        title: String,
        season: Int?,
        episode: Int?,
    ): List<FileLink> = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext emptyList()
        val verbose = System.getenv("FLUX_LIVE_TESTS") == "1"
        fun dbg(msg: String) { if (verbose) println("MX_DBG $msg") }
        val root = postJson(url("/search/resultv2", mapOf("query" to title.trim())))
        dbg("root=${root?.toString()?.take(120)}")
        if (root == null) return@withContext emptyList()
        val payload = root.optJSONObject("data") ?: root
        val items = mutableListOf<JSONObject>()
        payload.optJSONArray("items")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(items::add)
        }
        payload.optJSONArray("sections")?.let { secs ->
            for (i in 0 until secs.length()) {
                secs.optJSONObject(i)?.optJSONArray("items")?.let { arr ->
                    for (j in 0 until arr.length()) arr.optJSONObject(j)?.let(items::add)
                }
            }
        }
        var best: JSONObject? = null
        var bestScore = -1
        for (item in items) {
            val name = item.optString("title").ifBlank { item.optString("name") }
            var score = 0
            if (name.equals(title, true)) score = 10
            else if (name.contains(title, true) || title.contains(name, true)) score = 4
            if (score > bestScore) { bestScore = score; best = item }
        }
        val chosen = best ?: run { dbg("no match best=$bestScore"); return@withContext emptyList() }
        val rawId = chosen.optString("id")
        if (rawId.isBlank() || bestScore < 4) {
            dbg("bad match id=$rawId score=$bestScore"); return@withContext emptyList()
        }
        dbg("chosen=$rawId score=$bestScore type=${chosen.optString("type")}")
        val type = chosen.optString("type").lowercase().ifBlank { "movie" }

        val out = mutableListOf<FileLink>()
        fun addStreams(obj: JSONObject?, label: String) {
            val (hls, dash) = parseStreams(obj)
            for ((kind, u) in listOf("HLS" to hls, "DASH" to dash)) {
                if (u.isNullOrBlank()) continue
                out += FileLink(
                    label = "MX Player · $label · $kind",
                    url = u,
                    quality = label,
                    host = Util.hostOf(u),
                    sourceLabel = "MX Player",
                    directUrl = u,
                    directHeaders = HEADERS,
                    directIsHls = kind == "HLS" || u.contains(".m3u8", true),
                )
            }
        }

        addStreams(chosen.optJSONObject("stream"), chosen.optString("title").ifBlank { title })

        val isTv = type in setOf("tvshow", "show", "series", "season") ||
            chosen.optString("webUrl").contains("/show/", true) ||
            chosen.optInt("childCount", 0) > 0
        if (isTv && episode != null && episode > 0 && out.isEmpty()) {
            val seasons = getJson(url("/detail/tab/tvshowseasons", mapOf("type" to "tvshow", "id" to rawId)))
            val seasonItems = (seasons?.optJSONObject("data") ?: seasons)?.optJSONArray("items")
            var seasonId = ""
            for (i in 0 until (seasonItems?.length() ?: 0)) {
                val s = seasonItems?.optJSONObject(i) ?: continue
                val num = s.optInt("seasonNo", s.optInt("season_no",
                    Regex("(\\d+)").find(s.optString("title"))?.groupValues?.get(1)?.toIntOrNull() ?: (i + 1)
                )).let { if (it > 0) it else i + 1 }
                if (num == season) { seasonId = s.optString("id"); break }
            }
            if (seasonId.isNotBlank()) {
                val eps = getJson(url("/detail/tab/tvshowepisodes", mapOf("type" to "season", "id" to seasonId, "sortOrder" to "0")))
                val epItems = (eps?.optJSONObject("data") ?: eps)?.optJSONArray("items")
                for (i in 0 until (epItems?.length() ?: 0)) {
                    val e = epItems?.optJSONObject(i) ?: continue
                    val no = e.optInt("episodeNo", e.optInt("episode_number",
                        Regex("(\\d+)").find(e.optString("title"))?.groupValues?.get(1)?.toIntOrNull() ?: (i + 1)
                    )).let { if (it > 0) it else i + 1 }
                    if (no == episode) {
                        addStreams(e.optJSONObject("stream"), e.optString("title").ifBlank { "S$season E$episode" })
                        break
                    }
                }
            }
        }

        if (out.isEmpty()) {
            val detail = getJson(url("/detail/video", mapOf("type" to type, "id" to rawId)))
                ?: getJson(url("/detail/video", mapOf("type" to "video", "id" to rawId)))
            addStreams((detail?.optJSONObject("data") ?: detail)?.optJSONObject("stream"), title)
        }
        out.take(8)
    }

    private fun parseStreams(obj: JSONObject?): Pair<String?, String?> {
        if (obj == null) return null to null
        val hlsObj = obj.optJSONObject("hls")
        val dashObj = obj.optJSONObject("dash")
        val third = obj.optJSONObject("thirdParty")
        val alt = obj.optJSONObject("altBalaji")
        val mx = obj.optJSONObject("mxplay")
        fun first(vararg v: String?): String? = v.firstOrNull { !it.isNullOrBlank() && it != "null" }
        var hls = first(
            hlsObj?.optString("high"), hlsObj?.optString("base"), hlsObj?.optString("main"),
            third?.optString("hlsUrl"), alt?.optString("hlsUrl"), mx?.optJSONObject("hls")?.optString("high"),
        )
        var dash = first(
            dashObj?.optString("high"), dashObj?.optString("base"), dashObj?.optString("main"),
            third?.optString("dashUrl"), alt?.optString("dashUrl"), mx?.optJSONObject("dash")?.optString("high"),
        )
        if (hls != null && !hls.startsWith("http", true)) hls = "$CLOUDFRONT/${hls.trimStart('/')}"
        if (dash != null && !dash.startsWith("http", true)) dash = "$CLOUDFRONT/${dash.trimStart('/')}"
        return hls to dash
    }

    private fun url(path: String, extra: Map<String, String> = emptyMap()): String {
        val params = linkedMapOf(
            "device-density" to "2",
            "platform" to "com.mxplay.desktop",
            "content-languages" to "hi,en",
            "kids-mode-enabled" to "false",
            "userid" to userId,
        )
        params.putAll(extra)
        return "$API$path?" + params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
    }

    private suspend fun getJson(url: String): JSONObject? = runCatching {
        val res = Http.request(url, headers = HEADERS)
        if (res.code in 200..299 && res.body.isNotBlank()) JSONObject(res.body) else null
    }.getOrNull()

    private suspend fun postJson(url: String): JSONObject? = runCatching {
        val res = Http.request(url, method = "POST", headers = HEADERS, body = "{}", contentType = "application/json")
        if (res.code in 200..299 && res.body.isNotBlank()) JSONObject(res.body) else null
    }.getOrNull()
}
