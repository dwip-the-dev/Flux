package com.dwip.flux.data

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaDataSource
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.min

/**
 * Audio extraction helpers extracted from [AutoSubSyncEngine].
 */
internal object AutoSubSyncAudioExtraction {

    private const val CHUNK_DECODE_TIMEOUT_MS = 20_000L

    internal data class AudioExtractionResult(
        val chunks: List<VadAudioChunk>,
        val errorReason: String? = null,
    )

    internal data class StreamProbeInfo(
        val finalUrl: String,
        val contentLength: Long,
        val isHls: Boolean,
        val httpError: String? = null,
    )

    @Volatile
    private var sharedSileroEngineRef: SileroVadEngine? = null

    private fun sharedSileroEngine(context: Context): SileroVadEngine? {
        sharedSileroEngineRef?.let { return it }
        synchronized(this) {
            sharedSileroEngineRef?.let { return it }
            val created = runCatching { SileroVadEngine(context.applicationContext) }.getOrNull()
            sharedSileroEngineRef = created
            return created
        }
    }

    fun pickAudioTrackIndex(languages: List<String?>, hint: String?): Int {
        val wanted = SubtitlePreferencePolicy.canonicalLanguage(hint)
        if (wanted.isNotEmpty()) {
            val idx = languages.indexOfFirst { SubtitlePreferencePolicy.canonicalLanguage(it) == wanted }
            if (idx >= 0) return idx
        }
        return 0
    }

    fun orderedAudioTrackIndices(
        languages: List<String?>,
        mimes: List<String>,
        hint: String?,
    ): List<Int> {
        val wanted = SubtitlePreferencePolicy.canonicalLanguage(hint)
        fun isWidelySupported(mime: String): Boolean {
            val m = mime.lowercase(Locale.US)
            return m.contains("mp4a") || m.contains("aac") || m.contains("mpeg") ||
                m.contains("opus") || m.contains("vorbis") || m.contains("flac") ||
                m.contains("raw")
        }
        return languages.indices.sortedWith(
            compareByDescending<Int> { idx ->
                val langMatch = wanted.isNotEmpty() && SubtitlePreferencePolicy.canonicalLanguage(languages[idx]) == wanted
                val mimeOk = isWidelySupported(mimes.getOrElse(idx) { "" })
                (if (langMatch) 10 else 0) + (if (mimeOk) 2 else 0)
            }.thenBy { it },
        )
    }

    fun probeTotalLength(code: Int, contentRange: String?, contentLength: String?): Long? {
        if (code !in 200..299) return null
        val totalFromRange = contentRange?.substringAfter('/')?.trim()?.toLongOrNull()
        if (totalFromRange != null && totalFromRange > 1024L) return totalFromRange
        if (code == 206) return contentLength?.toLongOrNull()?.takeIf { it > 1024L }
        return null
    }

