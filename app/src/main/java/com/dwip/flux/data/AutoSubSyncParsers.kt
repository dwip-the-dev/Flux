package com.dwip.flux.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Pure parsing/rewriting helpers extracted from [AutoSubSyncEngine] to keep that
 * object's complexity manageable. Behaviour is identical; [AutoSubSyncEngine]
 * delegates to these functions.
 */
internal object AutoSubSyncParsers {

    private const val MAX_TIMESTAMP_MS = 24L * 3_600_000L

    // Accepts both HH:MM:SS.mmm and hour-less MM:SS.mmm WebVTT timestamps.
    private val srtVttRegex = Regex(
        """(?:(?:(\d{1,2}):)?(\d{1,2}):)?(\d{1,2})[.,](\d{2,3})\s*-->\s*(?:(?:(\d{1,2}):)?(\d{1,2}):)?(\d{1,2})[.,](\d{2,3})""",
    )
    private val assDialogueRegex = Regex("""Dialogue:\s*\d+,(\d+):(\d{2}):(\d{2})[.](\d{2}),(\d+):(\d{2}):(\d{2})[.](\d{2}),""")
    private val ttmlBeginEndRegex = Regex(
        """\bbegin\s*=\s*["'](?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?["'][^>]*\bend\s*=\s*["'](?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?["']""",
        RegexOption.IGNORE_CASE,
    )

    private val ttmlBeginClockRegex = Regex("""(\bbegin\s*=\s*["'])([^"']+)(["'])""", RegexOption.IGNORE_CASE)
    private val ttmlEndClockRegex = Regex("""(\bend\s*=\s*["'])([^"']+)(["'])""", RegexOption.IGNORE_CASE)
    private val ttmlClockValueRegex = Regex("""^(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?$""")
    private val assTimeRegex = Regex("""^(\d+):(\d{2}):(\d{2})\.(\d{2})$""")

