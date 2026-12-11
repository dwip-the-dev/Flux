package com.dwip.flux

import com.dwip.flux.data.DebridResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Premiumize pure parsers against fixture payloads shaped like the official
 * docs (https://www.premiumize.me/api): every response is HTTP 200 with a
 * {"status":"success"|"error", ...} envelope, so an error envelope must
 * parse to empty/null even though the HTTP call "succeeded".
 */
class DebridPremiumizeTest {

    @Test
    fun `parsePremiumizeDirectDl reads content entries with tolerant sizes`() {
        val entries = DebridResolver.parsePremiumizeDirectDl(
            """{"status":"success","content":[
                {"path":"Folder/sample.mkv","size":"1048576","link":"https://cdn.example/sample.mkv"},
                {"path":"Folder/video2.mkv","size":234567890,"link":"https://cdn.example/video2.mkv"},
                {"path":"Folder/notes.txt","size":99,"link":"ftp://not-http"}
            ]}"""
        )
        // Non-http link is filtered out; string size is parsed, not zeroed.
        assertEquals(2, entries.size)
        assertEquals("Folder/sample.mkv", entries[0].path)
        assertEquals(1_048_576L, entries[0].size)
        assertEquals("https://cdn.example/video2.mkv", entries[1].link)
        assertEquals(234_567_890L, entries[1].size)
    }

    @Test
    fun `parsePremiumizeDirectDl rejects error envelopes and malformed bodies`() {
        assertTrue(
            DebridResolver.parsePremiumizeDirectDl(
                """{"status":"error","message":"no","code":"link_generation_failed"}"""
            ).isEmpty()
        )
        assertTrue(DebridResolver.parsePremiumizeDirectDl("not json").isEmpty())
        assertTrue(DebridResolver.parsePremiumizeDirectDl("""{"status":"success"}""").isEmpty())
        assertTrue(DebridResolver.parsePremiumizeDirectDl("""{"status":"success","content":{}}""").isEmpty())
        assertTrue(
            DebridResolver.parsePremiumizeDirectDl(
                """{"status":"success","content":[null,42,{"path":"x.mkv"}]}"""
            ).isEmpty()
        )
    }

    @Test
    fun `parsePremiumizeCreatedTransferId accepts string and numeric ids`() {
        assertEquals(
            "abc123",
            DebridResolver.parsePremiumizeCreatedTransferId("""{"status":"success","id":"abc123","name":"v.mkv"}""")
        )
        assertEquals(
            "987",
            DebridResolver.parsePremiumizeCreatedTransferId("""{"status":"success","id":987}""")
        )
        assertNull(
            DebridResolver.parsePremiumizeCreatedTransferId("""{"status":"error","message":"x"}""")
        )
        assertNull(DebridResolver.parsePremiumizeCreatedTransferId("}{"))
        assertNull(DebridResolver.parsePremiumizeCreatedTransferId("""{"status":"success"}"""))
    }

    @Test
    fun `parsePremiumizeTransfers reads status progress and nullable ids`() {
        val transfers = DebridResolver.parsePremiumizeTransfers(
            """{"status":"success","transfers":[
                {"id":"t1","name":"video.mkv","status":"running","progress":0.42,
                 "message":"Downloading from server","folder_id":null,"file_id":null,"created_at":1700000000},
                {"id":"t2","name":"movie.mkv","status":"finished","progress":"1.0",
                 "folder_id":"folder9","file_id":null,"created_at":1700000001},
                {"id":"t3","name":"show.mkv","status":"seeding","progress":1,
                 "folder_id":null,"file_id":"file77","created_at":1700000002}
            ]}"""
        )
        assertEquals(3, transfers.size)
        assertEquals("running", transfers[0].status)
        assertEquals(0.42f, transfers[0].progress, 0.0001f)
        assertNull(transfers[0].fileId)
        assertNull(transfers[0].folderId)

        assertEquals("finished", transfers[1].status)
        assertEquals(1.0f, transfers[1].progress, 0.0001f)
        assertEquals("folder9", transfers[1].folderId)
        assertNull(transfers[1].fileId)

        assertEquals("seeding", transfers[2].status)
        assertEquals("file77", transfers[2].fileId)
        assertNull(transfers[2].folderId)
    }

    @Test
    fun `parsePremiumizeTransfers rejects error envelopes and malformed bodies`() {
        assertTrue(
            DebridResolver.parsePremiumizeTransfers("""{"status":"error","message":"x"}""").isEmpty()
        )
        assertTrue(DebridResolver.parsePremiumizeTransfers("[]").isEmpty())
        assertTrue(DebridResolver.parsePremiumizeTransfers("garbage").isEmpty())
    }

    @Test
    fun `parsePremiumizeItemLink requires success envelope and http link`() {
        assertEquals(
            "https://cdn.example/movie.mkv",
            DebridResolver.parsePremiumizeItemLink(
                """{"status":"success","id":"f1","name":"movie.mkv","link":"https://cdn.example/movie.mkv"}"""
            )
        )
        assertNull(
            DebridResolver.parsePremiumizeItemLink("""{"status":"error","message":"not_found"}""")
        )
        assertNull(
            DebridResolver.parsePremiumizeItemLink("""{"status":"success","link":"magnet:?xt=urn"}""")
        )
        assertNull(DebridResolver.parsePremiumizeItemLink("not json"))
    }

    @Test
    fun `parsePremiumizeFolder returns only file entries with links`() {
        val entries = DebridResolver.parsePremiumizeFolder(
            """{"status":"success","name":"MyFolder","content":[
                {"id":"d1","name":"Subfolder","type":"folder","created_at":1700000000},
                {"id":"f1","name":"video.mkv","type":"file","size":"123456789",
                 "mime_type":"video/x-matroska","link":"https://cdn.example/video.mkv"},
                {"id":"f2","name":"broken.mkv","type":"file","size":5}
            ]}"""
        )
        assertEquals(1, entries.size)
        assertEquals("video.mkv", entries[0].path)
        assertEquals(123_456_789L, entries[0].size)
        assertEquals("https://cdn.example/video.mkv", entries[0].link)
    }

    @Test
    fun `pickPremiumizeEntry honours desired index then largest video`() {
        val entries = listOf(
            DebridResolver.PremiumizeEntry("sample.mkv", 100L, "https://cdn/sample.mkv"),
            DebridResolver.PremiumizeEntry("Movie.2160p.mkv", 9_000L, "https://cdn/movie.mkv"),
            DebridResolver.PremiumizeEntry("notes.nfo", 999_999L, "https://cdn/notes.nfo"),
        )
        assertEquals("https://cdn/movie.mkv", DebridResolver.pickPremiumizeEntry(entries, 1)?.link)
        assertEquals("https://cdn/sample.mkv", DebridResolver.pickPremiumizeEntry(entries, 0)?.link)
        // Out-of-range / missing index: largest *video*, not the big .nfo.
        assertEquals("https://cdn/movie.mkv", DebridResolver.pickPremiumizeEntry(entries, 9)?.link)
        assertEquals("https://cdn/movie.mkv", DebridResolver.pickPremiumizeEntry(entries, null)?.link)
        assertNull(DebridResolver.pickPremiumizeEntry(emptyList(), 0))
    }

    @Test
    fun `premiumize-only config counts as a resolver but not a cloud browser`() {
        val blank = DebridResolver.Config()
        assertFalse(blank.hasAnyResolver)
        assertFalse(blank.hasCloudBrowser)

        val premiumizeOnly = DebridResolver.Config(premiumizeKey = "  key  ")
        assertTrue(premiumizeOnly.hasAnyResolver)
        // No DebridProvider.PREMIUMIZE enum entry exists yet (Models.kt), so the
        // cloud browser deliberately does not light up on this key alone.
        assertFalse(premiumizeOnly.hasCloudBrowser)
    }

    @Test
    fun `parseTorBoxDirectLink tolerates malformed payloads`() {
        assertEquals(
            "https://cdn.example/f.mkv",
            DebridResolver.parseTorBoxDirectLink("""{"success":true,"data":"https://cdn.example/f.mkv"}""")
        )
        assertNull(DebridResolver.parseTorBoxDirectLink("""{"success":false,"data":null}"""))
        assertNull(DebridResolver.parseTorBoxDirectLink("""{"success":true,"data":""}"""))
        assertNull(DebridResolver.parseTorBoxDirectLink("""{"success":true}"""))
        assertNull(DebridResolver.parseTorBoxDirectLink("not json"))
    }
}
