package com.dwip.flux

import com.dwip.flux.data.HlsAudioWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class HlsAudioWindowTest {

    private val mediaPlaylist = """
        #EXTM3U
        #EXT-X-VERSION:7
        #EXT-X-TARGETDURATION:6
        #EXT-X-MEDIA-SEQUENCE:10
        #EXT-X-MAP:URI="init.mp4"
        #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x000102030405060708090a0b0c0d0e0f
        #EXTINF:6.0,
        seg0.ts
        #EXTINF:6.0,
        seg1.ts
        #EXTINF:6.0,
        seg2.ts
        #EXTINF:6.0,
        seg3.ts
        #EXT-X-ENDLIST
    """.trimIndent()

    @Test
    fun `parses segments with timing key and map`() {
        val p = HlsAudioWindow.parse(mediaPlaylist, "https://cdn.example/hls/master.m3u8")
        assertTrue(!p.isMaster)
        assertEquals(4, p.segments.size)
        assertEquals("https://cdn.example/hls/seg0.ts", p.segments[0].uri)
        assertEquals(0L, p.segments[0].startMs)
        assertEquals(6_000L, p.segments[1].startMs)
        assertEquals(10L, p.segments[0].sequence)
        assertEquals("https://cdn.example/hls/init.mp4", p.segments[0].mapUri)
        assertEquals("AES-128", p.segments[0].key?.method)
        assertEquals("https://cdn.example/hls/key.bin", p.segments[0].key?.uri)
    }

    @Test
    fun `window indices cover the requested span`() {
        val p = HlsAudioWindow.parse(mediaPlaylist, "https://cdn.example/hls/master.m3u8")
        // 20s window starting at 5s: covers seg0 (0-6), seg1 (6-12), seg2
        // (12-18), seg3 (18-24) -> 4 segments, stops once 25s is reached.
        val idx = HlsAudioWindow.windowIndices(p.segments, startMs = 5_000, durationMs = 20_000)
        assertEquals(listOf(0, 1, 2, 3), idx)
        // Past the end clamps to the last segment.
        assertEquals(listOf(3), HlsAudioWindow.windowIndices(p.segments, startMs = 60_000, durationMs = 20_000))
    }

    @Test
    fun `master playlist exposes audio rendition`() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",URI="audio/en.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,AUDIO="aud"
            video/720.m3u8
        """.trimIndent()
        val p = HlsAudioWindow.parse(master, "https://cdn.example/hls/master.m3u8")
        assertTrue(p.isMaster)
        assertEquals("https://cdn.example/hls/audio/en.m3u8", p.audioRenditionUri)
        assertEquals("https://cdn.example/hls/audio/en.m3u8", p.preferredMediaPlaylistUri)
    }

    @Test
    fun `master playlist without audio rendition falls back to first muxed variant`() {
        val muxedMaster = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1800000
            720p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=900000
            480p/index.m3u8
        """.trimIndent()
        val p = HlsAudioWindow.parse(muxedMaster, "https://cdn.example/hls/master.m3u8")
        assertTrue(p.isMaster)
        assertNull(p.audioRenditionUri)
        assertEquals("https://cdn.example/hls/720p/index.m3u8", p.preferredMediaPlaylistUri)
        assertTrue(HlsAudioWindow.looksLikePlaylist("\uFEFF  #EXTM3U\n#EXTINF:6.0"))
    }

    @Test
    fun `aes128 decrypts with explicit iv and sequence iv`() {
        val key = ByteArray(16) { it.toByte() }
        val plaintext = "hello subtitle audio".toByteArray()
        val iv = ByteArray(16) { (15 - it).toByte() }
        val enc = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }.doFinal(plaintext)
        val ivHex = iv.joinToString("") { "%02x".format(it) }
        assertEquals(
            plaintext.toList(),
            HlsAudioWindow.decryptAes128(enc, key, ivHex, sequence = 42)?.toList(),
        )
        // Sequence-number IV for sequence 42 (big-endian in the last byte).
        val seqEnc = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            val seqIv = ByteArray(16) { i -> if (i == 15) 42 else 0 }
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(seqIv))
        }.doFinal(plaintext)
        assertEquals(
            plaintext.toList(),
            HlsAudioWindow.decryptAes128(seqEnc, key, null, sequence = 42)?.toList(),
        )
        assertNull(HlsAudioWindow.decryptAes128(enc, ByteArray(8), ivHex, 1))
    }

    @Test
    fun `attribute parser handles quoted values`() {
        val attrs = HlsAudioWindow.attrsOf("METHOD=AES-128,URI=\"https://x/y?a=1,2\",IV=0xAB")
        assertEquals("AES-128", attrs["METHOD"])
        assertEquals("https://x/y?a=1,2", attrs["URI"])
        assertEquals("0xAB", attrs["IV"])
    }
}