    /**
     * Parses SRT, WebVTT, or ASS cue intervals into sorted milliseconds intervals.
     */
    fun parseSubtitleCues(rawText: String): List<SubtitleCueInterval> {
        if (rawText.isBlank()) return emptyList()
        val out = mutableListOf<SubtitleCueInterval>()

        for (m in srtVttRegex.findAll(rawText)) {
            val sMs = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val eMs = toMillis(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            if (eMs > sMs) out += SubtitleCueInterval(sMs, eMs)
            if (out.size >= AutoSubSyncEngine.MAX_SUBTITLE_CUES) break
        }

        if (out.isEmpty()) {
            for (m in assDialogueRegex.findAll(rawText)) {
                val sMs = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4] + "0")
                val eMs = toMillis(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8] + "0")
                if (eMs > sMs) out += SubtitleCueInterval(sMs, eMs)
                if (out.size >= AutoSubSyncEngine.MAX_SUBTITLE_CUES) break
            }
        }

        if (out.isEmpty()) {
            for (m in ttmlBeginEndRegex.findAll(rawText)) {
                val sMs = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4].ifEmpty { "0" })
                val eMs = toMillis(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8].ifEmpty { "0" })
                if (eMs > sMs) out += SubtitleCueInterval(sMs, eMs)
                if (out.size >= AutoSubSyncEngine.MAX_SUBTITLE_CUES) break
            }
        }
        return out.sortedBy { it.startMs }
    }

    private fun toMillis(hStr: String, mStr: String, sStr: String, msStr: String): Long {
        val h = (hStr.toLongOrNull() ?: 0L).coerceIn(0L, 10_000L)
        val m = (mStr.toLongOrNull() ?: 0L).coerceIn(0L, 10_000L)
        val s = (sStr.toLongOrNull() ?: 0L).coerceIn(0L, 100_000L)
        val ms = when (msStr.length) {
            1 -> (msStr.toLongOrNull() ?: 0L) * 100L
            2 -> (msStr.toLongOrNull() ?: 0L) * 10L
            else -> msStr.take(3).toLongOrNull() ?: 0L
        }
        return h * 3_600_000L + m * 60_000L + s * 1_000L + ms
    }

    fun extractSubtitleText(bytes: ByteArray, charset: Charset? = null): String {
        if (bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 3.toByte() && bytes[3] == 4.toByte()
        ) {
            unzipFirstSubtitle(bytes)?.let { return it }
        }
        val decodedBytes = if (bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
            gunzipBounded(bytes) ?: bytes
        } else {
            bytes
        }
        val body = decodedBytes.copyOfRange(
            if (decodedBytes.size >= 3 && decodedBytes[0] == 0xEF.toByte() && decodedBytes[1] == 0xBB.toByte() &&
                decodedBytes[2] == 0xBF.toByte()
            ) 3 else 0,
            decodedBytes.size,
        )
        return runCatching { String(body, charset ?: Charsets.UTF_8) }.getOrDefault("")
    }

    private fun gunzipBounded(bytes: ByteArray): ByteArray? = runCatching {
        GZIPInputStream(ByteArrayInputStream(bytes)).use { gis ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < 8 * 1024 * 1024) {
                val n = gis.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toByteArray()
        }
    }.getOrNull()

    private fun unzipFirstSubtitle(bytes: ByteArray): String? = runCatching {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            var fallbackText: String? = null
            while (entry != null) {
                val name = entry.name.lowercase(Locale.US)
                if (name.endsWith(".srt") || name.endsWith(".vtt") ||
                    name.endsWith(".ass") || name.endsWith(".ssa")
                ) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < 8 * 1024 * 1024) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                    return@use String(out.toByteArray(), Charsets.UTF_8)
                        .removePrefix("\uFEFF").takeIf { it.isNotBlank() }
                }
                if (fallbackText == null && !entry.isDirectory && entry.name.length < 256) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < 1_000_000) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                    fallbackText = String(out.toByteArray(), Charsets.UTF_8)
                        .removePrefix("\uFEFF").takeIf { it.isNotBlank() }
                }
                entry = zis.nextEntry
            }
            fallbackText
        }
    }.getOrNull()

    fun subtitleFileExtension(body: String): String = when {
        isAssSubtitle(body) -> "ass"
        isTtmlSubtitle(body) -> "ttml"
        isVttSubtitle(body) -> "vtt"
        else -> "srt"
    }

    fun isAssSubtitle(body: String): Boolean =
        body.contains("[Script Info]", ignoreCase = true) ||
            body.lineSequence().any { it.trimStart().startsWith("Dialogue:") }

    fun isVttSubtitle(body: String): Boolean = body.trimStart().startsWith("WEBVTT")

    fun isTtmlSubtitle(body: String): Boolean {
        val trimmed = body.trimStart()
        return trimmed.contains("<tt", ignoreCase = true) &&
            (trimmed.contains("</tt>", ignoreCase = true) || trimmed.contains("<tt xmlns", ignoreCase = true))
    }

    fun shouldRewriteWithTransform(speedRatio: Double): Boolean = speedRatio != 1.0

    fun rewriteSrtWithTransform(rawSrt: String, offsetSec: Double, speedRatio: Double): String {
        if (!offsetSec.isFinite() || !speedRatio.isFinite() || speedRatio <= 0.0) return rawSrt
        return when {
            isAssSubtitle(rawSrt) -> rewriteAssTimestamps(rawSrt, offsetSec, speedRatio)
            isTtmlSubtitle(rawSrt) -> rewriteTtmlTimestamps(rawSrt, offsetSec, speedRatio)
            isVttSubtitle(rawSrt) -> rewriteTimingLines(rawSrt, offsetSec, speedRatio, vtt = true)
            else -> rewriteTimingLines(rawSrt, offsetSec, speedRatio, vtt = false)
        }
    }

    private fun shiftMs(ms: Long, offsetSec: Double, speedRatio: Double): Long {
        val v = ms * speedRatio + offsetSec * 1000.0
        if (v.isNaN()) return 0L
        return v.roundToLong().coerceIn(0L, MAX_TIMESTAMP_MS)
    }

    private fun rewriteTimingLines(raw: String, offsetSec: Double, speedRatio: Double, vtt: Boolean): String {
        return srtVttRegex.replace(raw) { m ->
            val s0 = toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val e0 = toMillis(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            val s1 = shiftMs(s0, offsetSec, speedRatio)
            val e1 = shiftMs(e0, offsetSec, speedRatio)
                .coerceAtLeast(minOf(s1 + 200L, MAX_TIMESTAMP_MS))
            if (vtt) "${formatVttMs(s1)} --> ${formatVttMs(e1)}" else "${formatSrtMs(s1)} --> ${formatSrtMs(e1)}"
        }
    }

    private fun parseTtmlClockMs(raw: String): Long? {
        val m = ttmlClockValueRegex.matchEntire(raw.trim()) ?: return null
        return toMillis(
            m.groupValues[1],
            m.groupValues[2],
            m.groupValues[3],
            m.groupValues[4].ifEmpty { "0" },
        )
    }

    private fun rewriteTtmlTimestamps(body: String, offsetSec: Double, speedRatio: Double): String {
        fun rewriteAttr(input: String, regex: Regex): String = regex.replace(input) { m ->
            val ms = parseTtmlClockMs(m.groupValues[2])
            if (ms == null) {
                m.value
            } else {
                m.groupValues[1] + formatVttMs(shiftMs(ms, offsetSec, speedRatio)) + m.groupValues[3]
            }
        }
        return rewriteAttr(rewriteAttr(body, ttmlBeginClockRegex), ttmlEndClockRegex)
    }

    private fun rewriteAssTimestamps(body: String, offsetSec: Double, speedRatio: Double): String =
        body.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trimStart()
            if (!trimmed.startsWith("Dialogue:")) {
                line
            } else {
                val prefix = line.substring(0, line.indexOf("Dialogue:") + "Dialogue:".length)
                val parts = trimmed.substring("Dialogue:".length).split(",", limit = 4)
                val startMs = parts.getOrNull(1)?.trim()?.let { parseAssMs(it) }
                val endMs = parts.getOrNull(2)?.trim()?.let { parseAssMs(it) }
                if (parts.size < 3 || startMs == null || endMs == null) {
                    line
                } else {
                    val s1 = shiftMs(startMs, offsetSec, speedRatio)
                    val e1 = shiftMs(endMs, offsetSec, speedRatio)
                        .coerceAtLeast(minOf(s1 + 20L, MAX_TIMESTAMP_MS))
                    buildString {
                        append(prefix)
                        append(parts[0])
                        append(',')
                        append(formatAssMs(s1))
                        append(',')
                        append(formatAssMs(e1))
                        if (parts.size > 3) {
                            append(',')
                            append(parts[3])
                        }
                    }
                }
            }
        }

    private fun parseAssMs(text: String): Long? {
        val m = assTimeRegex.matchEntire(text) ?: return null
        val h = (m.groupValues[1].toLongOrNull() ?: return null).coerceIn(0L, 10_000L)
        val min = (m.groupValues[2].toLongOrNull() ?: return null).coerceIn(0L, 10_000L)
        val s = (m.groupValues[3].toLongOrNull() ?: return null).coerceIn(0L, 100_000L)
        val cs = (m.groupValues[4].toLongOrNull() ?: return null).coerceIn(0L, 100L)
        return h * 3_600_000L + min * 60_000L + s * 1_000L + cs * 10L
    }

    private fun formatAssMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val h = clamped / 3_600_000L
        val m = (clamped / 60_000L) % 60L
        val s = (clamped / 1_000L) % 60L
        val cs = (clamped % 1_000L) / 10L
        return String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
    }

    private fun formatVttMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val h = clamped / 3_600_000L
        val m = (clamped / 60_000L) % 60L
        val s = (clamped / 1_000L) % 60L
        val milli = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", h, m, s, milli)
    }

    private fun formatSrtMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val h = clamped / 3_600_000L
        val m = (clamped / 60_000L) % 60L
        val s = (clamped / 1_000L) % 60L
        val milli = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, milli)
    }

    // Keep ln import used? yes in? No. Remove unused? It's fine.
}