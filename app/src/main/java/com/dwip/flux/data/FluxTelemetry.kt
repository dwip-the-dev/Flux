package com.dwip.flux.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Minimal anonymous usage counter backed by the user's Datalytics instance:
 * live users, total users, and download count. No PII collected — Datalytics
 * derives its own cookieless visitor hash server-side.
 */
object FluxTelemetry {
    private const val BASE = "https://dwipdata.vercel.app"
    private const val SITE = "flux.app"
    private const val STORE = "orion-store"
    private const val KEY_DOWNLOAD_SENT = "flux_telemetry_download_sent_v1"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun isEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences("flux_prefs", Context.MODE_PRIVATE)
            .getBoolean("anonymous_analytics_enabled_v1", true)

    private fun hit(context: Context, path: String, campaign: String = "") {
        if (!isEnabled(context)) return
        scope.launch {
            if (!isEnabled(context)) return@launch
            runCatching {
                val body = JSONObject()
                    .put("s", SITE)
                    .put("p", path)
                    .put("r", STORE)
                    .put("u", campaign)
                    .put("l", 0)
                    .put("bv", 0)
                    .put("w", "")
                    .toString()
                Http.request(
                    url = "$BASE/api/hit",
                    method = "POST",
                    headers = mapOf("Content-Type" to "application/json"),
                    body = body,
                    contentType = "application/json",
                )
            }
        }
    }

    /** Call on app start: counts the download once, then registers presence. */
    fun onAppOpen(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences("flux_telemetry", Context.MODE_PRIVATE)
        synchronized(this) {
            if (!prefs.getBoolean(KEY_DOWNLOAD_SENT, false)) {
                // Persist the flag before enqueueing so a crash cannot re-count.
                prefs.edit().putBoolean(KEY_DOWNLOAD_SENT, true).commit()
                hit(context, "/download", "install")
            }
        }
        hit(context, "/open")
    }

    /** Heartbeat while the app is in the foreground (Datalytics live window ~5 min). */
    fun heartbeat(context: Context) = hit(context, "/heartbeat")
}
