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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    /** Buckets for [notificationIdFor]; wide enough that collisions among the handful of live notifications are negligible. */
    private const val NOTIFICATION_ID_RANGE = 1_000_000
    private const val PENDING_INTENT_REQUEST_CODE_BASE = 7_000

    /**
     * Stable notification id for an episode [key]. The previous 10k-bucket
     * hash modulo collided by birthday-paradox among a few dozen live
     * shade entries (~11% at 50), silently replacing an unseen notification
     * with a newer one. A 1M bucket keeps the same determinism (re-posting
     * the same episode still replaces itself) at 100x less collision risk.
     */
    internal fun notificationIdFor(key: String): Int =
        NOTIFICATION_ID_BASE + Math.floorMod(key.hashCode(), NOTIFICATION_ID_RANGE)

    /**
     * Notified-key set to persist after a check: [postedKeys] first (so the
     * cap prune retains the just-posted), then the previously notified.
     * Episodes beyond the per-check posting cap are intentionally NOT
     * included — marking them notified (the old behavior) dropped them
     * forever even though a later check inside the 24h window would
     * legitimately post them.
     */
    internal fun keysToMarkNotified(
        postedKeys: Collection<String>,
        alreadyNotified: Collection<String>,
        cap: Int = MAX_NOTIFIED_KEYS,
    ): List<String> =
        (postedKeys + alreadyNotified).distinct().take(cap.coerceAtLeast(0))

    /** Airings this far in the past (or newer) are eligible to notify. */
    private const val DUE_WINDOW_MS = 24L * 60L * 60L * 1_000L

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
        windowMs: Long = DUE_WINDOW_MS,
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
     *
     * The body always runs on [Dispatchers.IO] regardless of the caller's
     * dispatcher: it parses the watchlist/history JSON from prefs and
     * issues up to [MAX_SERIES_TO_CHECK] network fetches, none of which
     * may run on the main thread if a future caller forgets to hop.
     */
    suspend fun checkAndNotify(context: Context, prefs: Prefs) {
        withContext(Dispatchers.IO) {
            checkAndNotifyInternal(context, prefs)
        }
    }

    private suspend fun checkAndNotifyInternal(context: Context, prefs: Prefs) {
        if (!prefs.episodeReleaseNotificationsEnabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        // Profile snapshot: every prefs read below (candidates, notified
        // keys, throttle) is scoped to the ACTIVE profile at read time.
        // A switch landing mid-check (25 sequential network fetches take
        // seconds) must not stamp the new profile's throttle, post the old
        // profile's episode titles into its shade, or merge notified keys
        // into the wrong profile's set — abort instead (re-checked before
        // each write below).
        val profileIdAtStart = prefs.activeProfileId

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

        val nowMs = System.currentTimeMillis()
        val notifiedKeys: Set<String> = prefs.episodeNotifiedKeys
        // Only refs inside the due window can ever notify (see
        // dueForNotification); accumulate just those instead of every
        // episode of every checked series (a long-running series has
        // hundreds), which keeps the sort/dedupe in dueForNotification
        // proportional to what can actually fire.
        val windowStartMs = if (nowMs < Long.MIN_VALUE + DUE_WINDOW_MS) {
            Long.MIN_VALUE
        } else {
            nowMs - DUE_WINDOW_MS
        }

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
            // `nowMs` is a real clock reading here, so the window-start
            // arithmetic above cannot overflow in practice; the guard is
            // kept in sync with dueForNotification's.
            allRefs += refs.filter { ref ->
                ref.airEpochMs in windowStartMs..nowMs && ref.key !in notifiedKeys
            }
        }

        // Stamp only once there is actually work to check for (stamping
        // on an empty candidate set throttled the first real check for
        // 6h after the user added their first series), and only after
        // the fetch loop: stamping before it meant a process death
        // mid-check (user closes the app while 25 sequential fetches
        // run) throttled the retry for 6h and silently dropped the
        // notifications.
        if (prefs.activeProfileId != profileIdAtStart) return
        prefs.episodeLastCheckAtMs = throttleNowMs

        val due = dueForNotification(allRefs, notifiedKeys, nowMs)
        if (due.isEmpty()) return
        if (prefs.activeProfileId != profileIdAtStart) return

        ensureChannel(context)
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val launchIntent =
            context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent(context, MainActivity::class.java)
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        val postedKeys = mutableListOf<String>()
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
            runCatching { notificationManager.notify(notificationIdFor(ref.key), notification) }
                .onSuccess { postedKeys += ref.key }
        }

        // Mark only keys actually posted (see keysToMarkNotified): overflow
        // episodes beyond the per-check cap stay unmarked and can post on a
        // later check still inside the 24h window, instead of vanishing.
        if (prefs.activeProfileId != profileIdAtStart) return
        prefs.episodeNotifiedKeys =
            keysToMarkNotified(postedKeys, notifiedKeys).toMutableSet()
    }

    private fun parseReleaseEpochMs(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        // Fast path for the dominant shape: Cinemeta truncates `released`
        // to a bare `yyyy-MM-dd` date, which otherwise burned three
        // throwing parses (Instant/OffsetDateTime/LocalDateTime) before
        // LocalDate succeeded — per episode, per checked series.
        if (text.length == 10 && text[4] == '-' && text[7] == '-') {
            runCatching {
                LocalDate.parse(text).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull()?.let { return it }
        }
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
