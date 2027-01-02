package com.dwip.flux.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.Coil
import com.dwip.flux.FluxApp
import com.dwip.flux.data.ArchiveOrgSource
import com.dwip.flux.data.ArtworkTintExtractor
import com.dwip.flux.data.ArtworkTintRoles
import com.dwip.flux.data.CastMember
import com.dwip.flux.data.CinemetaSource
import com.dwip.flux.data.CollectionsAndShuffle
import com.dwip.flux.data.EpisodeReleaseNotifier
import com.dwip.flux.data.PersistedStreamRef
import com.dwip.flux.data.PlayerDefaults
import com.dwip.flux.data.PlayerDefaultsPolicy
import com.dwip.flux.data.CloudStreamClient
import com.dwip.flux.data.CloudStreamPluginConfig
import com.dwip.flux.data.ContentAdvisory
import com.dwip.flux.data.CustomListConfig
import com.dwip.flux.data.CustomListProvider
import com.dwip.flux.data.CustomListRow
import com.dwip.flux.data.DebridCloudFile
import com.dwip.flux.data.DebridResolver
import com.dwip.flux.data.DeviceCapabilities
import com.dwip.flux.data.DownloadConfig
import com.dwip.flux.data.DownloadService
import com.dwip.flux.data.DownloadStatus
import com.dwip.flux.data.DownloadTask
import com.dwip.flux.data.EpisodeItem
import com.dwip.flux.data.FavoritePin
import com.dwip.flux.data.FavoritePinPolicy
import com.dwip.flux.data.FileLink
import com.dwip.flux.data.FluxThemePreset
import com.dwip.flux.data.FourKhdhubSource
import com.dwip.flux.data.GenericWordPressSource
import com.dwip.flux.data.Hdhub4uSource
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.HouseholdProfile
import com.dwip.flux.data.Http
import com.dwip.flux.data.IntroSkipClient
import com.dwip.flux.data.IntroSkipData
import com.dwip.flux.data.KnabenSource
import com.dwip.flux.data.LocalTorrentEntry
import com.dwip.flux.data.LocalTorrentIndex
import com.dwip.flux.data.MagnetParser
import com.dwip.flux.data.MediaDetail
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.NuvioPluginClient
import com.dwip.flux.data.NuvioPluginConfig
import com.dwip.flux.data.PlaybackEngineMode
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.ProfilePinHashing
import com.dwip.flux.data.ResolveResult
import com.dwip.flux.data.ServiceLogin
import com.dwip.flux.data.SimklAndListsClient
import com.dwip.flux.data.SimklPinCode
import com.dwip.flux.data.SmartPlaylist
import com.dwip.flux.data.SmartPlaylistInputs
import com.dwip.flux.data.SmartPlaylists
import com.dwip.flux.data.Source
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.Sources
import com.dwip.flux.data.StreamOption
import com.dwip.flux.data.StremioAddonClient
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.StremioCoreSync
import com.dwip.flux.data.SubtitleStyleConfig
import com.dwip.flux.data.SubtitleTrack
import com.dwip.flux.data.TmdbPersonClient
import com.dwip.flux.data.TmdbSource
import com.dwip.flux.data.TorrentFileMeta
import com.dwip.flux.data.TorrentStreamEngine
import com.dwip.flux.data.AppRelease
import com.dwip.flux.data.AppUpdater
import com.dwip.flux.data.TraktClient
import com.dwip.flux.data.TraktDeviceCode
import com.dwip.flux.data.TraktRefreshedTokens
import com.dwip.flux.data.TraktTokenPoll
import com.dwip.flux.data.Util
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.data.CineproSource
import com.dwip.flux.data.CinextmaSource
import com.dwip.flux.data.VidSrcMoonGetterSource
import com.dwip.flux.data.StreambertSource
import com.dwip.flux.data.YtsSource
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pure dedupe policy for auto-failover: the same failing source must not
 * trigger another failover within [minIntervalMs], so a stall watchdog that
 * fires repeatedly (or interleaves with engine errors) cannot loop.
 */
object FailoverGuard {
    fun shouldFailover(
        lastAtMs: Long,
        lastKey: String?,
        nowMs: Long,
        key: String?,
        minIntervalMs: Long = 5_000L,
    ): Boolean {
        if (key.isNullOrBlank()) return true
        if (lastKey == null) return true
        // nowMs < lastAtMs means the wall clock jumped backwards; the
        // elapsed interval is unknowable, so don't block failover on it.
        if (lastKey == key && nowMs >= lastAtMs && (nowMs - lastAtMs) < minIntervalMs) return false
        return true
    }
}

/**
 * Pure failover-banner lifetime policy: success banners ("Playing backup: …",
 * "Auto-failover: …") are informational — playback has recovered, so they
 * auto-clear after a short delay. Error/progress banners (all sources
 * failed, trying-backup progress, raw failure reasons) stay until the user
 * acts (manual switch clears them). Previously success banners were set
 * on failover and never removed, sticking on screen for the whole session.
 */
/**
 * Anti-regression guard for the displayed position: a freshly loaded engine
 * (engine switch, failover, subtitle rebuild) reports position ~0 until its
 * resume seek lands. Without this, those near-zero reports overwrite a real
 * mid-episode position and the stream appears to restart from the beginning
 * (and a later MPV/VLC resume computed from the clobbered state stays at 0).
 * A genuine user seek to the start wins via the scrubbing flag or a recent
 * explicit-seek timestamp; the guard never holds past that grace window.
 */
object ResumePositionGuard {
    const val MIN_HELD_MS = 5_000L
    const val SEEK_GRACE_MS = 2_500L

