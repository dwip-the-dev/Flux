package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * A watch-party room as reported by the session server: who is hosting,
 * what they are watching, and who has joined so far.
 */
data class PartyRoom(
    val code: String,
    val hostName: String,
    val mediaKey: String,
    val guests: List<String> = emptyList(),
    val createdAtMs: Long = 0,
)

/**
 * Pure REST builders/parsers for watch-party room sessions, on top of
 * the [WatchPartySync] payload format. Nothing here performs network
 * I/O: builders return a URL (plus a JSON body string where the call
 * needs one) and [headers], and parsers turn response JSON into values.
 * A caller owns the actual HTTP transport and per-request headers.
 *
 * Endpoint assumptions (the server is hypothetical/configurable, so
 * these follow plain REST conventions rather than a verified API):
 *
 *  - `POST   {base}/rooms`                     create a room
 *  - `POST   {base}/rooms/{code}/join`         join as a guest
 *  - `POST   {base}/rooms/{code}/heartbeat`    host/guest sync heartbeat
 *  - `GET    {base}/rooms/{code}`              poll room state
 *  - `POST   {base}/rooms/{code}/leave`        leave a room
 *
 * [baseUrl] is configurable per call (see [DEFAULT_BASE_URL]); a
 * trailing slash on it is normalised away. Room codes are inserted
 * as a single percent-encoded path segment (see `encodedCode`):
 * generated codes (digits/letters, e.g. from
 * [WatchPartySync.generatePartyCode]) pass through unchanged, while a
 * code containing `/`, `?`, whitespace, or a bare `.`/`..` cannot
 * reshape the request path.
 */
object WatchPartySession {

    /**
     * Default session-server base URL. Configurable: every builder
     * takes a `baseUrl` parameter defaulting to this value, so a
     * self-hosted or staging server can be substituted per call.
     */
    const val DEFAULT_BASE_URL = "https://party.nuvio.tv"

    /** Normalises a base URL by trimming whitespace and trailing slashes. */
    private fun normalizedBase(baseUrl: String): String = baseUrl.trim().trimEnd('/')

    /**
     * Percent-encodes [code] for use as one path segment. Unreserved
     * characters (A-Z a-z 0-9 `-` `.` `_` `~`) pass through, except that a
     * bare `.`/`..` segment is fully encoded so it cannot act as a
     * dot-segment; every other UTF-8 byte becomes `%XX`.
     */
    private fun encodedCode(code: String): String {
        val segment = code.trim()
        val encodeDots = segment == "." || segment == ".."
        val hex = "0123456789ABCDEF"
        val out = StringBuilder(segment.length)
        for (byte in segment.toByteArray(Charsets.UTF_8)) {
            val value = byte.toInt() and 0xFF
            val ch = value.toChar()
            val unreserved = ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ||
                ch == '-' || ch == '_' || ch == '~' || (ch == '.' && !encodeDots)
            if (unreserved) {
                out.append(ch)
            } else {
                out.append('%')
                out.append(hex[value ushr 4])
                out.append(hex[value and 0x0F])
            }
        }
        return out.toString()
    }

    /** URL for creating a room (`POST`). */
    fun createRoomUrl(baseUrl: String = DEFAULT_BASE_URL): String =
        "${normalizedBase(baseUrl)}/rooms"

    /**
     * Body for creating a room (`POST` to [createRoomUrl]):
     * `{"code":…,"hostName":…,"mediaKey":…,"sync":{…}}` where the nested
     * `sync` object carries only the playback state — `positionMs`,
     * `playing`, `rate`, `hostEpochMs` — with no `partyCode` duplicate
     * (the room [code] already identifies the party).
     */
    fun createRoomBody(
        code: String,
        hostName: String,
        mediaKey: String,
        sync: PartySyncPayload,
    ): String = JSONObject().apply {
        put("code", code)
        put("hostName", hostName)
        put("mediaKey", mediaKey)
        put("sync", JSONObject().apply {
            put("positionMs", sync.positionMs)
            put("playing", sync.playing)
            put("rate", sync.rate.toDouble())
            put("hostEpochMs", sync.hostEpochMs)
        })
    }.toString()

