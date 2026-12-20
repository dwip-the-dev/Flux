package com.dwip.flux.data
import com.dwip.flux.FluxApp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * AniFam stream resolver ported from AnyFilm's `AniFamApi`. Public endpoints:
 * search → anime episodes → episode play/resolve. Returns direct URLs with the
 * provider's headers so playback goes to the native player, not a WebView.
 */
object FluxAniFamResolver {

    private const val API = "https://anifam.net/api/v1/app"
    private val HEADERS = mapOf(
        "accept" to "application/json",
        "x-app-version" to "20",
        "x-app-platform" to "android",
        "user-agent" to "okhttp/4.12.0",
    )

    private val apiBase: String
        get() = runCatching {
            FluxApp.instance.prefs.anifamBaseUrl.takeIf { it.isNotBlank() }?.trimEnd('/')
                ?.let { if (it.endsWith("/api/v1/app")) it else "$it/api/v1/app" } ?: API
        }.getOrDefault(API)

    suspend fun resolve(
        title: String,
        season: Int?,
        episode: Int?,
    ): List<FileLink> = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext emptyList()
        val searchJson = getJson("$apiBase/search?q=${java.net.URLEncoder.encode(title.trim(), "UTF-8")}") ?: return@withContext emptyList()
        val items = (searchJson.optJSONObject("data") ?: searchJson).optJSONArray("data")
            ?: (searchJson.optJSONObject("data") ?: searchJson).optJSONArray("items")
            ?: return@withContext emptyList()
        var animeId = 0
        var best = -1
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optInt("id")
            if (id <= 0) continue
            val name = item.optString("title").ifBlank { item.optString("name") }
            var score = 0
            if (name.equals(title, true)) score = 10
            else if (name.contains(title, true) || title.contains(name, true)) score = 4
            if (score > best) { best = score; animeId = id }
        }
        if (animeId <= 0 || best < 4) return@withContext emptyList()

        val epJson = getJson("$apiBase/anime/$animeId/episodes") ?: return@withContext emptyList()
        val epRoot = epJson.optJSONObject("data") ?: epJson
        val eps = epRoot.optJSONArray("data") ?: epRoot.optJSONArray("episodes") ?: emptyJSON()
        var epId = 0
        if (episode != null && episode > 0) {
            for (i in 0 until eps.length()) {
                val e = eps.optJSONObject(i) ?: continue
                val num = e.optDouble("number", 0.0).toInt()
                if (num == episode) { epId = e.optInt("id"); break }
            }
        }
        if (epId <= 0) epId = (0 until eps.length()).mapNotNull { eps.optJSONObject(it)?.optInt("id")?.takeIf { id -> id > 0 } }.firstOrNull()
            ?: return@withContext emptyList()

        val out = mutableListOf<FileLink>()
        for (track in listOf("sub", "dub")) {
            val play = postJson("$apiBase/episodes/$epId/play", JSONObject().put("track", track).toString()) ?: continue
            val sources = play.optJSONArray("sources") ?: continue
            for (i in 0 until sources.length()) {
                val src = sources.optJSONObject(i) ?: continue
                var url = src.optString("url").trim()
                val serverId = src.optInt("server_id")
                if (url.isBlank() && serverId > 0) {
                    val resolved = runCatching {
                        postJson("$apiBase/episodes/$epId/resolve", JSONObject().put("server_id", serverId).put("track", track).toString())
                    }.getOrNull()
                    url = resolved?.optString("url")?.trim().orEmpty()
                }
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) continue
                val hdrs = src.optJSONObject("media_headers")?.let { h ->
                    h.keys().asSequence().associate { k -> k to h.optString(k) }
                }.orEmpty() + mapOf("Referer" to "https://anifam.net/", "Origin" to "https://anifam.net")
                val label = "${src.optString("server").ifBlank { "AniFam" }} · ${track.uppercase()}"
                val subs = mutableListOf<SubtitleTrack>()
                val tracks = src.optJSONArray("subtitles")
                for (j in 0 until (tracks?.length() ?: 0)) {
                    val t = tracks?.optJSONObject(j) ?: continue
                    val su = t.optString("url").takeIf { it.startsWith("http", true) } ?: continue
                    subs += SubtitleTrack(url = su, lang = t.optString("lang").ifBlank { "und" }, source = "AniFam")
                }
                out += FileLink(
                    label = label,
                    url = url,
                    quality = src.optString("quality").ifBlank { null },
                    host = Util.hostOf(url),
                    sourceLabel = "AniFam",
                    directUrl = url,
                    directHeaders = hdrs,
                    directIsHls = url.contains(".m3u8", true),
                    subtitles = subs,
                )
            }
        }
        out.take(12)
    }

    private suspend fun getJson(url: String): JSONObject? = runCatching {
        val res = Http.request(url, headers = HEADERS)
        if (res.code in 200..299 && res.body.isNotBlank()) JSONObject(res.body) else null
    }.getOrNull()

    private suspend fun postJson(url: String, body: String): JSONObject? = runCatching {
        val res = Http.request(url, method = "POST", headers = HEADERS, body = body, contentType = "application/json")
        if (res.code in 200..299 && res.body.isNotBlank()) JSONObject(res.body) else null
    }.getOrNull()

    private fun emptyJSON(): org.json.JSONArray = org.json.JSONArray()
}
