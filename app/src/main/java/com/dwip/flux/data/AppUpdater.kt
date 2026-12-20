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
    /** Lower-case hex SHA-256 of the APK asset when the API provides one, else null. */
    val apkSha256: String? = null,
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
            // The release page is opened as an ACTION_VIEW intent by callers:
            // keep only https URLs so a spoofed API payload can never hand it a
            // javascript:/intent:/cleartext target.
            htmlUrl = scalarField(obj, "html_url")?.trim()
                ?.takeIf { it.startsWith("https://", ignoreCase = true) } ?: "",
            publishedAt = scalarField(obj, "published_at")?.trim() ?: "",
            isPrerelease = obj.optBoolean("prerelease", false),
            apkUrl = apk?.first,
            apkName = apk?.second,
            apkSha256 = apk?.third,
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
     * Compares two version strings: numeric cores compared component-wise
     * (missing trailing components count as 0, so "1.1" == "1.1.0"), then
     * prerelease suffixes compared semver-style. The prerelease part starts
     * at the first letter (after an optional '-' separator) and "+" build
     * metadata is ignored. A release outranks any prerelease of the same
     * core ("1.2" > "1.2-beta1"), and prerelease tokens compare numerically
     * where numeric ("0.1.0-beta.10" > "0.1.0-beta.2" > "0.1.0-beta.1") —
     * ignoring the suffix entirely (the old behavior) made every
     * "x.y.z-beta.N" of the same core compare equal, so beta updates were
     * never offered.
     */
    fun compareVersions(a: String, b: String): Int {
        val (coreA, preA) = splitVersion(a)
        val (coreB, preB) = splitVersion(b)
        val left = numericCore(coreA)
        val right = numericCore(coreB)
        val size = maxOf(left.size, right.size)
        for (i in 0 until size) {
            val diff = (left.getOrElse(i) { 0L }).compareTo(right.getOrElse(i) { 0L })
            if (diff != 0) return diff
        }
        if (preA == null && preB == null) return 0
        if (preA == null) return 1
        if (preB == null) return -1
        val tokensA = prereleaseTokens(preA)
        val tokensB = prereleaseTokens(preB)
        val tokenCount = maxOf(tokensA.size, tokensB.size)
        for (i in 0 until tokenCount) {
            val x = tokensA.getOrNull(i) ?: return -1
            val y = tokensB.getOrNull(i) ?: return 1
            if (x == y) continue
            val xNum = x.toLongOrNull()
            val yNum = y.toLongOrNull()
            val diff = when {
                xNum != null && yNum != null -> xNum.compareTo(yNum)
                xNum != null -> -1 // numeric identifiers rank below alphanumeric
                yNum != null -> 1
                else -> x.compareTo(y)
            }
            if (diff != 0) return diff
        }
        return 0
    }

    // Splits a prerelease into comparable tokens, breaking each dotted
    // segment into alternating letter/digit runs: "beta.10" and "beta10"
    // both become ["beta", "10"], so undotted numeric suffixes still
    // compare numerically (beta2 < beta10) instead of lexically.
    private fun prereleaseTokens(prerelease: String): List<String> {
        val out = mutableListOf<String>()
        for (token in prerelease.split('.', '-', '_')) {
            if (token.isEmpty()) continue
            var i = 0
            while (i < token.length) {
                var j = i + 1
                while (j < token.length && token[j].isDigit() == token[i].isDigit()) j++
                out += token.substring(i, j)
                i = j
            }
        }
        return out
    }

    // Splits "0.1.0-beta.5" into ("0.1.0-", "beta.5"); the core keeps its
    // trailing separator, which numericCore skips. No letter => no prerelease,
    // so dash-as-separator cores like "1-2" still parse as [1, 2].
    private fun splitVersion(version: String): Pair<String, String?> {
        val text = stripLeadingV(version).substringBefore('+').trim()
        val letterIdx = text.indexOfFirst { it.isLetter() }
        return if (letterIdx < 0) {
            text to null
        } else {
            text.substring(0, letterIdx) to text.substring(letterIdx)
        }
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
            val isBeta = channel.trim().equals("beta", ignoreCase = true)
            val page = Http.get(fetchUrl(channel), acceptJson = true)
            if (isBeta) {
                if (page.code !in 200..299 || page.body.isBlank()) return null
                // GitHub orders by publish date, not version: a later-published
                // maintenance hotfix on an older line must not shadow a higher
                // beta. Take the maximum by version comparison instead.
                return parseReleasesJson(page.body)
                    .maxWithOrNull { a, b -> compareVersions(a.versionName, b.versionName) }
            }
            val latest = if (page.code in 200..299 && page.body.isNotBlank()) {
                parseLatestJson(page.body)
            } else {
                null
            }
            if (latest != null) return latest
            // No stable release exists (GitHub's /releases/latest 404s when a
            // repo ships prereleases only — Flux's case): fall back to the
            // newest overall so default-channel users still get prompts.
            // Once a real stable ships, /latest above wins again.
            val listPage = Http.get(fetchUrl("beta"), acceptJson = true)
            if (listPage.code !in 200..299 || listPage.body.isBlank()) return null
            return pickStableCandidate(null, parseReleasesJson(listPage.body))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
    }

    /** Stable-channel pick: the `/latest` entry when present, else the version-maximum of [listed]. */
    internal fun pickStableCandidate(latest: AppRelease?, listed: List<AppRelease>): AppRelease? =
        latest ?: listed.maxWithOrNull { a, b -> compareVersions(a.versionName, b.versionName) }

    /**
     * 24h check throttle decision: throttled only for non-force, non-bypass,
     * same-version checks with a plausible recent last-check. Startup checks
     * pass [bypassThrottle] so every app open re-checks (dismissal of a
     * specific version is still honored by the caller).
     */
    internal fun shouldThrottle(
        force: Boolean,
        bypassThrottle: Boolean,
        versionChanged: Boolean,
        lastCheckMs: Long,
        nowMs: Long,
    ): Boolean =
        !force && !bypassThrottle && !versionChanged &&
            lastCheckMs in 1L..nowMs && nowMs - lastCheckMs < 24L * 60L * 60L * 1000L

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
        shouldAbort: () -> Boolean = { false },
        expectedSha256: String? = null,
    ): Boolean {
        // Defense in depth on top of parse-time gating: never fetch an APK
        // over cleartext (or a non-http(s) scheme OkHttp would reject anyway).
        if (!apkUrl.trim().startsWith("https://", ignoreCase = true)) return false
        val request = okhttp3.Request.Builder()
            .url(apkUrl)
            .header("User-Agent", Http.UA)
            .header("Accept-Encoding", "identity")
            .build()
        return try {
            Http.playerClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val body = resp.body ?: return false
                val total = body.contentLength()
                if (total > MAX_APK_DOWNLOAD_BYTES) return false
                target.parentFile?.mkdirs()
                var downloaded = 0L
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                body.byteStream().use { input ->
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            // Blocking IO is not interrupted by coroutine
                            // cancellation; poll the caller between chunks so
                            // a dismissed download stops instead of running
                            // to completion in the background.
                            if (shouldAbort() || downloaded + read > MAX_APK_DOWNLOAD_BYTES) {
                                runCatching { target.delete() }
                                return false
                            }
                            out.write(buf, 0, read)
                            digest.update(buf, 0, read)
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
                if (!ok) return false
                // When the release API pinned a digest, a mismatch means the
                // bytes that arrived are not the bytes that were released
                // (CDN/MITM swap): delete and report failure instead of
                // handing them to the installer.
                val expected = expectedSha256?.trim()?.lowercase()
                if (!expected.isNullOrEmpty() && !sha256HexMatches(digest.digest(), expected)) {
                    target.delete()
                    return false
                }
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { target.delete() }
            false
        }
    }

    internal fun sha256HexMatches(digestBytes: ByteArray, expectedHex: String): Boolean {
        val hex = StringBuilder(digestBytes.size * 2)
        for (b in digestBytes) {
            val v = b.toInt() and 0xFF
            hex.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
        }
        return hex.toString().equals(expectedHex.trim().lowercase(), ignoreCase = true)
    }

    internal fun fileMatchesSha256(file: java.io.File, expectedSha256: String?): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        val expected = expectedSha256?.trim()?.lowercase()
        if (expected.isNullOrEmpty()) return false
        return runCatching {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            sha256HexMatches(digest.digest(), expected)
        }.getOrDefault(false)
    }

    internal fun fetchUrl(channel: String): String =
        if (channel.trim().equals("beta", ignoreCase = true)) {
            "$API_BASE/$REPO/releases?per_page=10"
        } else {
            "$API_BASE/$REPO/releases/latest"
        }

    // First `.apk` asset preferring an "arm64" name; (url, name, sha256) or
    // null. Only https download URLs are usable: an APK fetched over cleartext
    // is one network attacker away from being swapped (the platform installer
    // still requires our signing key, but there is no reason to accept the
    // downgrade — GitHub asset URLs are always https).
    private fun selectApk(assets: JSONArray?): Triple<String, String, String?>? {
        if (assets == null) return null
        var firstApk: Triple<String, String, String?>? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = scalarField(asset, "name")?.trim()?.takeIf { it.isNotBlank() }
                ?: continue
            if (!name.lowercase().endsWith(".apk")) continue
            val url = scalarField(asset, "browser_download_url")?.trim()
                ?.takeIf { it.isNotBlank() } ?: continue
            if (!url.startsWith("https://", ignoreCase = true)) continue
            val candidate = Triple(url, name, parseAssetDigest(asset))
            if (firstApk == null) firstApk = candidate
            if (name.contains("arm64", ignoreCase = true)) return candidate
        }
        return firstApk
    }

    // GitHub reports asset digests as "sha256:<hex>"; accept a bare 64-hex
    // value too. Anything else yields null (no pin) rather than a pin that
    // can never match.
    private fun parseAssetDigest(asset: JSONObject): String? {
        val raw = scalarField(asset, "digest")?.trim()?.removePrefix("sha256:")
            ?.lowercase() ?: return null
        return raw.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /** Upper bound on an updater download; a real Flux APK is far below this. */
    const val MAX_APK_DOWNLOAD_BYTES = 512L * 1024L * 1024L

    /**
     * Canonical on-disk name for a downloaded update APK. [versionName] comes
     * from the release `tag_name`, i.e. data a (compromised or spoofed)
     * release payload controls: every character outside [A-Za-z0-9._-] is
     * replaced (so no '/' or '\\' separator can survive), runs of dots are
     * collapsed (so ".." never appears), and the result is length-capped.
     * Pure and total: blank/hostile input still yields a safe name.
     */
    fun updateApkFileName(versionName: String): String {
        var clean = versionName.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
        while (".." in clean) clean = clean.replace("..", "_")
        clean = clean.trim('.', '-', '_').take(100).trim('.', '-', '_')
        return if (clean.isBlank()) "flux-update.apk" else "flux-$clean.apk"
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