    fun shouldHoldPosition(
        heldMs: Long,
        reportedMs: Long,
        scrubbing: Boolean,
        nowMs: Long,
        lastExplicitSeekAtMs: Long,
    ): Boolean {
        if (scrubbing) return false
        if (heldMs <= MIN_HELD_MS || reportedMs >= MIN_HELD_MS) return false
        val seekRecent = lastExplicitSeekAtMs > 0L &&
            nowMs >= lastExplicitSeekAtMs &&
            nowMs - lastExplicitSeekAtMs <= SEEK_GRACE_MS
        return !seekRecent
    }
}

object FailoverBannerPolicy {
    fun shouldAutoClear(banner: String?): Boolean {
        val text = banner?.trim().orEmpty()
        return text.startsWith("Playing backup:") || text.startsWith("Auto-failover:")
    }

    /**
     * A manual stream pick (either a different option or a different source
     * file) is an explicit "I fixed it" trigger: every failover banner —
     * success, error, or trying-backup progress — is cleared. Error banners
     * otherwise stay until exactly this user action, but the source-file
     * path used to copy the session without clearing them, so the red
     * "All backup sources failed" toast stuck forever after recovering
     * through the Sources sheet.
     */
    fun bannerAfterManualSwitch(): String? = null
}

/**
 * Pure 30s persist-throttle for playback-progress saves: the same
 * title+episode may persist at most once per [THROTTLE_MS]. Duration-less
 * saves (close paths) always persist, a backwards wall-clock jump never
 * throttles forever, and a different title/episode always persists.
 */
object PlaybackProgressPersistPolicy {
    const val THROTTLE_MS = 30_000L

    fun isThrottled(
        lastPersistMs: Long,
        lastKey: String,
        key: String,
        nowMs: Long,
        durationMs: Long,
    ): Boolean {
        if (durationMs <= 0L) return false
        if (key != lastKey) return false
        if (nowMs < lastPersistMs) return false
        return nowMs - lastPersistMs < THROTTLE_MS
    }
}

/**
 * Pure candidate computations for optimistic library writes: the ViewModel
 * computes the next watchlist/favourites/ratings/watched/history state from
 * its current (main-thread, sequentially published) state — so rapid taps
 * always see the previous tap's result and toggle direction is correct —
 * publishes it immediately, and persists that absolute candidate list on IO
 * (see FluxViewModel.enqueueLibraryPersist). Each function mirrors the
 * corresponding Prefs read-modify-write exactly (front-insert toggle,
 * 100/50/500 caps, record dedupe+sort) so state and prefs cannot diverge.
 * [shouldPersist] guards the IO write: a job captured under a previous
 * profile generation, or superseded by a newer already-persisted write for
 * the same domain, must not overwrite the newer profile/value.
 */
object LibraryWritePolicy {
    const val MAX_WATCHLIST = 100
    const val MAX_HISTORY = 50
    const val MAX_RECORDS = 500

    fun shouldPersist(
        capturedGen: Int,
        currentGen: Int,
        capturedSeq: Int,
        lastPersistedSeq: Int,
    ): Boolean = capturedGen == currentGen && capturedSeq >= lastPersistedSeq

    /** Mirrors Prefs.toggleWatchlist: remove first id-match, else front-insert; capped. */
    fun watchlistToggled(current: List<MediaItem>, item: MediaItem): List<MediaItem> {
        val next = current.toMutableList()
        val existingIdx = next.indexOfFirst { it.id == item.id }
        if (existingIdx >= 0) next.removeAt(existingIdx) else next.add(0, item)
        return next.take(MAX_WATCHLIST)
    }

    /** Mirrors Prefs.setUserRating: rating<=0 removes, otherwise clamped 1..10. */
    fun ratingsUpdated(current: Map<String, Int>, id: String, rating10: Int): Map<String, Int> {
        val next = current.toMutableMap()
        if (rating10 <= 0) next.remove(id) else next[id] = rating10.coerceIn(1, 10)
        return next
    }

    /** Mirrors Prefs.setEpisodeWatched: empty episode sets drop their series key. */
    fun episodeWatchedUpdated(
        current: Map<String, Set<String>>,
        seriesId: String,
        epKey: String,
        watched: Boolean,
    ): Map<String, Set<String>> {
        val next = current.mapValuesTo(LinkedHashMap<String, MutableSet<String>>()) { LinkedHashSet(it.value) }
        val set = next.getOrPut(seriesId) { LinkedHashSet() }
        if (watched) set.add(epKey) else set.remove(epKey)
        if (set.isEmpty()) next.remove(seriesId)
        return next
    }

    /** Mirrors Prefs.setWatchedId. */
    fun watchedIdUpdated(current: Set<String>, id: String, watched: Boolean): Set<String> {
        val next = current.toMutableSet()
        if (watched) next.add(id) else next.remove(id)
        return next
    }

    /** Mirrors Prefs.saveHistoryEntry: replace same-item entry at front, capped. */
    fun historySaved(current: List<HistoryEntry>, entry: HistoryEntry): List<HistoryEntry> {
        // Dedupe by exact row identity (show + season/episode + played/next-up),
        // NOT by item.id: every episode of a series shares item.id, so a
        // show-wide filter deletes/wipes the sibling episodes of the same show.
        val rowKey = ContinueWatchingPolicy.rowKeyFor(entry)
        val next = current.filterNot { ContinueWatchingPolicy.rowKeyFor(it) == rowKey }.toMutableList()
        next.add(0, entry)
        return next.take(MAX_HISTORY)
    }

