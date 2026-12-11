package com.dwip.flux

import com.dwip.flux.data.Http
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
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
}
