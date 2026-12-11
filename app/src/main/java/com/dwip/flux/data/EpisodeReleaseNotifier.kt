package com.dwip.flux.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.dwip.flux.MainActivity
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * New-episode release notifications.
 *
 * Pure helpers ([refsFromEpisodes], [dueForNotification]) are unit-tested;
 * [checkAndNotify] is the Android/network glue called once at
 * app start from `FluxApp.onCreate`.
 */
object EpisodeReleaseNotifier {

    const val CHANNEL_ID = "episode_releases"

    private const val MAX_SERIES_TO_CHECK = 25
    private const val MAX_NOTIFICATIONS_PER_CHECK = 5
    private const val MAX_NOTIFIED_KEYS = 500
    private const val NOTIFICATION_ID_BASE = 10_000
    private const val PENDING_INTENT_REQUEST_CODE_BASE = 7_000

    /**
     * Converts episodes to [AiringRef]s, skipping episodes whose `released`
     * value is null/blank or unparseable. Keys are `"$seriesKey:S{season}E{episode}"`
     * with raw (unpadded) season/episode numbers.
     */
    internal fun refsFromEpisodes(
        seriesKey: String,
        seriesTitle: String,
        episodes: List<EpisodeItem>,
    ): List<AiringRef> =
        episodes.mapNotNull { episode ->
            val raw = episode.released ?: return@mapNotNull null
            val epochMs = parseReleaseEpochMs(raw) ?: return@mapNotNull null
            AiringRef(
                key = "$seriesKey:S${episode.season}E${episode.episode}",
                title = seriesTitle,
                season = episode.season,
                episode = episode.episode,
                episodeTitle = episode.title.takeIf { it.isNotBlank() },
                airEpochMs = epochMs,
            )
        }

    /**
     * Airings that aired in `[nowMs - windowMs, nowMs]`, have not been
     * notified yet, de-duplicated by [AiringRef.key] (earliest wins), sorted
     * ascending by air time.
     */
    /**
     * Minimal series stub for a subscribed key with no known [MediaItem] (not
     * in watchlist/history): Cinemeta can still fetch its episodes by id.
     * Mirrors the metahub poster stub used for migrated history records.
     */
    internal fun subscribedStub(key: String): MediaItem = MediaItem(
        id = key,
        title = key,
        poster = if (key.startsWith("tt")) "https://images.metahub.space/poster/medium/$key/img" else null,
        source = SourceId.CINEMETA,
        kind = MediaKind.SERIES,
        imdbId = key.takeIf { it.startsWith("tt") },
    )

    /**
     * Ordered candidate series for episode checks: subscribed series first
     * (so the [MAX_SERIES_TO_CHECK] cap cannot starve them), then [baseItems]
     * (watchlist + history). A subscribed key that matches a known item reuses
     * that item (real title/poster) instead of a stub; unknown keys get a
     * [subscribedStub]. Series-only, de-duplicated by imdbId-or-id like the
     * watchlist/history pipeline this replaces inline.
     */
    internal fun seriesCandidates(
        baseItems: List<MediaItem>,
        subscribedKeys: Set<String>,
    ): List<MediaItem> {
        fun keyOf(item: MediaItem): String =
            item.imdbId?.takeIf { id -> id.isNotBlank() } ?: item.id
        val byKey = baseItems.associateBy { keyOf(it) }
        val subscribedItems = subscribedKeys.mapNotNull { rawKey ->
            val key = rawKey.trim()
            if (key.isBlank()) null else byKey[key] ?: subscribedStub(key)
        }
        return (subscribedItems + baseItems)
            .filter { it.kind == MediaKind.SERIES }
            .distinctBy { keyOf(it) }
            .filter { it.imdbId?.isNotBlank() == true || it.id.isNotBlank() }
            .take(MAX_SERIES_TO_CHECK)
    }

    internal fun dueForNotification(
        refs: List<AiringRef>,
        notifiedKeys: Set<String>,
        nowMs: Long,
        windowMs: Long = 24L * 60L * 60L * 1_000L,
    ): List<AiringRef> {
        val lowerBoundMs = if (windowMs > 0L && nowMs < Long.MIN_VALUE + windowMs) {
            Long.MIN_VALUE
        } else {
            nowMs - windowMs
        }
        return refs
            .filter { ref ->
                ref.airEpochMs >= lowerBoundMs &&
                    ref.airEpochMs <= nowMs &&
                    ref.key !in notifiedKeys
            }
            .sortedBy { it.airEpochMs }
            .distinctBy { it.key }
    }

