package com.dwip.flux.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Zero-key cast/overview enrichment for the detail screen, ported from
 * fluxWeb's person.mjs (TVMaze for series, Wikidata for movies). Cinemeta's
 * own cast list is tiny (3 names) and has no portraits, which made the app's
 * Cast row look empty. Runs bounded and degrades to empty on any failure.
 */
object FluxMetadataEnricher {

    data class Result(val cast: List<CastMember> = emptyList(), val overview: String? = null)

    private val UA = mapOf("User-Agent" to "FluxApp/1.0 (https://github.com/dwip-the-dev/Flux)")

    suspend fun enrich(
        title: String,
        year: String?,
        imdbId: String?,
        kind: MediaKind,
    ): Result = withContext(Dispatchers.IO) {
        val cast = mutableListOf<CastMember>()
        var overview: String? = null
        withTimeoutOrNull(8_000L) {
            if (kind == MediaKind.SERIES) {
                val tv = tvMazeShow(title, imdbId)
                if (tv != null) {
                    overview = cleanHtml(tv.optString("summary"))
                    val id = tv.optInt("id")
                    if (id > 0) cast += tvMazeCast(id)
                }
            }
            if (cast.isEmpty() && !imdbId.isNullOrBlank()) cast += wikidataCast(imdbId)
            if (cast.isEmpty()) cast += tvMazeCastByTitle(title)
            if (overview.isNullOrBlank()) {
                overview = wikipediaSummary(title) ?: tvMazeSummaryByTitle(title)
            }
        }
        Result(cast.distinctBy { it.name.lowercase() }.take(24), overview?.takeIf { it.isNotBlank() })
    }

    private suspend fun getJson(url: String, headers: Map<String, String> = UA): JSONObject? = runCatching {
        val res = Http.request(url, headers = headers)
        if (res.code in 200..299 && res.body.isNotBlank()) JSONObject(res.body) else null
    }.getOrNull()

    private suspend fun getArray(url: String, headers: Map<String, String> = UA): JSONArray? = runCatching {
        val res = Http.request(url, headers = headers)
        if (res.code in 200..299 && res.body.isNotBlank()) JSONArray(res.body) else null
    }.getOrNull()

    private suspend fun tvMazeShow(title: String, imdbId: String?): JSONObject? {
        if (!imdbId.isNullOrBlank()) {
            val byImdb = getJson("https://api.tvmaze.com/lookup/shows?imdb=${enc(imdbId)}")
            if (byImdb != null && byImdb.optInt("id") > 0) return byImdb
        }
        val arr = getArray("https://api.tvmaze.com/search/shows?q=${enc(title)}") ?: return null
        val exact = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull {
            it.optJSONObject("show")?.optString("name").equals(title, true)
        } ?: arr.optJSONObject(0)
        return exact?.optJSONObject("show")
    }

    private suspend fun tvMazeCast(showId: Int): List<CastMember> {
        val arr = getArray("https://api.tvmaze.com/shows/$showId/cast") ?: return emptyList()
        val out = mutableListOf<CastMember>()
        for (i in 0 until minOf(arr.length(), 24)) {
            val e = arr.optJSONObject(i) ?: continue
            val name = e.optJSONObject("person")?.optString("name")?.trim().orEmpty()
            if (name.isBlank()) continue
            val image = e.optJSONObject("person")?.optJSONObject("image")
            val photo = listOfNotNull(image?.optString("original"), image?.optString("medium"))
                .firstOrNull { it.startsWith("http", true) && !it.contains(" ") }
                ?.replace("http://", "https://")
            out += CastMember(name = name, role = e.optJSONObject("character")?.optString("name"), photo = photo)
        }
        return out
    }

    private suspend fun tvMazeCastByTitle(title: String): List<CastMember> {
        val show = tvMazeShow(title, null) ?: return emptyList()
        val id = show.optInt("id")
        return if (id > 0) tvMazeCast(id) else emptyList()
    }

    private suspend fun tvMazeSummaryByTitle(title: String): String? =
        tvMazeShow(title, null)?.let { cleanHtml(it.optString("summary")) }

    private suspend fun wikidataCast(imdbId: String): List<CastMember> {
        val clean = imdbId.replace(Regex("[^A-Za-z0-9]"), "")
        val sparql = "SELECT ?actorLabel ?img ?roleLabel WHERE {" +
            " ?film wdt:P345 \"$clean\". ?film p:P161 ?stmt. ?stmt ps:P161 ?actor." +
            " OPTIONAL { ?actor wdt:P18 ?img. } OPTIONAL { ?stmt pq:P453 ?role. }" +
            " SERVICE wikibase:label { bd:serviceParam wikibase:language \"en\". }" +
            " } LIMIT 24"
        val url = "https://query.wikidata.org/sparql?format=json&query=${enc(sparql)}"
        val root = getJson(url, UA + mapOf("Accept" to "application/sparql-results+json")) ?: return emptyList()
        val bindings = root.optJSONObject("results")?.optJSONArray("bindings") ?: return emptyList()
        val out = mutableListOf<CastMember>()
        for (i in 0 until bindings.length()) {
            val row = bindings.optJSONObject(i) ?: continue
            val name = row.optJSONObject("actorLabel")?.optString("value")?.trim().orEmpty()
            if (name.isBlank() || Regex("^Q\\d+$").matches(name)) continue
            val photo = row.optJSONObject("img")?.optString("value")
                ?.takeIf { it.startsWith("http", true) }?.replace("http://", "https://")
            val role = row.optJSONObject("roleLabel")?.optString("value")?.trim()
                ?.takeIf { it.isNotBlank() && !Regex("^Q\\d+$").matches(it) }
            out += CastMember(name = name, role = role, photo = photo)
        }
        return out
    }

    private suspend fun wikipediaSummary(title: String): String? {
        val root = getJson(
            "https://en.wikipedia.org/api/rest_v1/page/summary/${enc(title.replace(Regex("\\s+"), "_"))}",
        ) ?: return null
        return root.optString("extract").takeIf { it.isNotBlank() }
    }

    private fun cleanHtml(raw: String?): String? = raw
        ?.replace(Regex("<[^>]+>"), " ")
        ?.replace("&nbsp;", " ")
        ?.replace("&amp;", "&")
        ?.replace(Regex("\\s+"), " ")
        ?.trim()
        ?.takeIf { it.isNotBlank() }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
