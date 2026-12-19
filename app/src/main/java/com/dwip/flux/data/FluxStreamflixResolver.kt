package com.dwip.flux.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Direct-API stream resolvers shared with fluxWeb (ported from Flick's
 * StreamflixService). Returns natively playable FileLinks — `directUrl` is
 * always set, so resolveAndPlay hands these to a player engine and never opens
 * the embed WebView. All calls are bounded and failures degrade to empty.
 */
object FluxStreamflixResolver {

    private const val VIDROCK = "https://vidrock.net"
    private const val VIDEASY_API = "https://api.videasy.net"
    private const val VIDEASY_DEC = "https://enc-dec.app/api/dec-videasy"
    private const val VIDZEE_PLAYER = "https://player.vidzee.wtf"
    private const val VIDZEE_CORE = "https://core.vidzee.wtf"
    private const val VIDZEE_PASS = "4f2a9c7d1e8b3a6f0d5c2e9a7b1f4d8c"

    private val STREAM_KEY = hex(
        "7f3e9c2a8b5d1f4e6a9c3b7d2e5f8a1c4b6d9e2f5a8c1b4d7e9f2a5c8b1d4e7f",
    )

    private val VIDEASY_SERVERS = listOf(
        "Neon" to "mb-flix",
        "Yoru" to "cdn",
        "Cypher" to "downloader2",
        "Sage" to "1movies",
        "Breach" to "m4uhd",
        "Vyse" to "hdmovie",
    )

    private val VIDZEE_SERVERS = listOf(
        "Nflix" to 0, "Duke" to 1, "Glory" to 2, "Nazy" to 3, "Atlas" to 4,
        "Drag" to 5, "Achilles" to 6, "Viet" to 7, "Hindi" to 9,
        "Bengali" to 10, "Tamil" to 11, "Telugu" to 12, "Malayalam" to 13,
    )

    @Volatile
    private var vidzeeMasterKey: String? = null

    suspend fun resolve(
        tmdbId: String,
        type: String,
        season: Int?,
        episode: Int?,
        title: String,
        year: String?,
        imdbId: String?,
    ): List<FileLink> = withContext(Dispatchers.IO) {
        val id = tmdbId.trim().removePrefix("tmdb:").substringBefore(':')
            .takeIf { it.isNotBlank() && it.all(Char::isDigit) } ?: return@withContext emptyList()
        val isTv = type.equals("tv", true) || type.equals("series", true) || type.equals("anime", true)
        val out = mutableListOf<FileLink>()
        // Cheapest native source first; each provider degrades independently.
        out += vidrock(id, isTv, season, episode)
        out += videasy(id, isTv, season, episode, title, year, imdbId)
        out += vidzee(id, isTv, season, episode)
        out
    }

    // ------------------------------------------------------------------ utils

    private fun hex(raw: String): ByteArray {
        val out = ByteArray(raw.length / 2)
        for (i in out.indices) out[i] = raw.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        return out
    }

    private fun b64(raw: String, urlSafe: Boolean = false): ByteArray = runCatching {
        val clean = if (urlSafe) raw.replace('-', '+').replace('_', '/') else raw
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        Base64.getDecoder().decode(padded)
    }.getOrDefault(ByteArray(0))

    private fun decryptGcm(key: ByteArray, nonce: ByteArray, ctAndTag: ByteArray): String? = runCatching {
        if (ctAndTag.size <= 16) return null
        val tag = ctAndTag.copyOfRange(ctAndTag.size - 16, ctAndTag.size)
        val data = ctAndTag.copyOfRange(0, ctAndTag.size - 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        String(cipher.doFinal(data + tag), Charsets.UTF_8).trim()
    }.getOrNull()

    private fun decryptCbc(key: ByteArray, iv: ByteArray, ct: ByteArray): String? = runCatching {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        String(cipher.doFinal(ct), Charsets.UTF_8).trim()
    }.getOrNull()

    private fun isHttp(url: String?): Boolean =
        !url.isNullOrBlank() && (url.startsWith("http://", true) || url.startsWith("https://", true))

    private suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): String? = runCatching {
        val res = Http.request(url, headers = headers)
        if (res.code in 200..299) res.body.takeIf { it.isNotBlank() } else null
    }.getOrNull()

