package com.dwip.flux

import com.dwip.flux.data.DebridItemKind
import com.dwip.flux.data.DebridProvider
import com.dwip.flux.data.DebridResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hardening for the cloud parsers in [DebridResolver]: junk elements must not void
 * a whole list, numeric strings must parse (Android org.json does not coerce them
 * via optLong/optInt, so these also guard on-device behaviour), and blank/missing
 * name/status fields must fall back instead of surfacing "".
 */
class DebridCloudHardeningTest {

    @Test
    fun `RD torrents keep valid rows around junk elements and scan links for first http entry`() {
        val json = """[
            {"id":"rd1","filename":"A.mkv","hash":"aaa","bytes":"10737418240","status":" downloaded ","added":"2026-01-02T10:00:00Z","links":[123,null,"junk","https://real-debrid.com/d/123"]},
            "junk string",
            42,
            null,
            {"id":999,"filename":"","bytes":2048,"status":"","links":"not-an-array"},
            {"filename":"no-id.mkv","bytes":1}
        ]"""
        val parsed = DebridResolver.parseRealDebridTorrents(json)
        assertEquals(2, parsed.size)

        assertEquals("rd1", parsed[0].id)
        assertEquals(DebridProvider.REAL_DEBRID, parsed[0].provider)
        assertEquals(DebridItemKind.TORRENT, parsed[0].kind)
        assertEquals(10_737_418_240L, parsed[0].bytes)
        assertEquals("downloaded", parsed[0].status)
        assertEquals("https://real-debrid.com/d/123", parsed[0].lockedLink)

        // Numeric id coerced by optString; blank filename/status fall back; non-array links tolerated.
        assertEquals("999", parsed[1].id)
        assertEquals("999", parsed[1].name)
        assertEquals(2_048L, parsed[1].bytes)
        assertEquals("unknown", parsed[1].status)
        assertNull(parsed[1].lockedLink)
    }

    @Test
    fun `RD downloads parse string and decimal filesizes and skip junk elements`() {
        val json = """[
            {"id":"dl1","filename":"Movie.mp4","filesize":"2147483648","download":"https://cdn.rd.com/Movie.mp4","generated":"2026-01-03T10:00:00Z"},
            "junk",
            {"id":"dl2","filesize":123.0,"download":"https://cdn.rd.com/Other.mkv"}
        ]"""
        val parsed = DebridResolver.parseRealDebridDownloads(json)
        assertEquals(2, parsed.size)
        assertEquals(DebridItemKind.DOWNLOAD, parsed[0].kind)
        assertEquals(2_147_483_648L, parsed[0].bytes)
        assertEquals("ready", parsed[0].status)
        assertEquals("https://cdn.rd.com/Movie.mp4", parsed[0].directUrl)

        assertEquals(123L, parsed[1].bytes)
        assertEquals("dl2", parsed[1].name)
    }

    @Test
    fun `TorBox cloud parses string ids and sizes and picks largest video file`() {
        val json = """{"data":[
            "junk",
            {"id":"77","name":"Pack","size":"5000000","download_state":" cached ","updated_at":"2026-01-04","hash":"h1","files":[
                {"id":"3","name":"sample.txt","size":"999999999"},
                42,
                {"id":"9","name":"Small.mkv","size":"200"},
                {"id":11,"name":"Movie.MKV","size":"4999900"}
            ]},
            {"id":78,"name":"","size":"0","download_state":"","files":null}
        ]}"""
        val parsed = DebridResolver.parseTorBoxCloud(json)
        assertEquals(2, parsed.size)

        assertEquals("77", parsed[0].id)
        assertEquals(DebridProvider.TORBOX, parsed[0].provider)
        assertEquals(5_000_000L, parsed[0].bytes)
        assertEquals("cached", parsed[0].status)
        // Largest video wins; string sizes must not collapse to 0 (first-video bug).
        assertEquals(11, parsed[0].fileId)

        // Missing files/name/status fall back; entry is kept.
        assertEquals("78", parsed[1].name)
        assertEquals("cached", parsed[1].status)
        assertEquals(0, parsed[1].fileId)
    }