    /** Mirrors Prefs.upsertWatchedRecord + saveWatchedRecords (dedupe, newest-first, capped). */
    fun recordsUpserted(current: List<WatchedMediaRecord>, record: WatchedMediaRecord): List<WatchedMediaRecord> {
        val key = record.item.imdbId ?: record.item.id
        val next = current.filterNot { (it.item.imdbId ?: it.item.id) == key }.toMutableList()
        next.add(0, record)
        return sortedRecords(next)
    }

    /** Mirrors Prefs.removeWatchedRecord + saveWatchedRecords. */
    fun recordsRemoved(current: List<WatchedMediaRecord>, id: String): List<WatchedMediaRecord> =
        sortedRecords(current.filterNot { it.item.id == id || it.item.imdbId == id })

    private fun sortedRecords(records: List<WatchedMediaRecord>): List<WatchedMediaRecord> =
        records.distinctBy { it.item.imdbId ?: it.item.id }
            .sortedByDescending { it.lastWatchedAtMs }
            .take(MAX_RECORDS)
}

/**
 * Pure embed/external-link policy: links that can only open in a browser
 * (embed-player pages: directUrl == null, not a torrent, externalUrl set)
 * are displayable in the stream sheet and resolved via the DetailScreen
 * "Open External Link" action, never through the media resolvers. A
 * non-http(s) external target is not openable.
 */
object ExternalEmbedPolicy {
    fun openableExternalUrl(file: FileLink): String? {
        if (!file.isExternalOnly) return null
        val url = file.externalUrl?.trim().orEmpty()
        return url.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
    }

    fun isOpenableExternal(file: FileLink): Boolean = openableExternalUrl(file) != null

    fun shouldDisplay(file: FileLink): Boolean =
        Util.isPlayableVideoSource(file) || isOpenableExternal(file)
}

/**
 * Pure similar-title ranking (home-row pool -> same-kind, genre-overlap
 * order, top 12); excluded by id, imdbId and title, deduped by
 * `imdbId ?: id`. Runs off the main thread (see FluxViewModel.buildSimilar).
 */
object SimilarPolicy {
    fun rank(rows: List<CatalogRow>, current: MediaItem): List<MediaItem> {
        val pool = rows.flatMap { it.items }
            .filter { it.id != current.id && it.imdbId != current.imdbId && !it.title.equals(current.title, true) }
            .distinctBy { it.imdbId ?: it.id }
        val sameKind = pool.filter { it.kind == current.kind }.ifEmpty { pool }
        val genreSet = current.genres.map { it.lowercase() }.toSet()
        return if (genreSet.isEmpty()) {
            sameKind.take(12)
        } else {
            sameKind.sortedByDescending { candidate ->
                candidate.genres.count { it.lowercase() in genreSet }
            }.take(12)
        }
    }
}

/**
 * Pure identity policy for async stream/detail fetches: a captured result may
 * only be applied while its sequence is still the latest fetch and the detail
 * screen still shows the item it was fetched for.
 */
object StreamFetchGuard {
    fun isCurrent(
        capturedSeq: Int,
        currentSeq: Int,
        capturedItemId: String?,
        currentItemId: String?,
    ): Boolean = capturedSeq == currentSeq && !capturedItemId.isNullOrBlank() && capturedItemId == currentItemId

    /** Parses "S02E03 · Title" / "S2 E3" style labels into (season, episode). */
    fun parseEpisodeKey(label: String?): Pair<Int, Int>? {
        if (label.isNullOrBlank()) return null
        val match = Regex("S(\\d+)\\s*E(\\d+)", RegexOption.IGNORE_CASE).find(label)
            ?: return null
        val season = match.groupValues[1].toIntOrNull() ?: return null
        val episode = match.groupValues[2].toIntOrNull() ?: return null
        return season to episode
    }

    /**
     * True when [currentLabel] still names the captured episode. A null
     * captured episode (movies, unspecified targets) always matches, as
     * does a blank current label (no episode switch has been recorded);
     * a parseable current label for a different episode never matches.
     */
    fun episodeMatches(capturedSeason: Int?, capturedEpisode: Int?, currentLabel: String?): Boolean {
        if (capturedSeason == null || capturedEpisode == null) return true
        if (currentLabel.isNullOrBlank()) return true
        val current = parseEpisodeKey(currentLabel) ?: return true
        return current.first == capturedSeason && current.second == capturedEpisode
    }

    /**
     * Label-vs-label variant for resolve completions: when both labels
     * parse, their (season, episode) pairs must agree regardless of
     * padding/format; otherwise fall back to exact equality.
     */
    fun episodeLabelsMatch(a: String?, b: String?): Boolean {
        val parsedA = parseEpisodeKey(a)
        val parsedB = parseEpisodeKey(b)
        return if (parsedA != null && parsedB != null) parsedA == parsedB else a == b
    }
}

/**
 * Pure preferred-source boost: stable-partitions [FileLink]s from preferred
 * sources ahead of the rest, preserving the existing sorted order within
 * each partition. Deduplication merges source labels with " · " separators
 * (see Util.deduplicateStreams), so each segment is matched independently —
 * exact and case-insensitive, never substring ("HDHub4u" must not match
 * "4KHDHub"). An empty preferred set returns the input unchanged.
 */
object PreferredSources {
    fun normalize(labels: Collection<String>): Set<String> =
        labels.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()

    fun isPreferred(file: FileLink, preferredNormalized: Set<String>): Boolean {
        if (preferredNormalized.isEmpty()) return false
        val candidates = file.sourceLabel.split("·").map { it.trim().lowercase() } +
            file.host.trim().lowercase()
        return candidates.any { it.isNotBlank() && it in preferredNormalized }
    }

