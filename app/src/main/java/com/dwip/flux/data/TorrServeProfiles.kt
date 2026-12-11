package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * One named TorrServe server (on-device/local, LAN, or remote/VPS).
 *
 * This generalizes the single `DebridResolver.Config.torrServeUrl` string to a
 * named multi-profile list. URL conventions intentionally match
 * [DebridResolver]: the configured base is trimmed and stripped of trailing
 * slashes (`trim().trimEnd('/')`, DebridResolver.kt:57) before suffixes are
 * appended, the add/probe endpoint is `POST $base/torrents`, and playback uses
 * `$base/stream/video.mkv?link=<magnet>&index=<1-based>&play`.
 *
 * Stored form: [baseUrl] is the normalized base (see
 * [TorrServeProfiles.normalizeBaseUrl]) when a profile is produced by
 * [TorrServeProfiles.create], [TorrServeProfiles.dedupe], or
 * [TorrServeProfiles.deserialize]. A data-class instance built directly with a
 * non-normalized string is still handled correctly because every helper in
 * [TorrServeProfiles] re-normalizes before use.
 */
data class TorrServeProfile(
    val name: String,
    val baseUrl: String,
)

/** Reachability verdict for a single TorrServe health probe. */
enum class TorrServeHealth {
    /** Server answered 2xx. */
    UP,

    /** No HTTP response at all: the probe failed with an exception (e.g. refused/timeout). */
    DOWN,

    /** Server answered a terminal HTTP error (4xx or 5xx). */
    HTTP_ERROR,

    /**
     * No usable verdict: no code and no exception message, or a response code
     * outside the ranges above (1xx informational, 3xx redirect, or other odd
     * codes), which TorrServe probes never legitimately produce.
     */
    UNKNOWN,
}

/**
 * Pure model/logic for TorrServe multi-profile storage, health-probe URL
 * building, response classification, and fastest-server selection.
 *
 * No network or Android APIs here: callers perform the actual probe request
 * (e.g. via the app's Http layer) and feed the code/exception/body into
 * [classifyHealth] / [parseSettingsResponse] / [pickFastest].
 */
object TorrServeProfiles {

    /** POST add endpoint, as used by DebridResolver (`"$base/torrents"`). */
    const val TORRENTS_PATH = "/torrents"

    /** GET settings endpoint: the non-mutating reachability alternative to [TORRENTS_PATH]. */
    const val SETTINGS_PATH = "/settings"

