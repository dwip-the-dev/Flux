package com.dwip.flux

import com.dwip.flux.data.ServiceLogin
import com.dwip.flux.data.SimklAndListsClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class ServiceLoginTest {

    // -------------------------------------------------------------------------
    // Simkl OAuth helpers (in SimklAndListsClient)
    // -------------------------------------------------------------------------

    @Test
    fun `simkl constants are the redirect uri and token endpoint`() {
        assertEquals("flux://simkl-auth", SimklAndListsClient.SIMKL_REDIRECT_URI)
        assertEquals("https://api.simkl.com/oauth/token", SimklAndListsClient.TOKEN_ENDPOINT)
    }

    @Test
    fun `authorize url contains client id, encoded redirect uri and response type code`() {
        val url = SimklAndListsClient.buildAuthorizeUrl("  client123  ")
        val encodedRedirect = URLEncoder.encode("flux://simkl-auth", "UTF-8").replace("+", "%20")

        assertTrue(url.startsWith("https://simkl.com/oauth/authorize/?client_id=client123"))
        assertTrue("url=$url", url.contains("client_id=client123"))
        assertTrue("url=$url", url.contains("redirect_uri=$encodedRedirect"))
        assertTrue("url=$url", url.contains("response_type=code"))
        // The redirect uri must be encoded, in particular not left as a raw custom scheme.
        assertFalse("url=$url", url.contains("redirect_uri=flux://"))
    }

    @Test
    fun `authorize url encodes spaces as percent20 not plus`() {
        val url = SimklAndListsClient.buildAuthorizeUrl("a b")
        assertTrue("url=$url", url.contains("client_id=a%20b"))
        assertFalse("url=$url", url.contains("client_id=a+b"))
    }

    @Test
    fun `parse redirect code from query`() {
        assertEquals(
            "ABC",
            SimklAndListsClient.parseRedirectCode("flux://simkl-auth?code=ABC"),
        )
        assertEquals(
            "ABC",
            SimklAndListsClient.parseRedirectCode("https://simkl.com/oauth/authorize?code=ABC&state=x"),
        )
        assertEquals(
            "XYZ",
            SimklAndListsClient.parseRedirectCode("flux://simkl-auth?state=x&code=XYZ"),
        )
        // Query wins over a fragment when both are present.
        assertEquals(
            "QUERY",
            SimklAndListsClient.parseRedirectCode("flux://simkl-auth?code=QUERY#code=FRAGMENT"),
        )
    }

    @Test
    fun `parse redirect code from fragment`() {
        assertEquals(
            "ABC",
            SimklAndListsClient.parseRedirectCode("https://simkl.com/callback#code=ABC"),
        )
        assertEquals(
            "ABC",
            SimklAndListsClient.parseRedirectCode("flux://simkl-auth#code=ABC&state=x"),
        )
        assertEquals(
            "ABC",
            SimklAndListsClient.parseRedirectCode("flux://simkl-auth?state=x#code=ABC"),
        )
    }

    @Test
    fun `parse redirect code decodes percent-encoded values`() {
        assertEquals(
            "A B",
            SimklAndListsClient.parseRedirectCode("flux://simkl-auth?code=A%20B"),
        )
        assertEquals(
            "A B",
            SimklAndListsClient.parseRedirectCode("flux://simkl-auth#code=A%20B"),
        )
        assertEquals(
            "a/b+c",
            SimklAndListsClient.parseRedirectCode("flux://simkl-auth?code=a%2Fb%2Bc"),
        )
    }

    @Test
    fun `parse redirect code missing blank and null give null`() {
        assertNull(SimklAndListsClient.parseRedirectCode(null))
        assertNull(SimklAndListsClient.parseRedirectCode(""))
        assertNull(SimklAndListsClient.parseRedirectCode("   "))
        assertNull(SimklAndListsClient.parseRedirectCode("flux://simkl-auth"))
        assertNull(SimklAndListsClient.parseRedirectCode("flux://simkl-auth?state=x"))
        assertNull(SimklAndListsClient.parseRedirectCode("flux://simkl-auth#error=access_denied"))
        assertNull(SimklAndListsClient.parseRedirectCode("flux://simkl-auth?code="))
        assertNull(SimklAndListsClient.parseRedirectCode("flux://simkl-auth?code=%20%20"))
        assertNull(SimklAndListsClient.parseRedirectCode("flux://simkl-auth#code="))
        assertNull(SimklAndListsClient.parseRedirectCode("not a url"))
    }

    @Test
    fun `exchange payload has code fields and redirect uri`() {
        val payload = JSONObject(
            SimklAndListsClient.exchangeCodePayload("  cid  ", "secret-1", "  CODE1  "),
        )

        assertEquals("authorization_code", payload.getString("grant_type"))
        assertEquals("CODE1", payload.getString("code"))
        assertEquals("cid", payload.getString("client_id"))
        assertEquals("flux://simkl-auth", payload.getString("redirect_uri"))
        assertEquals("secret-1", payload.getString("client_secret"))
    }

    @Test
    fun `exchange payload omits blank client secret`() {
        for (secret in listOf("", "   ")) {
            val payload = JSONObject(SimklAndListsClient.exchangeCodePayload("cid", secret, "CODE1"))
            assertFalse("secret='$secret' payload=$payload", payload.has("client_secret"))
            assertEquals("CODE1", payload.getString("code"))
            assertEquals("cid", payload.getString("client_id"))
            assertEquals("authorization_code", payload.getString("grant_type"))
        }

        // A padded non-blank secret is included trimmed.
        val withSecret = JSONObject(SimklAndListsClient.exchangeCodePayload("cid", "  s3cret  ", "CODE1"))
        assertEquals("s3cret", withSecret.getString("client_secret"))
    }

    @Test
    fun `parse token response valid missing blank malformed`() {
        assertEquals(
            "tok123",
            SimklAndListsClient.parseTokenResponse("""{"access_token":"tok123"}"""),
        )
        assertEquals(
            "tok123",
            SimklAndListsClient.parseTokenResponse("""{"access_token":"  tok123  ","token_type":"Bearer"}"""),
        )

        assertNull(SimklAndListsClient.parseTokenResponse("""{}"""))
        assertNull(SimklAndListsClient.parseTokenResponse("""{"access_token":""}"""))
        assertNull(SimklAndListsClient.parseTokenResponse("""{"access_token":"   "}"""))
        assertNull(SimklAndListsClient.parseTokenResponse("""{"refresh_token":"tok123"}"""))

        assertNull(SimklAndListsClient.parseTokenResponse(null))
        assertNull(SimklAndListsClient.parseTokenResponse(""))
        assertNull(SimklAndListsClient.parseTokenResponse("   "))
        assertNull(SimklAndListsClient.parseTokenResponse("not json"))
        assertNull(SimklAndListsClient.parseTokenResponse("{"))
        assertNull(SimklAndListsClient.parseTokenResponse("[]"))
    }

    // -------------------------------------------------------------------------
    // Real-Debrid
    // -------------------------------------------------------------------------

    @Test
    fun `real debrid user request url and trimmed bearer header`() {
        val (url, headers) = ServiceLogin.realDebridUserRequest("  rd-key-1  ")
        assertEquals("https://api.real-debrid.com/rest/1.0/user", url)
        assertEquals(mapOf("Authorization" to "Bearer rd-key-1"), headers)
        assertFalse(url.contains("rd-key-1"))
    }

    @Test
    fun `parse real debrid user numeric and string id`() {
        assertTrue(ServiceLogin.parseRealDebridUser("""{"id":123,"username":"u"}"""))
        assertTrue(ServiceLogin.parseRealDebridUser("""{"id":"456","username":"u"}"""))
        assertTrue(ServiceLogin.parseRealDebridUser("""{"id":" 789 "}"""))
        assertTrue(ServiceLogin.parseRealDebridUser("""{"id":1}"""))
    }

    @Test
    fun `parse real debrid user rejects missing zero negative and non-numeric id`() {
        assertFalse(ServiceLogin.parseRealDebridUser("""{"username":"u"}"""))
        assertFalse(ServiceLogin.parseRealDebridUser("""{}"""))
        assertFalse(ServiceLogin.parseRealDebridUser("""{"id":0}"""))
        assertFalse(ServiceLogin.parseRealDebridUser("""{"id":-1}"""))
        assertFalse(ServiceLogin.parseRealDebridUser("""{"id":"0"}"""))
        assertFalse(ServiceLogin.parseRealDebridUser("""{"id":"abc"}"""))
        assertFalse(ServiceLogin.parseRealDebridUser("""{"id":""}"""))
        assertFalse(ServiceLogin.parseRealDebridUser("""{"id":null}"""))
    }

    // -------------------------------------------------------------------------
    // TorBox
    // -------------------------------------------------------------------------

    @Test
    fun `torbox user request url and trimmed bearer header`() {
        val (url, headers) = ServiceLogin.torBoxUserRequest("  tb-key-1  ")
        assertEquals("https://api.torbox.app/v1/api/user/me", url)
        assertEquals(mapOf("Authorization" to "Bearer tb-key-1"), headers)
        assertFalse(url.contains("tb-key-1"))
    }

    @Test
    fun `parse torbox user success true variants`() {
        assertTrue(ServiceLogin.parseTorBoxUser("""{"success":true,"data":{"id":42}}"""))
        assertTrue(ServiceLogin.parseTorBoxUser("""{"success":true,"data":{"id":"42"}}"""))
        assertTrue(ServiceLogin.parseTorBoxUser("""{"success":true,"data":{"id":" 42 "}}"""))
        assertTrue(ServiceLogin.parseTorBoxUser("""{"success":true,"data":{"id":1,"email":"a@b.c"}}"""))
    }

    @Test
    fun `parse torbox user success false and bad data variants`() {
        assertFalse(ServiceLogin.parseTorBoxUser("""{"success":false,"data":{"id":42}}"""))
        assertFalse(ServiceLogin.parseTorBoxUser("""{"data":{"id":42}}"""))
        assertFalse(ServiceLogin.parseTorBoxUser("""{"success":true}"""))
        assertFalse(ServiceLogin.parseTorBoxUser("""{"success":true,"data":{}}"""))
        assertFalse(ServiceLogin.parseTorBoxUser("""{"success":true,"data":{"id":0}}"""))
        assertFalse(ServiceLogin.parseTorBoxUser("""{"success":true,"data":{"id":-2}}"""))
        assertFalse(ServiceLogin.parseTorBoxUser("""{"success":true,"data":{"id":"abc"}}"""))
        assertFalse(ServiceLogin.parseTorBoxUser("""{"success":true,"data":null}"""))
        assertFalse(ServiceLogin.parseTorBoxUser("""{}"""))
    }

    // -------------------------------------------------------------------------
    // AllDebrid
    // -------------------------------------------------------------------------

    @Test
    fun `alldebrid ping request url agent and trimmed bearer header`() {
        val (url, headers) = ServiceLogin.allDebridPingRequest("  ad-key-1  ")
        assertEquals("https://api.alldebrid.com/v4/user/ping?agent=Flux", url)
        assertEquals(mapOf("Authorization" to "Bearer ad-key-1"), headers)
        assertFalse(url.contains("ad-key-1"))
    }

    @Test
    fun `parse alldebrid ping pong and status variants`() {
        assertTrue(ServiceLogin.parseAllDebridPing("""{"status":"success","data":{"ping":"pong"}}"""))
        assertTrue(ServiceLogin.parseAllDebridPing("""{"status":"SUCCESS","data":{"ping":"PONG"}}"""))
        assertTrue(ServiceLogin.parseAllDebridPing("""{"status":"Success","data":{"ping":"Pong"}}"""))
        // Chosen rule: status success with ping absent (or data absent) is accepted.
        assertTrue(ServiceLogin.parseAllDebridPing("""{"status":"success","data":{}}"""))
        assertTrue(ServiceLogin.parseAllDebridPing("""{"status":"success"}"""))
    }

    @Test
    fun `parse alldebrid ping rejects error status and wrong ping`() {
        assertFalse(ServiceLogin.parseAllDebridPing("""{"status":"error","data":{"ping":"pong"}}"""))
        assertFalse(ServiceLogin.parseAllDebridPing("""{"status":"success","data":{"ping":"something"}}"""))
        assertFalse(ServiceLogin.parseAllDebridPing("""{"status":"success","data":{"ping":""}}"""))
        assertFalse(ServiceLogin.parseAllDebridPing("""{"data":{"ping":"pong"}}"""))
        assertFalse(ServiceLogin.parseAllDebridPing("""{}"""))
    }

    @Test
    fun `validate alldebrid key in url is just the non-blank guard`() {
        assertTrue(ServiceLogin.validateAllDebridKeyInUrl("ad-key-1"))
        assertTrue(ServiceLogin.validateAllDebridKeyInUrl("  ad-key-1  "))
        assertFalse(ServiceLogin.validateAllDebridKeyInUrl(""))
        assertFalse(ServiceLogin.validateAllDebridKeyInUrl("   "))
    }

    // -------------------------------------------------------------------------
    // Malformed everywhere
    // -------------------------------------------------------------------------

    @Test
    fun `malformed inputs give false or null everywhere and never throw`() {
        val bad = listOf<String?>(
            null,
            "",
            "   ",
            "not json",
            "{",
            "[",
            "[]",
            "<html>503</html>",
            "123",
            "{\"id\":\"",
        )
        for (input in bad) {
            assertFalse("rd input=$input", ServiceLogin.parseRealDebridUser(input))
            assertFalse("torbox input=$input", ServiceLogin.parseTorBoxUser(input))
            assertFalse("alldebrid input=$input", ServiceLogin.parseAllDebridPing(input))
            assertNull("simkl token input=$input", SimklAndListsClient.parseTokenResponse(input))
        }
    }
}
