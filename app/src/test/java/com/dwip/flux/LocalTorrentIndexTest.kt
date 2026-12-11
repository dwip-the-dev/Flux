package com.dwip.flux

import com.dwip.flux.data.LocalTorrentEntry
import com.dwip.flux.data.LocalTorrentIndex
import com.dwip.flux.data.MagnetParser
import com.dwip.flux.data.TorrentEntry
import com.dwip.flux.data.TorrentFileMeta
import com.dwip.flux.data.TorrentFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class LocalTorrentIndexTest {

    // ---------- helpers ----------

    private fun bstr(s: String): String = "${s.toByteArray(StandardCharsets.UTF_8).size}:$s"

    private fun bFile(length: Long, vararg pathParts: String): String {
        val pathEnc = pathParts.joinToString("") { bstr(it) }
        return "d${bstr("length")}i${length}e${bstr("path")}l${pathEnc}ee"
    }

    /** Returns (torrent bytes, raw info-dict slice string). */
    private fun multiFileTorrent(): Pair<ByteArray, String> {
        val announce = "udp://tracker.example:1337/announce"
        val files = listOf(
            bFile(2000, "MyMoviePack", "movie.mkv"),
            bFile(100, "MyMoviePack", "subtitles.srt"),
            bFile(3000, "MyMoviePack", "clip.mp4"),
        ).joinToString("")
        val info = "d" + bstr("files") + "l" + files + "e" +
            bstr("name") + bstr("MyMoviePack") +
            bstr("piece length") + "i262144e" +
            bstr("pieces") + bstr("p".repeat(20)) + "e"
        val torrent = "d" + bstr("announce") + bstr(announce) + bstr("info") + info + "e"
        return torrent.toByteArray(StandardCharsets.UTF_8) to info
    }

    private fun singleFileTorrent(length: Long = 12345, pieceLength: Long = 16384): ByteArray {
        val info = "d" + bstr("length") + "i${length}e" +
            bstr("name") + bstr("single.mkv") +
            bstr("piece length") + "i${pieceLength}e" +
            bstr("pieces") + bstr("p".repeat(20)) + "e"
        val torrent = "d" + bstr("info") + info + "e"
        return torrent.toByteArray(StandardCharsets.UTF_8)
    }

    private fun sha1Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun entry(
        hash: String,
        name: String?,
        addedAtMs: Long = 0L,
        size: Long? = null,
        source: String = "magnet",
        magnet: String = "magnet:?xt=urn:btih:$hash",
    ) = LocalTorrentEntry(hash, magnet, name, size, addedAtMs, source)

    // ---------- MagnetParser.parseMagnet ----------

    @Test
    fun `parseMagnet hex hash with dn and deduped trackers (uppercase scheme)`() {
        val uri = "MAGNET:?xt=urn:btih:ABCDEF0123456789ABCDEF0123456789ABCDEF01" +
            "&dn=My%20Movie%202024" +
            "&tr=udp%3A%2F%2Ftracker.one%3A6969%2Fannounce" +
            "&tr=https%3A%2F%2Ftracker.two%2Fannounce" +
            "&tr=udp%3A%2F%2Ftracker.one%3A6969%2Fannounce"
        val parsed = MagnetParser.parseMagnet(uri)
        assertEquals("abcdef0123456789abcdef0123456789abcdef01", parsed?.infoHash)
        assertEquals("My Movie 2024", parsed?.displayName)
        assertEquals(
            listOf("udp://tracker.one:6969/announce", "https://tracker.two/announce"),
            parsed?.trackers,
        )
        assertEquals(uri, parsed?.raw)
    }

    @Test
    fun `parseMagnet base32 hashes convert to hex`() {
        // 20 zero bytes -> base32 of 32 'A's -> 40 '0's hex.
        val zeros = MagnetParser.parseMagnet("magnet:?xt=urn:btih:" + "A".repeat(32))
        assertEquals("0".repeat(40), zeros?.infoHash)

        // bytes 0x00..0x13 -> known RFC4648 base32 vector (lowercase input also accepted).
        val range = MagnetParser.parseMagnet("magnet:?xt=urn:btih:aaaqeayeau" + "daocajbifqydiob4ibceqt")
        assertEquals("000102030405060708090a0b0c0d0e0f10111213", range?.infoHash)

        // 20 bytes of 0xFF -> 32 '7's -> 40 'f's hex.
        val ff = MagnetParser.parseMagnet("magnet:?xt=urn:btih:" + "7".repeat(32))
        assertEquals("f".repeat(40), ff?.infoHash)
    }

    @Test
    fun `parseMagnet missing or invalid btih returns null`() {
        assertNull(MagnetParser.parseMagnet(null))
        assertNull(MagnetParser.parseMagnet(""))
        assertNull(MagnetParser.parseMagnet("not a magnet"))
        assertNull(MagnetParser.parseMagnet("magnet:xt=urn:btih:" + "a".repeat(40))) // no '?'
        assertNull(MagnetParser.parseMagnet("https://example.com/?xt=urn:btih:" + "a".repeat(40)))
        assertNull(MagnetParser.parseMagnet("magnet:?dn=Only%20Name&tr=udp%3A%2F%2Fx.example"))
        assertNull(MagnetParser.parseMagnet("magnet:?xt=urn:btih:abc123")) // too short
        assertNull(MagnetParser.parseMagnet("magnet:?xt=urn:btih:" + "g".repeat(40))) // 40 non-hex
        assertNull(MagnetParser.parseMagnet("magnet:?xt=urn:btih:" + "A".repeat(31) + "0")) // '0' not base32
        assertNull(MagnetParser.parseMagnet("magnet:?xt=urn:sha1:" + "a".repeat(40)))
    }

    @Test
    fun `parseMagnet caps trackers at 50`() {
        val params = (0 until 55).joinToString("&") { "tr=https://t$it.example/announce" }
        val parsed = MagnetParser.parseMagnet("magnet:?xt=urn:btih:" + "b".repeat(40) + "&" + params)
        assertEquals(50, parsed?.trackers?.size)
        assertEquals("https://t0.example/announce", parsed?.trackers?.first())
        assertEquals("https://t49.example/announce", parsed?.trackers?.last())
    }

    @Test
    fun `buildMagnet normalizes hash and round-trips through parseMagnet`() {
        val uri = MagnetParser.buildMagnet(
            "ABCDEF0123456789ABCDEF0123456789ABCDEF01",
            "My Movie",
            listOf("udp://tracker.one:6969/announce"),
        )
        assertTrue(uri.startsWith("magnet:?xt=urn:btih:abcdef0123456789abcdef0123456789abcdef01"))
        assertTrue(uri.contains("&dn=My+Movie"))
        assertTrue(uri.contains("tracker.one"))
        val parsed = MagnetParser.parseMagnet(uri)
        assertEquals("abcdef0123456789abcdef0123456789abcdef01", parsed?.infoHash)
        assertEquals("My Movie", parsed?.displayName)

        // Base32 input is normalized to hex40.
        val fromBase32 = MagnetParser.buildMagnet("A".repeat(32), null, emptyList())
        assertTrue(fromBase32.startsWith("magnet:?xt=urn:btih:" + "0".repeat(40)))

        assertEquals("", MagnetParser.buildMagnet("not-a-hash", null, emptyList()))
        assertEquals("", MagnetParser.buildMagnet("abc123", null, emptyList()))
    }

    // ---------- TorrentFileParser ----------

    @Test
    fun `parse multi-file torrent gives name files offsets announce and piece length`() {
        val (bytes, _) = multiFileTorrent()
        val meta = TorrentFileParser.parse(bytes)
        assertEquals("MyMoviePack", meta?.name)
        assertEquals("udp://tracker.example:1337/announce", meta?.announce)
        assertEquals(262144L, meta?.pieceLength)
        assertEquals(3, meta?.files?.size)
        assertEquals(TorrentEntry("MyMoviePack/movie.mkv", 2000L, 0L), meta?.files?.get(0))
        assertEquals(TorrentEntry("MyMoviePack/subtitles.srt", 100L, 2000L), meta?.files?.get(1))
        assertEquals(TorrentEntry("MyMoviePack/clip.mp4", 3000L, 2100L), meta?.files?.get(2))
    }

    @Test
    fun `infoHashHex is SHA-1 of the exact constructed info slice`() {
        val (bytes, infoSlice) = multiFileTorrent()
        val expected = sha1Hex(infoSlice.toByteArray(StandardCharsets.UTF_8))
        assertEquals(expected, TorrentFileParser.infoHashHex(bytes))

        val slice = TorrentFileParser.infoSlice(bytes)
        assertEquals(infoSlice, String(bytes, slice!!.first, slice.second - slice.first, StandardCharsets.UTF_8))
    }

    @Test
    fun `parse single-file torrent gives one entry named after info name`() {
        val meta = TorrentFileParser.parse(singleFileTorrent())
        assertEquals("single.mkv", meta?.name)
        assertEquals(null, meta?.announce)
        assertEquals(16384L, meta?.pieceLength)
        assertEquals(listOf(TorrentEntry("single.mkv", 12345L, 0L)), meta?.files)
        assertEquals(meta?.files?.single(), TorrentFileParser.largestVideoFile(meta!!))
    }

    @Test
    fun `largestVideoFile picks largest video file, else largest file overall`() {
        val (bytes, _) = multiFileTorrent()
        val meta = TorrentFileParser.parse(bytes)!!
        assertEquals(TorrentEntry("MyMoviePack/clip.mp4", 3000L, 2100L), TorrentFileParser.largestVideoFile(meta))

        val textOnly = TorrentFileMeta(
            name = "texts",
            files = listOf(
                TorrentEntry("a.txt", 10L, 0L),
                TorrentEntry("b.txt", 999L, 10L),
                TorrentEntry("c.txt", 50L, 1009L),
            ),
            pieceLength = 16384L,
            announce = null,
        )
        assertEquals(TorrentEntry("b.txt", 999L, 10L), TorrentFileParser.largestVideoFile(textOnly))
        assertNull(TorrentFileParser.largestVideoFile(textOnly.copy(files = emptyList())))
    }

    @Test
    fun `parse malformed truncated and negative inputs returns null`() {
        val (bytes, _) = multiFileTorrent()
        assertNull(TorrentFileParser.parse(bytes.copyOf(bytes.size - 3))) // truncated
        assertNull(TorrentFileParser.parse(ByteArray(0)))
        assertNull(TorrentFileParser.parse("not bencode".toByteArray(StandardCharsets.UTF_8)))
        assertNull(TorrentFileParser.parse(singleFileTorrent(length = -5))) // negative file length
        assertNull(TorrentFileParser.parse(singleFileTorrent(pieceLength = -1))) // negative piece length
        // Missing info dict.
        val noInfo = ("d" + bstr("announce") + bstr("udp://x.example/announce") + "e").toByteArray(StandardCharsets.UTF_8)
        assertNull(TorrentFileParser.parse(noInfo))
        assertNull(TorrentFileParser.infoHashHex(bytes.copyOf(bytes.size - 3)))
    }

    // ---------- LocalTorrentIndex library ----------

    @Test
    fun `addMagnet prepends dedupes by hash and ignores invalid magnets`() {
        val magnetA = "magnet:?xt=urn:btih:" + "a".repeat(40) + "&dn=Alpha"
        val magnetB = "magnet:?xt=urn:btih:" + "B".repeat(40) + "&dn=Beta"

        var entries = LocalTorrentIndex.addMagnet(emptyList(), magnetA, 100L)
        assertEquals(1, entries.size)
        assertEquals("a".repeat(40), entries[0].infoHash)
        assertEquals(magnetA, entries[0].magnetUri)
        assertEquals("Alpha", entries[0].displayName)
        assertNull(entries[0].sizeBytes)
        assertEquals(100L, entries[0].addedAtMs)
        assertEquals("magnet", entries[0].source)

        entries = LocalTorrentIndex.addMagnet(entries, magnetB, 200L)
        assertEquals(listOf("b".repeat(40), "a".repeat(40)), entries.map { it.infoHash })

        // Same hash again (different case/name/time): existing entry wins untouched.
        val dupe = LocalTorrentIndex.addMagnet(entries, "magnet:?xt=urn:btih:" + "A".repeat(40) + "&dn=Changed", 300L)
        assertEquals(entries, dupe)

        // Invalid magnet: unchanged.
        assertEquals(entries, LocalTorrentIndex.addMagnet(entries, "garbage", 400L))
    }

    @Test
    fun `addTorrentFile builds magnet dedupes and stores summed size`() {
        val (bytes, _) = multiFileTorrent()
        val meta = TorrentFileParser.parse(bytes)!!
        val hash = "0123456789ABCDEF0123456789ABCDEF01234567"

        val entries = LocalTorrentIndex.addTorrentFile(emptyList(), meta, hash, 500L)
        assertEquals(1, entries.size)
        val e = entries[0]
        assertEquals(hash.lowercase(), e.infoHash)
        assertEquals("MyMoviePack", e.displayName)
        assertEquals(5100L, e.sizeBytes)
        assertEquals(500L, e.addedAtMs)
        assertEquals("torrent-file", e.source)
        assertTrue(e.magnetUri.startsWith("magnet:?xt=urn:btih:" + hash.lowercase()))
        assertTrue(e.magnetUri.contains("tracker.example"))
        assertEquals(hash.lowercase(), MagnetParser.parseMagnet(e.magnetUri)?.infoHash)

        // Duplicate torrent-file add: existing wins.
        assertEquals(entries, LocalTorrentIndex.addTorrentFile(entries, meta, hash.lowercase(), 600L))
        // Invalid hash: unchanged.
        assertEquals(entries, LocalTorrentIndex.addTorrentFile(entries, meta, "nope", 700L))

        // Cross-source dedupe: magnet entry with same hash wins over torrent-file add.
        val fromMagnet = LocalTorrentIndex.addMagnet(emptyList(), "magnet:?xt=urn:btih:" + hash.lowercase(), 100L)
        val cross = LocalTorrentIndex.addTorrentFile(fromMagnet, meta, hash, 800L)
        assertEquals(1, cross.size)
        assertEquals("magnet", cross[0].source)
    }

    @Test
    fun `library caps at 500 dropping oldest tail`() {
        var entries: List<LocalTorrentEntry> = emptyList()
        for (i in 0 until 505) {
            val hash = String.format("%040x", i)
            entries = LocalTorrentIndex.addMagnet(entries, "magnet:?xt=urn:btih:$hash&dn=Title$i", i.toLong())
        }
        assertEquals(500, entries.size)
        assertEquals(String.format("%040x", 504), entries.first().infoHash)
        assertEquals(String.format("%040x", 5), entries.last().infoHash)
        assertTrue(entries.none { it.infoHash == String.format("%040x", 0) })
    }

    @Test
    fun `search requires all tokens case-insensitively and preserves order`() {
        val entries = listOf(
            entry("a".repeat(40), "The Dark Knight 2008", addedAtMs = 30L),
            entry("b".repeat(40), "Dark Waters", addedAtMs = 10L),
            entry("c".repeat(40), "Bright Star", addedAtMs = 20L),
            entry("d".repeat(40), null, addedAtMs = 40L),
        )
        assertEquals(entries, LocalTorrentIndex.search(entries, ""))
        assertEquals(entries, LocalTorrentIndex.search(entries, "   "))
        assertEquals(listOf(entries[0], entries[1]), LocalTorrentIndex.search(entries, "dark"))
        assertEquals(listOf(entries[0]), LocalTorrentIndex.search(entries, "DARK   knight"))
        assertEquals(emptyList<LocalTorrentEntry>(), LocalTorrentIndex.search(entries, "dark missing"))
        assertEquals(emptyList<LocalTorrentEntry>(), LocalTorrentIndex.search(entries, "bright knight"))
    }

    @Test
    fun `serialize-deserialize round-trips including nulls`() {
        val entries = listOf(
            entry("a".repeat(40), "Some Movie (2024)", addedAtMs = 1700000000000L, size = 1234567890123L, source = "torrent-file"),
            entry("b".repeat(40), null, addedAtMs = 5L, size = null, source = "magnet", magnet = "magnet:?xt=urn:btih:" + "b".repeat(40)),
        )
        val raw = LocalTorrentIndex.serialize(entries)
        assertTrue(raw.contains("\"h\""))
        assertTrue(raw.contains("\"m\""))
        assertTrue(raw.contains("\"src\""))
        assertTrue(!raw.contains("infoHash"))
        assertEquals(entries, LocalTorrentIndex.deserialize(raw))

        assertEquals("[]", LocalTorrentIndex.serialize(emptyList()))
        assertEquals(emptyList<LocalTorrentEntry>(), LocalTorrentIndex.deserialize("[]"))
    }

    @Test
    fun `deserialize tolerates junk top-level and per-element`() {
        assertEquals(emptyList<LocalTorrentEntry>(), LocalTorrentIndex.deserialize(null))
        assertEquals(emptyList<LocalTorrentEntry>(), LocalTorrentIndex.deserialize(""))
        assertEquals(emptyList<LocalTorrentEntry>(), LocalTorrentIndex.deserialize("not json"))
        assertEquals(emptyList<LocalTorrentEntry>(), LocalTorrentIndex.deserialize("{}"))
        assertEquals(emptyList<LocalTorrentEntry>(), LocalTorrentIndex.deserialize("[{bad}]"))

        val raw = """
            [
              {"h":"abc123","m":"magnet:?xt=urn:btih:abc","n":"Ok Movie","s":123,"a":42,"src":"magnet"},
              {"bad":1},
              42,
              {"h":"","m":"magnet:?x"},
              {"h":"def456","m":"magnet:?xt=urn:btih:def"}
            ]
        """.trimIndent()
        val out = LocalTorrentIndex.deserialize(raw)
        assertEquals(2, out.size)
        assertEquals(LocalTorrentEntry("abc123", "magnet:?xt=urn:btih:abc", "Ok Movie", 123L, 42L, "magnet"), out[0])
        assertEquals(LocalTorrentEntry("def456", "magnet:?xt=urn:btih:def", null, null, 0L, "magnet"), out[1])
    }
}
