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
import android.os.StatFs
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
    private val localP2PUsers = java.util.concurrent.atomic.AtomicInteger(0)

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

    private val queueLock = Any()

    private fun processQueue() {
        // Up to MAX_CONCURRENT downloads run at once. Claim slots atomically
        // under queueLock so a new enqueue cannot double-launch the same task.
        // Each job's finally re-invokes processQueue to fill freed slots.
        synchronized(queueLock) {
            val running = activeJobs.values.count { it.isActive }
            var free = (MAX_CONCURRENT - running).coerceAtLeast(0)
            if (free <= 0) return
            val current = _downloadsFlow.value
            val pending = current.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
            for (next in pending) {
                if (free <= 0) break
                if (activeJobs.containsKey(next.id)) continue
                free--

                // LAZY + manual start: registering the job before it can run closes the race
                // where a fast-returning download removed itself (and advanced the queue)
                // before `activeJobs[next.id] = job` overwrote that with a stale entry.
                val jobRef = java.util.concurrent.atomic.AtomicReference<Job?>()
                val job = serviceScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        runDownload(next)
                    } finally {
                        val self = jobRef.get()
                        if (self != null) activeJobs.remove(next.id, self)
                        processQueue()
                    }
                }
                jobRef.set(job)
                if (activeJobs.putIfAbsent(next.id, job) != null) {
                    job.cancel()
                    free++
                    continue
                }
                job.start()
            }
            if (activeJobs.isEmpty() && pending.none { !activeJobs.containsKey(it.id) }) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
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
        // DocumentsContract.deleteDocument is a blocking Binder call to the
        // SAF provider: off the main thread (this runs from onStartCommand).
        // Uses the companion deleteScope, not serviceScope: onDestroy cancels
        // serviceScope and could drop the delete before it ever ran.
        removed?.localUri?.let { uri -> deleteScope.launch { deleteLocalOutput(this@DownloadService, uri) } }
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
        // 0 = unlimited (DownloadConfig.maxSizeGb <= 0); enforced against the
        // advertised length below and again on every chunk in the copy loop.
        val maxDownloadBytes = downloadSizeLimitBytes(cfg.maxSizeGb)
        val sizeLimitError = "Download exceeds maximum file size limit " +
            "(${Util.formatBytes(maxDownloadBytes) ?: "${cfg.maxSizeGb} GB"})."
        if (cfg.wifiOnly && !isWifiConnected(this)) {
            updateTask(initial.id) {
                it.copy(status = DownloadStatus.PAUSED, errorMessage = "Waiting for Wi-Fi", speedBps = 0L)
            }
            return
        }

        // Preserve a PAUSED written by a pause racing this (re)launch: an
        // unconditional DOWNLOADING here defeated pause, and the job-finally
        // processQueue then relaunched the task as a fresh, uncancelled job.
        updateTask(initial.id) {
            if (it.status == DownloadStatus.PAUSED) it
            else it.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null)
        }
        currentCoroutineContext().ensureActive()
        val notifMgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        var cancelCallOnCompletion: DisposableHandle? = null
        var downloadUrl = initial.url
        // Only stop the shared P2P engine in `finally` when this task actually
        // resolved through it; stopping it for a debrid/CDN download would kill an
        // unrelated torrent stream the user may be playing in the UI.
        var usedLocalP2P = initial.isTorrent && initial.url.startsWith("http://127.0.0.1:")
        var didIncrementP2P = usedLocalP2P
        if (usedLocalP2P) localP2PUsers.incrementAndGet()
        // The resolve phase is inside the try: an escaping throw here used to
        // bypass the FAILED handler entirely, leaving the task DOWNLOADING in
        // the flow forever — and job-finally processQueue relaunched it in a
        // hot loop (same throw, repeat), hammering the resolvers.
        try {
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
                    val wasLocalP2P = usedLocalP2P
                    usedLocalP2P = downloadUrl.startsWith("http://127.0.0.1:")
                    if (usedLocalP2P && !wasLocalP2P) {
                        localP2PUsers.incrementAndGet()
                        didIncrementP2P = true
                    }
                }
                is ResolveResult.Failure -> {
                    updateTask(initial.id) {
                        if (it.status == DownloadStatus.PAUSED) it
                        else it.copy(status = DownloadStatus.FAILED, errorMessage = res.message, speedBps = 0L)
                    }
                    return
                }
            }
        }

            val existingBytes = existingSizeBytes(this, initial.localUri)
            val safeName = buildSafeFilename(initial.item.title, initial.quality, downloadUrl)

            val reqBuilder = Request.Builder().url(downloadUrl).header("User-Agent", Http.UA)
            initial.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            // Identity (after per-task headers, so it wins): OkHttp's default
            // transparent gzip would make Content-Length/Content-Range byte
            // counts describe the compressed stream, not the file being
            // written — resume offsets, totals and the size cap need raw bytes.
            reqBuilder.header("Accept-Encoding", "identity")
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
                // Resume of an already-complete file: Range start == file size
                // is unsatisfiable, so the server answers 416 with
                // "Content-Range: bytes */total". That used to fail every retry
                // forever; recognize it and complete from the bytes on disk.
                if (resp.code == 416 && existingBytes > 0L) {
                    val total416 = parseContentRangeTotal(resp.header("Content-Range"))
                    // Exact equality: an over-long local file (server file changed
                    // to a shorter one, earlier corrupt append) must not be
                    // declared COMPLETED with trailing garbage. PAUSED preserved
                    // like the EOF completion path below.
                    if (total416 != null && existingBytes == total416) {
                        updateTask(initial.id) {
                            if (it.status == DownloadStatus.PAUSED) {
                                it.copy(
                                    bytesDownloaded = existingBytes,
                                    totalBytes = total416,
                                    speedBps = 0L,
                                )
                            } else {
                                it.copy(
                                    bytesDownloaded = existingBytes,
                                    totalBytes = total416,
                                    speedBps = 0L,
                                    status = DownloadStatus.COMPLETED,
                                    errorMessage = null,
                                )
                            }
                        }
                        if (_downloadsFlow.value.firstOrNull { it.id == initial.id }?.status == DownloadStatus.COMPLETED) {
                            notifyDownloadComplete(initial.id, initial.item.title)
                        }
                        return@use
                    }
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IllegalStateException("Empty stream body")
                // A 206 whose Content-Range starts neither at 0 nor at our resume offset
                // is a slice we can neither append nor treat as the whole file.
                val rangeStart = parseContentRangeStart(resp.header("Content-Range"))
                if (rangeStart != null && rangeStart != 0L && rangeStart != existingBytes) {
                    throw IllegalStateException(
                        "Server returned unexpected range start $rangeStart (wanted $existingBytes)"
                    )
                }
                val resumeAccepted = resp.code == 206 && existingBytes > 0L &&
                    (rangeStart == null || rangeStart == existingBytes)
                val effectiveExisting = if (resumeAccepted) existingBytes else 0L

                val bodyLen = body.contentLength()
                // A 206 may be only a slice of the file (Content-Range total
                // larger than this body): the old body-length math then
                // declared a partial file COMPLETED at slice EOF.
                val contentRangeTotal = if (resp.code == 206) {
                    parseContentRangeTotal(resp.header("Content-Range"))
                } else {
                    null
                }
                val total = totalForDownload(resumeAccepted, existingBytes, bodyLen, contentRangeTotal)

                // Size/free-space prechecks BEFORE opening (or truncating) the
                // target: both fail the task without creating a doomed partial.
                // An unknown total (chunked, no Content-Range) skips both here;
                // the copy-loop cap below still bounds what actually lands on disk.
                if (exceedsDownloadSizeLimit(total, maxDownloadBytes)) {
                    throw IllegalStateException(sizeLimitError)
                }
                val neededBytes = if (total > 0L) (total - effectiveExisting).coerceAtLeast(0L) else 0L
                val destParent = downloadDestinationParent(this, cfg.downloadTreeUri, initial.localUri, append = resumeAccepted)
                if (destParent != null && neededBytes > 0L) {
                    val availableBytes = statFsAvailableBytes(destParent)
                    if (!hasEnoughFreeSpace(availableBytes, neededBytes)) {
                        throw IllegalStateException(
                            "Not enough free space for this download " +
                                "(${Util.formatBytes(neededBytes).orEmpty()} needed, " +
                                "${Util.formatBytes(availableBytes).orEmpty()} available).",
                        )
                    }
                }

                val targetPair = openTargetOutput(this, cfg.downloadTreeUri, initial.localUri, safeName, append = resumeAccepted)
                    ?: throw IllegalStateException("Could not open download folder. Re-select directory in Settings.")
                val (targetUri, outputStream) = targetPair
                updateTask(initial.id) { it.copy(localUri = targetUri, bytesDownloaded = effectiveExisting) }

                var written = effectiveExisting
                var lastTickMs = System.currentTimeMillis()
                var bytesSinceTick = 0L
                // Tick-path cost trims: persisting the whole task list (JSON)
                // on every 700ms tick, and re-posting an identical-percent
                // notification, is waste the file size itself makes unnecessary
                // (resume recomputes the offset from disk, not from prefs).
                var lastPersistMs = lastTickMs
                var lastNotifiedPct = -1
                var sizeLimitExceeded = false

                outputStream.use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n == -1) break
                            // Mid-stream cap (unknown/lying advertised lengths):
                            // stop before the chunk that would cross the limit
                            // is written; the partial is deleted after the
                            // streams close below.
                            if (exceedsDownloadSizeLimit(written + n, maxDownloadBytes)) {
                                sizeLimitExceeded = true
                                break
                            }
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
                                // Preserve PAUSED if pause landed between the
                                // last read and this tick: overwriting it with
                                // DOWNLOADING made job-finally processQueue
                                // relaunch the just-paused task immediately.
                                val persistTick = now - lastPersistMs >= 5_000L
                                if (persistTick) lastPersistMs = now
                                updateTask(initial.id, persist = persistTick) {
                                    it.copy(
                                        bytesDownloaded = written,
                                        totalBytes = total,
                                        speedBps = spd,
                                        status = if (it.status == DownloadStatus.PAUSED) DownloadStatus.PAUSED else DownloadStatus.DOWNLOADING,
                                    )
                                }
                                if (pct != lastNotifiedPct || total <= 0L) {
                                    lastNotifiedPct = pct
                                    notifMgr.notify(
                                        progressNotificationId(initial.id),
                                        buildNotification("${initial.item.title} · $pct%", pct, 100, total <= 0L),
                                    )
                                }
                            }
                        }
                        out.flush()
                    }
                }

                if (sizeLimitExceeded) {
                    // Streams are closed by the use{} blocks above, so the
                    // partial (plain file or SAF document) can be removed now;
                    // the throw lands in the FAILED handler with this message.
                    deleteLocalOutput(this, targetUri)
                    throw IllegalStateException(sizeLimitError)
                }

                // A clean EOF short of the advertised length (dropped connection, or
                // the local P2P server giving up on a stalled piece) is a truncated
                // file, not a completion: fail it so resume can Range-retry the rest
                // instead of marking a playable-looking partial file COMPLETED.
                // Overshoot (lying Content-Length/Content-Range total) likewise:
                // extra trailing bytes mean the file is not the advertised object.
                if (isDownloadIncomplete(written, total)) {
                    throw IllegalStateException("Download incomplete ($written/$total bytes). Resume to continue.")
                }

                // No suspension point existed between the read loop and this
                // COMPLETED write: a pause/cancel landing after EOF was
                // silently overwritten with COMPLETED. Check, and never
                // overwrite a PAUSED set by a racing pauseTask (the file is
                // complete on disk; resume's 416 path above completes it).
                currentCoroutineContext().ensureActive()
                updateTask(initial.id) {
                    if (it.status == DownloadStatus.PAUSED) {
                        it.copy(localUri = targetUri, bytesDownloaded = written, totalBytes = total.coerceAtLeast(written), speedBps = 0L)
                    } else {
                        it.copy(
                            localUri = targetUri,
                            bytesDownloaded = written,
                            totalBytes = total.coerceAtLeast(written),
                            speedBps = 0L,
                            status = DownloadStatus.COMPLETED,
                        )
                    }
                }
                if (_downloadsFlow.value.firstOrNull { it.id == initial.id }?.status == DownloadStatus.COMPLETED) {
                    notifyDownloadComplete(initial.id, initial.item.title)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Decide inside the CAS transform, not by pre-reading the flow: a
            // pause landing between the old pre-read and this write was
            // overwritten with FAILED, losing the user's PAUSED state.
            updateTask(initial.id) {
                if (it.status == DownloadStatus.PAUSED) it
                else it.copy(status = DownloadStatus.FAILED, errorMessage = t.message ?: "Download failed", speedBps = 0L)
            }
        } finally {
            cancelCallOnCompletion?.dispose()
            if (didIncrementP2P) {
                val remaining = localP2PUsers.updateAndGet { v -> if (v <= 1) 0 else v - 1 }
                if (remaining == 0) {
                    // Other concurrent downloads may still be streaming from the
                    // phone's local P2P server; only stop it when the last one ends.
                    runCatching { TorrentStreamEngine.stop() }
                }
            }
        }
    }

    /** Distinct progress notification per task so parallel downloads don't
     *  overwrite each other's single shared notification. */
    private fun progressNotificationId(taskId: String): Int =
        NOTIF_ID + 1 + (taskId.hashCode() and 0xFF)

    // Built once: buildNotification runs on the 700ms progress tick, and the
    // public (lock-screen) version is byte-identical every time, so rebuilding
    // a second NotificationCompat.Builder per tick was pure allocation churn.
    private val publicVersionNotification: Notification by lazy {
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Flux Downloads")
            .setContentText("Downloading…")
            .build()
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
            .setPublicVersion(publicVersionNotification)
            .setProgress(max, progress, indeterminate)
            .build()

    private fun notifyDownloadComplete(taskId: String, title: String) {
        val notifMgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Per-task id so back-to-back completions stack instead of the second
        // silently replacing the first one's notification.
        notifMgr.notify(
            NOTIF_ID + 1 + (taskId.hashCode() and 0xFF),
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Downloaded $title")
                .setContentText("Ready to watch offline in Library → Downloads")
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        private const val CHANNEL_ID = "flux_downloads"
        private const val NOTIF_ID = 4102
        private const val MAX_QUEUE_SIZE = 500
        private const val MAX_CONCURRENT = 3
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

        /** Re-reads the persisted queue after an in-process restore. */
        fun reloadFromPrefs(context: Context) {
            runCatching { _downloadsFlow.value = Prefs(context).getDownloads() }
        }

        fun enqueue(context: Context, task: DownloadTask) {
            // Append (FIFO): list order is execution order, so prepending let
            // each new task jump ahead of older queued ones (starvation under
            // sustained enqueues). Bound the queue so a runaway caller cannot
            // grow the in-memory list (and its persisted copy) without limit:
            // drop the oldest terminal entries first, then refuse if still full.
            var accepted = true
            mutateDownloads { list ->
                val deduped = list.filterNot { it.id == task.id }
                if (deduped.size >= MAX_QUEUE_SIZE) {
                    val trimmed = deduped.filterNot {
                        it.status == DownloadStatus.COMPLETED ||
                            it.status == DownloadStatus.FAILED
                    }
                    if (trimmed.size >= MAX_QUEUE_SIZE) {
                        accepted = false
                        return@mutateDownloads list
                    }
                    trimmed + task.copy(status = DownloadStatus.QUEUED)
                } else {
                    deduped + task.copy(status = DownloadStatus.QUEUED)
                }
            }
            if (!accepted) return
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
                // Blocking SAF delete must not run on the caller's (UI) thread.
                removed?.localUri?.let { uri ->
                    deleteScope.launch { deleteLocalOutput(context, uri) }
                }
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
        // Fire-and-forget IO scope for blocking SAF deletes off the UI thread.
        private val deleteScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private fun mutateDownloads(persist: Boolean = true, transform: (List<DownloadTask>) -> List<DownloadTask>) {
            _downloadsFlow.update { current -> transform(current).toList() }
            // Persist after the CAS commits (not inside the lambda, which may run
            // for a losing attempt): save the value that actually won. Skipped
            // only by the throttled 700ms progress ticks (see runDownload):
            // resume recomputes its offset from the file on disk, so a prefs
            // snapshot a few seconds stale loses nothing.
            if (persist) {
                FluxApp.instance.prefs.saveDownloads(_downloadsFlow.value)
            }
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

        private fun updateTask(id: String, persist: Boolean = true, transform: (DownloadTask) -> DownloadTask) {
            mutateDownloads(persist = persist) { list -> list.map { if (it.id == id) transform(it) else it } }
        }

        internal fun extractMagnetTrackers(magnet: String): List<String> =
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

        /**
         * Tolerant Content-Range start parse: the unit is case-insensitive and
         * spacing varies ("Bytes=500-...", "bytes 500-..."), where the old
         * `substringAfter("bytes ")` returned "" -> null and let a 206 slice
         * starting at 0 be appended onto a partial file (corruption).
         * "bytes star/total" (416) yields null, as does any malformed header.
         */
        internal fun parseContentRangeStart(header: String?): Long? {
            val range = header?.trim()?.lowercase()?.substringBefore('/')?.trim() ?: return null
            return range.removePrefix("bytes").trim().trimStart('=').trim()
                .substringBefore('-').trim().toLongOrNull()
        }

        /** Total file size from "bytes 500-999/2000" (or "bytes star/2000"); null if absent/malformed. */
        internal fun parseContentRangeTotal(header: String?): Long? {
            val total = header?.substringAfter('/', "")?.trim() ?: return null
            return total.toLongOrNull()?.takeIf { it > 0L }
        }

        /**
         * Download total from the body length, raised to the Content-Range
         * total when the server sent only a slice of the file. Without this,
         * a sliced 206 declared the partial file COMPLETED at slice EOF.
         */
        internal fun totalForDownload(
            resumeAccepted: Boolean,
            existingBytes: Long,
            bodyLen: Long,
            contentRangeTotal: Long?,
        ): Long {
            val fromBody = if (resumeAccepted && bodyLen > 0L) existingBytes + bodyLen else bodyLen.coerceAtLeast(0L)
            return if (contentRangeTotal != null && contentRangeTotal > fromBody) contentRangeTotal else fromBody
        }

        /** True when a known total was not met exactly at EOF (short or over-long). */
        internal fun isDownloadIncomplete(written: Long, total: Long): Boolean =
            total > 0L && written != total

        /**
         * Byte cap from [DownloadConfig.maxSizeGb]: non-positive means
         * unlimited (the Settings slider's "Unlimited" state, matching the
         * `> 0f` gates in the stream/download UI).
         */
        internal fun downloadSizeLimitBytes(maxSizeGb: Float): Long =
            if (maxSizeGb > 0f) {
                (maxSizeGb.toDouble() * 1024.0 * 1024.0 * 1024.0).toLong()
            } else {
                0L
            }

        /** True when a known byte count exceeds the cap; a zero cap is unlimited. */
        internal fun exceedsDownloadSizeLimit(totalBytes: Long, maxBytes: Long): Boolean =
            maxBytes > 0L && totalBytes > maxBytes

        /** Unknown free space (<= 0) never false-rejects a download. */
        internal fun hasEnoughFreeSpace(availableBytes: Long, neededBytes: Long): Boolean =
            availableBytes <= 0L || neededBytes <= availableBytes

        private fun statFsAvailableBytes(dir: File): Long {
            var existing: File? = dir
            while (existing != null && !existing.exists()) existing = existing.parentFile
            val target = existing ?: return 0L
            return runCatching { StatFs(target.absolutePath).availableBytes }
                .getOrElse { runCatching { target.usableSpace }.getOrDefault(0L) }
        }

        /**
         * Filesystem parent the next [openTargetOutput] file:// write will
         * land in, mirroring its fallthrough (confined existing file, else
         * the default app-external Flux dir). Null for SAF content://
         * destinations, which have no local path to StatFs.
         */
        private fun downloadDestinationParent(
            context: Context,
            treeUriStr: String,
            existingLocalUri: String?,
            append: Boolean,
        ): File? {
            if (!existingLocalUri.isNullOrBlank()) {
                if (existingLocalUri.startsWith("content://")) return null
                confinedLocalFile(context, existingLocalUri)?.let { return it.parentFile }
                if (append) return null
            }
            if (treeUriStr.startsWith("content://")) return null
            val extDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
            return File(extDir, "Flux")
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
                .replace(" ", "_").take(100)
                // Defensive: a dots-only title would make File(dir, name)
                // resolve oddly if ever used without an extension.
                .let { t -> if (t.all { it == '.' }) "" else t }
                .ifBlank { "FluxVideo" }
            val q = quality?.replace(Regex("[^A-Za-z0-9]"), "")?.take(16)?.takeIf { it.isNotBlank() }
            return listOfNotNull(cleanTitle, q).joinToString("_") + ".$ext"
        }

        /**
         * First free (or empty) candidate for [fileName] in [dir]. Two tasks for
         * the same title+quality (different releases) build the same safe name;
         * the app-external branch must not truncate the earlier task's file.
         */
        internal fun resolveNonClobberingFile(dir: File, fileName: String): File {
            val candidate = File(dir, fileName)
            if (!candidate.exists() || candidate.length() == 0L) return candidate
            val dot = fileName.lastIndexOf('.')
            val base = if (dot > 0) fileName.substring(0, dot) else fileName
            val ext = if (dot > 0) fileName.substring(dot) else ""
            var n = 1
            while (true) {
                val next = File(dir, "$base ($n)$ext")
                if (!next.exists() || next.length() == 0L) return next
                n++
            }
        }

        /**
         * Canonical-path confinement for file:// download targets: returns
         * the canonical file only when it is one of [roots] or beneath
         * one. Canonicalization collapses `..` and resolves symlinks, so
         * traversal and sibling-prefix tricks cannot escape.
         */
        internal fun confinedFileUnderRoots(path: String, roots: List<File>): File? {
            if (path.isBlank()) return null
            val candidate = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
            val allowed = roots.any { root ->
                val r = runCatching { root.canonicalFile }.getOrNull() ?: return@any false
                candidate == r ||
                    candidate.path.startsWith(if (r.path.endsWith(File.separator)) r.path else r.path + File.separator)
            }
            return if (allowed) candidate else null
        }

        private fun downloadRoots(context: Context): List<File> = listOfNotNull(
            runCatching { context.getExternalFilesDir(null) }.getOrNull(),
            runCatching { context.filesDir }.getOrNull(),
            runCatching { context.cacheDir }.getOrNull(),
        )

        /** The confined file for a stored file:// (or bare-path) localUri, or null when untrusted. */
        private fun confinedLocalFile(context: Context, localUri: String): File? {
            if (localUri.isBlank()) return null
            val uri = runCatching { Uri.parse(localUri) }.getOrNull() ?: return null
            val scheme = uri.scheme
            if (!scheme.isNullOrBlank() && !scheme.equals("file", ignoreCase = true)) return null
            val path = uri.path ?: localUri
            return confinedFileUnderRoots(path, downloadRoots(context))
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
                        // Sink-side confinement: a stored localUri outside
                        // the app's own download roots (planted via a
                        // restored backup or corrupted prefs) must never
                        // be truncated/written. Null here makes the call
                        // fall through to a fresh confined file (or fail
                        // when appending, per the contract below).
                        val f = confinedLocalFile(context, existingLocalUri)
                        if (f == null) null else {
                            f.parentFile?.mkdirs()
                            Uri.fromFile(f).toString() to FileOutputStream(f, append)
                        }
                    }
                }.getOrNull()
                if (existing != null) return existing
                if (append) return null
            }

            if (treeUriStr.startsWith("content://")) {
                // A revoked/malformed tree URI throws here (SecurityException /
                // IllegalArgumentException) rather than returning null: map to
                // the same null contract so the caller reports the folder error.
                val resolver = context.contentResolver
                val created = runCatching {
                    val treeUri = Uri.parse(treeUriStr)
                    val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                    DocumentsContract.createDocument(resolver, parentUri, "video/*", fileName)
                }.getOrNull() ?: return null
                val os = runCatching { resolver.openOutputStream(created, "w") }.getOrNull()
                if (os == null) {
                    // Permission lost between create and open: remove the orphan
                    // empty document instead of leaving one behind per retry.
                    runCatching { DocumentsContract.deleteDocument(resolver, created) }
                    return null
                }
                return created.toString() to os
            }

            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Flux")
            dir.mkdirs()
            val outFile = resolveNonClobberingFile(dir, fileName)
            return Uri.fromFile(outFile).toString() to FileOutputStream(outFile, false)
        }

        private fun existingSizeBytes(context: Context, localUri: String?): Long {
            if (localUri.isNullOrBlank()) return 0L
            return runCatching {
                if (localUri.startsWith("content://")) {
                    context.contentResolver.openAssetFileDescriptor(Uri.parse(localUri), "r")?.use { it.length.coerceAtLeast(0L) } ?: 0L
                } else {
                    val f = confinedLocalFile(context, localUri)
                    if (f != null && f.exists()) f.length() else 0L
                }
            }.getOrDefault(0L)
        }

        private fun deleteLocalOutput(context: Context, localUri: String) {
            runCatching {
                if (localUri.startsWith("content://")) {
                    DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(localUri))
                } else {
                    // Unconfined file targets are a no-op: deleting a
                    // planted path (e.g. shared_prefs XML) must never be
                    // reachable from a stored download task.
                    confinedLocalFile(context, localUri)?.delete()
                }
            }
        }
    }
}
