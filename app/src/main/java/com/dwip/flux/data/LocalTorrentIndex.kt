package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

/**
 * Parsed magnet link. [infoHash] is always lowercase 40-char hex (a 32-char
 * base32 btih in the source URI is converted to hex).
 */
data class MagnetInfo(
    val infoHash: String,
    val displayName: String?,
    val trackers: List<String>,
    val raw: String,
)

object MagnetParser {

    private const val MAX_TRACKERS = 50
    private const val MAX_MAGNET_CHARS = 8192

    /**
     * Parses `magnet:?xt=urn:btih:<hash>&dn=...&tr=...` URIs manually
     * (magnet URIs are not http URLs). Returns null when the scheme is not
     * `magnet:?` (case-insensitive) or when no valid btih hash is present.
     * Values are URL-decoded per value; a value that fails to decode is kept raw.
     */
    private val TRACKER_SCHEME = Regex("^(udp|https?|wss)://\\S+$", RegexOption.IGNORE_CASE)

    fun parseMagnet(uri: String?): MagnetInfo? {
        if (uri.isNullOrBlank()) return null
        val trimmed = uri.trim()
        // "magnet:?" is 8 chars; anything else (incl. "magnet:xt=...") is rejected.
        if (trimmed.length <= 8 || trimmed.length > MAX_MAGNET_CHARS) return null
        if (!trimmed.startsWith("magnet:?", ignoreCase = true)) return null
        val query = trimmed.substring(8)
        if (query.isBlank()) return null

        var infoHash: String? = null
        var displayName: String? = null
        val trackers = LinkedHashSet<String>()

        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val rawKey = if (eq >= 0) part.substring(0, eq) else part
            val rawValue = if (eq >= 0) part.substring(eq + 1) else ""
            val key = decodeOrRaw(rawKey).trim().lowercase(Locale.ROOT)
            val value = decodeOrRaw(rawValue).trim()
            when (key) {
                "xt" -> {
                    if (infoHash == null) {
                        val prefix = "urn:btih:"
                        if (value.startsWith(prefix, ignoreCase = true)) {
                            infoHash = hashCandidateToHex(value.substring(prefix.length).trim())
                        }
                    }
                }
                "dn" -> {
                    if (displayName == null && value.isNotBlank()) displayName = value
                }
                "tr" -> {
                    if (value.isNotBlank() && trackers.size < MAX_TRACKERS &&
                        TRACKER_SCHEME.matches(value)
                    ) {
                        trackers.add(value)
                    }
                }
            }
        }
        val hash = infoHash ?: return null
        return MagnetInfo(infoHash = hash, displayName = displayName, trackers = trackers.toList(), raw = trimmed)
    }

    /**
     * Builds a magnet URI via [Util.buildMagnetUri] after validating and
     * normalizing the hash (40-hex kept lowercase, 32-char base32 converted
     * to hex). Returns "" when [infoHash] carries no valid btih hash.
     */
    fun buildMagnet(infoHash: String, name: String?, trackers: List<String>): String {
        val normalized = normalizeInfoHash(infoHash) ?: return ""
        return Util.buildMagnetUri(normalized, name, trackers)
    }

    /** Normalizes a bare hash or magnet-ish string to lowercase hex40, or null if invalid. */
    internal fun normalizeInfoHash(raw: String?): String? {
        val extracted = Util.extractInfoHash(raw) ?: return null
        return hashCandidateToHex(extracted)
    }

    private fun decodeOrRaw(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun hashCandidateToHex(candidate: String): String? {
        val c = candidate.trim()
        if (c.length == 40 && c.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return c.lowercase(Locale.ROOT)
        }
        if (c.length == 32) return base32ToHex(c)
        return null
    }

    /**
     * RFC 4648 base32 (alphabet A-Z2-7, case-insensitive) -> bytes -> lowercase hex.
     * 32 chars * 5 bits = 160 bits = exactly 20 bytes, so no padding handling needed.
     */
    private fun base32ToHex(input: String): String? {
        if (input.length != 32) return null
        val bytes = ByteArray(20)
        // Long, not Int: a 32-char base32 string carries 160 bits and an Int
        // buffer overflows after ~6 chars, corrupting high-order hash bytes.
        var buffer = 0L
        var bits = 0
        var out = 0
        for (ch in input) {
            val value = when (ch) {
                in 'A'..'Z' -> ch - 'A'
                in 'a'..'z' -> ch - 'a'
                in '2'..'7' -> ch - '2' + 26
                else -> return null
            }
            buffer = (buffer shl 5) or value.toLong()
            bits += 5
            if (bits >= 8) {
                bits -= 8
                if (out >= bytes.size) return null
                bytes[out++] = ((buffer shr bits) and 0xFF).toByte()
            }
        }
        if (out != bytes.size) return null
        return bytesToHex(bytes)
    }

    internal fun bytesToHex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(digits[v shr 4]).append(digits[v and 0x0F])
        }
        return sb.toString()
    }
}

