package com.dwip.flux.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
        // Premiumize API key (sent as a Bearer token per the official API docs).
        // Prefs/Settings wiring is pending (see resolveViaPremiumize); the field
        // defaults to blank so existing Config constructions keep compiling.
        val premiumizeKey: String = "",
    ) {
        val hasAnyResolver: Boolean
            get() = torrServeUrl.isNotBlank() ||
                realDebridKey.isNotBlank() ||
                torBoxKey.isNotBlank() ||
                allDebridKey.isNotBlank() ||
                premiumizeKey.isNotBlank()

        // Premiumize participates in resolveTorrent only for now: cloud listing
        // needs a DebridProvider enum entry (Models.kt) wired in its whens.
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

    private val hexInfoHashRegex = Regex("^[a-f0-9]{40}$")
    private val base32InfoHashRegex = Regex("^[a-z2-7]{32}$")

    /**
     * Validates the torrent hash before it reaches buildMagnetUri/providers/P2P.
     * A blank or garbage infoHash used to flow straight into a magnet with an
     * empty/invalid btih, failing every cloud resolver opaquely and burning the
     * full P2P metadata timeout ladder (~95s of blocked attempts). Falls back to
     * extracting the hash from the stream URL when the field is missing/invalid.
     */
    internal fun normalizeTorrentHash(infoHash: String?, url: String?): String? {
        val fromField = infoHash?.trim()?.lowercase()
            ?.takeIf { it.matches(hexInfoHashRegex) || it.matches(base32InfoHashRegex) }
        if (fromField != null) return fromField
        return Util.extractInfoHash(url)?.trim()?.lowercase()
            ?.takeIf { it.matches(hexInfoHashRegex) || it.matches(base32InfoHashRegex) }
    }

    suspend fun resolveTorrent(
        file: FileLink,
        config: Config,
        // Callers that must not clobber a live P2P stream (next-episode prefetch during
        // playback, download preview) pass false: the built-in engine is a singleton,
        // so its fallthrough startStream would stop the currently playing torrent.
        allowP2PFallback: Boolean = true,
        onLog: (String) -> Unit = {},
    ): ResolveResult {
        val hash = normalizeTorrentHash(file.infoHash, file.url)
            ?: return ResolveResult.Failure("Missing or invalid infoHash on torrent stream.", emptyList())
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
                            prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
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

        // 5. Premiumize API (failure falls through to the next resolver, never terminal)
        if (config.premiumizeKey.isNotBlank()) {
            val res = resolveViaPremiumize(magnet, file, config.premiumizeKey.trim(), ::note, log)
            if (res is ResolveResult.Success) return res
            note("premiumize · failed – trying next resolver")
        }

        // 6. Built-in on-device P2P libtorrent4j streamer (no Debrid / no external app needed!)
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
        val torrentId = JSONObject(addRes.body).optString("id").trim()
        if (torrentId.isBlank()) {
            return ResolveResult.Failure("Real-Debrid returned empty torrent id.", log)
        }

        var infoJson = JSONObject()
        // Wall-clock cap on the poll phase: each Http.request may itself take up
        // to its 120s call timeout, so the attempt count alone allowed ~12 min
        // of polling before giving up (and before caller cancellation, which
        // cannot interrupt an in-flight blocking execute, was ever noticed).
        val pollDeadlineMs = System.currentTimeMillis() + 60_000L
        for (attempt in 0 until 6) {
            currentCoroutineContext().ensureActive()
            if (System.currentTimeMillis() > pollDeadlineMs) break
            val infoRes = Http.request("https://api.real-debrid.com/rest/1.0/torrents/info/$torrentId", headers = auth)
            if (infoRes.code in 200..299) {
                // One malformed info body must not abort the whole resolve (the
                // outer runCatching turned it into a terminal Failure): keep the
                // last good parse and let the next poll retry.
                runCatching { JSONObject(infoRes.body) }.getOrNull()?.let { infoJson = it }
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
        val firstLink = (0 until links.length()).mapNotNull { links.optString(it).trim().takeIf { s -> s.startsWith("http") } }.firstOrNull()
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
        val downloadUrl = JSONObject(unRes.body).optString("download").trim().takeIf { it.startsWith("http") }
            ?: return ResolveResult.Failure("Real-Debrid returned no playable URL.", log)

        ResolveResult.Success(
            options = listOf(
                StreamOption(
                    label = "Real-Debrid · ${file.label}",
                    url = downloadUrl,
                    prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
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
        // requestdl right after createtorrent fails while the torrent is still
        // caching server-side (HTTP 200 with no data link): poll a few times
        // like the Real-Debrid path instead of failing the whole resolve.
        var dlUrl: String? = null
        val pollDeadlineMs = System.currentTimeMillis() + 45_000L
        for (attempt in 0 until 4) {
            currentCoroutineContext().ensureActive()
            if (System.currentTimeMillis() > pollDeadlineMs) break
            val dlRes = Http.request(
                // Bearer header in `auth` carries the credential; never put the token in the URL (logs/proxies).
                url = "https://api.torbox.app/v1/api/torrents/requestdl?torrent_id=$torrentId&file_id=$fileId&zip_link=false",
                headers = auth,
            )
            if (dlRes.code in 200..299) {
                dlUrl = parseTorBoxDirectLink(dlRes.body)
                if (dlUrl != null) break
            }
            if (attempt < 3) delay(1500L)
        }
        dlUrl ?: return ResolveResult.Failure("TorBox returned no direct URL (torrent may still be caching).", log)

        ResolveResult.Success(
            options = listOf(
                StreamOption(
                    label = "TorBox · ${file.label}",
                    url = dlUrl,
                    prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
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

        // Poll the status a few times like the TorBox/Real-Debrid paths: right
        // after upload the magnet is usually still being processed server-side,
        // so a single status read returned no links and failed resolvable
        // magnets straight into the Premiumize/P2P fallthrough.
        var linksArr = JSONArray()
        val pollDeadlineMs = System.currentTimeMillis() + 45_000L
        for (attempt in 0 until 4) {
            currentCoroutineContext().ensureActive()
            if (System.currentTimeMillis() > pollDeadlineMs) break
            val statusRes = Http.request(
                url = "https://api.alldebrid.com/v4/magnet/status?agent=Flux&id=$magnetId",
                headers = auth,
            )
            // A malformed/non-2xx body on one poll must not abort the resolve via
            // the outer runCatching: treat it as "no links yet" and keep polling
            // (the old bare JSONObject(...) threw straight to a terminal Failure).
            linksArr = runCatching {
                JSONObject(statusRes.body)
                    .optJSONObject("data")
                    ?.optJSONObject("magnets")
                    ?.optJSONArray("links")
            }.getOrNull() ?: JSONArray()
            val hasLink = (0 until linksArr.length()).any { idx ->
                linksArr.optJSONObject(idx)?.optString("link")?.trim()?.startsWith("http") == true
            }
            if (hasLink) break
            if (attempt < 3) delay(1500L)
        }
        val chosenIdx = pickAllDebridLinkIndex(linksArr, file.fileIdx)
        val lockedLink = if (chosenIdx >= 0) {
            linksArr.optJSONObject(chosenIdx)?.optString("link")?.trim()?.takeIf { it.startsWith("http") }
        } else {
            null
        } ?: return ResolveResult.Failure("AllDebrid magnet not cached yet.", log)

        note("alldebrid · unlocking link")
        val unlockRes = Http.request(
            url = "https://api.alldebrid.com/v4/link/unlock?agent=Flux&link=${URLEncoder.encode(lockedLink, "UTF-8")}",
            headers = auth,
        )
        val directUrl = JSONObject(unlockRes.body).optJSONObject("data")?.optString("link")?.trim()?.takeIf { it.startsWith("http") }
            ?: return ResolveResult.Failure("AllDebrid unlock failed.", log)

        ResolveResult.Success(
            options = listOf(
                StreamOption(
                    label = "AllDebrid · ${file.label}",
                    url = directUrl,
                    prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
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
    // Premiumize (official API docs: https://www.premiumize.me/api)
    // Auth: `Authorization: Bearer <api_key>` header (recommended by the docs;
    // legacy ?apikey= also accepted server-side, deliberately not used).
    // Every endpoint returns HTTP 200 with a {"status":"success"|"error",...}
    // envelope, so parsers below check `status`, not just the HTTP code.
    // Flow: POST /api/transfer/directdl (src=magnet) resolves a cached torrent
    // synchronously to content[] links; on a miss, POST /api/transfer/create
    // queues the transfer, GET /api/transfer/list is polled until
    // finished/seeding, then /api/item/details (single file) or
    // /api/folder/list (multi-file folder) yields the playable `link`.
    // -------------------------------------------------------------------------

    internal data class PremiumizeEntry(
        val path: String,
        val size: Long,
        val link: String,
    )

    internal data class PremiumizeTransfer(
        val id: String,
        val name: String,
        val status: String,
        val progress: Float,
        val fileId: String?,
        val folderId: String?,
    )

    private suspend fun resolveViaPremiumize(
        magnet: String,
        file: FileLink,
        token: String,
        note: (String) -> Unit,
        log: List<String>,
    ): ResolveResult = runCatching {
        val auth = mapOf("Authorization" to "Bearer $token")
        fun premiumizeSuccess(label: String, url: String) = ResolveResult.Success(
            options = listOf(
                StreamOption(
                    label = label,
                    url = url,
                    prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
                    subtitles = file.subtitles,
                ),
            ),
            log = log,
        )

        note("premiumize · resolving via directdl")
        val directRes = Http.request(
            url = "https://www.premiumize.me/api/transfer/directdl",
            method = "POST",
            headers = auth,
            body = "src=${URLEncoder.encode(magnet, "UTF-8")}",
        )
        val directEntries = if (directRes.code in 200..299) {
            parsePremiumizeDirectDl(directRes.body)
        } else {
            emptyList()
        }
        pickPremiumizeEntry(directEntries, file.fileIdx)?.let { entry ->
            note("premiumize · directdl hit")
            return@runCatching premiumizeSuccess("Premiumize · ${file.label}", entry.link)
        }

        // directdl miss (torrent not cached): queue a transfer and poll it.
        note("premiumize · directdl miss – creating transfer")
        val createRes = Http.request(
            url = "https://www.premiumize.me/api/transfer/create",
            method = "POST",
            headers = auth,
            body = "src=${URLEncoder.encode(magnet, "UTF-8")}",
        )
        val transferId = (if (createRes.code in 200..299) {
            parsePremiumizeCreatedTransferId(createRes.body)
        } else {
            null
        }) ?: return@runCatching ResolveResult.Failure(
            "Premiumize directdl + transfer/create failed (HTTP ${createRes.code}).", log,
        )

        var fileId: String? = null
        var folderId: String? = null
        var finished = false
        val pollDeadlineMs = System.currentTimeMillis() + 90_000L
        for (attempt in 0 until 10) {
            currentCoroutineContext().ensureActive()
            if (System.currentTimeMillis() > pollDeadlineMs) break
            val listRes = Http.request(
                url = "https://www.premiumize.me/api/transfer/list",
                headers = auth,
            )
            val transfer = if (listRes.code in 200..299) {
                parsePremiumizeTransfers(listRes.body).firstOrNull { it.id == transferId }
            } else {
                null
            }
            if (transfer != null) {
                if (transfer.status.equals("error", ignoreCase = true)) {
                    return@runCatching ResolveResult.Failure("Premiumize transfer errored.", log)
                }
                if (transfer.status.equals("finished", ignoreCase = true) ||
                    transfer.status.equals("seeding", ignoreCase = true)
                ) {
                    fileId = transfer.fileId
                    folderId = transfer.folderId
                    finished = true
                    break
                }
            }
            if (attempt < 9) delay(2000L)
        }
        if (!finished) {
            return@runCatching ResolveResult.Failure(
                "Premiumize torrent is not cached yet (transfer still downloading).", log,
            )
        }

        val downloadUrl = when {
            !fileId.isNullOrBlank() -> {
                val itemRes = Http.request(
                    url = "https://www.premiumize.me/api/item/details?id=${URLEncoder.encode(fileId, "UTF-8")}",
                    headers = auth,
                )
                if (itemRes.code in 200..299) parsePremiumizeItemLink(itemRes.body) else null
            }
            !folderId.isNullOrBlank() -> {
                val folderRes = Http.request(
                    url = "https://www.premiumize.me/api/folder/list?id=${URLEncoder.encode(folderId, "UTF-8")}",
                    headers = auth,
                )
                val entries = if (folderRes.code in 200..299) {
                    parsePremiumizeFolder(folderRes.body)
                } else {
                    emptyList()
                }
                pickPremiumizeEntry(entries, file.fileIdx)?.link
            }
            else -> null
        }?.takeIf { it.startsWith("http") }
            ?: return@runCatching ResolveResult.Failure(
                "Premiumize transfer finished but no playable link resolved.", log,
            )

        premiumizeSuccess("Premiumize · ${file.label}", downloadUrl)
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        ResolveResult.Failure("Premiumize error: ${err.message}", log)
    }

    /** String-or-number id read for Premiumize payloads (ids are strings in
     *  the docs, but tolerate numeric ids / JSONObject.NULL / "null"). */
    private fun JSONObject.optPremiumizeId(key: String): String? {
        val raw = opt(key) ?: return null
        if (raw === JSONObject.NULL) return null
        return raw.toString().trim().takeIf { it.isNotBlank() && it != "null" }
    }

    private fun premiumizeSuccessObject(json: String): JSONObject? = runCatching {
        JSONObject(json).takeIf { it.optString("status").equals("success", ignoreCase = true) }
    }.getOrNull()

    internal fun parsePremiumizeDirectDl(json: String): List<PremiumizeEntry> {
        val obj = premiumizeSuccessObject(json) ?: return emptyList()
        val content = obj.optJSONArray("content") ?: return emptyList()
        return (0 until content.length()).mapNotNull { i ->
            val e = content.optJSONObject(i) ?: return@mapNotNull null
            val link = e.optString("link").trim().takeIf { it.startsWith("http") } ?: return@mapNotNull null
            PremiumizeEntry(
                path = e.optString("path").trim(),
                size = e.optTolerantLong("size", 0L).coerceAtLeast(0L),
                link = link,
            )
        }
    }

    internal fun parsePremiumizeCreatedTransferId(json: String): String? =
        premiumizeSuccessObject(json)?.optPremiumizeId("id")

    internal fun parsePremiumizeTransfers(json: String): List<PremiumizeTransfer> {
        val obj = premiumizeSuccessObject(json) ?: return emptyList()
        val arr = obj.optJSONArray("transfers") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val t = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = t.optPremiumizeId("id") ?: return@mapNotNull null
            val progress = when (val raw = t.opt("progress")) {
                is Number -> raw.toFloat()
                is String -> raw.trim().toFloatOrNull() ?: 0f
                else -> 0f
            }
            PremiumizeTransfer(
                id = id,
                name = t.optString("name").trim().ifBlank { id },
                status = t.optString("status").trim(),
                progress = progress,
                fileId = t.optPremiumizeId("file_id"),
                folderId = t.optPremiumizeId("folder_id"),
            )
        }
    }

    internal fun parsePremiumizeItemLink(json: String): String? =
        premiumizeSuccessObject(json)?.optString("link")?.trim()?.takeIf { it.startsWith("http") }

    internal fun parsePremiumizeFolder(json: String): List<PremiumizeEntry> {
        val obj = premiumizeSuccessObject(json) ?: return emptyList()
        val content = obj.optJSONArray("content") ?: return emptyList()
        return (0 until content.length()).mapNotNull { i ->
            val e = content.optJSONObject(i) ?: return@mapNotNull null
            if (e.optString("type").equals("folder", ignoreCase = true)) return@mapNotNull null
            val link = e.optString("link").trim().takeIf { it.startsWith("http") } ?: return@mapNotNull null
            PremiumizeEntry(
                path = e.optString("name").trim(),
                size = e.optTolerantLong("size", 0L).coerceAtLeast(0L),
                link = link,
            )
        }
    }

    /**
     * directdl `content[]` order follows the torrent's file order; folder/list
     * entries are used the same way. A desired index is honoured when in
     * range (mirrors pickRdFileId); otherwise the largest video file wins.
     */
    internal fun pickPremiumizeEntry(entries: List<PremiumizeEntry>, desiredIdx: Int?): PremiumizeEntry? {
        if (entries.isEmpty()) return null
        if (desiredIdx != null && desiredIdx in entries.indices) return entries[desiredIdx]
        val videoExt = listOf(".mkv", ".mp4", ".avi", ".mov", ".webm", ".m4v", ".ts")
        return entries.filter { e -> videoExt.any { e.path.endsWith(it, ignoreCase = true) } }
            .maxByOrNull { it.size }
            ?: entries.maxByOrNull { it.size }
    }

    /**
     * Index of the AllDebrid `links[]` entry to unlock. The desired file index
     * wins when it is in range and http; otherwise (null/out-of-range, the
     * sibling resolvers' fallback) the largest video link wins instead of
     * blindly taking entry 0, which in a pack is frequently a sample. -1 when
     * no http link exists.
     */
    internal fun pickAllDebridLinkIndex(links: JSONArray, desiredIdx: Int?): Int {
        fun httpLinkAt(i: Int): String? =
            links.optJSONObject(i)?.optString("link")?.trim()?.takeIf { it.startsWith("http") }

        if (desiredIdx != null && desiredIdx in 0 until links.length() && httpLinkAt(desiredIdx) != null) {
            return desiredIdx
        }
        val videoExt = listOf(".mkv", ".mp4", ".avi", ".mov", ".webm", ".m4v", ".ts")
        var bestIdx = -1
        var bestIsVideo = false
        var bestSize = Long.MIN_VALUE
        for (i in 0 until links.length()) {
            val entry = links.optJSONObject(i) ?: continue
            if (httpLinkAt(i) == null) continue
            val fname = entry.optString("filename").trim().lowercase()
            val fsize = entry.optTolerantLong("size", 0L).coerceAtLeast(0L)
            val isVideo = videoExt.any { fname.endsWith(it) }
            if (bestIdx == -1 || (isVideo && !bestIsVideo) || (isVideo == bestIsVideo && fsize > bestSize)) {
                bestIdx = i
                bestIsVideo = isVideo
                bestSize = fsize
            }
        }
        return bestIdx
    }

    internal fun parseTorBoxDirectLink(json: String): String? = runCatching {
        val obj = JSONObject(json)
        // An explicit failure envelope must not yield a link even if a stray
        // http string sits in `data` (Premiumize checks its envelope likewise).
        if (obj.opt("success")?.toString()?.equals("false", ignoreCase = true) == true) {
            return@runCatching null
        }
        obj.optString("data").trim().takeIf { it.startsWith("http") }
    }.getOrNull()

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
                val dl = JSONObject(res.body).optString("download").trim().takeIf { it.startsWith("http") }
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
                val dl = parseTorBoxDirectLink(res.body)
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
                val dl = JSONObject(res.body).optJSONObject("data")?.optString("link")?.trim()?.takeIf { it.startsWith("http") }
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
        text.toLongOrNull()?.let { return it }
        // "NaN"/"Infinity" parse as doubles: NaN.toLong() is 0 (a phantom id 0
        // passing >= 0 checks) and saturating conversions turn overflow junk
        // like "1e100" into Long.MAX_VALUE (wins every largest-file pick).
        val d = text.toDoubleOrNull() ?: return defaultValue
        if (!d.isFinite() || d < Long.MIN_VALUE.toDouble() || d > Long.MAX_VALUE.toDouble()) {
            return defaultValue
        }
        return d.toLong()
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
                bytes = o.optTolerantLong("bytes", 0L).coerceAtLeast(0L),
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
                bytes = o.optTolerantLong("filesize", 0L).coerceAtLeast(0L),
                status = "ready",
                addedIso = o.optString("generated").takeIf { it.isNotBlank() },
                directUrl = o.optString("download").trim().takeIf { it.startsWith("http") },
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
            var bestIsVideo = false
            var bestSize = Long.MIN_VALUE
            var hasCandidate = false
            if (files != null) {
                for (j in 0 until files.length()) {
                    val f = files.optJSONObject(j) ?: continue
                    val fname = f.optString("name").trim().lowercase()
                    val fsize = f.optTolerantLong("size", 0L)
                    val isVideo = videoExts.any { fname.endsWith(it) }
                    // Lexicographic (isVideo, size): the old `size + 1e12` video
                    // bonus overflowed to negative for sizes near Long.MAX_VALUE.
                    if (!hasCandidate || (isVideo && !bestIsVideo) ||
                        (isVideo == bestIsVideo && fsize > bestSize)
                    ) {
                        hasCandidate = true
                        bestIsVideo = isVideo
                        bestSize = fsize
                        chosenFileId = f.optTolerantInt("id", j)
                    }
                }
            }
            DebridCloudFile(
                id = id,
                provider = DebridProvider.TORBOX,
                kind = DebridItemKind.TORRENT,
                name = o.optString("name").trim().takeIf { it.isNotBlank() } ?: id,
                bytes = o.optTolerantLong("size", 0L).coerceAtLeast(0L),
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
            var bestIsVideo = false
            var bestSize = Long.MIN_VALUE
            var hasCandidate = false
            if (links != null) {
                for (j in 0 until links.length()) {
                    val l = links.optJSONObject(j) ?: continue
                    val url = l.optString("link").trim().takeIf { it.startsWith("http") } ?: continue
                    val fname = l.optString("filename").trim().lowercase()
                    val fsize = l.optTolerantLong("size", 0L)
                    val isVideo = videoExts.any { fname.endsWith(it) }
                    // Lexicographic (isVideo, size): avoids the old `size + 1e12`
                    // bonus overflowing near Long.MAX_VALUE.
                    if (!hasCandidate || (isVideo && !bestIsVideo) ||
                        (isVideo == bestIsVideo && fsize > bestSize)
                    ) {
                        hasCandidate = true
                        bestIsVideo = isVideo
                        bestSize = fsize
                        bestLink = url
                    }
                }
            }
            DebridCloudFile(
                id = id,
                provider = DebridProvider.ALLDEBRID,
                kind = DebridItemKind.TORRENT,
                name = o.optString("filename").trim().takeIf { it.isNotBlank() } ?: id,
                bytes = o.optTolerantLong("size", 0L).coerceAtLeast(0L),
                status = o.optCloudStatus("status", "Ready"),
                addedIso = o.optString("completionDate").takeIf { it.isNotBlank() },
                lockedLink = bestLink,
                infoHash = o.optString("hash").takeIf { it.isNotBlank() },
            )
        }
    }
}