    /**
     * Normalizes a raw TorrServe base URL, or returns null if it is unusable.
     *
     * Rules (simple substring checks only, no Android Uri):
     * - null/blank (after trim) -> null.
     * - Must start with `http://` or `https://`, matched case-insensitively;
     *   a missing scheme (`127.0.0.1:8090`), scheme-relative (`//host`), or
     *   non-http(s) scheme (`ftp://host`) -> null.
     * - Output scheme is lowercased (`HTTP://...` -> `http://...`); everything
     *   after the scheme (host incl. port/userinfo, and any path) is preserved
     *   exactly as given, including host casing (`Example.COM` stays as-is).
     * - Trailing slashes are stripped: `http://h:8090///` -> `http://h:8090`,
     *   `https://h/path///` -> `https://h/path`.
     * - Null when there is no host after the scheme: `http://`, `https://`,
     *   `http:///`, `http://:8090`.
     * - Any internal whitespace -> null (it cannot be probed as-is).
     */
    fun normalizeBaseUrl(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isWhitespace() }) return null

        val lower = trimmed.lowercase()
        val scheme: String
        val schemeLen: Int
        when {
            lower.startsWith("https://") -> {
                scheme = "https"
                schemeLen = 8
            }
            lower.startsWith("http://") -> {
                scheme = "http"
                schemeLen = 7
            }
            else -> return null
        }

        val rest = trimmed.substring(schemeLen)
        if (rest.isEmpty()) return null
        // Host is the segment before the first '/', '?' or '#'; it may carry
        // userinfo and/or a :port suffix — require a name before the port.
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = host.substringAfterLast('@', host)
        val hostname = hostPort.substringBefore(':')
        if (hostname.isEmpty()) return null

        return scheme + "://" + rest.trimEnd('/')
    }

    /**
     * True when [profile] is storable: a non-blank name and a base URL that
     * [normalizeBaseUrl] accepts. A blank name is invalid for list storage
     * (profiles are picked by name in the UI), even if the URL is fine.
     */
    fun isValid(profile: TorrServeProfile): Boolean =
        profile.name.isNotBlank() && normalizeBaseUrl(profile.baseUrl) != null

    /** Alias of [isValid], kept under the `validate` name. */
    fun validate(profile: TorrServeProfile): Boolean = isValid(profile)

    /**
     * Builds a normalized profile, or null when the name is blank or the URL
     * does not normalize. The returned profile's [TorrServeProfile.baseUrl]
     * is the normalized form.
     */
    fun create(name: String, rawBaseUrl: String?): TorrServeProfile? {
        if (name.isBlank()) return null
        val normalized = normalizeBaseUrl(rawBaseUrl) ?: return null
        return TorrServeProfile(name = name, baseUrl = normalized)
    }

    /**
     * URL of the TorrServe add endpoint (`normalized + "/torrents"`), the
     * endpoint DebridResolver POSTs `{action:"add", link, title}` to.
     *
     * Timing/answering on this endpoint doubles as a reachability probe, but
     * note a real POST here mutates server state (adds a torrent) — for a
     * pure, non-mutating reachability check prefer [settingsUrl] +
     * [parseSettingsResponse]. Callers should pass a valid base (see
     * [normalizeBaseUrl]); an invalid input falls back to its trimmed,
     * slash-stripped form so this never crashes or doubles a slash.
     */
    fun addProbeUrl(baseUrl: String): String {
        val normalized = normalizeBaseUrl(baseUrl) ?: baseUrl.trim().trimEnd('/')
        return normalized + TORRENTS_PATH
    }

    /**
     * URL of the TorrServe settings endpoint (`normalized + "/settings"`,
     * [SETTINGS_PATH]) for a GET reachability + shape probe; see
     * [parseSettingsResponse]. Same normalization rules as [addProbeUrl].
     */
    fun settingsUrl(baseUrl: String): String {
        val normalized = normalizeBaseUrl(baseUrl) ?: baseUrl.trim().trimEnd('/')
        return normalized + SETTINGS_PATH
    }

    /**
     * Classifies a probe outcome:
     * - code in 200..299 -> [TorrServeHealth.UP] (DebridResolver treats only
     *   2xx on `POST /torrents` as success, and so does this)
     * - code in 400..499 -> [TorrServeHealth.HTTP_ERROR]
     * - code >= 500 -> [TorrServeHealth.HTTP_ERROR]
     * - null code -> [TorrServeHealth.DOWN] when [exceptionMessage] is
     *   non-blank (the request never got an HTTP response), otherwise
     *   [TorrServeHealth.UNKNOWN]
     *
     * Any other non-null code (1xx, 3xx, <= 0) -> [TorrServeHealth.UNKNOWN].
     * When a code is present the exception message is ignored.
     */
    fun classifyHealth(httpCode: Int?, exceptionMessage: String?): TorrServeHealth = when {
        httpCode != null && httpCode in 200..299 -> TorrServeHealth.UP
        httpCode != null && httpCode in 400..499 -> TorrServeHealth.HTTP_ERROR
        httpCode != null && httpCode >= 500 -> TorrServeHealth.HTTP_ERROR
        httpCode == null && !exceptionMessage.isNullOrBlank() -> TorrServeHealth.DOWN
        else -> TorrServeHealth.UNKNOWN
    }

    /**
     * Shape probe for a `GET /settings` response body: TorrServe returns a
     * JSON object, so true only when [body] parses as a JSON object
     * ([JSONObject]). Arrays, scalars, blank and malformed bodies -> false.
     */
    fun parseSettingsResponse(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        return runCatching { JSONObject(body) }.isSuccess
    }

    /**
     * Picks the fastest reachable profile from `(profile, latencyMs)`
     * candidates: the smallest latency that is non-null and >= 0 wins
     * (0 ms is valid); ties keep the first candidate; null/negative latencies
     * are ignored as unmeasured/failed. Empty or all-unmeasured input -> null.
     */
    fun pickFastest(candidates: List<Pair<TorrServeProfile, Long?>>): TorrServeProfile? {
        var bestProfile: TorrServeProfile? = null
        var bestLatency = Long.MAX_VALUE
        for ((profile, latency) in candidates) {
            if (latency == null || latency < 0) continue
            // Strict '<' keeps the earliest candidate on a tie.
            if (bestProfile == null || latency < bestLatency) {
                bestProfile = profile
                bestLatency = latency
            }
        }
        return bestProfile
    }

    /**
     * Canonicalizes a profile list: each base URL is normalized, invalid
     * entries (blank name or un-normalizable URL, see [isValid]) are dropped,
     * and the result is distinct by normalized base URL with the first
     * occurrence winning (its name and position are kept). Returned profiles
     * carry the normalized base URL. Distinctness is by the normalized string
     * exactly, so host casing differences (`Example.COM` vs `example.com`)
     * are *not* merged — scheme casing differences are, since the scheme is
     * lowercased by [normalizeBaseUrl].
     */
    fun dedupe(profiles: List<TorrServeProfile>): List<TorrServeProfile> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<TorrServeProfile>()
        for (profile in profiles) {
            if (profile.name.isBlank()) continue
            val normalized = normalizeBaseUrl(profile.baseUrl) ?: continue
            if (!seen.add(normalized)) continue
            out += TorrServeProfile(name = profile.name, baseUrl = normalized)
        }
        return out
    }

    /**
     * Serializes [profiles] to a JSON array of `{"name": ..., "url": ...}`
     * objects. The list is first canonicalized with [dedupe], so invalid and
     * duplicate entries are omitted and every stored `url` is normalized.
     */
    fun serialize(profiles: List<TorrServeProfile>): String {
        val arr = JSONArray()
        for (profile in dedupe(profiles)) {
            arr.put(
                JSONObject().apply {
                    put("name", profile.name)
                    put("url", profile.baseUrl)
                }
            )
        }
        return arr.toString()
    }

    /**
     * Tolerant inverse of [serialize]: expects a JSON array of `{"name", "url"}`
     * objects (`"baseUrl"` is also accepted as a fallback key for `url`).
     * Null/blank/malformed input (including a top-level object) -> empty list;
     * non-object rows are skipped, rows with a blank name or an
     * un-normalizable URL are dropped, and the result is [dedupe]d
     * (first occurrence wins, URLs normalized).
     */
    fun deserialize(raw: String?): List<TorrServeProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<TorrServeProfile>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val name = obj.optString("name", "")
            var url = obj.optString("url", "")
            if (url.isBlank()) url = obj.optString("baseUrl", "")
            out += TorrServeProfile(name = name, baseUrl = url)
        }
        return dedupe(out)
    }
}
