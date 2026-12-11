package com.dwip.flux

import com.dwip.flux.data.PartyRoom
import com.dwip.flux.data.PartySyncPayload
import com.dwip.flux.data.WatchPartySession
import com.dwip.flux.data.WatchPartySync
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchPartySessionTest {

    private val payload = PartySyncPayload(
        partyCode = "ABC234",
        mediaKey = "tt1234567:1:2",
        positionMs = 123_456L,
        playing = true,
        rate = 1.25f,
        hostEpochMs = 1_700_000_000_000L,
    )

    @Test
    fun `room urls follow rest shapes with default and custom bases`() {
        assertEquals("https://party.nuvio.tv", WatchPartySession.DEFAULT_BASE_URL)
        assertEquals(
            "https://party.nuvio.tv/rooms",
            WatchPartySession.createRoomUrl(),
        )
        assertEquals(
            "https://example.test/rooms/ABC234/join",
            WatchPartySession.joinRoomUrl("https://example.test", "ABC234"),
        )
        assertEquals(
            "https://example.test/rooms/ABC234/heartbeat",
            WatchPartySession.heartbeatUrl("https://example.test", "ABC234"),
        )
        assertEquals(
            "https://example.test/rooms/ABC234",
            WatchPartySession.roomPollUrl("https://example.test", "ABC234"),
        )
        assertEquals(
            "https://example.test/rooms/ABC234/leave",
            WatchPartySession.leaveRoomUrl("https://example.test", "ABC234"),
        )
        // Default base applies to the code-scoped builders too.
        assertEquals(
            "https://party.nuvio.tv/rooms/ABC234/join",
            WatchPartySession.joinRoomUrl(code = "ABC234"),
        )
        assertEquals(
            "https://party.nuvio.tv/rooms/ABC234",
            WatchPartySession.roomPollUrl(code = "ABC234"),
        )
    }

    @Test
    fun `trailing slash bases are equivalent for all room urls`() {
        val bare = "https://example.test"
        val slashed = "https://example.test/"
        val multiSlashed = "https://example.test///"

        assertEquals(WatchPartySession.createRoomUrl(bare), WatchPartySession.createRoomUrl(slashed))
        assertEquals(WatchPartySession.createRoomUrl(bare), WatchPartySession.createRoomUrl(multiSlashed))
        assertEquals(
            WatchPartySession.joinRoomUrl(bare, "ABC234"),
            WatchPartySession.joinRoomUrl(slashed, "ABC234"),
        )
        assertEquals(
            WatchPartySession.heartbeatUrl(bare, "ABC234"),
            WatchPartySession.heartbeatUrl(multiSlashed, "ABC234"),
        )
        assertEquals(
            WatchPartySession.roomPollUrl(bare, "ABC234"),
            WatchPartySession.roomPollUrl(slashed, "ABC234"),
        )
        assertEquals(
            WatchPartySession.leaveRoomUrl(bare, "ABC234"),
            WatchPartySession.leaveRoomUrl(multiSlashed, "ABC234"),
        )
        assertEquals("https://example.test/rooms", WatchPartySession.createRoomUrl(slashed))
    }

    @Test
    fun `code path segment is inserted as-is for digits and letters`() {
        assertEquals(
            "https://example.test/rooms/123456/join",
            WatchPartySession.joinRoomUrl("https://example.test", "123456"),
        )
        assertEquals(
            "https://example.test/rooms/XYZ789/heartbeat",
            WatchPartySession.heartbeatUrl("https://example.test", "XYZ789"),
        )
        assertEquals(
            "https://example.test/rooms/abc123",
            WatchPartySession.roomPollUrl("https://example.test", "abc123"),
        )
        assertEquals(
            "https://example.test/rooms/ABC234/leave",
            WatchPartySession.leaveRoomUrl("https://example.test", "ABC234"),
        )
    }

    @Test
    fun `create room body contains code host media and a sync subobject`() {
        val body = JSONObject(
            WatchPartySession.createRoomBody(
                code = "ABC234",
                hostName = "AnaHost",
                mediaKey = "tt1234567:1:2",
                sync = payload,
            ),
        )

        assertEquals(4, body.length())
        assertEquals("ABC234", body.optString("code"))
        assertEquals("AnaHost", body.optString("hostName"))
        assertEquals("tt1234567:1:2", body.optString("mediaKey"))

        val sync = requireNotNull(body.optJSONObject("sync")) { "sync sub-object missing" }
        assertEquals(4, sync.length())
        assertEquals(123_456L, sync.optLong("positionMs"))
        assertTrue(sync.optBoolean("playing"))
        assertEquals(1.25, sync.optDouble("rate"), 0.0001)
        assertEquals(1_700_000_000_000L, sync.optLong("hostEpochMs"))
        // No party identifiers are duplicated inside the sync sub-object.
        assertFalse(sync.has("partyCode"))
        assertFalse(sync.has("code"))
        assertFalse(sync.has("mediaKey"))
    }

    @Test
    fun `join room body carries the trimmed guest name`() {
        val body = JSONObject(WatchPartySession.joinRoomBody("  Guest Pat  "))

        assertEquals(1, body.length())
        assertEquals("Guest Pat", body.optString("name"))
        assertEquals("Ana", JSONObject(WatchPartySession.joinRoomBody("Ana")).optString("name"))
    }

    @Test
    fun `heartbeat body round trips through WatchPartySync decode`() {
        val body = WatchPartySession.heartbeatBody(payload)

        assertEquals(payload, WatchPartySync.decode(body))
        // And it is exactly the shared encode format.
        assertEquals(WatchPartySync.encode(payload), body)
    }

    @Test
    fun `parse room reads guests and numeric createdAt`() {
        val room = WatchPartySession.parseRoom(
            """
            {
              "code": "ABC234",
              "hostName": "AnaHost",
              "mediaKey": "tt1234567:1:2",
              "guests": ["Guest Pat", "Sam"],
              "createdAtMs": 1700000000000
            }
            """.trimIndent(),
        )

        assertEquals(
            PartyRoom(
                code = "ABC234",
                hostName = "AnaHost",
                mediaKey = "tt1234567:1:2",
                guests = listOf("Guest Pat", "Sam"),
                createdAtMs = 1_700_000_000_000L,
            ),
            room,
        )
    }

    @Test
    fun `parse room tolerates numeric string createdAt and missing optional fields`() {
        val stringDate = WatchPartySession.parseRoom(
            """{"code":"ABC234","hostName":"AnaHost","mediaKey":"tt1:1:1","guests":["Sam"],"createdAtMs":"1700000000000"}""",
        )
        assertEquals(1_700_000_000_000L, stringDate!!.createdAtMs)
        assertEquals(listOf("Sam"), stringDate.guests)

        val minimal = WatchPartySession.parseRoom(
            """{"code":"ABC234","mediaKey":"tt1:1:1"}""",
        )
        assertEquals(
            PartyRoom(code = "ABC234", hostName = "", mediaKey = "tt1:1:1"),
            minimal,
        )

        // Non-array guests and a junk createdAt degrade to defaults, not null.
        val junkOptionals = WatchPartySession.parseRoom(
            """{"code":"ABC234","hostName":"AnaHost","mediaKey":"tt1:1:1","guests":"nope","createdAtMs":"soon"}""",
        )
        assertEquals(emptyList<String>(), junkOptionals!!.guests)
        assertEquals(0L, junkOptionals.createdAtMs)
    }

    @Test
    fun `parse room returns null for malformed or missing identifiers`() {
        assertNull(WatchPartySession.parseRoom(null))
        assertNull(WatchPartySession.parseRoom(""))
        assertNull(WatchPartySession.parseRoom("   "))
        assertNull(WatchPartySession.parseRoom("not json"))
        assertNull(WatchPartySession.parseRoom("{}"))
        assertNull(WatchPartySession.parseRoom("""{"mediaKey":"tt1:1:1","hostName":"AnaHost"}"""))
        assertNull(WatchPartySession.parseRoom("""{"code":"   ","mediaKey":"tt1:1:1"}"""))
        assertNull(WatchPartySession.parseRoom("""{"code":"ABC234"}"""))
        assertNull(WatchPartySession.parseRoom("""{"code":"ABC234","mediaKey":""}"""))
    }

    @Test
    fun `parse heartbeat response accepts the direct encode format`() {
        assertEquals(payload, WatchPartySession.parseHeartbeatResponse(WatchPartySync.encode(payload)))
        assertEquals(payload, WatchPartySession.parseHeartbeatResponse(WatchPartySession.heartbeatBody(payload)))
    }

    @Test
    fun `parse heartbeat response accepts a wrapped sync with inner ids`() {
        val wrapped = """
            {
              "sync": {
                "partyCode": "ABC234",
                "mediaKey": "tt1234567:1:2",
                "positionMs": 123456,
                "playing": true,
                "rate": 1.25,
                "hostEpochMs": 1700000000000
              },
              "serverTimeMs": 1700000005000
            }
        """.trimIndent()

        assertEquals(payload, WatchPartySession.parseHeartbeatResponse(wrapped))
    }

    @Test
    fun `parse heartbeat response accepts a wrapped sync with outer ids`() {
        val wrappedOuterPartyCode = """
            {
              "partyCode": "ABC234",
              "mediaKey": "tt1234567:1:2",
              "sync": {
                "positionMs": 123456,
                "playing": true,
                "rate": 1.25,
                "hostEpochMs": 1700000000000
              },
              "serverTimeMs": 1700000005000
            }
        """.trimIndent()
        assertEquals(payload, WatchPartySession.parseHeartbeatResponse(wrappedOuterPartyCode))

        val wrappedOuterCode = """
            {
              "code": "ABC234",
              "mediaKey": "tt1234567:1:2",
              "sync": {
                "positionMs": "123456",
                "playing": true,
                "rate": "1.25",
                "hostEpochMs": "1700000000000"
              },
              "serverTimeMs": 1700000005000
            }
        """.trimIndent()
        assertEquals(payload, WatchPartySession.parseHeartbeatResponse(wrappedOuterCode))
    }

    @Test
    fun `parse heartbeat response returns null for junk and a wrapped sync without ids`() {
        assertNull(WatchPartySession.parseHeartbeatResponse(null))
        assertNull(WatchPartySession.parseHeartbeatResponse(""))
        assertNull(WatchPartySession.parseHeartbeatResponse("not json"))
        assertNull(WatchPartySession.parseHeartbeatResponse("{}"))
        // Wrapped playback state with no party code / media key anywhere
        // cannot satisfy the encode format, so it decodes to null.
        assertNull(
            WatchPartySession.parseHeartbeatResponse(
                """{"sync":{"positionMs":1000,"playing":true,"rate":1.0,"hostEpochMs":2000},"serverTimeMs":3000}""",
            ),
        )
    }

    @Test
    fun `parse guest list reads guests and tolerates junk`() {
        assertEquals(
            listOf("Guest Pat", "Sam"),
            WatchPartySession.parseGuestList("""{"guests":["Guest Pat","Sam"]}"""),
        )
        assertEquals(
            listOf("Guest Pat", "Sam"),
            WatchPartySession.parseGuestList("""{"code":"ABC234","guests":["Guest Pat","Sam"]}"""),
        )
        // Junk entries are filtered out rather than crashing.
        assertEquals(
            listOf("Sam"),
            WatchPartySession.parseGuestList("""{"guests":["",42,null,"Sam"]}"""),
        )
        assertEquals(
            listOf("Sam"),
            WatchPartySession.parseGuestList("""{"guests":[{"name":"Sam"}]}"""),
        )

        assertEquals(emptyList<String>(), WatchPartySession.parseGuestList(null))
        assertEquals(emptyList<String>(), WatchPartySession.parseGuestList(""))
        assertEquals(emptyList<String>(), WatchPartySession.parseGuestList("not json"))
        assertEquals(emptyList<String>(), WatchPartySession.parseGuestList("{}"))
        assertEquals(emptyList<String>(), WatchPartySession.parseGuestList("""{"guests":"Sam"}"""))
        assertEquals(emptyList<String>(), WatchPartySession.parseGuestList("""{"guests":[]}"""))
    }

    @Test
    fun `headers offer json accept and content type`() {
        val headers = WatchPartySession.headers()

        assertEquals(2, headers.size)
        assertEquals("application/json", headers["Accept"])
        assertEquals("application/json", headers["Content-Type"])
        assertEquals(
            mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/json",
            ),
            headers,
        )
    }
}
