package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * One GitHub release of Flux, reduced to what the in-app updater needs.
 *
 * [apkUrl]/[apkName] are null when the release ships no usable `.apk`
 * asset (see [AppUpdater.parseRelease]); [AppRelease.body] is "" when
 * the release has no notes.
 */
data class AppRelease(
    val tagName: String,
    val versionName: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val publishedAt: String,
    val isPrerelease: Boolean,
    val apkUrl: String?,
    val apkName: String?,
)

/**
 * In-app updater core for GitHub releases of [REPO].
 *
 * All parsers are pure and never throw: malformed input, junk entries and
 * missing fields yield null / an empty list / "" fallbacks instead.
 */
object AppUpdater {
    const val REPO = "dwip-the-dev/Flux"

    private const val API_BASE = "https://api.github.com/repos"

    /**
     * Parses one release object, or null for junk: a draft, or a
     * missing/blank (or bare "v") `tag_name`.
     *
     * Asset selection: among `assets[]` whose name ends in `.apk`
     * (case-insensitive) and that carry a `browser_download_url`, prefer
     * the first name containing "arm64" (case-insensitive), else the
     * first `.apk`. A release without any usable `.apk` still parses,
     * with null [AppRelease.apkUrl]/[AppRelease.apkName];
     * [parseReleasesJson] is the one that drops such entries.
     */
    fun parseRelease(obj: JSONObject): AppRelease? = runCatching {
        if (obj.optBoolean("draft", false)) return@runCatching null

        val tagName = scalarField(obj, "tag_name")?.trim()?.takeIf { it.isNotBlank() }
            ?: return@runCatching null
        val versionName = stripLeadingV(tagName)
        if (versionName.isBlank()) return@runCatching null

        val apk = selectApk(obj.optJSONArray("assets"))

        AppRelease(
            tagName = tagName,
            versionName = versionName,
            name = scalarField(obj, "name")?.trim()?.takeIf { it.isNotBlank() } ?: tagName,
            body = scalarField(obj, "body") ?: "",
            htmlUrl = scalarField(obj, "html_url")?.trim() ?: "",
            publishedAt = scalarField(obj, "published_at")?.trim() ?: "",
            isPrerelease = obj.optBoolean("prerelease", false),
            apkUrl = apk?.first,
            apkName = apk?.second,
        )
    }.getOrNull()

    /** Parses a single-release payload (the `/releases/latest` shape). */
    fun parseLatestJson(json: String): AppRelease? {
        if (json.isBlank()) return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return parseRelease(root)
    }

    /**
     * Parses a release-list payload (the `/releases` shape), keeping the
     * API order (newest first). Junk entries (non-objects, drafts, blank
     * tags) and entries with no usable `.apk` asset are skipped.
     */
    fun parseReleasesJson(json: String): List<AppRelease> {
        if (json.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<AppRelease>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val release = parseRelease(obj) ?: continue
            if (release.apkUrl.isNullOrBlank()) continue
            out += release
        }
        return out
    }

    /**
     * Compares two version strings numerically: a leading "v"/"V" is
     * stripped, the numeric core is split on non-digit separators, and
     * missing trailing components count as 0 (so "1.1" == "1.1.0").
     * A non-numeric suffix ends the core and is ignored together with
     * everything after it, so "1.2-beta1" == "1.2"; "+" build metadata
     * is likewise ignored. Returns a negative/zero/positive value.
     */
    fun compareVersions(a: String, b: String): Int {
        val left = numericCore(a)
        val right = numericCore(b)
        val size = maxOf(left.size, right.size)
        for (i in 0 until size) {
            val diff = (left.getOrElse(i) { 0L }).compareTo(right.getOrElse(i) { 0L })
            if (diff != 0) return diff
        }
        return 0
    }

    /** True when [candidate] is strictly newer than [current]. */
    fun isNewer(current: String, candidate: String): Boolean {
        if (candidate.isBlank()) return false
        return compareVersions(candidate, current) > 0
    }

