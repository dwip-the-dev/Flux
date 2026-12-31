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
    private const val LIVE_WINDOW_SEC = 300L
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun hit(context: Context, path: String, campaign: String = "") {
        scope.launch {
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
        if (!prefs.getBoolean(KEY_DOWNLOAD_SENT, false)) {
            hit(context, "/download", "install")
            prefs.edit().putBoolean(KEY_DOWNLOAD_SENT, true).apply()
        }
        hit(context, "/open")
    }

    /** Heartbeat while the app is in the foreground (Datalytics live window ~5 min). */
    fun heartbeat(context: Context) = hit(context, "/heartbeat")

    /** Read-only (liveUsers, totalUsers, downloads) from Datalytics' public data feed. */
    suspend fun stats(): Triple<Int, Int, Int>? = runCatching {
        val res = Http.request("$BASE/data/analytics.json")
        if (res.code !in 200..299) return@runCatching null
        val arr = JSONObject(res.body).optJSONArray("hits") ?: return@runCatching null
        val nowSec = System.currentTimeMillis() / 1000L
        val visitors = HashSet<String>()
        var live = 0
        var downloads = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (SITE != o.optString("s")) continue
            o.optString("v").takeIf { it.isNotBlank() }?.let { visitors += it }
            if (nowSec - o.optLong("t") <= LIVE_WINDOW_SEC) live++
            if ("/download" == o.optString("p")) downloads++
        }
        Triple(live, visitors.size, downloads)
    }.getOrNull()
}
