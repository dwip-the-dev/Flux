package com.dwip.flux.data

import org.json.JSONObject

/**
 * Pure request builders / response parsers for instant debrid key verification.
 *
 * Each `*Request` returns the URL plus headers to GET with the saved key (Bearer, trimmed),
 * and the matching `parse*` decides from the response body whether the key is valid — so the
 * UI can verify a pasted key immediately instead of saving it blind. No network is performed
 * here; callers run the request with the app's HTTP layer and feed the body to the parser.
 * All parsers are total: null/blank/malformed input yields `false`, never an exception.
 */
object ServiceLogin {

    // -------------------------------------------------------------------------
    // Real-Debrid
    // -------------------------------------------------------------------------

    /** GET request for the current Real-Debrid user. Key goes in the header, never the URL. */
    fun realDebridUserRequest(key: String): Pair<String, Map<String, String>> =
        "https://api.real-debrid.com/rest/1.0/user" to
            mapOf("Authorization" to "Bearer ${key.trim()}")

    /**
     * True only for a user object whose `id` is a positive number (numeric or numeric string).
     * Real-Debrid's `/user` response is the flat user object itself (no wrapper).
     */
    fun parseRealDebridUser(json: String?): Boolean {
        val raw = json?.trim().takeIf { !it.isNullOrEmpty() } ?: return false
        return runCatching { positiveId(JSONObject(raw), "id") }.getOrDefault(false)
    }

    // -------------------------------------------------------------------------
    // TorBox
    // -------------------------------------------------------------------------

    /**
     * GET request for the current TorBox user.
     *
     * Endpoint assumption: `https://api.torbox.app/v1/api/user/me`, under the same
     * `https://api.torbox.app/v1/api/...` base and Bearer auth the app already uses for
     * TorBox calls in DebridResolver. If TorBox moves the current-user endpoint, this
     * single URL is the place to update.
     */
    fun torBoxUserRequest(key: String): Pair<String, Map<String, String>> =
        "https://api.torbox.app/v1/api/user/me" to
            mapOf("Authorization" to "Bearer ${key.trim()}")

    /**
     * True only when `success == true` and `data.id` is present and positive
     * (tolerant of numeric or numeric-string ids). See [positiveId].
     */
    fun parseTorBoxUser(json: String?): Boolean {
        val raw = json?.trim().takeIf { !it.isNullOrEmpty() } ?: return false
        return runCatching {
            val obj = JSONObject(raw)
            val data = obj.optJSONObject("data")
            obj.optBoolean("success", false) && data != null && positiveId(data, "id")
        }.getOrDefault(false)
    }

    // -------------------------------------------------------------------------
    // AllDebrid
    // -------------------------------------------------------------------------

    /**
     * GET ping request. AllDebrid calls in this app carry `?agent=Flux`; the key itself
     * goes in the Bearer header (same as DebridResolver), not in the URL.
     */
    fun allDebridPingRequest(key: String): Pair<String, Map<String, String>> =
        "https://api.alldebrid.com/v4/user/ping?agent=Flux" to
            mapOf("Authorization" to "Bearer ${key.trim()}")

    /**
     * True when `status` is `"success"` (case-insensitive) AND `data.ping` is either
     * absent or `"pong"` (case-insensitive). A present-but-different/blank ping is false.
     * Rationale for tolerating an absent ping: some success envelopes omit it, and the
     * success status already proves the key was accepted.
     */
    fun parseAllDebridPing(json: String?): Boolean {
        val raw = json?.trim().takeIf { !it.isNullOrEmpty() } ?: return false
        return runCatching {
            val obj = JSONObject(raw)
            if (!obj.optString("status", "").trim().equals("success", ignoreCase = true)) {
                false
            } else {
                val data = obj.optJSONObject("data")
                if (data == null || !data.has("ping") || data.isNull("ping")) {
                    true
                } else {
                    data.optString("ping", "").trim().equals("pong", ignoreCase = true)
                }
            }
        }.getOrDefault(false)
    }

    /**
     * Trivial local guard: true when the key is non-blank after trimming.
     *
     * This is NOT a remote validation and does put nothing in any URL — the name is kept
     * for the UI call sites that gate the verify/save buttons on it. Real validation is
     * [allDebridPingRequest] + [parseAllDebridPing]; use this only to enable/disable buttons.
     */
    fun validateAllDebridKeyInUrl(key: String): Boolean = key.trim().isNotBlank()

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /**
     * True when [obj] has a positive numeric `id`. Tolerant per spec: the value is read
     * via `optString(...).trim().toLongOrNull()` first (covers numbers rendered as strings
     * and plain numbers on typical org.json impls), falling back to a [Number] check for
     * values whose string form is not a plain long (e.g. `123.0`).
     */
    private fun positiveId(obj: JSONObject, key: String): Boolean {
        if (!obj.has(key) || obj.isNull(key)) return false
        obj.optString(key, "").trim().toLongOrNull()?.let { return it > 0 }
        val value = obj.opt(key)
        return value is Number && value.toLong() > 0
    }
}
