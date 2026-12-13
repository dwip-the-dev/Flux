package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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
    private const val MAX_CACHED_SCRIPTS = 16
    private const val MAX_SCRIPT_CHARS = 4_000_000
    private const val MAX_SCRIPT_BYTES = 4_000_000L
    private const val MAX_MANIFEST_PLUGINS = 1_000
    private const val MAX_RAW_STREAMS_CHARS = 4_000_000

    // Bounded LRU: previously an unbounded ConcurrentHashMap retained every
    // script ever fetched (each up to Http's 8MB body cap) for the process
    // lifetime unless the plugin was explicitly removed.
    private val scriptMemoryCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > MAX_CACHED_SCRIPTS
    }

    private fun cacheGet(scriptUrl: String): String? =
        synchronized(scriptMemoryCache) { scriptMemoryCache[scriptUrl] }

    private fun cachePut(scriptUrl: String, script: String) {
        synchronized(scriptMemoryCache) { scriptMemoryCache[scriptUrl] = script }
    }

    private fun cacheRemove(scriptUrl: String) {
        synchronized(scriptMemoryCache) { scriptMemoryCache.remove(scriptUrl) }
    }

    var cacheDir: File? = null

    fun clearCacheFor(plugins: List<NuvioPluginConfig>) {
        for (p in plugins) {
            cacheRemove(p.scriptUrl)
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
        var enabledCount = 0
        for (i in 0 until minOf(arr.length(), MAX_MANIFEST_PLUGINS)) {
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

            val defaultEnabled = item.optBoolean("enabled", true) && enabledCount < 6
            if (defaultEnabled) enabledCount++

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

    // Disk reads/writes run on IO here: callers invoke this from scopes that
    // may be on Main, and reading/writing multi-MB scripts there freezes UI.
    private suspend fun loadScript(plugin: NuvioPluginConfig): String? = withContext(Dispatchers.IO) {
        cacheGet(plugin.scriptUrl)?.let { return@withContext it }
        val safeName = plugin.scriptUrl.hashCode().toString() + ".js"
        val cachedFile = cacheDir?.let { File(it, safeName) }
        if (cachedFile != null && cachedFile.exists() &&
            cachedFile.length() in 51..MAX_SCRIPT_BYTES
        ) {
            val disk = runCatching { cachedFile.readText() }.getOrNull()
            if (!disk.isNullOrBlank() && disk.length <= MAX_SCRIPT_CHARS) {
                cachePut(plugin.scriptUrl, disk)
                return@withContext disk
            }
        }
        val res = runCatching { Http.get(plugin.scriptUrl) }.getOrNull() ?: return@withContext null
        if (res.code in 200..299 && res.body.isNotBlank() && res.body.length <= MAX_SCRIPT_CHARS) {
            cachePut(plugin.scriptUrl, res.body)
            cachedFile?.parentFile?.mkdirs()
            runCatching { cachedFile?.writeText(res.body) }
            return@withContext res.body
        }
        return@withContext null
    }

    suspend fun fetchPluginStreams(
        plugins: List<NuvioPluginConfig>,
        tmdbId: String?,
        kind: MediaKind,
        season: Int? = null,
        episode: Int? = null,
        imdbId: String? = null,
        title: String? = null,
        year: String? = null,
    ): List<FileLink> = coroutineScope {
        val out = java.util.Collections.synchronizedList(mutableListOf<FileLink>())
        fetchPluginStreamsStreaming(plugins, tmdbId, kind, season, episode, imdbId, title, year) { chunk ->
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
        imdbId: String? = null,
        title: String? = null,
        year: String? = null,
        onBatch: suspend (List<FileLink>) -> Unit,
    ) = coroutineScope {
        // A series request (season present) is TV even when the item kind is
        // UNKNOWN; without a TMDB id, resolve from IMDb/title like the other
        // TMDB-keyed sources instead of silently skipping every plugin.
        val mediaType = if (kind == MediaKind.SERIES || season != null) "tv" else "movie"
        val numericTmdb = tmdbId?.removePrefix("tmdb:")?.trim()?.takeIf { it.isNotBlank() }
            ?: VidSrcMoonGetterSource.resolveTmdbId(null, imdbId, title, year, mediaType == "tv")?.toString()
            ?: return@coroutineScope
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

        // Bound concurrent plugin executions so a long enabled-plugin list
        // cannot pin unlimited JS/IO threads at once (the engine also caps
        // executions globally). The permit is taken before onBatch so a slow
        // batch consumer does not block other plugins.
        val pluginSemaphore = Semaphore(4)
        active.distinctBy { it.scriptUrl }.map { plugin ->
            async {
                val parsed = pluginSemaphore.withPermit {
                    val script = loadScript(plugin) ?: return@withPermit emptyList<FileLink>()
                    val rawStreamsJson = withTimeoutOrNull(14_000L) {
                        try {
                            NuvioPluginEngine.executeGetStreams(
                                script = script,
                                tmdbId = numericTmdb,
                                mediaType = mediaType,
                                season = season,
                                episode = episode,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                    } ?: return@withPermit emptyList<FileLink>()
                    withContext(Dispatchers.Default) {
                        parsePluginStreamsJson(rawStreamsJson, plugin.name)
                    }
                }
                if (parsed.isNotEmpty()) onBatch(parsed)
            }
        }.awaitAll()
    }

    internal fun parsePluginStreamsJson(
        rawJson: String,
        pluginName: String,
    ): List<FileLink> {
        if (rawJson.length > MAX_RAW_STREAMS_CHARS) return emptyList()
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
