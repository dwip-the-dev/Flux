package com.dwip.flux

import com.dwip.flux.data.PersonalMediaServerClient
import com.dwip.flux.data.PlexPin
import com.dwip.flux.data.ServerKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalMediaServerAuthTest {

    // ---------------------------------------------------------- Emby/Jellyfin login

    @Test
    fun `emby authenticate url is normalized`() {
        val expected = "http://emby.local:8096/Users/AuthenticateByName"
        assertEquals(expected, PersonalMediaServerClient.embyAuthenticateUrl("http://emby.local:8096"))
        assertEquals(expected, PersonalMediaServerClient.embyAuthenticateUrl("http://emby.local:8096/"))
        assertEquals(expected, PersonalMediaServerClient.embyAuthenticateUrl("  http://emby.local:8096/  "))
    }

    @Test
    fun `emby login payload trims username but preserves password exactly`() {
        val payload = PersonalMediaServerClient.embyLoginPayload("  alice  ", "  pa ss word  ")
        val obj = JSONObject(payload)

        assertEquals("alice", obj.optString("Username"))
        // Password is NOT trimmed: leading/trailing spaces preserved verbatim.
        assertEquals("  pa ss word  ", obj.optString("Pw"))
        // Only the Pw field is sent (no Password alias).
        assertFalse(obj.has("Password"))
    }

    @Test
    fun `emby login payload with blank-ish passwords still round-trips`() {
        val obj = JSONObject(PersonalMediaServerClient.embyLoginPayload("bob", "   "))
        assertEquals("bob", obj.optString("Username"))
        assertEquals("   ", obj.optString("Pw"))
    }

    @Test
    fun `emby login headers contain device id`() {
        val byDefault = PersonalMediaServerClient.embyLoginHeaders()
        assertEquals(1, byDefault.size)
        assertEquals(
            "MediaBrowser Client=\"Flux\", Device=\"Android\", DeviceId=\"FluxAndroid\", Version=\"1.0\"",
            byDefault["X-Emby-Authorization"],
        )

        val custom = PersonalMediaServerClient.embyLoginHeaders("my-device-123")
        assertEquals(
            "MediaBrowser Client=\"Flux\", Device=\"Android\", DeviceId=\"my-device-123\", Version=\"1.0\"",
            custom["X-Emby-Authorization"],
        )
        assertTrue(custom.getValue("X-Emby-Authorization").contains("my-device-123"))
    }

    @Test
    fun `parse emby login success fixture`() {
        val json = """
            {
              "AccessToken": "emby-token-abc123",
              "User": {"Id": "user-1", "Name": "Alice"},
              "ServerId": "server-9"
            }
        """.trimIndent()

        val result = PersonalMediaServerClient.parseEmbyLoginResponse(json)

        assertNotNull(result)
        assertEquals("emby-token-abc123", result!!.accessToken)
        assertEquals("user-1", result.userId)
        assertEquals("Alice", result.userName)
        assertEquals("server-9", result.serverId)
    }

    @Test
    fun `parse emby login tolerates missing user and server id`() {
        val result = PersonalMediaServerClient.parseEmbyLoginResponse("""{"AccessToken":"tok"}""")
        assertNotNull(result)
        assertEquals("tok", result!!.accessToken)
        assertNull(result.userId)
        assertNull(result.userName)
        assertNull(result.serverId)
    }

    @Test
    fun `parse emby login missing or blank token returns null`() {
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse("""{"User":{"Id":"u1","Name":"A"}}"""))
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse("""{"AccessToken":""}"""))
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse("""{"AccessToken":"   "}"""))
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse("""{}"""))
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse(null))
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse(""))
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse("   "))
    }

    @Test
    fun `parse emby login malformed returns null`() {
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse("not json"))
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse("""{"AccessToken":"""))
        assertNull(PersonalMediaServerClient.parseEmbyLoginResponse("""[1,2,3]"""))
    }

    // ---------------------------------------------------------- Plex PIN auth

    @Test
    fun `plex pin create url and base`() {
        assertEquals("https://plex.tv/api/v2", PersonalMediaServerClient.PLEX_API_BASE)
        assertEquals(
            "https://plex.tv/api/v2/pins?strong=true",
            PersonalMediaServerClient.plexPinCreateUrl(),
        )
    }

    @Test
    fun `plex client headers contain client id product and platform`() {
        val headers = PersonalMediaServerClient.plexClientHeaders("client-uuid-1")
        assertEquals("client-uuid-1", headers["X-Plex-Client-Identifier"])
        assertEquals("Flux", headers["X-Plex-Product"])
        assertEquals("Android", headers["X-Plex-Platform"])
        assertEquals("application/json", headers["Accept"])

        // Client id is trimmed before use.
        assertEquals(
            "client-uuid-1",
            PersonalMediaServerClient.plexClientHeaders("  client-uuid-1  ")["X-Plex-Client-Identifier"],
        )
        assertTrue(headers.getValue("X-Plex-Client-Identifier").contains("client-uuid-1"))
    }

    @Test
    fun `parse plex pin fixture with numeric expiresIn`() {
        val pin = PersonalMediaServerClient.parsePlexPin(
            """{"id":12345,"code":"ABCD1234","expiresIn":1800}""",
        )
        assertNotNull(pin)
        assertEquals(12345, pin!!.id)
        assertEquals("ABCD1234", pin.code)
        assertEquals(1800, pin.expiresInSec)
    }

    @Test
    fun `parse plex pin fixture with string expiresIn`() {
        val pin = PersonalMediaServerClient.parsePlexPin(
            """{"id":"6789","code":"WXYZ9876","expiresIn":"900"}""",
        )
        assertNotNull(pin)
        assertEquals(6789, pin!!.id)
        assertEquals("WXYZ9876", pin.code)
        assertEquals(900, pin.expiresInSec)
    }

    @Test
    fun `parse plex pin without expiresIn yields null expiry`() {
        val pin = PersonalMediaServerClient.parsePlexPin("""{"id":1,"code":"ABCD"}""")
        assertNotNull(pin)
        assertEquals(1, pin!!.id)
        assertNull(pin.expiresInSec)
    }

    @Test
    fun `parse plex pin malformed or incomplete returns null`() {
        assertNull(PersonalMediaServerClient.parsePlexPin(null))
        assertNull(PersonalMediaServerClient.parsePlexPin(""))
        assertNull(PersonalMediaServerClient.parsePlexPin("not json"))
        assertNull(PersonalMediaServerClient.parsePlexPin("""{}"""))
        assertNull(PersonalMediaServerClient.parsePlexPin("""{"id":1}"""))
        assertNull(PersonalMediaServerClient.parsePlexPin("""{"code":"ABCD"}"""))
        assertNull(PersonalMediaServerClient.parsePlexPin("""{"id":1,"code":"  "}"""))
    }

    @Test
    fun `plex pin poll url format`() {
        assertEquals(
            "https://plex.tv/api/v2/pins/12345",
            PersonalMediaServerClient.plexPinPollUrl(12345),
        )
    }

    @Test
    fun `parse plex pin poll token present`() {
        val token = PersonalMediaServerClient.parsePlexPinPoll(
            """{"id":12345,"authToken":"plex-token-xyz789"}""",
        )
        assertEquals("plex-token-xyz789", token)
    }

    @Test
    fun `parse plex pin poll pending or absent returns null`() {
        // Pending: Plex returns the pin object without an authToken yet.
        assertNull(PersonalMediaServerClient.parsePlexPinPoll("""{}"""))
        assertNull(PersonalMediaServerClient.parsePlexPinPoll("""{"id":12345,"code":"ABCD1234"}"""))
        assertNull(PersonalMediaServerClient.parsePlexPinPoll("""{"authToken":""}"""))
        assertNull(PersonalMediaServerClient.parsePlexPinPoll("""{"authToken":"   "}"""))
        assertNull(PersonalMediaServerClient.parsePlexPinPoll(null))
        assertNull(PersonalMediaServerClient.parsePlexPinPoll(""))
        assertNull(PersonalMediaServerClient.parsePlexPinPoll("not json"))
    }

    @Test
    fun `plex pin code url format`() {
        assertEquals(
            "https://www.plex.tv/link?pin=ABCD1234",
            PersonalMediaServerClient.plexPinCodeUrl(PlexPin(id = 42, code = "ABCD1234", expiresInSec = 1800)),
        )
        // Also matches a parsed pin end-to-end.
        val pin = PersonalMediaServerClient.parsePlexPin(
            """{"id":7,"code":"ZZZZ1111","expiresIn":300}""",
        )!!
        assertEquals(
            "https://www.plex.tv/link?pin=ZZZZ1111",
            PersonalMediaServerClient.plexPinCodeUrl(pin),
        )
    }

    // ---------------------------------------------------------- tokens never in URLs

    @Test
    fun `tokens never appear in any built url`() {
        val embyToken = PersonalMediaServerClient.parseEmbyLoginResponse(
            """{"AccessToken":"emby-secret-token-001","User":{"Id":"u1","Name":"Alice"},"ServerId":"s1"}""",
        )!!.accessToken
        val plexToken = PersonalMediaServerClient.parsePlexPinPoll(
            """{"authToken":"plex-secret-token-002"}""",
        )!!
        val pin = PersonalMediaServerClient.parsePlexPin(
            """{"id":99,"code":"PINCODE99","expiresIn":600}""",
        )!!

        val urls = listOf(
            // New login / PIN builders (MEDIA_BROWSER reuses the Emby builders).
            PersonalMediaServerClient.embyAuthenticateUrl("http://emby.local:8096"),
            PersonalMediaServerClient.plexPinCreateUrl(),
            PersonalMediaServerClient.plexPinPollUrl(pin.id),
            PersonalMediaServerClient.plexPinCodeUrl(pin),
            // Pre-existing builders must not gain tokens either.
            PersonalMediaServerClient.plexSectionsUrl("http://plex.local:32400"),
            PersonalMediaServerClient.plexSectionItemsUrl("http://plex.local:32400", "2"),
            PersonalMediaServerClient.plexSearchUrl("http://plex.local:32400", "inception"),
            PersonalMediaServerClient.embyItemsUrl("http://emby.local:8096", parentId = "abc123"),
            PersonalMediaServerClient.embyImageUrl("http://emby.local:8096", "abc123"),
            PersonalMediaServerClient.embyStreamUrl("http://emby.local:8096", "abc123"),
        )

        for (url in urls) {
            assertFalse("emby token leaked into URL: $url", url.contains(embyToken))
            assertFalse("plex token leaked into URL: $url", url.contains(plexToken))
            assertFalse("token leaked into URL: $url", url.contains("secret-token"))
        }

        // Pre-login headers carry no token either (tokens only flow via authHeaders after login).
        for (value in PersonalMediaServerClient.embyLoginHeaders().values) {
            assertFalse(value.contains(embyToken))
            assertFalse(value.contains(plexToken))
        }
        for (value in PersonalMediaServerClient.plexClientHeaders("client-uuid-1").values) {
            assertFalse(value.contains(embyToken))
            assertFalse(value.contains(plexToken))
        }

        // Sanity: authHeaders is the only place tokens are placed, and it is header-only.
        assertTrue(
            PersonalMediaServerClient.authHeaders(ServerKind.JELLYFIN, embyToken)
                .values.any { it.contains(embyToken) },
        )
        assertTrue(
            PersonalMediaServerClient.authHeaders(ServerKind.PLEX, plexToken)
                .values.any { it.contains(plexToken) },
        )
    }
}
