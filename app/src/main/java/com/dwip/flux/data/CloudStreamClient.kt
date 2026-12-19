package com.dwip.flux.data

import com.dwip.flux.FluxApp
import com.lagradost.cloudstream3.ExtractorLink
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.Plugin
import com.lagradost.cloudstream3.PluginManager
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import dalvik.system.DexClassLoader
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * CloudStream 3 repository / plugins.json / .cs3 archive manager and sandboxed DEX executor.
 */
object CloudStreamClient {
    private const val MAX_MANIFEST_PLUGINS = 1_000
    private const val MAX_PLUGIN_LISTS = 20
    private const val MAX_LOADED_PLUGINS = 32
    private const val MAX_CS3_BYTES = 64L * 1024 * 1024
    private const val MAX_DEX_BYTES = 64L * 1024 * 1024
    private const val MAX_MANIFEST_JSON_BYTES = 1L * 1024 * 1024
    private const val MAX_ZIP_ENTRIES = 100
    private const val MAX_SEARCH_RESULTS = 100
    private const val MAX_LINKS_PER_PLUGIN = 500
    private const val MAX_SUBTITLES_PER_PLUGIN = 100
    private const val MAX_CONCURRENT_PLUGINS = 4

    var cacheDir: File? = null
    private val loadedApis = ConcurrentHashMap<String, List<MainAPI>>()

    // Serializes DexClassLoader creation + PluginManager registration.
    // Without it, concurrent fetches for the same plugin each miss the cache,
    // download/extract the same files concurrently (truncating each other's
    // reads), and double-register APIs; the before/after slice of the global
    // registeredApis list also races and can steal another plugin's APIs.
    private val loadLock = Any()
    private val pluginSemaphore = Semaphore(MAX_CONCURRENT_PLUGINS)

    // SHA-256 hex of the canonical (public-http-upgraded) plugin URL, used
    // for cache filenames instead of the collision-prone String hash code.
    private fun pluginCacheKey(pluginUrl: String): String =
        FluxDbPolicy.streamCacheKey(upgradePublicHttpScheme(pluginUrl.trim()))

    private fun renameReplacing(tmp: File, target: File): Boolean {
        if (tmp.renameTo(target)) return true
        target.delete()
        return tmp.renameTo(target)
    }

