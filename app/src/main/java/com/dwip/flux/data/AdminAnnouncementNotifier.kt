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

/**
 * Turns the admin announcement feed into a normal Android notification.
 *
 * The app polls `fluxStream/announcement.json` every 6 hours (the same
 * cadence as the update check) and on every launch. When the feed's `id`
 * is new — never notified before on this install — a standard status-bar
 * notification is posted (app icon, title = announcement title, text =
 * announcement message). Tapping it opens Flux.
 *
 * Delivery model:
 *  - normal announcements go to the system notification shade only (no
 *    in-app popup);
 *  - `important: true` announcements use the high-importance channel (heads-up
 *    notification) AND an in-app dialog;
 *  - forced updates (`minimumVersion` newer than the installed build) always
 *    get the blocking in-app dialog.
 */
object AdminAnnouncementNotifier {
    /** Normal announcements (in the shade, no popup). */
    const val CHANNEL_ID = "flux_announcements_v2"
    /** Important announcements (heads-up popup). */
    const val CHANNEL_IMPORTANT_ID = "flux_announcements_important"
    private const val NOTIFICATION_ID = 20_001
    private const val PREFS = "flux_admin_announcement"
    private const val KEY_NOTIFIED_ID = "notified_id"

    fun notificationId(): Int = NOTIFICATION_ID

    private fun ensureChannel(context: Context, important: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            // Channels are immutable once created; the normal channel uses a
            // fresh "_v2" id so builds that shipped the old always-HIGH
            // channel stop popping up for normal notices. Drop the legacy one.
            manager.deleteNotificationChannel("flux_announcements")
            val channelId = if (important) CHANNEL_IMPORTANT_ID else CHANNEL_ID
            if (manager.getNotificationChannel(channelId) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        channelId,
                        if (important) "Important Flux announcements" else "Flux announcements",
                        if (important) NotificationManager.IMPORTANCE_HIGH
                        else NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply {
                        description = if (important) {
                            "Urgent notices from the Flux team (pop up on screen)"
                        } else {
                            "Notices from the Flux team"
                        }
                    },
                )
            }
            // Ensure the other channel exists too so a user who never got one
            // kind still sees the right importance on the first of that kind.
            val otherId = if (important) CHANNEL_ID else CHANNEL_IMPORTANT_ID
            if (manager.getNotificationChannel(otherId) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        otherId,
                        if (important) "Flux announcements" else "Important Flux announcements",
                        if (important) NotificationManager.IMPORTANCE_DEFAULT
                        else NotificationManager.IMPORTANCE_HIGH,
                    ).apply {
                        description = if (important) {
                            "Notices from the Flux team"
                        } else {
                            "Urgent notices from the Flux team (pop up on screen)"
                        }
                    },
                )
            }
        }
    }

    private fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Polls the feed and posts a notification for a new, unexpired
     * announcement. Returns the parsed announcement when one is new and was
     * shown (or suppressed only by missing notification permission), else
     * null. Never throws.
     */
    suspend fun checkAndNotify(context: Context): AdminAnnouncement? {
        val ann = AdminAnnouncement.fetch() ?: return null
        if (!ann.targetsChannel(AdminAnnouncement.buildChannel)) return null
        if (ann.expiresAt.isNotBlank()) {
            val expiresMs = runCatching { Instant.parse(ann.expiresAt).toEpochMilli() }.getOrNull()
            if (expiresMs != null && System.currentTimeMillis() > expiresMs) return null
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // If permission was declined at launch, re-check once it is granted
        // (the announced id was not marked seen without permission, and the
        // old "skip forever" behavior hid the notice completely).
        if (prefs.getString(KEY_NOTIFIED_ID, "") == ann.id) return null
        if (hasPermission(context)) {
            runCatching { post(context, ann) }
            prefs.edit().putString(KEY_NOTIFIED_ID, ann.id).apply()
        }
        return ann
    }

    private fun post(context: Context, ann: AdminAnnouncement) {
        val important = ann.important
        ensureChannel(context, important)
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_OPEN_ANNOUNCEMENT, ann.id)
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(
            context,
            if (important) CHANNEL_IMPORTANT_ID else CHANNEL_ID,
        )
            .setSmallIcon(com.dwip.flux.R.mipmap.ic_launcher)
            .setContentTitle(ann.title)
            .setContentText(ann.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(ann.message))
            .setPriority(if (important) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    /** Clears the announcement notification once the user opens/reads it in-app. */
    fun cancel(context: Context) {
        runCatching {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel(NOTIFICATION_ID)
        }
    }

    const val EXTRA_OPEN_ANNOUNCEMENT = "flux_open_announcement"
}
