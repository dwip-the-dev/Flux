package com.dwip.flux

import com.dwip.flux.data.Http
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpHardeningTest {

    // Unique domain per test: Http.cookieJar is a shared singleton with no reset.

    @Test
    fun `Domain cookie saved from subdomain is sent to sibling subdomain`() {
        val origin = "https://www.flux-domain-cookie.com/".toHttpUrl()
        val cookie = Cookie.parse(origin, "sid=abc; Domain=flux-domain-cookie.com; Path=/")
        assertNotNull(cookie)
        Http.cookieJar.saveFromResponse(origin, listOf(cookie!!))

        val loaded = Http.cookieJar.loadForRequest("https://api.flux-domain-cookie.com/".toHttpUrl())
        assertTrue(loaded.any { it.name == "sid" && it.value == "abc" })
    }

    @Test
    fun `host-only cookie is not sent to sibling subdomain`() {
        val origin = "https://www.flux-hostonly-cookie.com/".toHttpUrl()
        val cookie = Cookie.parse(origin, "hostonly=xyz; Path=/")
        assertNotNull(cookie)
        Http.cookieJar.saveFromResponse(origin, listOf(cookie!!))

        val sibling = Http.cookieJar.loadForRequest("https://api.flux-hostonly-cookie.com/".toHttpUrl())
        assertTrue(sibling.none { it.name == "hostonly" })

        val sameHost = Http.cookieJar.loadForRequest("https://www.flux-hostonly-cookie.com/".toHttpUrl())
        assertTrue(sameHost.any { it.name == "hostonly" && it.value == "xyz" })
    }

    @Test
    fun `setCookie with Domain attribute is sent to sibling subdomain`() {
        Http.setCookie(
            "https://www.flux-setcookie.com/",
            "via=1; Domain=flux-setcookie.com; Path=/",
        )

        val loaded = Http.cookieJar.loadForRequest("https://api.flux-setcookie.com/".toHttpUrl())
        assertTrue(loaded.any { it.name == "via" && it.value == "1" })
    }

    @Test
    fun `public suffix Domain cookie is never stored or sent to other hosts`() {
        // Builder-made cookie bypasses Cookie.parse, so the jar itself must
        // reject Domain=com (would otherwise match every .com host).
        val origin = "https://www.flux-psfx.com/".toHttpUrl()
        val cookie = Cookie.Builder().name("psfx2").value("1").domain("com").path("/").build()
        Http.cookieJar.saveFromResponse(origin, listOf(cookie))

        val loaded = Http.cookieJar.loadForRequest("https://other.flux-psfx.com/".toHttpUrl())
        assertTrue(loaded.none { it.name == "psfx2" })
        assertTrue(Http.isPublicSuffixDomain("com"))
        assertTrue(Http.isPublicSuffixDomain("co.uk"))
        assertFalse(Http.isPublicSuffixDomain("flux-psfx.com"))
        assertFalse(Http.isPublicSuffixDomain("sub.flux-psfx.com"))
    }

    @Test
    fun `cookie for unrelated domain is rejected on save`() {
        val origin = "https://evil.flux-crosshost.com/".toHttpUrl()
        val cookie = Cookie.Builder().name("bad").value("1")
            .domain("flux-crossvictim.com").path("/").build()
        Http.cookieJar.saveFromResponse(origin, listOf(cookie))

        val loaded = Http.cookieJar.loadForRequest("https://flux-crossvictim.com/".toHttpUrl())
        assertTrue(loaded.none { it.name == "bad" })
    }

    @Test
    fun `expired deletion cookie removes existing cookie`() {
        Http.setCookie("https://www.flux-delcookie.com/", "del=1; Path=/")
        val before = Http.cookieJar.loadForRequest("https://www.flux-delcookie.com/".toHttpUrl())
        assertTrue(before.any { it.name == "del" && it.value == "1" })

        Http.setCookie("https://www.flux-delcookie.com/", "del=; Max-Age=0; Path=/")
        val after = Http.cookieJar.loadForRequest("https://www.flux-delcookie.com/".toHttpUrl())
        assertTrue(after.none { it.name == "del" })
    }

    @Test
    fun `cookie store is capped per domain`() {
        for (i in 0 until 105) {
            Http.setCookie("https://www.flux-capcookie.com/", "c$i=v$i; Path=/")
        }
        val loaded = Http.cookieJar.loadForRequest("https://www.flux-capcookie.com/".toHttpUrl())
        assertEquals(100, loaded.size)
        assertTrue(loaded.none { it.name == "c0" })
        assertTrue(loaded.any { it.name == "c104" && it.value == "v104" })
    }

    @Test
    fun `Secure cookie is not loaded for http requests`() {
        Http.setCookie("https://www.flux-securecookie.com/", "sec=1; Secure; Path=/")
        val plain = Http.cookieJar.loadForRequest("http://www.flux-securecookie.com/".toHttpUrl())
        assertTrue(plain.none { it.name == "sec" })
        val tls = Http.cookieJar.loadForRequest("https://www.flux-securecookie.com/".toHttpUrl())
        assertTrue(tls.any { it.name == "sec" && it.value == "1" })
    }

    @Test
    fun `non-public literal hosts are classified`() {
        val nonPublic = listOf(
            "127.0.0.1", "127.5.0.9", "localhost", "foo.localhost", "10.0.0.5",
            "172.16.0.1", "172.31.255.255", "192.168.1.1", "169.254.169.254",
            "0.0.0.0", "100.64.1.1", "::1", "fe80::1", "fd00::1", "::ffff:7f00:1",
            "metadata.google.internal",
        )
        nonPublic.forEach { assertTrue("$it should be non-public", Http.isNonPublicHost(it)) }

        val pub = listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "example.com", "2606:4700::1")
        pub.forEach { assertFalse("$it should be public", Http.isNonPublicHost(it)) }
    }

    @Test
    fun `public to non-public redirect is blocked but private to private is not`() {
        val pub = "https://example.com/a".toHttpUrl()
        val lan = "http://192.168.1.1/admin".toHttpUrl()
        val loop = "http://127.0.0.1:8090/x".toHttpUrl()
        val lan2 = "http://192.168.1.2/other".toHttpUrl()
        assertTrue(Http.isPublicToNonPublicRedirect(pub, lan))
        assertTrue(Http.isPublicToNonPublicRedirect(pub, loop))
        assertFalse(Http.isPublicToNonPublicRedirect(lan, lan2))
        assertFalse(Http.isPublicToNonPublicRedirect(pub, "https://cdn.example.com/a".toHttpUrl()))
    }

    @Test
    fun `credentials forward only same host without https downgrade`() {
        val httpsA = "https://a.flux-fwd.com/x".toHttpUrl()
        val httpsB = "https://b.flux-fwd.com/x".toHttpUrl()
        val httpA = "http://a.flux-fwd.com/x".toHttpUrl()
        assertTrue(Http.mayForwardCredentials(httpsA, httpsA))
        assertFalse(Http.mayForwardCredentials(httpsA, httpsB))
        assertFalse(Http.mayForwardCredentials(httpsA, httpA))
        assertTrue(Http.mayForwardCredentials(httpA, httpsA))
    }

    @Test
    fun `cross-origin referer is stripped to origin`() {
        val prev = "https://a.flux-ref.com/path?q=secret123".toHttpUrl()
        val cross = "https://b.flux-ref.com/x".toHttpUrl()
        val same = "https://a.flux-ref.com/other".toHttpUrl()
        assertEquals("https://a.flux-ref.com/", Http.refererForNextHop(prev, cross))
        assertEquals(prev.toString(), Http.refererForNextHop(prev, same))
    }

    @Test
    fun `header and method validation rejects CRLF and separators`() {
        assertTrue(Http.isValidHeader("X-Test", "ok"))
        assertFalse(Http.isValidHeader("Bad Name", "ok"))
        assertFalse(Http.isValidHeader("X-Test", "a\r\nInjected: 1"))
        assertFalse(Http.isValidHeader("X-Test", "a\u0001b"))
        assertTrue(Http.isValidMethod("POST"))
        assertFalse(Http.isValidMethod("PO ST"))
        assertFalse(Http.isValidMethod("GET\r\n"))
    }

    @Test
    fun `sensitive headers are recognised for cross-origin stripping`() {
        assertTrue(Http.isSensitiveHeader("Authorization"))
        assertTrue(Http.isSensitiveHeader("X-Plex-Token"))
        assertTrue(Http.isSensitiveHeader("X-Emby-Token"))
        assertTrue(Http.isSensitiveHeader("Cookie"))
        assertTrue(Http.isSensitiveHeader("trakt-api-key"))
        assertFalse(Http.isSensitiveHeader("Accept"))
        assertFalse(Http.isSensitiveHeader("User-Agent"))
        assertFalse(Http.isSensitiveHeader("Referer"))
    }

    @Test
    fun `cleanRequestHeaders drops invalid and wire-unsafe headers`() {
        val cleaned = Http.cleanRequestHeaders(
            mapOf(
                "Authorization" to "Bearer x",
                "X-Ok" to "fine",
                "Host" to "evil.example",
                "Content-Length" to "5",
                "Bad Name" to "y",
                "X-Bad" to "a\nb",
            ),
        )
        assertEquals("Bearer x", cleaned["Authorization"])
        assertEquals("fine", cleaned["X-Ok"])
        assertEquals(2, cleaned.size)
    }

    @Test
    fun `url input rejects backslash and control chars`() {
        assertTrue(Http.isAcceptableUrlInput("https://example.com/a?b=c"))
        assertFalse(Http.isAcceptableUrlInput("https://example.com/a\\b"))
        assertFalse(Http.isAcceptableUrlInput("https://example.com/\r\n"))
    }
}
