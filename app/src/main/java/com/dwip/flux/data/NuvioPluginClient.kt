package com.dwip.flux.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class NuvioPluginConfig(
    val id: String,
    val name: String,
    val repoName: String,
    val repoUrl: String,
    val scriptUrl: String,
    val description: String = "",
    val supportedTypes: List<String> = listOf("movie", "tv"),
    val enabled: Boolean = true,
    val logo: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("repoName", repoName)
        put("repoUrl", repoUrl)
        put("scriptUrl", scriptUrl)
        put("description", description)
        put("supportedTypes", JSONArray(supportedTypes))
        put("enabled", enabled)
        put("logo", logo ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(o: JSONObject): NuvioPluginConfig? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val scriptUrl = o.optString("scriptUrl").takeIf { it.startsWith("http") } ?: return null
            val typesArr = o.optJSONArray("supportedTypes")
            val types = if (typesArr != null) {
                (0 until typesArr.length()).mapNotNull { typesArr.optString(it).takeIf { t -> t.isNotBlank() } }
            } else {
                listOf("movie", "tv")
            }
            return NuvioPluginConfig(
                id = id,
                name = o.optString("name", id),
                repoName = o.optString("repoName", "Nuvio Repo"),
                repoUrl = o.optString("repoUrl", scriptUrl),
                scriptUrl = scriptUrl,
                description = o.optString("description", ""),
                supportedTypes = types,
                enabled = o.optBoolean("enabled", true),
                logo = o.optString("logo").takeIf { it.startsWith("http") },
            )
        }

        fun listFromJson(raw: String?): List<NuvioPluginConfig> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::fromJson) }
            }.getOrDefault(emptyList())
        }

        fun listToJson(list: List<NuvioPluginConfig>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()
    }
}

object NuvioPluginClient {
    private val scriptMemoryCache = ConcurrentHashMap<String, String>()
    var cacheDir: File? = null

    fun clearCacheFor(plugins: List<NuvioPluginConfig>) {
        for (p in plugins) {
            scriptMemoryCache.remove(p.scriptUrl)
            val safeName = p.scriptUrl.hashCode().toString() + ".js"
            cacheDir?.let { File(it, safeName).delete() }
        }
    }

