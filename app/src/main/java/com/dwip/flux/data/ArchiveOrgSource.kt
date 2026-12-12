package com.dwip.flux.data

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Internet Archive (archive.org) — public-domain / CC films and videos via the
 * public advancedsearch + metadata APIs. Files link straight to
 * archive.org/download/{identifier}/{file}, so no resolver is needed.
 */
object ArchiveOrgSource : Source {
    override val id = SourceId.ARCHIVE_ORG

    private const val SEARCH_BASE = "https://archive.org/advancedsearch.php"
    private const val METADATA_BASE = "https://archive.org/metadata"
    private const val DOWNLOAD_BASE = "https://archive.org/download"
    private const val POSTER_BASE = "https://archive.org/services/img"
    private const val HOME_ROWS = 20
    private const val SEARCH_ROWS = 40

    // Bounds against a compromised/proxied endpoint ignoring `rows=` and
    // returning a huge catalog in one (8MB-capped) body: legit responses
    // hold at most 100 rows (see buildSearchUrl) by construction.
    private const val MAX_SEARCH_DOCS = 1000
    private const val MAX_FILES = 1000
    private const val MAX_JOINED_ELEMENTS = 100
    private const val MAX_JOINED_CHARS = 8192

    private val VIDEO_EXTENSIONS = listOf(".mp4", ".mkv", ".webm", ".ogv", ".avi", ".mov", ".mpg", ".m4v")
    private val SEARCH_FIELDS = listOf("identifier", "title", "mediatype", "year", "creator", "description")

    override suspend fun home(): List<MediaItem> = searchItems(homeQuery(), HOME_ROWS)

