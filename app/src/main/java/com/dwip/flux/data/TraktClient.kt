package com.dwip.flux.data

import com.dwip.flux.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

object TraktClient {
    private const val API = "https://api.trakt.tv"

    /**
     * Deep-link redirect for the browser OAuth flow (authorize in the
     * system browser, Trakt redirects back here with `?code=`). Claimed
     * by the `flux` BROWSABLE scheme in the manifest. The user's Trakt
     * API app must register this exact redirect URI.
     */
    const val REDIRECT_URI = "flux://trakt-auth"

    private const val LEGACY_OOB_REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob"
    private const val LEGACY_WEB_REDIRECT_URI = "https://trakt.tv"

    /**
     * Optional baked-in Trakt app credentials (BuildConfig, injected at
     * build time from the TRAKT_CLIENT_ID/TRAKT_CLIENT_SECRET gradle
     * properties or env vars — CI release secrets). Empty when unset;
     * user-entered credentials in Settings always win over these.
     */
    val DEFAULT_CLIENT_ID: String = BuildConfig.TRAKT_CLIENT_ID
    val DEFAULT_CLIENT_SECRET: String = BuildConfig.TRAKT_CLIENT_SECRET

    /**
     * Resolves browser-OAuth credentials: a user-entered Client ID uses
     * only the user-entered secret; baked-in defaults are used together
     * as fallback. Only the Client ID is
     * required — with no secret the PKCE public-client flow is used
     * (Trakt's current recommended flow); a non-blank secret selects
     * the classic confidential-client exchange instead. Null only
     * when no Client ID resolves.
     */
    fun resolveBrowserCredentials(clientId: String, clientSecret: String): Pair<String, String>? =
        resolveBrowserCredentialsFor(clientId, clientSecret, DEFAULT_CLIENT_ID, DEFAULT_CLIENT_SECRET)

    /**
     * A user-entered Client ID must never be paired with the baked-in default
     * secret (that secret belongs to the default Client ID): with their own ID
     * and a blank secret the user gets the PKCE public-client flow instead.
     * Baked defaults are only used together, when no user ID was entered.
     */
    internal fun resolveBrowserCredentialsFor(
        clientId: String,
        clientSecret: String,
        defaultClientId: String,
        defaultClientSecret: String,
    ): Pair<String, String>? {
        val userId = clientId.trim()
        if (userId.isNotBlank()) return userId to clientSecret.trim()
        val bakedId = defaultClientId.trim()
        if (bakedId.isBlank()) return null
        return bakedId to defaultClientSecret.trim()
    }

