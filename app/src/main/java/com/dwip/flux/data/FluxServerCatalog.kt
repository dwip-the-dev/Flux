package com.dwip.flux.data

/**
 * Streaming-server catalog shared with fluxWeb (ported from Flick's
 * `servers/list.json`). Pure JVM/Kotlin: URL building and normalization only,
 * so it is unit-testable without a device or network.
 *
 * Each server builds an embed URL from a TMDB id (and season/episode). Custom
 * patterns use `{url}`, `{type}`, `{tmdbId}`, `{imdbId}`, `{slug}`, `{season}`,
 * `{episode}`; the built-in defaults add `autoplay=true` because those players
 * read that exact lower-case parameter (vidfast/vidsrc/videasy/vidlink).
 */
data class FluxEmbedServer(
    val id: String,
    val name: String,
    val url: String,
    val movieUrlPattern: String? = null,
    val tvUrlPattern: String? = null,
    val movieAlias: String? = null,
    val tvAlias: String? = null,
    val scraperTimeoutSeconds: Int = 30,
) {
    fun embedUrl(
        type: String,
        tmdbId: String,
        imdbId: String = "",
        season: Int? = null,
        episode: Int? = null,
        title: String = "",
    ): String {
        val isTv = type.equals("tv", true) || type.equals("series", true) || type.equals("anime", true)
        val custom = if (isTv) tvUrlPattern else movieUrlPattern
        val pattern = custom?.takeIf { it.isNotBlank() }
            ?: if (isTv) DEFAULT_TV_URL else DEFAULT_MOVIE_URL
        val typeLabel = when {
            isTv -> tvAlias?.takeIf { it.isNotBlank() } ?: "tv"
            else -> movieAlias?.takeIf { it.isNotBlank() } ?: "movie"
        }
        var result = pattern.replace(PLACEHOLDER) { m ->
            when (m.value.removePrefix("{").removeSuffix("}")) {
                "url" -> url.trimEnd('/')
                "type" -> typeLabel
                "tmdbId" -> tmdbId.trim()
                "imdbId" -> imdbId.trim()
                "slug" -> slugify(title)
                "season" -> season?.toString().orEmpty()
                "episode" -> episode?.toString().orEmpty()
                else -> ""
            }
        }
        // Only the app defaults append autoplay: user-authored custom patterns
        // may already carry their own query string that must stay byte-exact.
        if (custom.isNullOrBlank()) {
            result += (if (result.contains('?')) "&" else "?") + "autoplay=true"
        }
        return result
    }

    companion object {
        const val DEFAULT_MOVIE_URL = "{url}/{type}/{tmdbId}"
        const val DEFAULT_TV_URL = "{url}/{type}/{tmdbId}/{season}/{episode}"
        private val PLACEHOLDER = Regex("\\{(\\w+)\\}")

        fun slugify(raw: String): String = raw.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
    }
}

object FluxServerCatalog {

    /** Built-in servers from Flick's v2.x.x list (Rive → Videasy). */
    val servers: List<FluxEmbedServer> = listOf(
        FluxEmbedServer(
            id = "rive", name = "Rive", url = "https://www.rivestream.app",
            movieUrlPattern = "{url}/watch?type=movie&id={tmdbId}",
            tvUrlPattern = "{url}/watch?type=tv&id={tmdbId}&season={season}&episode={episode}",
            scraperTimeoutSeconds = 45,
        ),
        FluxEmbedServer(
            id = "vidlink", name = "VidLink", url = "https://vidlink.pro",
            movieUrlPattern = "{url}/movie/{tmdbId}?autoplay=true",
            tvUrlPattern = "{url}/tv/{tmdbId}/{season}/{episode}?autoplay=true",
            scraperTimeoutSeconds = 45,
        ),
        FluxEmbedServer(
            id = "vidsrc", name = "VidSrc", url = "https://vidsrc.sbs",
            movieUrlPattern = "{url}/embed/movie/{tmdbId}?autoplay=true",
            tvUrlPattern = "{url}/embed/tv/{tmdbId}/{season}/{episode}?autoplay=true",
            scraperTimeoutSeconds = 45,
        ),
        FluxEmbedServer(
            id = "cinejoy", name = "CineJoy", url = "https://cinejoy.to",
            movieUrlPattern = "{url}/watch/{type}/{tmdbId}",
            tvUrlPattern = "{url}/watch/{type}/{tmdbId}/{season}/{episode}",
            movieAlias = "movie", tvAlias = "tv",
            scraperTimeoutSeconds = 30,
        ),
        FluxEmbedServer(
            id = "vidfast", name = "VidFast", url = "https://vidfast.vc",
            scraperTimeoutSeconds = 30,
        ),
        FluxEmbedServer(
            id = "cinesrc", name = "CineSrc", url = "https://cinesrc.st/embed",
            scraperTimeoutSeconds = 30,
        ),
        FluxEmbedServer(
            id = "cineplay", name = "CinePlay", url = "https://www.cineplay.to",
            movieUrlPattern = "{url}/{type}/{tmdbId}?play=true",
            tvUrlPattern = "{url}/{type}/{tmdbId}/{season}/{episode}?play=true",
            scraperTimeoutSeconds = 30,
        ),
        FluxEmbedServer(
            id = "screenscape", name = "ScreenScape", url = "https://screenscape.me",
            movieUrlPattern = "{url}/embed?tmdb={tmdbId}&type=movie&autoplay=true",
            tvUrlPattern = "{url}/embed?tmdb={tmdbId}&type=tv&s={season}&e={episode}&autoplay=true",
            scraperTimeoutSeconds = 45,
        ),
        FluxEmbedServer(
            id = "videasy", name = "Videasy", url = "https://player.videasy.to",
            movieUrlPattern = "{url}/{type}/{tmdbId}",
            tvUrlPattern = "{url}/{type}/{tmdbId}/{season}/{episode}",
            scraperTimeoutSeconds = 30,
        ),
        FluxEmbedServer(
            id = "sweetfox", name = "SweetFox", url = "https://sweetfox.st",
            movieUrlPattern = "{url}/embed/movie/{tmdbId}",
            tvUrlPattern = "{url}/embed/tv/{tmdbId}/{season}/{episode}",
            scraperTimeoutSeconds = 45,
        ),
    )

    fun byId(id: String): FluxEmbedServer? = servers.firstOrNull { it.id.equals(id, true) }

    /**
     * All embed URLs for one title, ready for [UniversalEmbedResolver]. The
     * caller's existing addon/file links are appended separately. Returns an
     * empty list when no TMDB id is available (no stable catalog key).
     */
    fun embedUrlsFor(
        tmdbId: String?,
        type: String,
        imdbId: String? = null,
        season: Int? = null,
        episode: Int? = null,
        title: String? = null,
    ): List<Pair<FluxEmbedServer, String>> {
        val id = tmdbId?.trim()?.removePrefix("tmdb:")?.substringBefore(':')
            ?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
            ?: return emptyList()
        return servers.map { it to it.embedUrl(type, id, imdbId.orEmpty(), season, episode, title.orEmpty()) }
    }
}
