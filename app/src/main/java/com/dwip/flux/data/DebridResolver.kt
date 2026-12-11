package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Resolves Stremio P2P `infoHash` + `fileIdx` torrent links via TorrServe, Real-Debrid,
 * TorBox, or AllDebrid into direct HTTP streams playable inside ExoPlayer/libmpv, and browses
 * real-time Debrid cloud torrents & downloads.
 */
object DebridResolver {

    data class Config(
        val torrServeUrl: String = "",
        val realDebridKey: String = "",
        val torBoxKey: String = "",
        val allDebridKey: String = "",
    ) {
        val hasAnyResolver: Boolean
            get() = torrServeUrl.isNotBlank() ||
                realDebridKey.isNotBlank() ||
                torBoxKey.isNotBlank() ||
                allDebridKey.isNotBlank()

        val hasCloudBrowser: Boolean
            get() = realDebridKey.isNotBlank() ||
                torBoxKey.isNotBlank() ||
                allDebridKey.isNotBlank()
    }

    /**
     * TorrServe uses 1-based file indices while Stremio [FileLink.fileIdx] is 0-based.
     * `(fileIdx ?: 1).coerceAtLeast(1)` mapped both 0 and 1 to 1 (wrong-file bug).
     */
    internal fun torrServeIndex(fileIdx: Int?): Int = (fileIdx ?: 0).coerceAtLeast(0) + 1

