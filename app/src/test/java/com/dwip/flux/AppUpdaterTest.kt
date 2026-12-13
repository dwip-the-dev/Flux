package com.dwip.flux

import com.dwip.flux.data.AppUpdater
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    private fun release(version: String, prerelease: Boolean = true) = com.dwip.flux.data.AppRelease(
        tagName = "v$version",
        versionName = version,
        name = "Flux $version",
        body = "",
        htmlUrl = "https://github.com/dwip-the-dev/Flux/releases/tag/v$version",
        publishedAt = "",
        isPrerelease = prerelease,
        apkUrl = "https://github.com/dwip-the-dev/Flux/releases/download/v$version/app-release.apk",
        apkName = "app-release.apk",
    )

    @Test
    fun `stable candidate prefers the latest-stable entry when present`() {
        val stable = release("1.0.0", prerelease = false)
        val listed = listOf(release("0.1.0-beta.12"), stable)
        assertEquals(stable, AppUpdater.pickStableCandidate(stable, listed))
    }

    @Test
    fun `stable candidate falls back to newest overall when no stable exists`() {
        // Flux ships prereleases only: /releases/latest 404s, so the stable
        // channel must fall back to the version-maximum of the full list.
        val listed = listOf(
            release("0.1.0-beta.2"),
            release("0.1.0-beta.10"),
            release("0.1.0-beta.9"),
        )
        assertEquals("0.1.0-beta.10", AppUpdater.pickStableCandidate(null, listed)?.versionName)
        assertNull(AppUpdater.pickStableCandidate(null, emptyList()))
    }

    @Test
    fun `startup bypass defeats the 24h throttle but dismissal still applies elsewhere`() {
        val now = 100L * 24 * 60 * 60 * 1000
        val recent = now - 60_000L
        // Normal periodic check inside 24h: throttled.
        assertTrue(AppUpdater.shouldThrottle(false, false, false, recent, now))
        // Every-open startup check bypasses.
        assertFalse(AppUpdater.shouldThrottle(false, true, false, recent, now))
        // Force (manual) always bypasses; version change bypasses.
        assertFalse(AppUpdater.shouldThrottle(true, false, false, recent, now))
        assertFalse(AppUpdater.shouldThrottle(false, false, true, recent, now))
        // Expired or bogus last-check never throttles.
        assertFalse(AppUpdater.shouldThrottle(false, false, false, now - 48L * 60 * 60 * 1000, now))
        assertFalse(AppUpdater.shouldThrottle(false, false, false, 0L, now))
        assertFalse(AppUpdater.shouldThrottle(false, false, false, now + 60_000L, now))
    }

    @Test
    fun `parseLatestJson fixture parses fields and prefers arm64 apk over x86`() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "Flux 1.2.0",
              "body": "Bug fixes and performance improvements.",
              "html_url": "https://github.com/dwip-the-dev/Flux/releases/tag/v1.2.0",
              "published_at": "2026-01-02T03:04:05Z",
              "prerelease": false,
              "draft": false,
              "assets": [
                {
                  "name": "flux-1.2.0-x86_64.apk",
                  "browser_download_url": "https://github.com/dwip-the-dev/Flux/releases/download/v1.2.0/flux-1.2.0-x86_64.apk"
                },
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://github.com/dwip-the-dev/Flux/releases/download/v1.2.0/checksums.txt"
                },
                {
                  "name": "Flux-1.2.0-ARM64.apk",
                  "browser_download_url": "https://github.com/dwip-the-dev/Flux/releases/download/v1.2.0/Flux-1.2.0-ARM64.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdater.parseLatestJson(json)

        assertEquals("v1.2.0", release?.tagName)
        assertEquals("1.2.0", release?.versionName)
        assertEquals("Flux 1.2.0", release?.name)
        assertEquals("Bug fixes and performance improvements.", release?.body)
        assertEquals(
            "https://github.com/dwip-the-dev/Flux/releases/tag/v1.2.0",
            release?.htmlUrl,
        )
        assertEquals("2026-01-02T03:04:05Z", release?.publishedAt)
        assertEquals(false, release?.isPrerelease)
        // arm64 wins over the earlier x86_64 apk; matching is case-insensitive.
        assertEquals("Flux-1.2.0-ARM64.apk", release?.apkName)
        assertEquals(
            "https://github.com/dwip-the-dev/Flux/releases/download/v1.2.0/Flux-1.2.0-ARM64.apk",
            release?.apkUrl,
        )
    }

    @Test
    fun `parseLatestJson falls back for missing name body html and assets`() {
        val json = """
            {
              "tag_name": " V1.3.0 ",
              "body": null
            }
        """.trimIndent()

        val release = AppUpdater.parseLatestJson(json)

        assertEquals("V1.3.0", release?.tagName)
        assertEquals("1.3.0", release?.versionName)
        assertEquals("V1.3.0", release?.name) // name falls back to the tag
        assertEquals("", release?.body)
        assertEquals("", release?.htmlUrl)
        assertEquals("", release?.publishedAt)
        assertEquals(false, release?.isPrerelease)
        // A single release with no apk still parses; apk fields are null.
        assertNull(release?.apkUrl)
        assertNull(release?.apkName)
    }

    @Test
    fun `parseReleasesJson skips junk and no-apk entries and keeps API order`() {
        val json = """
            [
              {
                "tag_name": "v1.3.0",
                "name": "Flux 1.3.0 beta",
                "body": "Beta notes",
                "html_url": "https://github.com/dwip-the-dev/Flux/releases/tag/v1.3.0",
                "published_at": "2026-02-01T00:00:00Z",
                "prerelease": true,
                "assets": [
                  { "name": "flux-1.3.0-x86_64.apk",
                    "browser_download_url": "https://example.invalid/flux-1.3.0-x86_64.apk" },
                  { "name": "flux-1.3.0-arm64-v8a.apk",
                    "browser_download_url": "https://example.invalid/flux-1.3.0-arm64-v8a.apk" }
                ]
              },
              "junk not an object",
              42,
              {
                "name": "No tag at all",
                "assets": [
                  { "name": "flux.apk",
                    "browser_download_url": "https://example.invalid/flux.apk" }
                ]
              },
              {
                "tag_name": "v1.2.9",
                "assets": [
                  { "name": "checksums.txt",
                    "browser_download_url": "https://example.invalid/checksums.txt" },
                  { "name": "flux-1.2.9.aab",
                    "browser_download_url": "https://example.invalid/flux-1.2.9.aab" }
                ]
              },
              {
                "tag_name": "v9.9.9",
                "draft": true,
                "assets": [
                  { "name": "flux-9.9.9-arm64.apk",
                    "browser_download_url": "https://example.invalid/flux-9.9.9-arm64.apk" }
                ]
              },
              {
                "tag_name": "v1.2.0",
                "prerelease": false,
                "assets": [
                  { "name": "flux-1.2.0.APK",
                    "browser_download_url": "https://example.invalid/flux-1.2.0.APK" }
                ]
              },
              {}
            ]
        """.trimIndent()

        val releases = AppUpdater.parseReleasesJson(json)

        // Junk, tag-less, no-apk and draft entries are dropped; API order kept.
        assertEquals(listOf("v1.3.0", "v1.2.0"), releases.map { it.tagName })
        assertEquals(2, releases.size)

        val beta = releases[0]
        assertEquals("1.3.0", beta.versionName)
        assertTrue(beta.isPrerelease)
        assertEquals("flux-1.3.0-arm64-v8a.apk", beta.apkName)

        val stable = releases[1]
        assertEquals("1.2.0", stable.versionName)
        assertFalse(stable.isPrerelease)
        // No arm64 asset: the first (only) apk wins, extension case-insensitive.
        assertEquals("flux-1.2.0.APK", stable.apkName)
        assertEquals("https://example.invalid/flux-1.2.0.APK", stable.apkUrl)
    }

    @Test
    fun `parseRelease skips drafts and apk assets without a download url`() {
        val draft = JSONObject(
            """
            { "tag_name": "v2.0.0", "draft": true,
              "assets": [{ "name": "flux-arm64.apk",
                           "browser_download_url": "https://example.invalid/flux-arm64.apk" }] }
            """.trimIndent(),
        )
        assertNull(AppUpdater.parseRelease(draft))

        val release = AppUpdater.parseRelease(
            JSONObject(
                """
                { "tag_name": "v1.4.0",
                  "assets": [
                    42,
                    { "name": "flux-1.4.0-arm64.apk" },
                    { "name": "flux-1.4.0-arm64.apk",
                      "browser_download_url": "https://example.invalid/flux-1.4.0-arm64.apk" }
                  ] }
                """.trimIndent(),
            ),
        )

        assertEquals("v1.4.0", release?.tagName)
        assertEquals("flux-1.4.0-arm64.apk", release?.apkName)
        assertEquals("https://example.invalid/flux-1.4.0-arm64.apk", release?.apkUrl)
    }

    @Test
    fun `compareVersions compares numeric cores`() {
        // Newer / older, including numeric (not lexicographic) comparison.
        assertTrue(AppUpdater.compareVersions("1.1.0", "1.2.0") < 0)
        assertTrue(AppUpdater.compareVersions("1.2.0", "1.1.0") > 0)
        assertTrue(AppUpdater.compareVersions("v1.10.0", "1.9.9") > 0)
        assertTrue(AppUpdater.compareVersions("V1.10.0", "1.9.9") > 0)
        assertTrue(AppUpdater.compareVersions("2.0", "1.999") > 0)
        assertTrue(AppUpdater.compareVersions("1.999", "2.0") < 0)

        // Missing trailing components count as 0.
        assertEquals(0, AppUpdater.compareVersions("1.1", "1.1.0"))
        assertEquals(0, AppUpdater.compareVersions("1.1.0", "1.1"))
        assertEquals(0, AppUpdater.compareVersions("v1.2.0", "1.2"))
        assertEquals(0, AppUpdater.compareVersions("01.02", "1.2"))

        // Prerelease suffixes rank below the release of the same core, and
        // compare token-wise (numeric tokens numerically).
        assertTrue(AppUpdater.compareVersions("1.2-beta1", "1.2") < 0)
        assertTrue(AppUpdater.compareVersions("1.2", "1.2-beta1") > 0)
        assertTrue(AppUpdater.compareVersions("1.2-beta1", "1.2.0") < 0)
        assertTrue(AppUpdater.compareVersions("1.2-rc.2", "1.2") < 0)
        assertTrue(AppUpdater.compareVersions("1.2.1", "1.2-beta1") > 0)
        assertTrue(AppUpdater.compareVersions("0.1.0-beta.5", "0.1.0-beta.4") > 0)
        assertTrue(AppUpdater.compareVersions("0.1.0-beta.4", "0.1.0-beta.5") < 0)
        assertTrue(AppUpdater.compareVersions("0.1.0-beta.10", "0.1.0-beta.2") > 0)
        assertEquals(0, AppUpdater.compareVersions("0.1.0-beta.5", "0.1.0-beta.5"))

        // Other non-digit separators split numeric components the same way.
        assertEquals(0, AppUpdater.compareVersions("1_2_0", "1.2.0"))
        assertEquals(0, AppUpdater.compareVersions("1-2", "1.2.0"))
        assertEquals(0, AppUpdater.compareVersions("1.2+build5", "1.2"))

        // Blank versions have an empty core.
        assertEquals(0, AppUpdater.compareVersions("", ""))
        assertTrue(AppUpdater.compareVersions("", "1.0") < 0)
        assertTrue(AppUpdater.compareVersions("1.0", "") > 0)
    }

    @Test
    fun `isNewer is true only for a strictly newer candidate`() {
        assertTrue(AppUpdater.isNewer(current = "1.1.0", candidate = "1.2.0"))
        assertTrue(AppUpdater.isNewer(current = "1.9.9", candidate = "v1.10.0"))
        assertTrue(AppUpdater.isNewer(current = "", candidate = "1.0.0"))

        assertFalse(AppUpdater.isNewer(current = "1.2.0", candidate = "1.2.0"))
        assertFalse(AppUpdater.isNewer(current = "1.2.0", candidate = "1.1.9"))
        assertFalse(AppUpdater.isNewer(current = "1.2.0", candidate = "1.2-beta1"))
        // Regression: same-core beta bumps must be detected as updates.
        assertTrue(AppUpdater.isNewer(current = "0.1.0-beta.4", candidate = "0.1.0-beta.5"))
        assertTrue(AppUpdater.isNewer(current = "0.1.0-beta.5", candidate = "0.1.0"))
        assertFalse(AppUpdater.isNewer(current = "0.1.0-beta.5", candidate = "0.1.0-beta.4"))
        assertFalse(AppUpdater.isNewer(current = "1.2.0", candidate = ""))
        assertFalse(AppUpdater.isNewer(current = "1.2.0", candidate = "   "))
    }

    @Test
    fun `malformed inputs return null or empty and never throw`() {
        val malformedLatest = listOf(
            "",
            "   ",
            "not json",
            "<html>503</html>",
            "[]",
            "{}",
            """{"tag_name":""}""",
            """{"tag_name":"   "}""",
            """{"tag_name":"v"}""",
            """{"tag_name":null}""",
            """{"name":"Flux","prerelease":false}""",
            """[{"tag_name":"v1.2.0"}]""",
        )
        for (input in malformedLatest) {
            assertNull("latest input=$input", AppUpdater.parseLatestJson(input))
        }

        val malformedReleases = listOf(
            "",
            "   ",
            "not json",
            "<html>503</html>",
            "{}",
            """{"tag_name":"v1.2.0"}""",
            "[]",
            "[42]",
            """["junk"]""",
            """[{}]""",
            """[{"tag_name":""}]""",
            """[{"tag_name":"v1.2.0"}]""", // parses as a release, but has no apk
        )
        for (input in malformedReleases) {
            assertTrue(
                "releases input=$input",
                AppUpdater.parseReleasesJson(input).isEmpty(),
            )
        }
    }

    @Test
    fun `compareVersions compares undotted prerelease numbers numerically`() {
        // "beta10" must outrank "beta2" (numeric), not lose lexically
        // ("beta2" > "beta10" as raw strings).
        assertTrue(AppUpdater.compareVersions("0.1.0-beta10", "0.1.0-beta2") > 0)
        assertTrue(AppUpdater.compareVersions("0.1.0-beta2", "0.1.0-beta10") < 0)
        assertTrue(AppUpdater.compareVersions("1.0-rc10", "1.0-rc2") > 0)
        // Undotted and dotted spellings of the same prerelease are equal.
        assertEquals(0, AppUpdater.compareVersions("0.1.0-beta2", "0.1.0-beta.2"))
        assertEquals(0, AppUpdater.compareVersions("0.1.0-beta.10", "0.1.0-beta10"))
        // And isNewer follows suit for same-core beta bumps without dots.
        assertTrue(AppUpdater.isNewer(current = "0.1.0-beta9", candidate = "0.1.0-beta10"))
        assertFalse(AppUpdater.isNewer(current = "0.1.0-beta10", candidate = "0.1.0-beta9"))
    }

    @Test
    fun `fetchUrl selects the beta list or the stable latest endpoint`() {
        assertEquals("dwip-the-dev/Flux", AppUpdater.REPO)
        assertEquals(
            "https://api.github.com/repos/dwip-the-dev/Flux/releases/latest",
            AppUpdater.fetchUrl("stable"),
        )
        assertEquals(
            "https://api.github.com/repos/dwip-the-dev/Flux/releases/latest",
            AppUpdater.fetchUrl(""),
        )
        assertEquals(
            "https://api.github.com/repos/dwip-the-dev/Flux/releases?per_page=10",
            AppUpdater.fetchUrl("beta"),
        )
        assertEquals(
            "https://api.github.com/repos/dwip-the-dev/Flux/releases?per_page=10",
            AppUpdater.fetchUrl(" Beta "),
        )
    }
}