    fun parseRepoManifest(
        rawJson: String,
        manifestUrl: String,
    ): Pair<String, List<NuvioPluginConfig>> {
        val baseHttp = manifestUrl.toHttpUrlOrNull()
        val trimmed = rawJson.trim()
        val repoName: String
        val arr: JSONArray

        if (trimmed.startsWith("[")) {
            repoName = baseHttp?.host ?: "Nuvio Plugins"
            arr = JSONArray(trimmed)
        } else {
            val obj = JSONObject(trimmed)
            repoName = obj.optString("name").ifBlank { baseHttp?.host ?: "Nuvio Plugins" }
            arr = obj.optJSONArray("scrapers")
                ?: obj.optJSONArray("providers")
                ?: JSONArray()
        }

        val plugins = mutableListOf<NuvioPluginConfig>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
            val filename = item.optString("filename")
                .ifBlank { item.optString("url") }
                .ifBlank { item.optString("src") }
                .takeIf { it.isNotBlank() }
                ?: continue
            val scriptUrl = if (filename.startsWith("http", true)) {
                filename
            } else {
                baseHttp?.resolve(filename)?.toString() ?: continue
            }
            val supportedTypes = item.optJSONArray("supportedTypes")?.let { tArr ->
                (0 until tArr.length()).mapNotNull { tArr.optString(it).takeIf { s -> s.isNotBlank() } }
            }?.ifEmpty { listOf("movie", "tv") } ?: listOf("movie", "tv")

            val defaultEnabled = item.optBoolean("enabled", true) && plugins.count { it.enabled } < 6

            plugins += NuvioPluginConfig(
                id = "${baseHttp?.host.orEmpty()}:$id",
                name = item.optString("name").ifBlank { id },
                repoName = repoName,
                repoUrl = manifestUrl,
                scriptUrl = scriptUrl,
                description = item.optString("description", ""),
                supportedTypes = supportedTypes,
                enabled = defaultEnabled,
                logo = item.optString("logo").takeIf { it.startsWith("http") },
            )
        }
        return repoName to plugins
    }

    private suspend fun loadScript(plugin: NuvioPluginConfig): String? {
        scriptMemoryCache[plugin.scriptUrl]?.let { return it }
        val safeName = plugin.scriptUrl.hashCode().toString() + ".js"
        val cachedFile = cacheDir?.let { File(it, safeName) }
        if (cachedFile != null && cachedFile.exists() && cachedFile.length() > 50) {
            val disk = runCatching { cachedFile.readText() }.getOrNull()
            if (!disk.isNullOrBlank()) {
                scriptMemoryCache[plugin.scriptUrl] = disk
                return disk
            }
        }
        val res = runCatching { Http.get(plugin.scriptUrl) }.getOrNull() ?: return null
        if (res.code in 200..299 && res.body.isNotBlank()) {
            scriptMemoryCache[plugin.scriptUrl] = res.body
            cachedFile?.parentFile?.mkdirs()
            runCatching { cachedFile?.writeText(res.body) }
            return res.body
        }
        return null
    }

    suspend fun fetchPluginStreams(
        plugins: List<NuvioPluginConfig>,
        tmdbId: String?,
        kind: MediaKind,
        season: Int? = null,
        episode: Int? = null,
    ): List<FileLink> = coroutineScope {
        val out = java.util.Collections.synchronizedList(mutableListOf<FileLink>())
        fetchPluginStreamsStreaming(plugins, tmdbId, kind, season, episode) { chunk ->
            out.addAll(chunk)
        }
        out.toList()
    }

    suspend fun fetchPluginStreamsStreaming(
        plugins: List<NuvioPluginConfig>,
        tmdbId: String?,
        kind: MediaKind,
        season: Int? = null,
        episode: Int? = null,
        onBatch: suspend (List<FileLink>) -> Unit,
    ) = coroutineScope {
        val numericTmdb = tmdbId?.removePrefix("tmdb:")?.trim()?.takeIf { it.isNotBlank() } ?: return@coroutineScope
        val mediaType = if (kind == MediaKind.SERIES) "tv" else "movie"
        val active = plugins.filter { plugin ->
            plugin.enabled && (
                plugin.supportedTypes.isEmpty() ||
                    plugin.supportedTypes.any { t ->
                        t.equals(mediaType, true) ||
                            (mediaType == "tv" && (t.equals("series", true) || t.equals("anime", true)))
                    }
                )
        }
        if (active.isEmpty()) return@coroutineScope

        active.map { plugin ->
            async {
                val script = loadScript(plugin) ?: return@async
                val rawStreamsJson = withTimeoutOrNull(14_000L) {
                    runCatching {
                        NuvioPluginEngine.executeGetStreams(
                            script = script,
                            tmdbId = numericTmdb,
                            mediaType = mediaType,
                            season = season,
                            episode = episode,
                        )
                    }.getOrNull()
                } ?: return@async
                val parsed = withContext(Dispatchers.Default) {
                    parsePluginStreamsJson(rawStreamsJson, plugin.name)
                }
                if (parsed.isNotEmpty()) onBatch(parsed)
            }
        }.awaitAll()
    }

    internal fun parsePluginStreamsJson(
        rawJson: String,
        pluginName: String,
    ): List<FileLink> {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank() || trimmed == "null") return emptyList()
        return runCatching {
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("streams") ?: JSONArray()
            }
            val fakeEnvelope = JSONObject().put("streams", arr).toString()
            StremioAddonClient.parseStreamsJson(fakeEnvelope, pluginName)
        }.getOrDefault(emptyList())
    }
}