    suspend fun resolveTorrent(
        file: FileLink,
        config: Config,
        // Callers that must not clobber a live P2P stream (next-episode prefetch during
        // playback, download preview) pass false: the built-in engine is a singleton,
        // so its fallthrough startStream would stop the currently playing torrent.
        allowP2PFallback: Boolean = true,
        onLog: (String) -> Unit = {},
    ): ResolveResult {
        val hash = file.infoHash?.trim()?.lowercase()
            ?: return ResolveResult.Failure("Missing infoHash on torrent stream.", emptyList())
        val magnet = Util.buildMagnetUri(hash, file.label, file.trackers)
        val log = mutableListOf<String>()
        fun note(msg: String) {
            log += msg
            onLog(msg)
        }

        // 1. TorrServe local / LAN HTTP streaming server
        if (config.torrServeUrl.isNotBlank()) {
            val base = config.torrServeUrl.trim().trimEnd('/')
            note("torrserve · streaming via $base")
            val indexParam = torrServeIndex(file.fileIdx)
            val encMagnet = URLEncoder.encode(magnet, "UTF-8")
            val streamUrl = "$base/stream/video.mkv?link=$encMagnet&index=$indexParam&play"
            // Add to TorrServe first and only report success on a 2xx: previously any
            // failure (incl. server unreachable) was swallowed and fake-succeeded.
            val addRes = try {
                val payload = JSONObject().apply {
                    put("action", "add")
                    put("link", magnet)
                    put("title", file.label)
                }.toString()
                Http.request(
                    url = "$base/torrents",
                    method = "POST",
                    body = payload,
                    contentType = "application/json",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            if (addRes != null && addRes.code in 200..299) {
                return ResolveResult.Success(
                    options = listOf(
                        StreamOption(
                            label = "TorrServe · ${file.label}",
                            url = streamUrl,
                            prefersMpv = file.likelyHevc10Bit && !DeviceCapabilities.current.decodes4kHevcMain10,
                            subtitles = file.subtitles,
                        ),
                    ),
                    log = log,
                )
            }
            note("torrserve · add failed (HTTP ${addRes?.code ?: "unreachable"}) – trying next resolver")
        }

        // 2. Real-Debrid API (failure falls through to the next resolver, never terminal)
        if (config.realDebridKey.isNotBlank()) {
            val res = resolveViaRealDebrid(hash, magnet, file, config.realDebridKey.trim(), ::note, log)
            if (res is ResolveResult.Success) return res
            note("realdebrid · failed – trying next resolver")
        }

        // 3. TorBox API (failure falls through to the next resolver, never terminal)
        if (config.torBoxKey.isNotBlank()) {
            val res = resolveViaTorBox(magnet, file, config.torBoxKey.trim(), ::note, log)
            if (res is ResolveResult.Success) return res
            note("torbox · failed – trying next resolver")
        }

        // 4. AllDebrid API
        if (config.allDebridKey.isNotBlank()) {
            val res = resolveViaAllDebrid(magnet, file, config.allDebridKey.trim(), ::note, log)
            if (res is ResolveResult.Success) return res
        }

        // 5. Built-in on-device P2P libtorrent4j streamer (no Debrid / no external app needed!)
        if (!allowP2PFallback) {
            return ResolveResult.Failure("No debrid resolver could provide this torrent.", log)
        }
        // startStream can throw (native session/server-socket/download failures);
        // the cloud steps above convert failures to ResolveResult, so this step must
        // too — otherwise the exception escapes into the caller's coroutine scope.
        return runCatching {
            TorrentStreamEngine.startStream(
                magnetUri = magnet,
                title = file.label,
                desiredFileIdx = file.fileIdx,
                hintPrefersMpv = file.likelyHevc10Bit,
                onLog = ::note,
            )
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            note("p2p · failed: ${err.message}")
            ResolveResult.Failure("P2P streaming failed: ${err.message ?: "unknown error"}", log)
        }
    }

    private suspend fun resolveViaRealDebrid(
        hash: String,
        magnet: String,
        file: FileLink,
        token: String,
        note: (String) -> Unit,
        log: List<String>,
    ): ResolveResult = runCatching {
        val auth = mapOf("Authorization" to "Bearer $token")
        note("real-debrid · adding magnet $hash")
        val addRes = Http.request(
            url = "https://api.real-debrid.com/rest/1.0/torrents/addMagnet",
            method = "POST",
            headers = auth,
            body = "magnet=${URLEncoder.encode(magnet, "UTF-8")}",
        )
        if (addRes.code !in 200..299) {
            return ResolveResult.Failure("Real-Debrid addMagnet failed (HTTP ${addRes.code}).", log)
        }
        val torrentId = JSONObject(addRes.body).optString("id")
        if (torrentId.isBlank()) {
            return ResolveResult.Failure("Real-Debrid returned empty torrent id.", log)
        }

        var infoJson = JSONObject()
        for (attempt in 0 until 6) {
            val infoRes = Http.request("https://api.real-debrid.com/rest/1.0/torrents/info/$torrentId", headers = auth)
            if (infoRes.code in 200..299) {
                infoJson = JSONObject(infoRes.body)
                val status = infoJson.optString("status")
                if (status == "waiting_files_selection") {
                    val files = infoJson.optJSONArray("files") ?: JSONArray()
                    val pickedId = pickRdFileId(files, file.fileIdx)
                    note("real-debrid · selecting file #$pickedId")
                    Http.request(
                        url = "https://api.real-debrid.com/rest/1.0/torrents/selectFiles/$torrentId",
                        method = "POST",
                        headers = auth,
                        body = "files=$pickedId",
                    )
                } else if (status == "downloaded") {
                    break
                } else if (status in listOf("magnet_error", "error", "virus", "dead")) {
                    return ResolveResult.Failure("Real-Debrid torrent error: $status", log)
                }
            }
            delay(1200L)
        }

        val links = infoJson.optJSONArray("links") ?: JSONArray()
        val firstLink = (0 until links.length()).mapNotNull { links.optString(it).takeIf { s -> s.startsWith("http") } }.firstOrNull()
            ?: return ResolveResult.Failure("Real-Debrid torrent is not cached yet (downloading in cloud).", log)

        note("real-debrid · unrestricting CDN link")
        val unRes = Http.request(
            url = "https://api.real-debrid.com/rest/1.0/unrestrict/link",
            method = "POST",
            headers = auth,
            body = "link=${URLEncoder.encode(firstLink, "UTF-8")}",
        )
        if (unRes.code !in 200..299) {
            return ResolveResult.Failure("Real-Debrid unrestrict failed (HTTP ${unRes.code}).", log)
        }
        val downloadUrl = JSONObject(unRes.body).optString("download").takeIf { it.startsWith("http") }
            ?: return ResolveResult.Failure("Real-Debrid returned no playable URL.", log)

        ResolveResult.Success(
            options = listOf(
                StreamOption(
                    label = "Real-Debrid · ${file.label}",
                    url = downloadUrl,
                    prefersMpv = file.likelyHevc10Bit && !DeviceCapabilities.current.decodes4kHevcMain10,
                    subtitles = file.subtitles,
                ),
            ),
            log = log,
        )
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        ResolveResult.Failure("Real-Debrid error: ${err.message}", log)
    }

    internal fun pickRdFileId(files: JSONArray, desiredIdx: Int?): String {
        val candidates = mutableListOf<Triple<Int, Long, String>>()
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            // Tolerant reads: Android org.json optInt/optLong do not coerce numeric
            // strings (see optTolerantLong below), so string-typed ids/sizes would
            // silently collapse to the defaults on-device only.
            val id = f.optTolerantInt("id", i + 1)
            val path = f.optString("path")
            val bytes = f.optTolerantLong("bytes", 0L)
            candidates += Triple(id, bytes, path)
        }
        if (desiredIdx != null && desiredIdx in candidates.indices) {
            return candidates[desiredIdx].first.toString()
        }
        val videoExt = listOf(".mkv", ".mp4", ".avi", ".mov", ".webm", ".m4v")
        val best = candidates.filter { (_, _, p) -> videoExt.any { p.endsWith(it, true) } }
            .maxByOrNull { it.second }
            ?: candidates.maxByOrNull { it.second }
        return best?.first?.toString() ?: "all"
    }

    private suspend fun resolveViaTorBox(
        magnet: String,
        file: FileLink,
        token: String,
        note: (String) -> Unit,
        log: List<String>,
    ): ResolveResult = runCatching {
        val auth = mapOf("Authorization" to "Bearer $token")
        note("torbox · creating torrent job")
        val payload = JSONObject().apply {
            put("magnet", magnet)
            put("allow_zip", false)
        }.toString()
        val createRes = Http.request(
            url = "https://api.torbox.app/v1/api/torrents/createtorrent",
            method = "POST",
            headers = auth,
            body = payload,
            contentType = "application/json",
        )
        if (createRes.code !in 200..299) {
            return ResolveResult.Failure("TorBox create failed (HTTP ${createRes.code}).", log)
        }
        val dataObj = JSONObject(createRes.body).optJSONObject("data")
        val torrentId = dataObj?.optTolerantInt("torrent_id", -1)?.takeIf { it >= 0 }
            ?: return ResolveResult.Failure("TorBox did not return torrent_id.", log)

        val fileId = file.fileIdx ?: 0
        note("torbox · requesting CDN link")
        val dlRes = Http.request(
            // Bearer header in `auth` carries the credential; never put the token in the URL (logs/proxies).
            url = "https://api.torbox.app/v1/api/torrents/requestdl?torrent_id=$torrentId&file_id=$fileId&zip_link=false",
            headers = auth,
        )
        if (dlRes.code !in 200..299) {
            return ResolveResult.Failure("TorBox requestdl failed (HTTP ${dlRes.code}).", log)
        }
        val dlUrl = JSONObject(dlRes.body).optString("data").takeIf { it.startsWith("http") }
            ?: return ResolveResult.Failure("TorBox returned no direct URL (torrent may still be caching).", log)

        ResolveResult.Success(
            options = listOf(
                StreamOption(
                    label = "TorBox · ${file.label}",
                    url = dlUrl,
                    prefersMpv = file.likelyHevc10Bit && !DeviceCapabilities.current.decodes4kHevcMain10,
                    subtitles = file.subtitles,
                ),
            ),
            log = log,
        )
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        ResolveResult.Failure("TorBox error: ${err.message}", log)
    }

    private suspend fun resolveViaAllDebrid(
        magnet: String,
        file: FileLink,
        token: String,
        note: (String) -> Unit,
        log: List<String>,
    ): ResolveResult = runCatching {
        val auth = mapOf("Authorization" to "Bearer $token")
        note("alldebrid · uploading magnet")
        val upRes = Http.request(
            url = "https://api.alldebrid.com/v4/magnet/upload?agent=Flux&magnets[]=${URLEncoder.encode(magnet, "UTF-8")}",
            headers = auth,
        )
        val magnetId = JSONObject(upRes.body)
            .optJSONObject("data")
            ?.optJSONArray("magnets")
            ?.optJSONObject(0)
            ?.optTolerantLong("id", -1L)
            ?.takeIf { it > 0L }
            ?: return ResolveResult.Failure("AllDebrid upload failed.", log)

        val statusRes = Http.request(
            url = "https://api.alldebrid.com/v4/magnet/status?agent=Flux&id=$magnetId",
            headers = auth,
        )
        val linksArr = JSONObject(statusRes.body)
            .optJSONObject("data")
            ?.optJSONObject("magnets")
            ?.optJSONArray("links")
            ?: JSONArray()
        val chosenIdx = (file.fileIdx ?: 0).coerceIn(0, (linksArr.length() - 1).coerceAtLeast(0))
        val lockedLink = linksArr.optJSONObject(chosenIdx)?.optString("link")?.takeIf { it.startsWith("http") }
            ?: (0 until linksArr.length()).mapNotNull { linksArr.optJSONObject(it)?.optString("link") }.firstOrNull()
            ?: return ResolveResult.Failure("AllDebrid magnet not cached yet.", log)

        note("alldebrid · unlocking link")
        val unlockRes = Http.request(
            url = "https://api.alldebrid.com/v4/link/unlock?agent=Flux&link=${URLEncoder.encode(lockedLink, "UTF-8")}",
            headers = auth,
        )
        val directUrl = JSONObject(unlockRes.body).optJSONObject("data")?.optString("link")?.takeIf { it.startsWith("http") }
            ?: return ResolveResult.Failure("AllDebrid unlock failed.", log)

        ResolveResult.Success(
            options = listOf(
                StreamOption(
                    label = "AllDebrid · ${file.label}",
                    url = directUrl,
                    prefersMpv = file.likelyHevc10Bit && !DeviceCapabilities.current.decodes4kHevcMain10,
                    subtitles = file.subtitles,
                ),
            ),
            log = log,
        )
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        ResolveResult.Failure("AllDebrid error: ${err.message}", log)
    }

    // -------------------------------------------------------------------------
    // Real-Time Debrid Cloud Browser (Real-Debrid, TorBox, AllDebrid)
    // -------------------------------------------------------------------------

    suspend fun fetchAllCloudFiles(config: Config): List<DebridCloudFile> = coroutineScope {
        val rdJob = async {
            val k = config.realDebridKey.trim()
            if (k.isBlank()) emptyList() else fetchRealDebridCloud(k)
        }
        val tbJob = async {
            val k = config.torBoxKey.trim()
            if (k.isBlank()) emptyList() else fetchTorBoxCloud(k)
        }
        val adJob = async {
            val k = config.allDebridKey.trim()
            if (k.isBlank()) emptyList() else fetchAllDebridCloud(k)
        }
        (rdJob.await() + tbJob.await() + adJob.await())
            .sortedByDescending { it.addedIso.orEmpty() }
    }

    private suspend fun fetchRealDebridCloud(token: String): List<DebridCloudFile> = coroutineScope {
        val auth = mapOf("Authorization" to "Bearer $token")
        val torrentsJob = async {
            runCatching {
                val res = Http.request("https://api.real-debrid.com/rest/1.0/torrents?limit=50", headers = auth)
                if (res.code in 200..299) parseRealDebridTorrents(res.body) else emptyList()
            }.getOrElse { err -> if (err is CancellationException) throw err else emptyList() }
        }
        val downloadsJob = async {
            runCatching {
                val res = Http.request("https://api.real-debrid.com/rest/1.0/downloads?limit=50", headers = auth)
                if (res.code in 200..299) parseRealDebridDownloads(res.body) else emptyList()
            }.getOrElse { err -> if (err is CancellationException) throw err else emptyList() }
        }
        downloadsJob.await() + torrentsJob.await()
    }

    private suspend fun fetchTorBoxCloud(token: String): List<DebridCloudFile> = runCatching {
        val auth = mapOf("Authorization" to "Bearer $token")
        val res = Http.request("https://api.torbox.app/v1/api/torrents/mylist?bypass_cache=true", headers = auth)
        if (res.code in 200..299) parseTorBoxCloud(res.body) else emptyList()
    }.getOrElse { err -> if (err is CancellationException) throw err else emptyList() }

    private suspend fun fetchAllDebridCloud(token: String): List<DebridCloudFile> = runCatching {
        val auth = mapOf("Authorization" to "Bearer $token")
        val res = Http.request("https://api.alldebrid.com/v4/magnet/status?agent=Flux", headers = auth)
        if (res.code in 200..299) parseAllDebridCloud(res.body) else emptyList()
    }.getOrElse { err -> if (err is CancellationException) throw err else emptyList() }

    suspend fun unrestrictCloudFile(file: DebridCloudFile, config: Config): Result<StreamOption> = runCatching {
        if (!file.directUrl.isNullOrBlank() && file.directUrl.startsWith("http")) {
            return@runCatching StreamOption(
                label = "${file.provider.label} · ${file.name}",
                url = file.directUrl,
                prefersMpv = Util.isLikelyHevc10Bit(file.name) && !DeviceCapabilities.current.decodes4kHevcMain10,
            )
        }
        when (file.provider) {
            DebridProvider.REAL_DEBRID -> {
                val token = config.realDebridKey.trim().takeIf { it.isNotBlank() }
                    ?: error("Missing Real-Debrid API key")
                val locked = file.lockedLink ?: error("Torrent has no unrestricted links ready (${file.status})")
                val res = Http.request(
                    url = "https://api.real-debrid.com/rest/1.0/unrestrict/link",
                    method = "POST",
                    headers = mapOf("Authorization" to "Bearer $token"),
                    body = "link=${URLEncoder.encode(locked, "UTF-8")}",
                )
                val dl = JSONObject(res.body).optString("download").takeIf { it.startsWith("http") }
                    ?: error("Real-Debrid unrestrict failed (HTTP ${res.code})")
                StreamOption(
                    label = "RD · ${file.name}",
                    url = dl,
                    prefersMpv = Util.isLikelyHevc10Bit(file.name) && !DeviceCapabilities.current.decodes4kHevcMain10,
                )
            }
            DebridProvider.TORBOX -> {
                val token = config.torBoxKey.trim().takeIf { it.isNotBlank() }
                    ?: error("Missing TorBox API key")
                val res = Http.request(
                    url = "https://api.torbox.app/v1/api/torrents/requestdl?torrent_id=${file.id}&file_id=${file.fileId}&zip_link=false",
                    headers = mapOf("Authorization" to "Bearer $token"),
                )
                val dl = JSONObject(res.body).optString("data").takeIf { it.startsWith("http") }
                    ?: error("TorBox link not ready (${file.status})")
                StreamOption(
                    label = "TorBox · ${file.name}",
                    url = dl,
                    prefersMpv = Util.isLikelyHevc10Bit(file.name) && !DeviceCapabilities.current.decodes4kHevcMain10,
                )
            }
            DebridProvider.ALLDEBRID -> {
                val token = config.allDebridKey.trim().takeIf { it.isNotBlank() }
                    ?: error("Missing AllDebrid API key")
                val locked = file.lockedLink ?: error("AllDebrid magnet not ready (${file.status})")
                val res = Http.request(
                    url = "https://api.alldebrid.com/v4/link/unlock?agent=Flux&link=${URLEncoder.encode(locked, "UTF-8")}",
                    headers = mapOf("Authorization" to "Bearer $token"),
                )
                val dl = JSONObject(res.body).optJSONObject("data")?.optString("link")?.takeIf { it.startsWith("http") }
                    ?: error("AllDebrid unlock failed (HTTP ${res.code})")
                StreamOption(
                    label = "AllDebrid · ${file.name}",
                    url = dl,
                    prefersMpv = Util.isLikelyHevc10Bit(file.name) && !DeviceCapabilities.current.decodes4kHevcMain10,
                )
            }
        }
    }.onFailure { err -> if (err is CancellationException) throw err }

    suspend fun deleteCloudFile(file: DebridCloudFile, config: Config): Boolean = runCatching {
        when (file.provider) {
            DebridProvider.REAL_DEBRID -> {
                val token = config.realDebridKey.trim().ifBlank { return false }
                val endpoint = if (file.kind == DebridItemKind.DOWNLOAD) {
                    "https://api.real-debrid.com/rest/1.0/downloads/delete/${file.id}"
                } else {
                    "https://api.real-debrid.com/rest/1.0/torrents/delete/${file.id}"
                }
                val res = Http.request(
                    url = endpoint,
                    method = "DELETE",
                    headers = mapOf("Authorization" to "Bearer $token"),
                )
                res.code in 200..299
            }
            DebridProvider.TORBOX -> {
                val token = config.torBoxKey.trim().ifBlank { return false }
                val tid = file.id.toLongOrNull() ?: return false
                val payload = JSONObject().put("torrent_id", tid).put("operation", "delete").toString()
                val res = Http.request(
                    url = "https://api.torbox.app/v1/api/torrents/controltorrent",
                    method = "POST",
                    headers = mapOf("Authorization" to "Bearer $token"),
                    body = payload,
                    contentType = "application/json",
                )
                res.code in 200..299
            }
            DebridProvider.ALLDEBRID -> {
                val token = config.allDebridKey.trim().ifBlank { return false }
                val res = Http.request(
                    url = "https://api.alldebrid.com/v4/magnet/delete?agent=Flux&id=${file.id}",
                    headers = mapOf("Authorization" to "Bearer $token"),
                )
                res.code in 200..299
            }
        }
    }.getOrElse { err -> if (err is CancellationException) throw err else false }

    /**
     * Tolerant numeric read for cloud payloads. Android's org.json `optLong`/`optInt`
     * do NOT coerce numeric strings (they return the default), unlike the desktop
     * json-java used in unit tests — so a string-typed size/id silently became 0, or
     * dropped the TorBox/AllDebrid entry when its id defaulted to -1, on-device only.
     * Reading via `opt()` -> `toString()` -> parse normalizes JSON numbers, numeric
     * strings and decimal strings alike; non-numeric junk degrades to the default.
     */
    private fun JSONObject.optTolerantLong(key: String, defaultValue: Long = 0L): Long {
        val raw = opt(key) ?: return defaultValue
        if (raw === JSONObject.NULL) return defaultValue
        val text = raw.toString().trim()
        return text.toLongOrNull() ?: text.toDoubleOrNull()?.toLong() ?: defaultValue
    }

    private fun JSONObject.optTolerantInt(key: String, defaultValue: Int = 0): Int =
        optTolerantLong(key, defaultValue.toLong())
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

    /**
     * Cloud status is display-only in these parsers (no ready/downloaded branch here;
     * `unrestrictCloudFile` keys off link presence), so preserve the payload's casing
     * (AllDebrid "Ready" vs Real-Debrid "downloaded") and only trim whitespace /
     * substitute the fallback when blank or missing — plain `optString(key, fallback)`
     * returns "" for a present-but-blank status, bypassing the fallback.
     */
    private fun JSONObject.optCloudStatus(key: String, fallback: String): String =
        optString(key).trim().takeIf { it.isNotBlank() } ?: fallback

    fun parseRealDebridTorrents(json: String): List<DebridCloudFile> {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val links = o.optJSONArray("links")
            var lockedLink: String? = null
            if (links != null) {
                for (j in 0 until links.length()) {
                    val candidate = links.optString(j).trim()
                    if (candidate.startsWith("http")) {
                        lockedLink = candidate
                        break
                    }
                }
            }
            DebridCloudFile(
                id = id,
                provider = DebridProvider.REAL_DEBRID,
                kind = DebridItemKind.TORRENT,
                name = o.optString("filename").trim().takeIf { it.isNotBlank() } ?: id,
                bytes = o.optTolerantLong("bytes", 0L),
                status = o.optCloudStatus("status", "unknown"),
                addedIso = o.optString("added").takeIf { it.isNotBlank() },
                lockedLink = lockedLink,
                infoHash = o.optString("hash").takeIf { it.isNotBlank() },
            )
        }
    }

