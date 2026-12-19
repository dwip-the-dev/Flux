package com.dwip.flux.data

import android.content.Context
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Identifies background songs at the active playback timestamp by extracting a short 8-second
 * mono 16kHz PCM WAV clip via HTTP Range seeking (or local URI) and submitting it to audio
 * fingerprinting (AudD), with clean iTunes / OST fallback search.
 */
object SongIdClient {

    suspend fun identifyPlayingSong(
        context: Context,
        mediaUrl: String,
        headers: Map<String, String>,
        positionMs: Long,
        mediaTitle: String,
        auddApiToken: String = "",
        onProgress: (String) -> Unit = {},
    ): Result<IdentifiedSong> = withContext(Dispatchers.IO) {
        runCatching {
            onProgress("Capturing 8s audio sample…")
            val sampleStartMs = (positionMs - 2_000L).coerceAtLeast(0L)
            val wavBytes = extractWavClip16kMono(context, mediaUrl, headers, sampleStartMs, clipDurationMs = 8_000L)

            if (wavBytes != null && wavBytes.size > 8_000) {
                onProgress("Fingerprinting audio (${wavBytes.size / 1024} KB)…")
                val token = auddApiToken.trim().ifBlank { "test" }
                val body = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("api_token", token)
                    .addFormDataPart("return", "apple_music,spotify")
                    .addFormDataPart(
                        "file",
                        "clip.wav",
                        wavBytes.toRequestBody("audio/wav".toMediaType()),
                    )
                    .build()

                val req = Request.Builder()
                    .url("https://api.audd.io/")
                    .header("User-Agent", Http.UA)
                    .post(body)
                    .build()

                val auddSong = runCatching {
                    // Bounded client: a trickling AudD connection must not hang
                    // the identify flow forever (playerClient has no call timeout).
                    Http.requestClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) return@use null
                        val json = res.body?.string().orEmpty()
                        parseAudDResponse(json)
                    }
                }.getOrNull()
                if (auddSong != null) return@runCatching auddSong
            }

            // Fallback: query iTunes soundtrack catalog for the active movie/series title
            onProgress("Checking soundtrack matches…")
            val q = java.net.URLEncoder.encode("$mediaTitle soundtrack", "UTF-8")
            val itRes = Http.request("https://itunes.apple.com/search?term=$q&entity=song&limit=1")
            if (itRes.code in 200..299 && itRes.body.isNotBlank()) {
                val parsedIt = parseItunesFallback(itRes.body)
                if (parsedIt != null) return@runCatching parsedIt
            }