    fun boost(files: List<FileLink>, preferred: Collection<String>): List<FileLink> {
        val normalized = normalize(preferred)
        if (normalized.isEmpty() || files.size <= 1) return files
        val (preferredFiles, rest) = files.partition { isPreferred(it, normalized) }
        if (preferredFiles.isEmpty() || rest.isEmpty()) return files
        return preferredFiles + rest
    }
}

/**
 * Pure subtitle-language preference: stable-partitions subtitle tracks whose
 * language matches the preferred language ahead of the rest. Addons report
 * languages as ISO 639-1 ("en"), 639-2 ("eng"), regional ("en-US"/"pt-BR")
 * or full names ("English"), so comparison canonicalizes all of those.
 */
object SubtitleLanguagePreference {
    // Alias (639-1, 639-2 bibliographic/terminologic, full name) -> canonical code.
    private val aliases: Map<String, String> = mapOf(
        "en" to "en", "eng" to "en", "english" to "en",
        "es" to "es", "spa" to "es", "spanish" to "es",
        "fr" to "fr", "fra" to "fr", "fre" to "fr", "french" to "fr",
        "de" to "de", "deu" to "de", "ger" to "de", "german" to "de",
        "hi" to "hi", "hin" to "hi", "hindi" to "hi",
        "ar" to "ar", "ara" to "ar", "arabic" to "ar",
        "pt" to "pt", "por" to "pt", "portuguese" to "pt",
        "ja" to "ja", "jpn" to "ja", "japanese" to "ja",
        "ko" to "ko", "kor" to "ko", "korean" to "ko",
        "ru" to "ru", "rus" to "ru", "russian" to "ru",
        "it" to "it", "ita" to "it", "italian" to "it",
        "bn" to "bn", "ben" to "bn", "bengali" to "bn",
        "bg" to "bg", "bul" to "bg", "bulgarian" to "bg",
        "zh" to "zh", "zho" to "zh", "chi" to "zh", "chinese" to "zh",
        "tr" to "tr", "tur" to "tr", "turkish" to "tr",
        "nl" to "nl", "nld" to "nl", "dut" to "nl", "dutch" to "nl",
        "pl" to "pl", "pol" to "pl", "polish" to "pl",
        "sv" to "sv", "swe" to "sv", "swedish" to "sv",
        "da" to "da", "dan" to "da", "danish" to "da",
        "fi" to "fi", "fin" to "fi", "finnish" to "fi",
        "no" to "no", "nor" to "no", "nob" to "no", "nno" to "no", "norwegian" to "no",
        "cs" to "cs", "ces" to "cs", "cze" to "cs", "czech" to "cs",
        "hu" to "hu", "hun" to "hu", "hungarian" to "hu",
        "el" to "el", "ell" to "el", "gre" to "el", "greek" to "el",
        "he" to "he", "heb" to "he", "hebrew" to "he",
        "id" to "id", "ind" to "id", "indonesian" to "id",
        "ms" to "ms", "msa" to "ms", "may" to "ms", "malay" to "ms",
        "ml" to "ml", "mal" to "ml", "malayalam" to "ml",
        "th" to "th", "tha" to "th", "thai" to "th",
        "vi" to "vi", "vie" to "vi", "vietnamese" to "vi",
        "uk" to "uk", "ukr" to "uk", "ukrainian" to "uk",
        "fa" to "fa", "fas" to "fa", "per" to "fa", "persian" to "fa",
        "ur" to "ur", "urd" to "ur", "urdu" to "ur",
        "ta" to "ta", "tam" to "ta", "tamil" to "ta",
        "te" to "te", "tel" to "te", "telugu" to "te",
        "mr" to "mr", "mar" to "mr", "marathi" to "mr",
        "pa" to "pa", "pan" to "pa", "punjabi" to "pa",
    )

    fun canonical(raw: String?): String {
        val primary = raw.orEmpty().trim().lowercase()
            .substringBefore(' ')
            .substringBefore('-')
            .substringBefore('_')
        return aliases[primary] ?: primary
    }

    fun matches(lang: String?, preferred: String?): Boolean {
        val target = canonical(preferred)
        // A blank preferred language matches nothing (order stays untouched),
        // and a blank/undetermined track language never matches either.
        return target.isNotBlank() && canonical(lang) == target
    }

    fun orderByPreferred(
        subtitles: List<SubtitleTrack>,
        preferred: String?,
    ): List<SubtitleTrack> {
        if (subtitles.size <= 1 || canonical(preferred).isBlank()) return subtitles
        val (matching, rest) = subtitles.partition { matches(it.lang, preferred) }
        if (matching.isEmpty() || rest.isEmpty()) return subtitles
        return matching + rest
    }
}

/**
 * Pure download-queue reorder: moves the task with [id] to [toIndex]
 * (clamped into range). Unknown ids and same-index moves return the input
 * unchanged, so callers can skip the persistence write.
 */
object DownloadQueueReorder {
    fun reorder(
        tasks: List<DownloadTask>,
        id: String,
        toIndex: Int,
    ): List<DownloadTask> {
        val fromIndex = tasks.indexOfFirst { it.id == id }
        if (fromIndex < 0) return tasks
        val targetIndex = toIndex.coerceIn(0, tasks.lastIndex)
        if (targetIndex == fromIndex) return tasks
        val reordered = tasks.toMutableList()
        val moved = reordered.removeAt(fromIndex)
        reordered.add(targetIndex, moved)
        return reordered
    }
}

/**
 * Pure Stremio-style stream filter rules: comma/semicolon-separated substrings
 * matched case-insensitively against a stream's label+quality+sourceLabel+host. A stream
 * passes when it contains at least one include term (when any are configured)
 * and none of the exclude terms. Empty rules pass everything.
 */
