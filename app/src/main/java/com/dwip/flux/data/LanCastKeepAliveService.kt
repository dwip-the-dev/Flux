package com.dwip.flux.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Keeps the process alive (foreground, dataSync) while the LAN cast / browser
 * hub server is running. Without it, backgrounding the app let Android
 * reclaim the process and the PC page's connection "suddenly stopped":
 * the server lives in the app process, not in a service of its own.
 *
 * Also holds a partial WakeLock and a low-latency WifiLock so Doze and Wi-Fi
 * power-save throttling cannot introduce radio sleep spikes, packet jitter,
 * or CPU stalls mid-stream when the phone screen dims or locks.
 *
 * Started from `FluxViewModel.startLanCast` and stopped from `stopLanCast`;
 * it holds no work of its own (the server keeps running in the process while
 * the notification pins it).
 */
class LanCastKeepAliveService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // START_STICKY made Android resurrect this foreground service after a
        // process kill even when the LAN server was long gone — hence the
        // "browser hub active" notification every time the app was opened.
        // Only the ViewModel that started a real server sets sActive.
        if (!sActive) {
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannel(this)
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        acquireLocks()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun acquireLocks() {
        runCatching {
            if (wakeLock == null) {
                val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Flux:LanCastWake")?.apply {
                    setReferenceCounted(false)
                    acquire(4 * 60 * 60 * 1000L) // bounded 4h safety cap
                }
            } else if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(4 * 60 * 60 * 1000L)
            }
        }
        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "Flux:LanCastWifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } else if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Flux browser hub active")
            .setContentText("Serving your library and playback to the PC browser")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

    companion object {
        private const val CHANNEL_ID = "flux_lancast"
        private const val NOTIF_ID = 4103

        /** Set only by a ViewModel that actually started the LAN server. */
        @Volatile
        private var sActive = false

        fun start(context: Context) {
            sActive = true
            runCatching {
                val intent = Intent(context, LanCastKeepAliveService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            sActive = false
            runCatching { context.stopService(Intent(context, LanCastKeepAliveService::class.java)) }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                    mgr.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "Browser Hub", NotificationManager.IMPORTANCE_LOW),
                    )
                }
            }
        }
    }
}