    override suspend fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        return searchItems(titleSearchQuery(q), SEARCH_ROWS)
    }

    override suspend fun detail(item: MediaItem): MediaDetail {
        if (item.id.isBlank()) return fallbackDetail(item)
        val page = runCatching { Http.get(metadataUrl(item.id), acceptJson = true) }.getOrNull()
            ?: return fallbackDetail(item)
        if (page.code !in 200..299 || page.body.isBlank()) return fallbackDetail(item)
        return parseMetadataJson(page.body, item)
    }

    internal suspend fun searchItems(query: String, rows: Int): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        val page = runCatching { Http.get(buildSearchUrl(query, rows), acceptJson = true) }.getOrNull()
            ?: return emptyList()
        if (page.code !in 200..299 || page.body.isBlank()) return emptyList()
        return parseSearchJson(page.body)
    }

    internal fun homeQuery(): String = "mediatype:(movies)"

    // Lucene characters with structural meaning in this query shape:
    // `\` escapes, `:` starts a field clause, `()` groups, `"` starts a
    // phrase, `[]`/`{}` are ranges, `^` boosts, `~` fuzzifies and `*?`
    // are wildcards. Ordinary title punctuation (hyphen, apostrophe, `&`)
    // is left alone, so plain titles produce byte-identical queries.
    private val LUCENE_SPECIALS = setOf('\\', ':', '(', ')', '"', '[', ']', '{', '}', '^', '~', '*', '?', '!')

    internal fun escapeLucene(value: String): String = buildString {
        for (c in value) {
            if (c in LUCENE_SPECIALS) append('\\')
            append(c)
        }
    }

    internal fun titleSearchQuery(query: String): String =
        "title:(${escapeLucene(query.trim())}) AND mediatype:(movies OR shorts OR television)"

    internal fun buildSearchUrl(query: String, rows: Int): String {
        val q = encode(query.trim())
        val fields = SEARCH_FIELDS.joinToString("&") { "fl[]=$it" }
        val safeRows = rows.coerceIn(1, 100)
        return "$SEARCH_BASE?q=$q&$fields&rows=$safeRows&output=json"
    }

    internal fun metadataUrl(identifier: String): String =
        "$METADATA_BASE/${encode(identifier.trim())}"

    internal fun posterUrl(identifier: String): String =
        "$POSTER_BASE/${encode(identifier.trim())}"

    internal fun downloadUrl(identifier: String, fileName: String): String =
        "$DOWNLOAD_BASE/${encode(identifier.trim())}/${encode(fileName.trim())}"

    internal fun parseSearchJson(json: String): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        runCatching {
            val docs = JSONObject(json).optJSONObject("response")?.optJSONArray("docs")
                ?: return@runCatching
            for (i in 0 until minOf(docs.length(), MAX_SEARCH_DOCS)) {
                val doc = docs.optJSONObject(i) ?: continue
                val identifier = scalarField(doc, "identifier") ?: continue
                val mediatype = scalarField(doc, "mediatype")
                val rawYear = scalarField(doc, "year")
                out += MediaItem(
                    id = identifier,
                    title = scalarField(doc, "title") ?: identifier,
                    poster = posterUrl(identifier),
                    source = SourceId.ARCHIVE_ORG,
                    year = rawYear?.let { Util.yearOf(it) ?: it },
                    kind = kindOf(mediatype),
                    overview = joinedField(doc, "description"),
                    rawType = mediatype,
                )
            }
        }
        return out
    }

    internal fun parseMetadataJson(json: String, fallback: MediaItem): MediaDetail {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return fallbackDetail(fallback)
        val metadata = root.optJSONObject("metadata") ?: return fallbackDetail(fallback)

        val identifier = fallback.id.trim()
        val description = joinedField(metadata, "description")
        val creator = joinedField(metadata, "creator")
        val synopsis = buildList {
            description?.let { add(it) }
            creator?.let { add("Creator: $it") }
        }.joinToString("\n\n").takeIf { it.isNotBlank() } ?: fallback.overview

        val rawDate = scalarField(metadata, "date") ?: scalarField(metadata, "year")
        val year = rawDate?.let { Util.yearOf(it) ?: it } ?: fallback.year
        val mediatype = scalarField(metadata, "mediatype")
        val poster = identifier.takeIf { it.isNotBlank() }?.let { posterUrl(it) } ?: fallback.poster

        val enriched = fallback.copy(
            title = scalarField(metadata, "title") ?: fallback.title,
            poster = poster,
            source = SourceId.ARCHIVE_ORG,
            year = year,
            kind = mediatype?.let { kindOf(it) } ?: fallback.kind,
            overview = synopsis,
            rawType = mediatype ?: fallback.rawType,
        )

        return MediaDetail(
            item = enriched,
            synopsis = synopsis,
            backdrop = poster ?: fallback.backdrop,
            files = parseFiles(root, identifier),
        )
    }

    private fun parseFiles(root: JSONObject, identifier: String): List<FileLink> {
        if (identifier.isBlank()) return emptyList()
        val files = root.optJSONArray("files") ?: return emptyList()
        return buildList {
            for (i in 0 until minOf(files.length(), MAX_FILES)) {
                val file = files.optJSONObject(i) ?: continue
                val name = scalarField(file, "name") ?: continue
                val lower = name.lowercase()
                if (lower.contains("__thumb")) continue
                if (VIDEO_EXTENSIONS.none { lower.endsWith(it) }) continue
                // Tolerate comma/underscore separators, but never hand an
                // unbounded digit run to parseDouble (a megabyte of digits
                // makes it crawl long after toLongOrNull has overflowed).
                val sizeText = scalarField(file, "size")
                    ?.replace(",", "")?.replace("_", "")?.trim()
                val sizeLong = if (sizeText.isNullOrEmpty() || sizeText.length > 19) {
                    0L
                } else {
                    sizeText.toLongOrNull()
                        ?: sizeText.toDoubleOrNull()?.toLong()
                        ?: 0L
                }
                val url = downloadUrl(identifier, name)
                add(
                    FileLink(
                        label = name,
                        url = url,
                        size = Util.formatBytes(sizeLong),
                        quality = Util.qualityOf(name),
                        host = "archive.org",
                        sourceLabel = "Internet Archive",
                        directUrl = url,
                    )
                )
            }
        }
    }

    private fun fallbackDetail(item: MediaItem): MediaDetail = MediaDetail(
        item = item,
        synopsis = item.overview,
        backdrop = item.backdrop ?: item.poster,
        files = emptyList(),
    )

    private fun kindOf(mediatype: String?): MediaKind = when (mediatype?.trim()?.lowercase()) {
        "movies", "shorts" -> MediaKind.MOVIE
        "television", "episodes" -> MediaKind.SERIES
        else -> MediaKind.UNKNOWN
    }

    // URLEncoder is form-encoding (space='+'); URLs here need %20. It also
    // encodes '/', so a value can never smuggle extra path segments.
    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun scalarField(obj: JSONObject, key: String): String? {
        val arr = obj.optJSONArray(key)
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i).takeIf { it.isNotBlank() && it != "null" }
                if (v != null) return v
            }
            return null
        }
        return obj.optString(key).takeIf { it.isNotBlank() && it != "null" }
    }

    private fun joinedField(obj: JSONObject, key: String): String? {
        val arr = obj.optJSONArray(key)
        if (arr != null) {
            // Cap elements and total chars: joining an unbounded array
            // materializes one huge overview string per item.
            val out = StringBuilder()
            for (i in 0 until minOf(arr.length(), MAX_JOINED_ELEMENTS)) {
                if (out.length >= MAX_JOINED_CHARS) break
                val v = arr.optString(i)
                    .takeIf { s -> s.isNotBlank() && s != "null" } ?: continue
                if (out.isNotEmpty()) out.append(' ')
                val remaining = MAX_JOINED_CHARS - out.length
                out.append(if (v.length <= remaining) v else v.take(remaining))
            }
            return out.toString().trim().takeIf { it.isNotBlank() }
        }
        return scalarField(obj, key)
    }
}
