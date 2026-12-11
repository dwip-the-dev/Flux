package com.dwip.flux.data

import com.dwip.flux.FluxApp
import com.lagradost.cloudstream3.ExtractorLink
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.Plugin
import com.lagradost.cloudstream3.PluginManager
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import dalvik.system.DexClassLoader
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * CloudStream 3 repository / plugins.json / .cs3 archive manager and sandboxed DEX executor.
 */
object CloudStreamClient {
    var cacheDir: File? = null
    private val loadedApis = ConcurrentHashMap<String, List<MainAPI>>()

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
        val baseHttp = repoUrl.toHttpUrlOrNull()
        val list = mutableListOf<CloudStreamPluginConfig>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").ifBlank { o.optString("internalName") }.takeIf { it.isNotBlank() } ?: continue
            val rawPluginUrl = o.optString("url").takeIf { it.isNotBlank() } ?: continue
            val pluginUrl = if (rawPluginUrl.startsWith("http", true)) {
                rawPluginUrl
            } else {
                baseHttp?.resolve(rawPluginUrl)?.toString() ?: continue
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
                repoUrl = repoUrl,
                pluginUrl = pluginUrl,
                internalName = o.optString("internalName", name),
                language = o.optString("language", "en"),
                tvTypes = tvTypes,
                iconUrl = o.optString("iconUrl").takeIf { it.startsWith("http") },
                version = o.optInt("version", 1),
                enabled = list.count { it.enabled } < 6,
            )
        }
        return list
    }

    suspend fun installFromUrl(rawUrl: String): Result<Pair<String, List<CloudStreamPluginConfig>>> = runCatching {
        val cleanUrl = rawUrl.trim()
            .removePrefix("cloudstreamrepo://")
            .let { if (it.startsWith("http", true)) it else "https://$it" }

        if (cleanUrl.endsWith(".cs3", true)) {
            val fileName = cleanUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Plugin" }
            val cfg = CloudStreamPluginConfig(
                id = cleanUrl.hashCode().toString(),
                name = fileName.removeSuffix(".cs3"),
                repoName = cleanUrl.toHttpUrlOrNull()?.host ?: "Direct .cs3",
                repoUrl = cleanUrl,
                pluginUrl = cleanUrl,
                internalName = fileName.removeSuffix(".cs3"),
                enabled = true,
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
        for (i in 0 until listsArr.length()) {
            val rawListUrl = listsArr.optString(i).takeIf { it.isNotBlank() } ?: continue
            val listUrl = if (rawListUrl.startsWith("http", true)) rawListUrl else baseHttp?.resolve(rawListUrl)?.toString() ?: continue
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
                val links = withTimeoutOrNull(14_000L) {
                    executePlugin(plugin, item, season, episode)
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
            runCatching {
                val results = api.search(item.title).orEmpty()
                val bestMatch = results.firstOrNull {
                    it.name.equals(item.title, ignoreCase = true)
                } ?: results.firstOrNull() ?: continue

                val loaded = api.load(bestMatch.url) ?: continue
                val dataUrl = when (loaded) {
                    is TvSeriesLoadResponse -> {
                        val matchingEp = loaded.episodes.firstOrNull { ep ->
                            (season == null || ep.season == season) && (episode == null || ep.episode == episode)
                        } ?: loaded.episodes.firstOrNull()
                        matchingEp?.data ?: loaded.dataUrl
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
                        if (s.url.startsWith("http")) {
                            collectedSubs += SubtitleTrack(url = s.url, lang = s.lang, source = plugin.name)
                        }
                    },
                    callback = { link: ExtractorLink ->
                        if (link.url.startsWith("http")) {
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
            }
        }
        return out
    }

    private suspend fun ensureLoadedApis(plugin: CloudStreamPluginConfig): List<MainAPI> {
        loadedApis[plugin.id]?.let { return it }
        return runCatching {
            val root = cacheDir ?: FluxApp.instance.cacheDir
            val csDir = File(root, "cloudstream").apply { mkdirs() }
            val csFile = File(csDir, "${plugin.pluginUrl.hashCode()}.cs3")
            if (!csFile.exists() || csFile.length() < 128L) {
                val req = okhttp3.Request.Builder().url(plugin.pluginUrl).header("User-Agent", Http.UA).build()
                Http.playerClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return emptyList()
                    resp.body?.byteStream()?.use { input ->
                        csFile.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }

            var pluginClassName: String? = null
            val dexOut = File(csDir, "${plugin.pluginUrl.hashCode()}.dex")
            ZipInputStream(csFile.inputStream().buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    when (entry.name) {
                        "manifest.json" -> {
                            val txt = zis.readBytes().toString(Charsets.UTF_8)
                            pluginClassName = JSONObject(txt).optString("pluginClassName").takeIf { it.isNotBlank() }
                        }
                        "classes.dex" -> {
                            dexOut.outputStream().use { out -> zis.copyTo(out) }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            val className = pluginClassName ?: return emptyList()
            if (!dexOut.exists() || dexOut.length() == 0L) return emptyList()

            val optDir = File(csDir, "oat_${plugin.pluginUrl.hashCode()}").apply { mkdirs() }
            val loader = DexClassLoader(dexOut.absolutePath, optDir.absolutePath, null, FluxApp.instance.classLoader)
            val cls = loader.loadClass(className)
            val beforeCount = PluginManager.registeredApis.size
            val inst = cls.getDeclaredConstructor().newInstance()
            when (inst) {
                is Plugin -> inst.load(FluxApp.instance.applicationContext)
                is MainAPI -> PluginManager.registeredApis.add(inst)
            }
            val after = synchronized(PluginManager.registeredApis) {
                PluginManager.registeredApis.drop(beforeCount).toList()
            }
            loadedApis[plugin.id] = after
            after
        }.getOrDefault(emptyList())
    }
}