/** One file inside a torrent. [offsetBytes] is the cumulative offset of preceding files. */
data class TorrentEntry(
    val path: String,
    val sizeBytes: Long,
    val offsetBytes: Long,
)

data class TorrentFileMeta(
    val name: String,
    val files: List<TorrentEntry>,
    val pieceLength: Long,
    val announce: String?,
)

object TorrentFileParser {

    private const val MAX_DEPTH = 100

    /**
     * Minimal bencode decoder (dict/list/string/int) over [bytes].
     * Returns null on any malformed/truncated input or negative sizes; never throws.
     * Strings are decoded as UTF-8 lossily.
     */
    fun parse(bytes: ByteArray): TorrentFileMeta? {
        val (top, _) = decodeTop(bytes) ?: return null
        val announce = (top["announce"] as? String)?.takeIf { it.isNotBlank() }
        val info = top["info"] as? Map<*, *> ?: return null
        val name = (info["name"] as? String)?.takeIf { it.isNotBlank() } ?: return null

        val pieceLength: Long = when (val raw = info["piece length"]) {
            null -> 0L
            is Long -> if (raw < 0L) return null else raw
            else -> return null
        }

        val files = mutableListOf<TorrentEntry>()
        val filesValue = info["files"]
        if (filesValue != null) {
            val fileList = filesValue as? List<*> ?: return null
            if (fileList.isEmpty()) return null
            var offset = 0L
            for (item in fileList) {
                val dict = item as? Map<*, *> ?: return null
                val length = dict["length"] as? Long ?: return null
                if (length < 0L) return null
                val pathList = dict["path"] as? List<*> ?: return null
                if (pathList.isEmpty()) return null
                val components = pathList.map { it as? String ?: return null }
                val path = components.joinToString("/")
                if (path.isBlank()) return null
                if (offset > Long.MAX_VALUE - length) return null
                files.add(TorrentEntry(path = path, sizeBytes = length, offsetBytes = offset))
                offset += length
            }
        } else {
            val length = info["length"] as? Long ?: return null
            if (length < 0L) return null
            files.add(TorrentEntry(path = name, sizeBytes = length, offsetBytes = 0L))
        }
        return TorrentFileMeta(name = name, files = files, pieceLength = pieceLength, announce = announce)
    }

    /** Picks the best playable file reusing [TorrentHttpRange.pickBestVideoFile], mapped back to an entry. */
    fun largestVideoFile(meta: TorrentFileMeta): TorrentEntry? {
        if (meta.files.isEmpty()) return null
        val namesAndSizes = meta.files.map { it.path to it.sizeBytes }
        val idx = TorrentHttpRange.pickBestVideoFile(namesAndSizes, null)
        return meta.files.getOrNull(idx)
    }

    /**
     * Byte range `[start, end)` of the raw bencoded top-level `info` value inside
     * [bytes], or null when [bytes] does not decode. Tracked during decoding so the
     * infoHash is the SHA-1 of the exact original slice (never a re-encoding).
     */
    fun infoSlice(bytes: ByteArray): Pair<Int, Int>? {
        val (_, slice) = decodeTop(bytes) ?: return null
        return slice
    }

    /** Lowercase hex SHA-1 of the raw bencoded info dict slice, or null when absent/malformed. */
    fun infoHashHex(bytes: ByteArray): String? {
        val slice = infoSlice(bytes) ?: return null
        return try {
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update(bytes, slice.first, slice.second - slice.first)
            MagnetParser.bytesToHex(digest.digest())
        } catch (e: Exception) {
            null
        }
    }

    private fun decodeTop(bytes: ByteArray): Pair<Map<String, Any?>, Pair<Int, Int>?>? {
        if (bytes.isEmpty()) return null
        val decoder = BencodeDecoder(bytes)
        val top: Any? = try {
            decoder.decodeValue(0)
        } catch (e: Exception) {
            return null
        } catch (e: StackOverflowError) {
            return null
        }
        @Suppress("UNCHECKED_CAST")
        val map = top as? Map<String, Any?> ?: return null
        // Trailing bytes other than ASCII whitespace make the input malformed.
        var i = decoder.pos
        while (i < bytes.size) {
            val b = bytes[i].toInt()
            if (b != ' '.code && b != '\t'.code && b != '\n'.code && b != '\r'.code) return null
            i++
        }
        val slice = if (decoder.infoStart >= 0 && decoder.infoEnd > decoder.infoStart && map["info"] is Map<*, *>) {
            decoder.infoStart to decoder.infoEnd
        } else {
            null
        }
        return map to slice
    }

