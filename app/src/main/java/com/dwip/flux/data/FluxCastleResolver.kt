package com.dwip.flux.data
import com.dwip.flux.FluxApp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Castle stream resolver ported from AnyFilm's CastleNetworkClient.
 * The API answers AES-encrypted payloads: keys come from
 * /v0.1/system/getSecurityKey/{1,6} plus a JNI suffix; responses are
 * AES/CBC/PKCS5 with the key reused as IV. Resolves search → movie → HLS.
 */
object FluxCastleResolver {

    private val HOSTS = listOf(
        "https://api.hwnou.com", "https://api.flucn.com",
        "https://api.fszcxy.com", "https://api.castlemov.in",
    )
    private const val CHANNEL = "IndiaA"
    private const val CLIENT_TYPE = "1"
    private const val LANG = "en-US"
    private const val PACKAGE = "com.external.castle"
    private const val APK_SIGN = "ED0955EB04E67A1D9F3305B95454FED485261475"
    private val JNI_SUFFIX = "T!BgJB".toByteArray()
    private val JNI_SUFFIX_TV = "w4rQ=n".toByteArray()
    private val UA = mapOf("User-Agent" to "okhttp/4.9.0")

    @Volatile
    private var activeHost = ""
    @Volatile
    private var activeKey: ByteArray? = null
    @Volatile
    private var tvKey: ByteArray? = null

    suspend fun resolve(
        title: String,
        season: Int?,
        episode: Int?,
    ): List<FileLink> = withContext(Dispatchers.IO) {
        if (title.isBlank() || !initKeys()) return@withContext emptyList()
        val search = get("film-api/v1.1.0/movie/searchByKeyword", mapOf(
            "keyword" to title.trim(), "mode" to "1", "page" to "1", "size" to "30",
        )) ?: return@withContext emptyList()
        val rows = (search.optJSONObject("data") ?: search).optJSONArray("rows") ?: return@withContext emptyList()
        var movieId = ""
        var best = -1
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.optString("movieId").ifBlank { row.optString("id") }.ifBlank { row.optString("redirectId") }
            if (id.isBlank() || id == "0") continue
            val name = row.optString("title").ifBlank { row.optString("name") }
            var score = 0
            if (name.equals(title, true)) score = 10
            else if (name.contains(title, true) || title.contains(name, true)) score = 4
            if (score > best) { best = score; movieId = id }
        }
        if (movieId.isBlank() || best < 4) return@withContext emptyList()

        val detail = get("film-api/v1.9.9/movie", mapOf("movieId" to movieId))
        val data = detail?.optJSONObject("data") ?: detail ?: JSONObject()
        var targetId = movieId
        var epId = movieId
        if (season != null && season > 0) {
            val seasons = data.optJSONArray("seasons")
            for (i in 0 until (seasons?.length() ?: 0)) {
                val s = seasons?.optJSONObject(i) ?: continue
                if (s.optInt("number") == season) { targetId = s.optString("movieId", movieId); break }
            }
        }
        val targetData = if (targetId != movieId) {
            (get("film-api/v1.9.9/movie", mapOf("movieId" to targetId))?.optJSONObject("data") ?: data)
        } else data
        val episodes = targetData.optJSONArray("episodes")
        var foundEp: JSONObject? = null
        for (i in 0 until (episodes?.length() ?: 0)) {
            val e = episodes?.optJSONObject(i) ?: continue
            if (episode != null && episode > 0 && e.optInt("number") == episode) { foundEp = e; break }
        }
        if (foundEp == null && episodes != null && episodes.length() > 0) foundEp = episodes.optJSONObject(0)
        if (foundEp != null) epId = foundEp.optString("id", targetId)

        val body = JSONObject()
            .put("mode", "1")
            .put("appMarket", "GuanWang")
            .put("clientType", CLIENT_TYPE)
            .put("woolUser", "false")
            .put("apkSignKey", APK_SIGN)
            .put("androidVersion", "13")
            .put("movieId", targetId)
            .put("episodeId", epId)
            .put("isNewUser", "true")
            .put("resolution", "2")
            .put("packageName", PACKAGE)
        val play = post("film-api/v2.0.1/movie/getVideo2", body)
        val streamData = play?.optJSONObject("data") ?: return@withContext emptyList()
        val baseUrl = streamData.optString("videoUrl")
        if (baseUrl.isBlank()) return@withContext emptyList()