    /**
     * Fetches the latest usable release for [channel], or null on any
     * network/parse failure (non-2xx, blank/malformed body). Caller
     * cancellation still propagates as [CancellationException].
     *
     * "beta" (any case, trimmed) reads the release list and takes its
     * first entry, prereleases included; anything else uses
     * `/releases/latest`, where GitHub itself excludes prereleases
     * and drafts.
     */
    suspend fun fetchLatest(channel: String): AppRelease? {
        try {
            val page = Http.get(fetchUrl(channel), acceptJson = true)
            if (page.code !in 200..299 || page.body.isBlank()) return null
            return if (channel.trim().equals("beta", ignoreCase = true)) {
                parseReleasesJson(page.body).firstOrNull()
            } else {
                parseLatestJson(page.body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
    }

    /**
     * Downloads [apkUrl] to [target] (parent dirs created), reporting
     * 0..1 progress. Returns true only when the full body (per
     * Content-Length when present) was written; partial files are
     * deleted on failure. Blocking IO — call from Dispatchers.IO.
     * Caller cancellation still propagates as [CancellationException]
     * where the runtime surfaces it.
     */
    fun downloadApk(
        apkUrl: String,
        target: java.io.File,
        onProgress: (Float) -> Unit,
    ): Boolean {
        val request = okhttp3.Request.Builder()
            .url(apkUrl)
            .header("User-Agent", Http.UA)
            .build()
        return try {
            Http.playerClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val body = resp.body ?: return false
                val total = body.contentLength()
                target.parentFile?.mkdirs()
                var downloaded = 0L
                body.byteStream().use { input ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            downloaded += read
                            if (total > 0L) {
                                onProgress(
                                    (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                )
                            }
                        }
                    }
                }
                val ok = total <= 0L || downloaded == total
                if (!ok) target.delete()
                ok
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { target.delete() }
            false
        }
    }

    internal fun fetchUrl(channel: String): String =
        if (channel.trim().equals("beta", ignoreCase = true)) {
            "$API_BASE/$REPO/releases?per_page=10"
        } else {
            "$API_BASE/$REPO/releases/latest"
        }

    // First `.apk` asset preferring an "arm64" name; (url, name) or null.
    private fun selectApk(assets: JSONArray?): Pair<String, String>? {
        if (assets == null) return null
        var firstApk: Pair<String, String>? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = scalarField(asset, "name")?.trim()?.takeIf { it.isNotBlank() }
                ?: continue
            if (!name.lowercase().endsWith(".apk")) continue
            val url = scalarField(asset, "browser_download_url")?.trim()
                ?.takeIf { it.isNotBlank() } ?: continue
            val candidate = url to name
            if (firstApk == null) firstApk = candidate
            if (name.contains("arm64", ignoreCase = true)) return candidate
        }
        return firstApk
    }

    private fun stripLeadingV(tag: String): String {
        val trimmed = tag.trim()
        return if (trimmed.startsWith("v") || trimmed.startsWith("V")) {
            trimmed.substring(1).trim()
        } else {
            trimmed
        }
    }

    // Numeric components of the version core. Scanning stops at the
    // first letter or '+' (a suffix / build metadata); other non-digit
    // characters are separators. Unparseable overflow saturates.
    private fun numericCore(version: String): List<Long> {
        val text = stripLeadingV(version)
        val out = mutableListOf<Long>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c.isDigit() -> {
                    var j = i
                    while (j < text.length && text[j].isDigit()) j++
                    out += text.substring(i, j).toLongOrNull() ?: Long.MAX_VALUE
                    i = j
                }
                c.isLetter() || c == '+' -> break
                else -> i++ // separator: '.', '-', '_', space, ...
            }
        }
        return out
    }

    private fun scalarField(obj: JSONObject, key: String): String? =
        obj.optString(key).takeIf { it.isNotBlank() && it != "null" }
}