    private class BencodeDecoder(private val bytes: ByteArray) {
        var pos = 0
            private set
        var infoStart = -1
            private set
        var infoEnd = -1
            private set

        fun decodeValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) fail()
            if (pos >= bytes.size) fail()
            return when (bytes[pos].toInt().toChar()) {
                'i' -> decodeInt()
                'l' -> decodeList(depth)
                'd' -> decodeDict(depth)
                in '0'..'9' -> decodeString()
                else -> fail()
            }
        }

        private fun fail(): Nothing = throw IllegalArgumentException("malformed bencode at $pos")

        private fun decodeInt(): Long {
            pos++ // consume 'i'
            val start = pos
            while (pos < bytes.size && bytes[pos].toInt().toChar() != 'e') pos++
            if (pos >= bytes.size) fail()
            val text = String(bytes, start, pos - start, StandardCharsets.US_ASCII)
            pos++ // consume 'e'
            if (text.isEmpty()) fail()
            val digits = if (text[0] == '-') text.substring(1) else text
            if (digits.isEmpty() || !digits.all { it in '0'..'9' }) fail()
            return text.toLongOrNull() ?: fail()
        }

        private fun decodeString(): String {
            val start = pos
            while (pos < bytes.size && bytes[pos].toInt().toChar() != ':') pos++
            if (pos >= bytes.size) fail()
            val lengthText = String(bytes, start, pos - start, StandardCharsets.US_ASCII)
            if (lengthText.isEmpty() || !lengthText.all { it in '0'..'9' }) fail()
            val length = lengthText.toLongOrNull() ?: fail()
            if (length < 0L || length > Int.MAX_VALUE.toLong()) fail()
            pos++ // consume ':'
            if (length > (bytes.size - pos).toLong()) fail()
            val result = String(bytes, pos, length.toInt(), StandardCharsets.UTF_8)
            pos += length.toInt()
            return result
        }

        private fun decodeList(depth: Int): List<Any?> {
            pos++ // consume 'l'
            val list = mutableListOf<Any?>()
            while (true) {
                if (pos >= bytes.size) fail()
                if (bytes[pos].toInt().toChar() == 'e') {
                    pos++
                    return list
                }
                list.add(decodeValue(depth + 1))
            }
        }

        private fun decodeDict(depth: Int): Map<String, Any?> {
            pos++ // consume 'd'
            val map = LinkedHashMap<String, Any?>()
            while (true) {
                if (pos >= bytes.size) fail()
                if (bytes[pos].toInt().toChar() == 'e') {
                    pos++
                    return map
                }
                // Dict keys must be strings; decodeString rejects anything else
                // because only a digit can start a valid key here.
                if (bytes[pos].toInt().toChar() !in '0'..'9') fail()
                val key = decodeString()
                val valueStart = pos
                val value = decodeValue(depth + 1)
                if (depth == 0 && key == "info") {
                    infoStart = valueStart
                    infoEnd = pos
                }
                map[key] = value
            }
        }
    }
}

/**
 * One entry in the user's local (offline) torrent library.
 * [source] is "magnet" or "torrent-file".
 */
data class LocalTorrentEntry(
    val infoHash: String,
    val magnetUri: String,
    val displayName: String?,
    val sizeBytes: Long?,
    val addedAtMs: Long,
    val source: String,
)

object LocalTorrentIndex {

    const val MAX_ENTRIES = 500

    const val SOURCE_MAGNET = "magnet"
    const val SOURCE_TORRENT_FILE = "torrent-file"

    /**
     * Parses [magnetUri] and prepends a new entry. Invalid magnets and hashes
     * already present (existing entry wins, case-insensitive) leave [entries]
     * unchanged. The result is capped at [MAX_ENTRIES], dropping the oldest tail.
     */
    fun addMagnet(entries: List<LocalTorrentEntry>, magnetUri: String, nowMs: Long): List<LocalTorrentEntry> {
        val parsed = MagnetParser.parseMagnet(magnetUri) ?: return entries
        if (entries.any { it.infoHash.equals(parsed.infoHash, ignoreCase = true) }) return entries
        val entry = LocalTorrentEntry(
            infoHash = parsed.infoHash,
            magnetUri = parsed.raw,
            displayName = parsed.displayName,
            sizeBytes = null,
            addedAtMs = nowMs,
            source = SOURCE_MAGNET,
        )
        return (listOf(entry) + entries).take(MAX_ENTRIES)
    }