    fun parseRealDebridDownloads(json: String): List<DebridCloudFile> {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            DebridCloudFile(
                id = id,
                provider = DebridProvider.REAL_DEBRID,
                kind = DebridItemKind.DOWNLOAD,
                name = o.optString("filename").trim().takeIf { it.isNotBlank() } ?: id,
                bytes = o.optTolerantLong("filesize", 0L),
                status = "ready",
                addedIso = o.optString("generated").takeIf { it.isNotBlank() },
                directUrl = o.optString("download").takeIf { it.startsWith("http") },
            )
        }
    }

    fun parseTorBoxCloud(json: String): List<DebridCloudFile> {
        val data = runCatching { JSONObject(json).optJSONArray("data") }.getOrNull() ?: return emptyList()
        val videoExts = setOf(".mkv", ".mp4", ".avi", ".mov", ".webm", ".ts", ".m4v")
        return (0 until data.length()).mapNotNull { i ->
            val o = data.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optTolerantLong("id", -1L).takeIf { it >= 0L }?.toString() ?: return@mapNotNull null
            val files = o.optJSONArray("files")
            var chosenFileId = 0
            var bestSize = -1L
            if (files != null) {
                for (j in 0 until files.length()) {
                    val f = files.optJSONObject(j) ?: continue
                    val fname = f.optString("name").trim().lowercase()
                    val fsize = f.optTolerantLong("size", 0L)
                    val isVideo = videoExts.any { fname.endsWith(it) }
                    val score = if (isVideo) fsize + 1_000_000_000_000L else fsize
                    if (score > bestSize) {
                        bestSize = score
                        chosenFileId = f.optTolerantInt("id", j)
                    }
                }
            }
            DebridCloudFile(
                id = id,
                provider = DebridProvider.TORBOX,
                kind = DebridItemKind.TORRENT,
                name = o.optString("name").trim().takeIf { it.isNotBlank() } ?: id,
                bytes = o.optTolerantLong("size", 0L),
                status = o.optCloudStatus("download_state", "cached"),
                addedIso = o.optString("updated_at").takeIf { it.isNotBlank() },
                infoHash = o.optString("hash").takeIf { it.isNotBlank() },
                fileId = chosenFileId,
            )
        }
    }

    fun parseAllDebridCloud(json: String): List<DebridCloudFile> {
        val magnets = runCatching {
            JSONObject(json).optJSONObject("data")?.optJSONArray("magnets")
        }.getOrNull() ?: return emptyList()
        val videoExts = setOf(".mkv", ".mp4", ".avi", ".mov", ".webm", ".ts", ".m4v")
        return (0 until magnets.length()).mapNotNull { i ->
            val o = magnets.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optTolerantLong("id", -1L).takeIf { it >= 0L }?.toString() ?: return@mapNotNull null
            val links = o.optJSONArray("links")
            var bestLink: String? = null
            var bestScore = -1L
            if (links != null) {
                for (j in 0 until links.length()) {
                    val l = links.optJSONObject(j) ?: continue
                    val url = l.optString("link").trim().takeIf { it.startsWith("http") } ?: continue
                    val fname = l.optString("filename").trim().lowercase()
                    val fsize = l.optTolerantLong("size", 0L)
                    val score = if (videoExts.any { fname.endsWith(it) }) fsize + 1_000_000_000_000L else fsize
                    if (score > bestScore) {
                        bestScore = score
                        bestLink = url
                    }
                }
            }
            DebridCloudFile(
                id = id,
                provider = DebridProvider.ALLDEBRID,
                kind = DebridItemKind.TORRENT,
                name = o.optString("filename").trim().takeIf { it.isNotBlank() } ?: id,
                bytes = o.optTolerantLong("size", 0L),
                status = o.optCloudStatus("status", "Ready"),
                addedIso = o.optString("completionDate").takeIf { it.isNotBlank() },
                lockedLink = bestLink,
                infoHash = o.optString("hash").takeIf { it.isNotBlank() },
            )
        }
    }
}