    fun looksLikeCloudStreamRepo(rawJson: String, url: String): Boolean {
        val trimmed = rawJson.trim()
        if (url.endsWith(".cs3", true)) return true
        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return false
            val first = arr.optJSONObject(0) ?: return false
            return first.has("internalName") && (first.has("url") || first.has("tvTypes"))
        }
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return false
        return obj.has("pluginLists") || (obj.has("manifestVersion") && obj.has("name"))
    }

    fun parsePluginsArrayJson(
        rawJson: String,
        repoName: String,
        repoUrl: String,
    ): List<CloudStreamPluginConfig> {
        val arr = runCatching { JSONArray(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val canonicalRepoUrl = httpUrlTextOrNull(repoUrl)?.let(::upgradePublicHttpScheme) ?: repoUrl
        val baseHttp = canonicalRepoUrl.toHttpUrlOrNull()
        val list = mutableListOf<CloudStreamPluginConfig>()
        for (i in 0 until minOf(arr.length(), MAX_MANIFEST_PLUGINS)) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").ifBlank { o.optString("internalName") }.takeIf { it.isNotBlank() } ?: continue
            val rawPluginUrl = o.optString("url").takeIf { it.isNotBlank() } ?: continue
            val absolutePluginUrl = httpUrlTextOrNull(rawPluginUrl)
            val pluginUrl = if (absolutePluginUrl != null) {
                upgradePublicHttpScheme(absolutePluginUrl)
            } else {
                baseHttp?.resolve(rawPluginUrl.trim())?.toString()?.let(::upgradePublicHttpScheme) ?: continue
            }
            val status = o.optInt("status", 1)
            if (status == 0) continue

            val tvArr = o.optJSONArray("tvTypes")
            val tvTypes = if (tvArr != null) {
                (0 until tvArr.length()).mapNotNull { tvArr.optString(it).takeIf { s -> s.isNotBlank() } }
            } else listOf("Movie", "TvSeries")

            list += CloudStreamPluginConfig(
                id = "${baseHttp?.host.orEmpty()}:${o.optString("internalName").ifBlank { name }}",
                name = name,
                repoName = repoName,
                repoUrl = canonicalRepoUrl,
                pluginUrl = pluginUrl,
                internalName = o.optString("internalName", name),
                language = o.optString("language", "en"),
                tvTypes = tvTypes,
                iconUrl = httpUrlTextOrNull(o.optString("iconUrl"))?.let(::upgradePublicHttpScheme),
                version = o.optInt("version", 1),
                // No auto-enable: the user enables each plugin in settings.
                enabled = false,
            )
        }
        return list
    }

    suspend fun installFromUrl(rawUrl: String): Result<Pair<String, List<CloudStreamPluginConfig>>> = runCatching {
        val trimmedRaw = rawUrl.trim()
        val stripped = if (trimmedRaw.startsWith("cloudstreamrepo://", ignoreCase = true)) {
            trimmedRaw.substring("cloudstreamrepo://".length).trim()
        } else {
            trimmedRaw
        }
        val schemed = if (httpUrlTextOrNull(stripped) != null) stripped else "https://$stripped"
        val cleanUrl = upgradePublicHttpScheme(schemed)
        require(httpUrlTextOrNull(cleanUrl) != null && cleanUrl.toHttpUrlOrNull() != null) {
            "Invalid CloudStream repo URL"
        }

        val pathless = cleanUrl.substringBefore('?').substringBefore('#')
        if (pathless.endsWith(".cs3", true)) {
            val fileName = cleanUrl.substringAfterLast('/').substringBefore('?').substringBefore('#').ifBlank { "Plugin" }
            val stem = fileName.substring(0, fileName.length - 4) // drop ".cs3"/".CS3"
            val cfg = CloudStreamPluginConfig(
                id = pluginCacheKey(cleanUrl),
                name = stem,
                repoName = cleanUrl.toHttpUrlOrNull()?.host ?: "Direct .cs3",
                repoUrl = cleanUrl,
                pluginUrl = cleanUrl,
                internalName = stem,
                enabled = false,
            )
            return@runCatching cfg.repoName to listOf(cfg)
        }

        val res = Http.get(cleanUrl, acceptJson = true)
        require(res.code in 200..299 && res.body.isNotBlank()) { "CloudStream repo HTTP ${res.code}" }
        val body = res.body.trim()

        if (body.startsWith("[")) {
            val host = cleanUrl.toHttpUrlOrNull()?.host ?: "CloudStream Plugins"
            val plugins = parsePluginsArrayJson(body, host, cleanUrl)
            require(plugins.isNotEmpty()) { "No active CloudStream plugins found in list." }
            return@runCatching host to plugins
        }

        val repoObj = JSONObject(body)
        val repoName = repoObj.optString("name").ifBlank { cleanUrl.toHttpUrlOrNull()?.host ?: "CloudStream Repo" }
        val listsArr = repoObj.optJSONArray("pluginLists") ?: JSONArray()
        val baseHttp = cleanUrl.toHttpUrlOrNull()
        val allPlugins = mutableListOf<CloudStreamPluginConfig>()
        for (i in 0 until minOf(listsArr.length(), MAX_PLUGIN_LISTS)) {
            val rawListUrl = listsArr.optString(i).takeIf { it.isNotBlank() } ?: continue
            val absoluteListUrl = httpUrlTextOrNull(rawListUrl)
            val listUrl = if (absoluteListUrl != null) {
                upgradePublicHttpScheme(absoluteListUrl)
            } else {
                baseHttp?.resolve(rawListUrl.trim())?.toString()?.let(::upgradePublicHttpScheme) ?: continue
            }
            val listRes = runCatching { Http.get(listUrl, acceptJson = true) }.getOrNull() ?: continue
            if (listRes.code in 200..299 && listRes.body.isNotBlank()) {
                allPlugins += parsePluginsArrayJson(listRes.body, repoName, cleanUrl)
            }
        }
        require(allPlugins.isNotEmpty()) { "Repository \"$repoName\" returned 0 plugins." }
        repoName to allPlugins.distinctBy { it.pluginUrl }
    }

    suspend fun fetchStreamsStreaming(
        plugins: List<CloudStreamPluginConfig>,
        item: MediaItem,
        season: Int? = null,
        episode: Int? = null,
        onBatch: suspend (List<FileLink>) -> Unit,
    ) = coroutineScope {
        val active = plugins.filter { it.enabled }
        if (active.isEmpty()) return@coroutineScope

        active.map { plugin ->
            async {
                // Plugin search/load/link extraction runs blocking JS and
                // network calls; on the caller's (Main) dispatcher that
                // froze the stream-selection sheet for seconds at a time.
                // The semaphore (acquired inside the timeout, so queueing
                // counts against the budget) bounds concurrent plugin
                // executions: plugin code such as the shim's runBlocking
                // requests can otherwise pin multiple IO threads each and
                // starve the shared IO pool.
                val links = withTimeoutOrNull(14_000L) {
                    pluginSemaphore.withPermit {
                        withContext(Dispatchers.IO) { executePlugin(plugin, item, season, episode) }
                    }
                }.orEmpty()
                if (links.isNotEmpty()) onBatch(links)
            }
        }.awaitAll()
    }

    private suspend fun executePlugin(
        plugin: CloudStreamPluginConfig,
        item: MediaItem,
        season: Int?,
        episode: Int?,
    ): List<FileLink> {
        val apis = ensureLoadedApis(plugin)
        if (apis.isEmpty()) return emptyList()
        val out = mutableListOf<FileLink>()

        for (api in apis) {
            try {
                val results = api.search(item.title).orEmpty().take(MAX_SEARCH_RESULTS)
                // Fail closed on title: a non-exact first hit is a different
                // movie, and its streams must never be presented as this one.
                val bestMatch = results.firstOrNull {
                    it.name.equals(item.title, ignoreCase = true)
                } ?: continue

                val loaded = api.load(bestMatch.url) ?: continue
                val dataUrl = when (loaded) {
                    is TvSeriesLoadResponse -> {
                        val matchingEp = loaded.episodes.firstOrNull { ep ->
                            (season == null || ep.season == season) && (episode == null || ep.episode == episode)
                        }
                        // Fail closed on episode too: another episode's
                        // streams are worse than none. With no episode
                        // requested, fall back to the series dataUrl.
                        matchingEp?.data ?: if (season == null && episode == null) {
                            loaded.dataUrl
                        } else {
                            continue
                        }
                    }
                    is MovieLoadResponse -> loaded.dataUrl
                    else -> loaded.dataUrl
                }

                val collectedSubs = mutableListOf<SubtitleTrack>()
                val collectedLinks = mutableListOf<ExtractorLink>()
                api.loadLinks(
                    data = dataUrl,
                    isCasting = false,
                    subtitleCallback = { s: SubtitleFile ->
                        if (httpUrlTextOrNull(s.url) != null && collectedSubs.size < MAX_SUBTITLES_PER_PLUGIN) {
                            collectedSubs += SubtitleTrack(url = s.url, lang = s.lang, source = plugin.name)
                        }
                    },
                    callback = { link: ExtractorLink ->
                        if (httpUrlTextOrNull(link.url) != null && collectedLinks.size < MAX_LINKS_PER_PLUGIN) {
                            collectedLinks += link
                        }
                    },
                )

                for (lnk in collectedLinks) {
                    val hdrs = buildMap {
                        putAll(lnk.headers)
                        if (lnk.referer.isNotBlank()) put("Referer", lnk.referer)
                    }
                    out += FileLink(
                        label = "${lnk.name} · ${lnk.source}",
                        url = lnk.url,
                        quality = lnk.quality.takeIf { it > 0 }?.let { "${it}p" } ?: Util.qualityOf(lnk.name),
                        host = lnk.source,
                        sourceLabel = plugin.name,
                        directUrl = lnk.url,
                        directHeaders = hdrs,
                        directIsHls = lnk.isM3u8 || lnk.url.contains(".m3u8", ignoreCase = true),
                        subtitles = collectedSubs,
                    )
                }
            } catch (e: CancellationException) {
                // Timeout/cancellation must abort the whole plugin run, not be
                // swallowed per-API (runCatching did) while later APIs keep
                // executing blocking plugin code past the deadline.
                throw e
            } catch (_: Throwable) {
                // Any plugin failure (including LinkageError from DEX APIs
                // that do not match the shim) skips only this API.
            }
        }
        return out
    }

    /**
     * Drops a plugin's loaded APIs (and its cached .cs3/.dex files) so its
     * DexClassLoader and classes can be GC'd. Plugins currently executing
     * keep working through their local references. Callers removing plugins
     * should invoke this; previously nothing ever unregistered an API.
     */
    fun clearLoadedApisFor(plugins: List<CloudStreamPluginConfig>) {
        synchronized(loadLock) {
            for (plugin in plugins) {
                val apis = loadedApis.remove(plugin.id)
                if (!apis.isNullOrEmpty()) {
                    synchronized(PluginManager.registeredApis) {
                        PluginManager.registeredApis.removeAll(apis.toSet())
                    }
                }
                runCatching {
                    val root = cacheDir ?: FluxApp.instance.cacheDir
                    val csDir = File(root, "cloudstream")
                    val cacheKey = pluginCacheKey(plugin.pluginUrl)
                    File(csDir, "$cacheKey.cs3").delete()
                    File(csDir, "$cacheKey.cs3.tmp").delete()
                    File(csDir, "$cacheKey.dex").delete()
                    File(csDir, "$cacheKey.dex.tmp").delete()
                    File(csDir, "oat_$cacheKey").deleteRecursively()
                }
            }
        }
    }

    private fun evictLoadedApisLocked(exceptId: String) {
        while (loadedApis.size > MAX_LOADED_PLUGINS) {
            val victimId = loadedApis.keys.firstOrNull { it != exceptId } ?: break
            val victimApis = loadedApis.remove(victimId).orEmpty()
            if (victimApis.isNotEmpty()) {
                synchronized(PluginManager.registeredApis) {
                    PluginManager.registeredApis.removeAll(victimApis.toSet())
                }
            }
        }
    }

    private fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long): Boolean {
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return false
            output.write(buffer, 0, read)
        }
        return true
    }

    private fun readBounded(input: InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        if (!copyBounded(input, out, maxBytes)) return null
        return out.toByteArray()
    }

    // Blocking (download/extract/load) and therefore always called under
    // loadLock; callers are already on Dispatchers.IO.
    private fun ensureLoadedApis(plugin: CloudStreamPluginConfig): List<MainAPI> {
        loadedApis[plugin.id]?.let { return it }
        synchronized(loadLock) {
            loadedApis[plugin.id]?.let { return it }
            val after = runCatching {
                val root = cacheDir ?: FluxApp.instance.cacheDir
                val csDir = File(root, "cloudstream").apply { mkdirs() }
                val cacheKey = pluginCacheKey(plugin.pluginUrl)
                val csFile = File(csDir, "$cacheKey.cs3")
                if (!csFile.exists() || csFile.length() < 128L) {
                    val downloadUrl = httpUrlTextOrNull(plugin.pluginUrl)
                        ?.let(::upgradePublicHttpScheme) ?: return emptyList()
                    val req = okhttp3.Request.Builder().url(downloadUrl).header("User-Agent", Http.UA).build()
                    Http.playerClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return emptyList()
                        val csTmp = File(csDir, "$cacheKey.cs3.tmp")
                        resp.body?.byteStream()?.use { input ->
                            csTmp.outputStream().use { output ->
                                if (!copyBounded(input, output, MAX_CS3_BYTES)) {
                                    runCatching { csTmp.delete() }
                                    return emptyList()
                                }
                            }
                        }
                        if (!renameReplacing(csTmp, csFile)) {
                            runCatching { csTmp.delete() }
                            return emptyList()
                        }
                    }
                }
                if (csFile.length() > MAX_CS3_BYTES) return emptyList()

                var pluginClassName: String? = null
                val dexOut = File(csDir, "$cacheKey.dex")
                val dexTmp = File(csDir, "$cacheKey.dex.tmp")
                ZipInputStream(csFile.inputStream().buffered()).use { zis ->
                    var entry = zis.nextEntry
                    var entryCount = 0
                    while (entry != null) {
                        if (++entryCount > MAX_ZIP_ENTRIES) break
                        when (entry.name) {
                            "manifest.json" -> {
                                val bytes = readBounded(zis, MAX_MANIFEST_JSON_BYTES)
                                if (bytes != null) {
                                    val txt = bytes.toString(Charsets.UTF_8)
                                    pluginClassName = JSONObject(txt).optString("pluginClassName").takeIf { it.isNotBlank() }
                                }
                            }
                            "classes.dex" -> {
                                dexTmp.outputStream().use { out ->
                                    if (!copyBounded(zis, out, MAX_DEX_BYTES)) {
                                        runCatching { dexTmp.delete() }
                                        return emptyList()
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                if (!renameReplacing(dexTmp, dexOut)) return emptyList()
                val className = pluginClassName ?: return emptyList()
                if (!dexOut.exists() || dexOut.length() == 0L) return emptyList()

                val optDir = File(csDir, "oat_$cacheKey").apply { mkdirs() }
                val loader = DexClassLoader(dexOut.absolutePath, optDir.absolutePath, null, FluxApp.instance.classLoader)
                val cls = loader.loadClass(className)
                val beforeCount = synchronized(PluginManager.registeredApis) {
                    PluginManager.registeredApis.size
                }
                val inst = cls.getDeclaredConstructor().newInstance()
                when (inst) {
                    is Plugin -> inst.load(FluxApp.instance.applicationContext)
                    is MainAPI -> synchronized(PluginManager.registeredApis) {
                        if (!PluginManager.registeredApis.contains(inst)) {
                            PluginManager.registeredApis.add(inst)
                        }
                    }
                }
                val slice = synchronized(PluginManager.registeredApis) {
                    PluginManager.registeredApis.drop(beforeCount).toList()
                }
                // Same instance registered twice by one load() must not be
                // returned twice (and executed twice) for this plugin.
                val seenInstances = java.util.Collections.newSetFromMap(
                    java.util.IdentityHashMap<MainAPI, Boolean>(),
                )
                slice.filter { seenInstances.add(it) }
            }.getOrDefault(emptyList())
            if (after.isNotEmpty()) {
                loadedApis[plugin.id] = after
                evictLoadedApisLocked(exceptId = plugin.id)
            }
            return after
        }
    }
}

/**
 * Minimal filter/sort-ready view of a CloudStream search result.
 *
 * The existing search models (`SearchResponse` / `MovieSearchResponse` /
 * `TvSeriesSearchResponse` in `com.lagradost.cloudstream3`) carry only
 * `name`, `url`, `apiName`, `type`, `posterUrl` and (on the concrete
 * classes) `year` — they have no genres, status or rating fields, so they
 * cannot support the full filter set cleanly. This candidate adds those
 * fields with safe defaults; see [toCloudStreamSearchCandidate] to map an
 * existing [SearchResponse] onto it (fields the source does not carry stay
 * null/empty until a provider or caller enriches them).
 */
data class CloudStreamSearchCandidate(
    val title: String,
    val year: Int? = null,
    val type: String? = null,
    val genres: List<String> = emptyList(),
    val status: String? = null,
    val rating: Float? = null,
    val url: String = "",
    val apiName: String = "",
    val posterUrl: String? = null,
)

/**
 * Maps an existing CloudStream [SearchResponse] onto a
 * [CloudStreamSearchCandidate]. The concrete movie/TV classes contribute
 * their `year`; genres/status/rating are not present on the source model
 * and are left empty/null.
 */
fun SearchResponse.toCloudStreamSearchCandidate(): CloudStreamSearchCandidate = CloudStreamSearchCandidate(
    title = name,
    year = when (this) {
        is MovieSearchResponse -> year
        is TvSeriesSearchResponse -> year
        else -> null
    },
    type = type?.name,
    genres = emptyList(),
    status = null,
    rating = null,
    url = url,
    apiName = apiName,
    posterUrl = posterUrl,
)

/**
 * CloudStream-style search filter criteria. All fields are optional; unset
 * fields (including blank-only strings/sets) impose no constraint.
 *
 * - [types]: matched case-insensitively when non-empty. Common aliases are
 *   normalized on both sides, so `"tv"` matches `"TvSeries"` and `"movie"`
 *   matches `"Movie"`.
 * - [minYear]/[maxYear]: inclusive bounds; items with a null year are
 *   excluded as soon as either bound is set.
 * - [genres]: **any-match** — an item passes when its genres intersect the
 *   filter genres (case-insensitively). Items with no genres never pass a
 *   non-empty genre filter.
 * - [statuses]: e.g. `"Completed"`/`"Ongoing"`, case-insensitive; items
 *   with a blank/null status are excluded when set.
 * - [textMustContain]: case-insensitive substring of the title (handy for
 *   sub/dub/quality tags embedded in titles); blank is treated as unset.
 * - [minRating]: items with a null rating are excluded when set.
 */
data class CloudStreamSearchFilters(
    val types: Set<String> = emptySet(),
    val minYear: Int? = null,
    val maxYear: Int? = null,
    val genres: Set<String> = emptySet(),
    val statuses: Set<String> = emptySet(),
    val textMustContain: String? = null,
    val minRating: Float? = null,
)

/** True when any filter field is set (blank-only values count as unset). */
fun CloudStreamSearchFilters.isActive(): Boolean =
    types.any { it.isNotBlank() } ||
        minYear != null ||
        maxYear != null ||
        genres.any { it.isNotBlank() } ||
        statuses.any { it.isNotBlank() } ||
        !textMustContain.isNullOrBlank() ||
        minRating != null

enum class CloudStreamSort {
    /** Provider/search relevance: input order is preserved unchanged. */
    RELEVANCE,
    YEAR_DESC,
    YEAR_ASC,
    RATING_DESC,
    TITLE_ASC,
}

/**
 * Pure filter/sort/dedupe helpers for CloudStream-style search results.
 *
 * The generic overloads take accessor lambdas, so they work with any item
 * model (including the existing `SearchResponse` types); the concrete
 * overloads are a thin convenience layer over
 * [CloudStreamSearchCandidate]. Sorting is stable: equal keys keep their
 * input order, and null years/ratings always sort last.
 */
object CloudStreamFilters {

    fun <T> apply(
        items: List<T>,
        filters: CloudStreamSearchFilters,
        yearOf: (T) -> Int?,
        genresOf: (T) -> List<String>,
        typeOf: (T) -> String?,
        statusOf: (T) -> String?,
        ratingOf: (T) -> Float?,
        titleOf: (T) -> String,
    ): List<T> {
        val wantedTypes = filters.types.mapNotNull { normalizeType(it) }.toSet()
        val wantedGenres = normalizedStrings(filters.genres)
        val wantedStatuses = normalizedStrings(filters.statuses)
        val needle = filters.textMustContain?.trim()?.takeIf { it.isNotEmpty() }
        return items.filter { item ->
            if (wantedTypes.isNotEmpty()) {
                val itemType = normalizeType(typeOf(item)) ?: return@filter false
                if (itemType !in wantedTypes) return@filter false
            }
            if (filters.minYear != null || filters.maxYear != null) {
                val itemYear = yearOf(item) ?: return@filter false
                if (filters.minYear != null && itemYear < filters.minYear) return@filter false
                if (filters.maxYear != null && itemYear > filters.maxYear) return@filter false
            }
            if (wantedGenres.isNotEmpty()) {
                val itemGenres = genresOf(item)
                    .mapNotNull { it.trim().lowercase().takeIf { s -> s.isNotEmpty() } }
                    .toSet()
                if (itemGenres.intersect(wantedGenres).isEmpty()) return@filter false
            }
            if (wantedStatuses.isNotEmpty()) {
                val itemStatus = statusOf(item)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                    ?: return@filter false
                if (itemStatus !in wantedStatuses) return@filter false
            }
            if (needle != null && !titleOf(item).contains(needle, ignoreCase = true)) return@filter false
            if (filters.minRating != null) {
                val itemRating = ratingOf(item) ?: return@filter false
                if (itemRating < filters.minRating) return@filter false
            }
            true
        }
    }

    fun apply(
        items: List<CloudStreamSearchCandidate>,
        filters: CloudStreamSearchFilters,
    ): List<CloudStreamSearchCandidate> = apply(
        items = items,
        filters = filters,
        yearOf = { it.year },
        genresOf = { it.genres },
        typeOf = { it.type },
        statusOf = { it.status },
        ratingOf = { it.rating },
        titleOf = { it.title },
    )

    fun <T> sort(
        items: List<T>,
        mode: CloudStreamSort,
        yearOf: (T) -> Int?,
        ratingOf: (T) -> Float?,
        titleOf: (T) -> String,
    ): List<T> = when (mode) {
        CloudStreamSort.RELEVANCE -> items.toList()
        CloudStreamSort.YEAR_DESC -> items.sortedWith(
            compareBy<T> { yearOf(it) == null }.thenByDescending { yearOf(it) },
        )
        CloudStreamSort.YEAR_ASC -> items.sortedWith(
            compareBy<T> { yearOf(it) == null }.thenBy { yearOf(it) },
        )
        CloudStreamSort.RATING_DESC -> items.sortedWith(
            compareBy<T> { ratingOf(it) == null }.thenByDescending { ratingOf(it) },
        )
        CloudStreamSort.TITLE_ASC -> items.sortedWith(
            compareBy<T> { titleOf(it).lowercase() },
        )
    }

    fun sort(
        items: List<CloudStreamSearchCandidate>,
        mode: CloudStreamSort,
    ): List<CloudStreamSearchCandidate> = sort(
        items = items,
        mode = mode,
        yearOf = { it.year },
        ratingOf = { it.rating },
        titleOf = { it.title },
    )

    /**
     * Drops later items whose `title.lowercase().trim()` + year key was
     * already seen; the first occurrence wins and order is preserved.
     * Items with a null year key on the literal `"null"` year.
     */
    fun <T> dedupeByTitleYear(
        items: List<T>,
        titleOf: (T) -> String,
        yearOf: (T) -> Int?,
    ): List<T> {
        val seen = mutableSetOf<String>()
        return items.filter { item ->
            val key = "${titleOf(item).lowercase().trim()}:${yearOf(item)}"
            seen.add(key)
        }
    }

    fun dedupeByTitleYear(
        items: List<CloudStreamSearchCandidate>,
    ): List<CloudStreamSearchCandidate> = dedupeByTitleYear(
        items = items,
        titleOf = { it.title },
        yearOf = { it.year },
    )

    private fun normalizedStrings(values: Set<String>): Set<String> =
        values.mapNotNull { it.trim().lowercase().takeIf { s -> s.isNotEmpty() } }.toSet()

    private fun normalizeType(raw: String?): String? {
        val cleaned = raw?.trim()?.lowercase()
            ?.replace(" ", "")
            ?.replace("-", "")
            ?.replace("_", "")
            ?.takeIf { it.isNotEmpty() } ?: return null
        return when (cleaned) {
            "tv", "tvseries", "series", "television" -> "tvseries"
            "movie", "film" -> "movie"
            else -> cleaned
        }
    }
}
