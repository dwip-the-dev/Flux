package com.dwip.flux.data

/**
 * Static direct-media extraction for embed/player pages, plus the capture
 * policy the in-app WebView embed player uses to decide whether a network
 * request it observed is a playable stream. Pure JVM (regex/string only) so
 * every rule is unit-testable without a device or WebView.
 */
object EmbedLinkExtractor {

    private val ABSOLUTE_MEDIA_REGEX = Regex(
        "https?://[^\\s\"'<>\\\\]+?\\.(?:m3u8|mpd)(?:\\?[^\\s\"'<>\\\\]*)?",
        RegexOption.IGNORE_CASE,
    )
    private val PROTOCOL_RELATIVE_MEDIA_REGEX = Regex(
        "(?<![A-Za-z0-9:])//[^\\s\"'<>\\\\]+?\\.(?:m3u8|mpd)(?:\\?[^\\s\"'<>\\\\]*)?",
        RegexOption.IGNORE_CASE,
    )
    private val DIRECT_FILE_REGEX = Regex(
        "https?://[^\\s\"'<>\\\\]+?\\.(?:mp4|webm|mkv)(?:\\?[^\\s\"'<>\\\\]*)?",
        RegexOption.IGNORE_CASE,
    )

    private const val MAX_BODY_CHARS = 2_000_000
    private const val MAX_RESULTS = 20

    /**
     * Direct HLS/DASH (and direct-file) URLs statically present in [html],
     * including inside Dean-Edwards-packed JS, which is unpacked first.
     * Ad-host URLs are dropped. Deduped by URL-before-query, document order.
     */
    fun extract(html: String, pageUrl: String): List<String> {
        if (html.isBlank()) return emptyList()
        val haystacks = mutableListOf(html.take(MAX_BODY_CHARS))
        unpackPackedJs(html)?.let { haystacks += it.take(MAX_BODY_CHARS) }
        val scheme = pageUrl.substringBefore("://", "https").takeIf {
            it.equals("http", true) || it.equals("https", true)
        } ?: "https"

        val found = mutableListOf<Pair<Int, String>>()
        haystacks.forEachIndexed { h, text ->
            val unescaped = text.replace("\\/", "/")
            ABSOLUTE_MEDIA_REGEX.findAll(unescaped).forEach { found += (h to it.value) }
            PROTOCOL_RELATIVE_MEDIA_REGEX.findAll(unescaped).forEach {
                found += (h to "$scheme:${it.value}")
            }
            DIRECT_FILE_REGEX.findAll(unescaped).forEach { found += (h to it.value) }
        }
        if (found.isEmpty()) return emptyList()

        val seenPaths = HashSet<String>()
        val out = mutableListOf<String>()
        for ((_, url) in found) {
            val clean = url.trim().trimEnd(',', ';', '"', '\'', ')', ']')
            if (clean.isBlank() || isAdLikeUrl(clean)) continue
            if (!seenPaths.add(clean.substringBefore('?'))) continue
            out += clean
            if (out.size >= MAX_RESULTS) break
        }
        return out
    }

    /** Host fragments that serve ads/previews rather than the feature stream. */
    private val AD_HOST_FRAGMENTS = listOf(
        "doubleclick", "googlesyndication", "googleadservices", "ads.", ".ads",
        "adservice", "vast", "preroll", "adNow", "propellerads", "popads",
        "exoclick", "trafficjunky", "adsterra", "monetag",
    )

    /**
     * Pre-roll "bumper" playlists some embed APIs answer with before the
     * feature (frameXTV returns a 15s bumper.m3u8 as its only source). These
     * are never the movie: handing one to the native player looks like a
     * dead stream, while the embed page itself plays bumper -> feature.
     */
    fun isBumperUrl(url: String): Boolean =
        url.substringBefore('?').substringBefore('#').lowercase().contains("bumper")

    fun isAdLikeUrl(url: String): Boolean {
        val host = Util.hostOf(url).lowercase()
        if (host.isBlank()) return false
        return AD_HOST_FRAGMENTS.any { it.lowercase() in host }
    }