object StreamFilterRules {
    fun parseTerms(raw: String?): List<String> =
        raw.orEmpty().split(',', ';')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()

    fun haystack(file: FileLink): String =
        listOf(file.label, file.quality.orEmpty(), file.sourceLabel)
            .joinToString(" ")
            .lowercase()

    fun matches(file: FileLink, includeTerms: List<String>, excludeTerms: List<String>): Boolean {
        val include = includeTerms.map { it.trim().lowercase() }.filter { it.isNotBlank() }
        val exclude = excludeTerms.map { it.trim().lowercase() }.filter { it.isNotBlank() }
        if (include.isEmpty() && exclude.isEmpty()) return true
        val haystack = haystack(file)
        if (include.isNotEmpty() && include.none { haystack.contains(it) }) return false
        if (exclude.any { haystack.contains(it) }) return false
        return true
    }

    /** Alias for [matches] (kept-term wording used by filter call sites). */
    fun keep(file: FileLink, includeTerms: List<String>, excludeTerms: List<String>): Boolean =
        matches(file, includeTerms, excludeTerms)

    fun filter(files: List<FileLink>, includeText: String?, excludeText: String?): List<FileLink> {
        val include = parseTerms(includeText)
        val exclude = parseTerms(excludeText)
        if (include.isEmpty() && exclude.isEmpty()) return files
        return files.filter { matches(it, include, exclude) }
    }
}

/**
 * Pure subscription key policy: a series is subscribed by its `imdbId ?: id`
 * key (blank imdbIds fall back to id, matching the notifier's dedupe).
 * Subscriptions are distinct from the watchlist and only feed release alerts.
 */
object SeriesSubscriptions {
    fun keyFor(item: MediaItem): String =
        item.imdbId?.takeIf { it.isNotBlank() } ?: item.id

    /** Adds [key] when absent, removes it when present; blank keys are a no-op. */
    fun toggled(keys: Set<String>, key: String): Set<String> {
        val clean = key.trim()
        if (clean.isBlank()) return keys
        return if (clean in keys) keys - clean else keys + clean
    }

    /** Materializes subscribed items for [keys] from [cache], title-sorted; unknown keys are skipped. */
    fun itemsFor(keys: Set<String>, cache: Map<String, MediaItem>): List<MediaItem> =
        keys.mapNotNull { cache[it] }.sortedBy { it.title.lowercase() }
}

/**
 * Per-profile PIN attempt state (in-memory only, per profile id). The lockout
 * counter resets when a lockout starts, so after expiry the user gets a fresh
 * window of [ProfilePinLockoutPolicy.MAX_FAILURES] attempts.
 */
data class PinAttemptState(
    val failureCount: Int = 0,
    val lockedUntilMs: Long = 0L,
)

/**
 * Pure PIN lockout policy: [MAX_FAILURES] wrong entries lock further attempts
 * for [LOCKOUT_MS]. Attempts made while locked never extend the lockout.
 */
object ProfilePinLockoutPolicy {
    const val MAX_FAILURES = 5
    const val LOCKOUT_MS = 30_000L

    fun isLocked(state: PinAttemptState, nowMs: Long): Boolean =
        state.lockedUntilMs > nowMs

    fun remainingMs(state: PinAttemptState, nowMs: Long): Long =
        (state.lockedUntilMs - nowMs).coerceAtLeast(0L)

    fun attemptsLeft(state: PinAttemptState): Int =
        (MAX_FAILURES - state.failureCount).coerceIn(0, MAX_FAILURES)

    /** Records one failure at [nowMs]; reaching [MAX_FAILURES] starts the lockout (counter resets). */
    fun recordFailure(state: PinAttemptState, nowMs: Long): PinAttemptState {
        if (isLocked(state, nowMs)) return state
        val next = state.failureCount + 1
        return if (next >= MAX_FAILURES) {
            PinAttemptState(failureCount = 0, lockedUntilMs = nowMs + LOCKOUT_MS)
        } else {
            state.copy(failureCount = next, lockedUntilMs = 0L)
        }
    }

    fun recordSuccess(): PinAttemptState = PinAttemptState()
}

/**
 * Pure continue-watching derivation: Continue Watching shows the history
 * entries minus the ones the user explicitly removed from Continue Watching
 * (see FluxViewModel.removeFromContinueWatching). History itself is never
 * deleted by that action, so Library/history keep working.
 */
object ContinueWatchingPolicy {
    /** Item key used across watch state: `imdbId` (trimmed, non-blank) ?: id. */
    fun keyFor(item: MediaItem): String =
        item.imdbId?.trim()?.takeIf { it.isNotBlank() } ?: item.id.trim()

    fun keyFor(entry: HistoryEntry): String = keyFor(entry.item)

    /** Exact row identity (show + season/episode + next-up), so deleting one
     *  episode of a series never deletes its other episodes/Next-Up entries. */
    fun rowKeyFor(entry: HistoryEntry): String = buildList {
        add(keyFor(entry))
        add(entry.season?.toString() ?: "s?")
        add(entry.episode?.toString() ?: "e?")
        add(entry.episodeLabel ?: "")
        add(if (entry.isNextUp) "next" else "played")
    }.joinToString("|")

    /** All id shapes a dismissed item may be stored under (IMDb, tmdb/id, numeric). */
    fun keysFor(item: MediaItem): Set<String> = buildSet {
        add(keyFor(item))
        if (item.id.isNotBlank()) add(item.id.trim())
        item.imdbId?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
    }

