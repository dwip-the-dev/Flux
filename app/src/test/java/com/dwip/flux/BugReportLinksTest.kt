package com.dwip.flux

import com.dwip.flux.ui.BugReportLinks
import org.junit.Assert.assertTrue
import org.junit.Test

class BugReportLinksTest {

    @Test
    fun `bug report url points at the repo new-issue page with prefilled form`() {
        val url = BugReportLinks.newBugReportUrl(
            version = "1.1.0",
            device = "Pixel 8",
            android = "Android 15 (API 35)",
        )
        assertTrue(url.startsWith("https://github.com/dwip-the-dev/Flux/issues/new?"))
        assertTrue(url.contains("title=%5BBug%5D%3A"))
        assertTrue(url.contains("labels=bug"))
        // The body asks the pinpoint questions.
        assertTrue(hasText(url, "What%20happened"))
        assertTrue(hasText(url, "Steps%20to%20reproduce"))
        assertTrue(hasText(url, "Screenshots"))
        assertTrue(hasText(url, "Device%20%26%20Android"))
        assertTrue(hasText(url, "Flux%20version"))
        assertTrue(hasText(url, "Pixel%208"))
        assertTrue(hasText(url, "Android%2015"))
        assertTrue(hasText(url, "1.1.0"))
    }

    @Test
    fun `empty inputs fall back to placeholders`() {
        val url = BugReportLinks.newBugReportUrl()
        assertTrue(hasText(url, "e.g.%20Pixel%208"))
        assertTrue(hasText(url, "e.g.%201.1.0"))
    }

    @Test
    fun `issue chooser url is the repo choose page`() {
        assertTrue(BugReportLinks.newIssueChooserUrl().endsWith("/issues/new/choose"))
    }

    @Test
    fun `encoding handles spaces and symbols`() {
        val encoded = BugReportLinks.encode("a b+c&d")
        assertTrue(encoded.contains("%20"))
        assertTrue(encoded.contains("%2B"))
        assertTrue(encoded.contains("%26"))
    }

    private fun hasText(haystack: String, needle: String): Boolean =
        haystack.contains(needle, ignoreCase = true)
}