    /**
     * Whether a URL observed by the WebView embed player looks like a
     * playable stream worth handing to the native player. Playlists
     * (.m3u8/.mpd) qualify immediately; direct files (.mp4/.webm/.mkv)
     * qualify too but callers should prefer giving a playlist found in the
     * same page priority (the webview polls and only reports direct files
     * when the page's own <video> element points at them).
     */
    fun shouldCapture(url: String): Boolean {
        val clean = url.trim()
        if (clean.isBlank() || clean.startsWith("blob:", ignoreCase = true)) return false
        if (isAdLikeUrl(clean)) return false
        val path = clean.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".mkv") ||
            isPlaylistPath(path)
    }

    fun isPlaylist(url: String): Boolean =
        isPlaylistPath(url.substringBefore('?').substringBefore('#').lowercase())

    /**
     * Playlist detection for an observed request whose URL alone is
     * ambiguous: JW/hls.js request extensionless master playlists with an
     * mpegurl Accept header. Segments share those paths but are fetched as
     * video/MP2T, so the Accept check keeps them out.
     */
    fun isPlaylistRequest(url: String, acceptHeader: String?): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        // Segments first: a .ts under /hls/ must never qualify, whatever
        // Accept the player sends.
        if (path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".aac")) return false
        if (isPlaylist(url)) return true
        val accept = acceptHeader?.lowercase().orEmpty()
        if (accept.contains("mpegurl") || accept.contains("dash+xml")) return true
        return !path.endsWith(".mp4") && !path.endsWith(".mkv") && !path.endsWith(".webm") &&
            (path.contains("/hls/") || path.contains("playlist") || path.contains("/manifest"))
    }

    /**
     * Loose playlist shape: real embed CDNs serve playlists at extensionless
     * paths (`/hls/<token>/…`, `…/playlist?…`) as often as `.m3u8`. A path
     * merely containing a segment suffix does not qualify — `.ts` segment
     * URLs contain neither marker. [path] must already be query-stripped
     * and lowercased.
     */
    private fun isPlaylistPath(path: String): Boolean {
        // Segment URLs live under /hls/ too but are not playlists.
        if (path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".aac")) return false
        return path.contains(".m3u8") || path.endsWith(".mpd") ||
            path.contains("/hls/") || path.contains("playlist")
    }

    // ------------------------------------------------------------ packed JS

    /**
     * Unpacks one+ Dean-Edwards-packed scripts
     * (`eval(function(p,a,c,k,e,d){...}('...',radix,count,'a|b'.split('|'),0,{}))`)
     * found in [html], joined by newlines. Null when none parse. Only the
     * dictionary-substitution step of the packer is reproduced — that is
     * the whole transformation the obfuscation applies to the payload.
     */
    fun unpackPackedJs(html: String): String? {
        if (html.isBlank() || !html.contains("function(p,a,c,k,e,d)")) return null
        val unpacked = mutableListOf<String>()
        var from = 0
        while (true) {
            val marker = html.indexOf("}('", from)
            if (marker < 0) break
            val start = marker + 2 // at the opening quote of the payload
            val parsed = parsePackedArgs(html, start)
            if (parsed != null) {
                unpacked += parsed
                from = start + 1
            } else {
                // Skip past this marker instead of advancing one char, which
                // made the scan O(n^2) on bodies without a valid packed script.
                from = marker + 3
            }
            if (unpacked.size >= 8) break
        }
        return unpacked.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun parsePackedArgs(s: String, quoteStart: Int): String? {
        val (payload, afterPayload) = parseJsString(s, quoteStart) ?: return null
        var i = skipWs(s, afterPayload)
        if (i >= s.length || s[i] != ',') return null
        i = skipWs(s, i + 1)
        val (radix, afterRadix) = parseIntToken(s, i) ?: return null
        i = skipWs(s, afterRadix)
        if (i >= s.length || s[i] != ',') return null
        i = skipWs(s, i + 1)
        val (count, afterCount) = parseIntToken(s, i) ?: return null
        i = skipWs(s, afterCount)
        if (i >= s.length || s[i] != ',') return null
        i = skipWs(s, i + 1)
        if (i >= s.length || (s[i] != '\'' && s[i] != '"')) return null
        val (wordsRaw, afterWords) = parseJsString(s, i) ?: return null
        // Only accept the canonical tail: '...'.split('|')
        val tail = s.substring(afterWords, minOf(s.length, afterWords + 32))
        if (!tail.contains(".split(")) return null
        if (radix !in 2..62 || count !in 0..10000) return null
        return unpack(payload, wordsRaw.split('|'), radix, count)
    }

    private fun unpack(payload: String, words: List<String>, radix: Int, count: Int): String {
        val dict = HashMap<String, String>()
        var c = count - 1
        while (c >= 0) {
            val word = words.getOrNull(c).orEmpty()
            if (word.isNotEmpty()) {
                dict[encodeToken(c, radix)] = word
            }
            c--
        }
        return Regex("\\b\\w+\\b").replace(payload) { match ->
            dict[match.value] ?: match.value
        }
    }

    /** Packer's index->token encoding: base-[radix] over 0-9a-zA-Z. */
    private fun encodeToken(index: Int, radix: Int): String {
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        if (radix > alphabet.length) return index.toString()
        var n = index
        val out = StringBuilder()
        while (true) {
            out.append(alphabet[n % radix])
            n /= radix
            if (n == 0) break
        }
        return out.reverse().toString()
    }

    private fun skipWs(s: String, from: Int): Int {
        var i = from
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    private fun parseIntToken(s: String, from: Int): Pair<Int, Int>? {
        var i = from
        while (i < s.length && s[i].isDigit()) i++
        if (i == from) return null
        val value = s.substring(from, i).toIntOrNull() ?: return null
        return value to i
    }

    /** Parses a single/double-quoted JS string at [quoteStart]; returns content + index past the closing quote. */
    private fun parseJsString(s: String, quoteStart: Int): Pair<String, Int>? {
        val quote = s.getOrNull(quoteStart) ?: return null
        if (quote != '\'' && quote != '"') return null
        val out = StringBuilder()
        var i = quoteStart + 1
        while (i < s.length) {
            val ch = s[i]
            when {
                ch == quote -> return out.toString() to (i + 1)
                ch == '\\' -> {
                    val next = s.getOrNull(i + 1) ?: return null
                    when (next) {
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'x' -> {
                            val hex = s.substring(i + 2, minOf(s.length, i + 4))
                            val code = hex.toIntOrNull(16) ?: return null
                            out.append(code.toChar())
                            i += 2
                        }
                        'u' -> {
                            val hex = s.substring(i + 2, minOf(s.length, i + 6))
                            val code = hex.toIntOrNull(16) ?: return null
                            out.append(code.toChar())
                            i += 4
                        }
                        else -> out.append(next)
                    }
                    i += 2
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return null
    }
}