        val out = mutableListOf<FileLink>()
        val signed = baseUrl.contains("Signature=", true) || baseUrl.contains("KeyName=", true) || baseUrl.contains("Expires=", true)
        fun add(url: String, quality: String) {
            out += FileLink(
                label = "Castle · $quality", url = url, quality = quality,
                host = Util.hostOf(url), sourceLabel = "Castle", directUrl = url,
                directHeaders = UA, directIsHls = url.contains(".m3u8", true),
            )
        }
        if (!signed && baseUrl.contains("/720/")) {
            add(baseUrl.replace("/720/", "/1080/"), "1080p")
        }
        add(baseUrl, "720p")
        if (!signed && baseUrl.contains("/720/")) add(baseUrl.replace("/720/", "/480/"), "480p")

        val subs = mutableListOf<SubtitleTrack>()
        val subsArr = streamData.optJSONArray("subtitles")
        for (i in 0 until (subsArr?.length() ?: 0)) {
            val s = subsArr?.optJSONObject(i) ?: continue
            val u = s.optString("url")
            if (u.startsWith("http", true)) {
                subs += SubtitleTrack(url = u, lang = s.optString("title").ifBlank { "Unknown" }, source = "Castle")
            }
        }
        if (subs.isNotEmpty()) return@withContext out.map { it.copy(subtitles = subs) }
        out
    }

    private suspend fun initKeys(): Boolean {
        if (activeHost.isNotBlank() && activeKey != null) return true
        val override = runCatching {
            FluxApp.instance.prefs.castleBaseUrl.takeIf { it.isNotBlank() }?.trimEnd('/')
        }.getOrNull()
        for (host in (if (override != null) listOf(override) + HOSTS else HOSTS)) {
            val mobile = fetchKey(host, "1", JNI_SUFFIX)
            val tv = fetchKey(host, "6", JNI_SUFFIX_TV)
            if (mobile != null) { activeHost = host; activeKey = mobile; tvKey = tv; return true }
        }
        return false
    }

    private suspend fun fetchKey(host: String, type: String, suffix: ByteArray): ByteArray? = runCatching {
        val params = mapOf("channel" to CHANNEL, "clientType" to (if (type == "1") CLIENT_TYPE else "6"), "lang" to LANG)
        val raw = Http.request(buildUrl(host, "v0.1/system/getSecurityKey/$type", params), headers = UA)
        if (raw.code !in 200..299 || raw.body.isBlank()) return null
        val b64 = (JSONObject(raw.body).opt("data") ?: return null).toString()
        val decoded = Base64.getDecoder().decode(b64)
        val full = decoded + suffix
        full.copyOfRange(0, minOf(16, full.size))
    }.getOrNull()

    private fun decrypt(text: String): JSONObject? {
        val trimmed = text.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) return runCatching { JSONObject(trimmed) }.getOrNull()
        val keys = listOfNotNull(activeKey, tvKey).distinct()
        for (key in keys) {
            val result = runCatching {
                val ct = Base64.getDecoder().decode(trimmed)
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
                JSONObject(String(cipher.doFinal(ct), Charsets.UTF_8))
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    fun clearCaches() {
        activeHost = ""
        activeKey = null
        tvKey = null
    }

    private suspend fun get(endpoint: String, params: Map<String, String>): JSONObject? = runCatching {
        if (activeHost.isBlank() || activeKey == null) return null
        val res = Http.request(buildUrl(activeHost, endpoint, params), headers = UA)
        if (res.code in 200..299 && res.body.isNotBlank()) decrypt(res.body) else null
    }.getOrNull()

    private suspend fun post(endpoint: String, body: JSONObject): JSONObject? = runCatching {
        if (activeHost.isBlank() || activeKey == null) return null
        val res = Http.request(
            buildUrl(activeHost, endpoint, emptyMap()),
            method = "POST", headers = UA, body = body.toString(), contentType = "application/json",
        )
        if (res.code in 200..299 && res.body.isNotBlank()) decrypt(res.body) else null
    }.getOrNull()

    private fun buildUrl(host: String, endpoint: String, params: Map<String, String>): String {
        val all = params + mapOf("channel" to CHANNEL, "clientType" to CLIENT_TYPE, "lang" to LANG, "packageName" to PACKAGE)
        return "$host/$endpoint?" + all.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
    }
}
