package com.dwip.flux.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

// ---------------------------------------------------------------------------
// Tolerant field reads for untrusted addon/server JSON.
//
// org.json's optString() coerces numbers, booleans, objects and arrays to
// strings ("123", "true", "{}", "[]") and renders JSON null as the literal
// "null" on Android, so a sloppy addon could put an object where a title
// belongs and the app happily displayed "{}". These helpers accept only
// real strings (plus numbers where a numeric value is a legitimate variant,
// e.g. ratings/ids), trim them, and map blank / "null"-literal to null.
// ---------------------------------------------------------------------------

data class StremioCatalogRef(
    val type: String,
    val id: String,
    val name: String,
    val supportsSearch: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type)
        put("id", id)
        put("name", name)
        put("supportsSearch", supportsSearch)
    }

    companion object {
        fun fromJson(o: JSONObject): StremioCatalogRef? {
            // Strict strings + trimmed: an object-typed name previously
            // became the literal catalog title "{}", and a JSON-null name
            // became "null" (optString renders null as that text on Android).
            val type = o.optJsonText("type", allowNumber = false) ?: return null
            val id = o.optJsonText("id") ?: return null
            val name = o.optJsonText("name", allowNumber = false) ?: id
            return StremioCatalogRef(type, id, name, o.optJsonBool("supportsSearch", false))
        }
    }
}

data class CatalogExtra(
    val name: String,
    val isRequired: Boolean = false,
    val options: List<String> = emptyList(),
)

data class StremioCatalogInfo(
    val id: String,
    val type: String,
    val name: String?,
    val extra: List<CatalogExtra> = emptyList(),
)

data class MetaLink(
    val name: String?,
    val type: String?,
    val category: String?,
    val url: String?,
    val id: String?,
)

data class StremioAddonConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val description: String = "",
    val logo: String? = null,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
    val supportsMeta: Boolean = true,
    val supportsStreams: Boolean = false,
    val supportsSubtitles: Boolean = false,
    val querySuffix: String? = null,
    val streamTypes: List<String> = emptyList(),
    val streamIdPrefixes: List<String> = emptyList(),
    val catalogs: List<StremioCatalogRef> = emptyList(),
) {
    val manifestUrl: String
        get() = buildEndpointUrl("/manifest.json")

    fun buildEndpointUrl(path: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val suffix = normalizePersistedQuerySuffix(querySuffix).orEmpty()
        return "$cleanBase$cleanPath$suffix"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("baseUrl", baseUrl)
        put("description", description)
        put("logo", logo ?: JSONObject.NULL)
        put("enabled", enabled)
        put("builtIn", builtIn)
        put("supportsMeta", supportsMeta)
        put("supportsStreams", supportsStreams)
        put("supportsSubtitles", supportsSubtitles)
        put("querySuffix", querySuffix ?: JSONObject.NULL)
        put("streamTypes", JSONArray(streamTypes))
        put("streamIdPrefixes", JSONArray(streamIdPrefixes))
        put("catalogs", JSONArray().apply { catalogs.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): StremioAddonConfig? {
            val id = o.optJsonText("id") ?: return null
            val baseRaw = o.optJsonText("baseUrl", allowNumber = false) ?: return null
            // A stored baseUrl may still carry a trailing `/manifest.json`
            // (older builds / hand-edited backups) and/or an embedded
            // `?token` instead of the separate querySuffix field; clean
            // both so endpoint building does not produce
            // `.../manifest.json?token/catalog/...`.
            val baseNoFrag = baseRaw.substringBefore('#')
            val qIdx = baseNoFrag.indexOf('?')
            val embeddedQuery = if (qIdx >= 0) baseNoFrag.substring(qIdx) else null
            var base = canonicalHttpScheme(stripManifestJsonSuffixes(if (qIdx >= 0) baseNoFrag.substring(0, qIdx) else baseNoFrag))
            val sep = base.indexOf("://")
            if (sep < 0) return null
            val scheme = base.substring(0, sep)
            if (scheme != "http" && scheme != "https") return null
            if (hostOfAddonUrl(base) == null) return null
            base = upgradePublicHttpScheme(base)
            val cats = mutableListOf<StremioCatalogRef>()
            val seenCats = mutableSetOf<String>()
            for (entry in o.jsonEntries("catalogs")) {
                val cat = (entry as? JSONObject)?.let(StremioCatalogRef::fromJson) ?: continue
                if (seenCats.add(cat.type.lowercase() + "\n" + cat.id)) cats += cat
            }
            return StremioAddonConfig(
                id = id,
                name = o.optJsonText("name", allowNumber = false) ?: id,
                baseUrl = base,
                description = o.optJsonText("description", allowNumber = false).orEmpty(),
                logo = httpUrlTextOrNull(o.optJsonText("logo", allowNumber = false)),
                enabled = o.optJsonBool("enabled", true),
                builtIn = o.optJsonBool("builtIn", false),
                supportsMeta = o.optJsonBool("supportsMeta", true),
                supportsStreams = o.optJsonBool("supportsStreams", false),
                supportsSubtitles = o.optJsonBool("supportsSubtitles", false),
                querySuffix = normalizePersistedQuerySuffix(o.optJsonText("querySuffix", allowNumber = false))
                    ?: normalizePersistedQuerySuffix(embeddedQuery),
                streamTypes = o.optJsonTextListField("streamTypes"),
                streamIdPrefixes = o.optJsonTextListField("streamIdPrefixes"),
                catalogs = cats,
            )
        }

        fun listFromJson(raw: String?): List<StremioAddonConfig> {
            if (raw.isNullOrBlank() || hasExcessiveJsonDepth(raw)) return emptyList()
            return runCatching {
                val trimmed = raw.trim()
                val entries: List<Any> = when {
                    trimmed.startsWith("[") -> {
                        val arr = JSONArray(trimmed)
                        (0 until minOf(arr.length(), 1_000)).mapNotNull { arr.opt(it) }
                    }
                    trimmed.startsWith("{") -> listOf(JSONObject(trimmed))
                    else -> emptyList()
                }
                val out = mutableListOf<StremioAddonConfig>()
                val seen = mutableSetOf<String>()
                for (entry in entries) {
                    val cfg = (entry as? JSONObject)?.let(::fromJson) ?: continue
                    // Collapse exact re-saves/duplicated backup rows by id+base.
                    if (seen.add(cfg.id + "\n" + cfg.baseUrl.lowercase())) out += cfg
                }
                out
            }.getOrDefault(emptyList())
        }

        fun listToJson(addons: List<StremioAddonConfig>): String {
            val arr = JSONArray()
            addons.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}