    /**
     * Prepends an entry derived from a parsed .torrent file. The magnet is built via
     * [MagnetParser.buildMagnet] using [TorrentFileMeta.announce] as the only tracker.
     * Invalid hashes and duplicates (existing wins) leave [entries] unchanged.
     */
    fun addTorrentFile(
        entries: List<LocalTorrentEntry>,
        meta: TorrentFileMeta,
        infoHashHex: String,
        nowMs: Long,
    ): List<LocalTorrentEntry> {
        val normalized = MagnetParser.normalizeInfoHash(infoHashHex) ?: return entries
        if (entries.any { it.infoHash.equals(normalized, ignoreCase = true) }) return entries
        val magnet = MagnetParser.buildMagnet(normalized, meta.name, listOfNotNull(meta.announce))
        if (magnet.isBlank()) return entries
        val entry = LocalTorrentEntry(
            infoHash = normalized,
            magnetUri = magnet,
            displayName = meta.name,
            // Saturate instead of overflowing to a negative size on hostile
            // torrents whose per-file sizes sum past Long.MAX_VALUE.
            sizeBytes = meta.files.fold(0L) { acc, f ->
                if (f.sizeBytes > Long.MAX_VALUE - acc) Long.MAX_VALUE else acc + f.sizeBytes
            },
            addedAtMs = nowMs,
            source = SOURCE_TORRENT_FILE,
        )
        return (listOf(entry) + entries).take(MAX_ENTRIES)
    }

    /**
     * Tokenized case-insensitive contains search on displayName: every whitespace
     * token of [query] must appear in the name. A blank query returns all entries.
     * Results preserve the stored list order (newest first by construction).
     */
    fun search(entries: List<LocalTorrentEntry>, query: String): List<LocalTorrentEntry> {
        val tokens = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return entries.toList()
        return entries.filter { entry ->
            val name = entry.displayName.orEmpty().lowercase(Locale.ROOT)
            tokens.all { name.contains(it) }
        }
    }

    /**
     * Serializes to a JSON array with short keys:
     * `h`=infoHash, `m`=magnetUri, `n`=displayName, `s`=sizeBytes,
     * `a`=addedAtMs, `src`=source. Null name/size are stored as JSON null.
     */
    fun serialize(entries: List<LocalTorrentEntry>): String {
        val arr = JSONArray()
        for (e in entries) {
            val o = JSONObject()
            o.put("h", e.infoHash)
            o.put("m", e.magnetUri)
            o.put("n", e.displayName ?: JSONObject.NULL)
            o.put("s", e.sizeBytes ?: JSONObject.NULL)
            o.put("a", e.addedAtMs)
            o.put("src", e.source)
            arr.put(o)
        }
        return arr.toString()
    }

    /**
     * Inverse of [serialize]. Tolerant: malformed top-level JSON yields an empty
     * list, and individual malformed/missing-field elements (no usable `h`/`m`)
     * are skipped. Missing `n`/`s` become null, missing `a` becomes 0, missing
     * `src` becomes "magnet".
     */
    fun deserialize(raw: String?): List<LocalTorrentEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = try {
            JSONArray(raw)
        } catch (e: Exception) {
            return emptyList()
        }
        val out = mutableListOf<LocalTorrentEntry>()
        for (i in 0 until arr.length()) {
            try {
                if (arr.isNull(i)) continue
                val o = arr.optJSONObject(i) ?: continue
                if (!o.has("h") || o.isNull("h")) continue
                if (!o.has("m") || o.isNull("m")) continue
                val h = o.optString("h").trim()
                val m = o.optString("m").trim()
                if (h.isBlank() || m.isBlank()) continue
                val n = if (!o.has("n") || o.isNull("n")) null else o.optString("n")
                val s = when (val v = o.opt("s")) {
                    is Number -> v.toLong()
                    is String -> v.toLongOrNull()
                    else -> null
                }
                val a = when (val v = o.opt("a")) {
                    is Number -> v.toLong()
                    is String -> v.toLongOrNull() ?: 0L
                    else -> 0L
                }
                val srcRaw = if (!o.has("src") || o.isNull("src")) "" else o.optString("src")
                out.add(
                    LocalTorrentEntry(
                        infoHash = h,
                        magnetUri = m,
                        displayName = n,
                        sizeBytes = s,
                        addedAtMs = a,
                        source = srcRaw.ifBlank { SOURCE_MAGNET },
                    )
                )
            } catch (e: Exception) {
                continue
            }
        }
        return out
    }
}