    private suspend fun getJson(url: String, headers: Map<String, String> = emptyMap()): JSONObject? =
        getText(url, headers)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun link(
        id: String,
        name: String,
        uri: String,
        headers: Map<String, String>,
        language: String? = null,
        subtitles: List<SubtitleTrack> = emptyList(),
    ): FileLink = FileLink(
        label = name,
        url = uri,
        quality = language?.takeIf { it.isNotBlank() },
        host = Util.hostOf(uri),
        sourceLabel = "Streamflix",
        directUrl = uri,
        directHeaders = headers,
        directIsHls = uri.contains(".m3u8", true) || uri.contains("/hls/", true),
        subtitles = subtitles,
    ).also { /* id kept in label for stable dedupe across refreshes */ }

    // ----------------------------------------------------------------- Vidrock

    private suspend fun vidrock(id: String, isTv: Boolean, season: Int?, episode: Int?): List<FileLink> {
        val url = if (isTv && season != null && episode != null) {
            "$VIDROCK/api/tv/$id/$season/$episode"
        } else {
            "$VIDROCK/api/movie/$id"
        }
        val headers = mapOf("Referer" to "$VIDROCK/", "Origin" to VIDROCK)
        val root = getJson(url, headers) ?: return emptyList()
        val out = mutableListOf<FileLink>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val name = keys.next() ?: continue
            val entry = root.optJSONObject(name) ?: continue
            val packed = entry.optString("url").trim()
            if (packed.isBlank()) continue
            val packedBytes = b64(packed, true)
            if (packedBytes.size < 28) continue
            var uri = decryptGcm(
                STREAM_KEY,
                packedBytes.copyOfRange(0, 12),
                packedBytes.copyOfRange(12, packedBytes.size),
            )?.takeIf { isHttp(it) } ?: continue
            if (!uri.contains(".m3u8", true)) {
                // Atlas-style quality list: pick the highest resolution MP4.
                val arr = runCatching { JSONArray(getText(uri, headers).orEmpty()) }.getOrNull()
                val best = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                    val q = arr?.optJSONObject(i) ?: return@mapNotNull null
                    val u = q.optString("url").takeIf { isHttp(it) } ?: return@mapNotNull null
                    q.optInt("resolution") to u
                }.maxByOrNull { it.first }?.second
                if (best == null && name.equals("atlas", true)) continue
                if (best != null) uri = best
            }
            out += link("vidrock-$name", "$name (Vidrock)", uri, headers + mapOf("User-Agent" to Http.UA), entry.optString("language").takeIf { it.isNotBlank() })
        }
        return out
    }

    // ----------------------------------------------------------------- Videasy

    private suspend fun videasy(
        id: String, isTv: Boolean, season: Int?, episode: Int?,
        title: String, year: String?, imdbId: String?,
    ): List<FileLink> {
        val out = mutableListOf<FileLink>()
        val encodedTitle = java.net.URLEncoder.encode(title, "UTF-8")
        for ((name, endpoint) in VIDEASY_SERVERS) {
            if (name == "Yoru" && isTv) continue // Yoru is movie-only
            val qs = mutableListOf(
                "title=$encodedTitle",
                "mediaType=${if (isTv) "tv" else "movie"}",
                "year=${year.orEmpty()}",
                "tmdbId=$id",
                "imdbId=${imdbId.orEmpty()}",
            )
            if (isTv && season != null && episode != null) {
                qs += "episodeId=$episode"
                qs += "seasonId=$season"
            }
            val extract = "$VIDEASY_API/$endpoint/sources-with-title?${qs.joinToString("&")}"
            val headers = mapOf("Referer" to "https://player.videasy.net/", "Origin" to "https://player.videasy.net")
            val enc = getText(extract, headers) ?: continue
            val body = JSONObject().put("text", enc).put("id", id).toString()
            val res = runCatching {
                Http.request(
                    VIDEASY_DEC,
                    method = "POST",
                    body = body,
                    contentType = "application/json",
                    headers = headers,
                )
            }.getOrNull() ?: continue
            if (res.code !in 200..299) continue
            val result = runCatching {
                val obj = JSONObject(res.body)
                when (val v = obj.opt("result")) {
                    is String -> JSONObject(v)
                    is JSONObject -> v
                    else -> null
                }
            }.getOrNull() ?: continue
            val uri = (result.optJSONArray("sources")?.optJSONObject(0)?.optString("url"))
                ?.takeIf { isHttp(it) } ?: continue
            val subs = mutableListOf<SubtitleTrack>()
            val tracks = result.optJSONArray("subtitles")
            for (i in 0 until (tracks?.length() ?: 0)) {
                val s = tracks?.optJSONObject(i) ?: continue
                val u = s.optString("url").takeIf { isHttp(it) } ?: continue
                subs += SubtitleTrack(url = u, lang = s.optString("lang").ifBlank { "Unknown" }, source = "Streamflix")
            }
            out += link("videasy-$name", "$name (Videasy)", uri, headers, "English", subs)
        }
        return out
    }

    // ------------------------------------------------------------------ Vidzee

    private suspend fun masterKey(): String? {
        vidzeeMasterKey?.let { return it }
        val raw = getText("$VIDZEE_CORE/api-key", mapOf("Origin" to VIDZEE_PLAYER, "Referer" to "$VIDZEE_PLAYER/")) ?: return null
        val data = b64(raw.trim())
        if (data.size < 28) return null
        val key = MessageDigest.getInstance("SHA-256").digest(VIDZEE_PASS.toByteArray())
        val combined = data.copyOfRange(28, data.size) + data.copyOfRange(12, 28)
        val decrypted = decryptGcm(key, data.copyOfRange(0, 12), combined)
        if (!decrypted.isNullOrBlank()) vidzeeMasterKey = decrypted
        return decrypted
    }

    private suspend fun vidzee(id: String, isTv: Boolean, season: Int?, episode: Int?): List<FileLink> {
        val key = masterKey() ?: return emptyList()
        val base = if (isTv && season != null && episode != null) {
            "$VIDZEE_PLAYER/api/server?id=$id&ss=$season&ep=$episode"
        } else {
            "$VIDZEE_PLAYER/api/server?id=$id"
        }
        val headers = mapOf("Referer" to "$VIDZEE_PLAYER/", "Origin" to VIDZEE_PLAYER, "User-Agent" to Http.UA)
        val out = mutableListOf<FileLink>()
        for ((name, index) in VIDZEE_SERVERS) {
            val json = getJson("$base&sr=$index", headers) ?: continue
            val encrypted = json.optJSONArray("url")?.optJSONObject(0)?.optString("link").orEmpty()
            if (encrypted.isBlank()) continue
            val decoded = String(b64(encrypted), Charsets.UTF_8)
            val parts = decoded.split(":")
            if (parts.size != 2) continue
            val padded = ByteArray(32)
            key.toByteArray().copyInto(padded, 0, 0, minOf(32, key.length))
            val uri = decryptCbc(padded, b64(parts[0]), b64(parts[1]))?.takeIf { isHttp(it) } ?: continue
            val subs = mutableListOf<SubtitleTrack>()
            val tracks = json.optJSONArray("tracks")
            for (i in 0 until (tracks?.length() ?: 0)) {
                val s = tracks?.optJSONObject(i) ?: continue
                val u = s.optString("url").takeIf { isHttp(it) } ?: continue
                subs += SubtitleTrack(url = u, lang = s.optString("lang").ifBlank { "Unknown" }, source = "Streamflix")
            }
            out += link("vidzee-$name", "$name (Vidzee)", uri, headers, name, subs)
        }
        return out
    }

    /** Kept for callers that need to drop a poisoned cached key after a 403. */
    fun clearCaches() {
        vidzeeMasterKey = null
    }
}