    fun isDismissed(item: MediaItem, dismissedKeys: Set<String>): Boolean =
        keysFor(item).any { it in dismissedKeys }

    /** [entries] in order, minus any whose item key is in [dismissedKeys] (trimmed, blanks ignored). */
    fun visible(entries: List<HistoryEntry>, dismissedKeys: Set<String>): List<HistoryEntry> {
        val clean = dismissedKeys.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        if (clean.isEmpty()) return entries
        return entries.filterNot { keyFor(it) in clean }
    }

    /**
     * The persisted last-played stream for resuming [entry]'s title, or null
     * when there is nothing safe to replay: no stream was ever stamped, the
     * entry is a next-up marker (its episode was never played), the title
     * key ([keyFor]) differs, or the requested season/episode is a different
     * episode than the one that was played. A null season/episode on either
     * side (movies) does not block the match.
     */
    /**
     * Decides whether a stashed pending-resume stream may be consumed by
     * this fetch: only play-intent fetches (autoplay or sheet-opening play)
     * consume it — background detail prefetch must not eat the ref before
     * the user's actual Play press (movies hit exactly that path) — and
     * only when item+episode still match. The caller clears the pending
     * fields whenever [playIntent] is true (consumed or discarded).
     */
    fun consumePendingForFetch(
        pending: PersistedStreamRef?,
        pendingItemKey: String?,
        pendingSeason: Int?,
        pendingEpisode: Int?,
        item: MediaItem,
        capturedSeason: Int?,
        capturedEpisode: Int?,
        playIntent: Boolean,
    ): PersistedStreamRef? {
        if (!playIntent || pending == null) return null
        if (pendingItemKey != keyFor(item)) return null
        if (pendingSeason != capturedSeason || pendingEpisode != capturedEpisode) return null
        return pending
    }

    fun persistedStreamFor(
        entry: HistoryEntry,
        item: MediaItem,
        season: Int?,
        episode: Int?,
    ): PersistedStreamRef? {
        if (entry.isNextUp) return null
        val ref = entry.lastStream ?: return null
        if (keyFor(entry) != keyFor(item)) return null
        if (entry.season != null && season != null && entry.season != season) return null
        if (entry.episode != null && episode != null && entry.episode != episode) return null
        return ref.takeIf {
            it.url.startsWith("http://", ignoreCase = true) ||
                it.url.startsWith("https://", ignoreCase = true)
        }
    }
}

/**
 * Pure merge policy for Trakt/Simkl full-library sync: a remote snapshot must
 * never wholesale-replace local state. Newer entry wins per item+episode,
 * the loser's persisted last-played stream is carried over when the winner
 * has none, local-only entries survive, and watched sets union.
 */
object LibraryMergePolicy {

    private fun historyKey(entry: HistoryEntry): String =
        "${ContinueWatchingPolicy.keyFor(entry)}|${entry.season}|${entry.episode}"

    fun mergeHistory(local: List<HistoryEntry>, remote: List<HistoryEntry>): List<HistoryEntry> {
        val byKey = LinkedHashMap<String, HistoryEntry>()
        for (entry in remote) byKey[historyKey(entry)] = entry
        for (entry in local) {
            val key = historyKey(entry)
            val existing = byKey[key]
            byKey[key] = when {
                existing == null -> entry
                entry.updatedAt >= existing.updatedAt ->
                    if (entry.lastStream == null) entry.copy(lastStream = existing.lastStream) else entry
                else -> if (existing.lastStream == null) existing.copy(lastStream = entry.lastStream) else existing
            }
        }
        return byKey.values.sortedByDescending { it.updatedAt }
    }

    fun unionIds(local: Set<String>, remote: Set<String>): Set<String> = local + remote

    fun unionEpisodes(
        local: Map<String, Set<String>>,
        remote: Map<String, Set<String>>,
    ): Map<String, Set<String>> {
        val out = LinkedHashMap<String, MutableSet<String>>()
        remote.forEach { (key, eps) -> out[key] = eps.toMutableSet() }
        local.forEach { (key, eps) -> out.getOrPut(key) { mutableSetOf() }.addAll(eps) }
        return out
    }

    /** Local ratings win per key; remote-only keys are kept. */
    fun mergeRatings(local: Map<String, Int>, remote: Map<String, Int>): Map<String, Int> = remote + local

    fun mergeWatchlist(local: List<MediaItem>, remote: List<MediaItem>): List<MediaItem> {
        val seen = HashSet<String>()
        val out = mutableListOf<MediaItem>()
        for (item in remote + local) {
            if (seen.add(ContinueWatchingPolicy.keyFor(item))) out += item
        }
        return out
    }

    fun mergeRecords(
        local: List<WatchedMediaRecord>,
        remote: List<WatchedMediaRecord>,
    ): List<WatchedMediaRecord> {
        val byKey = LinkedHashMap<String, WatchedMediaRecord>()
        for (record in remote) byKey[ContinueWatchingPolicy.keyFor(record.item)] = record
        for (record in local) {
            val key = ContinueWatchingPolicy.keyFor(record.item)
            val existing = byKey[key]
            if (existing == null || record.lastWatchedAtMs >= existing.lastWatchedAtMs) {
                byKey[key] = record
            }
        }
        return byKey.values.sortedByDescending { it.lastWatchedAtMs }
    }
}

/**
 * Pure filter for meta-search torrent hits (Knaben et al.): a hit is only
 * selectable for the requested title when its label actually denotes that
 * title (year-compatible when the label carries a year) and, for episode
 * requests, carries the exact SxxExx/NNxNN token. Unfiltered hits let the
 * sheet (and autoplay) land on another episode or a same-name movie.
 */
