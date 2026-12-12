package com.dwip.flux

import com.dwip.flux.data.DebridResolver
import com.dwip.flux.data.DownloadService
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Round-2 hardening: download filename traversal/collisions, resume-size
 * completeness, magnet tracker decoding, and debrid parser fuzz (non-finite /
 * overflowing numerics, negative sizes, score overflow, padded URLs,
 * failure envelopes).
 */
class DownloadDebridRound2Test {

    // ------------------------------------------------------------ Filenames

    @Test
    fun `safe filename cannot traverse via separators or dot segments`() {
        val evilTitles = listOf(
            "../../etc/passwd",
            "..\\..\\evil",
            "a/b/c",
            "..",
            ".",
            "Movie/../Two",
            "/absolute/path",
        )
        for (title in evilTitles) {
            val name = DownloadService.buildSafeFilename(title, "1080p", "https://cdn.example/x.mkv")
            assertFalse("title=$title name=$name", name.contains('/'))
            assertFalse("title=$title name=$name", name.contains('\\'))
            assertFalse(name, name == "." || name == "..")
            val resolved = File("/tmp/flux-dl", name).canonicalFile
            assertEquals("title=$title", "/tmp/flux-dl", resolved.parent)
        }
        // Quality is attacker-controlled addon text too: separators are stripped.
        val byQuality = DownloadService.buildSafeFilename("Movie", "../../etc", "https://cdn.example/x.mkv")
        assertFalse(byQuality, byQuality.contains('/') || byQuality.contains('\\'))
    }

    @Test
    fun `safe filename caps quality so the name stays under provider limits`() {
        val name = DownloadService.buildSafeFilename("T", "A".repeat(300), "https://cdn.example/x.mkv")
        assertTrue("length=${name.length} name=$name", name.length <= 22)
        assertTrue(name.endsWith(".mkv"))
    }

    @Test
    fun `non-clobbering file resolution never truncates another download`() {
        val dir = Files.createTempDirectory("flux-dl").toFile()
        File(dir, "Movie_1080p.mkv").writeText("first")
        assertEquals(
            File(dir, "Movie_1080p (1).mkv"),
            DownloadService.resolveNonClobberingFile(dir, "Movie_1080p.mkv"),
        )
        File(dir, "Movie_1080p (1).mkv").writeText("second")
        assertEquals(
            File(dir, "Movie_1080p (2).mkv"),
            DownloadService.resolveNonClobberingFile(dir, "Movie_1080p.mkv"),
        )
        // An empty leftover (crashed create) is reused, not skipped forever.
        assertTrue(File(dir, "Empty.mkv").createNewFile())
        assertEquals(File(dir, "Empty.mkv"), DownloadService.resolveNonClobberingFile(dir, "Empty.mkv"))
        // No extension-carrying name still gets a suffix.
        File(dir, "NoExt").writeText("x")
        assertEquals(File(dir, "NoExt (1)"), DownloadService.resolveNonClobberingFile(dir, "NoExt"))
    }

    // ------------------------------------------------------------ Resume math

    @Test
    fun `incomplete download covers both short and over-long EOF`() {
        assertTrue(DownloadService.isDownloadIncomplete(500L, 1000L))
        assertFalse(DownloadService.isDownloadIncomplete(1000L, 1000L))
        assertTrue(DownloadService.isDownloadIncomplete(1001L, 1000L))
        // Unknown total (no Content-Length / Content-Range): EOF completes.
        assertFalse(DownloadService.isDownloadIncomplete(12345L, 0L))
        assertFalse(DownloadService.isDownloadIncomplete(0L, 0L))
    }

    // ------------------------------------------------------------ Magnet trackers

