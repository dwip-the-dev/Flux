package com.dwip.flux.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.DocumentsContract
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.dwip.flux.FluxApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground Service managing offline movie & episode downloads into either a user-chosen
 * SAF directory tree or Flux's app-external Downloads/Flux folder, with pause/resume/cancel.
 */
class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID)
        val action = intent?.action ?: ACTION_START

        when (action) {
            ACTION_PAUSE -> if (taskId != null) pauseTask(taskId)
            ACTION_CANCEL -> if (taskId != null) cancelTask(taskId)
            ACTION_RESUME, ACTION_START -> {
                // Pass the declared dataSync type explicitly (required on targetSdk 34+/35).
                ServiceCompat.startForeground(
                    this, NOTIF_ID, buildNotification("Preparing downloads…", 0, 0, true),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
                processQueue()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    // Android 15 dataSync daily-quota timeout: task state is persisted to prefs on every
    // progress tick, so stopping cleanly here loses nothing.
    override fun onTimeout(startId: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun processQueue() {
        val current = _downloadsFlow.value
        val next = current.firstOrNull { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        if (next == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (activeJobs.containsKey(next.id)) return

        // LAZY + manual start: registering the job before it can run closes the race
        // where a fast-returning download removed itself (and advanced the queue)
        // before `activeJobs[next.id] = job` overwrote that with a stale entry.
        // try/finally: a cancelled job (pause) must still advance the queue, which
        // the old post-runDownload continuation skipped once CE propagated.
        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                runDownload(next)
            } finally {
                activeJobs.remove(next.id)
                processQueue()
            }
        }
        activeJobs[next.id] = job
        job.start()
    }

    private fun pauseTask(id: String) {
        // PAUSED first: the cancelled job's queue-advance (finally above) reads the
        // flow and must already see PAUSED, or it would immediately relaunch this task.
        updateTask(id) { it.copy(status = DownloadStatus.PAUSED, speedBps = 0L) }
        val job = activeJobs.remove(id)
        job?.cancel()
        if (job != null) processQueue()
    }

    private fun cancelTask(id: String) {
        activeJobs.remove(id)?.cancel()
        var removed: DownloadTask? = null
        mutateDownloads { list ->
            removed = list.firstOrNull { it.id == id }
            list.filterNot { it.id == id }
        }
        removed?.localUri?.let { deleteLocalOutput(this, it) }
        if (_downloadsFlow.value.none { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            processQueue()
        }
    }

    private suspend fun runDownload(initial: DownloadTask) {
        val prefs = FluxApp.instance.prefs
        val cfg = prefs.downloadConfig
        if (cfg.wifiOnly && !isWifiConnected(this)) {
            updateTask(initial.id) {
                it.copy(status = DownloadStatus.PAUSED, errorMessage = "Waiting for Wi-Fi", speedBps = 0L)
            }
            return
        }

        updateTask(initial.id) { it.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null) }
        val notifMgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        var downloadUrl = initial.url
        // Only stop the shared P2P engine in `finally` when this task actually
        // resolved through it; stopping it for a debrid/CDN download would kill an
        // unrelated torrent stream the user may be playing in the UI.
        var usedLocalP2P = initial.url.startsWith("http://127.0.0.1:")
        if (initial.isTorrent && !downloadUrl.startsWith("http")) {
            val link = FileLink(
                label = initial.fileLabel,
                url = initial.url,
                quality = initial.quality,
                size = initial.sizeLabel,
                sourceLabel = initial.sourceLabel,
                infoHash = Util.extractInfoHash(initial.url),
                fileIdx = initial.fileIdx,
                // Keep the magnet's custom trackers (defaults are merged by
                // buildMagnetUri downstream).
                trackers = extractMagnetTrackers(initial.url),
            )
            when (val res = DebridResolver.resolveTorrent(link, prefs.debridConfig()) {}) {
                is ResolveResult.Success -> {
                    downloadUrl = res.options.firstOrNull()?.url ?: downloadUrl
                    usedLocalP2P = downloadUrl.startsWith("http://127.0.0.1:")
                }
                is ResolveResult.Failure -> {
                    updateTask(initial.id) { it.copy(status = DownloadStatus.FAILED, errorMessage = res.message, speedBps = 0L) }
                    return
                }
            }
        }

        var cancelCallOnCompletion: DisposableHandle? = null
        try {
            val existingBytes = existingSizeBytes(this, initial.localUri)
            val safeName = buildSafeFilename(initial.item.title, initial.quality, downloadUrl)

            val reqBuilder = Request.Builder().url(downloadUrl).header("User-Agent", Http.UA)
            initial.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            if (existingBytes > 0L) reqBuilder.header("Range", "bytes=$existingBytes-")

            // Decide append vs restart from the actual response BEFORE opening the target:
            // a Range-ignoring server replies 200 with the whole file, and appending that
            // to the partial file (old behavior) corrupted the download.
            val httpCall = Http.playerClient.newCall(reqBuilder.build())
            // Coroutine cancellation alone cannot interrupt OkHttp's blocking execute/read:
            // cancelling the call is what unblocks a stalled pause/cancel promptly.
            cancelCallOnCompletion = currentCoroutineContext()[Job]
                ?.invokeOnCompletion { runCatching { httpCall.cancel() } }
            httpCall.execute().use { resp ->
                currentCoroutineContext().ensureActive()
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IllegalStateException("Empty stream body")
                // A 206 whose Content-Range starts neither at 0 nor at our resume offset
                // is a slice we can neither append nor treat as the whole file.
                val rangeStart = resp.header("Content-Range")
                    ?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull()
                if (rangeStart != null && rangeStart != 0L && rangeStart != existingBytes) {
                    throw IllegalStateException(
                        "Server returned unexpected range start $rangeStart (wanted $existingBytes)"
                    )
                }
                val resumeAccepted = resp.code == 206 && existingBytes > 0L &&
                    (rangeStart == null || rangeStart == existingBytes)
                val effectiveExisting = if (resumeAccepted) existingBytes else 0L
                val targetPair = openTargetOutput(this, cfg.downloadTreeUri, initial.localUri, safeName, append = resumeAccepted)
                    ?: throw IllegalStateException("Could not open download folder. Re-select directory in Settings.")
                val (targetUri, outputStream) = targetPair
                updateTask(initial.id) { it.copy(localUri = targetUri, bytesDownloaded = effectiveExisting) }

                val bodyLen = body.contentLength()
                val total = if (resumeAccepted && bodyLen > 0) existingBytes + bodyLen else bodyLen.coerceAtLeast(0L)

                var written = effectiveExisting
                var lastTickMs = System.currentTimeMillis()
                var bytesSinceTick = 0L

                outputStream.use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                            written += n
                            bytesSinceTick += n

                            val now = System.currentTimeMillis()
                            if (now - lastTickMs >= 700L) {
                                val elapsedSec = ((now - lastTickMs) / 1000.0).coerceAtLeast(0.1)
                                val spd = (bytesSinceTick / elapsedSec).toLong()
                                lastTickMs = now
                                bytesSinceTick = 0L
                                val pct = if (total > 0) ((written * 100) / total).toInt().coerceIn(0, 100) else 0
                                updateTask(initial.id) {
                                    it.copy(bytesDownloaded = written, totalBytes = total, speedBps = spd, status = DownloadStatus.DOWNLOADING)
                                }
                                notifMgr.notify(
                                    NOTIF_ID,
                                    buildNotification("${initial.item.title} · $pct%", pct, 100, total <= 0L),
                                )
                            }
                        }
                        out.flush()
                    }
                }

                // A clean EOF short of the advertised length (dropped connection, or
                // the local P2P server giving up on a stalled piece) is a truncated
                // file, not a completion: fail it so resume can Range-retry the rest
                // instead of marking a playable-looking partial file COMPLETED.
                if (total > 0L && written < total) {
                    throw IllegalStateException("Download truncated ($written/$total bytes). Resume to continue.")
                }

                updateTask(initial.id) {
                    it.copy(
                        localUri = targetUri,
                        bytesDownloaded = written,
                        totalBytes = total.coerceAtLeast(written),
                        speedBps = 0L,
                        status = DownloadStatus.COMPLETED,
                    )
                }
                // Per-task id so back-to-back completions stack instead of the
                // second silently replacing the first one's notification.
                notifMgr.notify(
                    NOTIF_ID + 1 + (initial.id.hashCode() and 0xFF),
                    NotificationCompat.Builder(this@DownloadService, CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle("Downloaded ${initial.item.title}")
                        .setContentText("Ready to watch offline in Library → Downloads")
                        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                        .setAutoCancel(true)
                        .build(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val curStatus = _downloadsFlow.value.firstOrNull { it.id == initial.id }?.status
            if (curStatus != DownloadStatus.PAUSED) {
                updateTask(initial.id) {
                    it.copy(status = DownloadStatus.FAILED, errorMessage = t.message ?: "Download failed", speedBps = 0L)
                }
            }
        } finally {
            cancelCallOnCompletion?.dispose()
            if (usedLocalP2P) {
                runCatching { TorrentStreamEngine.stop() }
            }
        }
    }

    private fun buildNotification(title: String, progress: Int, max: Int, indeterminate: Boolean): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Flux Downloads")
            .setContentText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            // Don't leak media titles on the lock screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("Flux Downloads")
                    .setContentText("Downloading…")
                    .build(),
            )
            .setProgress(max, progress, indeterminate)
            .build()

    companion object {
        private const val CHANNEL_ID = "flux_downloads"
        private const val NOTIF_ID = 4102
        const val ACTION_START = "com.dwip.flux.DOWNLOAD_START"
        const val ACTION_PAUSE = "com.dwip.flux.DOWNLOAD_PAUSE"
        const val ACTION_RESUME = "com.dwip.flux.DOWNLOAD_RESUME"
        const val ACTION_CANCEL = "com.dwip.flux.DOWNLOAD_CANCEL"
        const val EXTRA_TASK_ID = "task_id"

        private val _downloadsFlow = MutableStateFlow<List<DownloadTask>>(emptyList())
        val downloadsFlow: StateFlow<List<DownloadTask>> = _downloadsFlow

        fun initFromPrefs(context: Context) {
            if (_downloadsFlow.value.isEmpty()) {
                _downloadsFlow.value = Prefs(context).getDownloads()
            }
        }

        fun enqueue(context: Context, task: DownloadTask) {
            mutateDownloads { list ->
                listOf(task.copy(status = DownloadStatus.QUEUED)) + list.filterNot { it.id == task.id }
            }
            val intent = Intent(context, DownloadService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun pause(context: Context, id: String) {
            context.startService(Intent(context, DownloadService::class.java).setAction(ACTION_PAUSE).putExtra(EXTRA_TASK_ID, id))
        }

        fun resume(context: Context, id: String) {
            updateTask(id) { it.copy(status = DownloadStatus.QUEUED, errorMessage = null) }
            val intent = Intent(context, DownloadService::class.java).setAction(ACTION_RESUME).putExtra(EXTRA_TASK_ID, id)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun removeOrCancel(context: Context, id: String) {
            val active = _downloadsFlow.value.any { it.id == id && it.status == DownloadStatus.DOWNLOADING }
            if (active) {
                context.startService(Intent(context, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_TASK_ID, id))
            } else {
                var removed: DownloadTask? = null
                mutateDownloads { list ->
                    removed = list.firstOrNull { it.id == id }
                    list.filterNot { it.id == id }
                }
                removed?.localUri?.let { deleteLocalOutput(context, it) }
            }
        }

        /**
         * Atomic read-modify-write of the task list. The old
         * `value -> mutate copy -> value = copy` sequence raced the IO download
         * thread's 700ms progress ticks against main-thread enqueue/remove: the
         * loser silently overwrote the winner (a just-enqueued task could vanish
         * before processQueue ever saw it). StateFlow.update CAS-loops instead;
         * the lambda may run more than once under contention, so transforms must
         * stay pure (side-effect captures like `removed` just re-derive).
         */
        private fun mutateDownloads(transform: (List<DownloadTask>) -> List<DownloadTask>) {
            _downloadsFlow.update { current -> transform(current).toList() }
            // Persist after the CAS commits (not inside the lambda, which may run
            // for a losing attempt): save the value that actually won.
            FluxApp.instance.prefs.saveDownloads(_downloadsFlow.value)
        }

        /** Reorders the live queue (unknown ids ignored, unlisted tasks keep their relative order at the end). */
        fun reorder(context: Context, orderedIds: List<String>) {
            if (orderedIds.isEmpty()) return
            mutateDownloads { current ->
                val byId = current.associateBy { it.id }
                val listed = orderedIds.toSet()
                orderedIds.mapNotNull { byId[it] } + current.filter { it.id !in listed }
            }
        }

        private fun updateTask(id: String, transform: (DownloadTask) -> DownloadTask) {
            mutateDownloads { list -> list.map { if (it.id == id) transform(it) else it } }
        }

        private fun extractMagnetTrackers(magnet: String): List<String> =
            magnet.split('&').mapNotNull { part ->
                if (!part.startsWith("tr=")) return@mapNotNull null
                runCatching { URLDecoder.decode(part.substring(3), "UTF-8") }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                    mgr.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "Offline Downloads", NotificationManager.IMPORTANCE_LOW),
                    )
                }
            }
        }

        private fun isWifiConnected(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }

        internal fun buildSafeFilename(title: String, quality: String?, url: String): String {
            // Extension from the URL PATH only: CDN query tokens/fragments often
            // contain ".mp4"-like substrings and used to mislabel .mkv payloads.
            val pathOnly = url.substringBefore('?').substringBefore('#')
            val ext = when {
                pathOnly.endsWith(".mp4", true) || pathOnly.endsWith(".m4v", true) -> "mp4"
                pathOnly.endsWith(".webm", true) -> "webm"
                else -> "mkv"
            }
            // Cap the title: document providers reject names over ~255 bytes,
            // which previously failed the whole download with a misleading
            // "could not open folder" error.
            val cleanTitle = title.replace(Regex("[^A-Za-z0-9._ -]"), "").trim()
                .replace(" ", "_").take(100).ifBlank { "FluxVideo" }
            val q = quality?.replace(Regex("[^A-Za-z0-9]"), "")?.takeIf { it.isNotBlank() }
            return listOfNotNull(cleanTitle, q).joinToString("_") + ".$ext"
        }

        private fun openTargetOutput(
            context: Context,
            treeUriStr: String,
            existingLocalUri: String?,
            fileName: String,
            append: Boolean,
        ): Pair<String, OutputStream>? {
            if (existingLocalUri != null) {
                // A stale localUri (document/file deleted outside the app)
                // makes openOutputStream throw / FileOutputStream fail.
                // When not appending, fall through and create a fresh output
                // instead of failing every retry against the dead URI; when
                // appending, fail rather than silently restarting at offset 0
                // in a new file (written/total already assume the old prefix).
                val existing = runCatching {
                    if (existingLocalUri.startsWith("content://")) {
                        val u = Uri.parse(existingLocalUri)
                        context.contentResolver.openOutputStream(u, if (append) "wa" else "w")
                            ?.let { os -> existingLocalUri to os }
                    } else {
                        val f = File(Uri.parse(existingLocalUri).path ?: existingLocalUri)
                        f.parentFile?.mkdirs()
                        Uri.fromFile(f).toString() to FileOutputStream(f, append)
                    }
                }.getOrNull()
                if (existing != null) return existing
                if (append) return null
            }

            if (treeUriStr.startsWith("content://")) {
                val treeUri = Uri.parse(treeUriStr)
                val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                val created = DocumentsContract.createDocument(context.contentResolver, parentUri, "video/*", fileName)
                    ?: return null
                val os = context.contentResolver.openOutputStream(created, "w") ?: return null
                return created.toString() to os
            }

            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Flux")
            dir.mkdirs()
            val outFile = File(dir, fileName)
            return Uri.fromFile(outFile).toString() to FileOutputStream(outFile, false)
        }

        private fun existingSizeBytes(context: Context, localUri: String?): Long {
            if (localUri.isNullOrBlank()) return 0L
            return runCatching {
                if (localUri.startsWith("content://")) {
                    context.contentResolver.openAssetFileDescriptor(Uri.parse(localUri), "r")?.use { it.length.coerceAtLeast(0L) } ?: 0L
                } else {
                    val f = File(Uri.parse(localUri).path ?: localUri)
                    if (f.exists()) f.length() else 0L
                }
            }.getOrDefault(0L)
        }

        private fun deleteLocalOutput(context: Context, localUri: String) {
            runCatching {
                if (localUri.startsWith("content://")) {
                    DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(localUri))
                } else {
                    File(Uri.parse(localUri).path ?: localUri).delete()
                }
            }
        }
    }
}
