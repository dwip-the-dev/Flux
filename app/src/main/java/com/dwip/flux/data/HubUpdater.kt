package com.dwip.flux.data

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Auto-updater for the browser hub UI (the `fluxStream/` folder in the repo).
 *
 * The hub page/assets are plain HTML/CSS/JS served by [FluxLanServer] from
 * `cacheDir/fluxStream/` when present (bundled Kotlin-generated page is the
 * fallback). On every app launch the updater fetches
 * `fluxStream/version.json` from the repo's raw GitHub URL, compares its
 * version with the stored one, downloads
 * any changed files, verifies each file's SHA-256 against the manifest, and
 * swaps them in atomically. The caller restarts the LAN server when this
 * returns true so the new UI is served immediately.
 *
 * Scope limit: this updates the hub *UI only*. Server APIs/logic still ship
 * with the APK. Integrity is TLS (raw.githubusercontent.com) + SHA-256 from
 * the same manifest — whoever controls the repo path controls the page JS
 * (which could call the token-guarded control endpoints, nothing more).
 */
object HubUpdater {

    private const val BASE_URL = "https://raw.githubusercontent.com/dwip-the-dev/Flux/main/fluxStream"
    private const val MANIFEST_URL = "$BASE_URL/version.json"
    private val SAFE_NAME = Regex("^[A-Za-z0-9._-]+$")

    /** Directory the server serves updated hub files from. */
    fun hubDir(cacheDir: File): File = File(cacheDir, "fluxStream")

    private fun storedVersion(cacheDir: File): Int =
        runCatching { File(hubDir(cacheDir), "version.txt").readText().trim().toInt() }.getOrDefault(0)

    /**
     * Checks the manifest and downloads changed files. Returns true when at
     * least one file was updated (caller should restart the LAN server if
     * running). Never throws; any failure leaves the previous copy in place.
     */
    suspend fun checkAndUpdate(cacheDir: File): Boolean {
        return try {
            val manifestPage = Http.get(MANIFEST_URL, acceptJson = true)
            if (manifestPage.code !in 200..299 || manifestPage.body.isBlank()) return false
            val manifest = JSONObject(manifestPage.body)
            val version = manifest.optInt("version", 0)
            if (version <= storedVersion(cacheDir)) return false
            val files = manifest.optJSONObject("files") ?: return false
            val dir = hubDir(cacheDir).apply { mkdirs() }
            var updatedAny = false
            var validCount = 0
            var okCount = 0
            val names = mutableListOf<String>()
            val keys = files.keys()
            while (keys.hasNext()) names += keys.next()
            for (name in names) {
                if (!SAFE_NAME.matches(name) || name.contains("..")) continue
                val expectedSha = files.optString(name).trim().lowercase()
                if (expectedSha.length != 64) continue
                validCount++
                val page = Http.get("$BASE_URL/$name", acceptJson = false)
                if (page.code !in 200..299 || page.body.isBlank()) continue
                val bytes = page.body.toByteArray(Charsets.UTF_8)
                if (sha256Hex(bytes) != expectedSha) continue
                val target = File(dir, name)
                val tmp = File(dir, "$name.tmp")
                tmp.writeBytes(bytes)
                val renamed = tmp.renameTo(target) || run {
                    target.delete()
                    tmp.renameTo(target)
                }
                if (renamed) {
                    updatedAny = true
                    okCount++
                } else {
                    runCatching { tmp.delete() }
                }
            }
            // Only persist the new version when EVERY manifest file landed:
            // bumping on a partial download would make the next launch skip
            // the retry (version <= stored) and leave a stale/missing asset
            // served (or 404'd) until the following manifest version.
            val fullyUpdated = updatedAny && validCount > 0 && okCount == validCount
            if (fullyUpdated) {
                File(dir, "version.txt").writeText(version.toString())
            }
            fullyUpdated
        } catch (e: Exception) {
            false
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
