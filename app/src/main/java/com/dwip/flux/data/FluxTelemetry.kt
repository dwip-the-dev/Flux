package com.dwip.flux.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/**
 * Minimal anonymous usage counter for the public store build:
 * live users, total users, and download count. No PII, no device identifiers,
 * no crash reports; a random install id is generated locally once.
 */
object FluxTelemetry {
    private const val ENDPOINT = "https://flux-metrics.dwipbiswas22972.workers.dev"
    private const val KEY_INSTALL_ID = "flux_telemetry_install_id_v1"
    private const val KEY_DOWNLOAD_SENT = "flux_telemetry_download_sent_v1"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun installId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences("flux_telemetry", Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_INSTALL_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val fresh = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY_INSTALL_ID, fresh).apply()
        return fresh
    }

    private fun send(context: Context, event: String) {
        scope.launch {
            runCatching {
                val body = JSONObject().put("id", installId(context)).put("event", event).toString()
                Http.request(
                    url = "$ENDPOINT/event",
                    method = "POST",
                    headers = mapOf("Content-Type" to "application/json"),
                    body = body,
                    contentType = "application/json",
                )
            }
        }
    }

    /** Call on app start: registers the install, counts the download once, and starts presence. */
    fun onAppOpen(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences("flux_telemetry", Context.MODE_PRIVATE)
        send(context, "open")
        if (!prefs.getBoolean(KEY_DOWNLOAD_SENT, false)) {
            send(context, "download")
            prefs.edit().putBoolean(KEY_DOWNLOAD_SENT, true).apply()
        }
    }

    /** Heartbeat while the app is in the foreground (live user window is 5 minutes). */
    fun heartbeat(context: Context) = send(context, "heartbeat")

    /** Read-only stats for the in-app debug readout. */
    suspend fun stats(): Triple<Int, Int, Int>? = runCatching {
        val res = Http.request("$ENDPOINT/stats")
        if (res.code !in 200..299) return@runCatching null
        val o = JSONObject(res.body)
        Triple(o.optInt("liveUsers"), o.optInt("totalUsers"), o.optInt("downloads"))
    }.getOrNull()
}
