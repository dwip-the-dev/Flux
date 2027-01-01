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
 * Forced updates (`minimumVersion` newer than the installed build) are
 * ALSO shown as a blocking in-app dialog; the notification itself stays a
 * normal notification either way.
 */
object AdminAnnouncementNotifier {
    const val CHANNEL_ID = "flux_announcements"
    private const val NOTIFICATION_ID = 20_001
    private const val PREFS = "flux_admin_announcement"
    private const val KEY_NOTIFIED_ID = "notified_id"

    fun notificationId(): Int = NOTIFICATION_ID

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Flux announcements",
                        NotificationManager.IMPORTANCE_HIGH,
                    ).apply {
                        description = "Important notices from the Flux team"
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
        if (prefs.getString(KEY_NOTIFIED_ID, "") == ann.id) return null
        if (hasPermission(context)) {
            runCatching { post(context, ann) }
        }
        // Mark notified even without permission: the in-app dialog still
        // surfaces the message; re-notifying later just for the shade would
        // duplicate it after the user already saw it.
        prefs.edit().putString(KEY_NOTIFIED_ID, ann.id).apply()
        return ann
    }

    private fun post(context: Context, ann: AdminAnnouncement) {
        ensureChannel(context)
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
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.dwip.flux.R.mipmap.ic_launcher)
            .setContentTitle(ann.title)
            .setContentText(ann.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(ann.message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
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