            error("No song match recognized for this scene (try during vocal/music passage or add an AudD token in Settings).")
        }
    }

    internal fun parseAudDResponse(rawJson: String): IdentifiedSong? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        if (root.optString("status") != "success") return null
        val r = root.optJSONObject("result") ?: return null
        val title = r.optString("title").takeIf { it.isNotBlank() } ?: return null
        val artist = r.optString("artist").takeIf { it.isNotBlank() } ?: "Unknown Artist"
        val apple = r.optJSONObject("apple_music")
        val spotify = r.optJSONObject("spotify")
        val artwork = apple?.optJSONObject("artwork")?.optString("url")
            ?.replace("{w}", "300")?.replace("{h}", "300")
            ?: spotify?.optJSONObject("album")?.optJSONArray("images")?.optJSONObject(0)?.optString("url")
        return IdentifiedSong(
            title = title,
            artist = artist,
            album = r.optString("album").takeIf { it.isNotBlank() },
            releaseDate = r.optString("release_date").takeIf { it.isNotBlank() },
            coverUrl = artwork?.takeIf { it.startsWith("http") },
            appleMusicUrl = apple?.optString("url")?.takeIf { it.startsWith("http") },
            spotifyUrl = spotify?.optJSONObject("external_urls")?.optString("spotify")?.takeIf { it.startsWith("http") },
            sourceLabel = "AudD Fingerprint",
        )
    }

    internal fun parseItunesFallback(rawJson: String): IdentifiedSong? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val first = root.optJSONArray("results")?.optJSONObject(0) ?: return null
        val track = first.optString("trackName").takeIf { it.isNotBlank() } ?: return null
        val artist = first.optString("artistName").takeIf { it.isNotBlank() } ?: return null
        return IdentifiedSong(
            title = track,
            artist = artist,
            album = first.optString("collectionName").takeIf { it.isNotBlank() },
            releaseDate = first.optString("releaseDate").take(10).takeIf { it.isNotBlank() },
            coverUrl = first.optString("artworkUrl100").takeIf { it.startsWith("http") },
            appleMusicUrl = first.optString("trackViewUrl").takeIf { it.startsWith("http") },
            sourceLabel = "Soundtrack Lookup",
        )
    }

    private fun extractWavClip16kMono(
        context: Context,
        mediaUrl: String,
        headers: Map<String, String>,
        startMs: Long,
        clipDurationMs: Long,
    ): ByteArray? {
        val extractor = MediaExtractor()
        var rangeSource: SongRangeSource? = null
        try {
            if (mediaUrl.startsWith("http", true)) {
                val len = probeLength(mediaUrl, headers)
                if (len > 0L) {
                    rangeSource = SongRangeSource(mediaUrl, headers, len)
                    extractor.setDataSource(rangeSource)
                } else {
                    extractor.setDataSource(context, Uri.parse(mediaUrl), headers)
                }
            } else {
                extractor.setDataSource(context, Uri.parse(mediaUrl), null)
            }

            var audioTrack = -1
            var fmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioTrack = i
                    fmt = f
                    break
                }
            }
            if (audioTrack < 0 || fmt == null) return null
            extractor.selectTrack(audioTrack)
            extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return null
            var sr = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            val pcmOut = ByteArrayOutputStream()
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(fmt, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                val endMs = startMs + clipDurationMs + 1_000L
                var doneIn = false
                var loops = 0
                val maxOutBytes = 16000 * 2 * (clipDurationMs / 1000L).toInt().coerceAtLeast(4)

                while (loops++ < 400 && pcmOut.size() < maxOutBytes) {
                    if (!doneIn) {
                        val inIdx = codec.dequeueInputBuffer(8_000L)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)
                            val read = if (buf != null) extractor.readSampleData(buf, 0) else -1
                            val ptsUs = extractor.sampleTime
                            if (read < 0 || ptsUs < 0L || ptsUs / 1000L > endMs) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                doneIn = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 8_000L)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val oFmt = codec.outputFormat
                        if (oFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sr = oFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (oFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = oFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else if (outIdx >= 0) {
                        val oBuf = codec.getOutputBuffer(outIdx)
                        if (oBuf != null && info.size > 0) {
                            oBuf.position(info.offset)
                            oBuf.limit(info.offset + info.size)
                            val sBuf = oBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalFrames = sBuf.remaining() / ch.coerceAtLeast(1)
                            val step = (sr / 16000.0).coerceAtLeast(1.0)
                            var posF = 0.0
                            while (posF.toInt() < totalFrames && pcmOut.size() < maxOutBytes) {
                                val fIdx = posF.toInt()
                                var monoSum = 0
                                for (c in 0 until ch.coerceAtLeast(1)) {
                                    monoSum += sBuf.get(fIdx * ch + c).toInt()
                                }
                                val sample = (monoSum / ch.coerceAtLeast(1)).coerceIn(-32768, 32767)
                                pcmOut.write(sample and 0xFF)
                                pcmOut.write((sample shr 8) and 0xFF)
                                posF += step
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            val pcm = pcmOut.toByteArray()
            if (pcm.size < 16000) return null
            return wrapPcmAsWav(pcm, sampleRate = 16000, channels = 1, bitsPerSample = 16)
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { extractor.release() }
            runCatching { rangeSource?.close() }
        }
    }

    internal fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun writeAscii(s: String) = s.forEach { out.write(it.code) }
        fun writeIntLe(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
        }
        fun writeShortLe(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
        }
        writeAscii("RIFF")
        writeIntLe(36 + pcm.size)
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeIntLe(16)
        writeShortLe(1)
        writeShortLe(channels)
        writeIntLe(sampleRate)
        writeIntLe(byteRate)
        writeShortLe(blockAlign)
        writeShortLe(bitsPerSample)
        writeAscii("data")
        writeIntLe(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }

    private fun probeLength(url: String, headers: Map<String, String>): Long {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Http.UA)
            .apply { Http.cleanRequestHeaders(headers).forEach { (k, v) -> header(k, v) } }
            .header("Range", "bytes=0-1")
            .get()
            .build()
        return runCatching {
            Http.playerClient.newCall(req).execute().use { res ->
                // Only a real 206 carries a trustworthy total in Content-Range,
                // and only a 200 carries the full length in Content-Length:
                // an error page's Content-Length (or a 206 with an unknown
                // total "bytes 0-1/*") must not masquerade as the file size.
                when {
                    res.code == 206 -> res.header("Content-Range")
                        ?.substringAfter('/', "")
                        ?.trim()
                        ?.toLongOrNull()
                        ?.takeIf { it > 0L }
                        ?: -1L
                    res.code == 200 -> res.header("Content-Length")
                        ?.toLongOrNull()
                        ?.takeIf { it > 0L }
                        ?: -1L
                    else -> -1L
                }
            }
        }.getOrDefault(-1L)
    }

    private class SongRangeSource(
        private val url: String,
        private val headers: Map<String, String>,
        private val totalSize: Long,
    ) : MediaDataSource() {
        private val blockSize = 256 * 1024
        // Bounded LRU like AutoSubSyncEngine's range cache (was an unbounded HashMap).
        private val cache = object : LinkedHashMap<Long, ByteArray>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>): Boolean = size > 18
        }

        override fun getSize(): Long = totalSize

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0L || position >= totalSize || size <= 0) return -1
            val toRead = min(size.toLong(), totalSize - position).toInt()
            if (toRead <= 0) return -1
            var copied = 0
            while (copied < toRead) {
                val cur = position + copied
                val bIdx = cur / blockSize
                val inOff = (cur % blockSize).toInt()
                val blk = cache.getOrPut(bIdx) {
                    val s = bIdx * blockSize
                    val e = min(totalSize - 1, s + blockSize - 1)
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", Http.UA)
                        .apply { Http.cleanRequestHeaders(headers).forEach { (k, v) -> header(k, v) } }
                        .header("Range", "bytes=$s-$e")
                        .get()
                        .build()
                    runCatching {
                        Http.playerClient.newCall(req).execute().use { r ->
                            // Only a validated 206 counts as this block; a Range-ignoring
                            // 200 would load the entire file and misalign every later block.
                            if (r.code != 206) {
                                null
                            } else {
                                val bodyBytes = r.body?.bytes()
                                val expected = (e - s + 1).toInt()
                                val contentRange = r.header("Content-Range")
                                if (bodyBytes != null && bodyBytes.size == expected &&
                                    (contentRange == null || contentRange.startsWith("bytes $s-"))) {
                                    bodyBytes
                                } else {
                                    null
                                }
                            }
                        }
                    }.getOrNull() ?: return if (copied > 0) copied else -1
                }
                if (inOff >= blk.size) break
                val take = min(toRead - copied, blk.size - inOff)
                System.arraycopy(blk, inOff, buffer, offset + copied, take)
                copied += take
            }
            return if (copied == 0) -1 else copied
        }

        override fun close() {
            synchronized(this) { cache.clear() }
        }
    }
}