    @Test
    fun `magnet trackers decode encoded separators and drop malformed values`() {
        val magnet = "magnet:?xt=urn:btih:abc&dn=Some%20Movie" +
            "&tr=udp%3A%2F%2Ftracker.example%3A1337%2Fannounce%3Ftid%3D1%26uid%3D2" +
            "&tr=udp://plain.example:80/announce"
        assertEquals(
            listOf(
                "udp://tracker.example:1337/announce?tid=1&uid=2",
                "udp://plain.example:80/announce",
            ),
            DownloadService.extractMagnetTrackers(magnet),
        )
        // Malformed percent-escapes, empty and blank trackers are dropped, not fatal.
        assertTrue(
            DownloadService.extractMagnetTrackers("magnet:?xt=x&tr=udp://x/%zz&tr=&tr=%20").isEmpty()
        )
        // An encoded &tr= inside dn is data, not a tracker parameter.
        assertTrue(
            DownloadService.extractMagnetTrackers("magnet:?dn=a%26tr%3Devil&xt=urn:btih:x").isEmpty()
        )
    }

    // ------------------------------------------------------------ Numeric fuzz

    @Test
    fun `non-finite and overflowing numerics fall back instead of becoming ids or max sizes`() {
        val tb = DebridResolver.parseTorBoxCloud(
            """{"data":[
                {"id":"Infinity","name":"Phantom1","size":10},
                {"id":"NaN","name":"Phantom2","size":10},
                {"id":5,"name":"Real","size":"1e100"}
            ]}"""
        )
        assertEquals(1, tb.size)
        assertEquals("5", tb[0].id)
        // 1e100 would saturate to Long.MAX_VALUE via Double.toLong(); now default.
        assertEquals(0L, tb[0].bytes)

        val rdDl = DebridResolver.parseRealDebridDownloads(
            """[{"id":"d1","filename":"f.mkv","filesize":"2e3","download":"https://cdn/f.mkv"}]"""
        )
        assertEquals(2000L, rdDl[0].bytes)
    }

    @Test
    fun `negative sizes in provider payloads are clamped to zero`() {
        val rd = DebridResolver.parseRealDebridTorrents(
            """[{"id":"r1","filename":"f.mkv","bytes":-5,"status":"downloaded","links":[]}]"""
        )
        assertEquals(0L, rd[0].bytes)

        val rdDl = DebridResolver.parseRealDebridDownloads(
            """[{"id":"d1","filename":"f.mkv","filesize":"-100","download":"https://cdn/f.mkv"}]"""
        )
        assertEquals(0L, rdDl[0].bytes)

        val tb = DebridResolver.parseTorBoxCloud(
            """{"data":[{"id":7,"name":"f.mkv","size":-50}]}"""
        )
        assertEquals(0L, tb[0].bytes)

        val ad = DebridResolver.parseAllDebridCloud(
            """{"data":{"magnets":[{"id":8,"filename":"f.mkv","size":"-7"}]}}"""
        )
        assertEquals(0L, ad[0].bytes)

        val pm = DebridResolver.parsePremiumizeDirectDl(
            """{"status":"success","content":[{"path":"f.mkv","size":-5,"link":"https://cdn/f.mkv"}]}"""
        )
        assertEquals(0L, pm[0].size)
    }

    @Test
    fun `video-file scoring does not overflow near Long MAX size`() {
        val tb = DebridResolver.parseTorBoxCloud(
            """{"data":[{"id":1,"name":"Pack","size":10,"files":[
                {"id":5,"name":"big.txt","size":1000},
                {"id":9,"name":"Movie.mkv","size":9223372036854775807}
            ]}]}"""
        )
        assertEquals(9, tb[0].fileId)

        val ad = DebridResolver.parseAllDebridCloud(
            """{"data":{"magnets":[{"id":2,"filename":"Pack","size":10,"links":[
                {"link":"https://ad/big","filename":"big.txt","size":1000},
                {"link":"https://ad/movie","filename":"Movie.mkv","size":9223372036854775807}
            ]}]}}"""
        )
        assertEquals("https://ad/movie", ad[0].lockedLink)
    }