    /** PKCE code verifier: 96 hex chars from 48 random bytes (RFC 7636 length 43-128). */
    fun createCodeVerifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** S256 code challenge: base64url-no-padding of SHA-256(verifier ASCII). */
    fun codeChallengeFor(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.trim().toByteArray(Charsets.US_ASCII))
        return base64UrlEncode(digest)
    }

    private fun base64UrlEncode(data: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val sb = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else 0
            sb.append(alphabet[b0 ushr 2])
            sb.append(alphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (i + 1 < data.size) sb.append(alphabet[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            if (i + 2 < data.size) sb.append(alphabet[b2 and 0x3F])
            i += 3
        }
        return sb.toString()
    }
    private const val PAGE_LIMIT = 250
    private const val MAX_WATCHED_PAGES = 5

    // NuvioTV-style Auth Rate Limit, Circuit Breaker, Token Refresh & Write Serialization
    private val writeMutex = Mutex()
    private val tokenRefreshMutex = Mutex()
    // Single-flight result cache: concurrent 401 handlers all present the SAME old
    // refresh token; only the first may actually refresh (Trakt rotates refresh tokens,
    // so reusing the old one afterwards can fail/revoke the token family).
    // The cache is time-boxed: successes are reused only for a short window (long
    // enough to coalesce the parallel 401 handlers of one sync, short enough that a
    // caller still holding a long-rotated token eventually attempts a real refresh
    // instead of being handed the same stale access token forever), and failures
    // suppress immediate re-attempts with the same token so a burst of parallel
    // 401s cannot stampede the token endpoint when the first refresh fails.
    @Volatile private var lastRefreshAttemptToken: String? = null
    @Volatile private var lastRefreshedTokens: TraktRefreshedTokens? = null
    @Volatile private var lastRefreshAttemptAtMs = 0L
    @Volatile private var lastRefreshFailedToken: String? = null
    @Volatile private var lastRefreshFailedAtMs = 0L
    // Token-refresh cache generation: clearRefreshCache() bumps it, and a
    // refresh that was in flight across the clear discards its result
    // instead of caching profile A's tokens for profile B.
    private val refreshCacheGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    /**
     * Drops the process-wide refresh single-flight cache. Call on disconnect
     * and profile switch: a cached tuple minted for profile A's token must
     * never be handed to profile B's sync.
     */
    fun clearRefreshCache() {
        refreshCacheGeneration.incrementAndGet()
        lastRefreshAttemptToken = null
        lastRefreshedTokens = null
        lastRefreshAttemptAtMs = 0L
        lastRefreshFailedToken = null
        lastRefreshFailedAtMs = 0L
    }
    private const val REFRESH_SUCCESS_CACHE_MS = 30 * 60_000L
    private const val REFRESH_FAILURE_COOLDOWN_MS = 10_000L
    private val scrobbleMutex = Mutex()
    @Volatile private var lastWriteRequestAtMs = 0L
    private const val MIN_WRITE_INTERVAL_MS = 1_000L

    @Volatile private var circuitOpenUntilMs = 0L
    private val circuitLock = Any()
    private val circuitFailures = AtomicInteger(0)
    private const val CIRCUIT_BASE_COOLDOWN_MS = 2 * 60_000L
    private const val CIRCUIT_MAX_COOLDOWN_MS = 30 * 60_000L

    private val transientRetryCodes = setOf(429, 502, 503, 504, 520, 521, 522)

    private data class ScrobbleStamp(
        val action: String,
        val itemKey: String,
        val progressPct: Float,
        val timestampMs: Long,
    )

    @Volatile private var lastScrobbleStamp: ScrobbleStamp? = null
    private const val SCROBBLE_DEDUP_WINDOW_MS = 8_000L
    private const val SCROBBLE_PROGRESS_WINDOW = 1.5f

    private fun baseHeaders(clientId: String, accessToken: String? = null): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("trakt-api-version", "2")
        put("trakt-api-key", clientId.trim())
        if (!accessToken.isNullOrBlank()) {
            put("Authorization", "Bearer ${accessToken.trim()}")
        }
    }

    private fun tripCircuit() {
        synchronized(circuitLock) {
            val now = System.currentTimeMillis()
            // Already open: parallel failures from one sync (fetchFullSync fans
            // out ~7 calls) must not each multiply the cooldown to the 30-minute
            // cap. Only the trip that actually opens the circuit counts.
            if (now < circuitOpenUntilMs) return
            val failures = circuitFailures.incrementAndGet()
            val cooldown = (CIRCUIT_BASE_COOLDOWN_MS shl (failures - 1).coerceAtMost(4)).coerceAtMost(CIRCUIT_MAX_COOLDOWN_MS)
            circuitOpenUntilMs = now + cooldown
        }
    }

    /**
     * Bounds a server-supplied device-code lifetime. The VM derives its poll
     * deadline directly from `expires_in`, so junk values must not produce an
     * instant deadline (<=0) or an effectively unbounded poll (Int.MAX_VALUE
     * seconds * 1000 ms in VM arithmetic). Trakt issues ~600s codes.
     */
    internal fun clampDeviceExpiresInSec(raw: Int): Int = raw.coerceIn(30, 3_600)

    /** Bounds a server-supplied poll interval (huge values would hang the poll between attempts). */
    internal fun clampPollIntervalSec(raw: Int): Int = raw.coerceIn(3, 60)

    /**
     * True when a Trakt/Simkl sync auxiliary response must fail the whole
     * snapshot instead of being parsed as "empty": 401 / 429 / 5xx / synthetic
     * transport failures (0 / 599, circuit-open 503), and 2xx with a blank body
     * (Http returns "" for over-cap bodies — indistinguishable from a legit
     * `[]` unless blank is treated as failure). Letting these through would
     * make the caller replace the saved watchlist/ratings/history with empty.
     */
    internal fun isSyncAuxFailure(code: Int, bodyBlank: Boolean = false): Boolean =
        code == 0 || code == 401 || code == 429 || code == 599 || code >= 500 ||
            // Blank-body failure only for 200 (Http over-cap preserves the
            // real code): a legit 204 No Content must not fail the sync.
            (code == 200 && bodyBlank)

    /**
     * True when [body] is byte-identical to the previous fetched page. A server
     * that ignores `page=` returns the same page repeatedly; merging it would
     * duplicate every watched record downstream. Length + hashCode is enough
     * here (a collision only truncates further pagination of one sync).
     */
    internal fun isRepeatedPage(body: String, prevLength: Int, prevHash: Int): Boolean =
        prevLength >= 0 && body.length == prevLength && body.hashCode() == prevHash

    /** `Retry-After` header (delta-seconds form) in ms, capped; null when absent/garbage. */
    internal fun parseRetryAfterMs(headers: Map<String, String>): Long? {
        val raw = headers.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value
            ?.trim() ?: return null
        val seconds = raw.toLongOrNull() ?: return null
        if (seconds < 0L) return null
        return (seconds * 1_000L).coerceAtMost(30_000L)
    }

    /**
     * Backoff before retrying a transient response: `Retry-After` wins for 429,
     * otherwise exponential-ish base, plus up to 500ms jitter so parallel sync
     * calls that were rate-limited together do not retry in lockstep.
     */
    internal fun retryBackoffMs(code: Int, attempt: Int, retryAfterMs: Long? = null): Long {
        val base = when {
            code == 429 && retryAfterMs != null -> retryAfterMs
            code == 429 -> 4_000L
            else -> 1_800L * (attempt + 1)
        }
        return base + Random.nextLong(0L, 501L)
    }

    private fun resetCircuit() {
        circuitFailures.set(0)
        circuitOpenUntilMs = 0L
    }

    internal fun isScrobbleDuplicate(
        prevAction: String?,
        prevKey: String?,
        prevPct: Float,
        prevAtMs: Long,
        newAction: String,
        newKey: String,
        newPct: Float,
        nowMs: Long,
    ): Boolean {
        if (prevAction != newAction || prevKey != newKey) return false
        if (newAction == "stop" && newPct >= 80f && prevPct < 80f) return false
        return (nowMs - prevAtMs) < SCROBBLE_DEDUP_WINDOW_MS &&
            kotlin.math.abs(newPct - prevPct) < SCROBBLE_PROGRESS_WINDOW
    }

    suspend fun refreshAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
        redirectUri: String = REDIRECT_URI,
    ): TraktRefreshedTokens? {
        if (clientId.isBlank() || refreshToken.isBlank()) return null
        return tokenRefreshMutex.withLock {
            val generationAtEntry = refreshCacheGeneration.get()
            val trimmedRefresh = refreshToken.trim()
            val now = System.currentTimeMillis()
            // Another caller already refreshed with this exact token: reuse its
            // result while the cache is fresh (see REFRESH_SUCCESS_CACHE_MS).
            if (trimmedRefresh == lastRefreshAttemptToken &&
                now - lastRefreshAttemptAtMs < REFRESH_SUCCESS_CACHE_MS
            ) {
                lastRefreshedTokens?.let { return@withLock it }
            }
            // A refresh attempt with this exact token just failed: fail fast
            // instead of letting every parallel 401 handler stampede the token
            // endpoint with its own attempt.
            if (trimmedRefresh == lastRefreshFailedToken &&
                now - lastRefreshFailedAtMs < REFRESH_FAILURE_COOLDOWN_MS
            ) {
                return@withLock null
            }
            // Tokens minted before the browser OAuth flow were authorized
            // against the oob / trakt.tv redirect URIs; the token endpoint
            // can expect the same redirect_uri back on refresh, so fall
            // through the candidates until one succeeds — but only past
            // definitive rejections (400/401/403 do not rotate the token).
            // A transient failure (network error, 429, 5xx, garbled 200) stops
            // the fall-through: the request may already have rotated the
            // refresh token server-side, and re-presenting the old token under
            // another redirect_uri risks Trakt revoking the token family.
            val candidates = listOf(
                redirectUri,
                REDIRECT_URI,
                LEGACY_OOB_REDIRECT_URI,
                LEGACY_WEB_REDIRECT_URI,
            ).distinct()
            for (candidate in candidates) {
                when (val outcome = refreshWithRedirect(clientId, clientSecret, refreshToken, candidate)) {
                    is RefreshOutcome.Success -> {
                        // A clear (disconnect/profile switch) landed while
                        // this refresh was in flight: return the tokens to
                        // the caller that asked, but never cache them for
                        // the next profile.
                        if (generationAtEntry == refreshCacheGeneration.get()) {
                            lastRefreshAttemptToken = trimmedRefresh
                            lastRefreshedTokens = outcome.tokens
                            lastRefreshAttemptAtMs = System.currentTimeMillis()
                            lastRefreshFailedToken = null
                        }
                        return@withLock outcome.tokens
                    }
                    RefreshOutcome.Transient -> break
                    RefreshOutcome.Rejected -> Unit
                }
            }
            if (generationAtEntry == refreshCacheGeneration.get()) {
                lastRefreshFailedToken = trimmedRefresh
                lastRefreshFailedAtMs = System.currentTimeMillis()
            }
            null
        }
    }

    private sealed interface RefreshOutcome {
        data class Success(val tokens: TraktRefreshedTokens) : RefreshOutcome
        /** Definitive rejection (wrong redirect_uri/client): safe to try the next candidate. */
        data object Rejected : RefreshOutcome
        /** Network/5xx/garbled: the token may have rotated server-side; do not re-present it. */
        data object Transient : RefreshOutcome
    }

    private suspend fun refreshWithRedirect(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
        redirectUri: String,
    ): RefreshOutcome {
        val payload = JSONObject().apply {
            put("refresh_token", refreshToken.trim())
            put("client_id", clientId.trim())
            if (clientSecret.isNotBlank()) put("client_secret", clientSecret.trim())
            put("redirect_uri", redirectUri)
            put("grant_type", "refresh_token")
        }.toString()
        val res = try {
            Http.request(
                url = "$API/oauth/token",
                method = "POST",
                headers = baseHeaders(clientId),
                body = payload,
                contentType = "application/json",
            )
        } catch (err: CancellationException) {
            throw err
        } catch (_: Exception) {
            // The POST may have reached the server (and rotated the token)
            // before the failure: never re-present the old refresh token.
            return RefreshOutcome.Transient
        }
        if (res.code !in 200..299) {
            return if (res.code == 400 || res.code == 401 || res.code == 403) {
                RefreshOutcome.Rejected
            } else {
                RefreshOutcome.Transient
            }
        }
        val obj = runCatching { JSONObject(res.body) }.getOrNull() ?: return RefreshOutcome.Transient
        val newAccess = obj.optString("access_token").takeIf { it.isNotBlank() } ?: return RefreshOutcome.Transient
        val newRefresh = obj.optString("refresh_token").ifBlank { refreshToken.trim() }
        resetCircuit()
        return RefreshOutcome.Success(TraktRefreshedTokens(accessToken = newAccess, refreshToken = newRefresh))
    }

    private suspend fun executeAuthorized(
        clientId: String,
        accessToken: String,
        clientSecret: String = "",
        refreshToken: String = "",
        onTokenRefreshed: ((TraktRefreshedTokens) -> Unit)? = null,
        url: String,
        method: String = "GET",
        body: String? = null,
        maxRetries: Int = 2,
    ): Http.ApiResponse {
        if (System.currentTimeMillis() < circuitOpenUntilMs) {
            return Http.ApiResponse(code = 503, url = url, body = """{"error":"circuit_open"}""")
        }
        var activeToken = accessToken
        var attemptedRefresh = false
        var lastResult: Http.ApiResponse? = null

        // +1: a successful 401 refresh must still get its retry even when it
        // happens on the last regular attempt (otherwise the refreshed token
        // is persisted but the caller only sees the stale 401).
        for (attempt in 0..(maxRetries + 1)) {
            if (method != "GET") {
                writeMutex.withLock {
                    val elapsed = System.currentTimeMillis() - lastWriteRequestAtMs
                    if (elapsed < MIN_WRITE_INTERVAL_MS) {
                        delay(MIN_WRITE_INTERVAL_MS - elapsed)
                    }
                    lastWriteRequestAtMs = System.currentTimeMillis()
                }
            }

            val res = runCatching {
                Http.request(
                    url = url,
                    method = method,
                    headers = baseHeaders(clientId, activeToken),
                    body = body,
                    contentType = "application/json",
                )
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                lastResult = Http.ApiResponse(code = 599, url = url, body = err.message.orEmpty())
                if (attempt < maxRetries) {
                    delay(1_200L * (attempt + 1))
                    continue
                }
                return lastResult
            }
            lastResult = res

            if (res.code == 401 && !attemptedRefresh && refreshToken.isNotBlank()) {
                attemptedRefresh = true
                val refreshed = refreshAccessToken(clientId, clientSecret, refreshToken)
                if (refreshed != null) {
                    activeToken = refreshed.accessToken
                    onTokenRefreshed?.invoke(refreshed)
                    continue
                }
            }

            if (res.code in transientRetryCodes && attempt < maxRetries) {
                delay(retryBackoffMs(res.code, attempt, parseRetryAfterMs(res.headers)))
                continue
            }

            if (res.code in 200..299 || res.code == 409) {
                resetCircuit()
            } else if (res.code >= 500) {
                tripCircuit()
            }
            return res
        }
        return lastResult ?: Http.ApiResponse(code = 599, url = url, body = "")
    }

    suspend fun requestDeviceCode(clientId: String): Result<TraktDeviceCode> = runCatching {
        require(clientId.isNotBlank()) { "Enter your Trakt Client ID first." }
        val payload = JSONObject().put("client_id", clientId.trim()).toString()
        val res = Http.request(
            url = "$API/oauth/device/code",
            method = "POST",
            headers = baseHeaders(clientId),
            body = payload,
            contentType = "application/json",
        )
        require(res.code in 200..299) { "Trakt error HTTP ${res.code}: ${res.body.take(120)}" }
        val obj = JSONObject(res.body)
        TraktDeviceCode(
            deviceCode = obj.getString("device_code"),
            userCode = obj.getString("user_code"),
            verificationUrl = obj.optString("verification_url", "https://trakt.tv/activate"),
            expiresInSec = clampDeviceExpiresInSec(obj.optTolerantInt("expires_in", 600)),
            intervalSec = clampPollIntervalSec(obj.optTolerantInt("interval", 5)),
        )
    }

    suspend fun pollDeviceToken(
        clientId: String,
        clientSecret: String,
        deviceCode: String,
    ): TraktTokenPoll {
        val payload = JSONObject()
            .put("code", deviceCode.trim())
            .put("client_id", clientId.trim())
            .apply {
                if (clientSecret.isNotBlank()) put("client_secret", clientSecret.trim())
            }
            .toString()
        // A network failure mid-poll must not crash the caller's polling loop:
        // report Pending and let its deadline bound the retries.
        val res = runCatching {
            Http.request(
                url = "$API/oauth/device/token",
                method = "POST",
                headers = baseHeaders(clientId),
                body = payload,
                contentType = "application/json",
            )
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            return TraktTokenPoll.Pending
        }
        val errorText = parseTokenError(res.body)
        fun failed(fallback: String): TraktTokenPoll =
            TraktTokenPoll.Failed(errorText?.let { "$it (HTTP ${res.code})" } ?: fallback)
        return when (res.code) {
            in 200..299 -> {
                val obj = runCatching { JSONObject(res.body) }.getOrNull() ?: return TraktTokenPoll.Failed("Invalid Trakt token JSON")
                val access = obj.optString("access_token")
                val refresh = obj.optString("refresh_token")
                if (access.isBlank()) return TraktTokenPoll.Failed("Missing access token")
                val user = fetchUsername(clientId, access)
                TraktTokenPoll.Success(access, refresh, user)
            }
            // Trakt answers a still-waiting poll with 400, so a bare 400 stays
            // Pending; only a positively non-pending error fails fast (see
            // devicePoll400FailureReason) instead of polling silently to the
            // caller's deadline (e.g. invalid_client with wrong credentials).
            400 -> devicePoll400FailureReason(res.body)
                ?.let { TraktTokenPoll.Failed("$it (HTTP ${res.code})") }
                ?: TraktTokenPoll.Pending
            404 -> failed("Invalid Trakt device code")
            409 -> failed("Code already used")
            410 -> failed("Code expired")
            418 -> failed("Authorization denied on Trakt")
            429 -> TraktTokenPoll.Pending
            else -> failed("HTTP ${res.code}")
        }
    }

    suspend fun fetchUsername(clientId: String, accessToken: String): String? = runCatching {
        val res = Http.request("$API/users/settings", headers = baseHeaders(clientId, accessToken))
        if (res.code in 200..299) {
            JSONObject(res.body).optJSONObject("user")?.optString("username")?.takeIf { it.isNotBlank() }
        } else null
    }.getOrElse { err ->
        // Do not swallow cancellation (runCatching would): callers such as
        // pollDeviceToken deliberately rethrow it, and a cancelled poll must
        // not still return Success with a null username.
        if (err is CancellationException) throw err
        null
    }

    /**
     * Browser OAuth authorize URL (Nuvio-style flow): open in the system
     * browser, Trakt redirects back to [REDIRECT_URI] with `?code=`
     * (and the echoed [state] for CSRF validation).
     */
    fun buildAuthorizeUrl(clientId: String, state: String, codeChallenge: String? = null): String {
        val encId = URLEncoder.encode(clientId.trim(), "UTF-8")
        val encRedirect = URLEncoder.encode(REDIRECT_URI, "UTF-8")
        val encState = URLEncoder.encode(state.trim(), "UTF-8")
        val base = "https://trakt.tv/oauth/authorize?response_type=code" +
            "&client_id=$encId&redirect_uri=$encRedirect&state=$encState"
        val challenge = codeChallenge?.trim().orEmpty()
        return if (challenge.isBlank()) {
            base
        } else {
            base + "&code_challenge=${URLEncoder.encode(challenge, "UTF-8")}&code_challenge_method=S256"
        }
    }

    /** Random OAuth `state` nonce (128-bit hex) persisted across the browser round-trip. */
    fun createOAuthState(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun parseRedirectParam(uri: String, name: String): String? {
        fun paramFrom(section: String?): String? {
            if (section.isNullOrBlank()) return null
            for (part in section.split("&")) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                if (part.substring(0, eq) == name) {
                    val raw = part.substring(eq + 1)
                    val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
                    decoded.trim().takeIf { it.isNotBlank() }?.let { return it }
                }
            }
            return null
        }

        // Query wins; some browsers/servers deliver the OAuth response in the
        // fragment instead (mirrors SimklAndListsClient.parseRedirectCode).
        paramFrom(uri.substringAfter("?", "").substringBefore("#"))?.let { return it }
        return paramFrom(uri.substringAfter("#", ""))
    }

    fun parseRedirectCode(uri: String): String? = parseRedirectParam(uri, "code")

    fun parseRedirectError(uri: String): String? = parseRedirectParam(uri, "error")

    fun parseRedirectState(uri: String): String? = parseRedirectParam(uri, "state")

    /** Trakt token-endpoint error text (`error_description` / `error` / `message`), if present. */
    internal fun parseTokenError(json: String): String? = try {
        if (json.isBlank()) {
            null
        } else {
            val obj = JSONObject(json)
            // org.json optString renders a JSON null as the literal "null";
            // that must fall through to the next field, not surface as text.
            fun field(name: String): String? = obj.optString(name).trim()
                .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            field("error_description") ?: field("error") ?: field("message")
        }
    } catch (_: Exception) {
        null
    }

    /** Raw OAuth `error` code (`authorization_pending`, `invalid_client`, ...), lowercased. */
    internal fun parseTokenErrorCode(json: String): String? = try {
        if (json.isBlank()) {
            null
        } else {
            JSONObject(json).optString("error").trim()
                .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                ?.lowercase()
        }
    } catch (_: Exception) {
        null
    }

    private val DEVICE_POLL_PENDING_CODES = setOf("authorization_pending", "slow_down")

    /**
     * Failure text for an HTTP 400 from the device-token poll, or null when
     * the poll must stay Pending (conservative).
     *
     * Trakt answers a still-waiting poll with 400, so a bare 400 is pending
     * by default. Only a positively non-pending error fails fast: the raw
     * `error` code must be present and not authorization_pending/slow_down
     * (a prose `error_description` accompanying a pending code must never
     * fail the poll), or — with no raw code — the [parseTokenError] text
     * itself must not be/mention a pending code. Opaque or malformed 400
     * bodies yield null and keep the old poll-to-deadline behavior.
     */
    internal fun devicePoll400FailureReason(body: String): String? {
        val code = parseTokenErrorCode(body)
        if (code != null && code in DEVICE_POLL_PENDING_CODES) return null
        val text = parseTokenError(body) ?: return null
        val normalized = text.trim().lowercase()
        if (normalized in DEVICE_POLL_PENDING_CODES ||
            "authorization_pending" in normalized || "slow_down" in normalized
        ) {
            return null
        }
        return text
    }

    suspend fun exchangeAuthorizationCode(
        clientId: String,
        clientSecret: String,
        code: String,
        redirectUri: String = REDIRECT_URI,
        codeVerifier: String? = null,
    ): TraktTokenPoll {
        val payload = JSONObject()
            .put("code", code.trim())
            .put("client_id", clientId.trim())
            .apply {
                if (clientSecret.isNotBlank()) put("client_secret", clientSecret.trim())
                if (!codeVerifier.isNullOrBlank()) put("code_verifier", codeVerifier.trim())
            }
            .put("redirect_uri", redirectUri)
            .put("grant_type", "authorization_code")
            .toString()
        // Callers launch this without a try/catch: surface network failures as
        // Failed instead of letting the exception crash the auth coroutine.
        val res = runCatching {
            Http.request(
                url = "$API/oauth/token",
                method = "POST",
                headers = baseHeaders(clientId),
                body = payload,
                contentType = "application/json",
            )
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            return TraktTokenPoll.Failed("Network error: ${err.message ?: "request failed"}")
        }
        return if (res.code in 200..299) {
            val obj = runCatching { JSONObject(res.body) }.getOrNull() ?: return TraktTokenPoll.Failed("Invalid token response")
            val access = obj.optString("access_token")
            val refresh = obj.optString("refresh_token")
            if (access.isBlank()) return TraktTokenPoll.Failed("Missing access token")
            val user = fetchUsername(clientId, access)
            TraktTokenPoll.Success(access, refresh, user)
        } else {
            TraktTokenPoll.Failed(parseTokenError(res.body) ?: "Trakt OAuth error HTTP ${res.code}")
        }
    }

    suspend fun fetchLastActivitiesSignature(
        clientId: String,
        accessToken: String,
        clientSecret: String = "",
        refreshToken: String = "",
        onTokenRefreshed: ((TraktRefreshedTokens) -> Unit)? = null,
    ): String? {
        val res = executeAuthorized(
            clientId = clientId,
            accessToken = accessToken,
            clientSecret = clientSecret,
            refreshToken = refreshToken,
            onTokenRefreshed = onTokenRefreshed,
            url = "$API/sync/last_activities",
        )
        if (res.code !in 200..299) return null
        return parseLastActivitiesSig(res.body)
    }

    internal fun parseLastActivitiesSig(rawJson: String): String {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return ""
        val mov = root.optJSONObject("movies")
        val epi = root.optJSONObject("episodes")
        val shw = root.optJSONObject("shows")
        return listOfNotNull(
            mov?.optString("watched_at"),
            mov?.optString("paused_at"),
            mov?.optString("watchlisted_at"),
            mov?.optString("rated_at"),
            epi?.optString("watched_at"),
            epi?.optString("paused_at"),
            epi?.optString("watchlisted_at"),
            shw?.optString("watchlisted_at"),
            shw?.optString("hidden_at"),
            root.optJSONObject("lists")?.optString("updated_at"),
        ).filter { it.isNotBlank() && it != "null" }.joinToString("|")
    }

    /**
     * Fetches up to [MAX_WATCHED_PAGES] pages, handing each page body to
     * [onPageBody] as it arrives instead of merging every page into one giant
     * JSONArray/String (the full library then lived in RAM several times over:
     * network body, merged array, merged string, then three more parses).
     * Returns the HTTP code; a malformed/blank page body (including Http's ""
     * for over-cap bodies) and any non-2xx page fail the fetch with that code
     * (599 for a garbled page) instead of silently truncating the library to
     * a "successful" partial snapshot. A page identical to its predecessor
     * (server ignoring `page=`) stops pagination without being delivered.
     */
    private suspend fun fetchPagedPages(
        clientId: String,
        accessToken: String,
        clientSecret: String,
        refreshToken: String,
        onTokenRefreshed: ((TraktRefreshedTokens) -> Unit)?,
        pathWithQuery: String,
        onPageBody: (String) -> Unit,
    ): Int {
        val sep = if ('?' in pathWithQuery) "&" else "?"
        var lastCode = 200
        var prevLength = -1
        var prevHash = 0
        for (page in 1..MAX_WATCHED_PAGES) {
            val res = executeAuthorized(
                clientId = clientId,
                accessToken = accessToken,
                clientSecret = clientSecret,
                refreshToken = refreshToken,
                onTokenRefreshed = onTokenRefreshed,
                url = "$API$pathWithQuery${sep}page=$page&limit=$PAGE_LIMIT",
            )
            lastCode = res.code
            if (res.code == 401) return 401
            if (res.code !in 200..299) return res.code
            val arr = runCatching { JSONArray(res.body) }.getOrNull() ?: return 599
            if (arr.length() == 0) break
            if (isRepeatedPage(res.body, prevLength, prevHash)) break
            prevLength = res.body.length
            prevHash = res.body.hashCode()
            onPageBody(res.body)
            if (arr.length() < PAGE_LIMIT) break
        }
        return lastCode
    }

    suspend fun fetchFullSync(
        clientId: String,
        accessToken: String,
        clientSecret: String = "",
        refreshToken: String = "",
        onTokenRefreshed: ((TraktRefreshedTokens) -> Unit)? = null,
    ): Result<TraktSyncSnapshot> = runCatching {
        coroutineScope {
            // Written from whichever parallel call refreshed first; read for the
            // username retry below. Atomic because the async children resume on
            // the caller's dispatcher after IO suspension points.
            val currentToken = AtomicReference(accessToken)
            val tokenBridge: (TraktRefreshedTokens) -> Unit = { tok ->
                currentToken.set(tok.accessToken)
                onTokenRefreshed?.invoke(tok)
            }
            // Per-page accumulators: each page body is parsed (and then freed)
            // inside its paging coroutine instead of after one merged string.
            val watchedMoviesAcc = mutableSetOf<String>()
            val watchedMovieRecordsAcc = mutableListOf<WatchedMediaRecord>()
            val watchedShowsAcc = mutableMapOf<String, MutableSet<String>>()
            val watchedShowRecordsAcc = mutableListOf<WatchedMediaRecord>()
            val ongoingSeedsAcc = mutableListOf<HistoryEntry>()

            val actDef = async { fetchLastActivitiesSignature(clientId, currentToken.get(), clientSecret, refreshToken, tokenBridge).orEmpty() }
            val userDef = async { fetchUsername(clientId, currentToken.get()) }
            val moviesDef = async {
                fetchPagedPages(clientId, currentToken.get(), clientSecret, refreshToken, tokenBridge, "/sync/watched/movies?extended=full") { body ->
                    watchedMoviesAcc += parseWatchedMoviesJson(body)
                    watchedMovieRecordsAcc += parseWatchedMovieRecords(body)
                }
            }
            val showsDef = async {
                fetchPagedPages(clientId, currentToken.get(), clientSecret, refreshToken, tokenBridge, "/sync/watched/shows?extended=full,progress") { body ->
                    parseWatchedShowsJson(body).forEach { (showId, eps) ->
                        watchedShowsAcc.getOrPut(showId) { mutableSetOf() } += eps
                    }
                    watchedShowRecordsAcc += parseWatchedShowRecords(body)
                    // Hidden filtering needs hiddenIds, not yet fetched: filter
                    // the accumulated seeds after hiddenDef lands (below).
                    ongoingSeedsAcc += parseOngoingShowSeeds(body, emptySet())
                }
            }
            val hiddenDef = async {
                executeAuthorized(clientId, currentToken.get(), clientSecret, refreshToken, tokenBridge, "$API/users/hidden/progress_watched?type=show&limit=100")
            }
            val watchlistDef = async {
                executeAuthorized(clientId, currentToken.get(), clientSecret, refreshToken, tokenBridge, "$API/sync/watchlist?extended=full")
            }
            val ratingsDef = async {
                executeAuthorized(clientId, currentToken.get(), clientSecret, refreshToken, tokenBridge, "$API/sync/ratings")
            }
            val playbackDef = async {
                executeAuthorized(clientId, currentToken.get(), clientSecret, refreshToken, tokenBridge, "$API/sync/playback?extended=full")
            }

            val mCode = moviesDef.await()
            val sCode = showsDef.await()
            // A failed watched sync must fail the whole snapshot: returning
            // empty sets here would make the caller replace its saved watched
            // library with nothing (e.g. on a transient HTTP 503).
            if (mCode == 401 || sCode == 401) {
                error("Trakt token unauthorized or expired (HTTP 401). Please reconnect.")
            }
            if (mCode !in 200..299) {
                error("Trakt watched movies sync failed (HTTP $mCode). Please try again.")
            }
            if (sCode !in 200..299) {
                error("Trakt watched shows sync failed (HTTP $sCode). Please try again.")
            }

            val hiddenRes = hiddenDef.await()
            val watchlistRes = watchlistDef.await()
            val ratingsRes = ratingsDef.await()
            val playbackRes = playbackDef.await()
            // Same wipe hazard for the auxiliary slices: a transient aux failure
            // (401/429/5xx/transport, or a blank 2xx body) must fail the sync
            // rather than snapshot empty watchlist/ratings/history over the
            // caller's saved copies. Non-failure codes (2xx, 404, other 4xx)
            // keep the previous empty-on-failure behavior.
            val auxFailure = listOf(hiddenRes, watchlistRes, ratingsRes, playbackRes)
                .firstOrNull { isSyncAuxFailure(it.code, it.body.isBlank()) }
            if (auxFailure != null) {
                error("Trakt sync failed (HTTP ${auxFailure.code}). Please try again.")
            }

            val hiddenIds = if (hiddenRes.code in 200..299) parseHiddenShowsJson(hiddenRes.body) else emptySet()
            val watchedShowsMap: Map<String, Set<String>> = watchedShowsAcc.mapValues { it.value.toSet() }
            val watchlist = if (watchlistRes.code in 200..299) parseWatchlistJson(watchlistRes.body) else emptyList()
            val ratings = if (ratingsRes.code in 200..299) parseRatingsJson(ratingsRes.body) else emptyMap()
            val playbackHistory = if (playbackRes.code in 200..299) {
                parsePlaybackJson(playbackRes.body).filterNot { it.item.id in hiddenIds || it.item.imdbId in hiddenIds }
            } else {
                emptyList()
            }
            val ongoingSeeds = ongoingSeedsAcc.filterNot { it.item.id in hiddenIds || it.item.imdbId in hiddenIds }
            val mergedHistory = mergePlaybackAndOngoingSeeds(playbackHistory, ongoingSeeds)

            TraktSyncSnapshot(
                // userDef raced the sync calls with the pre-refresh token; if it
                // came back empty, retry once with whatever token is current now
                // so an expired-at-launch token does not wipe the saved username.
                username = userDef.await() ?: fetchUsername(clientId, currentToken.get()),
                watchedIds = watchedMoviesAcc,
                watchedEpisodes = watchedShowsMap,
                ratings = ratings,
                watchlist = watchlist,
                history = mergedHistory,
                // distinctBy guards duplicate records if the server repeats a
                // show/movie across pages in a non-identical shape.
                watchedRecords = (watchedMovieRecordsAcc + watchedShowRecordsAcc)
                    .distinctBy { it.item.imdbId ?: it.item.id }
                    .sortedByDescending { it.lastWatchedAtMs },
                hiddenShowIds = hiddenIds,
                activitiesSig = actDef.await(),
            )
        }
    }

    /**
     * Runs a sync write, swallowing failures into null EXCEPT cancellation:
     * runCatching alone would mask a cancelled coroutine as a completed write
     * and let the caller continue past its cancellation point.
     */
    private suspend fun runSyncWrite(block: suspend () -> Http.ApiResponse): Http.ApiResponse? =
        runCatching { block() }.getOrElse { err ->
            if (err is CancellationException) throw err
            null
        }

    suspend fun syncWatched(
        clientId: String,
        accessToken: String,
        item: MediaItem,
        watched: Boolean,
        season: Int? = null,
        episode: Int? = null,
        clientSecret: String = "",
        refreshToken: String = "",
        onTokenRefreshed: ((TraktRefreshedTokens) -> Unit)? = null,
    ) {
        val idsObj = buildTraktIdsObject(item) ?: return
        val endpoint = if (watched) "/sync/history" else "/sync/history/remove"
        val body = buildMediaPayload(item.kind, idsObj, season, episode).toString()
        runSyncWrite {
            executeAuthorized(
                clientId = clientId,
                accessToken = accessToken,
                clientSecret = clientSecret,
                refreshToken = refreshToken,
                onTokenRefreshed = onTokenRefreshed,
                url = "$API$endpoint",
                method = "POST",
                body = body,
            )
        }
    }

    suspend fun syncWatchlist(
        clientId: String,
        accessToken: String,
        item: MediaItem,
        add: Boolean,
        clientSecret: String = "",
        refreshToken: String = "",
        onTokenRefreshed: ((TraktRefreshedTokens) -> Unit)? = null,
    ) {
        val idsObj = buildTraktIdsObject(item) ?: return
        val endpoint = if (add) "/sync/watchlist" else "/sync/watchlist/remove"
        val body = buildMediaPayload(item.kind, idsObj, null, null).toString()
        runSyncWrite {
            executeAuthorized(
                clientId = clientId,
                accessToken = accessToken,
                clientSecret = clientSecret,
                refreshToken = refreshToken,
                onTokenRefreshed = onTokenRefreshed,
                url = "$API$endpoint",
                method = "POST",
                body = body,
            )
        }
    }

    suspend fun syncRating(
        clientId: String,
        accessToken: String,
        item: MediaItem,
        rating10: Int,
        clientSecret: String = "",
        refreshToken: String = "",
        onTokenRefreshed: ((TraktRefreshedTokens) -> Unit)? = null,
    ) {
        val idsObj = buildTraktIdsObject(item) ?: return
        val endpoint = if (rating10 <= 0) "/sync/ratings/remove" else "/sync/ratings"
        val entry = JSONObject().put("ids", idsObj)
        if (rating10 > 0) entry.put("rating", rating10.coerceIn(1, 10))
        val key = if (item.kind == MediaKind.SERIES) "shows" else "movies"
        val body = JSONObject().put(key, JSONArray().put(entry)).toString()
        runSyncWrite {
            executeAuthorized(
                clientId = clientId,
                accessToken = accessToken,
                clientSecret = clientSecret,
                refreshToken = refreshToken,
                onTokenRefreshed = onTokenRefreshed,
                url = "$API$endpoint",
                method = "POST",
                body = body,
            )
        }
    }

    suspend fun scrobble(
        clientId: String,
        accessToken: String,
        item: MediaItem,
        progressPct: Float,
        action: String, // "start", "pause", "stop"
        season: Int? = null,
        episode: Int? = null,
        clientSecret: String = "",
        refreshToken: String = "",
        onTokenRefreshed: ((TraktRefreshedTokens) -> Unit)? = null,
    ): Boolean {
        val idsObj = buildTraktIdsObject(item) ?: return false
        val clampedPct = progressPct.coerceIn(0f, 100f)
        // NuvioTV threshold guardrail: never emit "stop" below 80% completion (prevents false watched mark!)
        val effectiveAction = if (action == "stop" && clampedPct < 80f) "pause" else action
        val itemKey = "${item.imdbId ?: item.id}:${season ?: 0}:${episode ?: 0}"
        val shouldSkip = scrobbleMutex.withLock {
            val prev = lastScrobbleStamp
            val now = System.currentTimeMillis()
            prev != null && isScrobbleDuplicate(
                prevAction = prev.action,
                prevKey = prev.itemKey,
                prevPct = prev.progressPct,
                prevAtMs = prev.timestampMs,
                newAction = effectiveAction,
                newKey = itemKey,
                newPct = clampedPct,
                nowMs = now,
            )
        }
        if (shouldSkip) return true

        val root = JSONObject().put("progress", clampedPct.toDouble())
        if (item.kind == MediaKind.SERIES && season != null && episode != null) {
            root.put("show", JSONObject().put("ids", idsObj))
            root.put("episode", JSONObject().put("season", season).put("number", episode))
        } else {
            root.put("movie", JSONObject().put("ids", idsObj))
        }
        val res = runSyncWrite {
            executeAuthorized(
                clientId = clientId,
                accessToken = accessToken,
                clientSecret = clientSecret,
                refreshToken = refreshToken,
                onTokenRefreshed = onTokenRefreshed,
                url = "$API/scrobble/$effectiveAction",
                method = "POST",
                body = root.toString(),
                maxRetries = if (effectiveAction == "stop") 2 else 0,
            )
        } ?: return false
        val ok = res.code in 200..299 || res.code == 409
        if (ok) {
            scrobbleMutex.withLock {
                lastScrobbleStamp = ScrobbleStamp(
                    action = effectiveAction,
                    itemKey = itemKey,
                    progressPct = clampedPct,
                    timestampMs = System.currentTimeMillis(),
                )
            }
        }
        return ok
    }

    private fun buildTraktIdsObject(item: MediaItem): JSONObject? {
        val imdb = item.imdbId?.takeIf { it.startsWith("tt") } ?: item.id.takeIf { it.startsWith("tt") }
        val tmdb = item.id.removePrefix("tmdb:").substringBefore(':').toIntOrNull()?.takeIf { it > 0 }
        val traktId = item.id.removePrefix("trakt:").toIntOrNull()?.takeIf { item.id.startsWith("trakt:") }
        if (imdb == null && tmdb == null && traktId == null) return null
        return JSONObject().apply {
            if (imdb != null) put("imdb", imdb)
            if (tmdb != null) put("tmdb", tmdb)
            if (traktId != null) put("trakt", traktId)
        }
    }

    private fun extractPrimaryId(ids: JSONObject?): String? {
        if (ids == null) return null
        val imdb = ids.optString("imdb").takeIf { it.isNotBlank() && it != "null" }
        if (imdb != null) return imdb
        val tmdb = ids.optTolerantInt("tmdb", 0).takeIf { it > 0 }
        if (tmdb != null) return "tmdb:$tmdb"
        val trakt = ids.optTolerantInt("trakt", 0).takeIf { it > 0 }
        if (trakt != null) return "trakt:$trakt"
        return null
    }

    private fun buildMediaPayload(kind: MediaKind, idsObj: JSONObject, season: Int?, episode: Int?): JSONObject {
        val root = JSONObject()
        if (kind == MediaKind.SERIES && season != null && episode != null) {
            val epObj = JSONObject().put("number", episode)
            val seaObj = JSONObject().put("number", season).put("episodes", JSONArray().put(epObj))
            val showObj = JSONObject().put("ids", idsObj).put("seasons", JSONArray().put(seaObj))
            root.put("shows", JSONArray().put(showObj))
        } else {
            val key = if (kind == MediaKind.SERIES) "shows" else "movies"
            root.put(key, JSONArray().put(JSONObject().put("ids", idsObj)))
        }
        return root
    }

    internal fun parseHiddenShowsJson(raw: String): Set<String> {
        val set = mutableSetOf<String>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val ids = arr.optJSONObject(i)?.optJSONObject("show")?.optJSONObject("ids")
                extractPrimaryId(ids)?.let { set += it }
            }
        }
        return set
    }

    internal fun parseWatchedMoviesJson(raw: String): Set<String> {
        val set = mutableSetOf<String>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val id = extractPrimaryId(arr.optJSONObject(i)?.optJSONObject("movie")?.optJSONObject("ids"))
                if (!id.isNullOrBlank()) set += id
            }
        }
        return set
    }

    internal fun parseWatchedShowsJson(raw: String): Map<String, Set<String>> {
        val map = mutableMapOf<String, MutableSet<String>>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val showKey = extractPrimaryId(obj.optJSONObject("show")?.optJSONObject("ids")) ?: continue
                val seasonsArr = obj.optJSONArray("seasons") ?: continue
                val eps = map.getOrPut(showKey) { mutableSetOf() }
                for (sIdx in 0 until seasonsArr.length()) {
                    val sObj = seasonsArr.optJSONObject(sIdx) ?: continue
                    val sNum = sObj.optTolerantInt("number", -1)
                    if (sNum <= 0) continue
                    val eArr = sObj.optJSONArray("episodes") ?: continue
                    for (eIdx in 0 until eArr.length()) {
                        val eNum = eArr.optJSONObject(eIdx)?.optTolerantInt("number", -1) ?: -1
                        if (eNum > 0) {
                            eps += formatEpisodeKey(sNum, eNum)
                        }
                    }
                }
            }
        }
        return map.mapValues { it.value.toSet() }
    }

    internal fun parseWatchedMovieRecords(raw: String): List<WatchedMediaRecord> {
        val out = mutableListOf<WatchedMediaRecord>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val mObj = obj.optJSONObject("movie") ?: continue
                val item = traktMediaToItem(mObj, MediaKind.MOVIE) ?: continue
                val runtime = mObj.optTolerantInt("runtime", 105).coerceAtLeast(1)
                val plays = obj.optTolerantInt("plays", 1).coerceAtLeast(1)
                val ts = parseIsoMs(obj.optString("last_watched_at"))
                out += WatchedMediaRecord(
                    item = item,
                    plays = plays,
                    watchedEpisodesCount = 1,
                    totalEpisodesCount = 1,
                    runtimeMinutes = runtime,
                    lastWatchedAtMs = ts,
                )
            }
        }
        return out
    }

    internal fun parseWatchedShowRecords(raw: String): List<WatchedMediaRecord> {
        val out = mutableListOf<WatchedMediaRecord>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sObj = obj.optJSONObject("show") ?: continue
                val item = traktMediaToItem(sObj, MediaKind.SERIES) ?: continue
                val epRuntime = sObj.optTolerantInt("runtime", 42).coerceAtLeast(1)
                val aired = sObj.optTolerantInt("aired_episodes", 0)
                val seasonsArr = obj.optJSONArray("seasons")
                var watchedEps = 0
                if (seasonsArr != null) {
                    for (sIdx in 0 until seasonsArr.length()) {
                        watchedEps += seasonsArr.optJSONObject(sIdx)?.optJSONArray("episodes")?.length() ?: 0
                    }
                }
                val ts = parseIsoMs(obj.optString("last_watched_at"))
                out += WatchedMediaRecord(
                    item = item,
                    plays = obj.optTolerantInt("plays", watchedEps).coerceAtLeast(watchedEps),
                    watchedEpisodesCount = watchedEps,
                    totalEpisodesCount = aired,
                    runtimeMinutes = epRuntime * watchedEps.coerceAtLeast(1),
                    lastWatchedAtMs = ts,
                )
            }
        }
        return out
    }

    /**
     * NuvioTV-style Ongoing Continue Watching seed generator: for any show with >=1 watched episode
     * and < aired_episodes (and not hidden), synthesizes a Next-Up Continue Watching card after
     * the highest watched (season, episode) so ongoing series always appear on the Home screen.
     */
    internal fun parseOngoingShowSeeds(
        rawShowsJson: String,
        hiddenShowIds: Set<String> = emptySet(),
    ): List<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        runCatching {
            val arr = JSONArray(rawShowsJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sObj = obj.optJSONObject("show") ?: continue
                val item = traktMediaToItem(sObj, MediaKind.SERIES) ?: continue
                if (item.id in hiddenShowIds || item.imdbId in hiddenShowIds) continue

                val aired = sObj.optTolerantInt("aired_episodes", 0)
                val seasonsArr = obj.optJSONArray("seasons") ?: continue
                var watchedEps = 0
                var maxSeason = 0
                var maxEp = 0
                var maxEpTs = 0L
                for (sIdx in 0 until seasonsArr.length()) {
                    val sItem = seasonsArr.optJSONObject(sIdx) ?: continue
                    val sNum = sItem.optTolerantInt("number", 0)
                    if (sNum <= 0) continue
                    val eArr = sItem.optJSONArray("episodes") ?: continue
                    for (eIdx in 0 until eArr.length()) {
                        val eItem = eArr.optJSONObject(eIdx) ?: continue
                        val eNum = eItem.optTolerantInt("number", 0)
                        if (eNum > 0) {
                            watchedEps++
                            if (sNum > maxSeason || (sNum == maxSeason && eNum > maxEp)) {
                                maxSeason = sNum
                                maxEp = eNum
                            }
                            val ts = parseIsoMs(eItem.optString("last_watched_at"))
                            if (ts > maxEpTs) maxEpTs = ts
                        }
                    }
                }
                if (watchedEps <= 0 || (aired > 0 && watchedEps >= aired) || maxSeason <= 0) continue
                val nextEp = maxEp + 1
                val lastTs = maxOf(maxEpTs, parseIsoMs(obj.optString("last_watched_at")))
                out += HistoryEntry(
                    item = item,
                    positionMs = 0L,
                    durationMs = 0L,
                    updatedAt = lastTs,
                    episodeLabel = "S$maxSeason E$nextEp",
                    isNextUp = true,
                    season = maxSeason,
                    episode = nextEp,
                )
            }
        }
        return out.sortedByDescending { it.updatedAt }
    }

    internal fun mergePlaybackAndOngoingSeeds(
        playback: List<HistoryEntry>,
        ongoingSeeds: List<HistoryEntry>,
    ): List<HistoryEntry> {
        val byKey = LinkedHashMap<String, HistoryEntry>()
        for (p in playback.sortedByDescending { it.updatedAt }) {
            val key = p.item.imdbId ?: p.item.id
            byKey.putIfAbsent(key, p)
        }
        for (seed in ongoingSeeds.sortedByDescending { it.updatedAt }) {
            val key = seed.item.imdbId ?: seed.item.id
            byKey.putIfAbsent(key, seed)
        }
        return byKey.values.sortedByDescending { it.updatedAt }
    }

    private fun parseIsoMs(iso: String?): Long {
        if (iso.isNullOrBlank()) return System.currentTimeMillis()
        return runCatching { java.time.Instant.parse(iso).toEpochMilli() }.getOrElse { System.currentTimeMillis() }
    }

    internal fun parseWatchlistJson(raw: String): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val type = obj.optString("type")
                val mediaObj = obj.optJSONObject(if (type == "show") "show" else "movie") ?: continue
                val item = traktMediaToItem(mediaObj, if (type == "show") MediaKind.SERIES else MediaKind.MOVIE) ?: continue
                out += item
            }
        }
        return out
    }

    internal fun parseRatingsJson(raw: String): Map<String, Int> {
        val map = mutableMapOf<String, Int>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rating = obj.optTolerantInt("rating", 0)
                if (rating !in 1..10) continue
                val type = obj.optString("type")
                val idKey = extractPrimaryId(obj.optJSONObject(if (type == "show") "show" else "movie")?.optJSONObject("ids")) ?: continue
                map[idKey] = rating
            }
        }
        return map
    }

    internal fun parsePlaybackJson(raw: String): List<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val progressPct = obj.optTolerantDouble("progress", 0.0).toFloat()
                if (progressPct < 1f || progressPct >= 95f) continue
                val type = obj.optString("type")
                val isEp = type == "episode"
                val parent = if (isEp) obj.optJSONObject("show") else obj.optJSONObject("movie")
                val item = parent?.let { traktMediaToItem(it, if (isEp) MediaKind.SERIES else MediaKind.MOVIE) } ?: continue
                val epObj = if (isEp) obj.optJSONObject("episode") else null
                val sNum = epObj?.optTolerantInt("season", 0)?.takeIf { it > 0 }
                val eNum = epObj?.optTolerantInt("number", 0)?.takeIf { it > 0 }
                val epTitle = epObj?.optString("title")?.takeIf { it.isNotBlank() && it != "null" }
                val epLabel = if (sNum != null && eNum != null) "S${sNum} E${eNum}" else null
                val durMs = (obj.optJSONObject(if (isEp) "episode" else "movie")?.optTolerantInt("runtime", 0) ?: 0).let {
                    if (it > 0) it * 60_000L else if (isEp) 45 * 60_000L else 110 * 60_000L
                }
                val posMs = ((progressPct / 100f) * durMs).toLong().coerceAtLeast(10_000L)
                val pausedMs = parseIsoMs(obj.optString("paused_at"))
                out += HistoryEntry(
                    item = item,
                    positionMs = posMs,
                    durationMs = durMs,
                    updatedAt = pausedMs - i,
                    episodeLabel = epLabel,
                    isNextUp = false,
                    season = sNum,
                    episode = eNum,
                    episodeTitle = epTitle,
                )
            }
        }
        return out.sortedByDescending { it.updatedAt }
    }

    internal fun traktMediaToItem(obj: JSONObject, kind: MediaKind): MediaItem? {
        val ids = obj.optJSONObject("ids") ?: return null
        val primaryId = extractPrimaryId(ids) ?: return null
        val imdb = ids.optString("imdb").takeIf { it.startsWith("tt") }
        val title = obj.optString("title").takeIf { it.isNotBlank() } ?: return null
        val year = obj.optTolerantInt("year", 0).takeIf { it > 1900 }?.toString()
        val rating = obj.optTolerantDouble("rating", 0.0).takeIf { it > 0.0 }?.let { String.format(java.util.Locale.US, "%.1f", it) }
        val overview = obj.optString("overview").takeIf { it.isNotBlank() && it != "null" }
        val runtime = obj.optTolerantInt("runtime", 0).takeIf { it > 0 }?.let { Util.formatRuntimeMinutes(it) }
        val cert = obj.optString("certification").takeIf { it.isNotBlank() && it != "null" }
        val genresArr = obj.optJSONArray("genres")
        val genres = if (genresArr != null) {
            (0 until genresArr.length()).mapNotNull { genresArr.optString(it).takeIf { g -> g.isNotBlank() }?.replaceFirstChar(Char::uppercase) }
        } else emptyList()

        return MediaItem(
            id = primaryId,
            title = title,
            poster = imdb?.let { "https://images.metahub.space/poster/medium/$it/img" },
            source = SourceId.CINEMETA,
            year = year,
            kind = kind,
            backdrop = imdb?.let { "https://images.metahub.space/background/medium/$it/img" },
            logo = imdb?.let { "https://images.metahub.space/logo/medium/$it/img" },
            rating = rating,
            genres = genres,
            overview = overview,
            imdbId = imdb,
            runtime = runtime,
            certification = cert,
        )
    }

    fun formatEpisodeKey(season: Int, episode: Int): String =
        "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"
}
