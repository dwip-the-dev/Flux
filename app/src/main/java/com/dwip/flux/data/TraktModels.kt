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

data class TraktSyncSnapshot(
    val username: String?,
    val watchedIds: Set<String>,
    val watchedEpisodes: Map<String, Set<String>>,
    val ratings: Map<String, Int>,
    val watchlist: List<MediaItem>,
    val history: List<HistoryEntry>,
    val watchedRecords: List<WatchedMediaRecord> = emptyList(),
    val hiddenShowIds: Set<String> = emptySet(),
    val activitiesSig: String = "",
)

data class TraktRefreshedTokens(
    val accessToken: String,
    val refreshToken: String,
)

sealed class TraktTokenPoll {
    data class Success(val accessToken: String, val refreshToken: String, val username: String?) : TraktTokenPoll()
    object Pending : TraktTokenPoll()
    data class Failed(val reason: String) : TraktTokenPoll()
}