    // ------------------------------------------------------------ TorBox link envelope

    @Test
    fun `torbox direct link rejects failure envelopes and trims padded urls`() {
        assertNull(
            DebridResolver.parseTorBoxDirectLink(
                """{"success":false,"error":"caching","data":"https://cdn.example/f.mkv"}"""
            )
        )
        assertNull(
            DebridResolver.parseTorBoxDirectLink(
                """{"success":"false","data":"https://cdn.example/f.mkv"}"""
            )
        )
        assertEquals(
            "https://cdn.example/f.mkv",
            DebridResolver.parseTorBoxDirectLink(
                """{"success":true,"data":"  https://cdn.example/f.mkv "}"""
            )
        )
    }

    // ------------------------------------------------------------ AllDebrid pick

    @Test
    fun `alldebrid link pick honours desired index then largest video`() {
        val links = JSONArray(
            """[
                {"link":"https://ad/sample.mkv","filename":"sample.mkv","size":10},
                {"link":"https://ad/movie.mkv","filename":"movie.mkv","size":9000},
                {"link":"ftp://ad/big.mkv","filename":"big.mkv","size":999999}
            ]"""
        )
        assertEquals(0, DebridResolver.pickAllDebridLinkIndex(links, 0))
        assertEquals(1, DebridResolver.pickAllDebridLinkIndex(links, null))
        assertEquals(1, DebridResolver.pickAllDebridLinkIndex(links, 99))
        assertEquals(1, DebridResolver.pickAllDebridLinkIndex(links, -1))
        // Desired entry is not http: fall back to the http video link.
        val links2 = JSONArray(
            """[
                {"link":"magnet:?xt=urn","filename":"a.mkv","size":5},
                {"link":"https://ad/b.mkv","filename":"b.mkv","size":6}
            ]"""
        )
        assertEquals(1, DebridResolver.pickAllDebridLinkIndex(links2, 0))
        assertEquals(-1, DebridResolver.pickAllDebridLinkIndex(JSONArray("[]"), 0))
        assertEquals(
            -1,
            DebridResolver.pickAllDebridLinkIndex(
                JSONArray("""[{"link":"magnet:?xt=urn","filename":"a.mkv","size":5}]"""), null
            ),
        )
    }

    @Test
    fun `RD downloads trim padded direct urls`() {
        val parsed = DebridResolver.parseRealDebridDownloads(
            """[{"id":"d1","filename":"f.mkv","filesize":10,"download":"  https://cdn.example/f.mkv "}]"""
        )
        assertEquals("https://cdn.example/f.mkv", parsed[0].directUrl)
    }

    // ------------------------------------------------- Sink path confinement

    @Test
    fun `confined file check allows app download roots and rejects escapes`() {
        val roots = listOf(File("/tmp/flux-app"))
        // Legitimate stored download under the app-external root.
        assertEquals(
            File("/tmp/flux-app/Download/Flux/Movie.mkv").canonicalPath,
            DownloadService.confinedFileUnderRoots(
                "/tmp/flux-app/Download/Flux/Movie.mkv", roots,
            )?.canonicalPath,
        )
        // Planted prefs/XML target outside the roots.
        assertNull(
            DownloadService.confinedFileUnderRoots(
                "/data/data/com.dwip.flux/shared_prefs/flux_prefs.xml", roots,
            )
        )
        // Traversal out of the root collapses before the prefix check.
        assertNull(
            DownloadService.confinedFileUnderRoots("/tmp/flux-app/../secret.mkv", roots)
        )
        // Sibling-prefix trick: name-only prefix must not pass.
        assertNull(
            DownloadService.confinedFileUnderRoots("/tmp/flux-app-evil/Movie.mkv", roots)
        )
        assertNull(DownloadService.confinedFileUnderRoots("", roots))
        assertNull(DownloadService.confinedFileUnderRoots("/tmp/flux-app/x.mkv", emptyList()))
    }
}
