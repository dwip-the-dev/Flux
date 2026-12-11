package com.dwip.flux

import com.dwip.flux.data.AniListClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AniListOAuthTest {

    @Test
    fun `oauth consts are the authorize url and default redirect uri`() {
        assertEquals(
            "https://anilist.co/api/v2/oauth/authorize",
            AniListClient.OAUTH_AUTHORIZE_URL,
        )
        assertEquals("flux://anilist-auth", AniListClient.DEFAULT_REDIRECT_URI)
    }

    @Test
    fun `authorize url carries encoded redirect, token response type and trimmed client id`() {
        val url = AniListClient.buildAuthorizeUrl("  12345  ")
        assertTrue(url.startsWith("https://anilist.co/api/v2/oauth/authorize?"))
        assertTrue(url.contains("client_id=12345"))
        assertTrue(url.contains("redirect_uri=flux%3A%2F%2Fanilist-auth"))
        assertTrue(url.contains("response_type=token"))
        assertEquals(
            "https://anilist.co/api/v2/oauth/authorize" +
                "?client_id=12345" +
                "&redirect_uri=flux%3A%2F%2Fanilist-auth" +
                "&response_type=token",
            url,
        )
    }

    @Test
    fun `authorize url encodes a custom redirect uri`() {
        val url = AniListClient.buildAuthorizeUrl(
            clientId = "abc",
            redirectUri = "https://example.com/cb?x=1 y",
        )
        assertTrue(url.contains("client_id=abc"))
        assertTrue(
            url.contains("redirect_uri=https%3A%2F%2Fexample.com%2Fcb%3Fx%3D1%20y")
        )
        assertTrue(url.contains("response_type=token"))
    }

    @Test
    fun `access token parses from fragment`() {
        assertEquals(
            "XYZ",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth#access_token=XYZ&token_type=Bearer"
            ),
        )
        assertEquals(
            "XYZ",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth#token_type=Bearer&access_token=XYZ&expires_in=3600"
            ),
        )
    }

    @Test
    fun `access token parses from query`() {
        assertEquals(
            "XYZ",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth?access_token=XYZ"
            ),
        )
        assertEquals(
            "XYZ",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth?foo=1&access_token=XYZ&token_type=Bearer"
            ),
        )
    }

    @Test
    fun `fragment token wins over query token and query is the fallback`() {
        assertEquals(
            "FRAG",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth?access_token=QUERY#access_token=FRAG"
            ),
        )
        assertEquals(
            "QUERY",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth?access_token=QUERY#foo=bar"
            ),
        )
    }

    @Test
    fun `access token handles trailing junk paths`() {
        assertEquals(
            "XYZ",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth/callback#access_token=XYZ&token_type=Bearer"
            ),
        )
        assertEquals(
            "XYZ",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth/callback?access_token=XYZ"
            ),
        )
    }

    @Test
    fun `access token url-decodes percent and plus encoded values`() {
        assertEquals(
            "abc def",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth#access_token=abc%20def"
            ),
        )
        assertEquals(
            "abc def",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth?access_token=abc+def"
            ),
        )
        assertEquals(
            "a/b+c",
            AniListClient.parseAccessTokenFromRedirect(
                "flux://anilist-auth#access_token=a%2Fb%2Bc"
            ),
        )
    }

    @Test
    fun `access token missing blank malformed and null urls give null`() {
        val cases = listOf(
            null,
            "",
            "   ",
            "not a url",
            "://",
            "flux://anilist-auth",
            "flux://anilist-auth#",
            "flux://anilist-auth?",
            "flux://anilist-auth#token_type=Bearer",
            "flux://anilist-auth?token_type=Bearer",
            "flux://anilist-auth#access_token",
            "flux://anilist-auth#access_token=",
            "flux://anilist-auth#access_token=&token_type=Bearer",
            "flux://anilist-auth#access_token=%20%20",
            "flux://anilist-auth?access_token=+",
            "https://google.com/#access_token=",
        )
        for (url in cases) {
            assertNull("url=$url", AniListClient.parseAccessTokenFromRedirect(url))
            assertNull("full url=$url", AniListClient.parseOAuthTokenFromRedirect(url))
        }
    }

    @Test
    fun `full token parses token type and expires_in from fragment`() {
        val token = AniListClient.parseOAuthTokenFromRedirect(
            "flux://anilist-auth#access_token=XYZ&token_type=Bearer&expires_in=31536000"
        )
        assertEquals(
            AniListClient.AniListOAuthToken(
                accessToken = "XYZ",
                tokenType = "Bearer",
                expiresInSec = 31536000,
            ),
            token,
        )
    }

    @Test
    fun `full token parses token type and expires_in from query number-ish value`() {
        val token = AniListClient.parseOAuthTokenFromRedirect(
            "flux://anilist-auth?access_token=XYZ&token_type=Bearer&expires_in=3600"
        )
        assertEquals("XYZ", token?.accessToken)
        assertEquals("Bearer", token?.tokenType)
        assertEquals(3600, token?.expiresInSec)
    }

    @Test
    fun `full token tolerates missing or malformed expires_in and token_type`() {
        val bare = AniListClient.parseOAuthTokenFromRedirect(
            "flux://anilist-auth#access_token=XYZ"
        )
        assertEquals("XYZ", bare?.accessToken)
        assertNull(bare?.tokenType)
        assertNull(bare?.expiresInSec)

        val malformed = AniListClient.parseOAuthTokenFromRedirect(
            "flux://anilist-auth#access_token=XYZ&token_type=&expires_in=soon"
        )
        assertEquals("XYZ", malformed?.accessToken)
        assertNull(malformed?.tokenType)
        assertNull(malformed?.expiresInSec)
    }

    @Test
    fun `isOAuthRedirect matches default redirect case-insensitively`() {
        assertTrue(
            AniListClient.isOAuthRedirect(
                "flux://anilist-auth#access_token=XYZ&token_type=Bearer"
            )
        )
        assertTrue(AniListClient.isOAuthRedirect("flux://anilist-auth?access_token=XYZ"))
        assertTrue(AniListClient.isOAuthRedirect("flux://anilist-auth"))
        assertTrue(AniListClient.isOAuthRedirect("FLUX://ANILIST-AUTH#access_token=XYZ"))
        assertTrue(AniListClient.isOAuthRedirect("  flux://anilist-auth#access_token=XYZ  "))
    }

    @Test
    fun `isOAuthRedirect is false for other urls null and blank`() {
        assertFalse(AniListClient.isOAuthRedirect("https://google.com"))
        assertFalse(AniListClient.isOAuthRedirect("https://anilist.co/api/v2/oauth/authorize"))
        assertFalse(AniListClient.isOAuthRedirect(null))
        assertFalse(AniListClient.isOAuthRedirect(""))
        assertFalse(AniListClient.isOAuthRedirect("   "))
    }

    @Test
    fun `isOAuthRedirect honours a custom redirect uri`() {
        assertTrue(
            AniListClient.isOAuthRedirect(
                "myapp://cb#access_token=XYZ",
                redirectUri = "myapp://cb",
            )
        )
        assertFalse(
            AniListClient.isOAuthRedirect(
                "flux://anilist-auth#access_token=XYZ",
                redirectUri = "myapp://cb",
            )
        )
    }
}