    @Test
    fun `AllDebrid cloud skips junk elements and tolerates a missing links array`() {
        val json = """{"data":{"magnets":[
            "junk",
            {"id":"55","filename":"Show.S01E01.mkv","size":"1500000","status":" Ready ","links":[
                {"link":"https://alldebrid.com/small","filename":"small.mkv","size":"10"},
                "junk-link-string",
                {"link":123,"filename":"fake.mkv","size":999999999},
                {"link":"https://alldebrid.com/f/abc","filename":"Show.S01E01.mkv","size":"1500000"}
            ]},
            {"id":56,"filename":"NoLinks.mkv","size":777,"status":""}
        ]}}"""
        val parsed = DebridResolver.parseAllDebridCloud(json)
        assertEquals(2, parsed.size)

        assertEquals("55", parsed[0].id)
        assertEquals(DebridProvider.ALLDEBRID, parsed[0].provider)
        assertEquals(1_500_000L, parsed[0].bytes)
        assertEquals("Ready", parsed[0].status)
        assertEquals("https://alldebrid.com/f/abc", parsed[0].lockedLink)

        // No links array: entry kept with no locked link; blank status falls back to "Ready".
        assertEquals("56", parsed[1].id)
        assertEquals(777L, parsed[1].bytes)
        assertEquals("Ready", parsed[1].status)
        assertNull(parsed[1].lockedLink)
    }

    @Test
    fun `malformed JSON and wrong top-level shapes yield empty lists`() {
        assertTrue(DebridResolver.parseRealDebridTorrents("not json").isEmpty())
        assertTrue(DebridResolver.parseRealDebridDownloads("{bad").isEmpty())
        assertTrue(DebridResolver.parseTorBoxCloud("").isEmpty())
        assertTrue(DebridResolver.parseAllDebridCloud("}{").isEmpty())

        assertTrue(DebridResolver.parseRealDebridTorrents("""{"id":"rd1"}""").isEmpty())
        assertTrue(DebridResolver.parseTorBoxCloud("""{"data":{"id":77}}""").isEmpty())
        assertTrue(DebridResolver.parseAllDebridCloud("""{"data":{"magnets":{"id":55}}}""").isEmpty())
    }

    @Test
    fun `existing ScraperUnitTest debrid fixtures keep their semantics`() {
        val rd = DebridResolver.parseRealDebridTorrents(
            """[{"id":"rd1","filename":"Dune.Part.Two.2160p.mkv","hash":"abc","bytes":10737418240,"status":"downloaded","added":"2026-01-02T10:00:00Z","links":["https://real-debrid.com/d/123"]}]"""
        )
        assertEquals(1, rd.size)
        assertEquals("downloaded", rd[0].status)
        assertEquals("https://real-debrid.com/d/123", rd[0].lockedLink)

        val tb = DebridResolver.parseTorBoxCloud(
            """{"data":[{"id":77,"name":"Pack","size":5000000,"download_state":"cached","updated_at":"2026-01-04","files":[{"id":3,"name":"sample.txt","size":100},{"id":9,"name":"Movie.mkv","size":4999900}]}]}"""
        )
        assertEquals(1, tb.size)
        assertEquals(9, tb[0].fileId)
        assertEquals("cached", tb[0].status)

        val ad = DebridResolver.parseAllDebridCloud(
            """{"data":{"magnets":[{"id":55,"filename":"Show.S01E01.mkv","size":1500000,"status":"Ready","links":[{"link":"https://alldebrid.com/f/abc","filename":"Show.S01E01.mkv","size":1500000}]}]}}"""
        )
        assertEquals(1, ad.size)
        assertEquals("Ready", ad[0].status)
        assertEquals("https://alldebrid.com/f/abc", ad[0].lockedLink)
    }
}
