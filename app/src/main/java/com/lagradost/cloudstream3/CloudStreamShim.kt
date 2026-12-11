package com.lagradost.cloudstream3

import com.dwip.flux.data.Http
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

enum class TvType {
    Movie,
    TvSeries,
    Anime,
    AnimeMovie,
    OVA,
    Cartoon,
    Documentary,
    Live,
    NSFW,
    Others,
}

data class SubtitleFile(
    val lang: String,
    val url: String,
)

data class ExtractorLink(
    val source: String,
    val name: String,
    val url: String,
    val referer: String = "",
    val quality: Int = 0,
    val isM3u8: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
)

interface SearchResponse {
    val name: String
    val url: String
    val apiName: String
    val type: TvType?
    val posterUrl: String?
}

data class MovieSearchResponse(
    override val name: String,
    override val url: String,
    override val apiName: String,
    override val type: TvType? = TvType.Movie,
    override val posterUrl: String? = null,
    val year: Int? = null,
) : SearchResponse

data class TvSeriesSearchResponse(
    override val name: String,
    override val url: String,
    override val apiName: String,
    override val type: TvType? = TvType.TvSeries,
    override val posterUrl: String? = null,
    val year: Int? = null,
) : SearchResponse

data class Episode(
    val data: String,
    val name: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

interface LoadResponse {
    val name: String
    val url: String
    val apiName: String
    val type: TvType
    val dataUrl: String
}

data class MovieLoadResponse(
    override val name: String,
    override val url: String,
    override val apiName: String,
    override val type: TvType = TvType.Movie,
    override val dataUrl: String = url,
) : LoadResponse

data class TvSeriesLoadResponse(
    override val name: String,
    override val url: String,
    override val apiName: String,
    override val type: TvType = TvType.TvSeries,
    val episodes: List<Episode> = emptyList(),
    override val dataUrl: String = url,
) : LoadResponse

open class MainAPI {
    open var name: String = "CloudStream"
    open var mainUrl: String = ""
    open var lang: String = "en"
    open val hasMainPage: Boolean = false
    open val supportedTypes: Set<TvType> = setOf(TvType.Movie, TvType.TvSeries)

    open suspend fun search(query: String): List<SearchResponse>? = emptyList()
    open suspend fun load(url: String): LoadResponse? = null
    open suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean = false
}

open class Plugin {
    open fun load(context: android.content.Context) {}
    fun registerMainAPI(api: MainAPI) {
        PluginManager.registeredApis.add(api)
    }
}

object PluginManager {
    val registeredApis = java.util.Collections.synchronizedList(mutableListOf<MainAPI>())
}

class NiceResponse(
    val url: String,
    val text: String,
    val code: Int,
) {
    val document: Document by lazy { Jsoup.parse(text, url) }
}

object FluxRequests {
    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        referer: String? = null,
    ): NiceResponse = runBlocking {
        val allHdr = buildMap {
            putAll(headers)
            if (!referer.isNullOrBlank()) put("Referer", referer)
        }
        val res = Http.request(url, method = "GET", headers = allHdr)
        NiceResponse(res.url, res.body, res.code)
    }

    fun post(
        url: String,
        headers: Map<String, String> = emptyMap(),
        data: Map<String, String> = emptyMap(),
    ): NiceResponse = runBlocking {
        val body = data.entries.joinToString("&") { (k, v) ->
            "${java.net.URLEncoder.encode(k, "UTF-8")}=${java.net.URLEncoder.encode(v, "UTF-8")}"
        }
        val res = Http.request(url, method = "POST", headers = headers, body = body)
        NiceResponse(res.url, res.body, res.code)
    }
}

val app = FluxRequests
