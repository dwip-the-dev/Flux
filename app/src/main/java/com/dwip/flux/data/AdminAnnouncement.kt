package com.dwip.flux.data

import org.json.JSONObject
import com.dwip.flux.BuildConfig

/**
 * Admin broadcast message, authored in `fluxStream/announcement.json` and
 * published by the "Publish announcement" workflow. The app polls the raw
 * GitHub feed on launch (and every 6h while open) and shows it:
 *
 *  - [minimumVersion] set and current app version is older → forced-update
 *    dialog (only an update action is offered).
 *  - otherwise → notice dialog the user can dismiss ("Got it").
 *
 * [audience] targets who receives the notice: "all" (default), "release"
 * (release-build users only) or "ci" (CI/test-build users only — CI APKs set
 * BuildConfig.BUILD_CHANNEL = "ci").
 *
 * Everything is optional except id/title/message; malformed rows are dropped.
 */
data class AdminAnnouncement(
    val id: String,
    val title: String,
    val message: String,
    val publishedAt: String = "",
    val expiresAt: String = "",
    val minimumVersion: String? = null,
    val important: Boolean = false,
    val actionUrl: String = "",
    /** "all" (default), "release" or "ci" — see [targetsChannel]. */
    val audience: String = AUDIENCE_ALL,
) {
    /** True when this notice should block the app until the user updates. */
    fun forcesUpdate(currentVersion: String): Boolean {
        val min = minimumVersion?.trim().orEmpty()
        if (min.isEmpty() || currentVersion.isBlank()) return false
        return AppUpdater.compareVersions(min, currentVersion) > 0
    }

    /** True when a device on [buildChannel] ("release" or "ci") should see this. */
    fun targetsChannel(buildChannel: String): Boolean {
        return when (audience.trim().lowercase()) {
            AUDIENCE_CI -> buildChannel.trim().lowercase() == "ci"
            AUDIENCE_RELEASE -> buildChannel.trim().lowercase() == "release"
            else -> true
        }
    }

    companion object {
        const val AUDIENCE_ALL = "all"
        const val AUDIENCE_RELEASE = "release"
        const val AUDIENCE_CI = "ci"

        const val FEED_URL =
            "https://raw.githubusercontent.com/dwip-the-dev/Flux/main/fluxStream/announcement.json"

        /** Build channel of this install: "ci" for CI APKs, otherwise "release". */
        val buildChannel: String
            get() = BuildConfig.BUILD_CHANNEL

        fun parse(json: String): AdminAnnouncement? {
            if (json.isBlank()) return null
            return runCatching {
                val o = JSONObject(json)
                val id = o.optString("id").trim()
                val title = o.optString("title").trim()
                val message = o.optString("message").trim()
                if (id.isBlank() || title.isBlank() || message.isBlank()) return null
                val audienceRaw = o.optString("audience").trim().lowercase()
                val audience = when (audienceRaw) {
                    AUDIENCE_CI, AUDIENCE_RELEASE, AUDIENCE_ALL -> audienceRaw
                    else -> AUDIENCE_ALL
                }
                AdminAnnouncement(
                    id = id,
                    title = title,
                    message = message,
                    publishedAt = o.optString("publishedAt").trim(),
                    expiresAt = o.optString("expiresAt").trim(),
                    minimumVersion = o.optString("minimumVersion").trim().takeIf { it.isNotBlank() },
                    important = o.optBoolean("important", false),
                    actionUrl = o.optString("actionUrl").trim()
                        .takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty(),
                    audience = audience,
                )
            }.getOrNull()
        }

        /** Fetches and parses the feed; null on any failure. Never throws. */
        suspend fun fetch(): AdminAnnouncement? {
            return try {
                val page = Http.get(FEED_URL, acceptJson = true)
                if (page.code !in 200..299 || page.body.isBlank()) return null
                parse(page.body)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
}