object TorrentTitleFilter {

    private val EPISODE_TOKEN = Regex("""(?i)\bS(\d{1,3})E(\d{1,3})\b|\b(\d{1,3})x(\d{1,3})\b""")
    private val YEAR_TOKEN = Regex("""\b(?:19|20)\d{2}\b""")

    fun matches(
        label: String,
        title: String,
        year: String?,
        season: Int?,
        episode: Int?,
    ): Boolean {
        val lowerLabel = label.lowercase()
        val normalizedTitle = normalize(title)
        if (normalizedTitle.isNotEmpty() && !lowerLabel.contains(normalizedTitle)) {
            val tokens = normalizedTitle.split(' ').filter { it.length > 1 }
            if (tokens.isEmpty() || !tokens.all { lowerLabel.contains(it) }) return false
        }
        if (season != null && episode != null) {
            val match = EPISODE_TOKEN.find(label) ?: return false
            val foundSeason = match.groupValues[1].ifBlank { match.groupValues[3] }.toIntOrNull() ?: return false
            val foundEpisode = match.groupValues[2].ifBlank { match.groupValues[4] }.toIntOrNull() ?: return false
            if (foundSeason != season || foundEpisode != episode) return false
        }
        val wantedYear = year?.trim()?.toIntOrNull()
        if (wantedYear != null) {
            val years = YEAR_TOKEN.findAll(label).mapNotNull { it.value.toIntOrNull() }.toList()
            if (years.isNotEmpty() && wantedYear !in years) return false
        }
        return true
    }

    private fun normalize(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
}

/**
 * Pure guard for next-episode advancement after completion: the async
 * advance (detail fetch in flight) must not clobber the live resume entry
 * when the user has rewound or moved on, and must never fabricate a next
 * episode the guide doesn't contain.
 */
object NextUpAdvancePolicy {

    fun shouldAdvance(
        current: HistoryEntry?,
        completedSeason: Int,
        completedEpisode: Int,
        nextEpisodeFound: Boolean,
    ): Boolean {
        if (!nextEpisodeFound) return false
        if (current == null) return true
        if (current.isNextUp) return false
        return current.season == completedSeason &&
            current.episode == completedEpisode &&
            current.progress >= 0.80f
    }
}

/**
 * Pure Top-10 (Netflix-style trending) ranking: first [LIMIT] distinct
 * movies / series of an already-trending-ordered list. UNKNOWN-kind items
 * belong to neither list. Ranking order is the input order (TMDB trending
 * order), deduped by `imdbId ?: id`.
 */
object Top10Policy {
    const val LIMIT = 10

    fun movies(items: List<MediaItem>, limit: Int = LIMIT): List<MediaItem> =
        ranked(items.filter { it.kind == MediaKind.MOVIE }, limit)

    fun shows(items: List<MediaItem>, limit: Int = LIMIT): List<MediaItem> =
        ranked(items.filter { it.kind == MediaKind.SERIES }, limit)

    private fun ranked(items: List<MediaItem>, limit: Int): List<MediaItem> {
        if (limit <= 0 || items.isEmpty()) return emptyList()
        return items.distinctBy { it.imdbId?.takeIf { id -> id.isNotBlank() } ?: it.id }.take(limit)
    }
}

/**
 * Pure next-episode autoplay decision (default OFF — manual selection).
 * Direct playback in the player is only allowed with the opt-in enabled AND
 * a resolved/binge-prefetched option already on hand; every other case
 * falls back to manual stream selection and never blocks waiting for a
 * resolve.
 */
object AutoplayNextEpisodePolicy {
    enum class Action { PLAY_PREFETCHED, OPEN_MANUAL_SELECTION }

    fun decide(autoPlayEnabled: Boolean, hasPrefetchedOptions: Boolean): Action =
        if (autoPlayEnabled && hasPrefetchedOptions) Action.PLAY_PREFETCHED
        else Action.OPEN_MANUAL_SELECTION
}

/**
 * Pure pasted-URL classification and title derivation for
 * [FluxViewModel.openPastedStreamUrl]. Kept string-only (no android.net.Uri)
 * so it is unit-testable on the JVM.
 */
object PastedStream {
    private val videoExtensions = setOf(
        "mp4", "mkv", "webm", "mov", "m4v", "avi", "ts", "m2ts", "m3u8", "mpd", "flv", "wmv",
    )

    fun isMagnet(url: String): Boolean = url.trim().startsWith("magnet:", ignoreCase = true)

    fun isHttp(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
    }

    /** Host portion of an http(s) URL (no port/userinfo); "" for magnets and host-less input. */
    fun hostFor(url: String): String {
        val trimmed = url.trim()
        if (!isHttp(trimmed)) return ""
        val afterScheme = trimmed.substringAfter("://", "")
        return afterScheme.substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
            .substringBefore(':')
            .trim()
    }

    /** Hint mirroring other plays: resolvers prefer mpv for likely HEVC 10-bit files. */
    fun looksHevc10Bit(url: String): Boolean {
        val lower = url.lowercase()
        return listOf("hevc", "h265", "x265", "10bit", "10-bit").any { lower.contains(it) }
    }