    /** URL for joining a room as a guest (`POST`). */
    fun joinRoomUrl(baseUrl: String = DEFAULT_BASE_URL, code: String): String =
        "${normalizedBase(baseUrl)}/rooms/${encodedCode(code)}/join"

    /** Body for joining a room: `{"name": <trimmed guest name>}`. */
    fun joinRoomBody(guestName: String): String = JSONObject().apply {
        put("name", guestName.trim())
    }.toString()

    /** URL for a sync heartbeat (`POST`). */
    fun heartbeatUrl(baseUrl: String = DEFAULT_BASE_URL, code: String): String =
        "${normalizedBase(baseUrl)}/rooms/${encodedCode(code)}/heartbeat"

    /**
     * Body for a heartbeat: the [PartySyncPayload] serialised with
     * [WatchPartySync.encode], so a server (or peer) can read it back
     * with [WatchPartySync.decode].
     */
    fun heartbeatBody(sync: PartySyncPayload): String = WatchPartySync.encode(sync)

    /** URL for polling room state (`GET`). */
    fun roomPollUrl(baseUrl: String = DEFAULT_BASE_URL, code: String): String =
        "${normalizedBase(baseUrl)}/rooms/${encodedCode(code)}"

    /** URL for leaving a room (`POST`). */
    fun leaveRoomUrl(baseUrl: String = DEFAULT_BASE_URL, code: String): String =
        "${normalizedBase(baseUrl)}/rooms/${encodedCode(code)}/leave"

    /**
     * JSON headers to send per request with the bodies above. Returns a
     * fresh map each call; callers apply it to each individual request
     * (and may add their own entries on top).
     */
    fun headers(): Map<String, String> = mapOf(
        "Accept" to "application/json",
        "Content-Type" to "application/json",
    )

