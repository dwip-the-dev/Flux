package com.dwip.flux

import com.dwip.flux.data.Http
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/**
 * DNS-rebinding guard: a public hostname must not be fetched when DNS answers
 * with a private/loopback/metadata address. Literal-IP LAN URLs and `.local`
 * mDNS names are deliberate exceptions (TorrServe, Plex, local addons).
 */
class HttpDnsGuardTest {

    private fun answer(vararg ips: String) = ips.map { InetAddress.getByName(it) }

    @Test
    fun `public hostname resolving to private address is blocked`() {
        assertTrue(Http.hasPrivateDnsAnswer("evil.example", answer("127.0.0.1")))
        assertTrue(Http.hasPrivateDnsAnswer("evil.example", answer("192.168.1.5")))
        assertTrue(Http.hasPrivateDnsAnswer("evil.example", answer("169.254.169.254")))
        assertTrue(Http.hasPrivateDnsAnswer("evil.example", answer("8.8.8.8", "10.0.0.5")))
        assertTrue(Http.hasPrivateDnsAnswer("evil.example", answer("::1")))
        // IPv4-mapped and NAT64-wrapped loopback.
        assertTrue(Http.hasPrivateDnsAnswer("evil.example", answer("::ffff:127.0.0.1")))
        assertTrue(Http.hasPrivateDnsAnswer("evil.example", answer("64:ff9b::7f00:1")))
    }

    @Test
    fun `public hostname with public answers is allowed`() {
        assertFalse(Http.hasPrivateDnsAnswer("cdn.example", answer("8.8.8.8")))
        assertFalse(Http.hasPrivateDnsAnswer("cdn.example", answer("2606:4700::1111")))
    }

    @Test
    fun `literal lan hosts and local names stay usable`() {
        assertFalse(Http.hasPrivateDnsAnswer("192.168.1.5", answer("192.168.1.5")))
        assertFalse(Http.hasPrivateDnsAnswer("127.0.0.1", answer("127.0.0.1")))
        assertFalse(Http.hasPrivateDnsAnswer("torrserve.local", answer("192.168.1.5")))
    }

    @Test
    fun `empty answer fails closed`() {
        assertTrue(Http.hasPrivateDnsAnswer("cdn.example", emptyList()))
    }
}
