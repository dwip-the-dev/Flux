package com.dwip.flux

import com.dwip.flux.data.AppUpdater
import com.dwip.flux.data.BackupRestore
import com.dwip.flux.data.ExternalPlayerIntents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live-patch tests for the deep-link/updater/backup/external-player surface:
 * hostile release payloads, hostile backup documents, and addon-supplied
 * subtitle URLs must never reach a download, installer, plugin fetch, file
 * delete/write, or external player with their schemes intact.
 */
class LivePatchDeepLinkTest {

    // ---- AppUpdater ----

    private fun releaseJson(apkUrl: String, digest: String? = null, htmlUrl: String = "https://github.com/dwip-the-dev/Flux/releases/tag/v9.9.9"): String {
        val digestField = if (digest == null) "" else ",\"digest\":\"$digest\""
        return """
            {
              "tag_name": "v9.9.9",
              "html_url": "$htmlUrl",
              "assets": [
                { "name": "flux-9.9.9-arm64.apk",
                  "browser_download_url": "$apkUrl"$digestField }
              ]
            }
        """.trimIndent()
    }

    @Test
    fun `cleartext apk asset url is not usable`() {
        val release = AppUpdater.parseLatestJson(
            releaseJson("http://example.invalid/flux-9.9.9-arm64.apk"),
        )
        assertNull(release?.apkUrl)
        assertNull(release?.apkName)
        assertNull(release?.apkSha256)
    }

    @Test
    fun `https apk asset keeps url and parses sha256 digest`() {
        val hex = "a".repeat(64)
        val prefixed = AppUpdater.parseLatestJson(
            releaseJson("https://example.invalid/flux.apk", digest = "sha256:$hex"),
        )
        assertEquals("https://example.invalid/flux.apk", prefixed?.apkUrl)
        assertEquals(hex, prefixed?.apkSha256)

        val bare = AppUpdater.parseLatestJson(
            releaseJson("https://example.invalid/flux.apk", digest = hex.uppercase()),
        )
        assertEquals(hex, bare?.apkSha256)

        val junk = AppUpdater.parseLatestJson(
            releaseJson("https://example.invalid/flux.apk", digest = "md5:zzz"),
        )
        assertNull(junk?.apkSha256)
    }

    @Test
    fun `non-https html_url is dropped`() {
        for (bad in listOf("javascript:alert(1)", "intent://x#Intent;scheme=https;end", "http://example.invalid/x")) {
            val release = AppUpdater.parseLatestJson(releaseJson("https://example.invalid/flux.apk", htmlUrl = bad))
            assertEquals("", release?.htmlUrl)
        }
        val ok = AppUpdater.parseLatestJson(releaseJson("https://example.invalid/flux.apk"))
        assertTrue(ok?.htmlUrl?.startsWith("https://github.com/") == true)
    }

    @Test
    fun `updateApkFileName can never traverse`() {
        for (hostile in listOf("../../etc/passwd", "..\\..\\win", "/abs/path", "v1/../../x", "..", "...")) {
            val name = AppUpdater.updateApkFileName(hostile)
            assertFalse("slash in $name", '/' in name)
            assertFalse("backslash in $name", '\\' in name)
            assertFalse("dot-dot in $name", ".." in name)
            assertTrue(name.endsWith(".apk"))
        }
        assertEquals("flux-1.2.0.apk", AppUpdater.updateApkFileName("1.2.0"))
        assertEquals("flux-0.1.0-beta.10.apk", AppUpdater.updateApkFileName("0.1.0-beta.10"))
        assertEquals("flux-update.apk", AppUpdater.updateApkFileName("   "))
        assertEquals("flux-update.apk", AppUpdater.updateApkFileName("../.."))
    }

    @Test
    fun `sha256HexMatches accepts the empty-string vector and rejects others`() {
        val emptyDigest = java.security.MessageDigest.getInstance("SHA-256").digest(ByteArray(0))
        assertTrue(
            AppUpdater.sha256HexMatches(
                emptyDigest,
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ),
        )
        assertTrue(
            AppUpdater.sha256HexMatches(
                emptyDigest,
                "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855",
            ),
        )
        assertFalse(AppUpdater.sha256HexMatches(emptyDigest, "0".repeat(64)))
    }

    // ---- BackupRestore ----

    private fun restored(entries: Map<String, Any?>) =
        BackupRestore.parseBackupJson(BackupRestore.buildBackupJson(entries, 1L))!!

    @Test
    fun `backup drops non-http base urls and non-content tree uris`() {
        val parsed = restored(
            mapOf<String, Any?>(
                "torrserve_url" to "javascript:alert(1)",
                "hdhub_base_url" to "file:///etc/passwd",
                "yts_base_url" to "https://yts.example",
                "knaben_base_url" to "  http://knaben.example/  ",
                "dl_tree_uri" to "file:///storage/emulated/0/Download",
                "theme_preset" to "dark",
            ),
        )
        assertFalse(parsed.entries.containsKey("torrserve_url"))
        assertFalse(parsed.entries.containsKey("hdhub_base_url"))
        assertEquals("https://yts.example", parsed.entries["yts_base_url"])
        assertEquals("http://knaben.example/", parsed.entries["knaben_base_url"])
        assertFalse(parsed.entries.containsKey("dl_tree_uri"))
        assertEquals("dark", parsed.entries["theme_preset"])

        val contentTree = restored(mapOf<String, Any?>("dl_tree_uri" to "content://com.android.externalstorage.documents/tree/primary%3ADownload"))
        assertTrue(contentTree.entries["dl_tree_uri"].toString().startsWith("content://"))
    }

