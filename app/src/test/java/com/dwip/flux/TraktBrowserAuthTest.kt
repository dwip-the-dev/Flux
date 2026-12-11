package com.dwip.flux

import com.dwip.flux.data.Http
import com.dwip.flux.data.TraktClient
import com.dwip.flux.ui.isTraktHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktBrowserAuthTest {

    @Test
    fun `redirect uri is the flux deep link`() {
        assertEquals("flux://trakt-auth", TraktClient.REDIRECT_URI)
    }

    @Test
    fun `buildAuthorizeUrl encodes client id redirect and state`() {
        assertEquals(
            "https://trakt.tv/oauth/authorize?response_type=code" +
                "&client_id=abc123&redirect_uri=flux%3A%2F%2Ftrakt-auth&state=xyz789",
            TraktClient.buildAuthorizeUrl("abc123", "xyz789"),
        )
        // Client ID is trimmed before encoding.
        assertTrue(
            TraktClient.buildAuthorizeUrl("  abc123  ", "s").contains("client_id=abc123&")
        )
    }

    @Test
    fun `createOAuthState returns distinct 32-char hex nonces`() {
        val a = TraktClient.createOAuthState()
        val b = TraktClient.createOAuthState()
        assertEquals(32, a.length)
        assertTrue(a.all { it in "0123456789abcdef" })
        assertTrue(a != b)
    }

    @Test
    fun `redirect params parse code state and error`() {
        val ok = "flux://trakt-auth?code=abc123&state=xyz789"
        assertEquals("abc123", TraktClient.parseRedirectCode(ok))
        assertEquals("xyz789", TraktClient.parseRedirectState(ok))
        assertNull(TraktClient.parseRedirectError(ok))

        val denied = "flux://trakt-auth?error=access_denied&error_description=The+user+denied"
        assertEquals("access_denied", TraktClient.parseRedirectError(denied))
        assertNull(TraktClient.parseRedirectCode(denied))

        // Percent-encoded values are decoded.
        assertEquals(
            "a b+c",
            TraktClient.parseRedirectCode("flux://trakt-auth?code=a%20b%2Bc"),
        )
    }

    @Test
    fun `redirect params tolerate missing query and junk`() {
        assertNull(TraktClient.parseRedirectCode("flux://trakt-auth"))
        assertNull(TraktClient.parseRedirectCode("flux://trakt-auth?"))
        assertNull(TraktClient.parseRedirectCode("flux://trakt-auth?code="))
        assertNull(TraktClient.parseRedirectCode("flux://trakt-auth?state=only"))
        assertNull(TraktClient.parseRedirectCode(""))
        assertNull(TraktClient.parseRedirectError("not a uri"))
    }

    @Test
    fun `pkce challenge matches RFC7636 appendix B vector`() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            TraktClient.codeChallengeFor("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun `createCodeVerifier returns 96-char hex and authorize url carries challenge`() {
        val verifier = TraktClient.createCodeVerifier()
        assertEquals(96, verifier.length)
        assertTrue(verifier.all { it in "0123456789abcdef" })
        val url = TraktClient.buildAuthorizeUrl("abc123", "xyz789", TraktClient.codeChallengeFor(verifier))
        assertTrue(url.contains("&code_challenge="))
        assertTrue(url.contains("&code_challenge_method=S256"))
        // Without a challenge (classic flow) no PKCE params are emitted.
        assertTrue(!TraktClient.buildAuthorizeUrl("abc123", "xyz789").contains("code_challenge"))
    }

    @Test
    fun `parseTokenError surfaces trakt error payloads`() {
        assertEquals(
            "Invalid code_verifier",
            TraktClient.parseTokenError("""{"error": "invalid_grant", "error_description": "Invalid code_verifier"}"""),
        )
        assertEquals(
            "invalid_client",
            TraktClient.parseTokenError("""{"error": "invalid_client"}"""),
        )
        assertNull(TraktClient.parseTokenError("""{"access_token": "x"}"""))
        assertNull(TraktClient.parseTokenError("not json"))
        assertNull(TraktClient.parseTokenError(""))
    }

    @Test
    fun `resolveBrowserCredentials prefers user values and trims`() {
        assertEquals(
            "id1" to "secret1",
            TraktClient.resolveBrowserCredentials("  id1  ", "  secret1  "),
        )
        assertEquals(
            "id1" to "secret1",
            TraktClient.resolveBrowserCredentials("id1", "secret1"),
        )
    }

    @Test
    fun `resolveBrowserCredentials falls back to baked defaults then null`() {
        // No baked-in defaults in unit tests (BuildConfig fields are empty
        // unless injected at build time), so blanks resolve to null.
        assertEquals("", TraktClient.DEFAULT_CLIENT_ID)
        assertEquals("", TraktClient.DEFAULT_CLIENT_SECRET)
        assertNull(TraktClient.resolveBrowserCredentials("", ""))
        // ID-only resolves (PKCE public-client flow, secret stays blank).
        assertEquals("only-id" to "", TraktClient.resolveBrowserCredentials("only-id", ""))
        assertNull(TraktClient.resolveBrowserCredentials("", "only-secret"))
        assertNull(TraktClient.resolveBrowserCredentials("  ", "  "))
    }

    @Test
    fun `resolveBrowserCredentialsFor never pairs a user id with the baked secret`() {
        // User's own ID + blank secret must stay blank (PKCE public-client flow),
        // not inherit the baked-in secret that belongs to the default Client ID.
        assertEquals(
            "user-id" to "",
            TraktClient.resolveBrowserCredentialsFor("user-id", "", "baked-id", "baked-secret"),
        )
        assertEquals(
            "user-id" to "user-secret",
            TraktClient.resolveBrowserCredentialsFor("user-id", "user-secret", "baked-id", "baked-secret"),
        )
        // No user ID: the baked pair is used together; an orphan user secret is ignored.
        assertEquals(
            "baked-id" to "baked-secret",
            TraktClient.resolveBrowserCredentialsFor("", "orphan-secret", "baked-id", "baked-secret"),
        )
        assertEquals(
            "baked-id" to "",
            TraktClient.resolveBrowserCredentialsFor("", "", "baked-id", ""),
        )
        assertNull(TraktClient.resolveBrowserCredentialsFor("", "orphan-secret", "", "baked-secret"))
    }

    @Test
    fun `redirect params fall back to the fragment when the query has none`() {
        val frag = "flux://trakt-auth#code=frag123&state=xyz789"
        assertEquals("frag123", TraktClient.parseRedirectCode(frag))
        assertEquals("xyz789", TraktClient.parseRedirectState(frag))

        val denied = "flux://trakt-auth#error=access_denied"
        assertEquals("access_denied", TraktClient.parseRedirectError(denied))

        // Query wins over fragment; a blank query value falls back to the fragment.
        assertEquals(
            "QUERY",
            TraktClient.parseRedirectCode("flux://trakt-auth?code=QUERY#code=FRAGMENT"),
        )
        assertEquals(
            "FRAGMENT",
            TraktClient.parseRedirectCode("flux://trakt-auth?code=#code=FRAGMENT"),
        )
        assertNull(TraktClient.parseRedirectCode("flux://trakt-auth#state=only"))
    }

    @Test
    fun `device poll 400 fails fast only on a positively non-pending error`() {
        // Error description wins (parseTokenError text carried into Failed).
        assertEquals(
            "Client not found",
            TraktClient.devicePoll400FailureReason("""{"error":"invalid_client","error_description":"Client not found"}"""),
        )
        // Raw code only.
        assertEquals(
            "invalid_client",
            TraktClient.devicePoll400FailureReason("""{"error":"invalid_client"}"""),
        )
        assertEquals(
            "expired_token",
            TraktClient.devicePoll400FailureReason("""{"error":"expired_token"}"""),
        )
        assertEquals(
            "INVALID_CLIENT",
            TraktClient.devicePoll400FailureReason("""{"error":"INVALID_CLIENT"}"""),
        )
        // No raw code: a non-pending description/message alone still fails.
        assertEquals(
            "Invalid client credentials",
            TraktClient.devicePoll400FailureReason("""{"error_description":"Invalid client credentials"}"""),
        )
        assertEquals(
            "Device code expired",
            TraktClient.devicePoll400FailureReason("""{"message":"Device code expired"}"""),
        )
    }

    @Test
    fun `device poll 400 stays pending for pending codes opaque and malformed bodies`() {
        assertNull(TraktClient.devicePoll400FailureReason("""{"error":"authorization_pending"}"""))
        // A prose description accompanying a pending code must never fail the poll.
        assertNull(
            TraktClient.devicePoll400FailureReason(
                """{"error":"authorization_pending","error_description":"The user has not yet authorized this device"}""",
            ),
        )
        assertNull(
            TraktClient.devicePoll400FailureReason(
                """{"error":"slow_down","error_description":"Too many requests, slow down"}""",
            ),
        )
        assertNull(TraktClient.devicePoll400FailureReason("""{"error":"Authorization_Pending"}"""))
        assertNull(TraktClient.devicePoll400FailureReason("""{"error_description":"authorization_pending"}"""))
        // Opaque/malformed 400 bodies keep the old poll-to-deadline behavior.
        assertNull(TraktClient.devicePoll400FailureReason(""))
        assertNull(TraktClient.devicePoll400FailureReason("not json"))
        assertNull(TraktClient.devicePoll400FailureReason("""{"access_token":"x"}"""))
        assertNull(TraktClient.devicePoll400FailureReason("""{"error":null,"error_description":null}"""))
    }

    @Test
    fun `parseTokenError falls through JSON null fields instead of surfacing null literal`() {
        assertEquals(
            "invalid_client",
            TraktClient.parseTokenError("""{"error_description":null,"error":"invalid_client"}"""),
        )
        assertNull(TraktClient.parseTokenError("""{"error":null}"""))
        assertEquals("invalid_client", TraktClient.parseTokenErrorCode("""{"error":"Invalid_Client"}"""))
        assertNull(TraktClient.parseTokenErrorCode("""{"error":null}"""))
        assertNull(TraktClient.parseTokenErrorCode("""{"error_description":"invalid_client"}"""))
    }

    @Test
    fun `isTraktHost accepts only https trakt hosts`() {
        assertTrue(isTraktHost("https://trakt.tv/login"))
        assertTrue(isTraktHost("https://www.trakt.tv/oauth/authorize?response_type=code"))
        assertTrue(isTraktHost("https://app.trakt.tv/"))
        assertTrue(isTraktHost("https://api.trakt.tv/users/settings"))
        assertTrue(isTraktHost("HTTPS://APP.TRAKT.TV/dashboard"))
        assertTrue(isTraktHost("https://app.trakt.tv:443/dashboard"))

        // http downgrade is rejected even on a real Trakt hostname.
        assertFalse(isTraktHost("http://trakt.tv/login"))
        assertFalse(isTraktHost("http://app.trakt.tv/"))
        assertFalse(isTraktHost("https://trakt.tv.evil.example/"))
        assertFalse(isTraktHost("https://eviltrakt.tv/"))
        assertFalse(isTraktHost("https://trakt.tv@evil.example/"))
        assertFalse(isTraktHost("https://api.trakt.tv.evil.example/"))
        assertFalse(isTraktHost("trakt.tv/login"))
        assertFalse(isTraktHost(""))
        assertFalse(isTraktHost(null))
    }

    @Test
    fun `request client is call-timeout bounded while player client stays unbounded`() {
        // Http.request (Trakt poll included) must not hang forever on a
        // trickling server; playerClient serves streaming/downloads and
        // intentionally has no total call timeout.
        assertEquals(120_000, Http.requestClient.callTimeoutMillis())
        assertEquals(0, Http.playerClient.callTimeoutMillis())
    }
}
