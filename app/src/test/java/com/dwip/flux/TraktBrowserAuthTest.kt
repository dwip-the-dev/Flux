package com.dwip.flux

import com.dwip.flux.data.TraktClient
import org.junit.Assert.assertEquals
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
        assertNull(TraktClient.resolveBrowserCredentials("only-id", ""))
        assertNull(TraktClient.resolveBrowserCredentials("", "only-secret"))
        assertNull(TraktClient.resolveBrowserCredentials("  ", "  "))
    }
}
