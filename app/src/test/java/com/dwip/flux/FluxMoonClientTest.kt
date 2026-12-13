package com.dwip.flux

import com.dwip.flux.data.FluxMoonClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FluxMoonClientTest {

    @Test
    fun `query params are appended to the existing query`() {
        val out = FluxMoonClient.appendQueryParams(
            "https://dood.stream/d/zz",
            mapOf("token" to "abc123", "expiry" to "999"),
        )
        assertEquals("https://dood.stream/d/zz?token=abc123&expiry=999", out)
    }

    @Test
    fun `query params append after existing params and are encoded`() {
        val out = FluxMoonClient.appendQueryParams(
            "https://streamtape.com/e/xyz?ref=home",
            mapOf("sig" to "a&b=c"),
        )
        assertTrue(out.startsWith("https://streamtape.com/e/xyz?ref=home&sig="))
        assertTrue(!out.contains("a&b=c"))
        assertTrue(out.contains("a%26b%3Dc"))
    }

    @Test
    fun `empty params leave the url untouched and invalid urls pass through`() {
        assertEquals(
            "https://voe.sx/e/qwerty",
            FluxMoonClient.appendQueryParams("https://voe.sx/e/qwerty", emptyMap()),
        )
        assertEquals(
            "not a url",
            FluxMoonClient.appendQueryParams("not a url", mapOf("a" to "1")),
        )
    }

    @Test
    fun `json object flattens to string form fields`() {
        val fields = FluxMoonClient.jsonToFormFields(
            """{"token":"abc","op":"download1","id":"1234","count":3,"hd":true}"""
        )
        assertEquals(
            mapOf(
                "token" to "abc",
                "op" to "download1",
                "id" to "1234",
                "count" to "3",
                "hd" to "true",
            ),
            fields,
        )
    }

    @Test
    fun `non-object json yields no form fields`() {
        assertTrue(FluxMoonClient.jsonToFormFields("""["a","b"]""").isEmpty())
        assertTrue(FluxMoonClient.jsonToFormFields("not json").isEmpty())
        assertTrue(FluxMoonClient.jsonToFormFields("").isEmpty())
    }

    @Test
    fun `nested values are skipped rather than stringified`() {
        val fields = FluxMoonClient.jsonToFormFields(
            """{"flat":"ok","nested":{"a":1},"list":[1,2]}"""
        )
        assertEquals(mapOf("flat" to "ok"), fields)
    }
}