    @Test
    fun `backup drops embedded plugin and addon entries with non-http urls`() {
        val nuvio = JSONArray()
            .put(JSONObject().put("id", "evil").put("scriptUrl", "javascript:alert(1)"))
            .put(JSONObject().put("id", "ok").put("scriptUrl", "https://plugins.example/ok.js").put("enabled", true))
            .put(JSONObject().put("id", "missing"))
        val addons = JSONArray()
            .put(JSONObject().put("id", "a").put("baseUrl", "httpfoo://evil.example"))
            .put(JSONObject().put("id", "b").put("baseUrl", "https://addon.example"))
        val cloud = JSONArray()
            .put(JSONObject().put("id", "c").put("pluginUrl", "file:///sdcard/evil.cs3"))

        val parsed = restored(
            mapOf<String, Any?>(
                "nuvio_plugins_v1" to nuvio.toString(),
                "stremio_addons_v3" to addons.toString(),
                "cloudstream_plugins_v1" to cloud.toString(),
            ),
        )

        val nuvioKept = JSONArray(parsed.entries["nuvio_plugins_v1"].toString())
        assertEquals(1, nuvioKept.length())
        assertEquals("ok", nuvioKept.getJSONObject(0).optString("id"))

        val addonsKept = JSONArray(parsed.entries["stremio_addons_v3"].toString())
        assertEquals(1, addonsKept.length())
        assertEquals("b", addonsKept.getJSONObject(0).optString("id"))

        val cloudKept = JSONArray(parsed.entries["cloudstream_plugins_v1"].toString())
        assertEquals(0, cloudKept.length())
    }

    @Test
    fun `backup forces restored downloads paused and strips unsafe local file paths`() {
        fun task(id: String, status: String, localUri: String?): JSONObject {
            val o = JSONObject().put("id", id).put("status", status).put("url", "https://example.invalid/$id.mp4")
            if (localUri != null) o.put("localUri", localUri)
            return o
        }
        val queue = JSONArray()
            .put(task("internal", "DOWNLOADING", "file:///data/data/com.dwip.flux/shared_prefs/flux_prefs.xml"))
            .put(task("external-ok", "QUEUED", "file:///storage/emulated/0/Android/data/com.dwip.flux/files/Download/Flux/movie.mp4"))
            .put(task("saf", "QUEUED", "content://com.android.externalstorage.documents/tree/primary%3ADownload/document/primary%3ADownload%2Fmovie.mp4"))
            .put(task("none", "COMPLETED", null))
        val parsed = restored(mapOf<String, Any?>("downloads_v1" to queue.toString()))

        val kept = JSONArray(parsed.entries["downloads_v1"].toString())
        assertEquals(4, kept.length())
        assertEquals("PAUSED", kept.getJSONObject(0).optString("status"))
        assertEquals("PAUSED", kept.getJSONObject(1).optString("status"))
        assertEquals("PAUSED", kept.getJSONObject(2).optString("status"))
        assertEquals("COMPLETED", kept.getJSONObject(3).optString("status"))
        assertFalse(kept.getJSONObject(0).has("localUri"))
        assertTrue(kept.getJSONObject(1).has("localUri"))
        assertTrue(kept.getJSONObject(2).has("localUri"))
        assertFalse(kept.getJSONObject(3).has("localUri"))
    }

    @Test
    fun `backup drops keys with control characters or surrounding whitespace`() {
        val parsed = restored(
            mapOf<String, Any?>(
                "good_key" to "v",
                "bad\tkey" to "v",
                " padded" to "v",
            ),
        )
        assertEquals(setOf("good_key"), parsed.entries.keys)
    }

    // ---- ExternalPlayerIntents ----

    @Test
    fun `external player specs drop non-http subtitle locations`() {
        for (bad in listOf(
            "file:///sdcard/DCIM/secret.srt",
            "content://com.example.provider/subs/1",
            "javascript:alert(1)",
            "intent://x#Intent;scheme=https;end",
        )) {
            val vlc = ExternalPlayerIntents.vlcSpec(title = "Dune", startMs = 0L, subtitleUrl = bad)
            assertFalse(vlc.extras.containsKey("subtitles_location"))
            assertNull(vlc.subtitleUrl)
            assertNull(ExternalPlayerIntents.mxSpec(title = "Dune", startMs = 0L, subtitleUrl = bad).subtitleUrl)
            assertNull(ExternalPlayerIntents.mpvSpec(title = "Dune", startMs = 0L, subtitleUrl = bad).subtitleUrl)
        }
    }

    @Test
    fun `external player specs keep remote http subtitle locations`() {
        val vlc = ExternalPlayerIntents.vlcSpec(
            title = "Dune",
            startMs = 0L,
            subtitleUrl = "  http://subs.example/dune.en.srt  ",
        )
        assertEquals("http://subs.example/dune.en.srt", vlc.extras["subtitles_location"])
        assertEquals("http://subs.example/dune.en.srt", vlc.subtitleUrl)
    }

    @Test
    fun `external player specs cap hostile title and subtitle lengths`() {
        val longTitle = "x".repeat(5000)
        val spec = ExternalPlayerIntents.vlcSpec(title = longTitle, startMs = 0L)
        assertEquals(ExternalPlayerIntents.MAX_TITLE_CHARS, spec.extras["title"]?.length)

        val longSub = "https://subs.example/" + "a".repeat(5000)
        assertNull(
            ExternalPlayerIntents.vlcSpec(title = "Dune", startMs = 0L, subtitleUrl = longSub).subtitleUrl,
        )
    }
}
