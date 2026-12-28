package com.dwip.flux.data

import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * HLS-to-extractor bridge for AI subtitle sync.
 *
 * android.media.MediaExtractor cannot read an HLS playlist, so range-requested
 * audio extraction always failed on HLS streams ("Could not decode
 * range-requested audio chunks") even though most Flux streams are HLS. This
 * helper resolves a media playlist to a byte window the extractor CAN parse:
 * segments covering [startMs, startMs + durationMs), optionally prefixed by
 * the fMP4 init segment (EXT-X-MAP), with AES-128 segments decrypted per
 * EXT-X-KEY. Pure parsing/decrypting is separated from IO so it is testable.
 */
internal object HlsAudioWindow {

    data class Segment(
        val uri: String,
        val durationMs: Long,
        val startMs: Long,
        val key: KeyInfo?,
        val mapUri: String?,
        val sequence: Long,
    )

    data class KeyInfo(
        val method: String,
        val uri: String,
        val ivHex: String?,
    )

    data class Playlist(
        val segments: List<Segment>,
        val isMaster: Boolean,
        val audioRenditionUri: String?,
    ) {
        /** Media playlist target for master playlists: separate audio rendition first, else first variant stream. */
        val preferredMediaPlaylistUri: String?
            get() = audioRenditionUri ?: if (isMaster) segments.firstOrNull()?.uri else null
    }

    fun looksLikePlaylist(text: String): Boolean =
        text.trimStart().removePrefix("\uFEFF").trimStart().startsWith("#EXTM3U", ignoreCase = true)

    private val KEY_ATTR = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)")

    /**
     * Parses [text] against [baseUrl]. Master playlists return
     * `isMaster = true` with the first AUDIO rendition URI (media playlists
     * carry segments). Tolerant: malformed lines are skipped.
     */
    fun parse(text: String, baseUrl: String): Playlist {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return Playlist(emptyList(), isMaster = false, audioRenditionUri = null)

        var isMaster = false
        var audioUri: String? = null
        var key: KeyInfo? = null
        var mapUri: String? = null
        var seq = 0L
        var elapsedMs = 0L
        var pendingDurationMs = 0L
        val segments = mutableListOf<Segment>()

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA:") -> {
                    val attrs = attrsOf(line.substringAfter(':'))
                    if (attrs["TYPE"]?.equals("AUDIO", true) == true && audioUri == null) {
                        attrs["URI"]?.takeIf { it.isNotBlank() }?.let { audioUri = resolve(baseUrl, it) }
                    }
                }
                line.startsWith("#EXT-X-STREAM-INF") -> isMaster = true
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    seq = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val attrs = attrsOf(line.substringAfter(':'))
                    val method = attrs["METHOD"].orEmpty().uppercase()
                    key = if (method == "NONE") {
                        null
                    } else {
                        val uri = attrs["URI"]?.takeIf { it.isNotBlank() }?.let { resolve(baseUrl, it) }
                        if (uri == null) null else KeyInfo(method, uri, attrs["IV"])
                    }
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val attrs = attrsOf(line.substringAfter(':'))
                    mapUri = attrs["URI"]?.takeIf { it.isNotBlank() }?.let { resolve(baseUrl, it) }
                }
                line.startsWith("#EXTINF:") -> {
                    pendingDurationMs = ((line.substringAfter(':').substringBefore(',').trim()
                        .toDoubleOrNull() ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                }
                line.startsWith("#") -> Unit
                else -> {
                    // Segment URI line (only meaningful after EXTINF, but some
                    // playlists omit it: treat every URI line as a segment).
                    val uri = resolve(baseUrl, line) ?: line
                    segments += Segment(
                        uri = uri,
                        durationMs = pendingDurationMs,
                        startMs = elapsedMs,
                        key = key,
                        mapUri = mapUri,
                        sequence = seq,
                    )
                    elapsedMs += pendingDurationMs
                    seq++
                    pendingDurationMs = 0L
                }
            }
            if (segments.size >= MAX_SEGMENTS) break
        }
        return Playlist(segments, isMaster, audioUri)
    }

    /**
     * Indices of the segments covering [startMs, startMs + durationMs):
     * the segment containing startMs and every following one until the
     * window is covered (at least 1, at most [maxSegments]).
     */
    fun windowIndices(segments: List<Segment>, startMs: Long, durationMs: Long, maxSegments: Int = 8): List<Int> {
        if (segments.isEmpty()) return emptyList()
        val lastEnd = segments.last().startMs + segments.last().durationMs
        // Past EOF: no segment intersects the requested window.
        if (startMs >= lastEnd) return emptyList()
        val first = segments.indexOfFirst { it.startMs + it.durationMs > startMs }.let {
            if (it < 0) segments.lastIndex else it
        }
        // The resolved segment must actually intersect the window.
        if (segments[first].startMs >= startMs + durationMs) return emptyList()
        val wantEnd = startMs + durationMs
        val out = mutableListOf<Int>()
        var i = first
        while (i < segments.size && out.size < maxSegments) {
            out += i
            if (segments[i].startMs + segments[i].durationMs >= wantEnd) break
            i++
        }
        return out
    }

    /**
     * AES-128-CBC decrypt of one segment, PKCS7 padding. [ivHex] is the
     * playlist IV when present, else the segment sequence number as a
     * 16-byte big-endian IV (per RFC 8216 §5.2). Null on unsupported
     * method or bad key/IV.
     */
    fun decryptAes128(data: ByteArray, key: ByteArray, ivHex: String?, sequence: Long): ByteArray? = runCatching {
        if (key.size != 16) return null
        val iv = if (!ivHex.isNullOrBlank()) {
            hexToBytes(ivHex) ?: return null
        } else {
            // Sequence number as a 16-byte big-endian IV (RFC 8216 §5.2).
            ByteArray(16) { i ->
                if (i < 8) 0 else ((sequence shr (8 * (15 - i))) and 0xFF).toByte()
            }
        }
        if (iv.size != 16) return null
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        cipher.doFinal(data)
    }.getOrNull()

    fun hexToBytes(hex: String): ByteArray? {
        val h = hex.trim().removePrefix("0x").removePrefix("0X")
        if (h.length % 2 != 0 || h.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        return ByteArray(h.length / 2) { i -> h.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** Attribute parser for tag payloads: `KEY=value` / `KEY="quoted, value"`. */
    fun attrsOf(payload: String): Map<String, String> =
        KEY_ATTR.findAll(payload).associate { m ->
            m.groupValues[1] to m.groupValues[2].trim().removeSurrounding("\"")
        }

    private fun resolve(baseUrl: String, ref: String): String? {
        val trimmed = ref.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) return trimmed
        return runCatching { java.net.URI(baseUrl).resolve(trimmed).toString() }.getOrNull()
    }

    private const val MAX_SEGMENTS = 5_000

    /** Per-window download cap: 20s of HLS is far below this. */
    const val MAX_WINDOW_BYTES = 48L * 1024 * 1024
}
