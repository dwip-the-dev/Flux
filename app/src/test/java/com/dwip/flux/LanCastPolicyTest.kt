package com.dwip.flux

import com.dwip.flux.data.SubtitleTextDecoder
import com.dwip.flux.data.subtitleSampleToText
import com.dwip.flux.data.TsSegmentWriter
import com.dwip.flux.ui.HlsPlaylistRewriter
import com.dwip.flux.ui.LanCastPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the Play-on-PC (LAN cast) pure decisions:
 *  - which streams a PC browser can play at all (v1: MP4/WebM/HLS only);
 *  - the phone-audio sync loop's actions (PC page is master);
 *  - HLS playlist rewriting for the phone-hosted proxy (relative segment
 *    and key URIs resolved against the playlist URL, indexed locally).
 */
class LanCastPolicyTest {

    @Test
    fun `browser-playable matrix`() {
        assertTrue(LanCastPolicy.isBrowserPlayable("https://cdn.test/movie.mp4", isHls = false))
        assertTrue(LanCastPolicy.isBrowserPlayable("https://cdn.test/movie.MP4?token=abc", isHls = false))
        assertTrue(LanCastPolicy.isBrowserPlayable("https://cdn.test/movie.webm#t=10", isHls = false))
        assertTrue(LanCastPolicy.isBrowserPlayable("https://cdn.test/movie.mov", isHls = false))
        assertTrue(LanCastPolicy.isBrowserPlayable("https://cdn.test/movie.m4v", isHls = false))
        assertTrue(LanCastPolicy.isBrowserPlayable("https://cdn.test/master.m3u8", isHls = false))
        assertTrue(LanCastPolicy.isBrowserPlayable("https://cdn.test/stream", isHls = true))
        assertFalse(LanCastPolicy.isBrowserPlayable("https://cdn.test/movie.mkv", isHls = false))
        assertFalse(LanCastPolicy.isBrowserPlayable("https://cdn.test/movie.avi?next=.mp4", isHls = false))
        assertFalse(LanCastPolicy.isBrowserPlayable("http://127.0.0.1:12345/stream.mkv", isHls = false))
        assertFalse(LanCastPolicy.isBrowserPlayable("", isHls = false))
    }

    @Test
    fun `needsTranscode covers torrent loopback and direct files`() {
        // Torrent-served MP4 plays directly in the browser via proxy...
        assertFalse(LanCastPolicy.needsTranscode("http://127.0.0.1:54321/abc/file.mp4", isHls = false))
        // ...torrent MKV (and every other non-browser container) transcodes.
        assertTrue(LanCastPolicy.needsTranscode("http://127.0.0.1:54321/abc/file.mkv", isHls = false))
        assertTrue(LanCastPolicy.needsTranscode("https://cdn.test/movie.avi", isHls = false))
        assertTrue(LanCastPolicy.needsTranscode("https://cdn.test/movie.hevc.mkv?token=x", isHls = false))
        assertFalse(LanCastPolicy.needsTranscode("https://cdn.test/movie.mp4?token=x", isHls = false))
        assertFalse(LanCastPolicy.needsTranscode("https://cdn.test/anything", isHls = true))
    }

    @Test
    fun `looksHls honors the flag and the manifest extension`() {
        assertTrue(LanCastPolicy.looksHls("https://cdn.test/live", isHls = true))
        assertTrue(LanCastPolicy.looksHls("https://cdn.test/master.m3u8?sig=1", isHls = false))
        assertFalse(LanCastPolicy.looksHls("https://cdn.test/movie.mp4", isHls = false))
        assertFalse(LanCastPolicy.looksHls("https://cdn.test/movie.mkv", isHls = false))
    }

    @Test
    fun `pickAudioIndex matches canonical language, else first`() {
        val langs = listOf("es", "eng", "hin")
        assertEquals(1, LanCastPolicy.pickAudioIndex(langs, "en"))
        assertEquals(1, LanCastPolicy.pickAudioIndex(langs, "English"))
        assertEquals(2, LanCastPolicy.pickAudioIndex(langs, "hi"))
        assertEquals(0, LanCastPolicy.pickAudioIndex(langs, "fr"))
        assertEquals(0, LanCastPolicy.pickAudioIndex(langs, null))
        assertEquals(0, LanCastPolicy.pickAudioIndex(langs, ""))
        assertEquals(-1, LanCastPolicy.pickAudioIndex(emptyList(), "en"))
        assertEquals(1, LanCastPolicy.pickAudioIndex(listOf(null, "en"), "en"))
    }