    /**
     * Checks the user's series (subscribed + watchlist + history, capped) for
     * episodes released within the last 24h and posts a notification per new
     * episode (max [MAX_NOTIFICATIONS_PER_CHECK] per call). All due keys are
     * marked notified so later launches do not re-post them. No-ops when the
     * pref is disabled or, on API 33+, notification permission is not granted.
     */
    suspend fun checkAndNotify(context: Context, prefs: Prefs) {
        if (!prefs.episodeReleaseNotificationsEnabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        // Throttle: this runs at every cold start; without a bound it would
        // re-fetch Cinemeta details for up to 25 series on each launch.
        val throttleNowMs = System.currentTimeMillis()
        // A last-check timestamp in the future (clock moved backwards after
        // a forward correction) must not throttle forever: only a past
        // timestamp inside the window suppresses this check.
        val lastCheckMs = prefs.episodeLastCheckAtMs
        if (lastCheckMs in 1L..throttleNowMs &&
            throttleNowMs - lastCheckMs < 6L * 60L * 60L * 1000L
        ) {
            return
        }

        val seriesItems = seriesCandidates(
            baseItems = prefs.getWatchlist() + prefs.getHistory().map { it.item },
            subscribedKeys = prefs.subscribedSeriesKeys,
        )
        if (seriesItems.isEmpty()) return
        // Stamp only once there is actually work to check for: stamping on
        // an empty candidate set throttled the first real check for 6h
        // after the user added their first series.
        prefs.episodeLastCheckAtMs = throttleNowMs

        val nowMs = System.currentTimeMillis()
        val notifiedKeys: Set<String> = prefs.episodeNotifiedKeys

        val allRefs = mutableListOf<AiringRef>()
        for (item in seriesItems) {
            val seriesKey = item.imdbId?.takeIf { it.isNotBlank() } ?: item.id
            val refs = runCatching {
                // CinemetaSource's detail entry point is `detail` (there is no fetchDetail).
                val detail = CinemetaSource.detail(item)
                // Subscribed stubs carry the key as title; prefer the fetched
                // title so notifications name the show, not its tt-id.
                val detailTitle = detail.item.title.takeIf { it.isNotBlank() } ?: item.title
                refsFromEpisodes(seriesKey, detailTitle, detail.episodes)
            }.getOrDefault(emptyList())
            allRefs += refs
        }

        val due = dueForNotification(allRefs, notifiedKeys, nowMs)
        if (due.isEmpty()) return

        ensureChannel(context)
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val launchIntent =
            context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent(context, MainActivity::class.java)
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        due.take(MAX_NOTIFICATIONS_PER_CHECK).forEachIndexed { index, ref ->
            val seasonEpisodeLabel = ref.season?.let { season ->
                ref.episode?.let { episode ->
                    "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"
                }
            }
            val episodeTitle = ref.episodeTitle?.takeIf { it.isNotBlank() }
            val text = when {
                seasonEpisodeLabel != null && episodeTitle != null ->
                    "$seasonEpisodeLabel · $episodeTitle is out"
                seasonEpisodeLabel != null -> "$seasonEpisodeLabel is out"
                episodeTitle != null -> "$episodeTitle is out"
                else -> "A new episode is out"
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                PENDING_INTENT_REQUEST_CODE_BASE + index,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(ref.title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            val notificationId =
                NOTIFICATION_ID_BASE + Math.floorMod(ref.key.hashCode(), 10_000)
            runCatching { notificationManager.notify(notificationId, notification) }
        }

        // Mark every due key (not just the posted ones) so overflow episodes
        // beyond the per-check cap do not re-notify on the next launch.
        // Due keys come first so the 500-cap prune retains the newest keys.
        val mergedKeys = (due.map { it.key } + notifiedKeys).distinct()
        prefs.episodeNotifiedKeys = mergedKeys.take(MAX_NOTIFIED_KEYS).toMutableSet()
    }

    private fun parseReleaseEpochMs(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching {
                LocalDateTime.parse(text)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
            ?: runCatching {
                LocalDate.parse(text)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "New episode releases",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
        }
    }
}
