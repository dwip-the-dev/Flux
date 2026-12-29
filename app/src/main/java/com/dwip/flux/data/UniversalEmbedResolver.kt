package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Universal embed resolution: turn ANY embed/external player page (VidLink,
 * VidKing, embed.su, the VidSrc mirrors, addon externalUrls, …) into native
 * playback options without a WebView round-trip when the page allows it.
 *
 * Strategy, cheapest first:
 * 1. Static mining of the embed page (and Dean-Edwards-packed JS) for
 *    playlist/direct-file URLs via [EmbedLinkExtractor].
 * 2. One level of indirection: the page's player `<iframe src>` and the
 *    JS-gated `data-api` endpoint are followed; host pages are mined again
 *    and then handed to MoonGetter ([VidSrcMoonGetterSource.resolveHostUrl])
 *    for the file-host extractors (Streamtape, Filemoon, Voe, …).
 *
 * Everything fails closed to an empty list: encrypted-API embeds (VidLink's
 * WASM-decrypted JSON, the VidSrc ChaCha backend) expose no static URL and
 * land here as empty — the caller then opens the WebView embed player,
 * whose capture hook sees the playlist the page's own player fetches after
 * in-page decryption. Bounded throughout (URL length, candidate count,
 * body size via [Http]) and cancellation is never swallowed.
 */
object UniversalEmbedResolver {

    private const val MAX_CANDIDATES = 4
    private const val MAX_OPTIONS = 8

    /**
     * Native playback options for [embedUrl], best first. [label] is the
     * user-visible stream label carried onto each option. Empty means "no
     * static path" — open the WebView embed player instead.
     */
    suspend fun resolveEmbed(
        embedUrl: String,
        label: String,
        headers: Map<String, String> = emptyMap(),
    ): List<StreamOption> {
        val url = embedUrl.trim()
        if (url.isBlank() || url.length > 8192) return emptyList()
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value
            ?: CineproSource.originOf(url) + "/"

        val page = guarded { Http.get(url, referer = referer) } ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
        // Mine against the FINAL (post-redirect) URL: a mirror redirect
        // (frembed.uno -> frembed.rest) otherwise resolves relative paths
        // against the dead domain and sends the wrong Referer.
        val pageUrl = page.url.ifBlank { url }
        currentCoroutineContext().ensureActive()

        // 1) Static mining of the embed page itself.
        val direct = EmbedLinkExtractor.extract(page.body, pageUrl)
        directOptions(direct, pageUrl, label, headers).takeIf { it.isNotEmpty() }?.let { return it }

        // 2) Follow one level of indirection.
        val hostCandidates = mutableListOf<String>()
        VidSrcMoonGetterSource.extractIframeSrc(page.body, pageUrl)?.let { hostCandidates += it }
        val dataApi = VidSrcMoonGetterSource.extractDataApiUrl(page.body, pageUrl)
        if (dataApi != null) {
            val gate = guarded { Http.get(dataApi, referer = pageUrl, acceptJson = true) }
            if (gate != null && gate.code in 200..299 && gate.body.isNotBlank()) {
                CineproSource.VidApi.parseVsSrcJson(gate.body)?.let { hostCandidates += it }
            }
        }

        for (candidate in hostCandidates.distinct().take(MAX_CANDIDATES)) {
            currentCoroutineContext().ensureActive()
            // 2a) Static mining of the host page.
            val hostPage = guarded { Http.get(candidate, referer = pageUrl) }
            if (hostPage != null && hostPage.code in 200..299 && hostPage.body.isNotBlank()) {
                val hostUrl = hostPage.url.ifBlank { candidate }
                val mined = EmbedLinkExtractor.extract(hostPage.body, hostUrl)
                directOptions(mined, hostUrl, label, headers).takeIf { it.isNotEmpty() }
                    ?.let { return it }
            }
            // 2b) MoonGetter host extraction.
            val links = guarded { VidSrcMoonGetterSource.resolveHostUrl(candidate) }
                .orEmpty()
            if (links.isNotEmpty()) {
                return linksToOptions(links, label).takeIf { it.isNotEmpty() } ?: continue
            }
        }
        return emptyList()
    }

    private fun directOptions(
        urls: List<String>,
        sourcePageUrl: String,
        label: String,
        extraHeaders: Map<String, String>,
    ): List<StreamOption> {
        if (urls.isEmpty()) return emptyList()
        val safeUrls = urls.filter { Http.isAcceptableContentUrl(it) }
        if (safeUrls.isEmpty()) return emptyList()
        val headers = LinkedHashMap<String, String>()
        // Never forward caller-supplied sensitive headers (Cookie, Authorization,
        // tokens) to URLs mined from untrusted embed pages.
        for ((k, v) in extraHeaders) {
            if (Http.isSensitiveHeader(k)) continue
            headers[k] = v
        }
        if (headers.keys.none { it.equals("Referer", ignoreCase = true) }) {
            headers["Referer"] = sourcePageUrl
        }
        // Playlists first (adaptive, seekable), then direct files.
        val ordered = safeUrls.filter { EmbedLinkExtractor.isPlaylist(it) } +
            safeUrls.filterNot { EmbedLinkExtractor.isPlaylist(it) }
        return ordered.take(MAX_OPTIONS).map { u ->
            StreamOption(
                label = label,
                url = u,
                isHls = EmbedLinkExtractor.isPlaylist(u),
                headers = headers,
                subtitles = emptyList(),
            )
        }
    }

    private fun linksToOptions(links: List<FileLink>, label: String): List<StreamOption> =
        links.filter { l ->
            val u = l.directUrl?.trim().takeIf { !it.isNullOrBlank() } ?: l.url.trim()
            u.isNotBlank() && Http.isAcceptableContentUrl(u)
        }.take(MAX_OPTIONS).mapNotNull { link ->
            val u = link.directUrl?.trim().takeIf { !it.isNullOrBlank() }
                ?: link.url.trim().takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            if (!EmbedLinkExtractor.shouldCapture(u)) return@mapNotNull null
            StreamOption(
                label = label,
                url = u,
                isHls = EmbedLinkExtractor.isPlaylist(u) || link.directIsHls,
                headers = link.directHeaders,
                subtitles = emptyList(),
            )
        }

    /** Swallows failures to null — but never cancellation. */
    private suspend fun <T> guarded(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
}
