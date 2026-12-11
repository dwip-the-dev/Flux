package com.dwip.flux

import com.dwip.flux.data.NzbPackage
import com.dwip.flux.data.PartySyncPayload
import com.dwip.flux.data.UsenetNzb
import com.dwip.flux.data.WatchPartySync
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsenetPartyTest {

    // NZB with a DOCTYPE (as real NZBs carry), a 2-segment video file and a
    // larger non-video file.
    private val fixtureXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE nzb PUBLIC "-//NewzBin//DTD NZB 1.1//EN" "http://www.newzbin.com/DTD/nzb.dtd">
        <nzb xmlns="http://www.newzbin.com/DTD/2003/nzb">
          <head><meta type="title">Fixture</meta></head>
          <groups>
            <group>alt.binaries.example</group>
            <group>alt.binaries.other</group>
          </groups>
          <file poster="poster@example.com" date="1700000000" subject="Movie.2024.1080p.mkv yEnc (1/2)">
            <groups><group>alt.binaries.example</group></groups>
            <segments>
              <segment bytes="1000" number="1">msg1@example.com</segment>
              <segment bytes="2000" number="2">msg2@example.com</segment>
            </segments>
          </file>
          <file poster="poster@example.com" date="1700000000" subject="Movie.2024.1080p.rar yEnc (1/1)">
            <groups><group>alt.binaries.example</group><group>alt.binaries.other</group></groups>
            <segments>
              <segment bytes="9999" number="1">rar1@example.com</segment>
            </segments>
          </file>
        </nzb>
    """.trimIndent()

    @Test
    fun `nzb with doctype parses groups files segments and summed sizes`() {
        val pkg = UsenetNzb.parseNzb(fixtureXml)

        assertEquals(listOf("alt.binaries.example", "alt.binaries.other"), pkg.groups)
        assertEquals(2, pkg.files.size)

        val video = pkg.files[0]
        assertEquals("Movie.2024.1080p.mkv", video.name)
        assertEquals(3_000L, video.sizeBytes)
        assertEquals(listOf("alt.binaries.example"), video.groups)
        assertEquals(2, video.segments.size)
        assertEquals(1_000L, video.segments[0].bytes)
        assertEquals("msg1@example.com", video.segments[0].messageId)
        assertEquals(1, video.segments[0].number)
        assertEquals(2_000L, video.segments[1].bytes)
        assertEquals("msg2@example.com", video.segments[1].messageId)
        assertEquals(2, video.segments[1].number)

        val rar = pkg.files[1]
        assertEquals("Movie.2024.1080p.rar", rar.name)
        assertEquals(9_999L, rar.sizeBytes)
        assertEquals(listOf("alt.binaries.example", "alt.binaries.other"), rar.groups)

        assertEquals(12_999L, pkg.totalSizeBytes)
    }

    @Test
    fun `pickLargestVideoFile picks the video not the larger rar`() {
        val pkg = UsenetNzb.parseNzb(fixtureXml)

        val picked = UsenetNzb.pickLargestVideoFile(pkg)
        assertNotNull(picked)
        assertEquals("Movie.2024.1080p.mkv", picked!!.name)
        assertEquals(3_000L, picked.sizeBytes)

        assertNull(UsenetNzb.pickLargestVideoFile(NzbPackage(emptyList(), emptyList())))
        assertNull(
            UsenetNzb.pickLargestVideoFile(
                NzbPackage(
                    groups = emptyList(),
                    files = listOf(
                        com.dwip.flux.data.NzbFile("only.rar", 123L, emptyList(), emptyList()),
                    ),
                ),
            ),
        )
    }

    @Test
    fun `isVideoFileName checks final segment extension ignoring case and query`() {
        assertTrue(UsenetNzb.isVideoFileName("Movie.MKV"))
        assertTrue(UsenetNzb.isVideoFileName("folder/Movie.mp4?token=abc"))
        assertTrue(UsenetNzb.isVideoFileName("folder\\Movie.WebM"))
        assertTrue(UsenetNzb.isVideoFileName("Movie.ts"))
        assertFalse(UsenetNzb.isVideoFileName("Movie.rar"))
        assertFalse(UsenetNzb.isVideoFileName("Movie.mkv.backup"))
        assertFalse(UsenetNzb.isVideoFileName("https://cdn.example/x?next=a.mp4"))
        assertFalse(UsenetNzb.isVideoFileName("noextension"))
        assertFalse(UsenetNzb.isVideoFileName(""))
    }

    @Test
    fun `nzb filename decoding prefers subject param then filename attr then subject`() {
        val quoted = UsenetNzb.parseNzb(
            """<nzb><file subject="&quot;Quoted Name.mkv&quot; yEnc (1/1)" filename="ignored%20name.mkv">""" +
                """<segments><segment bytes="10" number="1">m@h</segment></segments></file></nzb>""",
        )
        assertEquals("Quoted Name.mkv", quoted.files[0].name)

        val spacedYEnc = UsenetNzb.parseNzb(
            """<nzb><file subject="[1/10] - My Movie.mkv yEnc (1/2)">""" +
                """<segments><segment bytes="10" number="1">m@h</segment></segments></file></nzb>""",
        )
        assertEquals("My Movie.mkv", spacedYEnc.files[0].name)

        val attrOnly = UsenetNzb.parseNzb(
            """<nzb><file subject="" filename="My%20Movie%202024.mkv">""" +
                """<segments><segment bytes="10" number="1">m@h</segment></segments></file></nzb>""",
        )
        assertEquals("My Movie 2024.mkv", attrOnly.files[0].name)

        val bareSubject = UsenetNzb.parseNzb(
            """<nzb><file subject="  plain-subject-name  ">""" +
                """<segments><segment bytes="10" number="1">m@h</segment></segments></file></nzb>""",
        )
        assertEquals("plain-subject-name", bareSubject.files[0].name)
    }

    @Test
    fun `malformed nzb xml yields empty package and never throws`() {
        for (bad in listOf("", "   ", "not xml at all", "<nzb><file>", "<nzb><file></nzb>")) {
            val pkg = UsenetNzb.parseNzb(bad)
            assertEquals(emptyList<String>(), pkg.groups)
            assertEquals(emptyList<com.dwip.flux.data.NzbFile>(), pkg.files)
            assertEquals(0L, pkg.totalSizeBytes)
        }
    }

    @Test
    fun `nzb xxe payload in doctype parses without resolving external entity`() {
        val xxeXml = """
            <?xml version="1.0"?>
            <!DOCTYPE nzb [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <nzb>
              <file poster="p@example.com" date="1700000000" subject="&xxe;">
                <segments>
                  <segment bytes="1" number="1">m1@example.com</segment>
                </segments>
              </file>
            </nzb>
        """.trimIndent()

        // Must not throw; the external entity must not be resolved into any field.
        val pkg = UsenetNzb.parseNzb(xxeXml)
        assertTrue(pkg.files.all { file ->
            !file.name.contains("root:") &&
                file.segments.all { !it.messageId.contains("root:") }
        })
        assertTrue(pkg.groups.none { it.contains("root:") })
    }

    @Test
    fun `party code is six unambiguous chars across seeds`() {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        for (seed in 0..99L) {
            val code = WatchPartySync.generatePartyCode(Random(seed))
            assertEquals(6, code.length)
            assertTrue("code $code contains char outside alphabet", code.all { it in alphabet })
            assertFalse(code.any { it == '0' || it == 'O' || it == '1' || it == 'I' })
        }
        assertEquals(
            WatchPartySync.generatePartyCode(Random(42)),
            WatchPartySync.generatePartyCode(Random(42)),
        )
    }

    @Test
    fun `party payload encode decode round trip`() {
        val payload = PartySyncPayload(
            partyCode = "ABC234",
            mediaKey = "tt1234567:1:2",
            positionMs = 123_456L,
            playing = true,
            rate = 1.25f,
            hostEpochMs = 1_700_000_000_000L,
        )

        val encoded = WatchPartySync.encode(payload)
        assertTrue(encoded.contains("ABC234"))
        assertEquals(payload, WatchPartySync.decode(encoded))
    }

    @Test
    fun `party payload decode returns null on malformed or missing identifiers`() {
        assertNull(WatchPartySync.decode(null))
        assertNull(WatchPartySync.decode(""))
        assertNull(WatchPartySync.decode("not json"))
        assertNull(WatchPartySync.decode("{}"))
        assertNull(WatchPartySync.decode("""{"partyCode":"ABC234"}"""))
        assertNull(WatchPartySync.decode("""{"mediaKey":"tt1:1:1"}"""))
        assertNull(WatchPartySync.decode("""{"partyCode":"","mediaKey":"tt1:1:1"}"""))
    }

    @Test
    fun `drift math advances playing host by elapsed times rate`() {
        val playingHost = PartySyncPayload(
            partyCode = "ABC234",
            mediaKey = "tt1:1:1",
            positionMs = 60_000L,
            playing = true,
            rate = 1f,
            hostEpochMs = 1_000_000L,
        )
        // Host sent at t=1_000_000 at 60s; received 5s later => expected 65s.
        // Local guest at 62s is 3s behind => positive drift.
        assertEquals(3_000L, WatchPartySync.driftMs(62_000L, playingHost, 1_005_000L))

        val fastHost = playingHost.copy(rate = 1.5f)
        // 2s elapsed at 1.5x = 3s advance: expected 63s, local 61s => +2s.
        assertEquals(2_000L, WatchPartySync.driftMs(61_000L, fastHost, 1_002_000L))

        val pausedHost = playingHost.copy(playing = false)
        // Paused host does not advance: expected stays 60s, local 62s => -2s.
        assertEquals(-2_000L, WatchPartySync.driftMs(62_000L, pausedHost, 1_005_000L))
    }

    @Test
    fun `decideDrift boundaries for none rate adjust and seek`() {
        assertEquals(WatchPartySync.DriftAction.NONE, WatchPartySync.decideDrift(0L, playing = true))
        assertEquals(WatchPartySync.DriftAction.NONE, WatchPartySync.decideDrift(1_500L, playing = true))
        assertEquals(WatchPartySync.DriftAction.NONE, WatchPartySync.decideDrift(-1_500L, playing = false))
        assertEquals(WatchPartySync.DriftAction.RATE_ADJUST, WatchPartySync.decideDrift(1_501L, playing = true))
        assertEquals(WatchPartySync.DriftAction.RATE_ADJUST, WatchPartySync.decideDrift(-1_501L, playing = true))
        assertEquals(WatchPartySync.DriftAction.RATE_ADJUST, WatchPartySync.decideDrift(10_000L, playing = true))
        assertEquals(WatchPartySync.DriftAction.RATE_ADJUST, WatchPartySync.decideDrift(-10_000L, playing = true))
        assertEquals(WatchPartySync.DriftAction.SEEK, WatchPartySync.decideDrift(10_001L, playing = true))
        assertEquals(WatchPartySync.DriftAction.SEEK, WatchPartySync.decideDrift(-10_001L, playing = true))
        // Paused: beyond the dead-band always seeks, even inside 10s.
        assertEquals(WatchPartySync.DriftAction.SEEK, WatchPartySync.decideDrift(5_000L, playing = false))
        assertEquals(WatchPartySync.DriftAction.SEEK, WatchPartySync.decideDrift(-5_000L, playing = false))
    }

    @Test
    fun `suggestedRate applies proportional adjustment with clamps`() {
        assertRateEquals(1f, WatchPartySync.suggestedRate(0L))
        assertRateEquals(1.05f, WatchPartySync.suggestedRate(5_000L))
        assertRateEquals(0.95f, WatchPartySync.suggestedRate(-5_000L))
        // Adjustment clamp ±0.08.
        assertRateEquals(1.08f, WatchPartySync.suggestedRate(1_000_000L))
        assertRateEquals(0.92f, WatchPartySync.suggestedRate(-1_000_000L))
        // Total-rate clamp [0.5, 2].
        assertRateEquals(2f, WatchPartySync.suggestedRate(1_000_000L, baseRate = 1.98f))
        assertRateEquals(0.5f, WatchPartySync.suggestedRate(-1_000_000L, baseRate = 0.52f))
        assertRateEquals(2f, WatchPartySync.suggestedRate(0L, baseRate = 2.5f))
        assertRateEquals(0.5f, WatchPartySync.suggestedRate(0L, baseRate = 0.1f))
    }

    private fun assertRateEquals(expected: Float, actual: Float) {
        assertTrue("expected rate $expected but was $actual", abs(expected - actual) <= 0.0001f)
    }
}