    fun titleFor(url: String): String {
        val trimmed = url.trim()
        if (isMagnet(trimmed)) {
            return MagnetParser.parseMagnet(trimmed)?.displayName
                ?.takeIf { it.isNotBlank() } ?: "Pasted magnet"
        }
        val clean = trimmed.substringBefore('#').substringBefore('?')
        val afterHost = clean.substringAfter("://", clean).substringAfter('/', "")
        val tailRaw = afterHost.substringAfterLast('/')
        val decoded = runCatching { java.net.URLDecoder.decode(tailRaw, "UTF-8") }
            .getOrDefault(tailRaw)
            .trim()
        val withoutExt = decoded.substringBeforeLast('.', decoded).takeIf {
            decoded.substringAfterLast('.', "").lowercase() in videoExtensions
        } ?: decoded
        val tidy = withoutExt.replace('_', ' ').replace('-', ' ').trim()
        return tidy.ifBlank { hostFor(trimmed) }.ifBlank { "Pasted stream" }
    }
}

/**
 * Play-on-PC (LAN cast) decisions: which streams a PC browser can play at
 * all in v1. Browsers play MP4/WebM/MOV/M4V progressively and HLS via
 * MSE/native support; MKV/AVI/HEVC-10bit/torrent-loopback streams stay
 * phone-only until a transcode path exists.
 */
object LanCastPolicy {
    fun isBrowserPlayable(url: String, isHls: Boolean): Boolean {
        if (isHls) return true
        val path = url.trim().substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".mp4") || path.endsWith(".webm") ||
            path.endsWith(".mov") || path.endsWith(".m4v") || path.endsWith(".m3u8")
    }

    /** True when the stream's URL is an HLS manifest (flagged or by extension). */
    fun looksHls(url: String, isHls: Boolean): Boolean =
        isHls || url.trim().substringBefore('?').substringBefore('#').lowercase().endsWith(".m3u8")

    /** True when the PC browser cannot play this stream directly and the phone must transcode/remux it. */
    fun needsTranscode(url: String, isHls: Boolean): Boolean = !isBrowserPlayable(url, isHls)

    /**
     * Index into [languages] of the audio track to use: first language match
     * for [hint] (canonicalized like subtitle prefs, so "en" matches "eng"),
     * else the first track, or -1 when there are no audio tracks.
     */
    fun pickAudioIndex(languages: List<String?>, hint: String?): Int {
        if (languages.isEmpty()) return -1
        if (!hint.isNullOrBlank()) {
            val match = languages.indexOfFirst { SubtitleLanguagePreference.matches(it, hint) }
            if (match >= 0) return match
        }
        return 0
    }
}

// Play-on-PC has no quality-mode choice anymore: browser-playable streams
// are proxied as-is and everything else (10-bit/MKV/…) is transcoded on the
// phone automatically. The only persisted FluxStream setting is the default
// audio routing (see Prefs.lanCastAudioPhone).

// Phone-master mirror sync has no phone-side policy: PlayerScreen pushes
// its timeline to the server (/state) and the PC page applies seek/rate
// corrections itself (see LanCastPage).

/**
 * Rewrites an HLS playlist for the phone-hosted proxy: segment, key and map
 * URIs become local `/seg/{index}?t=…` references and their absolute URLs
 * (resolved against the playlist URL) are returned in encounter order, so
 * the server can proxy them by index. Non-URI lines pass through untouched.
 */
/** Result of [HlsPlaylistRewriter.rewrite]: rewritten text plus the two index spaces its references point into. */
data class HlsRewriteResult(
    val text: String,
    val playlistUrls: List<String>,
    val segmentUrls: List<String>,
)

object HlsPlaylistRewriter {
    private val URI_ATTR = Regex("""URI="([^"]+)"""")

    fun rewrite(
        playlistText: String,
        playlistUrl: String,
        token: String,
        uriPrefix: String = "/seg",
        segmentPrefix: String = uriPrefix,
        bareLinesArePlaylists: Boolean = false,
        playlistIndexOffset: Int = 0,
    ): HlsRewriteResult {
        val playlistUrls = mutableListOf<String>()
        val segmentUrls = mutableListOf<String>()
        fun segRef(absoluteUrl: String, isSegment: Boolean): String {
            val list = if (isSegment) segmentUrls else playlistUrls
            val idx = if (isSegment) list.size else playlistIndexOffset + list.size
            list += absoluteUrl
            val prefix = if (isSegment) segmentPrefix else uriPrefix
            return "$prefix/$idx?t=$token"
        }
        fun resolve(raw: String): String {
            val trimmed = raw.trim()
            return runCatching { java.net.URI(playlistUrl).resolve(trimmed).toString() }
                .getOrElse {
                    runCatching {
                        java.net.URI(playlistUrl).resolve(trimmed.replace(" ", "%20")).toString()
                    }.getOrDefault(trimmed)
                }
        }
        val outLines = playlistText.lineSequence().map { rawLine ->
            val line = rawLine.trimEnd('\r')
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("#") && line.contains("URI=\"") -> {
                    // Any tag carrying a URI (KEY/MAP/MEDIA renditions…):
                    // key/init bytes route to the segment space, rendition
                    // playlists to the nested-playlist space — mixing them
                    // up serves playlists where key bytes belong (or 404s).
                    val isSegment = trimmed.startsWith("#EXT-X-KEY") ||
                        trimmed.startsWith("#EXT-X-SESSION-KEY") ||
                        trimmed.startsWith("#EXT-X-MAP") ||
                        trimmed.startsWith("#EXT-X-PART") ||
                        trimmed.startsWith("#EXT-X-PRELOAD-HINT")
                    URI_ATTR.replace(line) { m ->
                        "URI=\"${segRef(resolve(m.groupValues[1]), isSegment)}\""
                    }
                }
                trimmed.startsWith("#") -> line
                else -> segRef(resolve(trimmed), isSegment = !bareLinesArePlaylists)
            }
        }
        return HlsRewriteResult(
            text = outLines.joinToString("\n"),
            playlistUrls = playlistUrls,
            segmentUrls = segmentUrls,
        )
    }
}
