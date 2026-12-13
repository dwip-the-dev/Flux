package com.dwip.flux

import com.dwip.flux.data.VidSrcMoonGetterSource
import com.ead.lib.moongetter.MoonGetter
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Host-routing integration check: with Flux's factory list registered
 * (bundle minus Mega/Abyss/Vidguard/GoFile), MoonGetter's descriptor
 * routing must identify each supported host family without any network
 * extraction. Fixtures are upstream registry/factory-test URLs.
 */
class MoonGetterRoutingTest {

    @Test
    fun `known host urls route to their server names`() {
        VidSrcMoonGetterSource.ensureMoonGetterInitialized()
        val cases = mapOf(
            "https://streamtape.com/e/abc123XYZ/" to "Streamtape",
            "https://filemoon.sx/e/cvnd9zqj2i9w" to "Filemoon",
            "https://teresapoliticallearn.com/e/yo1xkhom61ev" to "Voe",
            "https://www.mp4upload.com/embed-abc12345.html" to "Mp4Upload",
            "https://doodstream.com/e/abcdef1234" to "Doodstream",
        )
        for ((url, expected) in cases) {
            assertEquals("route for $url", expected, MoonGetter.identifier(url))
        }
    }
}