    fun isStrictHlsUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return path.endsWith(".m3u8") || path.contains(".m3u8") || path.contains("/hls/")
    }

    fun extractAudioChunksActivity(
        context: Context,
        mediaUrl: String,
        headers: Map<String, String>,
        durationHintMs: Long,
        audioHint: String? = null,
        isHlsHint: Boolean? = null,
        onProgress: (String) -> Unit,
    ): AudioExtractionResult {
        val isHttp = mediaUrl.startsWith("http://", ignoreCase = true) ||
            mediaUrl.startsWith("https://", ignoreCase = true)
        var effectiveUrl = mediaUrl
        var probedLength = -1L
        var hlsDetected = isHlsHint == true || isStrictHlsUrl(mediaUrl)

        if (isHttp) {
            val probe = probeStreamInfo(mediaUrl, headers)
            effectiveUrl = probe.finalUrl
            probedLength = probe.contentLength
            if (probe.isHls) hlsDetected = true
            if (hlsDetected) {
                return extractHlsAudioChunks(context, effectiveUrl, headers, durationHintMs, audioHint, onProgress)
            }
            if (probe.httpError != null && probedLength <= 0L) {
                return AudioExtractionResult(emptyList(), "${probe.httpError} (use Sync by Ear).")
            }
        } else if (hlsDetected) {
            return extractHlsAudioChunks(context, effectiveUrl, headers, durationHintMs, audioHint, onProgress)
        }

        val extractor = MediaExtractor()
        var rangeSource: HttpRangeMediaDataSource? = null
        try {
            if (isHttp) {
                if (probedLength > 0L) {
                    rangeSource = HttpRangeMediaDataSource(effectiveUrl, headers, probedLength)
                    extractor.setDataSource(rangeSource!!)
                } else {
                    val safeHeaders = headers.filter { (k, v) -> Http.isValidHeader(k, v) }
                    extractor.setDataSource(context, Uri.parse(effectiveUrl), safeHeaders)
                }
            } else if (effectiveUrl.startsWith("content://", ignoreCase = true) || effectiveUrl.startsWith("file://", ignoreCase = true)) {
                extractor.setDataSource(context, Uri.parse(effectiveUrl), null)
            } else {
                extractor.setDataSource(effectiveUrl)
            }

            val audioIndices = mutableListOf<Int>()
            val audioFormats = mutableListOf<MediaFormat>()
            val audioLanguages = mutableListOf<String?>()
            val audioMimes = mutableListOf<String>()
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioIndices += i
                    audioFormats += fmt
                    audioLanguages += fmt.getString(MediaFormat.KEY_LANGUAGE)
                    audioMimes += mime
                }
            }
            if (audioIndices.isEmpty()) {
                return AudioExtractionResult(emptyList(), "No decodable audio track found in stream (use Sync by Ear).")
            }

            val candidateOrder = orderedAudioTrackIndices(audioLanguages, audioMimes, audioHint)
            var activeTrackIndex = -1
            var activeFormat: MediaFormat? = null
            var activeCodec: MediaCodec? = null
            val failedMimes = mutableListOf<String>()

            for (pos in candidateOrder) {
                val fmt = audioFormats[pos]
                val mime = audioMimes[pos]
                var candidateCodec: MediaCodec? = null
                try {
                    candidateCodec = MediaCodec.createDecoderByType(mime)
                    candidateCodec.configure(fmt, null, null, 0)
                    candidateCodec.start()
                    activeTrackIndex = audioIndices[pos]
                    activeFormat = fmt
                    activeCodec = candidateCodec
                    break
                } catch (_: Throwable) {
                    failedMimes += mime
                    runCatching { candidateCodec?.release() }
                }
            }

            val codec = activeCodec
            val audioFormat = activeFormat
            if (codec == null || audioFormat == null || activeTrackIndex < 0) {
                val mimeNote = failedMimes.distinct().joinToString(", ").ifBlank { "unknown" }
                return AudioExtractionResult(
                    emptyList(),
                    "Audio codec ($mimeNote) unsupported by MediaCodec on this device (use Sync by Ear).",
                )
            }

            extractor.selectTrack(activeTrackIndex)

            val hasDeclaredDuration = audioFormat.containsKey(MediaFormat.KEY_DURATION) &&
                audioFormat.getLong(MediaFormat.KEY_DURATION) > 0L
            val formatDurationMs = if (hasDeclaredDuration) {
                audioFormat.getLong(MediaFormat.KEY_DURATION) / 1000L
            } else {
                durationHintMs
            }.coerceAtLeast(300_000L)

            val targets = AutoSubSyncEngine.chunkTargets(formatDurationMs)
            if (targets.isEmpty()) {
                runCatching { codec.stop() }
                runCatching { codec.release() }
                return AudioExtractionResult(emptyList(), "Stream duration too short for VAD sampling.")
            }

            val sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
            } else 44100
            val channels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            } else 2

            val chunks = mutableListOf<VadAudioChunk>()
            val sileroEngine = sharedSileroEngine(context)
            try {
                var outSampleRate = sampleRate
                var outChannels = channels

                fun sampleTargets(targetList: List<Long>) {
                    targetList.forEachIndexed { idx, chunkStartMs ->
                        onProgress("Decoding VAD sample ${idx + 1}/${targetList.size}…")
                        runCatching {
                            codec.flush()
                            extractor.seekTo(chunkStartMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                            val decoded = AutoSubSyncDecode.decodeChunkBins(
                                extractor = extractor,
                                codec = codec,
                                targetStartMs = chunkStartMs,
                                durationMs = AutoSubSyncEngine.CHUNK_DURATION_MS,
                                initialSampleRate = outSampleRate,
                                initialChannels = outChannels,
                                onFormatChanged = { sr, ch ->
                                    outSampleRate = sr
                                    outChannels = ch
                                },
                                sileroEngine = sileroEngine,
                                stopRelativeToFirstSample = false,
                            )
                            if (decoded != null) chunks += decoded
                        }
                    }
                }

                sampleTargets(targets)
                if (chunks.isEmpty() && !hasDeclaredDuration) {
                    sampleTargets(listOf(45_000L, 120_000L, 240_000L))
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            return if (chunks.isNotEmpty()) {
                AudioExtractionResult(chunks)
            } else {
                AudioExtractionResult(
                    emptyList(),
                    "No speech/PCM frames decoded from audio stream (use Sync by Ear).",
                )
            }
        } catch (t: Throwable) {
            val detail = t.message?.takeIf { it.isNotBlank() }?.take(100)
            return AudioExtractionResult(
                emptyList(),
                if (detail != null) "Audio extraction failed: $detail (use Sync by Ear)." else null,
            )
        } finally {
            runCatching { extractor.release() }
            runCatching { rangeSource?.close() }
        }
    }

    fun extractHlsAudioChunks(
        context: Context,
        playlistUrl: String,
        headers: Map<String, String>,
        durationHintMs: Long,
        audioHint: String?,
        onProgress: (String) -> Unit,
    ): AudioExtractionResult {
        fun fetchBytes(url: String, cap: Long = 8L * 1024 * 1024): Pair<ByteArray?, String?> {
            val req = Request.Builder().url(url).apply {
                applyStreamHeaders(this, headers)
            }.build()
            return try {
                Http.playerClient.newCall(req).execute().use { res ->
                    if (res.code !in 200..299) return@use null to "HTTP ${res.code}"
                    val source = res.body?.source() ?: return@use null to "empty response"
                    val sink = okio.Buffer()
                    var remaining = cap
                    while (remaining > 0L) {
                        val n = source.read(sink, minOf(8192L, remaining))
                        if (n == -1L) break
                        remaining -= n
                    }
                    sink.readByteArray() to null
                }
            } catch (t: Throwable) {
                null to (t.message ?: "network error")
            }
        }

        val (rootBytes, rootErr) = fetchBytes(playlistUrl)
        if (rootBytes == null) {
            return AudioExtractionResult(emptyList(), "HLS playlist fetch failed (${rootErr ?: "network error"}). Use Sync by Ear.")
        }
        var playlistText = rootBytes.toString(Charsets.UTF_8)
        if (!HlsAudioWindow.looksLikePlaylist(playlistText)) {
            return AudioExtractionResult(emptyList(), "Stream host returned non-HLS payload instead of M3U8 playlist.")
        }
        var playlist = HlsAudioWindow.parse(playlistText, playlistUrl)
        var hops = 0
        while (playlist.isMaster && hops < 2) {
            hops++
            val nextUri = playlist.preferredMediaPlaylistUri
                ?: return AudioExtractionResult(emptyList(), "HLS master playlist has no playable stream variants.")
            val (nextBytes, nextErr) = fetchBytes(nextUri)
            if (nextBytes == null) {
                return AudioExtractionResult(emptyList(), "HLS variant fetch failed (${nextErr ?: "error"}). Use Sync by Ear.")
            }
            playlistText = nextBytes.toString(Charsets.UTF_8)
            playlist = HlsAudioWindow.parse(playlistText, nextUri)
        }
        if (playlist.segments.isEmpty()) {
            return AudioExtractionResult(emptyList(), "HLS playlist contained no decodable segments (DRM/unsupported).")
        }

        val approxDurationMs = playlist.segments.sumOf { it.durationMs }.takeIf { it > 0L }
            ?: durationHintMs
        val targets = AutoSubSyncEngine.chunkTargets(approxDurationMs.coerceAtLeast(300_000L))
        if (targets.isEmpty()) return AudioExtractionResult(emptyList(), "HLS stream too short for VAD sampling.")

        val keyCache = HashMap<String, ByteArray?>()
        val chunks = mutableListOf<VadAudioChunk>()
        val sileroEngine = sharedSileroEngine(context)
        val unsupportedKeyMethods = mutableSetOf<String>()
        val failedMimes = mutableSetOf<String>()

        targets.forEachIndexed { idx, chunkStartMs ->
            onProgress("Decoding VAD sample ${idx + 1}/${targets.size}…")
            val segIndices = HlsAudioWindow.windowIndices(playlist.segments, chunkStartMs, AutoSubSyncEngine.CHUNK_DURATION_MS)
            if (segIndices.isEmpty()) return@forEachIndexed
            val first = playlist.segments[segIndices.first()]
            val ext = if (first.mapUri != null) "mp4" else "ts"
            val tmpFile = File(context.cacheDir, "hls_vad_${System.nanoTime()}_$idx.$ext")
            try {
                val out = ByteArrayOutputStream()
                first.mapUri?.let { mapUri ->
                    val initBytes = fetchBytes(mapUri).first
                    if (initBytes == null) return@forEachIndexed
                    out.write(initBytes)
                }
                for (i in segIndices) {
                    if (out.size() > HlsAudioWindow.MAX_WINDOW_BYTES) break
                    val seg = playlist.segments[i]
                    val raw = fetchBytes(seg.uri).first ?: continue
                    val data = when {
                        seg.key == null -> raw
                        seg.key.method.equals("AES-128", true) -> {
                            val key = keyCache[seg.key.uri] ?: fetchBytes(seg.key.uri, cap = 1024).first.also { fetched ->
                                if (fetched != null) keyCache[seg.key.uri] = fetched
                            }
                            if (key == null) null
                            else HlsAudioWindow.decryptAes128(raw, key, seg.key.ivHex, seg.sequence)
                        }
                        else -> {
                            unsupportedKeyMethods += seg.key.method
                            null
                        }
                    } ?: continue
                    out.write(data)
                }
                val bytes = out.toByteArray()
                if (bytes.isEmpty()) return@forEachIndexed
                tmpFile.writeBytes(bytes)

                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
                try {
                    extractor.setDataSource(tmpFile.absolutePath)
                    val trackIndices = mutableListOf<Int>()
                    val formats = mutableListOf<MediaFormat>()
                    val langs = mutableListOf<String?>()
                    val mimes = mutableListOf<String>()
                    for (t in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(t)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("audio/")) {
                            trackIndices += t
                            formats += fmt
                            langs += fmt.getString(MediaFormat.KEY_LANGUAGE)
                            mimes += mime
                        }
                    }
                    if (trackIndices.isEmpty()) return@forEachIndexed
                    val order = orderedAudioTrackIndices(langs, mimes, audioHint)
                    var selectedFormat: MediaFormat? = null
                    var selectedTrack = -1
                    for (pos in order) {
                        val fmt = formats[pos]
                        val mime = mimes[pos]
                        val c = runCatching {
                            MediaCodec.createDecoderByType(mime).apply {
                                configure(fmt, null, null, 0)
                                start()
                            }
                        }.getOrNull()
                        if (c != null) {
                            codec = c
                            selectedFormat = fmt
                            selectedTrack = trackIndices[pos]
                            break
                        } else {
                            failedMimes += mime
                        }
                    }
                    val activeCodec = codec ?: return@forEachIndexed
                    val audioFormat = selectedFormat ?: return@forEachIndexed
                    extractor.selectTrack(selectedTrack)
                    val sr = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
                    } else 44100
                    val ch = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                    } else 2
                    val decoded = AutoSubSyncDecode.decodeChunkBins(
                        extractor = extractor,
                        codec = activeCodec,
                        targetStartMs = first.startMs,
                        durationMs = AutoSubSyncEngine.CHUNK_DURATION_MS,
                        initialSampleRate = sr,
                        initialChannels = ch,
                        onFormatChanged = { _, _ -> },
                        sileroEngine = sileroEngine,
                        stopRelativeToFirstSample = true,
                    )
                    if (decoded != null) {
                        val normalized = if (first.startMs > 0L && decoded.startMs + 5_000L < first.startMs) {
                            decoded.copy(startMs = first.startMs)
                        } else {
                            decoded
                        }
                        chunks += normalized
                    }
                } finally {
                    runCatching { codec?.stop() }
                    runCatching { codec?.release() }
                    runCatching { extractor.release() }
                }
            } catch (_: Throwable) {
                // Keep trying remaining chunks.
            } finally {
                runCatching { tmpFile.delete() }
            }
        }
        return if (chunks.isNotEmpty()) {
            AudioExtractionResult(chunks)
        } else {
            val reason = when {
                unsupportedKeyMethods.isNotEmpty() ->
                    "HLS uses encrypted segments (${unsupportedKeyMethods.joinToString()}) unsupported for offline VAD."
                failedMimes.isNotEmpty() ->
                    "HLS audio codec (${failedMimes.joinToString()}) unsupported by MediaCodec (use Sync by Ear)."
                else ->
                    "Could not extract speech frames from HLS audio segments (use Sync by Ear)."
            }
            AudioExtractionResult(emptyList(), reason)
        }
    }

    fun applyStreamHeaders(
        builder: Request.Builder,
        headers: Map<String, String>,
        rangeHeader: String? = null,
    ) {
        val customUa = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) && Http.isValidHeader(it.key, it.value) }
            ?.value
        builder.header("User-Agent", customUa ?: Http.UA)
        headers.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true) &&
                !k.equals("Range", ignoreCase = true) &&
                Http.isValidHeader(k, v)
            ) {
                builder.header(k, v)
            }
        }
        if (rangeHeader != null) builder.header("Range", rangeHeader)
    }

    fun probeStreamInfo(url: String, headers: Map<String, String>): StreamProbeInfo {
        val req = Request.Builder()
            .url(url)
            .apply { applyStreamHeaders(this, headers, rangeHeader = "bytes=0-1023") }
            .get()
            .build()
        return try {
            Http.playerClient.newCall(req).execute().use { res ->
                val finalUrl = res.request.url.toString()
                val contentType = res.header("Content-Type").orEmpty().lowercase(Locale.US)
                val isMpegUrlType = contentType.contains("mpegurl") || contentType.contains("m3u")
                val prefixBytes = runCatching {
                    val src = res.body?.source() ?: return@runCatching ByteArray(0)
                    val buf = okio.Buffer()
                    src.read(buf, 512L)
                    buf.readByteArray()
                }.getOrDefault(ByteArray(0))
                val prefixText = String(prefixBytes, Charsets.UTF_8)
                val isPlaylistBody = HlsAudioWindow.looksLikePlaylist(prefixText)
                val totalLen = probeTotalLength(
                    res.code,
                    res.header("Content-Range"),
                    res.header("Content-Length"),
                ) ?: -1L
                val httpErr = if (res.code !in 200..299) "Stream probe HTTP ${res.code}" else null
                StreamProbeInfo(
                    finalUrl = finalUrl,
                    contentLength = totalLen,
                    isHls = isMpegUrlType || isPlaylistBody || isStrictHlsUrl(finalUrl),
                    httpError = httpErr,
                )
            }
        } catch (t: Throwable) {
            StreamProbeInfo(
                finalUrl = url,
                contentLength = -1L,
                isHls = isStrictHlsUrl(url),
                httpError = t.message?.takeIf { it.isNotBlank() }?.let { "Stream probe failed: $it" },
            )
        }
    }

    private class HttpRangeMediaDataSource(
        private val url: String,
        private val headers: Map<String, String>,
        private val totalSize: Long,
    ) : MediaDataSource() {

        private val blockSize = 256 * 1024
        private val cache = object : LinkedHashMap<Long, ByteArray>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>): Boolean = size > 18
        }

        override fun getSize(): Long = totalSize

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= totalSize || size <= 0) return -1
            val toRead = min(size.toLong(), totalSize - position).toInt()
            var copied = 0
            while (copied < toRead) {
                val curPos = position + copied
                val blockIdx = curPos / blockSize
                val inBlockOffset = (curPos % blockSize).toInt()
                val block = fetchBlock(blockIdx) ?: return if (copied > 0) copied else -1
                if (inBlockOffset >= block.size) break
                val take = min(toRead - copied, block.size - inBlockOffset)
                System.arraycopy(block, inBlockOffset, buffer, offset + copied, take)
                copied += take
            }
            return if (copied == 0) -1 else copied
        }

        private fun fetchBlock(blockIdx: Long): ByteArray? {
            cache[blockIdx]?.let { return it }
            val start = blockIdx * blockSize
            val end = min(totalSize - 1, start + blockSize - 1)
            val req = Request.Builder()
                .url(url)
                .apply { applyStreamHeaders(this, headers, rangeHeader = "bytes=$start-$end") }
                .get()
                .build()
            val bytes = runCatching {
                Http.playerClient.newCall(req).execute().use { res ->
                    if (res.code != 206) {
                        null
                    } else {
                        val expected = (end - start + 1).toInt()
                        val bodyBytes = res.body?.byteStream()?.use { input ->
                            val out = ByteArrayOutputStream(expected)
                            val tmp = ByteArray(8192)
                            var total = 0
                            while (total < expected) {
                                val read = input.read(tmp)
                                if (read <= 0) break
                                val take = minOf(read, expected - total)
                                out.write(tmp, 0, take)
                                total += take
                                if (read > take) break
                            }
                            if (total == expected) out.toByteArray() else null
                        }
                        val contentRange = res.header("Content-Range")
                        if (bodyBytes != null &&
                            (contentRange == null || contentRange.startsWith("bytes $start-", ignoreCase = true))
                        ) {
                            bodyBytes
                        } else {
                            null
                        }
                    }
                }
            }.getOrNull() ?: return null
            cache[blockIdx] = bytes
            return bytes
        }

        override fun close() {
            synchronized(this) { cache.clear() }
        }
    }
}