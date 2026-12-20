package com.dwip.flux.data
import com.dwip.flux.FluxApp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * PikaShow stream resolver ported from AnyFilm's PikaShowNetworkClient.
 * HMAC-signed catalog endpoints → title match → raw links (XOR-decoded) →
 * embed pages → CSRF playlist POST → real .m3u8 URLs with CDN cookies.
 */
object FluxPikaShowResolver {

    private const val BASE = "https://manoda.co"
    private const val API_KEY = "picashow-api-secret-key"
    private const val VER = "2611111"
    private const val WEBVIEW_UA =
        "Mozilla/5.0 (Linux; Android 13; sdk_gphone_x86_64 Build/TE1A.220922.010; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/103.0.5060.71 Mobile Safari/537.36"
    private const val SAFARI_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 13_5_1 like Mac OS X) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.1.1 Mobile/15E148 Safari/604.1"
    private val uuid = UUID.randomUUID().toString()
    private val gaid = UUID.randomUUID().toString()

    private val baseOverride: String
        get() = runCatching {
            FluxApp.instance.prefs.pikashowBaseUrl.takeIf { it.isNotBlank() }?.trimEnd('/')
        }.getOrNull().orEmpty()

    private fun signedHeaders(method: String, path: String): Map<String, String> {
        val ts = (System.currentTimeMillis() / 1000L).toString()
        val canonical = "${method.uppercase()}\n$path\n$ts\n"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(API_KEY.toByteArray(), "HmacSHA256"))
        val sig = mac.doFinal(canonical.toByteArray()).joinToString("") { "%02x".format(it) }
        return mapOf(
            "User-Agent" to "Pikashow/$VER (Android 13; sdk_gphone_x86_64; Channel/pikashow; gaid/$gaid); Uuid/$uuid",
            "X-API-Key" to API_KEY,
            "X-Timestamp" to ts,
            "X-Signature" to sig,
            "Connection" to "Keep-Alive",
        )
    }

    suspend fun resolve(
        title: String,
        season: Int?,
        episode: Int?,
    ): List<FileLink> = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext emptyList()
        val catalogs = listOf("series", "bollywood", "hollywood").mapNotNull { section ->
            val path = "/v1/api/videos"
            val res = runCatching {
                Http.request("${baseOverride.ifBlank { BASE }}$path?type=$section&channel=pikashow", headers = signedHeaders("GET", path))
            }.getOrNull()
            if (res == null || res.code !in 200..299 || res.body.isBlank()) null
            else runCatching { JSONObject(res.body) }.getOrNull()?.let { section to it }
        }

        var target: JSONObject? = null
        var isTv = false
        var best = -1
        for ((section, root) in catalogs) {
            val arr = root.optJSONArray("series") ?: root.optJSONArray("records") ?: continue
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("t").trim()
                if (name.isBlank()) continue
                var score = 0
                if (name.equals(title, true)) score = 10
                else if (name.contains(title, true) || title.contains(name, true)) score = 4
                if (score <= best) continue
                best = score
                target = obj
                isTv = section == "series"
            }
        }
        val node = target ?: return@withContext emptyList()
        if (best < 4) return@withContext emptyList()

        val rawLinks = mutableListOf<Pair<String, String>>()
        val seen = HashSet<String>()
        val nodeForLinks: JSONObject? = if (isTv && season != null && season > 0) {
            val details = node.optJSONArray("detail")
            var chosen: JSONObject? = null
            for (i in 0 until (details?.length() ?: 0)) {
                val s = details?.optJSONObject(i) ?: continue
                val sNum = Regex("(\\d+)").find(s.optString("season"))?.groupValues?.get(1)?.toIntOrNull() ?: (i + 1)
                if (sNum == season) { chosen = s; break }
            }
            if (chosen != null && episode != null && episode > 0) {
                val eps = chosen.optJSONArray("episodes")
                for (i in 0 until (eps?.length() ?: 0)) {
                    val e = eps?.optJSONObject(i) ?: continue
                    val eNum = Regex("(\\d+)").find(e.optString("e"))?.groupValues?.get(1)?.toIntOrNull() ?: (i + 1)
                    if (eNum == episode) { chosen = e; break }
                }
            }
            chosen ?: node
        } else node

        fun collect(n: JSONObject?) {
            if (n == null) return
            n.optJSONArray("clientUrls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val link = arr.optJSONObject(i) ?: continue
                    val u = link.optString("url")
                    if (u.isNotBlank() && seen.add(u)) rawLinks += (link.optString("label").ifBlank { "Server ${i + 1}" }) to u
                }
            }
            val enc = n.optString("encU").ifBlank { n.optString("encUrl") }
            if (enc.isNotBlank()) {
                for ((label, u) in decodeLayerA(enc)) if (u.isNotBlank() && seen.add(u)) rawLinks += label to u
            }
        }
        collect(nodeForLinks)
        if (rawLinks.isEmpty() && !isTv) {
            node.optJSONArray("detail")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val u = arr.optJSONObject(i)?.optString("url").orEmpty()
                    if (u.isNotBlank()) rawLinks += "Server ${i + 1}" to u
                }
            }
        }

        val out = mutableListOf<FileLink>()
        for ((label, raw) in rawLinks) {
            val resolved = resolveLink(raw, season ?: 0, episode ?: 0, label)
            out.addAll(resolved)
            if (resolved.isNotEmpty()) break // primary server only; slow backups must not block
        }
        out.take(12)
    }

    private fun decodeLayerA(encrypted: String): List<Pair<String, String>> {
        val xor = intArrayOf(12425, 12327)
        val sb = StringBuilder()
        for (i in encrypted.indices) sb.append((encrypted[i].code xor xor[i % 2]).toChar())
        var decoded = sb.toString()
        val idx = decoded.indexOf("/v/")
        if (idx >= 0) decoded = decoded.replaceRange(idx, idx + 3, "/e/")
        val parts = decoded.split('$').map { it.trim().replace("\n", "") }.filter { it.isNotBlank() }
        val out = mutableListOf<Pair<String, String>>()
        for (u in parts) {
            val label = if (u.contains("pikachu.app&?sinku")) "Server1" else "Server${out.size + 1}"
            if (!u.contains("/watch/")) out += label to u
        }
        return out
    }

    private fun rewriteHost(url: String, target: String): String = url
        .replace("https://fuckhimfuckyou.com", target, true)
        .replace("http://fuckhimfuckyou.com", target, true)
        .replace("https://awsindstream.com", target, true)
        .replace("http://awsindstream.com", target, true)
        .replace("https://quske451vub.com", target, true)
        .replace("https://hetka452fer.com", target, true)

    private suspend fun resolveLink(raw: String, season: Int, episode: Int, label: String): List<FileLink> {
        if (raw.contains("youtube.com", true) || raw.contains("youtu.be", true)) return emptyList()
        if (raw.contains("streamtape.", true)) {
            val u = raw.replace("streamtape.com", "streamtape.site", true)
            return listOf(direct(u, "Auto ($label)", mapOf(
                "Referer" to "https://streamtape.site/", "Origin" to "https://streamtape.site",
                "User-Agent" to SAFARI_UA,
            )))
        }
        if (!raw.contains("pikachu.app&?sinku", true) && !raw.contains("/play/")) {
            if (raw.contains("/e/") && !raw.contains(".m3u8") && !raw.contains(".mp4")) return emptyList()
            val host = runCatching { URI(raw).let { "${it.scheme}://${it.host}" } }.getOrDefault("")
            return listOf(direct(raw, "Auto ($label)", mapOf(
                "Referer" to "$host/", "Origin" to host, "User-Agent" to SAFARI_UA,
            )))
        }

        val cleaned = raw.replace("d=pikachu.app", "d=allmovielandapp.app", true)
            .replace("&?sinku", "").replace("?sinku", "")
        val candidates = listOf(
            rewriteHost(cleaned, "https://quske451vub.com"),
            rewriteHost(cleaned, "https://hetka452fer.com"),
            cleaned,
        ).distinct()
        for (embed in candidates) {
            val parsed = runCatching { URI(embed) }.getOrNull() ?: continue
            val origin = "${parsed.scheme}://${parsed.host}"
            val html = runCatching {
                val res = Http.request(embed, headers = mapOf("User-Agent" to WEBVIEW_UA, "Referer" to "$origin/"))
                if (res.code in 200..299) res.body else ""
            }.getOrDefault("")
            if (html.isBlank()) continue
            val cfg = extractPlayerConfig(html) ?: continue
            val csrf = cfg.optString("key")
            val file = cfg.optString("file")
            if (file.isBlank()) continue
            val bodyText = postPlaylist(origin, embed, csrf, file) ?: continue
            val cookie = mapOf("Cookie" to "Referer=$origin/; Origin=$origin; User-Agent=$SAFARI_UA")
            if (bodyText.contains(".m3u8") && !bodyText.startsWith("[")) {
                return listOf(direct(bodyText.trim('"'), "Auto ($label)", cookie))
            }
            if (bodyText.startsWith("[")) {
                val arr = runCatching { JSONArray(bodyText) }.getOrNull() ?: continue
                val tracks = mutableListOf<Pair<String, String>>()
                collectTracks(arr, tracks, season, episode)
                val out = mutableListOf<FileLink>()
                for ((title, token) in tracks) {
                    val final = if (token.startsWith("http") && !token.contains("/playlist/")) token
                    else postPlaylist(origin, embed, csrf, token)?.trim('"').orEmpty()
                    if (final.isNotBlank() && (final.contains(".m3u8") || final.startsWith("http"))) {
                        out += direct(final, if (tracks.size > 1) "$title · $label" else "Auto ($label)", cookie)
                    }
                }
                if (out.isNotEmpty()) return out
            }
        }
        return emptyList()
    }

    private suspend fun postPlaylist(origin: String, embed: String, csrf: String, token: String): String? {
        val clean = token.trimStart('/')
        val candidates = if (token.startsWith("http")) {
            listOf(token)
        } else when {
            clean.startsWith("playlist/") && clean.endsWith(".txt") -> listOf("$origin/$clean")
            clean.startsWith("playlist/") -> listOf("$origin/$clean", "$origin/$clean.txt")
            clean.endsWith(".txt") -> listOf("$origin/playlist/$clean")
            else -> listOf("$origin/playlist/$clean.txt", "$origin/playlist/$clean")
        }
        for (url in candidates) {
            val res = runCatching {
                Http.request(
                    url, method = "POST",
                    headers = mapOf(
                        "User-Agent" to WEBVIEW_UA, "Origin" to origin, "Referer" to embed,
                        "X-CSRF-TOKEN" to csrf,
                    ),
                    body = "", contentType = "text/plain",
                )
            }.getOrNull()
            if (res != null && res.code in 200..299 && res.body.isNotBlank()) return res.body.trim()
        }
        return null
    }

    private fun extractPlayerConfig(html: String): JSONObject? {
        val patterns = listOf(
            Regex("""let\s+p3\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL),
            Regex("""var\s+p3\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL),
            Regex("""pcData\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL),
            Regex("""new\s+HDVBPlayer\s*\(\s*(\{.*?\})\s*\)""", RegexOption.DOT_MATCHES_ALL),
        )
        for (pat in patterns) {
            val match = pat.find(html)?.groupValues?.getOrNull(1) ?: continue
            val obj = runCatching { JSONObject(match) }.getOrNull()
            if (obj != null) return obj
        }
        return null
    }

    private fun collectTracks(arr: JSONArray, out: MutableList<Pair<String, String>>, season: Int, episode: Int) {
        val hasFolders = (0 until arr.length()).any { arr.optJSONObject(it)?.optJSONArray("folder") != null }
        if (!hasFolders) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val f = obj.optString("file")
                if (f.isNotBlank()) out += (obj.optString("title").ifBlank { "Track ${out.size + 1}" }) to f
            }
            return
        }
        val seasonNodes = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            val node = arr.optJSONObject(i) ?: continue
            val n = Regex("(\\d+)").find(node.optString("title"))?.groupValues?.get(1)?.toIntOrNull() ?: (i + 1)
            if (season == 0 || node.optString("id") == season.toString() || n == season) seasonNodes += node
        }
        if (seasonNodes.isEmpty()) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(seasonNodes::add)
        val epNodes = JSONArray()
        val fallback = JSONArray()
        for (s in seasonNodes) {
            val folder = s.optJSONArray("folder") ?: continue
            for (j in 0 until folder.length()) {
                val e = folder.optJSONObject(j) ?: continue
                fallback.put(e)
                val n = Regex("(\\d+)").find(e.optString("episode"))?.groupValues?.get(1)?.toIntOrNull() ?: (j + 1)
                if (episode == 0 || n == episode || e.optString("id").endsWith("-$episode")) epNodes.put(e)
            }
        }
        collectTracks(if (epNodes.length() > 0) epNodes else fallback, out, 0, 0)
    }

    private fun direct(url: String, label: String, headers: Map<String, String>): FileLink = FileLink(
        label = "PikaShow · $label",
        url = url,
        host = Util.hostOf(url),
        sourceLabel = "PikaShow",
        directUrl = url,
        directHeaders = headers,
        directIsHls = url.contains(".m3u8", true),
    )
}