    @Test
    fun `playlist rewrite indexes segments and resolves relatives`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXT-X-MEDIA-SEQUENCE:0
            #EXTINF:10.0,
            seg0.ts
            #EXTINF:10.0,
            https://other.test/abs/seg1.ts?x=1
            #EXTINF:10.0,
            /rooted/seg2.ts
        """.trimIndent()
        val (rewritten, playlistUrls, urls) = HlsPlaylistRewriter.rewrite(
            playlistText = playlist,
            playlistUrl = "https://cdn.test/hls/media/index.m3u8?token=z",
            token = "tok123",
        )
        assertEquals(emptyList<String>(), playlistUrls)
        assertEquals(
            listOf(
                "https://cdn.test/hls/media/seg0.ts?x=1".replace("?x=1", ""),
                "https://other.test/abs/seg1.ts?x=1",
                "https://cdn.test/rooted/seg2.ts",
            ),
            urls,
        )
        val lines = rewritten.lines()
        assertTrue(lines.contains("/seg/0?t=tok123"))
        assertTrue(lines.contains("/seg/1?t=tok123"))
        assertTrue(lines.contains("/seg/2?t=tok123"))
        assertTrue(lines.contains("#EXT-X-TARGETDURATION:10"))
        assertFalse(rewritten.contains("seg0.ts\n"))
    }

    @Test
    fun `playlist rewrite covers key and map URIs`() {
        val playlist = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x1234
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:9.0,
            s0.ts
        """.trimIndent()
        val (rewritten, playlistUrls, urls) = HlsPlaylistRewriter.rewrite(
            playlist,
            "https://cdn.test/hls/media.m3u8",
            "tok123",
        )
        assertEquals(emptyList<String>(), playlistUrls)
        assertEquals(3, urls.size)
        assertEquals("https://cdn.test/hls/key.bin", urls[0])
        assertEquals("https://cdn.test/hls/init.mp4", urls[1])
        assertEquals("https://cdn.test/hls/s0.ts", urls[2])
        assertTrue(rewritten.contains("URI=\"/seg/0?t=tok123\""))
        assertTrue(rewritten.contains("URI=\"/seg/1?t=tok123\""))
        assertTrue(rewritten.contains("/seg/2?t=tok123"))
    }

    @Test
    fun `master rendition URIs rewrite through the nested playlist route`() {
        // Separate audio/subtitle renditions carry their playlist URI in an
        // #EXT-X-MEDIA attribute (not a bare URI line). Leaving it untouched
        // makes the browser request it from the phone server origin (404 ->
        // black video / endless buffering), so it must route via /hls/v too.
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="English",DEFAULT=YES,URI="audio_english.m3u8?cdn=e1"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",LANGUAGE="en",URI="subtitles_en.m3u8?cdn=e1"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,AUDIO="audio"
            video.m3u8
        """.trimIndent()
        val (rewritten, urls, segmentUrls) = HlsPlaylistRewriter.rewrite(
            master,
            "https://cdn.test/hls/master.m3u8?cdn=e1",
            "tok",
            uriPrefix = "/hls/v",
            bareLinesArePlaylists = true,
        )
        assertEquals(emptyList<String>(), segmentUrls)
        assertEquals(
            listOf(
                "https://cdn.test/hls/audio_english.m3u8?cdn=e1",
                "https://cdn.test/hls/subtitles_en.m3u8?cdn=e1",
                "https://cdn.test/hls/video.m3u8",
            ),
            urls,
        )
        assertTrue(rewritten.contains("URI=\"/hls/v/0?t=tok\""))
        assertTrue(rewritten.contains("URI=\"/hls/v/1?t=tok\""))
        assertTrue(rewritten.contains("/hls/v/2?t=tok"))
        assertFalse(rewritten.contains("audio_english.m3u8?cdn=e1\""))
    }

    @Test
    fun `session key URIs stay on the segment route in master playlists`() {
        // #EXT-X-SESSION-KEY carries key BYTES, not a playlist: routing it
        // through /hls/v would serve a rewritten playlist where hls.js
        // expects key material and decryption fails. Variants/renditions
        // keep the nested-playlist prefix; keys/init segments use /seg.
        val master = """
            #EXTM3U
            #EXT-X-SESSION-KEY:METHOD=AES-128,URI="key.bin"
            #EXT-X-STREAM-INF:BANDWIDTH=800000
            video.m3u8
        """.trimIndent()
        val (rewritten, playlistUrls, segmentUrls) = HlsPlaylistRewriter.rewrite(
            master,
            "https://cdn.test/hls/master.m3u8",
            "tok",
            uriPrefix = "/hls/v",
            segmentPrefix = "/seg/0",
            bareLinesArePlaylists = true,
        )
        // Keys and variant playlists live in separate index spaces, so a
        // variant-0 fetch can never overwrite the session-key list.
        assertEquals(listOf("https://cdn.test/hls/video.m3u8"), playlistUrls)
        assertEquals(listOf("https://cdn.test/hls/key.bin"), segmentUrls)
        assertTrue(rewritten.contains("URI=\"/seg/0/0?t=tok\""))
        assertTrue(rewritten.contains("/hls/v/0?t=tok"))
    }

    @Test
    fun `variant-scoped segment prefix is honored`() {
        // Per-variant prefixes keep segment indices unambiguous when the
        // player switches quality: variant 2's segments live under /seg/2/.
        val playlist = "#EXTM3U\n#EXTINF:9.0,\na.ts\n#EXTINF:9.0,\nb.ts\n"
        val (rewritten, playlistUrls, urls) = HlsPlaylistRewriter.rewrite(
            playlist,
            "https://cdn.test/v2.m3u8",
            "tok",
            uriPrefix = "/seg/2",
        )
        assertEquals(emptyList<String>(), playlistUrls)
        assertEquals(listOf("https://cdn.test/a.ts", "https://cdn.test/b.ts"), urls)
        assertTrue(rewritten.contains("/seg/2/0?t=tok"))
        assertTrue(rewritten.contains("/seg/2/1?t=tok"))
    }

    @Test
    fun `master playlist variants rewrite to nested playlist refs, not segments`() {
        // A master playlist's URI lines are media playlists: they must go
        // through the nested /hls/v route so their own segment lines are
        // rewritten before serving (proxying a variant playlist as-is
        // leaves its segment URLs pointing at the origin, unreachable
        // from the PC through the phone server).
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000
            https://cdn.test/hls/high.m3u8?sig=1
        """.trimIndent()
        val (rewritten, urls, segmentUrls) = HlsPlaylistRewriter.rewrite(
            master,
            "https://cdn.test/hls/master.m3u8",
            "tok",
            uriPrefix = "/hls/v",
            bareLinesArePlaylists = true,
        )
        assertEquals(emptyList<String>(), segmentUrls)
        assertEquals(
            listOf("https://cdn.test/hls/low/index.m3u8", "https://cdn.test/hls/high.m3u8?sig=1"),
            urls,
        )
        assertTrue(rewritten.contains("/hls/v/0?t=tok"))
        assertTrue(rewritten.contains("/hls/v/1?t=tok"))
        assertFalse(rewritten.contains("low/index.m3u8"))
    }

    @Test
    fun `ts writer emits sync-byte segments with recorded durations`() {
        val dir = java.nio.file.Files.createTempDirectory("tsw").toFile()
        val writer = TsSegmentWriter(dir, hasAudio = false, audioStreamType = 0)
        val frame = byteArrayOf(0, 0, 0, 1, 0x67, 1, 2, 3)
        writer.writeVideoSample(frame, 0L, isKeyFrame = true)
        writer.writeVideoSample(frame, 1_000_000L, isKeyFrame = false)
        writer.finish()
        val seg = java.io.File(dir, "seg_00000.ts")
        assertTrue(seg.exists())
        val bytes = seg.readBytes()
        assertTrue(bytes.isNotEmpty())
        assertEquals(0x47, bytes[0].toInt() and 0xFF)
        assertEquals(0, bytes.size % 188)
        assertEquals(listOf(1.0), writer.segmentDurations())
        assertTrue(writer.isFinished())
    }

    @Test
    fun `ts writer rotates segments on keyframes after six seconds`() {
        val dir = java.nio.file.Files.createTempDirectory("tsw2").toFile()
        val writer = TsSegmentWriter(dir, hasAudio = false, audioStreamType = 0)
        val frame = byteArrayOf(0, 0, 0, 1, 0x65, 9, 9)
        writer.writeVideoSample(frame, 0L, isKeyFrame = true)
        writer.writeVideoSample(frame, 7_000_000L, isKeyFrame = true)
        writer.writeVideoSample(frame, 8_000_000L, isKeyFrame = false)
        writer.finish()
        assertEquals(listOf(7.0, 1.0), writer.segmentDurations())
        assertTrue(java.io.File(dir, "seg_00000.ts").exists())
        assertTrue(java.io.File(dir, "seg_00001.ts").exists())
        assertTrue(writer.isFinished())
    }

    @Test
    fun `ts writer handles B-frame decode order without losing duration`() {
        val dir = java.nio.file.Files.createTempDirectory("tsw4").toFile()
        val writer = TsSegmentWriter(dir, hasAudio = false, audioStreamType = 0)
        val frame = byteArrayOf(0, 0, 0, 1, 0x41, 7, 7)
        // Decode order with B-frame reordering at 1fps: I0 P2 B1 P4 B3 …
        val decodeOrderPts = listOf(0L, 2L, 1L, 4L, 3L, 6L, 5L, 8L, 7L, 10L, 9L, 12L, 11L)
        decodeOrderPts.forEachIndexed { i, ptsSec ->
            writer.writeVideoSample(frame, ptsSec * 1_000_000L, isKeyFrame = i == 0)
        }
        writer.finish()
        assertEquals(listOf(12.0), writer.segmentDurations())
        val bytes = java.io.File(dir, "seg_00000.ts").readBytes()
        assertEquals(0, bytes.size % 188)
        // Every packet in the segment must carry a valid sync byte.
        var off = 0
        while (off < bytes.size) {
            assertEquals(0x47, bytes[off].toInt() and 0xFF)
            off += 188
        }
    }

    @Test
    fun `ts writer prune keeps a twenty second retention window`() {
        val dir = java.nio.file.Files.createTempDirectory("tsw3").toFile()
        val writer = TsSegmentWriter(dir, hasAudio = false, audioStreamType = 0)
        val frame = byteArrayOf(0, 0, 0, 1, 0x65, 9, 9)
        // 15 segments of 2s each (keyframe rotation), media time 0..30s.
        for (s in 0 until 15) {
            writer.writeVideoSample(frame, s * 2_000_000L, isKeyFrame = true)
        }
        writer.writeVideoSample(frame, 30_000_000L, isKeyFrame = false)
        writer.finish()
        assertEquals(15, writer.segmentDurations().size)
        assertEquals(0, writer.baseIndex())
        // Playhead at 30s: prune everything ending at or before 10s.
        writer.pruneBefore(10_000_000L)
        assertEquals(5, writer.baseIndex())
        assertEquals(10, writer.segmentDurations().size)
        assertFalse(java.io.File(dir, "seg_00000.ts").exists())
        assertTrue(java.io.File(dir, "seg_00005.ts").exists())
        assertTrue(java.io.File(dir, "seg_00014.ts").exists())
    }

    @Test
    fun `subtitle decoder falls back to windows-1252 for latin1 bytes`() {
        val latin1 = "1\n00:00:01,000 --> 00:00:02,000\nCafé über\n"
            .toByteArray(java.nio.charset.Charset.forName("windows-1252"))
        assertTrue(SubtitleTextDecoder.decode(latin1).contains("Café über"))
        val utf8 = "1\n00:00:01,000 --> 00:00:02,000\nCafé\n".toByteArray(Charsets.UTF_8)
        assertTrue(SubtitleTextDecoder.decode(utf8).contains("Café"))
    }

    @Test
    fun `embedded subtitle samples convert ASS dialogue to plain text`() {
        val ass = "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\\an8}Hello {\\i1}world{\\i0}\\Nnext line"
        assertEquals("Hello world next line", subtitleSampleToText(ass.toByteArray(Charsets.UTF_8)))
        val srtSample = "Plain cue text"
        assertEquals("Plain cue text", subtitleSampleToText(srtSample.toByteArray(Charsets.UTF_8)))
        assertEquals("", subtitleSampleToText(ByteArray(0)))
    }
}