    /**
     * Parses a room object:
     * `{"code":…,"hostName":…,"mediaKey":…,"guests":[…],"createdAtMs":…}`.
     * `createdAtMs` may be a JSON number or a numeric string. Missing
     * `guests`/`createdAtMs`/`hostName` default to empty/0/""; a
     * non-array `guests` yields an empty list. Returns null (never
     * throws) for null/blank/malformed input or a blank `code` /
     * `mediaKey`.
     */
    fun parseRoom(json: String?): PartyRoom? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            val code = tolerantString(obj, "code").trim()
            val mediaKey = tolerantString(obj, "mediaKey").trim()
            if (code.isEmpty() || mediaKey.isEmpty()) {
                null
            } else {
                PartyRoom(
                    code = code,
                    hostName = tolerantString(obj, "hostName").trim(),
                    mediaKey = mediaKey,
                    guests = parseGuestsArray(obj.opt("guests")),
                    createdAtMs = tolerantLong(obj, "createdAtMs"),
                )
            }
        }.getOrNull()
    }

    /**
     * Parses a heartbeat response carrying the host's sync state.
     * Two shapes are accepted:
     *
     *  1. Direct: a [WatchPartySync.encode] payload, delegated straight
     *     to [WatchPartySync.decode].
     *  2. Wrapped: `{"sync":{…},"serverTimeMs":…}`, where `sync` holds
     *     the playback state. The `sync` object is extracted and
     *     rebuilt into encode format (`partyCode`, `mediaKey`,
     *     `positionMs`, `playing`, `rate`, `hostEpochMs`) before
     *     decoding. `partyCode`/`mediaKey` are taken from inside
     *     `sync` (`partyCode` or `code`) when present, else from the
     *     outer object (`partyCode`/`code` and `mediaKey`); if neither
     *     level supplies them, decoding yields null as usual.
     *
     * A `sync` value given as a JSON string is also delegated to
     * [WatchPartySync.decode]. Returns null (never throws) for
     * null/blank/malformed input.
     */
    fun parseHeartbeatResponse(json: String?): PartySyncPayload? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            when (val syncValue = obj.opt("sync")) {
                is JSONObject -> {
                    val partyCode = firstNonBlank(
                        tolerantString(syncValue, "partyCode"),
                        tolerantString(syncValue, "code"),
                        tolerantString(obj, "partyCode"),
                        tolerantString(obj, "code"),
                    )
                    val mediaKey = firstNonBlank(
                        tolerantString(syncValue, "mediaKey"),
                        tolerantString(obj, "mediaKey"),
                    )
                    val rebuilt = JSONObject().apply {
                        put("partyCode", partyCode)
                        put("mediaKey", mediaKey)
                        put("positionMs", tolerantLong(syncValue, "positionMs"))
                        put("playing", tolerantBoolean(syncValue, "playing"))
                        put("rate", tolerantDouble(syncValue, "rate", 1.0))
                        put("hostEpochMs", tolerantLong(syncValue, "hostEpochMs"))
                    }
                    WatchPartySync.decode(rebuilt.toString())
                }
                is String -> WatchPartySync.decode(syncValue)
                else -> WatchPartySync.decode(json)
            }
        }.getOrNull()
    }

    /**
     * Parses a guest list from `{"guests":[…]}`. A bare JSON array of
     * names is also tolerated. Never throws: null/blank/malformed input,
     * a missing or non-array `guests`, and non-string entries (blank
     * strings included) all yield an empty/filtered list. Object
     * entries with a `name` field contribute that name.
     */
    fun parseGuestList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val trimmed = json.trim()
            if (trimmed.startsWith("[")) {
                parseGuestsArray(JSONArray(trimmed))
            } else {
                parseGuestsArray(JSONObject(trimmed).opt("guests"))
            }
        }.getOrDefault(emptyList())
    }

    /** String field [key] of [obj], or "" when missing or not a string. */
    private fun tolerantString(obj: JSONObject, key: String): String =
        (obj.opt(key) as? String) ?: ""

    /** First non-blank (trimmed) value, or "" when all are blank. */
    private fun firstNonBlank(vararg values: String): String =
        values.firstOrNull { it.isNotBlank() }?.trim() ?: ""

    /**
     * Long field [key] tolerating JSON numbers and numeric strings
     * (`"123"` and `"123.0"`); anything else defaults to 0.
     */
    private fun tolerantLong(obj: JSONObject, key: String): Long = when (val value = obj.opt(key)) {
        is Number -> value.toLong()
        is String -> value.trim().toLongOrNull()
            ?: value.trim().toDoubleOrNull()?.toLong()
            ?: 0L
        else -> 0L
    }

    /** Double field [key] tolerating numbers and numeric strings; non-finite/missing defaults to [default]. */
    private fun tolerantDouble(obj: JSONObject, key: String, default: Double): Double {
        val parsed = when (val value = obj.opt(key)) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull() ?: default
            else -> default
        }
        return if (parsed.isFinite()) parsed else default
    }

    /** Boolean field [key] tolerating booleans and `"true"`/`"false"`/`"1"`/`"0"` strings; anything else is false. */
    private fun tolerantBoolean(obj: JSONObject, key: String): Boolean = when (val value = obj.opt(key)) {
        is Boolean -> value
        is String -> value.trim().equals("true", ignoreCase = true) || value.trim() == "1"
        else -> false
    }

    /** Guest names from a JSON array value; non-array input yields an empty list. */
    private fun parseGuestsArray(value: Any?): List<String> {
        val array = value as? JSONArray ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            when (val entry = array.opt(index)) {
                is String -> entry.trim().takeIf { it.isNotEmpty() }
                is JSONObject -> tolerantString(entry, "name").trim().takeIf { it.isNotEmpty() }
                else -> null
            }
        }
    }
}
