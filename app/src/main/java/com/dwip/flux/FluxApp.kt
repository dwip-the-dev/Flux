package com.dwip.flux

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.dwip.flux.data.CloudStreamClient
import com.dwip.flux.data.DownloadService
import com.dwip.flux.data.EpisodeReleaseNotifier
import com.dwip.flux.data.Http
import com.dwip.flux.data.NuvioPluginClient
import com.dwip.flux.data.Prefs
import com.dwip.flux.data.StreamResolver
import com.dwip.flux.data.TmdbSource
import com.dwip.flux.data.TorrentStreamEngine
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class FluxApp : Application(), ImageLoaderFactory {
    lateinit var prefs: Prefs
        private set

    val resolver: StreamResolver by lazy { StreamResolver() }

    override fun onCreate() {
        super.onCreate()
        instance = this
        NuvioPluginClient.cacheDir = File(filesDir, "nuvio_plugins")
        CloudStreamClient.cacheDir = File(filesDir, "cloudstream_plugins")
        TorrentStreamEngine.init(cacheDir)
        prefs = Prefs(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            // syncSources reads the base URLs, which forces the prefs file
            // load to complete; doing it here (instead of on the main
            // thread in onCreate) lets that load overlap activity startup
            // instead of blocking the first frame on it. Sources fall back
            // to their built-in base URLs until this lands.
            runCatching { prefs.syncSources() }
            runCatching { AdminAnnouncementScheduler.schedule(this@FluxApp) }
            runCatching { com.dwip.flux.data.AdminAnnouncementNotifier.checkAndNotify(this@FluxApp) }
            runCatching { EpisodeReleaseNotifier.checkAndNotify(this@FluxApp, prefs) }
            // Same IO hop: initFromPrefs parses the persisted downloads JSON,
            // which must not block Application.onCreate on the main thread.
            runCatching { DownloadService.initFromPrefs(this@FluxApp) }
        }
        TmdbSource.apiKeyProvider = { prefs.tmdbApiKey }
        // Persist crash diagnostics, then DELEGATE to the previous handler so the
        // process still crashes visibly (no swallowed crash / swallow-loop).
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                CrashLogWriter.appendCrashLog(
                    cacheDir,
                    CrashLogWriter.formatCrashReport(thread.name, error, System.currentTimeMillis())
                )
            }
            // Bound the native-session teardown: if the libtorrent session
            // is wedged (itself a crash suspect), stop() must not hang the
            // crash path forever and leave a zombie process that never
            // dies. The daemon thread is killed with the process anyway.
            runCatching {
                val stopper = Thread {
                    runCatching { TorrentStreamEngine.stop() }
                }.apply { isDaemon = true }
                stopper.start()
                stopper.join(750L)
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(Http.playerClient)
            // No global crossfade: heroes/backdrops opt in per-request
            // (see backdropRequest in Components.kt); poster rows decode
            // without a transient crossfade layer during flings.
            .allowRgb565(true)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.13)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "flux_image_cache"))
                    .maxSizeBytes(128L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .build()

    companion object {
        lateinit var instance: FluxApp
            private set
    }
}

/**
 * Crash diagnostics persisted to `<cacheDir>/crash.log` so crashes are
 * debuggable from the device.
 *
 * The uncaught-exception handler installed in [FluxApp.onCreate] writes a
 * report here and then delegates to the previous handler, so the process
 * still crashes visibly instead of entering a swallow-loop.
 */
object CrashLogWriter {
    const val MAX_REPORT_CHARS = 64_000
    const val MAX_LOG_BYTES: Long = 256_000L
    const val LOG_FILE_NAME = "crash.log"

    private val lock = Any()

    /**
     * Header (timestamp + thread) + outermost headline + full stack trace
     * including the cause chain. Over-long reports keep the head
     * (header/headline) and the END of the trace, joined by a
     * `...[truncated]` marker, within [MAX_REPORT_CHARS]. Never throws.
     */
    fun formatCrashReport(threadName: String?, throwable: Throwable, timestampMs: Long): String {
        val header = "=== Crash timestampMs=$timestampMs thread=${threadName ?: "unknown"} ===\n"
        // Repeated before the trace so the outermost exception survives truncation.
        val headline = runCatching { throwable.toString() }
            .getOrDefault(throwable.javaClass.name)
        return runCatching {
            val writer = StringWriter()
            val printer = PrintWriter(writer)
            throwable.printStackTrace(printer)
            printer.flush()
            val full = header + headline + "\n" + writer.toString()
            if (full.length <= MAX_REPORT_CHARS) {
                full
            } else {
                val marker = "...[truncated]\n"
                val headLimit = minOf(header.length + headline.length + 1, MAX_REPORT_CHARS / 8)
                val head = full.take(headLimit)
                val tailBudget = (MAX_REPORT_CHARS - head.length - marker.length).coerceAtLeast(0)
                head + marker + full.takeLast(tailBudget)
            }
        }.getOrElse {
            runCatching {
                header + throwable.javaClass.name + ": " + throwable.message.orEmpty()
            }.getOrDefault(header + "Unknown crash")
                .take(MAX_REPORT_CHARS)
        }
    }

    /**
     * Appends [report] to `crash.log` under [cacheDir]. The file is deleted
     * first once it exceeds [MAX_LOG_BYTES], keeping the log bounded. All
     * errors are swallowed: diagnostics must never crash the crash path.
     */
    fun appendCrashLog(cacheDir: File, report: String) {
        runCatching {
            synchronized(lock) {
                runCatching {
                    if (!cacheDir.exists()) cacheDir.mkdirs()
                    val logFile = File(cacheDir, LOG_FILE_NAME)
                    if (logFile.exists() && logFile.length() > MAX_LOG_BYTES) {
                        logFile.delete()
                    }
                    logFile.appendText(report + "\n\n")
                }
            }
        }
    }
}
