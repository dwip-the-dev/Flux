package com.dwip.flux.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.Coil
import com.dwip.flux.BuildConfig
import com.dwip.flux.FluxApp
import com.dwip.flux.data.AdminAnnouncement
import com.dwip.flux.data.AdminAnnouncementNotifier
import com.dwip.flux.data.AppearanceConfig
import com.dwip.flux.data.GlassPreferences
import com.dwip.flux.data.GlassStyle
import com.dwip.flux.data.ArchiveOrgSource
import com.dwip.flux.data.ArtworkTintExtractor
import com.dwip.flux.data.ArtworkTintRoles
import com.dwip.flux.data.CastMember
import com.dwip.flux.data.CinemetaSource
import com.dwip.flux.data.CollectionsAndShuffle
import com.dwip.flux.data.EpisodeReleaseNotifier
import com.dwip.flux.data.FluxLanServer
import com.dwip.flux.data.HubUpdater
import com.dwip.flux.data.LanStream
import com.dwip.flux.data.LanCastKeepAliveService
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
import com.dwip.flux.data.FluxAniFamResolver
import com.dwip.flux.data.FluxCastleResolver
import com.dwip.flux.data.FluxMetadataEnricher
import com.dwip.flux.data.FluxMovieBoxResolver
import com.dwip.flux.data.FluxMxPlayerResolver
import com.dwip.flux.data.FluxPikaShowResolver
import com.dwip.flux.data.FluxServerCatalog
import com.dwip.flux.data.FluxStreamflixResolver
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
import com.dwip.flux.data.FrameXtvSource
import com.dwip.flux.data.CinejoySource
import com.dwip.flux.data.CinextmaSource
import com.dwip.flux.data.UniversalEmbedResolver
import com.dwip.flux.data.PersistedStreamRef
import com.dwip.flux.data.VidSrcMoonGetterSource
import com.dwip.flux.data.StreambertSource
import com.dwip.flux.data.YtsSource
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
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

/** Rows visible under [filter]; computed once when rows/filter change, not per read. */
internal fun homeVisibleRows(rows: List<CatalogRow>, filter: HomeFilter): List<CatalogRow> =
    when (filter) {
        HomeFilter.ALL -> rows
        else -> rows.filter { it.category == filter || (filter == HomeFilter.MOVIES && it.id.contains("movie", true)) }
    }

class FluxViewModel : ViewModel() {
    private val prefs = FluxApp.instance.prefs
    private val resolver = FluxApp.instance.resolver
    private val detailCache = object : LinkedHashMap<String, MediaDetail>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MediaDetail>?): Boolean = size > 64
    }
    private var streamFetchJob: Job? = null
    private var subtitleFetchJob: Job? = null
    private var introFetchJob: Job? = null
    private var playerSourceJob: Job? = null
    private var traktPollJob: Job? = null
    private var simklPollJob: Job? = null
    private var stremioLinkJob: Job? = null
    private var stremioLinkSeq = 0
    private var stremioSyncJob: Job? = null
    private var stremioSyncSeq = 0
    private val stremioSyncGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var debridVerifyJob: Job? = null
    private var previewJob: Job? = null
    // Sequence tokens for untracked preview/debrid-cloud fetches: a cancelled
    // resolve can still return (blocking HTTP ignores cancellation), so
    // completions compare against the token captured at launch.
    private var previewSeq = 0
    private var debridCloudSeq = 0
    private var bingePrefetchJob: Job? = null
    private var searchDebounceJob: Job? = null
    private var searchExecJob: Job? = null
    private var searchPaginationJob: Job? = null
    // Monotonic search generation: a cancelled-but-still-returning search
    // for the SAME query must not publish over a newer same-query search
    // (the query-equality check alone passes for both).
    @Volatile private var searchSeq = 0
    private var lastSearchedQuery: String? = null
    private var lastSearchedMode: SearchMode? = null
    // Tracked full-sync jobs (cancel-and-replace): overlapping Trakt/Simkl
    // syncs otherwise race their whole-library replaces and busy flags.
    private var traktSyncJob: Job? = null
    private var traktSyncSeq = 0
    private var simklSyncJob: Job? = null
    private var simklSyncSeq = 0
    private var enqueueJob: Job? = null
    private var enqueueSeq = 0
    private var debridStreamJob: Job? = null
    private var debridStreamSeq = 0
    private var manualStreamJob: Job? = null
    private var detailFetchJob: Job? = null
    private var detailEnrichJob: Job? = null
    private var personFetchJob: Job? = null
    private var homeLoadJob: Job? = null
    private var detailFetchSeq = 0
    private var playerSourceSeq = 0
    private var streamFetchSeq = 0
    private var resolveSeq = 0
    private var resolveJob: Job? = null
    private val syncGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    // Bumped on every profile switch: the startup snapshot and any reload
    // captured under the previous profile must not publish over the new
    // profile's state (their reads are scoped by the then-active profile).
    @Volatile private var profileGeneration = 0
    private var traktPollSeq = 0
    private var simklPollSeq = 0
    // Separate from syncGeneration (Trakt's): disconnecting Simkl must not
    // invalidate an in-flight Trakt sync (its drop path never clears
    // traktSyncBusy). Bumped on profile switch + Simkl disconnect.
    private val simklSyncGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var personFetchSeq = 0
    private var debridVerifySeq = 0
    private var customListSeq = 0
    @Volatile private var calendarSeq = 0
    // Serializes switchProfile IO reloads: Dispatchers.IO is pooled, so
    // two rapid switches could otherwise interleave their prefs reads
    // (mixed-profile snapshot, wrong final activeProfileId in prefs).
    // Also serializes enqueueLibraryPersist writes: generation check +
    // prefs write stay atomic w.r.t. a profile switch's prefs rewrite.
    private val profileReloadMutex = Mutex()
    // Optimistic library writes: seq assigned on the main thread at call
    // time (all enqueueLibraryPersist call sites are main-confined);
    // last-persisted seq per domain is only touched inside
    // profileReloadMutex, so an obsolete absolute candidate can be skipped.
    private var libraryPersistSeq = 0
    private val libraryPersistedSeq = mutableMapOf<String, Int>()
    // Serializes single-item remote writes (Trakt/Simkl watchlist, watched,
    // rating, scrobble). Jobs enter on the main dispatcher in call order
    // and Mutex waiters are FIFO, so writes reach the servers in tap/tick
    // order instead of racing (a slow add must not land after its remove).
    private val remoteWriteMutex = Mutex()
    private var prefetchedNextEpisode: PrefetchedEpisodeStream? = null
    // Explicit episode target from openHistoryOrNextUp: the async detail
    // completion must not overwrite it with the history-plan episode.
    private var detailTargetOverride: TargetEpisodePlan? = null
    private var lastPrefetchRequestedKey: String? = null
    private var lastFailoverAtMs = 0L
    private var lastFailoverKey: String? = null
    private var lastKnownDurationMs = 0L
    // Throttle for savePlaybackProgress: the player polls ~every 500ms, and an
    // unguarded call scrobbled (2 HTTP calls) + rewrote prefs on every tick.
    private var lastProgressPersistMs: Long = 0L
    private var lastProgressKey: String = ""
    // Separate 30s throttle for the history-persist block in
    // savePlaybackProgress: the completion zone (>=80%) is exempt from the
    // throttle above, which made every 500ms poll tick re-parse/serialize
    // the whole history JSON on the main thread until the episode ended.
    private var lastHistoryPersistMs: Long = 0L
    private var lastHistoryPersistKey: String = ""
    private var lastAdvanceKey: String = ""
    private val failedFailoverKeys = mutableSetOf<String>()

    val downloadsFlow = DownloadService.downloadsFlow

    // Calendar tab data: airing refs for followed/sub­scribed series + the
    // resolved items keyed by series key (LibraryScreen.CalendarAgendaTab).
    var calendarRefs by mutableStateOf<List<com.dwip.flux.data.AiringRef>>(emptyList())
        private set

    var calendarItems by mutableStateOf<Map<String, MediaItem>>(emptyMap())
        private set

    private var lastCalendarRefreshMs: Long = 0L

    fun refreshCalendarRefs(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && lastCalendarRefreshMs > 0L &&
            now - lastCalendarRefreshMs < 30L * 60L * 1000L && calendarRefs.isNotEmpty()
        ) {
            return
        }
        lastCalendarRefreshMs = now
        val mySeq = ++calendarSeq
        viewModelScope.launch {
            // Watchlist/history JSON parses on the main dispatcher froze
            // the Library tab open; read on IO. runCatching below swallows
            // CancellationException, so check activity + seq explicitly:
            // a cancelled/superseded refresh (newer tab visit, profile
            // switch) must not keep fetching or publish stale refs.
            val series = withContext(Dispatchers.IO) {
                EpisodeReleaseNotifier.seriesCandidates(
                    baseItems = prefs.getWatchlist() + prefs.getHistory().map { it.item },
                    subscribedKeys = prefs.subscribedSeriesKeys,
                )
            }
            val refs = mutableListOf<com.dwip.flux.data.AiringRef>()
            val items = mutableMapOf<String, MediaItem>()
            for (seriesItem in series) {
                ensureActive()
                if (mySeq != calendarSeq) return@launch
                val key = seriesItem.imdbId?.takeIf { it.isNotBlank() } ?: seriesItem.id
                val detail = try {
                    CinemetaSource.detail(seriesItem)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    null
                } ?: continue
                refs += EpisodeReleaseNotifier.refsFromEpisodes(key, seriesItem.title, detail.episodes)
                items[key] = seriesItem
            }
            if (mySeq != calendarSeq) return@launch
            calendarRefs = refs
            calendarItems = items
        }
    }

    var watchedIds by mutableStateOf<Set<String>>(emptySet())
        private set

    var watchedEpisodes by mutableStateOf<Map<String, Set<String>>>(emptyMap())
        private set

    var userRatings by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    var cloudStreamPlugins by mutableStateOf<List<CloudStreamPluginConfig>>(emptyList())
        private set

    var cloudStreamEnabled by mutableStateOf(true)
        private set

    var traktClientId by mutableStateOf("")
        private set

    var traktClientSecret by mutableStateOf("")
        private set

    var traktUsername by mutableStateOf("")
        private set

    var traktConnected by mutableStateOf(false)
        private set

    var traktDeviceCode by mutableStateOf<TraktDeviceCode?>(null)
        private set

    var traktSyncBusy by mutableStateOf(false)
        private set

    var traktStatusMessage by mutableStateOf<String?>(null)
        private set

    var simklClientId by mutableStateOf("")
        private set

    var simklConnected by mutableStateOf(false)
        private set

    var simklPinCode by mutableStateOf<SimklPinCode?>(null)
        private set

    var simklSyncBusy by mutableStateOf(false)
        private set

    var simklStatusMessage by mutableStateOf<String?>(null)
        private set

    var stremioCoreConnected by mutableStateOf(prefs.isStremioCoreConnected)
        private set

    /** Stored Stremio account email for display (read-through; prefs is the source of truth). */
    val stremioCoreEmail: String
        get() = prefs.stremioCoreEmail

    var stremioCoreBusy by mutableStateOf(false)
        private set

    var stremioCoreMessage by mutableStateOf<String?>(null)

    var stremioLinkBusy by mutableStateOf(false)
        private set

    var stremioLinkCode by mutableStateOf<String?>(null)
        private set

    var debridVerifyBusy by mutableStateOf(false)
        private set

    var debridVerifyMessage by mutableStateOf<String?>(null)
        private set

    var anilistConnected by mutableStateOf(prefs.isAniListConnected)
        private set

    var anilistMessage by mutableStateOf<String?>(null)
        private set

    var customLists by mutableStateOf<List<CustomListConfig>>(emptyList())
        private set

    var customListRows by mutableStateOf<List<CustomListRow>>(emptyList())
        private set

    var debridCloudFiles by mutableStateOf<List<DebridCloudFile>>(emptyList())
        private set

    var debridCloudLoading by mutableStateOf(false)
        private set

    var debridCloudError by mutableStateOf<String?>(null)
        private set

    val hasDebridCloudBrowser: Boolean
        get() = realDebridKey.isNotBlank() || torBoxKey.isNotBlank() || allDebridKey.isNotBlank()

    var downloadConfig by mutableStateOf(DownloadConfig())
        private set

    var profiles by mutableStateOf<List<HouseholdProfile>>(emptyList())
        private set

    var activeProfile by mutableStateOf(HouseholdProfile(id = "main", name = "Main"))
        private set

    var profileSwitcherOpen by mutableStateOf(false)
        private set

    /**
     * Profile id currently awaiting PIN entry, or null when no profile gate
     * is pending. Set when switching to (or launching with) a PIN-protected
     * profile; cleared by a successful [verifyProfilePin].
     */
    var lockedProfileKey by mutableStateOf<String?>(null)
        private set

    /** True when the current profile gate is satisfied for this session (verified, or no PIN applies). */
    var pinVerifiedForSession by mutableStateOf(false)
        private set

    /** Latest PIN set/verify/lockout feedback for the PIN entry UI; null when there is nothing to show. */
    var profilePinMessage by mutableStateOf<String?>(null)
        private set

    /** Profile ids that currently have a PIN verifier stored (drives lock badges). */
    var pinProtectedProfileIds by mutableStateOf<Set<String>>(emptySet())
        private set

    var requirePinOnLaunch by mutableStateOf(false)
        private set

    var lockSettingsWithPin by mutableStateOf(false)
        private set

    /** True while Settings must re-enter the active profile's PIN (see [verifySettingsPin]). */
    var settingsPinLocked by mutableStateOf(false)
        private set

    // In-memory PIN attempt/lockout state per profile id, plus the profile
    // whose PIN was actually entered this session (drives the settings gate:
    // merely launching with no gate pending does not count as verified).
    private val pinAttempts = mutableMapOf<String, PinAttemptState>()
    private var pinEnteredProfileId: String? = null

    var personState by mutableStateOf(PersonUiState())
        private set

    var tmdbApiKey by mutableStateOf("")
        private set

    var sourceToggles by mutableStateOf(
        mapOf(
            "archive" to prefs.archiveSourceEnabled,
            "tmdb" to prefs.tmdbSourceEnabled,
            "yts" to prefs.ytsSourceEnabled,
            "knaben" to prefs.knabenSourceEnabled,
            "streambert" to prefs.streambertSourceEnabled,
            "cinextma" to prefs.cinextmaSourceEnabled,
            "cinepro" to prefs.cineproSourceEnabled,
            "vidsrc" to prefs.vidsrcMoonGetterEnabled,
            "framextv" to prefs.framextvSourceEnabled,
            "cinejoy" to prefs.cinejoySourceEnabled,
            "episode_notifs" to prefs.episodeReleaseNotificationsEnabled,
            "app_updates" to prefs.appUpdateEnabled,
            "app_beta" to (prefs.appUpdateChannel == "beta"),
        )
    )
        private set

    // Parsed inside the startup snapshot on Dispatchers.IO (see init);
    // Settings corrects itself within a frame or two of publishing.
    var genericSites by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set

    // Local torrent index (user-added magnets / .torrent files). Prefs has no
    // local-torrents slot and must not be edited here, so this persists in its
    // own SharedPreferences file ("flux_local_torrents", key "entries_v1") via
    // LocalTorrentIndex.serialize/deserialize. Backup note: that separate file
    // is not covered by the main prefs backup exclusions; acceptable because
    // entries hold only magnets/hashes/names, no secrets.
    var localTorrents by mutableStateOf<List<LocalTorrentEntry>>(emptyList())
        private set

    var auddApiToken by mutableStateOf("")

    /** First-time hint for the AI subtitle auto-sync row; persisted via [markAiSubtitleHintSeen]. */
    var aiSubtitleHintSeen by mutableStateOf(prefs.aiSubtitleHintSeen)
        private set

    // Continue Watching resume: the exact stream last played for the entry
    // the user tapped, consumed by the next fetchStreamsForDetail for that
    // item+episode (see openHistoryOrNextUp / fetchStreamsForDetail).
    private var pendingResumeStream: PersistedStreamRef? = null
    private var pendingResumeItemKey: String? = null
    private var pendingResumeSeason: Int? = null
    private var pendingResumeEpisode: Int? = null

    // Profile generation that launched the live session; progress saves only
    // stamp the last-stream ref when they still belong to that generation
    // (a profile switch mid-playback must not stamp profile A's stream into
    // profile B's history).
    private var playbackProfileGeneration: Int = -1

    var watchedRecords by mutableStateOf<List<WatchedMediaRecord>>(emptyList())
        private set

    var hasCompletedOnboarding by mutableStateOf(true)
        private set

    /**
     * Whether the intro overlay already played in a previous launch
     * (persisted as [com.dwip.flux.data.Prefs.seenIntro]). Loaded
     * synchronously at init so MainActivity can seed its showIntro state
     * from this on the very first frame; [markIntroSeen] persists it.
     */
    var introAlreadySeen by mutableStateOf(false)
        private set

    /**
     * True once the async StartupSnapshot has been published. MainActivity
     * holds the intro/onboarding until this flips when a launch PIN is
     * required, so a PIN-locked launch cannot flash ungated UI (or play
     * the intro over the PIN gate) while the bulk prefs parse is in flight.
     */
    var startupSnapshotReady by mutableStateOf(false)
        private set

    fun markIntroSeen() {
        introAlreadySeen = true
        prefs.seenIntro = true
    }

    /** Whether the one-shot first-launch notification-permission prompt was shown. */
    var notificationPermissionAsked by mutableStateOf(prefs.notificationPermissionAsked)
        private set

    fun markNotificationPermissionAsked() {
        prefs.notificationPermissionAsked = true
        notificationPermissionAsked = true
    }

    var traktWebAuthOpen by mutableStateOf(false)

    private var pendingTraktOAuthState: String? = null

    /** Sources whose detail() returns playable files directly (no addon search needed). */
    private val directFileSources = setOf(
        SourceId.HDHUB4U,
        SourceId.FOURKHDHUB,
        SourceId.YTS,
        SourceId.KNABEN,
    )

    var appUpdateEnabled by mutableStateOf(prefs.appUpdateEnabled)
        private set

    var appUpdateChannel by mutableStateOf(prefs.appUpdateChannel)
        private set

    var appUpdateAvailable by mutableStateOf<AppRelease?>(null)
        private set

    /** True when the currently available update is the one the user dismissed with "Later". */
    val appUpdateDismissed: Boolean
        get() = appUpdateAvailable?.let { isAppUpdateDismissed(it.versionName) } ?: false

    private var pendingInstallAfterPermission = false

    var appUpdateChecking by mutableStateOf(false)
        private set

    var appUpdateMessage by mutableStateOf<String?>(null)
        private set

    var showUpdatePopup by mutableStateOf(false)
        private set

    var updateDownloadProgress by mutableStateOf<Float?>(null)
        private set

    var updateDownloadError by mutableStateOf<String?>(null)
        private set

    /**
     * Admin broadcast from fluxStream/announcement.json (published by the
     * announce workflow). null until a check lands or when the current id was
     * already dismissed. [adminAnnouncementForced] is true when the notice
     * declares a minimumVersion newer than the installed build.
     */
    var adminAnnouncement by mutableStateOf<AdminAnnouncement?>(null)
        private set

    var adminAnnouncementForced by mutableStateOf(false)
        private set

    private var announcementJob: Job? = null
    private var announcementSeq = 0

    private var downloadedUpdateFile: File? = null
    private var updateDownloadJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateCheckSeq = 0
    private var updateDownloadSeq = 0
    private var downloadedUpdateVersion: String? = null

    var requestedLibraryTab by mutableStateOf<Int?>(null)
        private set

    // loading=true from the start: the cached home rows now publish
    // asynchronously from Dispatchers.IO (see init), so the first frame
    // shows the loading state instead of the empty-catalogs placeholder.
    var homeState by mutableStateOf(HomeUiState(loading = true))
        private set

    /** Top-10 trending movies/shows (TMDB trending, see [Top10Policy]); empty until the first home load. */
    var top10Movies by mutableStateOf<List<MediaItem>>(emptyList())
        private set

    var top10Shows by mutableStateOf<List<MediaItem>>(emptyList())
        private set

    private var top10Seq = 0

    /** Artwork-derived tint for the settled Home hero page (see [refreshHeroTint]); null = default theme. */
    var heroTint by mutableStateOf<ArtworkTintRoles?>(null)
        private set

    /** Artwork-derived tint for the currently open Detail backdrop; null = default theme. */
    var detailTint by mutableStateOf<ArtworkTintRoles?>(null)
        private set

    // Sequence tokens: a stale extraction (hero swiped past / detail replaced
    // or closed) must not publish over the tint for the artwork now on screen.
    private var heroTintSeq = 0
    private var detailTintSeq = 0

    var searchState by mutableStateOf(SearchUiState())
        private set

    var detailState by mutableStateOf(DetailUiState())
        private set

    var playerSession by mutableStateOf<PlayerSession?>(null)
        private set

    /** Active WebView embed-player session, or null when not embedding. */
    var embedSession by mutableStateOf<EmbedSession?>(null)
        private set

    var watchlist by mutableStateOf<List<MediaItem>>(emptyList())
        private set

    var history by mutableStateOf<List<HistoryEntry>>(emptyList())
        private set

    /** Mixed-type favourite pins (ITEM/PERSON/QUERY), distinct from the watchlist. */
    var favorites by mutableStateOf<List<FavoritePin>>(emptyList())
        private set

    /** Item keys removed from Continue Watching (history entries themselves are kept). */
    var dismissedContinueWatchingKeys by mutableStateOf<Set<String>>(emptySet())
        private set

    /**
     * Continue Watching derivation: [history] minus dismissed items. Home
     * shows this list (history stays visible in Library), so removing an
     * item here never deletes its history entry.
     */
    val continueWatching: List<HistoryEntry>
        get() = ContinueWatchingPolicy.visible(history, dismissedContinueWatchingKeys)

    var addons by mutableStateOf<List<StremioAddonConfig>>(emptyList())
        private set

    var nuvioPlugins by mutableStateOf<List<NuvioPluginConfig>>(emptyList())
        private set

    var nuvioPluginsEnabled by mutableStateOf(true)
        private set

    var nuvioGroupByRepo by mutableStateOf(false)
        private set

    var addonInstallState by mutableStateOf(AddonInstallState())
        private set

    var torrServeUrl by mutableStateOf("")
        private set

    var realDebridKey by mutableStateOf("")
        private set

    var torBoxKey by mutableStateOf("")
        private set

    var allDebridKey by mutableStateOf("")
        private set

    var premiumizeKey by mutableStateOf("")
        private set

    var subdlApiKey by mutableStateOf("")
        private set

    var hdhubOverride by mutableStateOf("")
        private set

    var fourKOverride by mutableStateOf("")
        private set

    var ytsOverride by mutableStateOf("")
        private set

    var providerUrls by mutableStateOf(ProviderUrlOverrides())
        private set

    var knabenOverride by mutableStateOf("")
        private set

    var framextvOverride by mutableStateOf("")
        private set

    var cinejoyOverride by mutableStateOf("")
        private set

    var autoPlayBest by mutableStateOf(true)
        private set

    /** Opt-in autoplay-next-episode (default OFF: manual selection by default). */
    var autoPlayNextEpisode by mutableStateOf(false)
        private set

    /** Preferred source labels, sorted for stable display; empty = no boost. */
    var preferredSourceLabels by mutableStateOf<List<String>>(emptyList())
        private set

    var preferredSubtitleLanguage by mutableStateOf("en")
        private set

    /** Global default language (blank = auto); top priority for audio+subtitle choice. */
    var defaultLanguage by mutableStateOf("")
        private set

    /** Persisted "set as default for all videos" player defaults; null = none saved. */
    var playerDefaults by mutableStateOf<PlayerDefaults?>(null)
        private set

    private var playFromBeginningOnce = false

    var streamIncludeText by mutableStateOf("")
        private set

    var streamExcludeText by mutableStateOf("")
        private set

    var safeModeEnabled by mutableStateOf(false)
        private set

    var subscribedSeriesKeys by mutableStateOf<Set<String>>(emptySet())
        private set

    /** User-defined smart playlists (profile-scoped Prefs storage; no UI yet). */
    var smartPlaylists by mutableStateOf<List<SmartPlaylist>>(emptyList())
        private set

    /** Series keys with shuffle-play enabled (see [CollectionsAndShuffle]); profile-scoped. */
    var shuffleSeriesKeys by mutableStateOf<Set<String>>(emptySet())
        private set

    var subscribedSeries by mutableStateOf<List<MediaItem>>(emptyList())
        private set

    // Items remembered at subscribe time (and seeded from watchlist/history/
    // records) so persisted keys can materialize into subscribedSeries;
    // keys without a cached item still drive EpisodeReleaseNotifier via stubs.
    private val subscribedItemCache = mutableMapOf<String, MediaItem>()

    var engineMode by mutableStateOf(PlaybackEngineMode.AUTO)
        private set

    var themePreset by mutableStateOf(FluxThemePreset.ARCTIC_BLUE)
        private set

    /** Appearance / liquid-glass config (Settings → Appearance). */
    var appearanceConfig by mutableStateOf(AppearanceConfig())
        private set

    /** Effective glass style for this device after capability fallbacks. */
    val effectiveGlassStyle: GlassStyle
        get() = GlassPreferences.effectiveStyle(appearanceConfig, FluxApp.instance)

    val supportsLiquidGlass: Boolean
        get() = GlassPreferences.supportsLiquidGlass(FluxApp.instance)

    val supportsBlurGlass: Boolean
        get() = GlassPreferences.supportsBlur(FluxApp.instance)

    val lowRamForLiquidGlass: Boolean
        get() = GlassPreferences.isLowRamForLiquidGlass(FluxApp.instance)

    var subtitleStyle by mutableStateOf(SubtitleStyleConfig())

    var playerAudioConfig by mutableStateOf(PlayerAudioConfig.DEFAULT)
        private set

    var diagnosticState by mutableStateOf(DiagnosticState())
        private set

    var deepLinkBanner by mutableStateOf<String?>(null)
        private set

    var pendingDeepLinkInstall by mutableStateOf<DeepLinkInstallRequest?>(null)
        private set

    var pendingWebSetupTransfer by mutableStateOf<WebSetupTransferRequest?>(null)
        private set

    var requestedSettingsDest by mutableStateOf<SettingsDestination?>(null)
        private set

    var requestSwitchToSettings by mutableStateOf(false)
        private set

    /** Bulk JSON-backed prefs reads performed off the main thread at startup. */
    private data class StartupSnapshot(
        val watchlist: List<MediaItem>,
        val history: List<HistoryEntry>,
        val favorites: List<FavoritePin>,
        val addons: List<StremioAddonConfig>,
        val nuvioPlugins: List<NuvioPluginConfig>,
        val watchedEpisodes: Map<String, Set<String>>,
        val watchedRecords: List<WatchedMediaRecord>,
        val userRatings: Map<String, Int>,
        val cloudStreamPlugins: List<CloudStreamPluginConfig>,
        val customLists: List<CustomListConfig>,
        val smartPlaylists: List<SmartPlaylist>,
        val localTorrents: List<LocalTorrentEntry>,
        val profiles: List<HouseholdProfile>,
        val cachedHome: com.dwip.flux.data.Prefs.CachedHome?,
        val genericSites: List<Pair<String, String>>,
        val shuffleSeriesKeys: Set<String>,
    )

    /** Profile-scoped reload read on IO by [switchProfile], published atomically. */
    private data class ProfileReloadData(
        val switched: HouseholdProfile,
        val profiles: List<HouseholdProfile>,
        val watchedIds: Set<String>,
        val watchedEpisodes: Map<String, Set<String>>,
        val watchedRecords: List<WatchedMediaRecord>,
        val userRatings: Map<String, Int>,
        val watchlist: List<MediaItem>,
        val history: List<HistoryEntry>,
        val favorites: List<FavoritePin>,
        val dismissedContinueWatchingKeys: Set<String>,
        val subscribedSeriesKeys: Set<String>,
        val smartPlaylists: List<SmartPlaylist>,
        val shuffleSeriesKeys: Set<String>,
        val customLists: List<CustomListConfig>,
        val traktClientId: String,
        val traktClientSecret: String,
        val traktUsername: String,
        val traktConnected: Boolean,
        val simklClientId: String,
        val simklConnected: Boolean,
    )

    init {
        // Cheap scalar/set reads stay synchronous so login, onboarding and
        // intro state are correct on the first frame. The bulk JSON-backed
        // reads below are parsed on Dispatchers.IO and published in one
        // batch (homeState starts loading=true so no empty-state flash).
        dismissedContinueWatchingKeys = prefs.dismissedContinueWatchingKeys
        nuvioPluginsEnabled = prefs.nuvioPluginsEnabled
        nuvioGroupByRepo = prefs.nuvioGroupByRepo
        torrServeUrl = prefs.torrServeUrl
        realDebridKey = prefs.realDebridKey
        torBoxKey = prefs.torBoxKey
        allDebridKey = prefs.allDebridKey
        premiumizeKey = prefs.premiumizeKey
        subdlApiKey = prefs.subdlApiKey
        hdhubOverride = prefs.hdhubBaseUrl
        fourKOverride = prefs.fourKBaseUrl
        ytsOverride = prefs.ytsBaseUrl
        knabenOverride = prefs.knabenBaseUrl
        framextvOverride = prefs.framextvBaseUrl
        cinejoyOverride = prefs.cinejoyBaseUrl
        providerUrls = ProviderUrlOverrides(
            moviebox = prefs.movieboxBaseUrl, castle = prefs.castleBaseUrl,
            anifam = prefs.anifamBaseUrl, pikashow = prefs.pikashowBaseUrl,
            mxplayer = prefs.mxplayerBaseUrl, embedServers = prefs.embedServersUrl,
        )
        autoPlayBest = prefs.autoPlayBest
        autoPlayNextEpisode = prefs.autoPlayNextEpisode
        preferredSourceLabels = prefs.preferredSourceLabels.sorted()
        preferredSubtitleLanguage = prefs.preferredSubtitleLanguage
        defaultLanguage = prefs.defaultLanguage
        loadPlayerDefaults()
        streamIncludeText = prefs.streamIncludeText
        streamExcludeText = prefs.streamExcludeText
        safeModeEnabled = prefs.safeModeEnabled
        subscribedSeriesKeys = prefs.subscribedSeriesKeys
        // shuffleSeriesKeys (JSON parse) publishes with the snapshot below.
        engineMode = prefs.engineMode
        themePreset = prefs.themePreset
        appearanceConfig = prefs.appearanceConfig
        subtitleStyle = prefs.subtitleStyle
        playerAudioConfig = prefs.playerAudioConfig
        watchedIds = prefs.getWatchedIds()
        cloudStreamEnabled = prefs.cloudStreamEnabled
        traktClientId = prefs.traktClientId
        traktClientSecret = prefs.traktClientSecret
        traktUsername = prefs.traktUsername
        traktConnected = prefs.isTraktConnected
        simklClientId = prefs.simklClientId
        simklConnected = prefs.isSimklConnected
        requirePinOnLaunch = prefs.requirePinOnLaunch
        lockSettingsWithPin = prefs.lockSettingsWithPin
        hasCompletedOnboarding = prefs.hasCompletedOnboarding
        introAlreadySeen = prefs.seenIntro
        // Early launch PIN lock from cheap scalar reads only (active profile
        // id + PIN verifier presence): the profiles list itself is part of
        // the async snapshot below, but the gate must be visible from the
        // first frame so ungated content never flashes on a PIN launch.
        // The snapshot publish re-checks (incl. legacy-PIN migration and a
        // PIN entered in the meantime) before keeping it locked.
        if (requirePinOnLaunch && prefs.hasProfilePin(prefs.activeProfileId)) {
            lockedProfileKey = prefs.activeProfileId
            pinVerifiedForSession = false
        }
        tmdbApiKey = prefs.tmdbApiKey
        auddApiToken = prefs.auddApiToken
        downloadConfig = prefs.downloadConfig

        // Warm the codec-capability lazy off the main thread: its first
        // touch enumerates every MediaCodecList decoder, which otherwise
        // ran synchronously inside fetchStreamsForDetail/resolveAndPlay
        // (and DetailScreen composition) on the first stream-sheet open.
        viewModelScope.launch(Dispatchers.Default) {
            runCatching { DeviceCapabilities.current }
        }
        // Browser-hub auto-update: every launch, check the repo's
        // fluxStream/ manifest; if the hub UI changed, swap the files in
        // and restart the cast server (when running) so it's served now.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { HubUpdater.checkAndUpdate(FluxApp.instance.cacheDir) }
                .onSuccess { updated ->
                    if (updated) {
                        withContext(Dispatchers.Main) { restartLanCastForHubUpdate() }
                    }
                }
        }
        val startupProfileGeneration = profileGeneration
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                StartupSnapshot(
                    watchlist = prefs.getWatchlist(),
                    history = prefs.getHistory(),
                    favorites = prefs.getFavoritePins(),
                    addons = prefs.getAddons(),
                    nuvioPlugins = prefs.getNuvioPlugins(),
                    watchedEpisodes = prefs.getWatchedEpisodes(),
                    watchedRecords = prefs.getWatchedRecords(),
                    userRatings = prefs.getUserRatings(),
                    cloudStreamPlugins = prefs.getCloudStreamPlugins(),
                    customLists = prefs.getCustomLists(),
                    smartPlaylists = prefs.getSmartPlaylists(),
                    localTorrents = loadLocalTorrents(),
                    // Legacy plaintext PINs (HouseholdProfile.pinCode) are migrated to
                    // salted-hash storage and cleared from the profiles JSON; Kids /
                    // parental fields are preserved (the old init stripped them on
                    // every launch, silently disabling kids filtering). Running this
                    // on IO also moves its saveProfiles write off the main thread.
                    profiles = sanitizeProfilesWithLegacyPinMigration(prefs.getProfiles()),
                    cachedHome = prefs.getHomeCache(),
                    genericSites = parseGenericSitesJson(prefs.genericSitesJson),
                    shuffleSeriesKeys = prefs.shuffleSeriesKeys,
                )
            }
            // A profile switch during the IO parse already published its
            // own (new-profile) reload; this snapshot was read under the
            // old profile's keys and must not stomp it. The switch path
            // owns PIN/home state from here; only release the PIN hold.
            if (startupProfileGeneration != profileGeneration) {
                startupSnapshotReady = true
                return@launch
            }
            // Publish on the main dispatcher (viewModelScope default).
            watchlist = snapshot.watchlist
            history = snapshot.history
            favorites = snapshot.favorites
            addons = snapshot.addons
            nuvioPlugins = snapshot.nuvioPlugins
            watchedEpisodes = snapshot.watchedEpisodes
            // Single read: migrateLocalHistoryToWatchedRecords() below keeps
            // this state in sync when it persists migrated records.
            watchedRecords = snapshot.watchedRecords
            migrateLocalHistoryToWatchedRecords()
            userRatings = snapshot.userRatings
            cloudStreamPlugins = snapshot.cloudStreamPlugins
            customLists = snapshot.customLists
            smartPlaylists = snapshot.smartPlaylists
            localTorrents = snapshot.localTorrents
            genericSites = seedPrebuiltGenericSites(snapshot.genericSites)
            shuffleSeriesKeys = snapshot.shuffleSeriesKeys
            profiles = snapshot.profiles
            activeProfile = profiles.firstOrNull { it.id == prefs.activeProfileId } ?: profiles.first()
            refreshPinProtectedIds()
            val activeHasPin = activeProfile.id in pinProtectedProfileIds
            // A PIN entered against the early (pre-snapshot) lock above must
            // not be re-locked by this publish.
            val pinAlreadyEntered = pinEnteredProfileId == activeProfile.id
            settingsPinLocked = lockSettingsWithPin && activeHasPin && !pinAlreadyEntered
            if (requirePinOnLaunch && activeHasPin && !pinAlreadyEntered) {
                lockedProfileKey = activeProfile.id
                pinVerifiedForSession = false
            } else {
                pinVerifiedForSession = true
            }
            refreshSubscribedSeries()

            val cached = snapshot.cachedHome
            if (cached != null) {
                // Cached rows were filtered through the profile active when
                // they were fetched; re-filter through the current profile
                // so a since-tightened kids/blocked-addon setting cannot
                // flash disallowed rows before the silent reload lands.
                val cachedBlocked = activeProfile.blockedAddonIds.toSet()
                homeState = HomeUiState(
                    heroItems = cached.hero.filter {
                        Util.isAllowedForProfile(it, activeProfile, cachedBlocked)
                    },
                    rows = cached.rows.mapNotNull { r ->
                        val items = r.items.filter {
                            Util.isAllowedForProfile(it, activeProfile, cachedBlocked)
                        }
                        if (items.isEmpty()) null
                        else CatalogRow(
                            id = r.id,
                            title = r.title,
                            subtitle = r.subtitle,
                            items = items,
                            category = runCatching { HomeFilter.valueOf(r.category) }.getOrDefault(HomeFilter.ALL),
                        )
                    },
                    loading = false,
                )
                loadHome(silent = true)
            } else {
                loadHome(silent = false)
            }
            startupSnapshotReady = true

            // Post-first-frame syncs: none is on a login-critical path (each
            // reads its tokens straight from prefs, and the explicit connect
            // flows call them directly), so deferring ~600ms keeps their
            // network/parsing off the startup frame.
            viewModelScope.launch {
                delay(600L)
                if (prefs.isTraktConnected) {
                    syncTraktFull(silent = true)
                } else if (prefs.isSimklConnected) {
                    syncSimklFull(silent = true)
                }
                if (prefs.isStremioCoreConnected) {
                    syncStremioFull(silent = true)
                }
                if (customLists.isNotEmpty()) {
                    refreshCustomLists()
                }
            }
        }
    }

    override fun onCleared() {
        lanPollJob?.cancel()
        lanStartJob?.cancel()
        try {
            Thread {
                runCatching { lanServer.stop() }
                runCatching { TorrentStreamEngine.stop() }
            }.apply { isDaemon = true }.start()
        } catch (_: Throwable) {
            runCatching { lanServer.stop() }
            TorrentStreamEngine.stop()
        }
        super.onCleared()
    }

    fun setHomeFilter(filter: HomeFilter) {
        homeState = homeState.copy(
            filter = filter,
            visibleRows = homeVisibleRows(homeState.rows, filter),
        )
    }

    fun hardRefreshHome() {
        homeLoadJob?.cancel()
        top10Seq++
        top10Movies = emptyList()
        top10Shows = emptyList()
        detailCache.clear()
        Hdhub4uSource.clearCache()
        FourKhdhubSource.clearCache()
        YtsSource.clearCache()
        FluxMovieBoxResolver.clearCaches()
        FluxCastleResolver.clearCaches()
        FluxStreamflixResolver.clearCaches()
        StreambertSource.clearIdCache()
        FluxMetadataEnricher.clearCache()
        StremioAddonClient.clearCache()
        ArtworkTintExtractor.clearCache()
        heroTint = null
        prefs.clearHomeCache()
        runCatching { Coil.imageLoader(FluxApp.instance).memoryCache?.clear() }
        customListRows = emptyList()
        // Clear cached UI rows right away so the user sees a real hard reload
        // instead of stale cached cards while fresh data downloads.
        homeState = HomeUiState(filter = homeState.filter, loading = true, error = null)
        loadHome(silent = false, hardRefresh = true)
        refreshSubscribedSeries()
        refreshCustomLists(hardRefresh = true)
        if (prefs.isTraktConnected) {
            syncTraktFull(silent = true)
        } else if (prefs.isSimklConnected) {
            syncSimklFull(silent = true)
        }
        if (prefs.isStremioCoreConnected) {
            syncStremioFull(silent = true)
        }
    }

    fun loadHome(silent: Boolean = false, hardRefresh: Boolean = false) {
        // Supersede any in-flight load (e.g. profile switch): the cancelled
        // load must not publish its rows/cache over the newer load's.
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch {
            homeState = homeState.copy(
                loading = true,
                error = if (silent && homeState.rows.isNotEmpty()) null else homeState.error,
            )
            try {
                if (hardRefresh) {
                    withContext(Dispatchers.IO) {
                        @OptIn(coil.annotation.ExperimentalCoilApi::class)
                        runCatching { Coil.imageLoader(FluxApp.instance).diskCache?.clear() }
                    }
                }
                val curProfile = activeProfile
                val blockedSet = curProfile.blockedAddonIds.toSet()
                val enabledAddons = addons.filter { it.enabled && it.id !in blockedSet }
                val fetchContext = if (hardRefresh) Http.NoCacheContext else EmptyCoroutineContext
                val (allRows, tmdb) = withContext(fetchContext) {
                    val addonTasks = enabledAddons.flatMap { addon ->
                        addon.catalogs
                            .filterNot { it.id.contains("search", true) || it.id == "kitsu-anime-list" }
                            .take(3)
                            .map { cat ->
                                async {
                                    val rawList = runCatching { StremioAddonClient.fetchCatalog(addon, cat) }.getOrDefault(emptyList())
                                    val list = rawList.filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                                    if (list.isEmpty()) null
                                    else {
                                        val filter = when {
                                            cat.type.equals("anime", true) || addon.id.contains("kitsu", true) -> HomeFilter.ANIME
                                            addon.id.contains("streaming", true) || addon.id.contains("netflix", true) -> HomeFilter.STREAMING
                                            cat.type.equals("series", true) -> HomeFilter.SERIES
                                            else -> HomeFilter.MOVIES
                                        }
                                        CatalogRow(
                                            id = "${addon.id}:${cat.type}:${cat.id}",
                                            title = cat.name,
                                            subtitle = addon.name,
                                            items = list.take(25),
                                            category = filter,
                                        )
                                    }
                                }
                            }
                    }
                    val hdhubDeferred = async {
                        if (curProfile.isKids && "idx_hdhub" in blockedSet) emptyList()
                        else runCatching { Hdhub4uSource.home() }.getOrDefault(emptyList()).filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                    }
                    val fourkDeferred = async {
                        if (curProfile.isKids && "idx_4khd" in blockedSet) emptyList()
                        else runCatching { FourKhdhubSource.home() }.getOrDefault(emptyList()).filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                    }
                    val archiveDeferred = async {
                        if (!prefs.archiveSourceEnabled) emptyList()
                        else runCatching { ArchiveOrgSource.home() }.getOrDefault(emptyList()).filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                    }
                    val tmdbDeferred = async {
                        if (!(prefs.tmdbSourceEnabled && prefs.tmdbApiKey.isNotBlank())) emptyList()
                        else runCatching { TmdbSource.home() }.getOrDefault(emptyList()).filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                    }
                    val ytsDeferred = async {
                        if (!prefs.ytsSourceEnabled) emptyList()
                        else runCatching { YtsSource.home() }.getOrDefault(emptyList()).filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                    }
                    val knabenDeferred = async {
                        if (!prefs.knabenSourceEnabled) emptyList()
                        else runCatching { KnabenSource.home() }.getOrDefault(emptyList()).filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                    }
                    // One row per user-configured generic WP site; a failing or
                    // empty site contributes no row. genericSiteSources() derives
                    // from genericSites in order, so zip keeps the display name.
                    val genericDeferreds = genericSites.zip(genericSiteSources()).map { (site, source) ->
                        async {
                            val items = runCatching { source.home() }.getOrDefault(emptyList())
                                .filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                            if (items.isEmpty()) null
                            else CatalogRow(
                                id = "idx_generic:${source.baseUrl}",
                                title = site.first,
                                subtitle = site.second,
                                items = items.take(25),
                                category = HomeFilter.ALL,
                            )
                        }
                    }

                    val addonRows = addonTasks.awaitAll().filterNotNull()
                    val hdhub = hdhubDeferred.await()
                    val fourk = fourkDeferred.await()
                    val archive = archiveDeferred.await()
                    val tmdbList = tmdbDeferred.await()
                    val yts = ytsDeferred.await()
                    val knaben = knabenDeferred.await()
                    val genericRows = genericDeferreds.awaitAll().filterNotNull()

                    val assembled = buildList {
                        addAll(addonRows)
                        if (hdhub.isNotEmpty()) {
                            add(CatalogRow("idx_hdhub", "HDHub4u Latest", "Direct Scraper", hdhub.take(25), HomeFilter.MOVIES))
                        }
                        if (fourk.isNotEmpty()) {
                            add(CatalogRow("idx_4khd", "4KHDHub Latest", "Direct Scraper", fourk.take(25), HomeFilter.MOVIES))
                        }
                        if (archive.isNotEmpty()) {
                            add(CatalogRow("idx_archive", "Internet Archive", "Internet Archive", archive.take(25), HomeFilter.MOVIES))
                        }
                        if (tmdbList.isNotEmpty()) {
                            add(CatalogRow("idx_tmdb", "TMDB Trending", "TMDB", tmdbList.take(25), HomeFilter.ALL))
                        }
                        if (yts.isNotEmpty()) {
                            add(CatalogRow("idx_yts", "YTS Latest", "YTS", yts.take(25), HomeFilter.MOVIES))
                        }
                        if (knaben.isNotEmpty()) {
                            add(CatalogRow("idx_knaben", "Knaben Movies", "Knaben", knaben.take(25), HomeFilter.MOVIES))
                        }
                        addAll(genericRows)
                    }
                    assembled to tmdbList
                }

                // Child fetches swallow CancellationException via runCatching,
                // so a superseded load can reach here; don't publish or
                // overwrite the home cache if this load was cancelled.
                ensureActive()

                // Top-10 producer: derive from the TMDB trending list this
                // load already fetched (profile-filtered above); no extra
                // network call. Bumping top10Seq invalidates any in-flight
                // refreshTop10() from a previous load/profile.
                top10Seq++
                top10Movies = Top10Policy.movies(tmdb)
                top10Shows = Top10Policy.shows(tmdb)

                if (allRows.isNotEmpty()) {
                    val heroCandidates = allRows
                        .filter { it.category != HomeFilter.ANIME }
                        .flatMap { it.items.take(2) }
                        .ifEmpty { allRows.flatMap { it.items.take(3) } }
                        .distinctBy { it.imdbId ?: it.id }
                        .take(8)

                    // Serializing every row to JSON on the main thread
                    // froze the frame right as the freshly loaded home
                    // rows published; cache off-main instead.
                    withContext(Dispatchers.IO) {
                        prefs.saveHomeCache(
                            hero = heroCandidates,
                            rows = allRows.map {
                                com.dwip.flux.data.Prefs.CachedRow(
                                    id = it.id,
                                    title = it.title,
                                    subtitle = it.subtitle,
                                    category = it.category.name,
                                    items = it.items,
                                )
                            },
                        )
                    }

                    homeState = homeState.copy(
                        heroItems = heroCandidates,
                        rows = allRows,
                        visibleRows = homeVisibleRows(allRows, homeState.filter),
                        loading = false,
                        error = null,
                    )
                } else {
                    homeState = homeState.copy(
                        loading = false,
                        error = if (homeState.rows.isEmpty()) "Could not reach Stremio addons or indexers. Check network." else null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                homeState = homeState.copy(
                    loading = false,
                    error = if (homeState.rows.isEmpty()) (e.message ?: "Failed to load catalog") else null,
                )
            }
        }
    }

    /**
     * Refreshes [top10Movies]/[top10Shows] from TMDB trending (the only
     * trending source that exists; movies/shows are split from the same
     * interleaved list [TmdbSource.home] already returns). Normally the
     * lists are refreshed by [loadHome] from its own TMDB fetch with no
     * extra request; this is for explicit pull-to-refresh of just the
     * Top 10. With TMDB disabled/no key the lists are cleared.
     */
    fun refreshTop10() {
        val mySeq = ++top10Seq
        if (!(prefs.tmdbSourceEnabled && prefs.tmdbApiKey.isNotBlank())) {
            top10Movies = emptyList()
            top10Shows = emptyList()
            return
        }
        val curProfile = activeProfile
        val blockedSet = curProfile.blockedAddonIds.toSet()
        viewModelScope.launch {
            val items = runCatching { TmdbSource.home() }.getOrDefault(emptyList())
                .filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
            if (mySeq != top10Seq || activeProfile.id != curProfile.id) return@launch
            top10Movies = Top10Policy.movies(items)
            top10Shows = Top10Policy.shows(items)
        }
    }

    fun updateSearchQuery(q: String) {
        searchDebounceJob?.cancel()
        val trimmed = q.trim()
        if (trimmed.isEmpty()) {
            searchSeq++
            searchExecJob?.cancel()
            searchPaginationJob?.cancel()
            lastSearchedQuery = null
            lastSearchedMode = null
            searchState = SearchUiState(query = q, mode = searchState.mode)
            return
        }
        val sameSearchedQuery =
            trimmed == lastSearchedQuery &&
                searchState.mode == lastSearchedMode &&
                searchState.searched &&
                searchState.error == null
        searchState = searchState.copy(query = q)
        if (sameSearchedQuery) return
        if (trimmed.length >= 2) {
            searchDebounceJob = viewModelScope.launch {
                delay(360L)
                runSearch()
            }
        }
    }

    fun setSearchMode(mode: SearchMode) {
        searchState = searchState.copy(mode = mode)
        if (searchState.query.trim().length >= 2) {
            searchDebounceJob?.cancel()
            runSearch()
        }
    }

    fun runSearch(explicitQuery: String? = null) {
        val displayQuery = explicitQuery ?: searchState.query
        val q = displayQuery.trim()
        if (q.isBlank()) return
        searchDebounceJob?.cancel()
        searchExecJob?.cancel()
        searchPaginationJob?.cancel()
        val mySearchSeq = ++searchSeq
        val myProfileGen = profileGeneration
        lastSearchedQuery = q
        lastSearchedMode = searchState.mode
        searchState = searchState.copy(
            query = displayQuery,
            items = emptyList(),
            loading = true,
            loadingMore = true,
            visibleLimit = 18,
            nextSkip = 20,
            canLoadMore = false,
            searched = true,
            error = null,
        )
        searchExecJob = viewModelScope.launch {
            // Same-query supersession (re-run / mode flip back) and profile
            // switches are not covered by job cancellation alone: blocking
            // fetches swallow it and mergeBatch publishes with only a
            // query check, letting the older search truncate the newer's
            // results. Every publish below re-checks seq + generation.
            fun isCurrentSearch() =
                mySearchSeq == searchSeq &&
                    myProfileGen == profileGeneration &&
                    searchState.query.trim() == q

            // Profile-switch-only supersession: this search still owns the
            // query, so clear its spinners instead of stranding them.
            fun clearLoadingForOwnQuery() {
                if (mySearchSeq == searchSeq && searchState.query.trim() == q) {
                    searchState = searchState.copy(loading = false, loadingMore = false)
                }
            }
            try {
                val curProfile = activeProfile
                val blockedSet = curProfile.blockedAddonIds.toSet()
                when (searchState.mode) {
                    SearchMode.CATALOG -> coroutineScope {
                        val searchMutex = Mutex()
                        val accumulated = linkedMapOf<String, MediaItem>()

                        suspend fun mergeBatch(batch: List<MediaItem>) {
                            if (batch.isEmpty()) return
                            // A superseded search (query moved on, same-query
                            // re-run, or profile switched while this job was
                            // still publishing) must not overwrite the newer
                            // search's results.
                            if (!isCurrentSearch()) return
                            val snapshot = searchMutex.withLock {
                                for (item in batch) {
                                    if (Util.isAllowedForProfile(item, curProfile, blockedSet)) {
                                        val key = "${item.imdbId ?: item.id}:${item.kind.name}"
                                        accumulated.putIfAbsent(key, item)
                                    }
                                }
                                accumulated.values.toList()
                            }
                            if (!isCurrentSearch()) return
                            searchState = searchState.copy(
                                items = snapshot,
                                loading = false,
                                error = null,
                            )
                        }

                        val tasks = buildList {
                            add(async {
                                mergeBatch(runCatching { CinemetaSource.search(q) }.getOrDefault(emptyList()))
                            })
                            addons
                                .filter { it.enabled && it.id != "com.linvo.cinemeta" && it.id !in blockedSet }
                                .flatMap { addon ->
                                    addon.catalogs.filter { it.supportsSearch }.take(2).map { cat ->
                                        async {
                                            val res = runCatching {
                                                StremioAddonClient.fetchCatalog(addon, cat, searchQuery = q)
                                            }.getOrDefault(emptyList())
                                            mergeBatch(res)
                                        }
                                    }
                                }
                                .let(::addAll)
                        }
                        tasks.awaitAll()
                        val extraResults = buildList {
                            if (prefs.archiveSourceEnabled) {
                                addAll(runCatching { ArchiveOrgSource.search(q) }.getOrDefault(emptyList()))
                            }
                            if (prefs.tmdbSourceEnabled && prefs.tmdbApiKey.isNotBlank()) {
                                addAll(runCatching { TmdbSource.search(q) }.getOrDefault(emptyList()))
                            }
                            if (prefs.ytsSourceEnabled) {
                                addAll(runCatching { YtsSource.search(q) }.getOrDefault(emptyList()))
                            }
                            if (prefs.knabenSourceEnabled) {
                                addAll(runCatching { KnabenSource.search(q) }.getOrDefault(emptyList()))
                            }
                            // Generic WP sites (cap 3): all results share
                            // SourceId.GENERIC_WP, but ids are page URLs, so the
                            // source.key+id distinctBy below still dedupes them.
                            genericSiteSources().take(3).forEach { source ->
                                addAll(runCatching { source.search(q) }.getOrDefault(emptyList()))
                            }
                        }.filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                        val dedupedResults = (accumulated.values.toList() + extraResults)
                            .distinctBy { "${it.source.key}:${it.id}" }
                        // Fetches above swallow CancellationException via
                        // runCatching, so a cancelled search can reach here;
                        // never publish its results over the newer search.
                        ensureActive()
                        if (isCurrentSearch()) {
                            searchState = searchState.copy(
                                items = dedupedResults,
                                loading = false,
                                loadingMore = false,
                                canLoadMore = accumulated.isNotEmpty(),
                                error = null,
                            )
                        } else {
                            clearLoadingForOwnQuery()
                        }
                    }
                    SearchMode.HDHUB4U -> {
                        val res = Hdhub4uSource.search(q).filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                        ensureActive()
                        if (isCurrentSearch()) {
                            searchState = searchState.copy(items = res, loading = false, loadingMore = false, canLoadMore = false, error = null)
                        } else {
                            clearLoadingForOwnQuery()
                        }
                    }
                    SearchMode.FOURKHDHUB -> {
                        val res = FourKhdhubSource.search(q).filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                        ensureActive()
                        if (isCurrentSearch()) {
                            searchState = searchState.copy(items = res, loading = false, loadingMore = false, canLoadMore = false, error = null)
                        } else {
                            clearLoadingForOwnQuery()
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrentSearch()) {
                    searchState = searchState.copy(loading = false, loadingMore = false, error = e.message ?: "Search failed")
                } else {
                    clearLoadingForOwnQuery()
                }
            }
        }
    }

    fun loadMoreSearchResults() {
        val current = searchState
        if (current.visibleLimit < current.items.size) {
            searchState = current.copy(visibleLimit = (current.visibleLimit + 18).coerceAtMost(current.items.size))
            return
        }
        if (current.loadingMore || !current.canLoadMore || current.mode != SearchMode.CATALOG) return
        val q = current.query.trim()
        if (q.length < 2) return
        val skip = current.nextSkip
        val mySearchSeq = searchSeq
        val myProfileGen = profileGeneration
        val myMode = current.mode
        searchPaginationJob?.cancel()
        searchState = current.copy(loadingMore = true)
        searchPaginationJob = viewModelScope.launch {
            try {
                val curProfile = activeProfile
                val blockedSet = curProfile.blockedAddonIds.toSet()
                val existingKeys = current.items.mapTo(HashSet()) { "${it.imdbId ?: it.id}:${it.kind.name}" }
                val more = coroutineScope {
                    addons
                        .filter { it.enabled && it.id !in blockedSet }
                        .flatMap { addon ->
                            addon.catalogs.filter { it.supportsSearch }.take(2).map { cat ->
                                async {
                                    runCatching {
                                        StremioAddonClient.fetchCatalog(addon, cat, searchQuery = q, skip = skip)
                                    }.getOrDefault(emptyList())
                                }
                            }
                        }
                        .awaitAll()
                        .flatten()
                        .filter { Util.isAllowedForProfile(it, curProfile, blockedSet) }
                        .distinctBy { "${it.imdbId ?: it.id}:${it.kind.name}" }
                        .filter { "${it.imdbId ?: it.id}:${it.kind.name}" !in existingKeys }
                }
                // Cancelled pagination (new search / cleared query / mode
                // flip / profile switch) must not append this page onto
                // the newer search state or items searched under the old
                // profile.
                ensureActive()
                if (mySearchSeq != searchSeq || myProfileGen != profileGeneration ||
                    searchState.query.trim() != q || searchState.mode != myMode
                ) {
                    // Profile-switch-only supersession: no newer search owns
                    // loadingMore, so clear it or pagination stays blocked.
                    if (mySearchSeq == searchSeq && myProfileGen != profileGeneration &&
                        searchState.query.trim() == q && searchState.mode == myMode
                    ) {
                        searchState = searchState.copy(loadingMore = false)
                    }
                    return@launch
                }
                searchState = searchState.copy(
                    items = searchState.items + more,
                    visibleLimit = searchState.visibleLimit + more.size.coerceAtLeast(18),
                    nextSkip = skip + 20,
                    canLoadMore = more.isNotEmpty(),
                    loadingMore = false,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (mySearchSeq == searchSeq && myProfileGen == profileGeneration &&
                    searchState.query.trim() == q && searchState.mode == myMode
                ) {
                    searchState = searchState.copy(loadingMore = false, canLoadMore = false)
                }
            }
        }
    }

    private data class TargetEpisodePlan(
        val season: Int,
        val episode: Int,
        val isResumeMid: Boolean,
        val progressPct: Float,
    )

    private fun resolveTargetEpisodePlan(item: MediaItem, detail: MediaDetail?): TargetEpisodePlan? {
        if (item.kind != MediaKind.SERIES) return null
        val key = item.imdbId ?: item.id
        val eps = detail?.episodes.orEmpty().sortedWith(compareBy({ it.season }, { it.episode }))
        val histEntry = history.firstOrNull { (it.item.imdbId ?: it.item.id) == key || it.item.id == item.id }
        if (histEntry != null && histEntry.season != null && histEntry.episode != null) {
            if (!histEntry.isNextUp && histEntry.positionMs > 5_000L && histEntry.progress < 0.88f) {
                return TargetEpisodePlan(
                    season = histEntry.season,
                    episode = histEntry.episode,
                    isResumeMid = true,
                    progressPct = histEntry.progress,
                )
            }
            if (histEntry.isNextUp) {
                val existsInEps = eps.isEmpty() || eps.any { it.season == histEntry.season && it.episode == histEntry.episode }
                if (existsInEps) {
                    return TargetEpisodePlan(
                        season = histEntry.season,
                        episode = histEntry.episode,
                        isResumeMid = false,
                        progressPct = 0f,
                    )
                }
            }
        }

        val watchedSet = watchedEpisodes[key] ?: watchedEpisodes[item.id] ?: emptySet()
        if (watchedSet.isNotEmpty()) {
            if (eps.isNotEmpty()) {
                var maxIdx = -1
                eps.forEachIndexed { idx, ep ->
                    if (TraktClient.formatEpisodeKey(ep.season, ep.episode) in watchedSet) {
                        maxIdx = idx
                    }
                }
                val nextEp = if (maxIdx >= 0 && maxIdx + 1 < eps.size) eps[maxIdx + 1] else eps.firstOrNull { TraktClient.formatEpisodeKey(it.season, it.episode) !in watchedSet }
                if (nextEp != null) {
                    return TargetEpisodePlan(nextEp.season, nextEp.episode, isResumeMid = false, progressPct = 0f)
                }
            } else {
                val maxPair = watchedSet.mapNotNull { epStr ->
                    val m = Regex("S(\\d+)E(\\d+)", RegexOption.IGNORE_CASE).find(epStr)
                    val s = m?.groupValues?.get(1)?.toIntOrNull()
                    val e = m?.groupValues?.get(2)?.toIntOrNull()
                    if (s != null && e != null) s to e else null
                }.maxWithOrNull(compareBy({ it.first }, { it.second }))
                if (maxPair != null) {
                    return TargetEpisodePlan(maxPair.first, maxPair.second + 1, isResumeMid = false, progressPct = 0f)
                }
            }
        }

        val firstEp = eps.firstOrNull()
        return if (firstEp != null) {
            TargetEpisodePlan(firstEp.season.coerceAtLeast(1), firstEp.episode.coerceAtLeast(1), isResumeMid = false, progressPct = 0f)
        } else {
            TargetEpisodePlan(1, 1, isResumeMid = false, progressPct = 0f)
        }
    }

    // -------------------------------------------------------------------------
    // Artwork tint producer (settled Home hero + Detail backdrop only;
    // never per poster row — one 64px decode + Palette pass per artwork,
    // memoised in ArtworkTintExtractor's LRU)
    // -------------------------------------------------------------------------

    /**
     * Extracts the tint for the settled Home hero artwork at [url]
     * (null/blank clears it). The sequence token drops completions for an
     * artwork that is no longer settled, so a fast hero swipe cannot
     * publish a stale tint; a failed load publishes null (default theme).
     *
     * Note: no playerAmbientTint — the player's gated backdrop must not
     * gain a competing tint source in this round.
     */
    fun refreshHeroTint(url: String?) {
        val clean = url?.trim().orEmpty()
        val mySeq = ++heroTintSeq
        if (clean.isEmpty()) {
            heroTint = null
            return
        }
        viewModelScope.launch {
            val roles = tintRolesFor(clean)
            if (mySeq == heroTintSeq) heroTint = roles
        }
    }

    /** Same producer for the Detail backdrop; cleared when a new detail opens or closes. */
    private fun refreshDetailTint(url: String?) {
        val clean = url?.trim().orEmpty()
        val mySeq = ++detailTintSeq
        if (clean.isEmpty()) {
            detailTint = null
            return
        }
        viewModelScope.launch {
            val roles = tintRolesFor(clean)
            if (mySeq == detailTintSeq) detailTint = roles
        }
    }

    private suspend fun tintRolesFor(url: String): ArtworkTintRoles? = try {
        ArtworkTintExtractor.tintFor(
            context = FluxApp.instance,
            imageLoader = Coil.imageLoader(FluxApp.instance),
            url = url,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    fun openDetail(item: MediaItem) {
        // Invalidate any in-flight detail/manual/stream fetch for the
        // previously shown item so it cannot publish over this one
        // (the id-only checks below missed same-item reopens).
        detailTargetOverride = null
        detailFetchSeq++
        // The previous detail's tint must not wash the new page while its
        // replacement extracts (refreshDetailTint runs on each success path).
        detailTintSeq++
        detailTint = null
        val myDetailSeq = detailFetchSeq
        detailFetchJob?.cancel()
        detailEnrichJob?.cancel()
        manualStreamJob?.cancel()
        streamFetchJob?.cancel()
        streamFetchSeq++
        val cacheKey = "${item.source.key}:${item.id}"
        val cachedDetail = detailCache[cacheKey]
        val movieHist = if (item.kind != MediaKind.SERIES) {
            history.firstOrNull { (it.item.imdbId ?: it.item.id) == (item.imdbId ?: item.id) && !it.isNextUp && it.positionMs > 5_000L && it.progress < 0.88f }
        } else null
        if (cachedDetail != null) {
            val seasons = cachedDetail.episodes.map { it.season }.filter { it > 0 }.distinct().sorted()
            val plan = resolveTargetEpisodePlan(cachedDetail.item, cachedDetail)
            detailState = DetailUiState(
                item = cachedDetail.item,
                detail = cachedDetail,
                selectedSeason = plan?.season ?: (seasons.firstOrNull() ?: 1),
                recommendedSeason = plan?.season,
                recommendedEpisode = plan?.episode,
                isResumeMidEpisode = plan?.isResumeMid ?: (movieHist != null),
                resumeProgressPct = plan?.progressPct ?: (movieHist?.progress ?: 0f),
                matchedFiles = cachedDetail.files.filter { ExternalEmbedPolicy.shouldDisplay(it) },
                loading = false,
            )
            refreshDetailTint(cachedDetail.backdrop ?: cachedDetail.item.backdrop ?: cachedDetail.item.poster)
            if (cachedDetail.item.kind == MediaKind.MOVIE && cachedDetail.files.isEmpty()) {
                fetchStreamsForDetail(cachedDetail.item, season = null, episode = null, openSheet = false, autoPlay = false)
            }
            return
        }

        val initPlan = resolveTargetEpisodePlan(item, null)
        detailState = DetailUiState(
            item = item,
            selectedSeason = initPlan?.season ?: 1,
            recommendedSeason = initPlan?.season,
            recommendedEpisode = initPlan?.episode,
            isResumeMidEpisode = initPlan?.isResumeMid ?: (movieHist != null),
            resumeProgressPct = initPlan?.progressPct ?: (movieHist?.progress ?: 0f),
            loading = true,
        )
        val targetId = item.id
        detailFetchJob = viewModelScope.launch {
            try {
                if (item.source == SourceId.CINEMETA || item.source == SourceId.ADDON) {
                    // Phase 1: fast core metadata (<2.8s) so Details opens immediately
                    // without waiting for Wikidata/TMDB addon/IMDb WebView advisories.
                    val fetched = withTimeoutOrNull(2_800L) {
                        StremioAddonClient.fetchCoreDetail(item, timeoutMs = 2_500L)
                    } ?: MediaDetail(
                        item = item,
                        synopsis = item.overview,
                        backdrop = item.backdrop ?: item.poster,
                        files = emptyList(),
                    )
                    val detail = fetched.copy(similar = buildSimilar(fetched.item))
                    detailCache[cacheKey] = detail
                    if (myDetailSeq != detailFetchSeq || detailState.item?.id != targetId) return@launch
                    val seasons = detail.episodes.map { it.season }.filter { it > 0 }.distinct().sorted()
                    val plan = detailTargetOverride ?: resolveTargetEpisodePlan(detail.item, detail)
                    detailState = detailState.copy(
                        item = detail.item,
                        detail = detail,
                        selectedSeason = plan?.season ?: (seasons.firstOrNull() ?: 1),
                        recommendedSeason = plan?.season,
                        recommendedEpisode = plan?.episode,
                        isResumeMidEpisode = plan?.isResumeMid ?: (movieHist != null),
                        resumeProgressPct = plan?.progressPct ?: (movieHist?.progress ?: 0f),
                        loading = false,
                    )
                    refreshDetailTint(detail.backdrop ?: detail.item.backdrop ?: detail.item.poster)
                    if (detail.item.kind == MediaKind.MOVIE) {
                        fetchStreamsForDetail(detail.item, season = null, episode = null, openSheet = false, autoPlay = false)
                    }
                    // Phase 2: progressive non-blocking cast portraits, overview & advisories.
                    launchDetailEnrichment(myDetailSeq, targetId, cacheKey, detail)
                } else {
                    val fetched = withTimeoutOrNull(2_800L) {
                        sourceFor(item).detail(item)
                    } ?: MediaDetail(
                        item = item,
                        synopsis = item.overview,
                        backdrop = item.backdrop ?: item.poster,
                        files = emptyList(),
                    )
                    val detail = fetched.copy(similar = buildSimilar(fetched.item))
                    detailCache[cacheKey] = detail
                    if (myDetailSeq != detailFetchSeq || detailState.item?.id != targetId) return@launch
                    detailState = detailState.copy(
                        item = detail.item,
                        detail = detail,
                        matchedFiles = detail.files.filter { ExternalEmbedPolicy.shouldDisplay(it) },
                        loading = false,
                    )
                    refreshDetailTint(detail.backdrop ?: detail.item.backdrop ?: detail.item.poster)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (myDetailSeq == detailFetchSeq && detailState.item?.id == targetId) {
                    detailState = detailState.copy(loading = false, error = e.message ?: "Failed to load details")
                }
            }
        }
    }

    private fun launchDetailEnrichment(
        myDetailSeq: Int,
        targetId: String,
        cacheKey: String,
        baseDetail: MediaDetail,
    ) {
        detailEnrichJob?.cancel()
        detailEnrichJob = viewModelScope.launch {
            val updated = withTimeoutOrNull(3_000L) {
                coroutineScope {
                    val enrichDef = async(Dispatchers.IO) {
                        FluxMetadataEnricher.enrich(
                            baseDetail.item.title,
                            baseDetail.item.year,
                            baseDetail.item.imdbId,
                            baseDetail.item.kind,
                        )
                    }
                    val extrasDef = async(Dispatchers.IO) {
                        StremioAddonClient.enrichDetailExtras(baseDetail)
                    }
                    val tmdbDef = async(Dispatchers.IO) {
                        val key = prefs.tmdbApiKey
                        if (key.isBlank()) {
                            // No TMDB key: use the keyless frameXTV details API,
                            // which carries cast + profile photos (Cinemeta's
                            // cast is names only -> initials circles).
                            FrameXtvSource.fetchCastPhotos(
                                rawId = baseDetail.item.imdbId ?: baseDetail.moviedbId,
                                isSeries = baseDetail.item.kind == MediaKind.SERIES,
                            )
                        } else {
                            val mId = baseDetail.moviedbId?.takeIf { it.isNotBlank() }
                                ?: VidSrcMoonGetterSource.resolveTmdbId(
                                    explicit = null,
                                    imdbId = baseDetail.item.imdbId,
                                    title = baseDetail.item.title,
                                    year = baseDetail.item.year,
                                    wantSeries = baseDetail.item.kind == MediaKind.SERIES,
                                )?.toString()
                            if (mId.isNullOrBlank()) {
                                emptyList()
                            } else {
                                TmdbPersonClient.fetchEpisodeOrMovieCast(
                                    mId,
                                    baseDetail.item.kind,
                                    null,
                                    null,
                                    key,
                                )
                            }
                        }
                    }
                    val framextvCastDef = async(Dispatchers.IO) {
                        // Keyless cast + TMDB profile photos; always fetched
                        // as a fallback so initials-only Cinemeta names don't
                        // persist when TMDB is unrated/unconfigured/throttled.
                        FrameXtvSource.fetchCastPhotos(
                            rawId = baseDetail.item.imdbId ?: baseDetail.moviedbId,
                            isSeries = baseDetail.item.kind == MediaKind.SERIES,
                        )
                    }
                    val extras = extrasDef.await()
                    val enriched = enrichDef.await()
                    val tmdbCast = tmdbDef.await()
                    val framextvCast = framextvCastDef.await()
                    val bestCast = when {
                        tmdbCast.any { it.photo != null } -> tmdbCast
                        framextvCast.any { it.photo != null } -> framextvCast
                        extras.castMembers.any { it.photo != null } -> extras.castMembers
                        tmdbCast.isNotEmpty() -> tmdbCast
                        enriched.cast.isNotEmpty() -> enriched.cast
                        else -> extras.castMembers
                    }
                    extras.copy(
                        castMembers = bestCast,
                        synopsis = extras.synopsis?.takeIf { it.isNotBlank() } ?: enriched.overview,
                    )
                }
            } ?: return@launch
            detailCache[cacheKey] = updated
            if (myDetailSeq == detailFetchSeq && detailState.item?.id == targetId) {
                detailState = detailState.copy(item = updated.item, detail = updated)
            }
        }
    }

    /**
     * Long-press shortcut from Home / Search: skips straight to Detail's manual stream selection page.
     */
    fun openManualStreamsDirect(
        item: MediaItem,
        season: Int? = null,
        episode: Int? = null,
        episodeLabel: String? = null,
    ) {
        // Same invalidation as openDetail: a plain detail fetch still in
        // flight for this (or the previous) item must not publish over
        // the manual sheet state set up below.
        detailTargetOverride = null
        detailFetchSeq++
        // Same detail-tint invalidation as openDetail: this path also lands
        // on the Detail page (with its stream sheet open).
        detailTintSeq++
        detailTint = null
        val myDetailSeq = detailFetchSeq
        detailFetchJob?.cancel()
        detailEnrichJob?.cancel()
        manualStreamJob?.cancel()
        streamFetchJob?.cancel()
        streamFetchSeq++
        val cacheKey = "${item.source.key}:${item.id}"
        val cachedDetail = detailCache[cacheKey]
        if (cachedDetail != null) {
            val resolvedItem = cachedDetail.item
            val seasons = cachedDetail.episodes.map { it.season }.filter { it > 0 }.distinct().sorted()
            val targetSeason = season ?: if (resolvedItem.kind == MediaKind.SERIES) (seasons.firstOrNull() ?: 1) else null
            val targetEpObj = if (resolvedItem.kind == MediaKind.SERIES) {
                cachedDetail.episodes.firstOrNull { it.season == (targetSeason ?: 1) && (episode == null || it.episode == episode) }
                    ?: cachedDetail.episodes.firstOrNull()
            } else null
            val targetEp = episode ?: targetEpObj?.episode
            val label = episodeLabel ?: targetEpObj?.let {
                "S${it.season.toString().padStart(2, '0')}E${it.episode.toString().padStart(2, '0')} · ${it.title}"
            }
            detailState = DetailUiState(
                item = resolvedItem,
                detail = cachedDetail,
                selectedSeason = targetSeason ?: 1,
                matchedFiles = if (episode == null || resolvedItem.source in directFileSources) {
                    cachedDetail.files.filter { ExternalEmbedPolicy.shouldDisplay(it) }
                } else emptyList(),
                loading = false,
                streamSheetOpen = true,
                activeEpisodeLabel = label,
            )
            refreshDetailTint(cachedDetail.backdrop ?: cachedDetail.item.backdrop ?: cachedDetail.item.poster)
            if (resolvedItem.source == SourceId.CINEMETA || resolvedItem.source == SourceId.ADDON ||
                resolvedItem.source !in directFileSources
            ) {
                // Non-direct sources (e.g. TMDB, whose detail carries no files)
                // still need the full aggregator search behind the sheet.
                fetchStreamsForDetail(
                    item = resolvedItem,
                    season = targetSeason,
                    episode = targetEp,
                    episodeLabel = label,
                    openSheet = true,
                    autoPlay = false,
                )
            } else if (detailState.matchedFiles.isEmpty()) {
                detailState = detailState.copy(resolveError = "No links found for ${resolvedItem.title}.")
            }
            return
        }

        val targetId = item.id
        detailState = DetailUiState(
            item = item,
            selectedSeason = season ?: 1,
            loading = true,
            loadingStreams = true,
            streamSheetOpen = true,
            activeEpisodeLabel = episodeLabel,
        )
        manualStreamJob = viewModelScope.launch {
            try {
                if (item.source == SourceId.CINEMETA || item.source == SourceId.ADDON) {
                    val fetched = withTimeoutOrNull(2_800L) {
                        StremioAddonClient.fetchCoreDetail(item, timeoutMs = 2_500L)
                    } ?: MediaDetail(
                        item = item,
                        synopsis = item.overview,
                        backdrop = item.backdrop ?: item.poster,
                        files = emptyList(),
                    )
                    val detail = fetched.copy(similar = buildSimilar(fetched.item))
                    detailCache[cacheKey] = detail
                    if (myDetailSeq != detailFetchSeq || detailState.item?.id != targetId) return@launch
                    val keepSheetOpen = detailState.streamSheetOpen
                    val seasons = detail.episodes.map { it.season }.filter { it > 0 }.distinct().sorted()
                    val targetSeason = season ?: if (detail.item.kind == MediaKind.SERIES) (seasons.firstOrNull() ?: 1) else null
                    val targetEpObj = if (detail.item.kind == MediaKind.SERIES) {
                        detail.episodes.firstOrNull { it.season == (targetSeason ?: 1) && (episode == null || it.episode == episode) }
                            ?: detail.episodes.firstOrNull()
                    } else null
                    val targetEp = episode ?: targetEpObj?.episode
                    val label = episodeLabel ?: targetEpObj?.let {
                        "S${it.season.toString().padStart(2, '0')}E${it.episode.toString().padStart(2, '0')} · ${it.title}"
                    }
                    detailState = detailState.copy(
                        item = detail.item,
                        detail = detail,
                        selectedSeason = targetSeason ?: 1,
                        loading = false,
                        loadingStreams = keepSheetOpen || detail.item.kind == MediaKind.MOVIE,
                        streamSheetOpen = keepSheetOpen,
                        activeEpisodeLabel = label,
                    )
                    refreshDetailTint(detail.backdrop ?: detail.item.backdrop ?: detail.item.poster)
                    if (keepSheetOpen || detail.item.kind == MediaKind.MOVIE) {
                        fetchStreamsForDetail(
                            item = detail.item,
                            season = targetSeason,
                            episode = targetEp,
                            episodeLabel = label,
                            openSheet = keepSheetOpen,
                            autoPlay = false,
                        )
                    }
                    launchDetailEnrichment(myDetailSeq, targetId, cacheKey, detail)
                } else {
                    val fetched = withTimeoutOrNull(2_800L) {
                        sourceFor(item).detail(item)
                    } ?: MediaDetail(
                        item = item,
                        synopsis = item.overview,
                        backdrop = item.backdrop ?: item.poster,
                        files = emptyList(),
                    )
                    val detail = fetched.copy(similar = buildSimilar(fetched.item))
                    detailCache[cacheKey] = detail
                    if (myDetailSeq != detailFetchSeq || detailState.item?.id != targetId) return@launch
                    val cleanFiles = detail.files.filter { ExternalEmbedPolicy.shouldDisplay(it) }
                    detailState = detailState.copy(
                        item = detail.item,
                        detail = detail,
                        matchedFiles = cleanFiles,
                        loading = false,
                        loadingStreams = false,
                        streamSheetOpen = detailState.streamSheetOpen,
                        resolveError = if (cleanFiles.isEmpty() && detailState.streamSheetOpen) "No links found on this page." else null,
                    )
                    refreshDetailTint(detail.backdrop ?: detail.item.backdrop ?: detail.item.poster)
                    if (detail.item.source !in directFileSources) {
                        // TMDB-style detail has no files of its own: run the
                        // aggregator search so long-press manual streams shows
                        // addon/indexer results instead of "No links found".
                        val fallbackSeason = season
                            ?: detail.episodes.map { it.season }.filter { it > 0 }.minOrNull()
                        val fallbackEpObj = if (detail.item.kind == MediaKind.SERIES) {
                            detail.episodes.firstOrNull { it.season == (fallbackSeason ?: 1) && (episode == null || it.episode == episode) }
                                ?: detail.episodes.firstOrNull()
                        } else null
                        fetchStreamsForDetail(
                            item = detail.item,
                            season = fallbackSeason,
                            episode = episode ?: fallbackEpObj?.episode,
                            episodeLabel = episodeLabel ?: fallbackEpObj?.let {
                                "S${it.season.toString().padStart(2, '0')}E${it.episode.toString().padStart(2, '0')} · ${it.title}"
                            },
                            openSheet = detailState.streamSheetOpen,
                            autoPlay = false,
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (myDetailSeq == detailFetchSeq && detailState.item?.id == targetId) {
                    detailState = detailState.copy(
                        loading = false,
                        loadingStreams = false,
                        resolveError = e.message ?: "Failed to load streams",
                    )
                }
            }
        }
    }

    private suspend fun buildSimilar(current: MediaItem): List<MediaItem> {
        // Snapshot the rows on the caller's dispatcher, rank on Default:
        // the genre-overlap sort over the whole home pool ran on the main
        // dispatcher inside every detail fetch completion.
        val rows = homeState.rows
        return withContext(Dispatchers.Default) { SimilarPolicy.rank(rows, current) }
    }

    fun selectSeason(season: Int) {
        detailState = detailState.copy(selectedSeason = season)
    }

    fun closeDetail() {
        manualStreamJob?.cancel()
        detailFetchJob?.cancel()
        detailEnrichJob?.cancel()
        detailFetchSeq++
        detailTintSeq++
        detailTint = null
        detailTargetOverride = null
        streamFetchJob?.cancel()
        streamFetchSeq++
        resolveJob?.cancel()
        resolveSeq++
        // A background preview resolve can still return after cancellation
        // (blocking HTTP); the seq bump + cancel drop its stale publish.
        previewJob?.cancel()
        previewSeq++
        enqueueJob?.cancel()
        enqueueSeq++
        detailState = DetailUiState()
    }

    fun playPrimaryOrEpisode(episode: EpisodeItem? = null, openSheetOnly: Boolean = false) {
        val item = detailState.detail?.item ?: detailState.item ?: return
        val effectiveForCheck = item.copy(certification = detailState.detail?.ageRating ?: item.certification)
        if (!Util.isAllowedForProfile(effectiveForCheck, activeProfile, activeProfile.blockedAddonIds.toSet())) {
            detailState = detailState.copy(
                streamSheetOpen = true,
                resolveError = "Blocked by ${activeProfile.name} parental filter (${effectiveForCheck.certification ?: "Unrated"}).",
            )
            return
        }
        val epLabel = episode?.let { "S${it.season.toString().padStart(2, '0')}E${it.episode.toString().padStart(2, '0')} · ${it.title}" }

        if (item.source in directFileSources) {
            val files = detailState.matchedFiles.ifEmpty { detailState.detail?.files.orEmpty() }
            // Continue Watching: replay the exact last-played stream when it
            // matches this title+episode (also clears any stale pending ref).
            val persistedDirect = takePendingResumeFileLink(item, episode?.season, episode?.episode, playIntent = true)
            if (persistedDirect != null && !openSheetOnly) {
                resolveAndPlay(persistedDirect, forceChooser = false, episodeLabel = epLabel)
                return
            }
            if (openSheetOnly) {
                detailState = detailState.copy(
                    streamSheetOpen = true,
                    activeEpisodeLabel = epLabel,
                    matchedFiles = if (persistedDirect != null) {
                        listOf(persistedDirect) + detailState.matchedFiles
                    } else {
                        detailState.matchedFiles
                    },
                )
            } else {
                val top = files.firstOrNull { Util.isPlayableVideoSource(it) } ?: files.firstOrNull()
                if (top != null) resolveAndPlay(top, forceChooser = false, episodeLabel = epLabel)
                else detailState = detailState.copy(streamSheetOpen = true, resolveError = "No links found on this page.")
            }
            return
        }

        val targetSeason = episode?.season ?: if (item.kind == MediaKind.SERIES) (detailState.recommendedSeason ?: detailState.selectedSeason) else null
        val targetEpisode = episode?.episode ?: if (item.kind == MediaKind.SERIES) {
            detailState.recommendedEpisode
                ?: detailState.detail?.episodes?.firstOrNull { it.season == (targetSeason ?: detailState.selectedSeason) }?.episode
                ?: 1
        } else null
        val resolvedEpObj = if (episode == null && targetSeason != null && targetEpisode != null) {
            detailState.detail?.episodes?.firstOrNull { it.season == targetSeason && it.episode == targetEpisode }
        } else episode
        val effectiveLabel = epLabel ?: resolvedEpObj?.let {
            "S${it.season.toString().padStart(2, '0')}E${it.episode.toString().padStart(2, '0')} · ${it.title}"
        } ?: if (targetSeason != null && targetEpisode != null) {
            "S${targetSeason.toString().padStart(2, '0')}E${targetEpisode.toString().padStart(2, '0')}"
        } else null

        if (episode == null && item.kind == MediaKind.MOVIE && detailState.matchedFiles.isNotEmpty()) {
            // Background detail fetch intentionally did not consume the
            // pending resume (play-intent only) — this Play press does.
            val persistedMovie = takePendingResumeFileLink(item, null, null, playIntent = true)
            if (persistedMovie != null) {
                if (openSheetOnly) {
                    detailState = detailState.copy(
                        streamSheetOpen = true,
                        activeEpisodeLabel = null,
                        matchedFiles = listOf(persistedMovie) + detailState.matchedFiles,
                    )
                } else {
                    resolveAndPlay(persistedMovie, forceChooser = false, episodeLabel = null)
                }
                return
            }
            if (openSheetOnly) {
                detailState = detailState.copy(streamSheetOpen = true, activeEpisodeLabel = null)
            } else {
                val pick = detailState.matchedFiles.firstOrNull { Util.isPlayableVideoSource(it) }
                if (pick != null) {
                    resolveAndPlay(pick, forceChooser = false, episodeLabel = null)
                } else {
                    // All entries are non-video (subtitle/archive links): the
                    // old first() fallback handed one to the resolver as if it
                    // were playable; open the sheet so the user can pick.
                    detailState = detailState.copy(streamSheetOpen = true, activeEpisodeLabel = null)
                }
            }
            return
        }

        fetchStreamsForDetail(
            item = item,
            season = targetSeason,
            episode = targetEpisode,
            episodeLabel = effectiveLabel,
            openSheet = true,
            autoPlay = !openSheetOnly,
        )
    }

    private fun fetchStreamsForDetail(
        item: MediaItem,
        season: Int?,
        episode: Int?,
        episodeLabel: String? = null,
        openSheet: Boolean,
        autoPlay: Boolean,
    ) {
        streamFetchJob?.cancel()
        val mySeq = ++streamFetchSeq
        // Episode identity matters, not just the series: switching to the
        // next episode inside the player (cached prefetch path) keeps the
        // same item id, so an id-only check let the previous episode's
        // fetch overwrite the new episode's player sources / autoplay.
        val capturedEpisodePair = if (season != null && episode != null) {
            season to episode
        } else {
            StreamFetchGuard.parseEpisodeKey(episodeLabel)
        }
        val capturedSeason = capturedEpisodePair?.first
        val capturedEpisode = capturedEpisodePair?.second
        // Continue Watching resume: replay the exact stream last played for
        // this item+episode (set by openHistoryOrNextUp), consumed here so a
        // later manual fetch for a different title/episode never inherits it.
        // The fresh source jobs below still run, so if the persisted URL has
        // expired the stall watchdog can fail over to a live option.
        // Only a play-intent fetch (autoplay or sheet-opening play) consumes
        // the pending resume; background detail prefetch must leave it for
        // the actual Play press (movies fetch in the background on detail
        // load, which previously ate the ref before Play ever ran).
        val resumeFileLink = takePendingResumeFileLink(
            item, capturedSeason, capturedEpisode,
            playIntent = autoPlay || openSheet,
        )
        // Captured at fetch start like preferredSources below: toggling Safe
        // Mode or filters mid-fetch applies from the next fetch.
        val safeMode = prefs.safeModeEnabled
        fun isMine() = StreamFetchGuard.isCurrent(mySeq, streamFetchSeq, item.id, detailState.item?.id) &&
            StreamFetchGuard.episodeMatches(capturedSeason, capturedEpisode, detailState.activeEpisodeLabel)
        detailState = detailState.copy(
            loadingStreams = true,
            matchedFiles = if (episode != null) emptyList() else detailState.matchedFiles,
            streamSheetOpen = openSheet || detailState.streamSheetOpen,
            activeEpisodeLabel = episodeLabel,
            resolveError = null,
            resolvedOptions = emptyList(),
            resolvingFile = null,
            resolveLogs = if (openSheet) {
                listOf(
                    if (safeMode) {
                        "Searching addons & indexers (Safe Mode — plugins skipped)…"
                    } else {
                        "Searching Stremio addons, Nuvio plugins & scrapers…"
                    },
                )
            } else {
                emptyList()
            },
        )
        val moviedbId = detailState.detail?.moviedbId
        val decodes4kMain10 = DeviceCapabilities.current.decodes4kHevcMain10
        // Captured at fetch start (like addons above): toggling a preferred
        // source mid-fetch applies from the next fetch, never mid-publish.
        val preferredSources = prefs.preferredSourceLabels
        val streamIncludeTerms = StreamFilterRules.parseTerms(prefs.streamIncludeText)
        val streamExcludeTerms = StreamFilterRules.parseTerms(prefs.streamExcludeText)
        // Bound each source so one slow addon/indexer on mobile data cannot
        // stall the whole sheet until the 60s HTTP call timeout. Partial
        // batches already published stay published when a job times out.
        val metered = Util.isMeteredConnection(FluxApp.instance)
        val addonTimeoutMs = if (metered) 15_000L else 25_000L
        val pluginTimeoutMs = if (metered) 12_000L else 20_000L
        val indexerTimeoutMs = if (metered) 10_000L else 15_000L
        val mergeMutex = Mutex()
        val accumulated = mutableListOf<FileLink>()
        var didAutoPlay = false
        var lastPublishAtMs = 0L

        suspend fun publishBatch(chunk: List<FileLink>) {
            // Filtering, dedupe and sorting are the expensive parts, and the
            // addon/plugin callbacks resume on Main (viewModelScope) — doing
            // that work there froze the manual stream-selection sheet while
            // sources streamed in. Heavy work runs on Default; only the
            // state publish (and autoplay kickoff) touches Main.
            val playableChunk = withContext(Dispatchers.Default) {
                chunk.filter {
                    // Embed/external-only links display too (browser-open
                    // flow); they were filtered out here before display,
                    // which silently swallowed whole embed sources.
                    ExternalEmbedPolicy.shouldDisplay(it) &&
                        StreamFilterRules.matches(it, streamIncludeTerms, streamExcludeTerms)
                }
            }
            if (playableChunk.isEmpty()) return
            var shouldPublish = false
            var snapshot: List<FileLink> = emptyList()
            mergeMutex.withLock {
                val wasEmpty = accumulated.isEmpty()
                accumulated.addAll(playableChunk)
                val now = System.currentTimeMillis()
                if (wasEmpty || now - lastPublishAtMs >= 240L) {
                    val sortedUnboosted = withContext(Dispatchers.Default) {
                        Util.sortStreams(Util.deduplicateStreams(accumulated), decodes4kMain10)
                    }
                    // Preferred sources first (stable partition over the sorted
                    // order, so quality/hevc/seed ranking holds within groups).
                    val sorted = PreferredSources.boost(sortedUnboosted, preferredSources)
                    accumulated.clear()
                    accumulated.addAll(sorted)
                    snapshot = sorted
                    lastPublishAtMs = now
                    shouldPublish = true
                }
            }
            if (!shouldPublish) return
            withContext(Dispatchers.Main) {
                if (!isMine()) return@withContext
                detailState = detailState.copy(matchedFiles = snapshot)
                playerSession?.let { cur ->
                    if (cur.item.id == item.id &&
                        StreamFetchGuard.episodeMatches(capturedSeason, capturedEpisode, cur.episodeLabel)
                    ) {
                        playerSession = cur.copy(sourceFiles = snapshot.filter { !ExternalEmbedPolicy.isOpenableExternal(it) })
                    }
                }
                if (autoPlay && !didAutoPlay && snapshot.isNotEmpty()) {
                    // Play the first instant (direct CDN) result as soon as one
                    // arrives instead of waiting for every slow source to finish.
                    val instant = snapshot.firstOrNull { it.directUrl != null }
                    if (instant != null) {
                        didAutoPlay = true
                        resolveAndPlay(instant, forceChooser = false, episodeLabel = episodeLabel)
                    }
                }
            }
        }

        streamFetchJob = viewModelScope.launch {
            val isSeries = item.kind == MediaKind.SERIES || season != null
            coroutineScope {
                // Persisted last-played stream goes in first, so an autoplay
                // resume launches it immediately instead of waiting on (and
                // possibly losing to) a fresh search.
                resumeFileLink?.let { file ->
                    publishBatch(listOf(file))
                }
                val aJob = async {
                    withTimeoutOrNull(addonTimeoutMs) {
                        runCatching {
                            StremioAddonClient.fetchAddonStreamsStreaming(addons, item, moviedbId, season, episode) { batch ->
                                publishBatch(batch)
                            }
                        }
                    }
                }
                val nJob = async {
                    if (nuvioPluginsEnabled && !safeMode) {
                        withTimeoutOrNull(pluginTimeoutMs) {
                            runCatching {
                                NuvioPluginClient.fetchPluginStreamsStreaming(
                                    nuvioPlugins, moviedbId, item.kind, season, episode,
                                    imdbId = item.imdbId, title = item.title, year = item.year,
                                ) { batch ->
                                    val filtered = if (nuvioGroupByRepo) batch.distinctBy { it.sourceLabel } else batch
                                    publishBatch(filtered)
                                }
                            }
                        }
                    }
                }
                val csJob = async {
                    if (!safeMode && cloudStreamEnabled && cloudStreamPlugins.any { it.enabled }) {
                        withTimeoutOrNull(pluginTimeoutMs) {
                            runCatching {
                                CloudStreamClient.fetchStreamsStreaming(cloudStreamPlugins, item, season, episode) { batch ->
                                    publishBatch(batch)
                                }
                            }
                        }
                    }
                }
                val hJob = async {
                    val res = withTimeoutOrNull(indexerTimeoutMs) {
                        runCatching {
                            Hdhub4uSource.findForMeta(item.imdbId, item.title, item.year, season, episode)
                        }.getOrDefault(emptyList())
                    } ?: emptyList()
                    publishBatch(res)
                }
                val kJob = async {
                    val res = withTimeoutOrNull(indexerTimeoutMs) {
                        runCatching {
                            FourKhdhubSource.findForMeta(item.title, item.year, isSeries, season, episode)
                        }.getOrDefault(emptyList())
                    } ?: emptyList()
                    publishBatch(res)
                }
                val yJob = async {
                    // YTS is movie-only: never offer its torrents for a series
                    // (a same-title movie would otherwise autoplay).
                    if (prefs.ytsSourceEnabled && !isSeries) {
                        val res = withTimeoutOrNull(indexerTimeoutMs) {
                            runCatching {
                                val q = listOfNotNull(item.title, item.year).joinToString(" ")
                                val matches = YtsSource.search(q)
                                // Fail closed: no loose first-hit fallback — its
                                // torrents would be offered for the wrong movie.
                                val match = matches.firstOrNull { m ->
                                    (item.imdbId != null && m.imdbId == item.imdbId) ||
                                        (m.title.equals(item.title, ignoreCase = true) &&
                                            (item.year == null || m.year == item.year))
                                }
                                if (match != null) YtsSource.detail(match).files else emptyList()
                            }.getOrDefault(emptyList())
                        } ?: emptyList()
                        publishBatch(res)
                    }
                }
                val knJob = async {
                    if (prefs.knabenSourceEnabled) {
                        val q = listOfNotNull(item.title, item.year).joinToString(" ")
                        val res = withTimeoutOrNull(indexerTimeoutMs) {
                            runCatching { KnabenSource.searchTorrentFiles(q) }
                                .getOrDefault(emptyList())
                        } ?: emptyList()
                        // Meta-search hits are unfiltered: keep only hits that
                        // denote this title (year-compatible) and, for episode
                        // requests, this exact episode — otherwise another
                        // episode/movie can autoplay from the sheet.
                        publishBatch(
                            res.filter { file ->
                                TorrentTitleFilter.matches(
                                    label = file.label,
                                    title = item.title,
                                    year = item.year,
                                    season = season,
                                    episode = episode,
                                )
                            }
                        )
                    }
                }
                val sbJob = async {
                    if (prefs.streambertSourceEnabled) {
                        val res = withTimeoutOrNull(indexerTimeoutMs) {
                            runCatching {
                                StreambertSource.findForMeta(
                                    imdbId = item.imdbId,
                                    title = item.title,
                                    year = item.year,
                                    season = season,
                                    episode = episode,
                                    tmdbIdOverride = moviedbId,
                                )
                            }.getOrDefault(emptyList())
                        } ?: emptyList()
                        publishBatch(res)
                    }
                }
                val cpJob = async {
                    if (prefs.cineproSourceEnabled) {
                        // Streaming per extractor: an early extractor's results
                        // reach the sheet even if a later one hangs to timeout.
                        withTimeoutOrNull(indexerTimeoutMs) {
                            runCatching {
                                CineproSource.findForMetaStreaming(
                                    imdbId = item.imdbId,
                                    tmdbId = moviedbId,
                                    title = item.title,
                                    year = item.year,
                                    isSeries = isSeries,
                                    season = season,
                                    episode = episode,
                                ) { batch ->
                                    publishBatch(batch)
                                }
                            }
                        }
                    }
                }
                val cxJob = async {
                    if (prefs.cinextmaSourceEnabled) {
                        val res = withTimeoutOrNull(indexerTimeoutMs) {
                            runCatching {
                                CinextmaSource.findForMeta(
                                    imdbId = item.imdbId,
                                    title = item.title,
                                    year = item.year,
                                    season = season,
                                    episode = episode,
                                    tmdbId = moviedbId,
                                )
                            }.getOrDefault(emptyList())
                        } ?: emptyList()
                        publishBatch(res)
                    }
                }
                val vmgJob = async {
                    if (prefs.vidsrcMoonGetterEnabled) {
                        // VidSrc embed -> iframe host -> MoonGetter extraction is a
                        // multi-request chain, so it gets the addon-sized budget
                        // rather than the single-shot indexer one.
                        val res = withTimeoutOrNull(addonTimeoutMs) {
                            runCatching {
                                VidSrcMoonGetterSource.fetchStreams(
                                    tmdbId = moviedbId,
                                    isSeries = isSeries,
                                    season = season,
                                    episode = episode,
                                    imdbId = item.imdbId,
                                    title = item.title,
                                    year = item.year,
                                )
                            }.getOrDefault(emptyList())
                        } ?: emptyList()
                        publishBatch(res)
                    }
                }
                val fxJob = async {
                    if (prefs.framextvSourceEnabled) {
                        val res = withTimeoutOrNull(indexerTimeoutMs) {
                            runCatching {
                                FrameXtvSource.findForStreams(
                                    tmdbId = moviedbId,
                                    isSeries = isSeries,
                                    season = season,
                                    episode = episode,
                                )
                            }.getOrDefault(emptyList())
                        } ?: emptyList()
                        publishBatch(res)
                    }
                }
                val cjJob = async {
                    if (prefs.cinejoySourceEnabled) {
                        val res = withTimeoutOrNull(indexerTimeoutMs) {
                            runCatching {
                                CinejoySource.findForStreams(
                                    tmdbId = moviedbId,
                                    imdbId = item.imdbId,
                                    title = item.title,
                                    year = item.year,
                                    isSeries = isSeries,
                                    season = season,
                                    episode = episode,
                                )
                            }.getOrDefault(emptyList())
                        } ?: emptyList()
                        publishBatch(res)
                    }
                }
                val srvJob = async {
                    // Built-in embed servers (same catalog as fluxWeb). Each is
                    // offered as an external source: resolveAndPlay always tries
                    // UniversalEmbedResolver first, so a static/native stream is
                    // handed to the player engine instead of the WebView.
                    val urls = FluxServerCatalog.embedUrlsFor(
                        tmdbId = moviedbId ?: item.id,
                        type = item.kind.name.lowercase(),
                        imdbId = item.imdbId,
                        season = capturedSeason,
                        episode = capturedEpisode,
                        title = item.title,
                    )
                    publishBatch(urls.map { (server, url) ->
                        FileLink(
                            label = server.name,
                            url = url,
                            host = Util.hostOf(url),
                            sourceLabel = "Flux Servers",
                            externalUrl = url,
                        )
                    })
                }
                val sfxJob = async {
                    if (!safeMode && moviedbId != null) {
                        val res = withTimeoutOrNull(addonTimeoutMs) {
                            runCatching {
                                FluxStreamflixResolver.resolve(
                                    tmdbId = moviedbId,
                                    type = item.kind.name.lowercase(),
                                    season = capturedSeason,
                                    episode = capturedEpisode,
                                    title = item.title,
                                    year = item.year,
                                    imdbId = item.imdbId,
                                )
                            }.getOrDefault(emptyList())
                        } ?: emptyList()
                        publishBatch(res)
                    }
                }
                val providerJob = async {
                    if (!safeMode) {
                        val providerBatch = withTimeoutOrNull(addonTimeoutMs) {
                            val batch = mutableListOf<FileLink>()
                            // MovieBox: public web API returns full-length streams
                            // (the mobile API only serves a 23s placeholder).
                            batch += runCatching {
                                FluxMovieBoxResolver.resolve(item.title, item.year, capturedSeason, capturedEpisode)
                            }.getOrDefault(emptyList())
                            // AniFam: anime episodes via /play and /resolve.
                            batch += runCatching {
                                FluxAniFamResolver.resolve(item.title, capturedSeason, capturedEpisode)
                            }.getOrDefault(emptyList())
                            // MX Player: HLS/DASH from its public web API.
                            batch += runCatching {
                                FluxMxPlayerResolver.resolve(item.title, capturedSeason, capturedEpisode)
                            }.getOrDefault(emptyList())
                            // Castle: AES-encrypted API → HLS.
                            batch += runCatching {
                                FluxCastleResolver.resolve(item.title, capturedSeason, capturedEpisode)
                            }.getOrDefault(emptyList())
                            // PikaShow: signed catalog → embed scraper → m3u8.
                            batch += runCatching {
                                FluxPikaShowResolver.resolve(item.title, capturedSeason, capturedEpisode)
                            }.getOrDefault(emptyList())
                            batch
                        }.orEmpty()
                        publishBatch(providerBatch)
                    }
                }
                aJob.await()
                nJob.await()
                csJob.await()
                hJob.await()
                kJob.await()
                yJob.await()
                knJob.await()
                sbJob.await()
                cxJob.await()
                cpJob.await()
                vmgJob.await()
                fxJob.await()
                cjJob.await()
                srvJob.await()
                sfxJob.await()
                providerJob.await()
            }

            val finalFiles = mergeMutex.withLock {
                val sortedUnboosted = withContext(Dispatchers.Default) {
                        Util.sortStreams(Util.deduplicateStreams(accumulated), decodes4kMain10)
                    }
                val sorted = PreferredSources.boost(sortedUnboosted, preferredSources)
                accumulated.clear()
                accumulated.addAll(sorted)
                sorted
            }
            if (isMine()) {
                detailState = detailState.copy(
                    matchedFiles = finalFiles,
                    loadingStreams = false,
                    resolveError = if (finalFiles.isEmpty() && openSheet) {
                        if (streamIncludeTerms.isNotEmpty() || streamExcludeTerms.isNotEmpty()) {
                            "No streams matched your stream filters. Clear the include/exclude filters in Settings → Sources and try again."
                        } else {
                            "No streams matched on installed Stremio addons, Nuvio plugins, HDHub4u, 4KHDHub, YTS, Knaben, Streambert, or Cinextma."
                        }
                    } else null,
                )
                playerSession?.let { cur ->
                    if (cur.item.id == item.id &&
                        StreamFetchGuard.episodeMatches(capturedSeason, capturedEpisode, cur.episodeLabel)
                    ) {
                        playerSession = cur.copy(sourceFiles = finalFiles.filter { !ExternalEmbedPolicy.isOpenableExternal(it) })
                    }
                }

                // Autoplay prefers a directly playable source (instant
                // native playback); when none exists, an embed pick is
                // still tried — it now resolves natively first and only
                // falls back to the in-app WebView embed player.
                val autoPick = finalFiles.firstOrNull { Util.isPlayableVideoSource(it) }
                    ?: finalFiles.firstOrNull { ExternalEmbedPolicy.isOpenableExternal(it) }
                if (autoPlay && !didAutoPlay && autoPick != null) {
                    didAutoPlay = true
                    resolveAndPlay(autoPick, forceChooser = false, episodeLabel = episodeLabel)
                }
            }
        }
    }

    fun resolveAndPlay(file: FileLink, forceChooser: Boolean = false, episodeLabel: String? = detailState.activeEpisodeLabel) {
        val item = detailState.detail?.item ?: detailState.item ?: return
        if (file.directUrl != null) {
            // A direct pick wins immediately: invalidate any still-running
            // torrent/generic resolve so its completion cannot overwrite
            // this choice (it previously kept the old resolveSeq token).
            resolveJob?.cancel()
            resolveSeq++
            val opt = StreamOption(
                label = file.label,
                url = file.directUrl,
                isHls = file.directIsHls,
                headers = file.directHeaders,
                prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
                subtitles = file.subtitles,
            )
            detailState = detailState.copy(
                resolvedOptions = listOf(opt),
                resolveError = null,
            )
            launchPlayer(item, listOf(opt), 0, episodeLabel)
            return
        }

        if (file.isTorrent) {
            detailState = detailState.copy(
                streamSheetOpen = true,
                resolvingFile = file,
                activeEpisodeLabel = episodeLabel,
                resolveLogs = listOf("torrent · ${file.sourceLabel} · hash ${file.infoHash?.take(10)}…"),
                resolvedOptions = emptyList(),
                resolveError = null,
            )
            resolveJob?.cancel()
            val myToken = ++resolveSeq
            resolveJob = viewModelScope.launch {
                when (
                    val res = DebridResolver.resolveTorrent(
                        file = file,
                        config = prefs.debridConfig(),
                        onLog = { line ->
                            if (myToken == resolveSeq) {
                                detailState = detailState.copy(resolveLogs = detailState.resolveLogs + line)
                            }
                        },
                    )
                ) {
                    is ResolveResult.Success -> {
                        if (myToken == resolveSeq && detailState.item?.id == item.id &&
                                StreamFetchGuard.episodeLabelsMatch(episodeLabel, detailState.activeEpisodeLabel)) {
                            detailState = detailState.copy(resolvedOptions = res.options, resolveError = null)
                            if (autoPlayBest && !forceChooser && res.options.isNotEmpty()) {
                                launchPlayer(item, res.options, 0, episodeLabel)
                            }
                        }
                    }
                    is ResolveResult.Failure -> {
                        if (myToken == resolveSeq && detailState.item?.id == item.id &&
                                StreamFetchGuard.episodeLabelsMatch(episodeLabel, detailState.activeEpisodeLabel)) {
                            val cleaned = detailState.matchedFiles.filterNot { it.url == file.url }
                            detailState = detailState.copy(matchedFiles = cleaned, resolveError = res.message)
                        }
                    }
                }
            }
            return
        }

        if (ExternalEmbedPolicy.isOpenableExternal(file)) {
            // Universal embed playback: any embed/external page (VidLink,
            // VidKing, embed.su, VidSrc mirrors, addon externalUrls) first
            // tries to resolve to a NATIVE stream (static mining + iframe/
            // data-api follow + MoonGetter host extraction). Only when that
            // fails does the in-app WebView embed player open, capturing the
            // playlist the page's own player fetches. The remaining embed
            // picks for this title ride along as fallbacks so a dead
            // provider advances to the next instead of dead-ending. The
            // pick wins over any in-flight resolve (mirroring the direct
            // branch): without the cancel/seq bump, the previous
            // torrent/http resolve still held the current token and its
            // late completion auto-played over this pick.
            resolveJob?.cancel()
            val myToken = ++resolveSeq
            val embedUrl = ExternalEmbedPolicy.openableExternalUrl(file) ?: return
            val fallbacks = detailState.matchedFiles
                .filter { it !== file && ExternalEmbedPolicy.isOpenableExternal(it) }
                .mapNotNull { f ->
                    ExternalEmbedPolicy.openableExternalUrl(f)?.let { it to f.label }
                }
                .distinctBy { it.first }
                .take(8)
            detailState = detailState.copy(
                streamSheetOpen = true,
                resolvingFile = file,
                activeEpisodeLabel = episodeLabel,
                resolveLogs = listOf(
                    "embed · ${file.host.ifBlank { file.sourceLabel }} · ${file.label}",
                    "universal · resolving embed to a native stream…",
                ),
                resolvedOptions = emptyList(),
                resolveError = null,
            )
            resolveJob = viewModelScope.launch {
                // Short native attempt: static/MoonGetter resolution succeeds
                // in 1-3s when it can at all. A 25s budget here meant the
                // WebView fallback (the only path for encrypted-API embeds
                // like frameXTV/VidLink) opened after up to 25s of a frozen
                // sheet. The embed page itself starts playing in a few
                // seconds once opened.
                val options = withTimeoutOrNull(7_000L) {
                    UniversalEmbedResolver.resolveEmbed(embedUrl, file.label, file.directHeaders)
                }.orEmpty()
                if (myToken != resolveSeq ||
                    !StreamFetchGuard.episodeLabelsMatch(episodeLabel, detailState.activeEpisodeLabel)
                ) return@launch
                if (options.isNotEmpty()) {
                    detailState = detailState.copy(
                        resolvedOptions = options,
                        resolveError = null,
                        resolvingFile = null,
                    )
                    launchPlayer(item, options, 0, episodeLabel, fromEmbed = true)
                } else {
                    embedSession = EmbedSession(
                        item = item,
                        embedUrl = embedUrl,
                        label = file.label,
                        headers = file.directHeaders,
                        episodeLabel = episodeLabel,
                        fallbackEmbeds = fallbacks,
                    )
                    detailState = detailState.copy(
                        streamSheetOpen = false,
                        resolvingFile = null,
                        resolveLogs = listOf("embed · ${file.host.ifBlank { file.sourceLabel }} · ${file.label}"),
                    )
                }
            }
            return
        }

        if (!Util.isPlayableVideoSource(file)) {
            // Same invalidation as above: a removed pick must not leave a
            // still-running resolve holding the current token.
            resolveJob?.cancel()
            resolveSeq++
            val cleaned = detailState.matchedFiles.filterNot { it.url == file.url }
            detailState = detailState.copy(
                matchedFiles = cleaned,
                streamSheetOpen = true,
                resolvingFile = file,
                activeEpisodeLabel = episodeLabel,
                resolveLogs = listOf("skipped · ${file.url}"),
                resolvedOptions = emptyList(),
                resolveError = "Removed non-video source.",
            )
            return
        }

        detailState = detailState.copy(
            streamSheetOpen = true,
            resolvingFile = file,
            activeEpisodeLabel = episodeLabel,
            resolveLogs = listOf("start · ${file.sourceLabel.ifBlank { file.host }} · ${file.label}"),
            resolvedOptions = emptyList(),
            resolveError = null,
        )
        resolveJob?.cancel()
        val myToken = ++resolveSeq
        resolveJob = viewModelScope.launch {
            val result = resolver.resolve(
                fileUrl = file.url,
                referer = item.id.takeIf { it.startsWith("http") },
                hintPrefersMpv = file.likelyHevc10Bit,
                onLog = { line: String ->
                    if (myToken == resolveSeq) {
                        detailState = detailState.copy(resolveLogs = detailState.resolveLogs + line)
                    }
                },
            )
            when (result) {
                is ResolveResult.Success -> {
                    if (myToken == resolveSeq && detailState.item?.id == item.id &&
                                StreamFetchGuard.episodeLabelsMatch(episodeLabel, detailState.activeEpisodeLabel)) {
                        detailState = detailState.copy(
                            resolvedOptions = result.options,
                            resolveError = null,
                        )
                        if (autoPlayBest && !forceChooser && result.options.isNotEmpty()) {
                            launchPlayer(item, result.options, 0, episodeLabel)
                        }
                    }
                }
                is ResolveResult.Failure -> {
                    if (myToken == resolveSeq && detailState.item?.id == item.id &&
                                StreamFetchGuard.episodeLabelsMatch(episodeLabel, detailState.activeEpisodeLabel)) {
                        val cleaned = detailState.matchedFiles.filterNot { it.url == file.url }
                        detailState = detailState.copy(matchedFiles = cleaned, resolveError = result.message)
                    }
                }
            }
        }
    }

    /**
     * Plays a user-pasted magnet or http(s) stream URL through the same
     * resolve machinery as a picked stream ([resolveAndPlay] torrent/http
     * paths, honoring the Auto-Play preference). A minimal stub item (title
     * from the magnet display name or the URL host/path tail) stands in for
     * the absent detail; invalid input surfaces via [deepLinkBanner].
     */
    fun openPastedStreamUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            deepLinkBanner = "Paste a magnet or http(s) stream URL first."
            return
        }
        if (PastedStream.isMagnet(trimmed)) {
            val infoHash = Util.extractInfoHash(trimmed)
            if (infoHash.isNullOrBlank()) {
                deepLinkBanner = "Invalid magnet link — no info hash found."
                return
            }
            val parsed = MagnetParser.parseMagnet(trimmed)
            val title = parsed?.displayName?.takeIf { it.isNotBlank() } ?: "Pasted magnet"
            val file = FileLink(
                label = title,
                url = trimmed,
                host = "Pasted URL",
                sourceLabel = "Pasted URL",
                infoHash = infoHash,
                trackers = parsed?.trackers.orEmpty(),
            )
            val stub = MediaItem(
                id = "pasted:$infoHash",
                title = title,
                poster = null,
                source = SourceId.CINEMETA,
                kind = MediaKind.MOVIE,
            )
            deepLinkBanner = null
            // Fresh detail state: a stale activeEpisodeLabel from a previous
            // detail would fail resolveAndPlay's episode-match check and
            // silently drop the resolved playback.
            detailState = DetailUiState(item = stub, matchedFiles = listOf(file))
            resolveAndPlay(file, forceChooser = false, episodeLabel = null)
            return
        }
        if (PastedStream.isHttp(trimmed)) {
            val host = PastedStream.hostFor(trimmed)
            if (host.isBlank()) {
                deepLinkBanner = "Invalid URL — missing host."
                return
            }
            val title = PastedStream.titleFor(trimmed)
            val file = FileLink(
                label = title,
                url = trimmed,
                host = host,
                sourceLabel = "Pasted URL",
                likelyHevc10Bit = PastedStream.looksHevc10Bit(trimmed),
            )
            val stub = MediaItem(
                id = trimmed,
                title = title,
                poster = null,
                source = SourceId.CINEMETA,
                kind = MediaKind.MOVIE,
            )
            deepLinkBanner = null
            detailState = DetailUiState(item = stub, matchedFiles = listOf(file))
            resolveAndPlay(file, forceChooser = false, episodeLabel = null)
            return
        }
        deepLinkBanner = "Unsupported link — paste a magnet: or http(s) URL."
    }

    fun openStreamSheet() {
        detailState = detailState.copy(streamSheetOpen = true)
        if (detailState.matchedFiles.isEmpty() && !detailState.loadingStreams) {
            playPrimaryOrEpisode(openSheetOnly = true)
        }
    }

    fun refreshStreamsForCurrent() {
        val item = detailState.detail?.item ?: detailState.item ?: return
        val season = if (item.kind == MediaKind.SERIES) detailState.selectedSeason else null
        val ep = if (item.kind == MediaKind.SERIES) {
            detailState.detail?.episodes?.firstOrNull { it.season == detailState.selectedSeason }?.episode ?: 1
        } else null
        fetchStreamsForDetail(
            item = item,
            season = season,
            episode = ep,
            episodeLabel = detailState.activeEpisodeLabel,
            openSheet = true,
            autoPlay = false,
        )
    }

    fun consumeDeepLinkNavigation() {
        requestSwitchToSettings = false
    }

    fun openSettingsSection(dest: SettingsDestination) {
        requestedSettingsDest = dest
    }

    fun consumeSettingsDestination() {
        requestedSettingsDest = null
    }

    fun dismissDeepLinkBanner() {
        deepLinkBanner = null
    }

    fun handleInstallDeepLink(rawUri: String?) {
        val webSetup = com.dwip.flux.data.WebSetupTransfer.parseSetupLink(rawUri)
        if (webSetup != null) {
            pendingWebSetupTransfer = WebSetupTransferRequest(
                id = webSetup.id,
                targetUrl = webSetup.targetUrl,
                hostDisplay = webSetup.hostDisplay,
                addonCount = addons.size,
                pluginCount = nuvioPlugins.size + cloudStreamPlugins.size,
                customListCount = customLists.size + smartPlaylists.size,
                watchedCount = watchedRecords.size.coerceAtLeast(watchedIds.size),
                watchlistCount = watchlist.size,
                historyCount = history.size,
            )
            return
        }
        val installUrl = StremioAddonClient.extractInstallUrlFromIntent(rawUri) ?: return
        val isLikelyNuvio = rawUri?.startsWith("nuvio://", true) == true ||
            installUrl.contains("nuvio", true) ||
            installUrl.contains("providers", true)
        // Confirmation gate: the link is attacker-controlled input (any
        // browsable page can fire it). Stage it; install only after the
        // user confirms the host/type in the dialog. A second link while
        // one is pending replaces the staged request (latest click wins).
        val host = runCatching { Uri.parse(installUrl).host }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: installUrl.substringAfter("://", installUrl).substringBefore('/')
        pendingDeepLinkInstall = DeepLinkInstallRequest(
            url = installUrl,
            host = host,
            likelyPluginRepo = isLikelyNuvio,
        )
    }

    fun confirmPendingDeepLinkInstall() {
        val pending = pendingDeepLinkInstall ?: return
        pendingDeepLinkInstall = null
        requestedSettingsDest = if (pending.likelyPluginRepo) SettingsDestination.PLUGINS else SettingsDestination.ADDONS
        // Don't yank the user out of playback: the switch-to-Settings effect closes the
        // player/detail. Install in the background and let the banner guide navigation.
        requestSwitchToSettings = playerSession == null
        deepLinkBanner = "Installing from link…"
        installAddon(pending.url, navigateOnSuccess = true)
    }

    fun dismissPendingDeepLinkInstall() {
        pendingDeepLinkInstall = null
        deepLinkBanner = "Install cancelled — nothing was added."
    }

    fun confirmPendingWebSetupTransfer() {
        val pending = pendingWebSetupTransfer ?: return
        pendingWebSetupTransfer = null
        deepLinkBanner = "Sending full setup to FluxWeb (${pending.hostDisplay})…"
        viewModelScope.launch {
            val payload = com.dwip.flux.data.WebSetupTransfer.buildPayloadJson(
                addons = addons,
                nuvioPlugins = nuvioPlugins,
                cloudStreamPlugins = cloudStreamPlugins,
                accounts = com.dwip.flux.data.WebSetupTransfer.AccountsSnapshot(
                    realDebridKey = prefs.realDebridKey,
                    torBoxKey = prefs.torBoxKey,
                    allDebridKey = prefs.allDebridKey,
                    premiumizeKey = prefs.premiumizeKey,
                    torrServeUrl = prefs.torrServeUrl,
                    tmdbApiKey = prefs.tmdbApiKey,
                    subdlApiKey = prefs.subdlApiKey,
                    auddApiToken = prefs.auddApiToken,
                    traktUsername = prefs.traktUsername,
                    traktAccessToken = prefs.traktAccessToken,
                    traktRefreshToken = prefs.traktRefreshToken,
                    traktClientId = prefs.traktClientId,
                    traktClientSecret = prefs.traktClientSecret,
                    simklClientId = prefs.simklClientId,
                    simklAccessToken = prefs.simklAccessToken,
                    anilistAccessToken = prefs.anilistAccessToken,
                    stremioCoreAuthKey = prefs.stremioCoreAuthKey,
                    stremioCoreEmail = prefs.stremioCoreEmail,
                ),
                settings = com.dwip.flux.data.WebSetupTransfer.SettingsSnapshot(
                    subtitleLang = prefs.preferredSubtitleLanguage,
                    subtitleFontSizePx = (prefs.subtitleStyle.fontSizeSp * 1.2f).toInt(),
                    autoplay = prefs.autoPlayBest,
                    autoPlayNextEpisode = prefs.autoPlayNextEpisode,
                    streamIncludeText = prefs.streamIncludeText,
                    streamExcludeText = prefs.streamExcludeText,
                    defaultLanguage = prefs.defaultLanguage,
                    engineMode = prefs.engineMode.name,
                    themePreset = prefs.themePreset.name,
                    safeModeEnabled = prefs.safeModeEnabled,
                    nuvioPluginsEnabled = prefs.nuvioPluginsEnabled,
                    nuvioGroupByRepo = prefs.nuvioGroupByRepo,
                    cloudStreamEnabled = prefs.cloudStreamEnabled,
                    playerDefaultAudioLangHint = prefs.playerDefaultAudioLangHint,
                    playerDefaultSubLangHint = prefs.playerDefaultSubLangHint,
                    playerDefaultSubDelaySec = prefs.playerDefaultSubDelaySec,
                    playerDefaultAudioDelayMs = prefs.playerDefaultAudioDelayMs,
                    preferredSourceLabels = prefs.preferredSourceLabels,
                    sourceToggles = sourceToggles,
                    subtitleStyle = prefs.subtitleStyle,
                    playerAudioConfig = prefs.playerAudioConfig,
                ),
                watchlist = watchlist,
                history = history,
                providerUrls = com.dwip.flux.data.WebSetupTransfer.ProviderUrlsSnapshot(
                    hdhub = prefs.hdhubBaseUrl,
                    fourK = prefs.fourKBaseUrl,
                    yts = prefs.ytsBaseUrl,
                    knaben = prefs.knabenBaseUrl,
                    framextv = prefs.framextvBaseUrl,
                    cinejoy = prefs.cinejoyBaseUrl,
                    moviebox = prefs.movieboxBaseUrl,
                    castle = prefs.castleBaseUrl,
                    anifam = prefs.anifamBaseUrl,
                    pikashow = prefs.pikashowBaseUrl,
                    mxplayer = prefs.mxplayerBaseUrl,
                    embedServers = prefs.embedServersUrl,
                ),
                genericSites = genericSites,
                customLists = customLists,
                smartPlaylists = smartPlaylists,
                favoritePins = prefs.getFavoritePins(),
                subscribedSeriesKeys = prefs.subscribedSeriesKeys,
                shuffleSeriesKeys = prefs.shuffleSeriesKeys,
                dismissedContinueWatchingKeys = prefs.dismissedContinueWatchingKeys,
                watchedIds = watchedIds,
                watchedEpisodes = watchedEpisodes,
                watchedRecords = watchedRecords,
                userRatings = userRatings,
            )
            val result = com.dwip.flux.data.WebSetupTransfer.postPayload(pending.targetUrl, payload)
            deepLinkBanner = result.fold(
                onSuccess = { "Full setup sent to FluxWeb (${pending.hostDisplay})." },
                onFailure = { err -> err.message ?: "Failed to send setup to FluxWeb." },
            )
        }
    }

    fun dismissPendingWebSetupTransfer() {
        pendingWebSetupTransfer = null
        deepLinkBanner = "FluxWeb transfer cancelled."
    }

    fun dismissStreamSheet() {
        playFromBeginningOnce = false
        resolveJob?.cancel()
        resolveSeq++
        if (playerSession == null) {
            TorrentStreamEngine.stop()
        }
        detailState = detailState.copy(
            streamSheetOpen = false,
            resolvingFile = null,
            resolveLogs = emptyList(),
            resolvedOptions = emptyList(),
            resolveError = null,
        )
    }

    fun launchPlayer(
        item: MediaItem,
        options: List<StreamOption>,
        index: Int,
        episodeLabel: String? = detailState.activeEpisodeLabel,
        fromEmbed: Boolean = false,
    ) {
        if (options.isEmpty()) return
        // Per-launch resets: duration fallback and stream stamping must not
        // leak the previous session's values into this one.
        lastKnownDurationMs = 0L
        playbackProfileGeneration = profileGeneration
        // A new session supersedes any in-flight failover/manual source
        // switch and next-episode prefetch for the previous session, and
        // resets the failover dedupe window for the new playback.
        playerSourceJob?.cancel()
        playerSourceSeq++
        bingePrefetchJob?.cancel()
        failedFailoverKeys.clear()
        lastFailoverAtMs = 0L
        lastFailoverKey = null
        // Episode labels are written in differing formats ("S2 E3" from
        // next-episode paths, "S02E03 · Title" from detail), so exact string
        // equality missed valid resumes; compare parsed (season, episode).
        var resumeMs = history.firstOrNull { entry ->
            entry.item.id == item.id && !entry.isNextUp &&
                StreamFetchGuard.episodeLabelsMatch(entry.episodeLabel, episodeLabel)
        }?.positionMs ?: 0L
        if (playFromBeginningOnce) {
            playFromBeginningOnce = false
            resumeMs = 0L
        }
        val detail = detailState.detail
        val isSeries = item.kind == MediaKind.SERIES
        val epSeason = episodeLabel?.let { Regex("S(\\d+)\\s*E(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?: if (isSeries) detailState.selectedSeason else null
        val epNum = episodeLabel?.let { Regex("S(\\d+)\\s*E(\\d+)").find(it)?.groupValues?.get(2)?.toIntOrNull() }
            ?: if (isSeries) detail?.episodes?.firstOrNull { it.season == detailState.selectedSeason }?.episode else null

        val upcomingEp = if (epSeason != null && epNum != null) findAdjacentEpisode(epSeason, epNum, +1) else null
        val upcomingLabel = upcomingEp?.let { "S${it.season} E${it.episode}" }
        val prefetchKey = upcomingEp?.let { "${item.id}|S${it.season}E${it.episode}" }

        playerSession = PlayerSession(
            item = item,
            options = options,
            activeIndex = index.coerceIn(0, (options.size - 1).coerceAtLeast(0)),
            fromEmbed = fromEmbed,
            resumePositionMs = resumeMs,
            episodeLabel = episodeLabel,
            engineMode = engineMode,
            advisories = detail?.advisories.orEmpty(),
            synopsis = detail?.synopsis ?: item.overview,
            sourceFiles = detailState.matchedFiles.filter { !ExternalEmbedPolicy.isOpenableExternal(it) },
            activeSeason = epSeason,
            activeEpisode = epNum,
            nextEpisodeLabel = upcomingLabel,
            nextEpisodePrefetched = prefetchKey != null && prefetchedNextEpisode?.key == prefetchKey,
        )

        val imdb = item.imdbId ?: item.id.takeIf { it.startsWith("tt") }
        introFetchJob?.cancel()
        introFetchJob = viewModelScope.launch {
            val segments = runCatching {
                IntroSkipClient.fetchSegments(imdb, epSeason, epNum)
            }.getOrDefault(IntroSkipData())
            if (segments.all.isNotEmpty()) {
                playerSession?.let { cur ->
                    if (cur.item.id == item.id && cur.activeSeason == epSeason && cur.activeEpisode == epNum) {
                        playerSession = cur.copy(introSkipData = segments)
                    }
                }
            }
        }

        subtitleFetchJob?.cancel()
        subtitleFetchJob = viewModelScope.launch {
            // Preferred language first (stable), so the player's track list
            // leads with it regardless of addon return order.
            val externalSubs = SubtitleLanguagePreference.orderByPreferred(
                runCatching {
                    StremioAddonClient.fetchAddonSubtitles(addons, item, epSeason, epNum, subdlApiKey = prefs.subdlApiKey)
                }.getOrDefault(emptyList()),
                preferredSubtitleLanguage,
            )
            playerSession?.let { cur ->
                // Same episode guard as the intro fetch above: without
                // it, a slow subtitle fetch for episode N lands on
                // episode N+1 of the same series. An empty result still
                // replaces stale subtitles from the previous episode.
                if (cur.item.id == item.id && cur.activeSeason == epSeason && cur.activeEpisode == epNum) {
                    playerSession = cur.copy(externalSubtitles = externalSubs)
                }
            }
        }
    }

    private fun findAdjacentEpisode(season: Int, episode: Int, delta: Int): EpisodeItem? {
        val eps = detailState.detail?.episodes.orEmpty().sortedWith(compareBy({ it.season }, { it.episode }))
        if (eps.isEmpty()) return null
        val idx = eps.indexOfFirst { it.season == season && it.episode == episode }
        return if (idx >= 0) eps.getOrNull(idx + delta) else null
    }

    /**
     * Auto failover: when the current stream fails to open or errors out during playback,
     * step through remaining StreamOptions first, then resolve the next unused FileLink in
     * [PlayerSession.sourceFiles] until one actually plays (up to 6 fallback attempts).
     */
    /**
     * Auto-clears a success failover banner ("Playing backup: …" /
     * "Auto-failover: …") after a few seconds so it does not stick on screen
     * for the whole session. Guarded by exact banner text + item, so a newer
     * banner (another failover, an error) is never cleared by an older timer,
     * and a closed/replaced session is left alone.
     */
    private fun scheduleFailoverBannerClear(expectedBanner: String, itemId: String) {
        if (!FailoverBannerPolicy.shouldAutoClear(expectedBanner)) return
        viewModelScope.launch {
            delay(4_000L)
            playerSession?.let { cur ->
                if (cur.item.id == itemId && cur.failoverBanner == expectedBanner) {
                    playerSession = cur.copy(failoverBanner = null)
                }
            }
        }
    }

    fun tryAutoFailover(failedReason: String, resumeAtMs: Long) {
        val session = playerSession ?: return
        val failKey = session.options.getOrNull(session.activeIndex)?.url
            ?: "${session.item.id}|${session.episodeLabel}"
        val nowMs = System.currentTimeMillis()
        if (!FailoverGuard.shouldFailover(lastFailoverAtMs, lastFailoverKey, nowMs, failKey)) {
            playerSession = session.copy(failoverBanner = failedReason)
            return
        }
        lastFailoverAtMs = nowMs
        lastFailoverKey = failKey

        val curOpt = session.options.getOrNull(session.activeIndex)
        if (curOpt != null) failedFailoverKeys += curOpt.url

        if (session.activeIndex + 1 < session.options.size) {
            val nextOpt = session.options[session.activeIndex + 1]
            val banner = "Auto-failover: ${nextOpt.label}"
            playerSession = session.copy(
                activeIndex = session.activeIndex + 1,
                resumePositionMs = resumeAtMs,
                failoverBanner = banner,
                failoverExhausted = false,
            )
            scheduleFailoverBannerClear(banner, session.item.id)
            return
        }

        val candidates = if (session.fromEmbed) {
            // A user-chosen embed is a specific source. Falling through to
            // unrelated providers' streams made it look like the embed
            // "didn't work" while a backup silently played instead.
            emptyList()
        } else {
            session.sourceFiles.filter { f ->
                val key = f.directUrl ?: f.url
                key !in failedFailoverKeys && Util.isPlayableVideoSource(f)
            }.take(6)
        }

        if (candidates.isEmpty()) {
            // Terminal: nothing left to try. Flag it so the player shows a
            // real error instead of re-firing the watchdog forever while
            // its banner flaps (PlayerScreen cannot derive this from raw
            // option/source counts, which never shrink to zero).
            playerSession = session.copy(
                failoverBanner = if (session.fromEmbed) {
                    "This embed's stream could not be played. Try another source."
                } else failedReason,
                failoverExhausted = true,
            )
            return
        }
        if (session.switchingSource) {
            playerSession = session.copy(failoverBanner = failedReason)
            return
        }

        playerSourceJob?.cancel()
        val mySourceSeq = ++playerSourceSeq
        val expectedUrl = session.options.getOrNull(session.activeIndex)?.url
        playerSourceJob = viewModelScope.launch {
            // The session this failover belongs to. If the user switches
            // episode/source/item meanwhile (playNextEpisodeInPlayer and
            // launchPlayer bump playerSourceSeq; a manual option switch
            // cancels this job), publishing would overwrite the new
            // session with this episode's backup source.
            fun stillCurrent(cur: PlayerSession): Boolean =
                mySourceSeq == playerSourceSeq &&
                    cur.item.id == session.item.id &&
                    cur.activeSeason == session.activeSeason &&
                    cur.activeEpisode == session.activeEpisode &&
                    (expectedUrl == null || cur.options.getOrNull(cur.activeIndex)?.url == expectedUrl)
            try {
            for ((idx, file) in candidates.withIndex()) {
                val fileKey = file.directUrl ?: file.url
                val latestBefore = playerSession ?: return@launch
                if (!stillCurrent(latestBefore)) return@launch
                playerSession = latestBefore.copy(
                    switchingSource = true,
                    failoverBanner = "Source failed · trying backup ${idx + 1}/${candidates.size} (${file.sourceLabel.ifBlank { file.host }})…",
                )
                // Per-candidate deadline: one hanging backup must not pin
                // switchingSource (and silence the watchdog) for minutes.
                val resolved: List<StreamOption> = withTimeoutOrNull(45_000L) {
                    when {
                    file.directUrl != null -> listOf(
                        StreamOption(
                            label = file.label,
                            url = file.directUrl,
                            isHls = file.directIsHls,
                            headers = file.directHeaders,
                            prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
                            subtitles = file.subtitles,
                        ),
                    )
                    file.isTorrent -> {
                        TorrentStreamEngine.stop()
                        when (val res = DebridResolver.resolveTorrent(file, prefs.debridConfig()) {}) {
                            is ResolveResult.Success -> res.options
                            is ResolveResult.Failure -> emptyList()
                        }
                    }
                    else -> {
                        when (val res = resolver.resolve(file.url, latestBefore.item.id.takeIf { it.startsWith("http") }, file.likelyHevc10Bit) {}) {
                            is ResolveResult.Success -> res.options
                            is ResolveResult.Failure -> emptyList()
                        }
                    }
                    }
                }?.filter { it.url !in failedFailoverKeys } ?: emptyList()
                // Mark this candidate failed only AFTER building/filtering
                // its options: for direct-CDN files the option url IS
                // fileKey, so adding it beforehand filtered every direct
                // backup out and failover always reported total failure.
                failedFailoverKeys += fileKey

                val latestAfter = playerSession ?: return@launch
                if (!stillCurrent(latestAfter)) return@launch
                if (resolved.isNotEmpty()) {
                    val banner = "Playing backup: ${file.sourceLabel.ifBlank { file.host }} · ${file.quality ?: "Stream"}"
                    playerSession = latestAfter.copy(
                        options = resolved,
                        activeIndex = 0,
                        resumePositionMs = resumeAtMs,
                        switchingSource = false,
                        failoverBanner = banner,
                        failoverExhausted = false,
                    )
                    scheduleFailoverBannerClear(banner, latestAfter.item.id)
                    return@launch
                }
            }
            playerSession?.let { cur ->
                if (stillCurrent(cur)) {
                    playerSession = cur.copy(
                        switchingSource = false,
                        failoverBanner = "All backup sources failed ($failedReason)",
                        failoverExhausted = true,
                    )
                }
            }
            } finally {
                // Guarantee the watchdog is never left silenced: if this job
                // exits any other way (exception, timeout), clear the flag
                // on a still-current session. Success publishes already
                // cleared it (and changed the active URL, so stillCurrent
                // is false then) — this is a no-op in the happy path.
                playerSession?.let { cur ->
                    if (cur.switchingSource && stillCurrent(cur)) {
                        playerSession = cur.copy(switchingSource = false)
                    }
                }
            }
        }
    }

    /**
     * Switches directly to the next episode inside the player. If Binge Mode already prefetched
     * it at >= 85% completion, playback starts in < 1 second without returning to the details sheet.
     * UI entry points should go through [openNextEpisodeStreamSelection], which gates this
     * behind the opt-in autoplay pref; calling this directly bypasses that decision.
     */
    fun playNextEpisodeInPlayer() {
        val session = playerSession ?: return
        val s = session.activeSeason ?: return
        val e = session.activeEpisode ?: return
        val nextEp = findAdjacentEpisode(s, e, +1) ?: return
        val epLabel = "S${nextEp.season} E${nextEp.episode}"
        val key = "${session.item.id}|S${nextEp.season}E${nextEp.episode}"
        val cached = prefetchedNextEpisode?.takeIf { it.key == key && it.options.isNotEmpty() }
        if (cached != null) {
            // Consuming the prefetch supersedes in-flight source switches /
            // stream fetches for the episode being left, and re-arms the
            // prefetch dedupe key so the following episode can prefetch.
            playerSourceJob?.cancel()
            playerSourceSeq++
            bingePrefetchJob?.cancel()
            streamFetchSeq++
            failedFailoverKeys.clear()
            lastFailoverAtMs = 0L
            lastFailoverKey = null
            lastPrefetchRequestedKey = null
            prefetchedNextEpisode = null
            val upcomingAfter = findAdjacentEpisode(nextEp.season, nextEp.episode, +1)
            playerSession = PlayerSession(
                item = session.item,
                options = cached.options,
                activeIndex = 0,
                resumePositionMs = 0L,
                episodeLabel = epLabel,
                engineMode = engineMode,
                advisories = session.advisories,
                synopsis = nextEp.overview ?: session.synopsis,
                sourceFiles = cached.sourceFiles,
                activeSeason = nextEp.season,
                activeEpisode = nextEp.episode,
                introSkipData = cached.introSkipData,
                nextEpisodeLabel = upcomingAfter?.let { "S${it.season} E${it.episode}" },
                nextEpisodePrefetched = false,
            )
            detailState = detailState.copy(activeEpisodeLabel = epLabel, selectedSeason = nextEp.season, matchedFiles = cached.sourceFiles)
            subtitleFetchJob?.cancel()
            subtitleFetchJob = viewModelScope.launch {
                val externalSubs = SubtitleLanguagePreference.orderByPreferred(
                    runCatching {
                        StremioAddonClient.fetchAddonSubtitles(addons, session.item, nextEp.season, nextEp.episode, subdlApiKey = prefs.subdlApiKey)
                    }.getOrDefault(emptyList()),
                    preferredSubtitleLanguage,
                )
                playerSession?.let { cur ->
                    if (cur.item.id == session.item.id &&
                        cur.activeSeason == nextEp.season &&
                        cur.activeEpisode == nextEp.episode
                    ) {
                        playerSession = cur.copy(externalSubtitles = externalSubs)
                    }
                }
            }
            return
        }

        closePlayer()
        playPrimaryOrEpisode(nextEp, openSheetOnly = false)
    }

    /**
     * Next-episode click handler. Manual stream selection is the default
     * (autoplay is opt-in, see [autoPlayNextEpisode]): only when the user
     * enabled autoplay AND binge prefetch already resolved options for the
     * adjacent episode do we launch them directly in the player — otherwise
     * this opens Detail's stream sheet for the adjacent episode via
     * [openManualStreamsDirect] and never blocks waiting for a resolve.
     */
    /**
     * "Skip Outro" marks the current episode complete and advances Continue
     * Watching to the next episode, even when playback never crossed the 80%
     * completion threshold (the user is explicitly saying the episode is done).
     */
    fun markCurrentEpisodeComplete() {
        val session = playerSession ?: return
        val season = session.activeSeason ?: return
        val episode = session.activeEpisode ?: return
        val item = session.item
        val itemKey = ContinueWatchingPolicy.keyFor(item)
        val epKey = TraktClient.formatEpisodeKey(season, episode)
        if (epKey !in (watchedEpisodes[itemKey].orEmpty())) {
            val candidateEpisodes = LibraryWritePolicy.episodeWatchedUpdated(watchedEpisodes, itemKey, epKey, true)
            watchedEpisodes = candidateEpisodes
            val candidateRecords = LibraryWritePolicy.recordsUpserted(
                watchedRecords,
                WatchedMediaRecord(
                    item = item,
                    plays = candidateEpisodes[itemKey]?.size ?: 1,
                    watchedEpisodesCount = candidateEpisodes[itemKey]?.size ?: 1,
                    totalEpisodesCount = detailState.detail?.episodes?.size ?: 0,
                    runtimeMinutes = (candidateEpisodes[itemKey]?.size ?: 1) * 42,
                    lastWatchedAtMs = System.currentTimeMillis(),
                ),
            )
            watchedRecords = candidateRecords
            enqueueLibraryPersist("episodes") {
                prefs.saveWatchedEpisodes(candidateEpisodes)
                prefs.saveWatchedRecords(candidateRecords)
            }
        }
        viewModelScope.launch { advanceNextUpAfterEpisode(item, season, episode) }
    }

    fun openNextEpisodeStreamSelection() {
        val session = playerSession ?: return
        val s = session.activeSeason ?: return
        val e = session.activeEpisode ?: return
        // Skipping the outro / jumping to the next episode: immediately drop
        // the old episode from Continue Watching and advance to the next one.
        viewModelScope.launch { advanceNextUpAfterEpisode(session.item, s, e) }
        val nextEp = findAdjacentEpisode(s, e, +1) ?: return
        if (hasPrefetchedNextEpisodeReady(session, nextEp)) {
            playNextEpisodeInPlayer()
            return
        }
        val epLabel = "S${nextEp.season} E${nextEp.episode}"
        val item = session.item
        closePlayer()
        openManualStreamsDirect(
            item,
            season = nextEp.season,
            episode = nextEp.episode,
            episodeLabel = epLabel,
        )
    }

    /**
     * True only when autoplay is enabled and the binge prefetch for
     * [nextEp] has already resolved playable options (same key/options
     * check [playNextEpisodeInPlayer] itself performs), so the direct
     * launch can never fall into its unresolved-fetch path from here.
     */
    private fun hasPrefetchedNextEpisodeReady(session: PlayerSession, nextEp: EpisodeItem): Boolean {
        val key = "${session.item.id}|S${nextEp.season}E${nextEp.episode}"
        val ready = prefetchedNextEpisode?.takeIf { it.key == key }?.options?.isNotEmpty() == true
        return AutoplayNextEpisodePolicy.decide(autoPlayNextEpisode, ready) ==
            AutoplayNextEpisodePolicy.Action.PLAY_PREFETCHED
    }

    private fun prefetchNextEpisodeIfNeeded(item: MediaItem, season: Int, episode: Int) {
        // Background prefetch burns mobile data for a maybe-next episode;
        // skip it entirely on metered connections.
        if (Util.isMeteredConnection(FluxApp.instance)) return
        val nextEp = findAdjacentEpisode(season, episode, +1) ?: return
        val key = "${item.id}|S${nextEp.season}E${nextEp.episode}"
        if (lastPrefetchRequestedKey == key) return
        lastPrefetchRequestedKey = key

        bingePrefetchJob?.cancel()
        bingePrefetchJob = viewModelScope.launch {
            runCatching {
                val moviedbId = detailState.detail?.moviedbId
                val aRes = StremioAddonClient.fetchAddonStreams(addons, item, moviedbId, nextEp.season, nextEp.episode)
                // Safe Mode skips plugin jobs here too (background prefetch).
                val nRes = if (nuvioPluginsEnabled && !safeModeEnabled) {
                    NuvioPluginClient.fetchPluginStreams(
                        nuvioPlugins, moviedbId, item.kind, nextEp.season, nextEp.episode,
                        imdbId = item.imdbId, title = item.title, year = item.year,
                    )
                } else emptyList()
                val csRes = mutableListOf<FileLink>()
                if (!safeModeEnabled && cloudStreamEnabled && cloudStreamPlugins.any { it.enabled }) {
                    CloudStreamClient.fetchStreamsStreaming(cloudStreamPlugins, item, nextEp.season, nextEp.episode) { batch ->
                        csRes += batch
                    }
                }
                val vmgRes = if (prefs.vidsrcMoonGetterEnabled) {
                    withTimeoutOrNull(25_000L) {
                        runCatching {
                            VidSrcMoonGetterSource.fetchStreams(
                                tmdbId = moviedbId,
                                isSeries = true,
                                season = nextEp.season,
                                episode = nextEp.episode,
                                imdbId = item.imdbId,
                                title = item.title,
                                year = item.year,
                            )
                        }.getOrDefault(emptyList())
                    } ?: emptyList()
                } else {
                    emptyList()
                }

                // Dedupe+sort of the merged candidate list: this job runs
                // on the main dispatcher, so keep the O(n log n) pass off
                // it (same hop publishBatch already uses).
                val merged = withContext(Dispatchers.Default) {
                    // Same gates as publishBatch: external-only rows can never
                    // play in-player and must not burn resolve attempts.
                    val playable = (aRes + nRes + csRes + vmgRes).filter {
                        ExternalEmbedPolicy.shouldDisplay(it) && !ExternalEmbedPolicy.isOpenableExternal(it)
                    }
                    PreferredSources.boost(
                        Util.sortStreams(
                            Util.deduplicateStreams(playable),
                            DeviceCapabilities.current.decodes4kHevcMain10,
                        ),
                        prefs.preferredSourceLabels,
                    )
                }
                if (merged.isEmpty()) {
                    // Failed prefetch must not block retries for this episode
                    // for the rest of the VM's life (replay reaches 85% again).
                    if (lastPrefetchRequestedKey == key) lastPrefetchRequestedKey = null
                    return@runCatching
                }

                var resolvedOpts: List<StreamOption> = emptyList()
                for (cand in merged.take(8)) {
                    resolvedOpts = when {
                        cand.directUrl != null -> listOf(
                            StreamOption(
                                label = cand.label,
                                url = cand.directUrl,
                                isHls = cand.directIsHls,
                                headers = cand.directHeaders,
                                prefersMpv = DeviceCapabilities.prefersMpvFor(cand.label + " " + cand.url, cand.likelyHevc10Bit),
                                subtitles = cand.subtitles,
                            ),
                        )
                        cand.isTorrent && prefs.debridConfig().hasCloudBrowser -> {
                            // Prefetch must never fall through to the singleton P2P
                            // engine: that would stop the torrent currently playing.
                            when (val r = DebridResolver.resolveTorrent(cand, prefs.debridConfig(), allowP2PFallback = false) {}) {
                                is ResolveResult.Success -> r.options
                                is ResolveResult.Failure -> emptyList()
                            }
                        }
                        !cand.isTorrent && !cand.isExternalOnly -> {
                            when (val r = resolver.resolve(cand.url, item.id.takeIf { it.startsWith("http") }, cand.likelyHevc10Bit) {}) {
                                is ResolveResult.Success -> r.options
                                is ResolveResult.Failure -> emptyList()
                            }
                        }
                        else -> emptyList()
                    }
                    if (resolvedOpts.isNotEmpty()) break
                }

                if (resolvedOpts.isEmpty() && lastPrefetchRequestedKey == key) {
                    lastPrefetchRequestedKey = null
                }
                if (resolvedOpts.isNotEmpty()) {
                    // Blocking fetches above ignore cancellation until they
                    // return, and runCatching swallows the resulting
                    // CancellationException — don't publish a prefetch for
                    // a job that launchPlayer/closePlayer already cancelled.
                    ensureActive()
                    val imdb = item.imdbId ?: item.id.takeIf { it.startsWith("tt") }
                    val intro = IntroSkipClient.fetchSegments(imdb, nextEp.season, nextEp.episode)
                    prefetchedNextEpisode = PrefetchedEpisodeStream(
                        key = key,
                        item = item,
                        season = nextEp.season,
                        episode = nextEp.episode,
                        episodeLabel = "S${nextEp.season} E${nextEp.episode}",
                        options = resolvedOpts,
                        sourceFiles = merged,
                        introSkipData = intro,
                    )
                    playerSession?.let { cur ->
                        if (cur.item.id == item.id && cur.activeSeason == season && cur.activeEpisode == episode) {
                            playerSession = cur.copy(
                                nextEpisodeLabel = "S${nextEp.season} E${nextEp.episode}",
                                nextEpisodePrefetched = true,
                            )
                        }
                    }
                }
            }
        }
    }

    fun switchPlayerOption(index: Int) {
        val session = playerSession ?: return
        if (index !in session.options.indices) return
        if (index == session.activeIndex) return
        // A manual pick supersedes an in-flight failover/manual source
        // switch: cancel it so its late publish cannot overwrite the
        // user's choice (or leave switchingSource stuck on).
        playerSourceJob?.cancel()
        playerSourceSeq++
        playerSession = session.copy(
            activeIndex = index,
            switchingSource = false,
            failoverExhausted = false,
            failoverBanner = FailoverBannerPolicy.bannerAfterManualSwitch(),
        )
    }

    fun switchPlayerSourceFile(file: FileLink, resumeAtMs: Long) {
        val session = playerSession ?: return
        playerSourceJob?.cancel()
        val mySourceSeq = ++playerSourceSeq
        val targetItemId = session.item.id
        val targetSeason = session.activeSeason
        val targetEpisode = session.activeEpisode
        playerSourceJob = viewModelScope.launch {
            try {
            if (mySourceSeq != playerSourceSeq) return@launch
            playerSession = playerSession?.copy(
                switchingSource = true,
                // A manual source pick is the user's explicit "I fixed it":
                // clear any stuck failover banner up front so it cannot
                // survive recovery through the Sources sheet.
                failoverBanner = FailoverBannerPolicy.bannerAfterManualSwitch(),
            )
            val resolved: List<StreamOption> = withTimeoutOrNull(60_000L) {
                when {
                file.directUrl != null -> listOf(
                    StreamOption(
                        label = file.label,
                        url = file.directUrl,
                        isHls = file.directIsHls,
                        headers = file.directHeaders,
                        prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
                        subtitles = file.subtitles,
                    ),
                )
                file.isTorrent -> {
                    TorrentStreamEngine.stop()
                    when (val res = DebridResolver.resolveTorrent(file, prefs.debridConfig()) {}) {
                        is ResolveResult.Success -> res.options
                        is ResolveResult.Failure -> emptyList()
                    }
                }
                else -> {
                    when (val res = resolver.resolve(file.url, session.item.id.takeIf { it.startsWith("http") }, file.likelyHevc10Bit) {}) {
                        is ResolveResult.Success -> res.options
                        is ResolveResult.Failure -> emptyList()
                    }
                }
                }
            } ?: emptyList()
            val latest = playerSession ?: return@launch
            // Episode/item may have changed while resolving (next-episode
            // switch, new launchPlayer): never overwrite that session with
            // this switch's options.
            if (mySourceSeq != playerSourceSeq ||
                latest.item.id != targetItemId ||
                latest.activeSeason != targetSeason ||
                latest.activeEpisode != targetEpisode
            ) return@launch
            val cleanedSources = latest.sourceFiles.filter { (it.directUrl ?: it.url) !in failedFailoverKeys || it.directUrl != null && resolved.any { r -> r.url == it.directUrl } }
            detailState = detailState.copy(
                matchedFiles = detailState.matchedFiles.filter { (it.directUrl ?: it.url) !in failedFailoverKeys || resolved.any { r -> r.url == it.directUrl } },
            )
            playerSession = if (resolved.isNotEmpty()) {
                latest.copy(
                    options = resolved,
                    activeIndex = 0,
                    resumePositionMs = resumeAtMs,
                    sourceFiles = cleanedSources,
                    switchingSource = false,
                    failoverExhausted = false,
                    // Re-assert on the published session too: an auto-failover
                    // job could have raised a banner while resolution ran.
                    failoverBanner = FailoverBannerPolicy.bannerAfterManualSwitch(),
                )
            } else {
                latest.copy(
                    sourceFiles = cleanedSources,
                    switchingSource = false,
                    failoverExhausted = false,
                    failoverBanner = FailoverBannerPolicy.bannerAfterManualSwitch(),
                )
            }
            } finally {
                // Same guarantee as the auto-failover loop: never leave
                // switchingSource set (it silences the stall watchdog) when
                // this job exits by exception/timeout on a current session.
                val cur = playerSession
                if (cur != null && cur.switchingSource &&
                    mySourceSeq == playerSourceSeq &&
                    cur.item.id == targetItemId &&
                    cur.activeSeason == targetSeason &&
                    cur.activeEpisode == targetEpisode
                ) {
                    playerSession = cur.copy(switchingSource = false)
                }
            }
        }
    }

    fun refreshPlayerSources() {
        val session = playerSession ?: return
        fetchStreamsForDetail(
            item = session.item,
            season = session.activeSeason,
            episode = session.activeEpisode,
            episodeLabel = session.episodeLabel,
            openSheet = false,
            autoPlay = false,
        )
    }

    fun savePlaybackProgress(item: MediaItem, positionMs: Long, durationMs: Long, episodeLabel: String? = null) {
        if (durationMs > 0L) lastKnownDurationMs = durationMs
        val ratio = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()) else 0f
        val parsedSeason = episodeLabel?.let { Regex("S(\\d+)\\s*E(\\d+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val parsedEp = episodeLabel?.let { Regex("S(\\d+)\\s*E(\\d+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(2)?.toIntOrNull() }
        val itemKey = item.imdbId ?: item.id

        // Periodic-save throttle (30s per title+episode): completion-zone handling below
        // is idempotent and stays unthrottled; duration<=0 saves (close paths) always persist.
        // A wall clock that jumped backwards (nowMs < last persist) must not
        // throttle forever, mirroring the update-check/FailoverGuard pattern.
        val progressKey = "$itemKey|$episodeLabel"
        val nowMs = System.currentTimeMillis()
        val completionZone = durationMs > 60_000L && ratio >= 0.80f
        val throttled = !completionZone && PlaybackProgressPersistPolicy.isThrottled(
            lastProgressPersistMs, lastProgressKey, progressKey, nowMs, durationMs,
        )
        // The completion zone (>=80%) is exempt from the throttle above so
        // one-time watched/next-up work stays timely, but the history
        // persist further down must not re-run (full history JSON
        // parse+serialize on the main thread) on every 500ms poll tick
        // for the rest of the episode.
        val persistThrottled = PlaybackProgressPersistPolicy.isThrottled(
            lastHistoryPersistMs, lastHistoryPersistKey, progressKey, nowMs, durationMs,
        )
        if (!throttled) {
            lastProgressKey = progressKey
            lastProgressPersistMs = nowMs
        }

        // Hoisted stamp computation: the last-played stream must be captured
        // even when this tick lands inside the persist throttle or the
        // series completion zone (both return early below), or a manual
        // stream switch followed by a prompt exit is never persisted.
        // Duration-less saves reuse the existing entry's duration instead of
        // erasing a known resume to zero progress.
        val existingEntry = history.firstOrNull {
            ContinueWatchingPolicy.keyFor(it) == ContinueWatchingPolicy.keyFor(item) &&
                it.season == parsedSeason && it.episode == parsedEp
        }
        val liveStreamRef = if (playbackProfileGeneration == profileGeneration) {
            playerSession
                ?.takeIf { it.item.id == item.id && (episodeLabel == null || episodeLabel == it.episodeLabel) }
                ?.let { session -> session.options.getOrNull(session.activeIndex) }
                ?.let { PersistedStreamRef.fromStreamOption(it) }
        } else {
            null
        }
        val stampChanged = liveStreamRef != null && liveStreamRef != existingEntry?.lastStream
        val effectiveDurationMs = if (durationMs > 0L) durationMs else existingEntry?.durationMs ?: 0L
        fun persistStampOnly() {
            if (!stampChanged) return
            val stamped = (existingEntry ?: HistoryEntry(
                item = item,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = effectiveDurationMs.coerceAtLeast(0L),
                updatedAt = nowMs,
                episodeLabel = episodeLabel,
                isNextUp = false,
                season = parsedSeason,
                episode = parsedEp,
            )).copy(lastStream = liveStreamRef, updatedAt = nowMs)
            val candidateHistory = LibraryWritePolicy.historySaved(history, stamped)
            history = candidateHistory
            enqueueLibraryPersist("history") { prefs.replaceHistory(candidateHistory) }
        }

        if (!throttled && item.kind == MediaKind.SERIES && parsedSeason != null && parsedEp != null && durationMs > 60_000L && ratio >= 0.85f) {
            prefetchNextEpisodeIfNeeded(item, parsedSeason, parsedEp)
        }

        if (durationMs > 60_000L && ratio >= 0.80f) {
            if (item.kind == MediaKind.SERIES && parsedSeason != null && parsedEp != null) {
                val epKey = TraktClient.formatEpisodeKey(parsedSeason, parsedEp)
                val wasWatched = isEpisodeWatched(itemKey, parsedSeason, parsedEp)
                if (!wasWatched) {
                    val candidateEpisodes = LibraryWritePolicy.episodeWatchedUpdated(watchedEpisodes, itemKey, epKey, true)
                    watchedEpisodes = candidateEpisodes
                    val epCount = candidateEpisodes[itemKey]?.size ?: 1
                    val totalEps = detailState.detail?.episodes?.size ?: 0
                    val candidateRecords = LibraryWritePolicy.recordsUpserted(
                        watchedRecords,
                        WatchedMediaRecord(
                            item = item,
                            plays = epCount,
                            watchedEpisodesCount = epCount,
                            totalEpisodesCount = totalEps,
                            runtimeMinutes = epCount * 42,
                            lastWatchedAtMs = System.currentTimeMillis(),
                        ),
                    )
                    watchedRecords = candidateRecords
                    enqueueLibraryPersist("episodes") {
                        prefs.saveWatchedEpisodes(candidateEpisodes)
                        prefs.saveWatchedRecords(candidateRecords)
                    }
                }
                // This branch runs on every 500ms poll tick past 80%: advance next-up only
                // once per episode, not once per tick (scrobbles are wasWatched-guarded).
                val advanceKey = "$itemKey|S${parsedSeason}E$parsedEp"
                val shouldAdvance = lastAdvanceKey != advanceKey
                if (shouldAdvance) lastAdvanceKey = advanceKey
                // This runs per 500ms tick past 80%: only launch when there's
                // actual one-time work (first scrobble / next-up advance).
                // Scrobbles go through the FIFO remote-write lock (a slow
                // earlier pause must not land after this stop); the local
                // next-up advance runs beside it, not behind its HTTP.
                if (!wasWatched) launchRemoteWrite {
                    if (prefs.isTraktConnected) {
                        TraktClient.scrobble(
                            clientId = prefs.traktClientId,
                            accessToken = prefs.traktAccessToken,
                            item = item,
                            progressPct = 95f,
                            action = "stop",
                            season = parsedSeason,
                            episode = parsedEp,
                            clientSecret = prefs.traktClientSecret,
                            refreshToken = prefs.traktRefreshToken,
                            onTokenRefreshed = ::onTraktTokenRefreshed,
                        )
                    }
                    if (prefs.isSimklConnected) {
                        SimklAndListsClient.scrobblePlayback(prefs.simklClientId, prefs.simklAccessToken, item, 95f, "stop", parsedSeason, parsedEp)
                    }
                    if (prefs.isStremioCoreConnected) {
                        pushStremioLibraryItem(
                            item = item,
                            removed = false,
                            progressMs = durationMs.coerceAtLeast(positionMs),
                            durationMs = durationMs,
                            season = parsedSeason,
                            episode = parsedEp,
                        )
                    }
                }
                if (shouldAdvance) {
                    viewModelScope.launch { advanceNextUpAfterEpisode(item, parsedSeason, parsedEp) }
                }
                // Completion-zone early return must still stamp a manual
                // stream switch that happened since the last persist.
                persistStampOnly()
                return
            } else {
                if (!isItemWatched(item)) {
                    val candidateIds = LibraryWritePolicy.watchedIdUpdated(watchedIds, itemKey, true)
                    watchedIds = candidateIds
                    val candidateRecords = LibraryWritePolicy.recordsUpserted(
                        watchedRecords,
                        WatchedMediaRecord(
                            item = item,
                            plays = 1,
                            watchedEpisodesCount = 1,
                            totalEpisodesCount = 1,
                            runtimeMinutes = (durationMs / 60_000L).toInt().coerceAtLeast(90),
                            lastWatchedAtMs = System.currentTimeMillis(),
                        ),
                    )
                    watchedRecords = candidateRecords
                    enqueueLibraryPersist("watched") {
                        prefs.replaceWatchedIds(candidateIds)
                        prefs.saveWatchedRecords(candidateRecords)
                    }
                    launchRemoteWrite {
                        if (prefs.isTraktConnected) {
                            TraktClient.scrobble(
                                clientId = prefs.traktClientId,
                                accessToken = prefs.traktAccessToken,
                                item = item,
                                progressPct = 95f,
                                action = "stop",
                                clientSecret = prefs.traktClientSecret,
                                refreshToken = prefs.traktRefreshToken,
                                onTokenRefreshed = ::onTraktTokenRefreshed,
                            )
                        }
                        if (prefs.isSimklConnected) {
                            SimklAndListsClient.scrobblePlayback(prefs.simklClientId, prefs.simklAccessToken, item, 95f, "stop")
                        }
                        if (prefs.isStremioCoreConnected) {
                            pushStremioLibraryItem(
                                item = item,
                                removed = false,
                                progressMs = durationMs.coerceAtLeast(positionMs),
                                durationMs = durationMs,
                            )
                        }
                    }
                }
            }
        } else if (!throttled && durationMs > 60_000L && ratio in 0.02f..0.79f) {
            val pct = (ratio * 100f).coerceIn(2f, 79f)
            launchRemoteWrite {
                if (prefs.isTraktConnected) {
                    TraktClient.scrobble(
                        clientId = prefs.traktClientId,
                        accessToken = prefs.traktAccessToken,
                        item = item,
                        progressPct = pct,
                        action = "pause",
                        season = parsedSeason,
                        episode = parsedEp,
                        clientSecret = prefs.traktClientSecret,
                        refreshToken = prefs.traktRefreshToken,
                        onTokenRefreshed = ::onTraktTokenRefreshed,
                    )
                }
                if (prefs.isSimklConnected) {
                    SimklAndListsClient.scrobblePlayback(prefs.simklClientId, prefs.simklAccessToken, item, pct, "pause", parsedSeason, parsedEp)
                }
                if (prefs.isStremioCoreConnected) {
                    pushStremioLibraryItem(
                        item = item,
                        removed = false,
                        progressMs = positionMs,
                        durationMs = durationMs,
                        season = parsedSeason,
                        episode = parsedEp,
                    )
                }
            }
        }

        if ((throttled || persistThrottled) && !stampChanged) return
        lastHistoryPersistKey = progressKey
        lastHistoryPersistMs = nowMs

        playerSession?.let { session ->
            if (session.item.id == item.id && (episodeLabel == null || episodeLabel == session.episodeLabel)) {
                val newPos = positionMs.coerceAtLeast(0L)
                // Duration-less saves come from dying/switching engines whose
                // position can read 0; never let those erase a known resume.
                if (durationMs > 0L || newPos >= session.resumePositionMs) {
                    playerSession = session.copy(resumePositionMs = newPos)
                }
            }
        }

        // Genuine new playback progress re-enters Continue Watching: drop a
        // previous remove-from-Continue-Watching dismissal for this item.
        if (positionMs > 5_000L) {
            val dismissedKey = ContinueWatchingPolicy.keyFor(item)
            if (dismissedKey.isNotBlank() && dismissedKey in dismissedContinueWatchingKeys) {
                val nextDismissed = dismissedContinueWatchingKeys - dismissedKey
                dismissedContinueWatchingKeys = nextDismissed
                enqueueLibraryPersist("history") { prefs.dismissedContinueWatchingKeys = nextDismissed }
            }
        }

        // Stamp the stream actually playing right now (manual picks and
        // in-player switches included, computed hoisted above) so Continue
        // Watching resumes on it after a restart. Saves not tied to the live
        // session preserve the previously stamped ref instead of erasing it,
        // and duration-less saves preserve the known duration.
        val currentEntry = HistoryEntry(
            item = item,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = effectiveDurationMs.coerceAtLeast(0L),
            updatedAt = System.currentTimeMillis(),
            episodeLabel = episodeLabel,
            isNextUp = false,
            season = parsedSeason,
            episode = parsedEp,
            lastStream = liveStreamRef ?: existingEntry?.lastStream,
        )
        // Duration-less near-zero saves (dying engines) must not erase a
        // known resume entry; every other save persists on IO.
        if (positionMs >= 5_000L || effectiveDurationMs > 0L) {
            val candidateHistory = LibraryWritePolicy.historySaved(history, currentEntry)
            history = candidateHistory
            enqueueLibraryPersist("history") { prefs.replaceHistory(candidateHistory) }
        }
        if (detailState.item?.id == item.id) {
            detailState = detailState.copy(
                recommendedSeason = parsedSeason ?: detailState.recommendedSeason,
                recommendedEpisode = parsedEp ?: detailState.recommendedEpisode,
                isResumeMidEpisode = positionMs > 5_000L && ratio < 0.88f,
                resumeProgressPct = ratio.coerceIn(0f, 1f),
            )
        }
    }

    private suspend fun advanceNextUpAfterEpisode(item: MediaItem, season: Int, episode: Int) {
        if (playbackProfileGeneration != profileGeneration) return
        val cacheKey = "${item.source.key}:${item.id}"
        val detail = detailCache[cacheKey] ?: runCatching { StremioAddonClient.fetchDetail(item) }.getOrNull()?.also {
            detailCache[cacheKey] = it
        }
        val eps = detail?.episodes.orEmpty().sortedWith(compareBy({ it.season }, { it.episode }))
        val curIdx = eps.indexOfFirst { it.season == season && it.episode == episode }
        val nextEp = if (curIdx >= 0 && curIdx + 1 < eps.size) {
            eps[curIdx + 1]
        } else {
            eps.firstOrNull { (it.season > season) || (it.season == season && it.episode > episode) }
        }
        if (nextEp == null && eps.isNotEmpty()) {
            // Finished the entire series! Remove from Continue Watching so completed show doesn't clutter Home
            if (playbackProfileGeneration != profileGeneration) return
            val candidateHistory = history.filterNot { it.item.id == item.id }
            history = candidateHistory
            enqueueLibraryPersist("history") { prefs.replaceHistory(candidateHistory) }
            return
        }
        // Staleness guard: this advance raced an async detail fetch. If the
        // live entry has moved on (rewound below completion, different
        // episode) or the guide never confirmed a next episode, writing a
        // fabricated next-up would clobber the real resume entry.
        val currentEntry = history.firstOrNull {
            !it.isNextUp && ContinueWatchingPolicy.keyFor(it) == ContinueWatchingPolicy.keyFor(item)
        }
        if (!NextUpAdvancePolicy.shouldAdvance(currentEntry, season, episode, nextEpisodeFound = nextEp != null)) {
            return
        }
        val target = nextEp ?: return
        val targetSeason = target.season
        val targetEp = target.episode

        val nextUpEntry = HistoryEntry(
            item = item,
            positionMs = 0L,
            durationMs = 0L,
            updatedAt = System.currentTimeMillis(),
            episodeLabel = "S$targetSeason E$targetEp",
            isNextUp = true,
            season = targetSeason,
            episode = targetEp,
            episodeTitle = nextEp.title,
            episodeThumb = nextEp.thumbnail,
        )
        // Replace the played episode AND any stale next-up rows for this show
        // with the single new Next-Up entry, so Continue Watching shows only
        // the upcoming episode (not the old one plus duplicates).
        val showKey = ContinueWatchingPolicy.keyFor(item)
        val candidateHistory = buildList {
            add(nextUpEntry)
            addAll(history.filterNot { entry ->
                ContinueWatchingPolicy.keyFor(entry) == showKey &&
                    (entry.isNextUp || (entry.season == season && entry.episode == episode))
            })
        }.take(50)
        history = candidateHistory
        enqueueLibraryPersist("history") { prefs.replaceHistory(candidateHistory) }
        if (detailState.item?.id == item.id) {
            detailState = detailState.copy(
                selectedSeason = targetSeason,
                recommendedSeason = targetSeason,
                recommendedEpisode = targetEp,
                isResumeMidEpisode = false,
                resumeProgressPct = 0f,
            )
        }
    }

    /**
     * Consumes the Continue Watching pending-resume stream (see
     * [ContinueWatchingPolicy.consumePendingForFetch]) as a playable
     * [FileLink], or null when there is nothing to replay. Play-intent
     * calls always clear the pending fields (consumed or discarded);
     * background fetches leave them intact for the actual Play press.
     */
    private fun takePendingResumeFileLink(
        item: MediaItem,
        season: Int?,
        episode: Int?,
        playIntent: Boolean,
    ): FileLink? {
        val ref = ContinueWatchingPolicy.consumePendingForFetch(
            pending = pendingResumeStream,
            pendingItemKey = pendingResumeItemKey,
            pendingSeason = pendingResumeSeason,
            pendingEpisode = pendingResumeEpisode,
            item = item,
            capturedSeason = season,
            capturedEpisode = episode,
            playIntent = playIntent,
        )
        if (playIntent) {
            pendingResumeStream = null
            pendingResumeItemKey = null
            pendingResumeSeason = null
            pendingResumeEpisode = null
        }
        return ref?.let {
            FileLink(
                label = it.label ?: "Last stream",
                url = it.url,
                quality = Util.qualityOf(it.label ?: it.url),
                host = Util.hostOf(it.url),
                sourceLabel = "Continue Watching",
                likelyHevc10Bit = it.prefersMpv,
                directUrl = it.url,
                directHeaders = it.headers,
                directIsHls = it.isHls,
                subtitles = it.subtitles,
            )
        }
    }

    fun openHistoryOrNextUp(entry: HistoryEntry) {
        // Resume on the exact stream last played for this entry (consumed by
        // the next fetchStreamsForDetail for this item+episode; any manual
        // pick elsewhere is guarded by item/episode matching there).
        pendingResumeStream = ContinueWatchingPolicy.persistedStreamFor(
            entry, entry.item, season = entry.season, episode = entry.episode,
        )
        pendingResumeItemKey = ContinueWatchingPolicy.keyFor(entry.item)
        pendingResumeSeason = entry.season
        pendingResumeEpisode = entry.episode
        openDetail(entry.item)
        if (entry.season != null && entry.episode != null) {
            // Recorded before the copy below so the async detail completion
            // (uncached path) preserves this exact episode instead of
            // recomputing the target from the latest history entry.
            detailTargetOverride = TargetEpisodePlan(
                season = entry.season,
                episode = entry.episode,
                isResumeMid = !entry.isNextUp && entry.positionMs > 5_000L && entry.progress < 0.88f,
                progressPct = if (entry.isNextUp) 0f else entry.progress,
            )
            detailState = detailState.copy(
                selectedSeason = entry.season,
                recommendedSeason = entry.season,
                recommendedEpisode = entry.episode,
                isResumeMidEpisode = !entry.isNextUp && entry.positionMs > 5_000L && entry.progress < 0.88f,
                resumeProgressPct = if (entry.isNextUp) 0f else entry.progress,
                activeEpisodeLabel = "S${entry.season.toString().padStart(2, '0')}E${entry.episode.toString().padStart(2, '0')} · ${entry.episodeTitle.orEmpty()}",
            )
        }
    }

    // -------------------------------------------------------------------------
    // Play on PC (LAN cast): phone-hosted server + PC browser stream page.
    // The server instance itself is stateless UI-wise; lanCastUi mirrors its
    // lifecycle for the player dialog. Playback itself lives in
    // PlayerScreen (it owns the engine bindings); the phone is the timeline
    // master and the PC page mirrors it via /state.
    // -------------------------------------------------------------------------

    val lanServer = FluxLanServer(FluxApp.instance.cacheDir, prefs.lanCastToken)

    var lanCastUi by mutableStateOf(LanCastUiState())
        private set

    /** FluxStream defaults (Settings → FluxStream), persisted via Prefs. */
    var lanCastAudioPhone by mutableStateOf(prefs.lanCastAudioPhone)

    /** Auto-start the browser server when playback starts (Settings → Play in Browser). */
    var lanCastAutoOnPlay by mutableStateOf(prefs.lanCastAutoOnPlay)
        private set

    fun updateLanCastAutoOnPlay(value: Boolean) {
        prefs.lanCastAutoOnPlay = value
        lanCastAutoOnPlay = value
    }

    /** Latest "Request this show" from the browser hub, awaiting user action. */
    var lanCastRequest by mutableStateOf<com.dwip.flux.data.LanCastShowRequest?>(null)
        private set

    fun dismissLanCastRequest() {
        lanCastRequest = null
    }

    /** Opens the requested title's detail page in the app (user then plays it there). */
    fun openLanCastRequest() {
        val request = lanCastRequest ?: return
        lanCastRequest = null
        val kind = if (request.type.equals("series", true)) MediaKind.SERIES else MediaKind.MOVIE
        openDetail(
            MediaItem(
                id = request.id,
                title = request.title,
                poster = null,
                source = SourceId.CINEMETA,
                year = request.year,
                kind = kind,
                imdbId = request.id.takeIf { it.startsWith("tt") },
            ),
        )
    }

    /** Starts the standalone browser hub (no stream yet; playback retargets onto it). */
    fun startLanCastServerOnly() {
        startLanCast(LanStream(url = "", title = ""))
    }

    private var lanStartJob: Job? = null
    private var lanPollJob: Job? = null

    @Volatile
    private var lanCastLastStream: LanStream? = null

    /** Restarts a running cast server onto the same stream (token/port preserved by the server). */
    fun restartLanCastForHubUpdate() {
        if (!lanServer.isRunning) return
        val stream = lanCastLastStream ?: LanStream(url = "")
        stopLanCast()
        startLanCast(stream)
    }

    @Volatile
    private var lanCastGeneration: Int = 0

    /**
     * Tracks the LAN start coroutine and mirrors PC freshness into UI
     * state (drives black-screen mode + dialog status). Double-taps are
     * no-ops while a start is in flight or already running, and a stop
     * landing mid-bind wins via the generation check: the late start
     * completion stops the freshly bound server instead of resurrecting
     * a UI session the user already dismissed.
     */
    private fun launchLanPoll() {
        lanPollJob?.cancel()
        lanPollJob = viewModelScope.launch {
            while (lanCastUi.running) {
                lanServer.consumeShowRequest()?.let { request ->
                    lanCastRequest = request
                }
                lanServer.refreshBindingIfNeeded()
                val playing = lanServer.pcPlayingNow()
                val connected = lanServer.pcConnectedNow()
                val url = lanServer.lanUrl()
                val manualSync = lanServer.manualSyncMs()
                if (playing != lanCastUi.pcPlaying ||
                    connected != lanCastUi.pcConnected ||
                    manualSync != lanCastUi.manualSyncMs ||
                    (url != null && url != lanCastUi.url)
                ) {
                    lanCastUi = lanCastUi.copy(
                        pcPlaying = playing,
                        pcConnected = connected,
                        manualSyncMs = manualSync,
                        url = url ?: lanCastUi.url,
                    )
                }
                delay(1_000L)
            }
        }
    }

    fun startLanCast(stream: LanStream) {
        lanCastLastStream = stream
        if (lanStartJob?.isActive == true) return
        if (lanServer.isRunning) {
            // Already serving (source/episode switched while PC connected):
            // retarget only, keep port and token. Unsupported streams are
            // transcoded by the server itself (see LanStream.transcode).
            lanServer.updateStream(stream)
            if (!lanCastUi.running) {
                lanServer.lanUrl()?.let { url ->
                    lanCastUi = LanCastUiState(
                        running = true,
                        url = url,
                        pcConnected = lanServer.pcConnectedNow(),
                        pcPlaying = lanServer.pcPlayingNow(),
                        audioToPhone = lanServer.audioToPhone,
                        manualSyncMs = lanServer.manualSyncMs(),
                    )
                    launchLanPoll()
                }
            }
            return
        }
        lanCastUi = lanCastUi.copy(error = null)
        val generation = ++lanCastGeneration
        lanStartJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                lanServer.audioToPhone = lanCastAudioPhone
                val url = lanServer.start(stream) {
                    viewModelScope.launch(Dispatchers.Main) {
                        if (lanCastUi.running) lanCastUi = lanCastUi.copy(pcConnected = true)
                    }
                }
                withContext(Dispatchers.Main) {
                    if (generation != lanCastGeneration) {
                        // Stopped (or superseded) while binding: tear the
                        // just-started server back down on IO and stay off.
                        viewModelScope.launch(Dispatchers.IO) { runCatching { lanServer.stop() } }
                        return@withContext
                    }
                    lanCastUi = LanCastUiState(
                        running = true,
                        url = url,
                        pcConnected = false,
                        audioToPhone = lanServer.audioToPhone,
                        error = null,
                    )
                    // Pin the process while serving: backgrounding the app
                    // otherwise lets Android reclaim it and the PC page's
                    // connection stops mid-playback.
                    LanCastKeepAliveService.start(FluxApp.instance.applicationContext)
                    launchLanPoll()
                }
            }.onFailure { err ->
                if (generation == lanCastGeneration) {
                    viewModelScope.launch(Dispatchers.Main) {
                        if (generation == lanCastGeneration) {
                            lanCastUi = lanCastUi.copy(error = err.message ?: "Could not start LAN server")
                        }
                    }
                }
            }
        }
    }

    fun stopLanCast() {
        lanCastGeneration += 1
        lanPollJob?.cancel()
        lanPollJob = null
        lanStartJob?.cancel()
        lanStartJob = null
        lanServer.stop()
        LanCastKeepAliveService.stop(FluxApp.instance.applicationContext)
        lanCastUi = LanCastUiState(audioToPhone = lanServer.audioToPhone)
    }

    /** Persisted default (Settings → FluxStream). */
    fun setLanAudioToPhone(toPhone: Boolean) {
        prefs.lanCastAudioPhone = toPhone
        lanCastAudioPhone = toPhone
        lanServer.audioToPhone = toPhone
        lanCastUi = lanCastUi.copy(audioToPhone = toPhone)
    }

    /** Black-screen A/V sync stepper: trims the browser picture vs the phone sound by [deltaMs]. */
    fun adjustLanManualSync(deltaMs: Int) {
        val next = (lanServer.manualSyncMs() + deltaMs).coerceIn(-3_000, 3_000)
        lanServer.setManualSyncMs(next)
        lanCastUi = lanCastUi.copy(manualSyncMs = next)
    }

    /** Player-dialog toggle: this cast session only, never rewrites the persisted default. */
    fun setLanAudioSession(toPhone: Boolean) {
        lanServer.audioToPhone = toPhone
        lanCastUi = lanCastUi.copy(audioToPhone = toPhone)
    }

    /** Leaves the WebView embed player (back to the detail/sheet it came from). */
    fun closeEmbedPlayer() {
        embedSession = null
        detailState = detailState.copy(resolvingFile = null)
    }

    /**
     * Moves to the next queued embed provider for this title (the current
     * one failed to load or produced no playable stream). Closing the queue
     * exits the embed player. The next provider is re-run through the native
     * universal resolver first, so it can still land in the native player
     * without a WebView round-trip; the WebView session (if any) stays as the
     * fallback and is swapped only when resolution fails.
     */
    fun advanceEmbedProvider() {
        val session = embedSession ?: return
        val next = session.fallbackEmbeds.firstOrNull()
        if (next == null) {
            embedSession = null
            return
        }
        val rest = session.fallbackEmbeds.drop(1)
        embedSession = session.copy(
            embedUrl = next.first,
            label = next.second,
            fallbackEmbeds = rest,
        )
        detailState = detailState.copy(
            resolveLogs = listOf("embed · next provider · ${next.second}"),
        )
        // Native-first attempt for the next provider; on success the embed
        // session is replaced by playback (onEmbedMediaFound-like flow).
        val myToken = ++resolveSeq
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch {
            val options = withTimeoutOrNull(25_000L) {
                UniversalEmbedResolver.resolveEmbed(next.first, next.second, session.headers)
            }.orEmpty()
            if (myToken != resolveSeq || embedSession?.embedUrl != next.first) return@launch
            if (options.isNotEmpty()) {
                embedSession = null
                launchPlayer(session.item, options, 0, session.episodeLabel, fromEmbed = true)
            }
        }
    }
    /** Main-frame load failure inside the embed player. Never silently jump
     *  to the next provider: the user picked this embed, and auto-advancing
     *  made a failed vidsrc/vidnest load look like "it played a backup". */
    fun onEmbedLoadFailed() {
        detailState = detailState.copy(
            resolveLogs = listOf("Embed could not load. Replay or pick another source."),
        )
    }

    /**
     * The WebView embed player captured a direct stream URL: swap the embed
     * session for a native playback session on it. Guarded to fire once per
     * embed session (the session is cleared before launching, so a second
     * capture racing in from the WebView thread is dropped). Referer/Origin
     * from the embed page always ride along — these CDNs hotlink-check them.
     */
    fun onEmbedMediaFound(mediaUrl: String, headers: Map<String, String>) {
        val session = embedSession ?: return
        // The embed screen vetted this URL (playlist policy, Accept-header
        // detection, or the page's own <video> source); extensionless
        // playlists legitimately fail shouldCapture's extension test, so
        // only the hard guards are re-checked here.
        if (mediaUrl.isBlank() || mediaUrl.startsWith("blob:", ignoreCase = true) ||
            com.dwip.flux.data.EmbedLinkExtractor.isAdLikeUrl(mediaUrl)
        ) return
        embedSession = null
        val mergedHeaders = LinkedHashMap<String, String>()
        mergedHeaders.putAll(headers.filterKeys { it.isNotBlank() })
        if (mergedHeaders.keys.none { it.equals("Referer", ignoreCase = true) }) {
            mergedHeaders["Referer"] = session.embedUrl
        }
        val origin = Regex("^https?://[^/]+", RegexOption.IGNORE_CASE)
            .find(session.embedUrl)?.value.orEmpty()
        if (origin.isNotBlank() && mergedHeaders.keys.none { it.equals("Origin", ignoreCase = true) }) {
            mergedHeaders["Origin"] = origin
        }
        val opt = StreamOption(
            label = session.label,
            url = mediaUrl,
            isHls = com.dwip.flux.data.EmbedLinkExtractor.isPlaylist(mediaUrl),
            headers = mergedHeaders,
            subtitles = emptyList(),
        )
        launchPlayer(session.item, listOf(opt), 0, session.episodeLabel, fromEmbed = true)
    }

    fun closePlayer() {
        playFromBeginningOnce = false
        subtitleFetchJob?.cancel()
        introFetchJob?.cancel()
        playerSourceJob?.cancel()
        playerSourceSeq++
        bingePrefetchJob?.cancel()
        lastPrefetchRequestedKey = null
        playerSession = null
        if (lanServer.isRunning || lanStartJob?.isActive == true) {
            stopLanCast()
        }
        TorrentStreamEngine.stop()
    }

    // -------------------------------------------------------------------------
    // Picture-in-Picture (Live TV / Sports Floating Mini-Player)
    // -------------------------------------------------------------------------

    fun dockPlayerInPip(posMs: Long) {
        val session = playerSession ?: return
        // The mini-player has no cast mirror push: stop the cast instead
        // of orphaning a server whose timeline freezes while the
        // transcoder keeps burning battery in the background.
        if (lanCastUi.running || lanServer.isRunning || lanStartJob?.isActive == true) {
            stopLanCast()
        }
        playerSession = session.copy(resumePositionMs = posMs.coerceAtLeast(0L), isPipDocked = true)
    }

    fun expandPipToFull(posMs: Long) {
        val session = playerSession ?: return
        playerSession = session.copy(resumePositionMs = posMs.coerceAtLeast(0L), isPipDocked = false)
    }

    fun closePip(posMs: Long) {
        val session = playerSession
        if (session != null && posMs > 5_000L) {
            savePlaybackProgress(session.item, posMs, lastKnownDurationMs.takeIf { it > 0L } ?: 0L, session.episodeLabel)
        }
        closePlayer()
    }

    // -------------------------------------------------------------------------
    // Netflix-Style Household Profiles + Parental Controls
    // -------------------------------------------------------------------------

    fun openProfileSwitcher(open: Boolean) {
        profileSwitcherOpen = open
    }

    fun switchProfile(profileId: String) {
        syncGeneration.incrementAndGet()
        simklSyncGeneration.incrementAndGet()
        stremioSyncGeneration.incrementAndGet()
        stremioSyncJob?.cancel()
        // Refresh single-flight caches are keyed by token, not profile: drop
        // them so a tuple minted for the previous profile's token is never
        // handed to the next profile's sync.
        TraktClient.clearRefreshCache()
        // Everything profile-scoped (profiles JSON + ~10 JSON-backed prefs
        // reads + the legacy-PIN migration write) used to parse/serialize
        // synchronously on the main thread inside this click handler —
        // a visible freeze with large libraries. Read it all on IO and
        // publish atomically; profileGeneration drops this reload if a
        // newer switch (or the startup snapshot) supersedes it.
        val gen = ++profileGeneration
        calendarSeq++
        detailFetchSeq++
        streamFetchSeq++
        resolveSeq++
        previewSeq++
        enqueueSeq++
        personFetchSeq++
        traktPollSeq++
        simklPollSeq++
        debridVerifySeq++
        customListSeq++
        stremioLinkSeq++
        stremioSyncSeq++
        updateCheckSeq++
        updateDownloadSeq++
        lanCastGeneration++
        // Cross-profile playback state must not survive the switch: a pending
        // Continue Watching resume (with the old profile's stream headers),
        // prefetched options, and detail-target overrides are profile-scoped.
        pendingResumeStream = null
        pendingResumeItemKey = null
        pendingResumeSeason = null
        pendingResumeEpisode = null
        prefetchedNextEpisode = null
        detailTargetOverride = null
        streamFetchJob?.cancel()
        detailFetchJob?.cancel()
        detailEnrichJob?.cancel()
        searchDebounceJob?.cancel()
        searchExecJob?.cancel()
        searchPaginationJob?.cancel()
        homeLoadJob?.cancel()
        bingePrefetchJob?.cancel()
        manualStreamJob?.cancel()
        debridStreamJob?.cancel()
        resolveJob?.cancel()
        previewJob?.cancel()
        enqueueJob?.cancel()
        traktSyncJob?.cancel()
        simklSyncJob?.cancel()
        stremioSyncJob?.cancel()
        traktPollJob?.cancel()
        simklPollJob?.cancel()
        stremioLinkJob?.cancel()
        debridVerifyJob?.cancel()
        updateCheckJob?.cancel()
        updateDownloadJob?.cancel()
        personFetchJob?.cancel()
        introFetchJob?.cancel()
        subtitleFetchJob?.cancel()
        playerSourceJob?.cancel()
        lanPollJob?.cancel()
        lanStartJob?.cancel()
        detailState = DetailUiState()
        searchState = SearchUiState()
        detailCache.clear()
        subscribedItemCache.clear()
        calendarRefs = emptyList()
        calendarItems = emptyMap()
        failedFailoverKeys.clear()
        traktSyncBusy = false
        simklSyncBusy = false
        stremioCoreBusy = false
        lastProgressPersistMs = 0L
        lastHistoryPersistMs = 0L
        lastAdvanceKey = ""
        profileSwitcherOpen = false
        viewModelScope.launch {
            val data = profileReloadMutex.withLock {
                withContext(Dispatchers.IO) {
                val switched = prefs.switchProfile(profileId)
                ProfileReloadData(
                    switched = switched,
                    profiles = sanitizeProfilesWithLegacyPinMigration(prefs.getProfiles()),
                    watchedIds = prefs.getWatchedIds(),
                    watchedEpisodes = prefs.getWatchedEpisodes(),
                    watchedRecords = prefs.getWatchedRecords(),
                    userRatings = prefs.getUserRatings(),
                    watchlist = prefs.getWatchlist(),
                    history = prefs.getHistory(),
                    favorites = prefs.getFavoritePins(),
                    dismissedContinueWatchingKeys = prefs.dismissedContinueWatchingKeys,
                    subscribedSeriesKeys = prefs.subscribedSeriesKeys,
                    smartPlaylists = prefs.getSmartPlaylists(),
                    shuffleSeriesKeys = prefs.shuffleSeriesKeys,
                    customLists = prefs.getCustomLists(),
                    traktClientId = prefs.traktClientId,
                    traktClientSecret = prefs.traktClientSecret,
                    traktUsername = prefs.traktUsername,
                    traktConnected = prefs.isTraktConnected,
                    simklClientId = prefs.simklClientId,
                    simklConnected = prefs.isSimklConnected,
                )
                }
            }
            if (gen != profileGeneration) return@launch
            profiles = data.profiles
            activeProfile = profiles.firstOrNull { it.id == data.switched.id } ?: profiles.first()
            // The previous profile's cached/fetched rows must not stay
            // visible under the new profile until loadHome lands (a kids
            // profile flashing the prior profile's rows). The profile-
            // scoped home cache covers cold start; this covers the switch.
            homeState = HomeUiState(filter = homeState.filter)
            // PIN gate: switching to a PIN-protected profile locks it for this
            // session unless its PIN was already entered this session. The UI
            // must show PIN entry while lockedProfileKey != null.
            val targetHasPin = prefs.hasProfilePin(activeProfile.id)
            if (targetHasPin && pinEnteredProfileId != activeProfile.id) {
                lockedProfileKey = activeProfile.id
                pinVerifiedForSession = false
            } else {
                lockedProfileKey = null
                pinVerifiedForSession = true
            }
            profilePinMessage = null
            top10Seq++
            settingsPinLocked = lockSettingsWithPin && targetHasPin && pinEnteredProfileId != activeProfile.id
            refreshPinProtectedIds()
            watchedIds = data.watchedIds
            watchedEpisodes = data.watchedEpisodes
            // Single read: migrateLocalHistoryToWatchedRecords() keeps
            // this state in sync when it persists migrated records.
            watchedRecords = data.watchedRecords
            migrateLocalHistoryToWatchedRecords()
            userRatings = data.userRatings
            watchlist = data.watchlist
            history = data.history
            favorites = data.favorites
            dismissedContinueWatchingKeys = data.dismissedContinueWatchingKeys
            subscribedSeriesKeys = data.subscribedSeriesKeys
            smartPlaylists = data.smartPlaylists
            shuffleSeriesKeys = data.shuffleSeriesKeys
            refreshSubscribedSeries()
            customLists = data.customLists
            traktClientId = data.traktClientId
            traktClientSecret = data.traktClientSecret
            traktUsername = data.traktUsername
            traktConnected = data.traktConnected
            simklClientId = data.simklClientId
            simklConnected = data.simklConnected
            if (data.traktConnected) syncTraktFull(silent = true)
            else if (data.simklConnected) syncSimklFull(silent = true)
            refreshCustomLists()
            loadHome(silent = false)
        }
    }

    // -------------------------------------------------------------------------
    // Profile PIN lock (hashed in Prefs, never plaintext)
    // -------------------------------------------------------------------------

    /**
     * Migrates any legacy plaintext `pinCode` values to salted-hash storage
     * and returns the list with those fields cleared (persisting when
     * anything changed). All other fields are preserved untouched.
     */
    private fun sanitizeProfilesWithLegacyPinMigration(
        list: List<HouseholdProfile>,
    ): List<HouseholdProfile> {
        var changed = false
        val sanitized = list.map { p ->
            val legacyPin = p.pinCode.trim()
            if (legacyPin.isBlank()) {
                p
            } else {
                changed = true
                if (!prefs.hasProfilePin(p.id)) {
                    prefs.saveProfilePinHash(p.id, legacyPin)
                }
                p.copy(pinCode = "")
            }
        }
        if (changed) prefs.saveProfiles(sanitized)
        return sanitized
    }

    private fun refreshPinProtectedIds() {
        pinProtectedProfileIds = profiles
            .filter { prefs.hasProfilePin(it.id) }
            .map { it.id }
            .toSet()
    }

    fun hasProfilePin(profileId: String): Boolean = prefs.hasProfilePin(profileId.trim())

    /**
     * Sets (or replaces) the PIN for [profileId]; the PIN must be 4–8 digits.
     * Only a salted SHA-256 verifier is stored. @return false on invalid
     * format or blank profile id.
     */
    fun setProfilePin(profileId: String, pin: String): Boolean {
        val id = profileId.trim()
        if (id.isBlank()) return false
        if (!ProfilePinHashing.isValidPinFormat(pin)) {
            profilePinMessage = "PIN must be 4–8 digits"
            return false
        }
        if (!prefs.saveProfilePinHash(id, pin)) return false
        pinAttempts.remove(id)
        refreshPinProtectedIds()
        profilePinMessage = "Profile PIN saved"
        return true
    }

    /**
     * Verifies [pin] for [profileId] (5 failures lock attempts for 30s, see
     * [ProfilePinLockoutPolicy]). On success the profile gate clears and,
     * for the active profile, the settings gate too. A profile with no PIN
     * set has nothing to verify and returns true.
     */
    fun verifyProfilePin(profileId: String, pin: String): Boolean {
        val id = profileId.trim()
        if (id.isBlank()) return false
        val record = prefs.getProfilePinRecord(id)
        if (record == null) {
            pinAttempts.remove(id)
            if (lockedProfileKey == id) lockedProfileKey = null
            if (id == activeProfile.id) {
                pinVerifiedForSession = lockedProfileKey == null
                settingsPinLocked = false
            }
            profilePinMessage = null
            return true
        }
        val nowMs = System.currentTimeMillis()
        val state = pinAttempts[id] ?: PinAttemptState()
        if (ProfilePinLockoutPolicy.isLocked(state, nowMs)) {
            val seconds = (ProfilePinLockoutPolicy.remainingMs(state, nowMs) + 999L) / 1000L
            profilePinMessage = "Too many attempts · try again in ${seconds}s"
            return false
        }
        return if (ProfilePinHashing.verifyPin(pin, record.saltHex, record.hashHex)) {
            pinAttempts.remove(id)
            pinEnteredProfileId = id
            if (lockedProfileKey == id) lockedProfileKey = null
            // Session-verified only reflects the gate actually pending: verifying
            // some other profile must not mark the locked active gate verified.
            pinVerifiedForSession = lockedProfileKey == null
            if (id == activeProfile.id) settingsPinLocked = false
            profilePinMessage = null
            true
        } else {
            val next = ProfilePinLockoutPolicy.recordFailure(state, nowMs)
            pinAttempts[id] = next
            profilePinMessage = if (ProfilePinLockoutPolicy.isLocked(next, nowMs)) {
                "Too many attempts · locked for 30s"
            } else {
                "Incorrect PIN · ${ProfilePinLockoutPolicy.attemptsLeft(next)} attempt(s) left"
            }
            false
        }
    }

    /** Settings gate: reuses the active profile's PIN (no separate settings PIN exists). */
    fun verifySettingsPin(pin: String): Boolean = verifyProfilePin(activeProfile.id, pin)

    /** Milliseconds left in [profileId]'s PIN lockout, 0 when not locked out. */
    fun profilePinLockoutRemainingMs(profileId: String = activeProfile.id): Long {
        val state = pinAttempts[profileId.trim()] ?: return 0L
        return ProfilePinLockoutPolicy.remainingMs(state, System.currentTimeMillis())
    }

    /**
     * Removes [profileId]'s PIN. Clearing the active profile's PIN also
     * turns the settings-lock pref off (there is nothing left to lock with).
     * @return true when a stored verifier existed and was removed.
     */
    fun clearProfilePin(profileId: String): Boolean {
        val id = profileId.trim()
        if (id.isBlank()) return false
        val removed = prefs.clearProfilePinHash(id)
        pinAttempts.remove(id)
        if (pinEnteredProfileId == id) pinEnteredProfileId = null
        profilePinMessage = null
        if (lockedProfileKey == id) {
            lockedProfileKey = null
            pinVerifiedForSession = true
        }
        if (id == activeProfile.id) {
            settingsPinLocked = false
            if (lockSettingsWithPin) {
                lockSettingsWithPin = false
                prefs.lockSettingsWithPin = false
            }
        }
        refreshPinProtectedIds()
        return removed
    }

    fun updateRequirePinOnLaunch(enabled: Boolean) {
        requirePinOnLaunch = enabled
        prefs.requirePinOnLaunch = enabled
        if (!enabled && lockedProfileKey == activeProfile.id && !settingsPinLocked) {
            // Turning the launch requirement off mid-session opens the
            // profile gate (the separate settings gate stays as-is).
            lockedProfileKey = null
            pinVerifiedForSession = true
        }
    }

    /**
     * Enables/disables gating Settings behind the active profile's PIN.
     * Enabling requires a PIN on the active profile; returns false (and
     * changes nothing) without one. Enabling locks Settings immediately
     * unless the PIN was already entered this session.
     */
    fun updateLockSettingsWithPin(enabled: Boolean): Boolean {
        if (enabled && !hasProfilePin(activeProfile.id)) {
            profilePinMessage = "Set a profile PIN first"
            return false
        }
        lockSettingsWithPin = enabled
        prefs.lockSettingsWithPin = enabled
        settingsPinLocked = enabled && hasProfilePin(activeProfile.id) &&
            pinEnteredProfileId != activeProfile.id
        return true
    }

    /** Locks the active profile for the rest of the session (until its PIN is entered again). */
    fun lockActiveProfileForSession() {
        if (!hasProfilePin(activeProfile.id)) return
        pinEnteredProfileId = null
        lockedProfileKey = activeProfile.id
        pinVerifiedForSession = false
        profilePinMessage = null
        settingsPinLocked = lockSettingsWithPin
    }

    fun createProfile(name: String, isKids: Boolean) {
        val clean = name.trim().take(24).ifBlank { return }
        val colors = listOf(0xFF2563EBL, 0xFF10B981L, 0xFFF59E0BL, 0xFFEC4899L, 0xFF8B5CF6L)
        // Before the startup snapshot publishes, `profiles` holds defaults —
        // basing the save on stored profiles prevents wiping custom ones.
        val baseProfiles = if (startupSnapshotReady) profiles else prefs.getProfiles()
        val newProfile = HouseholdProfile(
            // Full timestamp: the old % 10_000 suffix repeats every 10s, so
            // recreating a same-named profile could reuse a live profile's
            // id and share its profile-scoped prefs (watchlist/history).
            id = clean.lowercase().replace(Regex("[^a-z0-9]"), "_") + "_" + System.currentTimeMillis(),
            name = clean,
            avatarColorHex = if (isKids) 0xFF10B981L else colors[baseProfiles.size % colors.size],
            isKids = isKids,
            maxCertification = if (isKids) "PG" else "",
            blockUnrated = isKids,
        )
        val updated = baseProfiles + newProfile
        profiles = updated
        prefs.saveProfiles(updated)
    }

    fun updateProfile(updatedProfile: HouseholdProfile) {
        // A non-blank pinCode on the incoming copy is a *new* PIN to store
        // (hashed via setProfilePin); it must never be persisted as
        // plaintext in the profiles JSON, and a blank one leaves any
        // existing hashed PIN untouched (clearing is explicit).
        val incomingPin = updatedProfile.pinCode.trim()
        val sanitized = if (incomingPin.isBlank()) updatedProfile else updatedProfile.copy(pinCode = "")
        val baseProfiles = if (startupSnapshotReady) profiles else prefs.getProfiles()
        val updated = baseProfiles.map { if (it.id == sanitized.id) sanitized else it }
        profiles = updated
        prefs.saveProfiles(updated)
        if (incomingPin.isNotBlank()) {
            setProfilePin(sanitized.id, incomingPin)
        }
        refreshPinProtectedIds()
        if (activeProfile.id == sanitized.id) {
            activeProfile = sanitized
            loadHome(silent = true)
        }
    }

    fun deleteProfile(profileId: String) {
        if (profileId == "main" || profiles.size <= 1) return
        val deletingActive = activeProfile.id == profileId
        if (deletingActive) {
            // Switch away BEFORE the purge below: saveProfiles diffs the
            // stored list and deletes the removed profile's keys; purging
            // while it is still active lets any in-flight write recreate
            // orphan keys that no profile owns anymore. prefs.switchProfile
            // is a small profiles-JSON harvest + active-id write; the VM
            // reload still runs async via switchProfile() afterwards.
            prefs.switchProfile("main")
        }
        val baseProfiles = if (startupSnapshotReady) profiles else prefs.getProfiles()
        val updated = baseProfiles.filterNot { it.id == profileId }
        profiles = updated
        prefs.saveProfiles(updated)
        prefs.clearProfilePinHash(profileId)
        pinAttempts.remove(profileId)
        if (pinEnteredProfileId == profileId) pinEnteredProfileId = null
        if (lockedProfileKey == profileId) lockedProfileKey = null
        refreshPinProtectedIds()
        if (deletingActive) {
            switchProfile("main")
        }
    }

    // -------------------------------------------------------------------------
    // TMDB Person Credits / Actor Page & Metadata/Song Keys
    // -------------------------------------------------------------------------

    fun openPersonDetail(member: CastMember) {
        val roleHint = member.role?.takeIf { it.isNotBlank() }
        personState = PersonUiState(
            loading = true,
            queryName = member.name,
            fallbackPhoto = member.photo,
        )
        personFetchJob?.cancel()
        // Seq token, not just the name: re-tapping the SAME cast member
        // cancels the old fetch, but its completion (client runCatching
        // swallows CancellationException) still passed the name check and
        // published a stale error/success over the new fetch.
        val mySeq = ++personFetchSeq
        personFetchJob = viewModelScope.launch {
            // Instant fallback: open with the cast member's own name/photo and
            // role, then let enrichment replace it. The page must never sit
            // on a spinner while TMDB/addons are slow.
            val instant = com.dwip.flux.data.PersonDetail(
                name = member.name,
                photo = member.photo,
                knownFor = roleHint?.let { "Known for: $it" } ?: "Known for: Acting",
            )
            if (mySeq == personFetchSeq) {
                personState = personState.copy(loading = false, enriching = true, person = instant, error = null)
            }
            // The instant page is already visible; allow the full TMDB/keyless
            // filmography fetch enough time to finish on mobile networks.
            val expectedName = member.name
            val detail = withTimeoutOrNull(20_000L) {
                TmdbPersonClient.fetchPersonDetail(
                    name = member.name,
                    fallbackPhoto = member.photo,
                    knownForHint = roleHint,
                    tmdbApiKey = prefs.tmdbApiKey,
                    addons = addons,
                )
            }
            if (mySeq == personFetchSeq && personState.queryName == expectedName) {
                if (detail != null) {
                    personState = personState.copy(loading = false, enriching = false, person = detail, error = null)
                } else {
                    // Enrichment timed out: keep the instant page; surface the
                    // failure so the empty state + Retry affordance is accurate.
                    personState = personState.copy(loading = false, enriching = false, person = instant,
                        error = "Could not load filmography. Tap Retry.")
                }
            }
        }
    }

    fun closePersonDetail() {
        personFetchSeq++
        personFetchJob?.cancel()
        personState = PersonUiState()
    }

    fun saveTmdbAndAuddKeys(tmdbKey: String, auddToken: String) {
        prefs.tmdbApiKey = tmdbKey
        prefs.auddApiToken = auddToken
        tmdbApiKey = prefs.tmdbApiKey
        auddApiToken = prefs.auddApiToken
    }

    /** Dismisses the first-time AI subtitle hint permanently (tap on hint or on AI Auto-Sync). */
    fun markAiSubtitleHintSeen() {
        if (!aiSubtitleHintSeen) {
            aiSubtitleHintSeen = true
            prefs.aiSubtitleHintSeen = true
        }
    }

    fun toggleSourceEnabled(sourceKey: String, enabled: Boolean) {
        when (sourceKey) {
            "archive" -> prefs.archiveSourceEnabled = enabled
            "tmdb" -> prefs.tmdbSourceEnabled = enabled
            "yts" -> prefs.ytsSourceEnabled = enabled
            "knaben" -> prefs.knabenSourceEnabled = enabled
            "streambert" -> prefs.streambertSourceEnabled = enabled
            "cinextma" -> prefs.cinextmaSourceEnabled = enabled
            "cinepro" -> prefs.cineproSourceEnabled = enabled
            "vidsrc" -> prefs.vidsrcMoonGetterEnabled = enabled
            "framextv" -> prefs.framextvSourceEnabled = enabled
            "cinejoy" -> prefs.cinejoySourceEnabled = enabled
            "episode_notifs" -> prefs.episodeReleaseNotificationsEnabled = enabled
            "app_updates" -> updateAppUpdateEnabled(enabled)
            "app_beta" -> updateAppUpdateChannel(if (enabled) "beta" else "stable")
            else -> return
        }
        sourceToggles = sourceToggles + (sourceKey to enabled)
    }

    fun addGenericSite(name: String, baseUrl: String) {
        val base = baseUrl.trim().trimEnd('/')
        if (!(base.startsWith("http://", ignoreCase = true) || base.startsWith("https://", ignoreCase = true))) return
        if (genericSites.any { it.second == base }) return
        val cleanName = name.trim().ifBlank { base }
        genericSites = genericSites + (cleanName to base)
        persistGenericSites()
    }

    fun removeGenericSite(baseUrl: String) {
        val base = baseUrl.trim().trimEnd('/')
        genericSites = genericSites.filterNot { it.second == base }
        persistGenericSites()
    }

    fun genericSiteSources(): List<GenericWordPressSource> =
        genericSites.map { (name, base) -> GenericWordPressSource(baseUrl = base) }

    /** Detail routing: generic WP items go to their matching site instance (or a one-off instance for the item URL). */
    private fun sourceFor(item: MediaItem): Source =
        if (item.source == SourceId.GENERIC_WP) {
            genericSiteSources().firstOrNull { item.id.startsWith(it.baseUrl) }
                ?: GenericWordPressSource(baseUrl = item.id)
        } else {
            Sources.by(item.source)
        }

    private fun parseGenericSitesJson(raw: String): List<Pair<String, String>> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            val result = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val base = obj.optString("base").trim().trimEnd('/')
                if (base.isBlank()) continue
                if (!(base.startsWith("http://", ignoreCase = true) || base.startsWith("https://", ignoreCase = true))) continue
                if (result.any { entry -> entry.second == base }) continue
                val name = obj.optString("name").trim().ifBlank { base }
                result.add(name to base)
            }
            result
        }.getOrDefault(emptyList())
    }

    private fun persistGenericSites() {
        val arr = org.json.JSONArray()
        genericSites.forEach { (name, base) ->
            arr.put(
                org.json.JSONObject().apply {
                    put("name", name)
                    put("base", base)
                },
            )
        }
        prefs.genericSitesJson = arr.toString()
    }

    /**
     * One-time seed of the prebuilt WordPress sites. Runs only when the
     * seed marker is absent, so a user who removes the prebuilt entry does
     * not get it re-added on the next launch.
     */
    private fun seedPrebuiltGenericSites(loaded: List<Pair<String, String>>): List<Pair<String, String>> {
        if (prefs.prebuiltSitesSeeded) return loaded
        prefs.prebuiltSitesSeeded = true
        val seeds = listOf("ApexMovies" to "https://apexmovies.net")
        var merged = loaded
        for (seed in seeds) {
            if (merged.none { it.second.equals(seed.second, ignoreCase = true) }) merged = merged + seed
        }
        genericSites = merged
        persistGenericSites()
        return merged
    }

    private fun localTorrentPrefs() = FluxApp.instance.applicationContext.getSharedPreferences(
        "flux_local_torrents",
        android.content.Context.MODE_PRIVATE,
    )

    private fun loadLocalTorrents(): List<LocalTorrentEntry> = runCatching {
        LocalTorrentIndex.deserialize(localTorrentPrefs().getString("entries_v1", null))
    }.getOrDefault(emptyList())

    private fun persistLocalTorrents() {
        runCatching {
            localTorrentPrefs().edit()
                .putString("entries_v1", LocalTorrentIndex.serialize(localTorrents))
                .apply()
        }
    }

    /**
     * Adds [magnetUri] to the local index. Returns true when the magnet parses
     * and its infoHash is present afterwards (a duplicate returns true without
     * changing the list); false for an unparseable magnet.
     */
    fun addLocalMagnet(magnetUri: String): Boolean {
        val parsed = MagnetParser.parseMagnet(magnetUri) ?: return false
        val updated = LocalTorrentIndex.addMagnet(localTorrents, magnetUri, System.currentTimeMillis())
        if (updated.none { it.infoHash.equals(parsed.infoHash, ignoreCase = true) }) return false
        localTorrents = updated
        persistLocalTorrents()
        return true
    }

    /**
     * Adds a parsed .torrent file ([meta] + its infoHash hex) to the local
     * index. Returns true when the hash is valid and present afterwards
     * (a duplicate returns true without changing the list); false otherwise.
     */
    fun addLocalTorrentFile(meta: TorrentFileMeta, infoHashHex: String): Boolean {
        val normalized = MagnetParser.normalizeInfoHash(infoHashHex) ?: return false
        val updated = LocalTorrentIndex.addTorrentFile(localTorrents, meta, infoHashHex, System.currentTimeMillis())
        if (updated.none { it.infoHash.equals(normalized, ignoreCase = true) }) return false
        localTorrents = updated
        persistLocalTorrents()
        return true
    }

    fun removeLocalTorrent(infoHash: String) {
        val updated = localTorrents.filterNot { it.infoHash.equals(infoHash.trim(), ignoreCase = true) }
        if (updated.size == localTorrents.size) return
        localTorrents = updated
        persistLocalTorrents()
    }

    fun searchLocalTorrents(query: String): List<LocalTorrentEntry> =
        LocalTorrentIndex.search(localTorrents, query)

    /**
     * Persists an optimistic library candidate on IO. Callers (main-confined
     * only) compute the candidate via [LibraryWritePolicy], publish it to
     * state synchronously — rapid taps therefore toggle against the latest
     * published candidate — and hand the absolute write here. The write
     * runs under [profileReloadMutex] (the same lock a profile switch
     * holds across its prefs rewrite, so the generation check and the
     * write cannot straddle a switch) and is skipped when a newer write
     * for [domain] already persisted, regardless of IO acquire order.
     */
    private fun enqueueLibraryPersist(domain: String, write: () -> Unit) {
        val mySeq = ++libraryPersistSeq
        val myGen = profileGeneration
        viewModelScope.launch(Dispatchers.IO) {
            profileReloadMutex.withLock {
                if (!LibraryWritePolicy.shouldPersist(
                        capturedGen = myGen,
                        currentGen = profileGeneration,
                        capturedSeq = mySeq,
                        lastPersistedSeq = libraryPersistedSeq[domain] ?: 0,
                    )
                ) {
                    return@withLock
                }
                try {
                    write()
                    libraryPersistedSeq[domain] = mySeq
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // swallow non-cancellation errors; persist is best-effort
                }
            }
        }
    }

    /** Serialized Trakt/Simkl single-item write; see [remoteWriteMutex]. */
    private fun launchRemoteWrite(block: suspend () -> Unit) {
        viewModelScope.launch {
            remoteWriteMutex.withLock { block() }
        }
    }

    fun toggleWatchlist(item: MediaItem) {
        // Direction from the currently published state (this tap's
        // predecessor is already visible), candidate persisted on IO.
        val wasIn = isInWatchlist(item.id)
        val candidate = LibraryWritePolicy.watchlistToggled(watchlist, item)
        watchlist = candidate
        enqueueLibraryPersist("watchlist") { prefs.replaceWatchlist(candidate) }
        if (prefs.isTraktConnected || prefs.isSimklConnected || prefs.isStremioCoreConnected) {
            launchRemoteWrite {
                if (prefs.isTraktConnected) {
                    TraktClient.syncWatchlist(
                        prefs.traktClientId,
                        prefs.traktAccessToken,
                        item,
                        add = !wasIn,
                        clientSecret = prefs.traktClientSecret,
                        refreshToken = prefs.traktRefreshToken,
                        onTokenRefreshed = ::onTraktTokenRefreshed,
                    )
                }
                if (prefs.isSimklConnected) {
                    SimklAndListsClient.setWatchlist(prefs.simklClientId, prefs.simklAccessToken, item, inWatchlist = !wasIn)
                }
                if (prefs.isStremioCoreConnected) {
                    val key = (item.imdbId ?: item.id).trim()
                    val activeInHist = history.any { (it.item.imdbId ?: it.item.id) == key && !it.isNextUp }
                    val stillWatched = key in watchedIds
                    pushStremioLibraryItem(
                        item = item,
                        removed = wasIn && !activeInHist && !stillWatched,
                    )
                }
            }
        }
    }

    fun isInWatchlist(id: String): Boolean = watchlist.any { it.id == id }

    /** Toggles a favourites pin (ITEM/PERSON/QUERY); newest pins land first. Distinct from the watchlist. */
    fun toggleFavorite(pin: FavoritePin) {
        if (FavoritePinPolicy.normalize(pin) == null) return
        val candidate = FavoritePinPolicy.toggled(favorites, pin)
        favorites = candidate
        enqueueLibraryPersist("favorites") { prefs.saveFavoritePins(candidate) }
    }

    fun isFavorite(pin: FavoritePin): Boolean = FavoritePinPolicy.contains(favorites, pin)

    /** Seeds [subscribedItemCache] from known items and rebuilds [subscribedSeries]. */
    private fun refreshSubscribedSeries() {
        (watchlist + history.map { it.item } + watchedRecords.map { it.item }).forEach { item ->
            val key = SeriesSubscriptions.keyFor(item)
            if (key.isNotBlank()) subscribedItemCache.putIfAbsent(key, item)
        }
        subscribedSeries = SeriesSubscriptions.itemsFor(subscribedSeriesKeys, subscribedItemCache)
    }

    /**
     * Toggles subscription to [item] (key `imdbId ?: id`), distinct from the
     * watchlist: subscribed series drive new-episode notifications via
     * EpisodeReleaseNotifier. Blank-key items are ignored.
     */
    fun toggleSubscribe(item: MediaItem) {
        val key = SeriesSubscriptions.keyFor(item)
        if (key.isBlank()) return
        subscribedItemCache[key] = item
        val updated = SeriesSubscriptions.toggled(subscribedSeriesKeys, key)
        subscribedSeriesKeys = updated
        enqueueLibraryPersist("subscriptions") { prefs.subscribedSeriesKeys = updated }
        subscribedSeries = SeriesSubscriptions.itemsFor(updated, subscribedItemCache)
    }

    fun isSubscribed(item: MediaItem): Boolean {
        val key = SeriesSubscriptions.keyFor(item)
        return key.isNotBlank() && key in subscribedSeriesKeys
    }

    fun isSubscribedKey(key: String): Boolean {
        val clean = key.trim()
        return clean.isNotBlank() && clean in subscribedSeriesKeys
    }

    /** Persists [list] as the active profile's smart playlists (see [Prefs.saveSmartPlaylists]). */
    fun saveSmartPlaylists(list: List<SmartPlaylist>) {
        smartPlaylists = prefs.saveSmartPlaylists(list)
    }

    /**
     * Evaluates [playlist] against the active profile's library snapshot
     * read straight from Prefs (watchlist/history/records/ratings/watched
     * marks + now). Parses stored JSON on the caller thread: call
     * occasionally and off the hot path, never per recomposition.
     */
    fun evaluateSmartPlaylist(playlist: SmartPlaylist): List<MediaItem> =
        SmartPlaylists.evaluate(
            playlist = playlist,
            inputs = SmartPlaylistInputs(
                watchlist = prefs.getWatchlist(),
                history = prefs.getHistory(),
                watchedRecords = prefs.getWatchedRecords(),
                userRatings = prefs.getUserRatings(),
                watchedIds = prefs.getWatchedIds(),
                nowMs = System.currentTimeMillis(),
            ),
        )

    /**
     * Toggles shuffle-play for [item]'s series (stable key `imdbId ?: id`,
     * mirroring subscriptions; see [ContinueWatchingPolicy.keyFor]) and
     * persists the updated key set. Blank-key items are ignored.
     */
    fun toggleSeriesShuffle(item: MediaItem) {
        val key = ContinueWatchingPolicy.keyFor(item)
        if (key.isBlank()) return
        val updated = CollectionsAndShuffle.toggleShuffle(shuffleSeriesKeys, key)
        shuffleSeriesKeys = updated
        enqueueLibraryPersist("shuffle") { prefs.shuffleSeriesKeys = updated }
    }

    fun isSeriesShuffleEnabled(item: MediaItem): Boolean =
        CollectionsAndShuffle.isShuffleEnabled(shuffleSeriesKeys, ContinueWatchingPolicy.keyFor(item))

    fun isItemWatched(item: MediaItem): Boolean {
        val key = item.imdbId ?: item.id
        if (item.kind == MediaKind.SERIES) {
            if (item.id in watchedIds || key in watchedIds) return true
            val rec = watchedRecords.firstOrNull { it.item.id == item.id || it.item.imdbId == key }
            if (rec != null && rec.isCompleted) return true
            val eps = detailState.detail?.takeIf { it.item.id == item.id || it.item.imdbId == key }?.episodes.orEmpty()
            return eps.isNotEmpty() && eps.all { ep -> isEpisodeWatched(key, ep.season, ep.episode) }
        }
        return item.id in watchedIds || key in watchedIds
    }

    private fun migrateLocalHistoryToWatchedRecords() {
        val existingKeys = watchedRecords.map { it.item.imdbId ?: it.item.id }.toSet()
        val added = mutableListOf<WatchedMediaRecord>()
        val knownItems = (history.map { it.item } + watchlist).associateBy { it.imdbId ?: it.id }

        watchedEpisodes.forEach { (seriesKey, epSet) ->
            if (epSet.isNotEmpty() && seriesKey !in existingKeys) {
                val baseItem = knownItems[seriesKey] ?: MediaItem(
                    id = seriesKey,
                    title = history.firstOrNull { (it.item.imdbId ?: it.item.id) == seriesKey }?.item?.title ?: seriesKey,
                    poster = if (seriesKey.startsWith("tt")) "https://images.metahub.space/poster/medium/$seriesKey/img" else null,
                    source = SourceId.CINEMETA,
                    kind = MediaKind.SERIES,
                    imdbId = seriesKey.takeIf { it.startsWith("tt") },
                )
                added += WatchedMediaRecord(
                    item = baseItem,
                    plays = epSet.size,
                    watchedEpisodesCount = epSet.size,
                    totalEpisodesCount = 0,
                    runtimeMinutes = epSet.size * 42,
                    lastWatchedAtMs = System.currentTimeMillis(),
                )
            }
        }
        watchedIds.forEach { mKey ->
            if (mKey !in existingKeys && added.none { (it.item.imdbId ?: it.item.id) == mKey }) {
                val baseItem = knownItems[mKey] ?: MediaItem(
                    id = mKey,
                    title = mKey,
                    poster = if (mKey.startsWith("tt")) "https://images.metahub.space/poster/medium/$mKey/img" else null,
                    source = SourceId.CINEMETA,
                    kind = MediaKind.MOVIE,
                    imdbId = mKey.takeIf { it.startsWith("tt") },
                )
                added += WatchedMediaRecord(
                    item = baseItem,
                    plays = 1,
                    watchedEpisodesCount = 1,
                    totalEpisodesCount = 1,
                    runtimeMinutes = 105,
                    lastWatchedAtMs = System.currentTimeMillis(),
                )
            }
        }
        if (added.isNotEmpty()) {
            watchedRecords = prefs.saveWatchedRecords(watchedRecords + added)
        }
        // Ensure local ongoing series (watched episodes > 0 & not completed) always appear in Home Continue Watching.
        // Batched into ONE replaceHistory write: the previous per-series
        // saveHistoryEntry loop re-parsed + re-serialized the whole
        // history JSON on the main thread once per backfilled series
        // (startup snapshot publish + every profile switch).
        val currentHistKeys = history.map { it.item.imdbId ?: it.item.id }.toMutableSet()
        val backfilled = mutableListOf<HistoryEntry>()
        for (rec in watchedRecords) {
            if (rec.item.kind != MediaKind.SERIES || rec.isCompleted) continue
            val rKey = rec.item.imdbId ?: rec.item.id
            if (rKey in currentHistKeys) continue
            // Explicitly hidden/dismissed items must not be resurrected by
            // the backfill. Check ALL known key shapes: a history entry may
            // carry a numeric/tmdb id while the watched record carries an
            // IMDb id, and checking only one let removed items return on
            // every restart.
            listOfNotNull(
                ContinueWatchingPolicy.keyFor(rec.item),
                rec.item.id.takeIf { it.isNotBlank() },
                rec.item.imdbId?.trim()?.takeIf { it.isNotBlank() },
            ).any { it in dismissedContinueWatchingKeys } && continue
            val epSet = watchedEpisodes[rKey] ?: watchedEpisodes[rec.item.id] ?: emptySet()
            if (epSet.isEmpty()) continue
            val maxPair = epSet.mapNotNull { epStr ->
                val m = Regex("S(\\d+)E(\\d+)", RegexOption.IGNORE_CASE).find(epStr)
                val s = m?.groupValues?.get(1)?.toIntOrNull()
                val e = m?.groupValues?.get(2)?.toIntOrNull()
                if (s != null && e != null) s to e else null
            }.maxWithOrNull(compareBy({ it.first }, { it.second })) ?: continue
            currentHistKeys += rKey
            backfilled += HistoryEntry(
                item = rec.item,
                positionMs = 0L,
                durationMs = 0L,
                updatedAt = rec.lastWatchedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                episodeLabel = "S${maxPair.first} E${maxPair.second + 1}",
                isNextUp = true,
                season = maxPair.first,
                episode = maxPair.second + 1,
            )
        }
        if (backfilled.isNotEmpty()) {
            val backfillIds = backfilled.map { it.item.id }.toSet()
            history = prefs.replaceHistory(backfilled + history.filterNot { it.item.id in backfillIds })
        }
    }

    fun isEpisodeWatched(seriesId: String, season: Int, episode: Int): Boolean {
        val epKey = TraktClient.formatEpisodeKey(season, episode)
        return watchedEpisodes[seriesId]?.contains(epKey) == true
    }

    fun toggleWatched(item: MediaItem) {
        val key = item.imdbId ?: item.id
        val nextWatched = key !in watchedIds && item.id !in watchedIds
        var candidateIds = LibraryWritePolicy.watchedIdUpdated(watchedIds, key, nextWatched)
        if (item.id != key && !nextWatched) {
            candidateIds = LibraryWritePolicy.watchedIdUpdated(candidateIds, item.id, false)
        }
        watchedIds = candidateIds
        val candidateRecords = if (nextWatched) {
            LibraryWritePolicy.recordsUpserted(
                watchedRecords,
                WatchedMediaRecord(
                    item = item,
                    plays = 1,
                    watchedEpisodesCount = 1,
                    totalEpisodesCount = detailState.detail?.episodes?.size ?: 1,
                    runtimeMinutes = item.runtime?.let { Regex("(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 105,
                    lastWatchedAtMs = System.currentTimeMillis(),
                ),
            )
        } else {
            LibraryWritePolicy.recordsRemoved(watchedRecords, key)
        }
        watchedRecords = candidateRecords
        enqueueLibraryPersist("watched") {
            prefs.replaceWatchedIds(candidateIds)
            prefs.saveWatchedRecords(candidateRecords)
        }
        if (prefs.isTraktConnected || prefs.isSimklConnected || prefs.isStremioCoreConnected) {
            launchRemoteWrite {
                if (prefs.isTraktConnected) {
                    TraktClient.syncWatched(
                        prefs.traktClientId,
                        prefs.traktAccessToken,
                        item,
                        watched = nextWatched,
                        clientSecret = prefs.traktClientSecret,
                        refreshToken = prefs.traktRefreshToken,
                        onTokenRefreshed = ::onTraktTokenRefreshed,
                    )
                }
                if (prefs.isSimklConnected) {
                    SimklAndListsClient.markWatched(prefs.simklClientId, prefs.simklAccessToken, item, watched = nextWatched)
                }
                if (prefs.isStremioCoreConnected) {
                    pushStremioLibraryItem(
                        item = item,
                        removed = !nextWatched && !isInWatchlist(item.id),
                        progressMs = if (nextWatched) 5_400_000L else 0L,
                        durationMs = 5_400_000L,
                    )
                }
            }
        }
    }

    fun toggleEpisodeWatched(item: MediaItem, episode: EpisodeItem) {
        val seriesKey = item.imdbId ?: item.id
        val epKey = TraktClient.formatEpisodeKey(episode.season, episode.episode)
        val nextWatched = !isEpisodeWatched(seriesKey, episode.season, episode.episode)
        val candidateEpisodes = LibraryWritePolicy.episodeWatchedUpdated(watchedEpisodes, seriesKey, epKey, nextWatched)
        watchedEpisodes = candidateEpisodes
        val epCount = candidateEpisodes[seriesKey]?.size ?: 0
        val totalEps = detailState.detail?.episodes?.size ?: 0
        val candidateRecords = if (epCount > 0) {
            LibraryWritePolicy.recordsUpserted(
                watchedRecords,
                WatchedMediaRecord(
                    item = item,
                    plays = epCount,
                    watchedEpisodesCount = epCount,
                    totalEpisodesCount = totalEps,
                    runtimeMinutes = epCount * 42,
                    lastWatchedAtMs = System.currentTimeMillis(),
                ),
            )
        } else {
            LibraryWritePolicy.recordsRemoved(watchedRecords, seriesKey)
        }
        watchedRecords = candidateRecords
        enqueueLibraryPersist("episodes") {
            prefs.saveWatchedEpisodes(candidateEpisodes)
            prefs.saveWatchedRecords(candidateRecords)
        }
        val planAfter = resolveTargetEpisodePlan(item, detailState.detail)
        if (detailState.item?.id == item.id && planAfter != null) {
            detailState = detailState.copy(
                recommendedSeason = planAfter.season,
                recommendedEpisode = planAfter.episode,
                isResumeMidEpisode = planAfter.isResumeMid,
                resumeProgressPct = planAfter.progressPct,
            )
        }
        launchRemoteWrite {
            if (prefs.isTraktConnected) {
                TraktClient.syncWatched(
                    prefs.traktClientId,
                    prefs.traktAccessToken,
                    item,
                    nextWatched,
                    episode.season,
                    episode.episode,
                    clientSecret = prefs.traktClientSecret,
                    refreshToken = prefs.traktRefreshToken,
                    onTokenRefreshed = ::onTraktTokenRefreshed,
                )
            }
            if (prefs.isSimklConnected) {
                SimklAndListsClient.markWatched(prefs.simklClientId, prefs.simklAccessToken, item, episode.season, episode.episode, watched = nextWatched)
            }
            if (prefs.isStremioCoreConnected && nextWatched) {
                pushStremioLibraryItem(
                    item = item,
                    removed = false,
                    progressMs = 2_520_000L,
                    durationMs = 2_520_000L,
                    season = episode.season,
                    episode = episode.episode,
                )
            }
        }
        // Next-up advance is local-only (detail fetch + history persist);
        // keeping it out of the remote-write lock prevents its network
        // fetch from delaying queued Trakt/Simkl writes.
        if (nextWatched) {
            viewModelScope.launch {
                advanceNextUpAfterEpisode(item, episode.season, episode.episode)
            }
        }
    }

    fun getUserRating(item: MediaItem): Int {
        val key = item.imdbId ?: item.id
        return userRatings[key] ?: userRatings[item.id] ?: 0
    }

    fun submitUserRating(item: MediaItem, stars: Int) {
        val key = item.imdbId ?: item.id
        val rating10 = if (stars <= 0) 0 else (stars * 2).coerceIn(2, 10)
        val candidateRatings = LibraryWritePolicy.ratingsUpdated(userRatings, key, rating10)
        userRatings = candidateRatings
        enqueueLibraryPersist("ratings") { prefs.saveUserRatings(candidateRatings) }
        if (prefs.isTraktConnected || prefs.isSimklConnected) {
            launchRemoteWrite {
                if (prefs.isTraktConnected) {
                    TraktClient.syncRating(
                        prefs.traktClientId,
                        prefs.traktAccessToken,
                        item,
                        rating10,
                        clientSecret = prefs.traktClientSecret,
                        refreshToken = prefs.traktRefreshToken,
                        onTokenRefreshed = ::onTraktTokenRefreshed,
                    )
                }
                if (prefs.isSimklConnected && rating10 > 0) {
                    SimklAndListsClient.rateItem(prefs.simklClientId, prefs.simklAccessToken, item, rating10)
                }
            }
        }
    }

    /**
     * Hides [item] from history entirely (and therefore from Continue
     * Watching, which is derived from history): the history entry is
     * deleted and the item is recorded in the dismissed set, so the
     * watched-records backfill cannot resurrect it after a restart.
     * Genuine new playback progress clears the dismissal again
     * (see savePlaybackProgress), so a future replay re-enters naturally.
     */
    fun hideHistoryItem(entry: HistoryEntry) {
        // Delete ONLY this exact history row (show + season/episode + next-up),
        // never by shared imdbId/show title — deleting one Lupin episode must
        // not wipe the other Lupin episode/Next-Up rows.
        val targetKey = ContinueWatchingPolicy.rowKeyFor(entry)
        history = history.filterNot { ContinueWatchingPolicy.rowKeyFor(it) == targetKey }
        // Do NOT add the show-level key to dismissedContinueWatchingKeys —
        // that would hide every other episode of the same series from
        // Continue Watching. Only the exact row was deleted.
        enqueueLibraryPersist("history") {
            prefs.removeHistoryRow(targetKey)
        }
        // Remove from Trakt/Simkl only this exact episode, not the whole show.
        launchRemoteWrite {
            if (prefs.isTraktConnected) {
                TraktClient.syncWatched(
                    clientId = prefs.traktClientId,
                    accessToken = prefs.traktAccessToken,
                    item = entry.item,
                    watched = false,
                    season = entry.season,
                    episode = entry.episode,
                    clientSecret = prefs.traktClientSecret,
                    refreshToken = prefs.traktRefreshToken,
                    onTokenRefreshed = ::onTraktTokenRefreshed,
                )
            }
        }
    }

    fun removeFromContinueWatching(item: MediaItem) {
        val key = ContinueWatchingPolicy.keyFor(item)
        val nextDismissed = if (key.isNotBlank() && key !in dismissedContinueWatchingKeys) {
            dismissedContinueWatchingKeys + key
        } else {
            dismissedContinueWatchingKeys
        }
        dismissedContinueWatchingKeys = nextDismissed
        val entry = if (key.isBlank()) null else history.firstOrNull {
            ContinueWatchingPolicy.keyFor(it) == key || it.item.id == item.id
        }
        val clearedEntry = if (entry != null && (entry.positionMs != 0L || entry.isNextUp)) {
            entry.copy(positionMs = 0L, isNextUp = false)
        } else null
        if (clearedEntry != null) {
            history = LibraryWritePolicy.historySaved(history, clearedEntry)
        }
        enqueueLibraryPersist("history") {
            prefs.dismissedContinueWatchingKeys = nextDismissed
            if (clearedEntry != null) prefs.saveHistoryEntry(clearedEntry)
        }
    }

    fun removeFromContinueWatching(entry: HistoryEntry) = removeFromContinueWatching(entry.item)

    fun removeHistoryItem(id: String) {
        val cleanId = id.trim()
        val entry = history.firstOrNull { it.item.id.trim() == cleanId || it.item.imdbId?.trim() == cleanId }
        val keys = buildSet {
            if (cleanId.isNotBlank()) add(cleanId)
            if (entry != null) {
                add(ContinueWatchingPolicy.keyFor(entry))
                entry.item.imdbId?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
        val updated = history.filterNot {
            it.item.id.trim() in keys || (it.item.imdbId?.trim()?.let { im -> im in keys } == true)
        }
        val historyBeforeRemove = history
        history = updated
        val key = entry?.let { ContinueWatchingPolicy.keyFor(it) }.orEmpty()
        val nextDismissed = buildSet {
            addAll(dismissedContinueWatchingKeys)
            if (key.isNotBlank()) add(key)
            if (entry != null) {
                add(entry.item.id.trim())
                entry.item.imdbId?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
        dismissedContinueWatchingKeys = nextDismissed
        enqueueLibraryPersist("history") {
            prefs.removeHistoryForKeys(keys)
            prefs.dismissedContinueWatchingKeys = nextDismissed
        }
        // Trakt is the source that kept re-adding the item on the next sync.
        // Push the removal there too, plus Simkl, so a later full sync cannot
        // resurrect it.
        val removedEntries = historyBeforeRemove.filterNot { it in updated }
        if (removedEntries.isNotEmpty()) {
            launchRemoteWrite {
                if (prefs.isTraktConnected) {
                    removedEntries.forEach { removed ->
                        TraktClient.syncWatched(
                            clientId = prefs.traktClientId,
                            accessToken = prefs.traktAccessToken,
                            item = removed.item,
                            watched = false,
                            season = removed.season,
                            episode = removed.episode,
                            clientSecret = prefs.traktClientSecret,
                            refreshToken = prefs.traktRefreshToken,
                            onTokenRefreshed = ::onTraktTokenRefreshed,
                        )
                    }
                }
                if (prefs.isSimklConnected) {
                    removedEntries.forEach { removed ->
                        SimklAndListsClient.markWatched(
                            prefs.simklClientId,
                            prefs.simklAccessToken,
                            removed.item,
                            watched = false,
                        )
                    }
                }
            }
        }
    }

    fun clearHistory() {
        history = prefs.clearHistory()
        if (dismissedContinueWatchingKeys.isNotEmpty()) {
            dismissedContinueWatchingKeys = emptySet()
            enqueueLibraryPersist("history") { prefs.dismissedContinueWatchingKeys = emptySet() }
        }
    }

    fun clearWatchlist() {
        watchlist = prefs.clearWatchlist()
    }

    fun installAddon(rawUrl: String, navigateOnSuccess: Boolean = false) {
        if (rawUrl.isBlank() || addonInstallState.busy) return
        addonInstallState = AddonInstallState(busy = true)
        // A profile switch mid-install must not merge this profile's
        // addon list into the new profile's (addons state is swapped
        // underneath the completion); drop the publish, clear busy.
        val myGen = profileGeneration
        viewModelScope.launch {
            StremioAddonClient.installAnyFromUrl(rawUrl)
                .onSuccess { result ->
                    if (myGen != profileGeneration) {
                        addonInstallState = AddonInstallState(busy = false)
                        return@onSuccess
                    }
                    when (result) {
                        is StremioAddonClient.InstallResult.StremioAddon -> {
                            val newAddon = result.config
                            val updated = addons.filterNot { it.id == newAddon.id } + newAddon
                            addons = updated
                            prefs.saveAddons(updated)
                            val capSummary = buildList {
                                if (newAddon.supportsStreams) add("Streams")
                                if (newAddon.catalogs.isNotEmpty()) add("${newAddon.catalogs.size} catalogs")
                            }.joinToString(" · ").ifBlank { "Meta" }
                            val msg = "Installed ${newAddon.name} ($capSummary)"
                            addonInstallState = AddonInstallState(busy = false, message = msg, isError = false)
                            if (navigateOnSuccess) {
                                requestedSettingsDest = SettingsDestination.ADDONS
                                deepLinkBanner = msg
                            }
                            if (newAddon.catalogs.isNotEmpty()) loadHome()
                            if (prefs.isStremioCoreConnected) syncStremioFull(silent = true)
                        }
                        is StremioAddonClient.InstallResult.NuvioRepo -> {
                            val newIds = result.plugins.map { it.id }.toSet()
                            // Re-install/update must not clobber the user's
                            // per-plugin enabled toggles with the manifest's
                            // fresh-install default (enabled=false).
                            val prevEnabled = nuvioPlugins.associate { it.id to it.enabled }
                            val merged = result.plugins.map { p ->
                                prevEnabled[p.id]?.let { p.copy(enabled = it) } ?: p
                            }
                            val updated = nuvioPlugins.filterNot { it.id in newIds } + merged
                            nuvioPlugins = updated
                            prefs.saveNuvioPlugins(updated)
                            val activeCount = merged.count { it.enabled }
                            val msg = "Installed ${result.plugins.size} Nuvio plugins from ${result.repoName} ($activeCount active)"
                            addonInstallState = AddonInstallState(busy = false, message = msg, isError = false)
                            if (navigateOnSuccess) {
                                requestedSettingsDest = SettingsDestination.PLUGINS
                                deepLinkBanner = msg
                            }
                        }
                        is StremioAddonClient.InstallResult.CloudStreamRepo -> {
                            val newIds = result.plugins.map { it.id }.toSet()
                            val prevEnabled = cloudStreamPlugins.associate { it.id to it.enabled }
                            val merged = result.plugins.map { p ->
                                prevEnabled[p.id]?.let { p.copy(enabled = it) } ?: p
                            }
                            val updated = cloudStreamPlugins.filterNot { it.id in newIds } + merged
                            cloudStreamPlugins = updated
                            prefs.saveCloudStreamPlugins(updated)
                            val activeCount = merged.count { it.enabled }
                            val msg = "Installed ${result.plugins.size} CloudStream plugins from ${result.repoName} ($activeCount active)"
                            addonInstallState = AddonInstallState(busy = false, message = msg, isError = false)
                            if (navigateOnSuccess) {
                                requestedSettingsDest = SettingsDestination.PLUGINS
                                deepLinkBanner = msg
                            }
                        }
                    }
                }
                .onFailure { err ->
                    if (myGen != profileGeneration) {
                        addonInstallState = AddonInstallState(busy = false)
                        return@onFailure
                    }
                    val msg = err.message ?: "Failed to install addon"
                    addonInstallState = AddonInstallState(busy = false, message = msg, isError = true)
                    if (navigateOnSuccess) {
                        deepLinkBanner = "Install failed: $msg"
                    }
                }
        }
    }

    fun toggleAddon(id: String, enabled: Boolean) {
        val updated = addons.map { if (it.id == id) it.copy(enabled = enabled) else it }
        addons = updated
        prefs.saveAddons(updated)
        loadHome()
    }

    fun removeAddon(id: String) {
        val updated = addons.filterNot { it.id == id && !it.builtIn }
        addons = updated
        prefs.saveAddons(updated)
        loadHome()
    }

    fun toggleNuvioPlugin(id: String, enabled: Boolean) {
        val updated = nuvioPlugins.map { if (it.id == id) it.copy(enabled = enabled) else it }
        nuvioPlugins = updated
        prefs.saveNuvioPlugins(updated)
    }

    fun removeNuvioPlugin(id: String) {
        val removed = nuvioPlugins.filter { it.id == id }
        NuvioPluginClient.clearCacheFor(removed)
        val updated = nuvioPlugins.filterNot { it.id == id }
        nuvioPlugins = updated
        prefs.saveNuvioPlugins(updated)
    }

    fun updateNuvioPluginsEnabled(enabled: Boolean) {
        prefs.nuvioPluginsEnabled = enabled
        nuvioPluginsEnabled = enabled
    }

    fun updateNuvioGroupByRepo(grouped: Boolean) {
        prefs.nuvioGroupByRepo = grouped
        nuvioGroupByRepo = grouped
    }

    fun refreshAddon(id: String) {
        val target = addons.firstOrNull { it.id == id } ?: return
        installAddon(target.manifestUrl)
    }

    fun refreshNuvioRepo(repoUrl: String) {
        val repoPlugins = nuvioPlugins.filter { it.repoUrl.equals(repoUrl, ignoreCase = true) }
        NuvioPluginClient.clearCacheFor(repoPlugins)
        installAddon(repoUrl)
    }

    fun removeNuvioRepo(repoUrl: String) {
        val removed = nuvioPlugins.filter { it.repoUrl.equals(repoUrl, ignoreCase = true) }
        NuvioPluginClient.clearCacheFor(removed)
        val updated = nuvioPlugins.filterNot { it.repoUrl.equals(repoUrl, ignoreCase = true) }
        nuvioPlugins = updated
        prefs.saveNuvioPlugins(updated)
    }

    fun moveAddonDown(id: String) {
        val idx = addons.indexOfFirst { it.id == id }
        if (idx < 0 || idx >= addons.lastIndex) return
        val mutable = addons.toMutableList()
        val moved = mutable.removeAt(idx)
        mutable.add(idx + 1, moved)
        addons = mutable
        prefs.saveAddons(mutable)
    }

    fun saveDebridConfig(torrServe: String, rdKey: String, tbKey: String, adKey: String) {
        prefs.torrServeUrl = torrServe
        prefs.realDebridKey = rdKey
        prefs.torBoxKey = tbKey
        prefs.allDebridKey = adKey
        torrServeUrl = prefs.torrServeUrl
        realDebridKey = prefs.realDebridKey
        torBoxKey = prefs.torBoxKey
        allDebridKey = prefs.allDebridKey
    }

    fun savePremiumizeKey(key: String) {
        prefs.premiumizeKey = key
        premiumizeKey = prefs.premiumizeKey
    }

    fun saveSubdlApiKey(key: String) {
        prefs.subdlApiKey = key
        subdlApiKey = prefs.subdlApiKey
    }

    private fun loadPlayerDefaults() {
        val defaults = PlayerDefaults(
            audioLangHint = prefs.playerDefaultAudioLangHint,
            subLangHint = prefs.playerDefaultSubLangHint,
            subDelaySec = prefs.playerDefaultSubDelaySec,
            audioDelayMs = prefs.playerDefaultAudioDelayMs,
        )
        playerDefaults = defaults.takeIf { it.hasAny() }
    }

    fun savePlayerDefaults(audioLangHint: String?, subLangHint: String?, subDelaySec: Double, audioDelayMs: Int) {
        prefs.playerDefaultAudioLangHint = audioLangHint?.trim()?.takeIf { it.isNotBlank() }
        prefs.playerDefaultSubLangHint = subLangHint?.trim()?.takeIf { it.isNotBlank() }
        prefs.playerDefaultSubDelaySec = PlayerDefaultsPolicy.clampedSubDelaySec(subDelaySec)
        prefs.playerDefaultAudioDelayMs = PlayerDefaultsPolicy.clampedAudioDelayMs(audioDelayMs)
        loadPlayerDefaults()
    }

    /** Plays the primary CTA target from the beginning instead of resuming. */
    fun playPrimaryFromBeginning() {
        playFromBeginningOnce = true
        playPrimaryOrEpisode()
    }

    fun resetAddons() {
        val defaults = StremioAddonClient.defaultAddons()
        addons = defaults
        prefs.saveAddons(defaults)
        addonInstallState = AddonInstallState(message = "Restored default Stremio addons")
        loadHome()
    }

    fun saveBaseUrls(hdhub: String, fourk: String, yts: String = "", knaben: String = "", framextv: String = "", cinejoy: String = "") {
        prefs.hdhubBaseUrl = hdhub
        prefs.fourKBaseUrl = fourk
        prefs.ytsBaseUrl = yts
        prefs.knabenBaseUrl = knaben
        prefs.framextvBaseUrl = framextv
        prefs.cinejoyBaseUrl = cinejoy
        hdhubOverride = prefs.hdhubBaseUrl
        fourKOverride = prefs.fourKBaseUrl
        ytsOverride = prefs.ytsBaseUrl
        knabenOverride = prefs.knabenBaseUrl
        framextvOverride = prefs.framextvBaseUrl
        cinejoyOverride = prefs.cinejoyBaseUrl
        Hdhub4uSource.clearCache()
        FourKhdhubSource.clearCache()
        YtsSource.clearCache()
        loadHome()
    }

    fun saveProviderUrls(
        moviebox: String, castle: String, anifam: String,
        pikashow: String, mxplayer: String, embedServers: String,
    ) {
        prefs.movieboxBaseUrl = moviebox
        prefs.castleBaseUrl = castle
        prefs.anifamBaseUrl = anifam
        prefs.pikashowBaseUrl = pikashow
        prefs.mxplayerBaseUrl = mxplayer
        prefs.embedServersUrl = embedServers
        providerUrls = ProviderUrlOverrides(
            moviebox = prefs.movieboxBaseUrl, castle = prefs.castleBaseUrl,
            anifam = prefs.anifamBaseUrl, pikashow = prefs.pikashowBaseUrl,
            mxplayer = prefs.mxplayerBaseUrl, embedServers = prefs.embedServersUrl,
        )
        FluxMovieBoxResolver.clearCaches()
        FluxCastleResolver.clearCaches()
    }

    fun resetBaseUrls() = saveBaseUrls("", "", "", "", "")

    fun setAutoPlay(enabled: Boolean) {
        prefs.autoPlayBest = enabled
        autoPlayBest = enabled
    }

    /** Opt-in autoplay-next-episode (default off; manual selection remains the default). Named `update*` to avoid the property-setter clash. */
    fun updateAutoPlayNextEpisode(enabled: Boolean) {
        prefs.autoPlayNextEpisode = enabled
        autoPlayNextEpisode = enabled
    }

    /**
     * Marks [label] (a FileLink.sourceLabel such as "HDHub4u" or an addon
     * name) preferred/unpreferred. Preferred sources are boosted ahead of
     * the sorted stream order from the next fetch; matching is
     * case-insensitive and blank labels are ignored.
     */
    fun setSourcePreferred(label: String, preferred: Boolean) {
        val clean = label.trim()
        if (clean.isBlank()) return
        val current = prefs.preferredSourceLabels
        val updated = if (preferred) {
            if (current.any { it.equals(clean, ignoreCase = true) }) current else current + clean
        } else {
            current.filterNot { it.equals(clean, ignoreCase = true) }.toSet()
        }
        if (updated == current) return
        prefs.preferredSourceLabels = updated
        preferredSourceLabels = updated.sorted()
    }

    fun isSourcePreferred(label: String): Boolean {
        val clean = label.trim()
        return clean.isNotBlank() && preferredSourceLabels.any { it.equals(clean, ignoreCase = true) }
    }

    /**
     * Sets the global default language. It is applied as a seeding
     * priority in the player (above the per-type saved defaults) rather
     * than overwriting them, so selecting Auto cleanly restores the
     * previous automatic/per-type behavior.
     */
    fun updateDefaultLanguage(language: String) {
        val clean = SubtitleLanguagePreference.canonical(language)
        prefs.defaultLanguage = clean
        defaultLanguage = clean
    }

    /** Sets the preferred subtitle language code (blank resets to "en"). Named `update*`: `set*` would clash with the property's JVM setter. */
    fun updatePreferredSubtitleLanguage(language: String) {
        val clean = language.trim().lowercase().ifBlank { "en" }
        if (clean == preferredSubtitleLanguage) return
        prefs.preferredSubtitleLanguage = clean
        preferredSubtitleLanguage = clean
    }

    /**
     * Persists the stream filter rules (see [StreamFilterRules]); applies
     * from the next stream fetch (in-flight fetches captured their terms).
     */
    fun updateStreamFilterRules(includeText: String, excludeText: String) {
        prefs.streamIncludeText = includeText.trim()
        prefs.streamExcludeText = excludeText.trim()
        streamIncludeText = prefs.streamIncludeText
        streamExcludeText = prefs.streamExcludeText
    }

    /** Toggles Safe Mode (skips Nuvio/CloudStream plugin jobs; see [safeModeEnabled]). */
    fun updateSafeMode(enabled: Boolean) {
        prefs.safeModeEnabled = enabled
        safeModeEnabled = enabled
    }

    fun setEngine(mode: PlaybackEngineMode) {
        prefs.engineMode = mode
        engineMode = mode
    }

    fun setTheme(preset: FluxThemePreset) {
        prefs.themePreset = preset
        themePreset = preset
    }

    fun updateAppearance(config: AppearanceConfig) {
        val clamped = config.clamped()
        prefs.appearanceConfig = clamped
        appearanceConfig = clamped
    }

    fun updatePlayerAudioConfig(config: PlayerAudioConfig) {
        val clamped = config.copy(delayMs = config.clampedDelayMs())
        prefs.playerAudioConfig = clamped
        playerAudioConfig = clamped
    }

    /** Settings-level toggle for the player's ambient edge glow. */
    fun setAmbientLightEnabled(enabled: Boolean) {
        updatePlayerAudioConfig(playerAudioConfig.copy(ambientLight = enabled))
    }

    /** Legal & Privacy: anonymous usage analytics opt-out. */
    var anonymousAnalyticsEnabled by mutableStateOf(prefs.anonymousAnalyticsEnabled)
        private set

    fun updateAnonymousAnalytics(enabled: Boolean) {
        prefs.anonymousAnalyticsEnabled = enabled
        anonymousAnalyticsEnabled = enabled
    }

    fun updateSubtitleStyle(style: SubtitleStyleConfig) {
        prefs.subtitleStyle = style
        subtitleStyle = style
    }

    fun resetSubtitleStyle() {
        val defaults = SubtitleStyleConfig()
        prefs.subtitleStyle = defaults
        subtitleStyle = defaults
    }

    fun toggleCloudStreamPlugin(id: String, enabled: Boolean) {
        val updated = cloudStreamPlugins.map { if (it.id == id) it.copy(enabled = enabled) else it }
        cloudStreamPlugins = updated
        prefs.saveCloudStreamPlugins(updated)
    }

    fun removeCloudStreamRepo(repoUrl: String) {
        val removed = cloudStreamPlugins.filter { it.repoUrl.equals(repoUrl, ignoreCase = true) }
        val updated = cloudStreamPlugins.filterNot { it.repoUrl.equals(repoUrl, ignoreCase = true) }
        cloudStreamPlugins = updated
        prefs.saveCloudStreamPlugins(updated)
        if (removed.isNotEmpty()) {
            runCatching { CloudStreamClient.clearLoadedApisFor(removed) }
        }
    }

    fun updateCloudStreamEnabled(enabled: Boolean) {
        prefs.cloudStreamEnabled = enabled
        cloudStreamEnabled = enabled
    }

    fun updateDownloadConfig(config: DownloadConfig) {
        prefs.downloadConfig = config
        downloadConfig = config
    }

    fun onDownloadClicked(): Boolean {
        if (!downloadConfig.isConfigured) {
            closeDetail()
            requestedSettingsDest = SettingsDestination.DOWNLOADS
            requestSwitchToSettings = true
            deepLinkBanner = "Choose a download folder and preferences first."
            return false
        }
        detailState = detailState.copy(downloadSheetOpen = true, previewOption = null, previewError = null)
        if (detailState.matchedFiles.isEmpty() && !detailState.loadingStreams) {
            val item = detailState.detail?.item ?: detailState.item ?: return true
            val season = if (item.kind == MediaKind.SERIES) detailState.selectedSeason else null
            val ep = if (item.kind == MediaKind.SERIES) {
                detailState.detail?.episodes?.firstOrNull { it.season == detailState.selectedSeason }?.episode ?: 1
            } else null
            fetchStreamsForDetail(item, season, ep, detailState.activeEpisodeLabel, openSheet = false, autoPlay = false)
        }
        return true
    }

    fun downloadEpisode(ep: EpisodeItem) {
        if (!downloadConfig.isConfigured) {
            closeDetail()
            requestedSettingsDest = SettingsDestination.DOWNLOADS
            requestSwitchToSettings = true
            deepLinkBanner = "Choose a download folder first to download episodes."
            return
        }
        val item = detailState.detail?.item ?: detailState.item ?: return
        val epLabel = "S${ep.season.toString().padStart(2, '0')}E${ep.episode.toString().padStart(2, '0')} · ${ep.title}"
        detailState = detailState.copy(
            selectedSeason = ep.season,
            activeEpisodeLabel = epLabel,
            downloadSheetOpen = true,
            previewOption = null,
            previewError = null,
        )
        fetchStreamsForDetail(
            item = item,
            season = ep.season,
            episode = ep.episode,
            episodeLabel = epLabel,
            openSheet = false,
            autoPlay = false,
        )
    }

    fun downloadSourceDirect(file: FileLink) {
        if (!downloadConfig.isConfigured) {
            closeDetail()
            requestedSettingsDest = SettingsDestination.DOWNLOADS
            requestSwitchToSettings = true
            deepLinkBanner = "Choose a download folder first, then hold any source to download."
            return
        }
        detailState = detailState.copy(streamSheetOpen = false)
        enqueueDownload(file)
    }

    fun dismissDownloadSheet() {
        previewJob?.cancel()
        detailState = detailState.copy(downloadSheetOpen = false, previewOption = null, previewBusy = false, previewError = null)
    }

    fun previewFileForDownload(file: FileLink) {
        val item = detailState.detail?.item ?: detailState.item ?: return
        previewJob?.cancel()
        // Captured before the direct branch too: a previous async preview
        // whose blocking resolve returns despite cancellation must not
        // overwrite this preview (its job is cancelled above, but its
        // completion still publishes without a token check).
        val myPreviewSeq = ++previewSeq
        if (ExternalEmbedPolicy.isOpenableExternal(file)) {
            // Embed pages have nothing downloadable in-app; don't run the
            // generic resolver over the player page.
            detailState = detailState.copy(
                previewOption = null,
                previewBusy = false,
                previewError = "Embed sources play in your browser and can't be downloaded in-app.",
            )
            return
        }
        if (file.directUrl != null) {
            detailState = detailState.copy(
                previewOption = StreamOption(
                    label = file.label,
                    url = file.directUrl,
                    isHls = file.directIsHls,
                    headers = file.directHeaders,
                    prefersMpv = DeviceCapabilities.prefersMpvFor(file.label + " " + file.url, file.likelyHevc10Bit),
                ),
                previewBusy = false,
                previewError = null,
            )
            return
        }
        detailState = detailState.copy(previewBusy = true, previewError = null, previewOption = null)
        previewJob = viewModelScope.launch {
            val res = if (file.isTorrent) {
                // Never clobber a playing P2P stream with the preview resolve.
                DebridResolver.resolveTorrent(
                    file,
                    prefs.debridConfig(),
                    allowP2PFallback = playerSession == null,
                ) {}
            } else {
                resolver.resolve(file.url, item.id.takeIf { it.startsWith("http") }, file.likelyHevc10Bit) {}
            }
            if (myPreviewSeq != previewSeq || detailState.item?.id != item.id) return@launch
            when (res) {
                is ResolveResult.Success -> {
                    detailState = detailState.copy(previewOption = res.options.firstOrNull(), previewBusy = false)
                }
                is ResolveResult.Failure -> {
                    detailState = detailState.copy(previewBusy = false, previewError = res.message)
                }
            }
        }
    }

    fun dismissDownloadPreview() {
        previewJob?.cancel()
        previewSeq++
        detailState = detailState.copy(previewOption = null, previewBusy = false, previewError = null)
        // A preview that resolved through the local P2P engine keeps it
        // streaming after the job finished; stop it unless playback owns it.
        if (playerSession == null) {
            runCatching { com.dwip.flux.data.TorrentStreamEngine.stop() }
        }
    }

    fun enqueueDownload(file: FileLink) {
        val item = detailState.detail?.item ?: detailState.item ?: return
        if (ExternalEmbedPolicy.isOpenableExternal(file)) {
            deepLinkBanner = "Embed sources play in your browser and can't be downloaded in-app."
            return
        }
        // Latest pick wins: a second download pick (or closing the detail)
        // supersedes a still-resolving enqueue, whose late completion used
        // to enqueue the stale file and close the NEW detail's sheet.
        enqueueJob?.cancel()
        val mySeq = ++enqueueSeq
        enqueueJob = viewModelScope.launch {
            var direct = file.directUrl
            var headers = file.directHeaders
            var isTorrent = file.isTorrent
            if (direct == null && !isTorrent) {
                when (val res = resolver.resolve(file.url, item.id.takeIf { it.startsWith("http") }, file.likelyHevc10Bit) {}) {
                    is ResolveResult.Success -> {
                        val opt = res.options.firstOrNull()
                        if (opt != null) {
                            direct = opt.url
                            headers = opt.headers
                            isTorrent = false
                        }
                    }
                    is ResolveResult.Failure -> {
                        if (mySeq == enqueueSeq) {
                            deepLinkBanner = "Could not resolve download URL: ${res.message}"
                        }
                        return@launch
                    }
                }
            }
            if (mySeq != enqueueSeq) return@launch
            val task = DownloadTask(
                id = "${item.id}_${file.url.hashCode()}",
                item = item,
                fileLabel = file.label,
                sourceLabel = file.sourceLabel.ifBlank { file.host },
                quality = file.quality,
                sizeLabel = file.size,
                url = direct ?: file.url,
                isTorrent = isTorrent,
                fileIdx = file.fileIdx,
                headers = headers,
            )
            DownloadService.enqueue(FluxApp.instance, task)
            if (detailState.item?.id == item.id) {
                detailState = detailState.copy(downloadSheetOpen = false, previewOption = null)
            }
            deepLinkBanner = "Downloading ${item.title} in background…"
        }
    }

    fun playOfflineDownload(task: DownloadTask) {
        val uri = task.localUri ?: return
        val opt = StreamOption(
            label = "Offline · ${task.fileLabel}",
            url = uri,
            isHls = false,
            prefersMpv = false,
        )
        playerSession = PlayerSession(
            item = task.item,
            options = listOf(opt),
            activeIndex = 0,
            resumePositionMs = 0L,
            engineMode = engineMode,
        )
    }

    fun pauseDownload(id: String) = DownloadService.pause(FluxApp.instance, id)
    fun resumeDownload(id: String) = DownloadService.resume(FluxApp.instance, id)
    fun removeDownload(id: String) = DownloadService.removeOrCancel(FluxApp.instance, id)

    /** Pauses every queued/downloading task (snapshot ids first: pause intents mutate the flow async). */
    fun pauseAllDownloads() {
        downloadsFlow.value
            .filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
            .map { it.id }
            .forEach { pauseDownload(it) }
    }

    /** Resumes every paused task (snapshot ids first: resume mutates the flow synchronously). */
    fun resumeAllDownloads() {
        downloadsFlow.value
            .filter { it.status == DownloadStatus.PAUSED }
            .map { it.id }
            .forEach { resumeDownload(it) }
    }

    /**
     * Moves a download task to [toIndex] in the persisted queue order,
     * mirroring DownloadService's own persistence (Prefs.saveDownloads in
     * list order). DownloadService has no public reorder API — its private
     * mutateDownloads owns the in-memory flow — so the running queue does
     * not adopt this order until the service gains one; a service progress
     * tick re-persists the flow order over this write while a download is
     * active. With no download active the persisted order sticks and is
     * loaded as-is on the next start.
     */
    fun moveDownloadTask(id: String, toIndex: Int) {
        val current = downloadsFlow.value
        val reordered = DownloadQueueReorder.reorder(current, id, toIndex)
        if (reordered == current) return
        prefs.saveDownloads(reordered)
        // Apply to the running service queue too, so the new order sticks
        // even while a download is ticking (its next persist uses flow order).
        DownloadService.reorder(FluxApp.instance, reordered.map { it.id })
    }

    fun startTraktDeviceAuth(clientId: String, clientSecret: String) {
        traktPollJob?.cancel()
        prefs.traktClientId = clientId
        prefs.traktClientSecret = clientSecret
        traktClientId = prefs.traktClientId
        traktClientSecret = prefs.traktClientSecret
        traktSyncBusy = true
        traktStatusMessage = "Requesting Trakt activation code…"
        // Seq token: requestDeviceCode wraps its body in runCatching, so a
        // cancelled attempt completes as Result.failure(CancellationException)
        // and its onFailure used to clobber the newer attempt's busy/status.
        val mySeq = ++traktPollSeq
        traktPollJob = viewModelScope.launch {
            TraktClient.requestDeviceCode(traktClientId)
                .onSuccess { code ->
                    if (mySeq != traktPollSeq) return@onSuccess
                    traktDeviceCode = code
                    traktSyncBusy = false
                    traktStatusMessage = "Enter ${code.userCode} at ${code.verificationUrl}"
                    val deadline = System.currentTimeMillis() + (code.expiresInSec * 1000L)
                    while (System.currentTimeMillis() < deadline && traktDeviceCode != null) {
                        delay(code.intervalSec * 1000L)
                        when (val poll = TraktClient.pollDeviceToken(traktClientId, traktClientSecret, code.deviceCode)) {
                            is TraktTokenPoll.Success -> {
                                if (mySeq != traktPollSeq) return@onSuccess
                                prefs.traktAccessToken = poll.accessToken
                                if (poll.refreshToken.isNotBlank()) prefs.traktRefreshToken = poll.refreshToken
                                poll.username?.takeIf { it.isNotBlank() }?.let { prefs.traktUsername = it }
                                traktUsername = prefs.traktUsername
                                traktConnected = true
                                traktDeviceCode = null
                                syncTraktFull(silent = false)
                                break
                            }
                            TraktTokenPoll.Pending -> Unit
                            is TraktTokenPoll.Failed -> {
                                if (mySeq != traktPollSeq) return@onSuccess
                                traktDeviceCode = null
                                traktStatusMessage = poll.reason
                                break
                            }
                        }
                    }
                    // Deadline expiry used to exit silently: the expired
                    // code and the "Enter CODE…" prompt stayed on screen
                    // forever. Success/Failed above clear the code (and a
                    // disconnect/new attempt bumps the seq), so still
                    // holding THIS code here means the deadline passed.
                    if (mySeq == traktPollSeq && traktDeviceCode == code) {
                        traktDeviceCode = null
                        traktStatusMessage = "Trakt activation code expired. Request a new code and try again."
                    }
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    if (mySeq != traktPollSeq) return@onFailure
                    traktSyncBusy = false
                    traktStatusMessage = err.message ?: "Failed to request Trakt code"
                }
        }
    }

    fun connectTraktWithToken(clientId: String, clientSecret: String, accessToken: String) {
        traktPollSeq++
        traktPollJob?.cancel()
        prefs.traktClientId = clientId
        prefs.traktClientSecret = clientSecret
        prefs.traktAccessToken = accessToken
        traktClientId = prefs.traktClientId
        traktClientSecret = prefs.traktClientSecret
        traktConnected = prefs.isTraktConnected
        if (traktConnected) {
            syncTraktFull(silent = false)
        } else {
            traktStatusMessage = "Provide both Trakt Client ID and Access Token."
        }
    }

    private fun onTraktTokenRefreshed(tok: TraktRefreshedTokens) {
        prefs.traktAccessToken = tok.accessToken
        if (tok.refreshToken.isNotBlank()) prefs.traktRefreshToken = tok.refreshToken
    }

    fun syncTraktFull(silent: Boolean = false, force: Boolean = !silent) {
        if (!prefs.isTraktConnected) return
        val gen = syncGeneration.get()
        // Cancel-and-replace: an overlapping sync (startup + manual tap,
        // reconnect during a silent sync) must not race its replace or
        // clear the newer sync's busy flag from a late completion.
        traktSyncJob?.cancel()
        val mySeq = ++traktSyncSeq
        traktSyncBusy = !silent
        if (!silent) {
            traktStatusMessage = "Syncing Trakt library & progress…"
        }
        traktSyncJob = viewModelScope.launch {
            // NuvioTV last_activities fast-path: skip full paged sync during silent startup if nothing changed on Trakt
            val hasIncompleteSeriesCache = watchedRecords.any { it.item.kind == MediaKind.SERIES && it.watchedEpisodesCount == 0 && it.plays > 0 }
            val hasMissingOngoingSeeds = watchedRecords.any { it.item.kind == MediaKind.SERIES && !it.isCompleted } && history.none { it.isNextUp }
            if (!force && !hasIncompleteSeriesCache && !hasMissingOngoingSeeds) {
                val remoteSig = TraktClient.fetchLastActivitiesSignature(
                    clientId = prefs.traktClientId,
                    accessToken = prefs.traktAccessToken,
                    clientSecret = prefs.traktClientSecret,
                    refreshToken = prefs.traktRefreshToken,
                    onTokenRefreshed = ::onTraktTokenRefreshed,
                )
                val cachedSig = prefs.traktLastActivitiesSig
                if (!remoteSig.isNullOrBlank() && remoteSig == cachedSig && (watchedRecords.isNotEmpty() || history.isNotEmpty())) {
                    if (mySeq == traktSyncSeq && gen == syncGeneration.get()) traktSyncBusy = false
                    return@launch
                }
            }
            TraktClient.fetchFullSync(
                clientId = prefs.traktClientId,
                accessToken = prefs.traktAccessToken,
                clientSecret = prefs.traktClientSecret,
                refreshToken = prefs.traktRefreshToken,
                onTokenRefreshed = ::onTraktTokenRefreshed,
            )
                .onSuccess { snap ->
                    if (gen != syncGeneration.get() || mySeq != traktSyncSeq) return@onSuccess
                    snap.username?.takeIf { it.isNotBlank() }?.let { prefs.traktUsername = it }
                    if (snap.activitiesSig.isNotBlank()) {
                        prefs.traktLastActivitiesSig = snap.activitiesSig
                    }
                    traktUsername = prefs.traktUsername
                    traktConnected = true
                    // Merge, never wholesale-replace: a remote snapshot must not
                    // erase local-only entries, exact positions, or the
                    // persisted last-played stream (LibraryMergePolicy).
                    watchedIds = prefs.replaceWatchedIds(
                        LibraryMergePolicy.unionIds(watchedIds, snap.watchedIds)
                    )
                    watchedEpisodes = LibraryMergePolicy.unionEpisodes(watchedEpisodes, snap.watchedEpisodes)
                        .also { prefs.saveWatchedEpisodes(it) }
                    watchedRecords = prefs.saveWatchedRecords(
                        LibraryMergePolicy.mergeRecords(watchedRecords, snap.watchedRecords)
                    )
                    userRatings = LibraryMergePolicy.mergeRatings(userRatings, snap.ratings)
                        .also { prefs.saveUserRatings(it) }
                    watchlist = prefs.replaceWatchlist(
                        LibraryMergePolicy.mergeWatchlist(watchlist, snap.watchlist)
                    )
                    history = prefs.replaceHistory(
                        LibraryMergePolicy.mergeHistory(
                            history,
                            snap.history.filterNot { entry ->
                                ContinueWatchingPolicy.isDismissed(entry.item, dismissedContinueWatchingKeys)
                            },
                        )
                    )
                    traktSyncBusy = false
                    if (!silent) {
                        traktStatusMessage = "Synced @${traktUsername.ifBlank { "Trakt" }}: ${snap.watchedIds.size} movies, ${snap.watchedEpisodes.size} shows, ${snap.watchlist.size} watchlist"
                    }
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    if (gen != syncGeneration.get() || mySeq != traktSyncSeq) return@onFailure
                    traktSyncBusy = false
                    if (!silent) traktStatusMessage = err.message ?: "Trakt sync failed"
                }
        }
    }

    fun openTraktWebAuth() {
        traktWebAuthOpen = true
    }

    fun closeTraktWebAuth() {
        traktWebAuthOpen = false
    }

    fun connectTraktFromWeb(
        clientId: String,
        clientSecret: String,
        accessToken: String,
        refreshToken: String,
        username: String?,
    ) {
        traktPollSeq++
        traktPollJob?.cancel()
        val previousClientId = prefs.traktClientId
        prefs.traktClientId = clientId
        prefs.traktClientSecret = clientSecret
        prefs.traktAccessToken = accessToken
        if (refreshToken.isNotBlank()) {
            prefs.traktRefreshToken = refreshToken
        } else if (clientId.isNotBlank() && clientId != previousClientId) {
            // Reconnecting under a different Client ID: the stored refresh
            // token belongs to the old app and must not be paired with this
            // session (it would fail refresh opaquely later).
            prefs.traktRefreshToken = ""
        }
        username?.takeIf { it.isNotBlank() }?.let { prefs.traktUsername = it }
        traktClientId = prefs.traktClientId
        traktClientSecret = prefs.traktClientSecret
        traktUsername = prefs.traktUsername
        traktConnected = prefs.isTraktConnected
        traktWebAuthOpen = false
        if (traktConnected) {
            syncTraktFull(silent = false)
        }
    }

    /**
     * Persists the user's own Trakt API app credentials, mints the OAuth
     * `state` nonce, and returns the authorize URL for the UI to open in
     * the system browser (Nuvio-style flow). Returns null (with a status
     * message) when credentials are blank. The redirect deep link back
     * into the app is handled by [handleTraktRedirectIfPresent].
     */
    fun prepareTraktBrowserAuth(clientId: String, clientSecret: String): String? {
        val resolved = TraktClient.resolveBrowserCredentials(clientId, clientSecret)
        if (resolved == null) {
            traktStatusMessage =
                "Enter your Trakt Client ID first (create an app at trakt.tv/oauth/applications with redirect URI ${TraktClient.REDIRECT_URI}; PKCE needs no secret)."
            return null
        }
        val (cleanId, cleanSecret) = resolved
        traktPollSeq++
        traktPollJob?.cancel()
        prefs.traktClientId = cleanId
        prefs.traktClientSecret = cleanSecret
        traktClientId = prefs.traktClientId
        traktClientSecret = prefs.traktClientSecret
        val state = TraktClient.createOAuthState()
        pendingTraktOAuthState = state
        prefs.traktOAuthState = state
        traktSyncBusy = true
        traktStatusMessage = "Opening Trakt in your browser… authorize, then you'll return to Flux."
        val codeVerifier = if (cleanSecret.isBlank()) TraktClient.createCodeVerifier() else null
        prefs.traktCodeVerifier = codeVerifier.orEmpty()
        return TraktClient.buildAuthorizeUrl(
            cleanId,
            state,
            codeVerifier?.let { TraktClient.codeChallengeFor(it) },
        )
    }

    /**
     * Smart Trakt connect for entry points without credential fields
     * (onboarding/profile): opens the system browser when saved or
     * baked-in credentials exist, else falls back to the in-app
     * WebView 1-tap flow.
     */
    fun openTraktConnectSmart() {
        // Nuvio-style gate: no saved/baked credentials -> no browser flow
        // (and no silent WebView fallback). The explicit in-app 1-tap
        // button in Settings remains the no-key path.
        val url = prepareTraktBrowserAuth(prefs.traktClientId, prefs.traktClientSecret) ?: return
        launchTraktBrowser(url)
    }

    private fun launchTraktBrowser(url: String) {
        val ctx = FluxApp.instance
        val uri = Uri.parse(url)
        val chromeLaunched = runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.android.chrome")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            true
        }.getOrDefault(false)
        if (!chromeLaunched) {
            val fallbackLaunched = runCatching {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            }.getOrDefault(false)
            if (!fallbackLaunched) {
                traktSyncBusy = false
                traktStatusMessage = "No browser available to open Trakt sign-in."
            }
        }
    }

    /**
     * Handles the OAuth browser-flow return (`flux://trakt-auth?...`).
     * Returns true when [uri] is a Trakt redirect (consumed here),
     * false when the caller should treat it as a normal deep link.
     */
    fun handleTraktRedirectIfPresent(uri: String): Boolean {
        // Require a boundary after the redirect URI so lookalike hosts
        // (flux://trakt-auth.evil/…, flux://trakt-auth-evil…) are treated
        // as ordinary deep links instead of clearing the pending OAuth
        // state/verifier and attempting a code exchange.
        val trimmed = uri.trim()
        val isTraktCallback = trimmed.equals(TraktClient.REDIRECT_URI, ignoreCase = true) ||
            trimmed.startsWith("${TraktClient.REDIRECT_URI}?", ignoreCase = true) ||
            trimmed.startsWith("${TraktClient.REDIRECT_URI}/", ignoreCase = true) ||
            trimmed.startsWith("${TraktClient.REDIRECT_URI}#", ignoreCase = true)
        if (!isTraktCallback) return false

        // State first: an unauthenticated callback must never clear a
        // legitimate in-progress sign-in (state/verifier are only wiped
        // when the callback state matches, or after a successful match).
        val expectedState = pendingTraktOAuthState
            ?: prefs.traktOAuthState.takeIf { it.isNotBlank() }
        val callbackState = TraktClient.parseRedirectState(uri)
        val stateMatches = !expectedState.isNullOrBlank() && callbackState == expectedState
        if (!stateMatches) {
            // Clear only the spinner: the pending state/verifier stay put so
            // a legitimate in-flight sign-in is not destroyed (see above).
            traktSyncBusy = false
            if (!expectedState.isNullOrBlank()) {
                traktStatusMessage = "Trakt sign-in failed: invalid authorization state. Please try again."
            }
            return true
        }

        val error = TraktClient.parseRedirectError(uri)
        if (!error.isNullOrBlank()) {
            pendingTraktOAuthState = null; prefs.traktOAuthState = ""; prefs.traktCodeVerifier = ""
            traktSyncBusy = false
            traktStatusMessage = "Trakt sign-in failed: $error"
            return true
        }
        val code = TraktClient.parseRedirectCode(uri)
        if (code.isNullOrBlank()) {
            pendingTraktOAuthState = null; prefs.traktOAuthState = ""; prefs.traktCodeVerifier = ""
            traktSyncBusy = false
            traktStatusMessage = "Trakt sign-in failed: no authorization code returned."
            return true
        }

        // Capture the verifier BEFORE clearing it from prefs: the exchange
        // below runs in a coroutine that reads prefs lazily, by which time
        // the clear would have wiped it (PKCE exchange then fails HTTP 400).
        val verifier = prefs.traktCodeVerifier.takeIf { it.isNotBlank() }
        pendingTraktOAuthState = null; prefs.traktOAuthState = ""; prefs.traktCodeVerifier = ""
        traktPollJob?.cancel()
        val mySeq = ++traktPollSeq
        traktSyncBusy = true
        traktStatusMessage = "Completing Trakt sign-in…"
        traktPollJob = viewModelScope.launch {
            val clientId = prefs.traktClientId
            val clientSecret = prefs.traktClientSecret
            if (clientId.isBlank()) {
                traktSyncBusy = false
                traktStatusMessage =
                    "Trakt sign-in failed: missing Client ID. Enter it in Settings → Trakt, Simkl & Lists first."
                return@launch
            }
            when (val tok = TraktClient.exchangeAuthorizationCode(clientId, clientSecret, code, codeVerifier = verifier)) {
                is TraktTokenPoll.Success -> {
                    if (mySeq != traktPollSeq) return@launch
                    prefs.traktAccessToken = tok.accessToken
                    if (tok.refreshToken.isNotBlank()) prefs.traktRefreshToken = tok.refreshToken
                    tok.username?.takeIf { it.isNotBlank() }?.let { prefs.traktUsername = it }
                    traktUsername = prefs.traktUsername
                    traktConnected = true
                    traktSyncBusy = false
                    syncTraktFull(silent = false)
                }
                is TraktTokenPoll.Failed -> {
                    if (mySeq != traktPollSeq) return@launch
                    traktSyncBusy = false
                    traktStatusMessage = "Trakt sign-in failed: ${tok.reason}"
                }
                TraktTokenPoll.Pending -> {
                    if (mySeq != traktPollSeq) return@launch
                    traktSyncBusy = false
                    traktStatusMessage = "Trakt sign-in is still pending; try again from Settings."
                }
            }
        }
        return true
    }

    private fun currentAppVersion(): String {
        val pkgVer = runCatching {
            FluxApp.instance.packageManager
                .getPackageInfo(FluxApp.instance.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        val buildVer = BuildConfig.VERSION_NAME
        return listOf(pkgVer, buildVer)
            .filter { it.isNotBlank() }
            .maxWithOrNull { a, b -> AppUpdater.compareVersions(a, b) }
            .orEmpty()
    }

    private fun isAppUpdateDismissed(versionName: String): Boolean {
        val dismissed = prefs.appUpdateDismissedVersion
        return dismissed.isNotBlank() && AppUpdater.compareVersions(dismissed, versionName) == 0
    }

    fun checkForAppUpdate(force: Boolean = false, bypassThrottle: Boolean = false) {
        if (!appUpdateEnabled && !force) return
        if (!force && appUpdateChecking) return
        // A forced check supersedes an in-flight one (e.g. the user just
        // switched channel while a check for the old channel was running):
        // cancel it and let the seq guard drop any late publish from it.
        updateCheckJob?.cancel()
        val mySeq = ++updateCheckSeq
        appUpdateChecking = true
        updateCheckJob = viewModelScope.launch {
            try {
                // PackageManager.getPackageInfo is a synchronous binder
                // call; it used to run on the calling (main) thread on
                // every check — including throttled/in-flight ones that
                // then returned without launching anything.
                val currentAtCheck = withContext(Dispatchers.IO) { currentAppVersion() }
                if (mySeq != updateCheckSeq) return@launch
                val nowMs = System.currentTimeMillis()
                val lastCheck = prefs.appUpdateLastCheckAtMs
                // A new app build must check on first launch even if the previous
                // version checked <24h ago — otherwise a fresh release's popup is
                // suppressed until the throttle expires.
                val versionChanged = prefs.appUpdateLastCheckedVersion != currentAtCheck
                // A future last-check (clock moved backwards / restored backup)
                // must not suppress checks for up to a day repeatedly.
                if (AppUpdater.shouldThrottle(force, bypassThrottle, versionChanged, lastCheck, nowMs)) return@launch
                val channel = prefs.appUpdateChannel
                val rel = AppUpdater.fetchLatest(channel)
                if (mySeq != updateCheckSeq) return@launch
                prefs.appUpdateLastCheckAtMs = System.currentTimeMillis()
                prefs.appUpdateLastCheckedVersion = currentAtCheck
                val current = currentAtCheck
                // A manual check (Settings "Check for updates now") is an
                // explicit re-ask: clear any dismissal for the newest release
                // so the popup/download is offered again instead of making
                // the user toggle channels to reset it.
                if (force && rel != null && AppUpdater.isNewer(current, rel.versionName)) {
                    prefs.appUpdateDismissedVersion = ""
                }
                appUpdateAvailable = rel?.takeIf { candidate ->
                    AppUpdater.isNewer(current, candidate.versionName) &&
                        (!candidate.apkUrl.isNullOrBlank() || candidate.htmlUrl.isNotBlank())
                }
                // A downloaded APK only matches the release it was fetched
                // for; a new candidate invalidates stale download state.
                if (downloadedUpdateVersion != null && downloadedUpdateVersion != appUpdateAvailable?.versionName) {
                    downloadedUpdateFile = null
                    downloadedUpdateVersion = null
                    updateDownloadProgress = null
                    updateDownloadError = null
                }
                val candidate = appUpdateAvailable
                showUpdatePopup = appUpdateEnabled && candidate != null &&
                    !isAppUpdateDismissed(candidate.versionName)
                if (force) {
                    appUpdateMessage = when {
                        rel == null -> "Couldn't check for updates right now."
                        AppUpdater.isNewer(current, rel.versionName) -> "Update available: ${rel.versionName}"
                        else -> "You're up to date (${current.ifBlank { "unknown version" }})."
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (force && mySeq == updateCheckSeq) {
                    val reason = e.message?.trim()?.take(120).orEmpty()
                    appUpdateMessage = if (reason.isBlank()) {
                        "Couldn't check for updates right now."
                    } else {
                        "Couldn't check for updates: $reason"
                    }
                }
            } finally {
                if (mySeq == updateCheckSeq) appUpdateChecking = false
            }
        }
    }

    /**
     * Polls the admin announcement feed. A notice is shown when its id has
     * not been dismissed for this app version, and is forced when its
     * minimumVersion is newer than the installed build (dismissal is ignored
     * then — only installing the update clears it).
     */
    fun checkAdminAnnouncement() {
        if (announcementJob?.isActive == true) return
        val mySeq = ++announcementSeq
        announcementJob = viewModelScope.launch {
            try {
                val current = withContext(Dispatchers.IO) { currentAppVersion() }
                // Poll the feed and post the standard Android notification for
                // a new notice (id-keyed, so the same announcement notifies
                // once per install). Also returns the announcement for the
                // in-app dialog.
                val ann = withContext(Dispatchers.IO) {
                    AdminAnnouncementNotifier.checkAndNotify(FluxApp.instance)
                        ?: AdminAnnouncement.fetch()
                } ?: return@launch
                if (mySeq != announcementSeq) return@launch
                // Audience targeting: "ci" notices reach CI builds only,
                // "release" notices reach release builds only, "all" reaches both.
                if (!ann.targetsChannel(AdminAnnouncement.buildChannel)) return@launch
                if (ann.expiresAt.isNotBlank()) {
                    val expiresMs = runCatching { java.time.Instant.parse(ann.expiresAt).toEpochMilli() }.getOrNull()
                    if (expiresMs != null && System.currentTimeMillis() > expiresMs) return@launch
                }
                val forced = ann.forcesUpdate(current)
                val dismissedKey = prefs.adminAnnouncementDismissedId
                if (!forced && dismissedKey == ann.id) return@launch
                adminAnnouncementForced = forced
                // Normal announcements live in the system notification shade
                // only. The in-app dialog is reserved for important notices
                // and forced updates.
                adminAnnouncement = if (forced || ann.important) ann else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun dismissAdminAnnouncement() {
        val ann = adminAnnouncement ?: return
        if (adminAnnouncementForced) return
        prefs.adminAnnouncementDismissedId = ann.id
        adminAnnouncement = null
        adminAnnouncementForced = false
    }

    fun openAdminAnnouncementAction() {
        val url = adminAnnouncement?.actionUrl.orEmpty()
        if (url.isNotBlank()) openUpdateUrl(url)
    }

    fun dismissAppUpdate() {
        val version = appUpdateAvailable?.versionName.orEmpty()
        if (version.isNotBlank()) {
            prefs.appUpdateDismissedVersion = version
        }
        // Stop/reset any download for the dismissed release: leaving its
        // progress/file behind made the next release's popup offer
        // "Install" for the dismissed APK. The seq bump also drops any
        // late publish from the cancelled download job.
        updateDownloadSeq++
        updateDownloadJob?.cancel()
        downloadedUpdateFile = null
        downloadedUpdateVersion = null
        updateDownloadProgress = null
        updateDownloadError = null
        // appUpdateAvailable intentionally kept: Settings still offers the
        // download for this version (popup/banner stay hidden via the
        // dismissal flag), so "Later" never strands the user.
        showUpdatePopup = false
    }

    fun showUpdatePopup() {
        if (appUpdateAvailable != null && appUpdateEnabled) {
            showUpdatePopup = true
        }
    }

    fun checkForAppUpdateNow() {
        checkForAppUpdate(force = true)
    }

    /** Downloads the available update APK in-app (progress via [updateDownloadProgress]). */
    fun downloadAppUpdate() {
        val rel = appUpdateAvailable ?: return
        val apkUrl = rel.apkUrl
        if (apkUrl.isNullOrBlank()) {
            openUpdateUrl(rel.htmlUrl)
            return
        }
        if (downloadedUpdateVersion != null && downloadedUpdateVersion != rel.versionName) {
            downloadedUpdateFile = null
            downloadedUpdateVersion = null
            updateDownloadProgress = null
            updateDownloadError = null
        }
        if (updateDownloadJob?.isActive == true) return
        if (downloadedUpdateFile?.let { it.isFile && downloadedUpdateVersion == rel.versionName } == true) {
            updateDownloadProgress = 1f
            installDownloadedUpdate()
            return
        }
        updateDownloadError = null
        updateDownloadProgress = 0f
        updateDownloadJob?.cancel()
        val mySeq = ++updateDownloadSeq
        updateDownloadJob = viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(FluxApp.instance.cacheDir, "updates").apply { mkdirs() }
                    val target = File(dir, AppUpdater.updateApkFileName(rel.versionName))
                    if (AppUpdater.fileMatchesSha256(target, rel.apkSha256)) {
                        return@withContext target
                    }
                    val ok = AppUpdater.downloadApk(
                        apkUrl,
                        target,
                        onProgress = { fraction ->
                            if (mySeq == updateDownloadSeq) updateDownloadProgress = fraction
                        },
                        expectedSha256 = rel.apkSha256,
                        // Seq token, not job identity: the field is
                        // reassigned to the replacement job, whose
                        // isActive==true would tell this (cancelled)
                        // download to keep writing the same target file
                        // alongside its replacement, corrupting the APK.
                        shouldAbort = { mySeq != updateDownloadSeq },
                    )
                    if (ok) target else null
                }
                if (mySeq != updateDownloadSeq) return@launch
                if (file != null) {
                    downloadedUpdateFile = file
                    downloadedUpdateVersion = rel.versionName
                    updateDownloadProgress = 1f
                    installDownloadedUpdate()
                } else {
                    updateDownloadProgress = null
                    updateDownloadError = "Download failed. Check your connection and try again."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mySeq == updateDownloadSeq) {
                    updateDownloadProgress = null
                    updateDownloadError = e.message ?: "Download failed."
                }
            }
        }
    }

    /** Opens the system installer for the downloaded update APK. */
    fun installDownloadedUpdate() {
        val file = downloadedUpdateFile ?: return
        val ctx = FluxApp.instance
        // First-time installs need the per-app unknown-sources grant; without
        // it the installer intent fails silently. Send the user to grant it,
        // then retry automatically when they return (ON_RESUME hook).
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            pendingInstallAfterPermission = true
            updateDownloadError =
                "Allow installs from Flux in system settings, then you'll be brought back to install."
            runCatching {
                ctx.startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${ctx.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        pendingInstallAfterPermission = false
        val uri = androidx.core.content.FileProvider.getUriForFile(
            ctx,
            "${ctx.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { ctx.startActivity(intent) }
            .onFailure {
                updateDownloadError =
                    "Couldn't open the installer. Allow installs from this app in system settings, then try again."
            }
    }

    /** Called on ON_RESUME: completes an install deferred for the permission grant. */
    fun retryPendingInstallIfPermitted() {
        if (!pendingInstallAfterPermission) return
        val ctx = FluxApp.instance
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) return
        pendingInstallAfterPermission = false
        installDownloadedUpdate()
    }

    fun openUpdateReleasePage() {
        val rel = appUpdateAvailable ?: return
        openUpdateUrl(rel.htmlUrl)
    }

    private fun openUpdateUrl(url: String) {
        if (url.isBlank()) return
        runCatching {
            FluxApp.instance.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun updateAppUpdateEnabled(enabled: Boolean) {
        prefs.appUpdateEnabled = enabled
        appUpdateEnabled = enabled
        if (!enabled) {
            // Drop an in-flight check too: otherwise its late publish
            // resurrects appUpdateAvailable while updates are off.
            updateCheckSeq++
            updateCheckJob?.cancel()
            appUpdateChecking = false
            appUpdateAvailable = null
            showUpdatePopup = false
        } else {
            checkForAppUpdate(force = true)
        }
    }

    fun updateAppUpdateChannel(channel: String) {
        val normalized = channel.trim().lowercase().takeIf { it == "beta" } ?: "stable"
        prefs.appUpdateChannel = normalized
        appUpdateChannel = normalized
        appUpdateAvailable = null
        // A download from the old channel must not carry over as this
        // channel's candidate (dismissAppUpdate-style reset).
        updateDownloadSeq++
        updateDownloadJob?.cancel()
        downloadedUpdateFile = null
        downloadedUpdateVersion = null
        updateDownloadProgress = null
        updateDownloadError = null
        prefs.appUpdateDismissedVersion = ""
        checkForAppUpdate(force = true)
    }

    fun completeFirstLaunchOnboarding(
        name: String,
        avatarId: String,
        customUrl: String,
    ) {
        val preset = FLUX_AVATAR_PRESETS.firstOrNull { it.id == avatarId } ?: FLUX_AVATAR_PRESETS.first()
        val updatedMain = activeProfile.copy(
            name = name,
            avatarId = avatarId,
            avatarColorHex = preset.bgColor,
            customAvatarUrl = customUrl,
            isKids = false,
            blockUnrated = false,
            maxCertification = "",
            pinCode = "",
            biometricEnabled = false,
        )
        updateProfile(updatedMain)
        prefs.hasCompletedOnboarding = true
        hasCompletedOnboarding = true
    }

    fun requestLibraryTab(tabIdx: Int) {
        requestedLibraryTab = tabIdx
    }

    fun consumeLibraryTab() {
        requestedLibraryTab = null
    }

    fun disconnectTrakt() {
        syncGeneration.incrementAndGet()
        traktSyncSeq++
        traktSyncJob?.cancel()
        traktPollSeq++
        traktPollJob?.cancel()
        prefs.traktAccessToken = ""
        prefs.traktRefreshToken = ""
        prefs.traktUsername = ""
        prefs.traktLastActivitiesSig = ""
        traktConnected = false
        traktUsername = ""
        traktDeviceCode = null
        pendingTraktOAuthState = null; prefs.traktOAuthState = ""; prefs.traktCodeVerifier = ""
        traktSyncBusy = false
        TraktClient.clearRefreshCache()
        traktStatusMessage = "Disconnected from Trakt (local device tracking active)"
    }

    // -------------------------------------------------------------------------
    // Simkl Two-Way Sync + Custom Lists (Trakt, Simkl, Letterboxd) -> Home Rows
    // -------------------------------------------------------------------------

    fun startSimklDeviceAuth(clientId: String) {
        simklPollJob?.cancel()
        prefs.simklClientId = clientId
        simklClientId = prefs.simklClientId
        simklSyncBusy = true
        simklStatusMessage = "Requesting Simkl PIN…"
        // Seq token, mirroring the Trakt poll: requestPinCode's runCatching
        // turns a cancelled attempt into Result.failure(CancellationException),
        // whose onFailure clobbered the newer attempt's status/busy.
        val mySeq = ++simklPollSeq
        simklPollJob = viewModelScope.launch {
            SimklAndListsClient.requestPinCode(simklClientId)
                .onSuccess { pin ->
                    if (mySeq != simklPollSeq) return@onSuccess
                    simklPinCode = pin
                    simklSyncBusy = false
                    simklStatusMessage = "Enter ${pin.userCode} at ${pin.verificationUrl}"
                    val deadline = System.currentTimeMillis() + (pin.expiresInSec * 1000L)
                    while (System.currentTimeMillis() < deadline && simklPinCode != null) {
                        delay((pin.intervalSec.coerceAtLeast(3)) * 1000L)
                        val tok = SimklAndListsClient.pollPinToken(simklClientId, pin.userCode)
                        if (!tok.isNullOrBlank()) {
                            if (mySeq != simklPollSeq) return@onSuccess
                            prefs.simklAccessToken = tok
                            simklConnected = true
                            simklPinCode = null
                            syncSimklFull(silent = false)
                            break
                        }
                    }
                    // Same silent deadline exit as the Trakt poll: still
                    // holding THIS pin here means it expired unused.
                    if (mySeq == simklPollSeq && simklPinCode == pin) {
                        simklPinCode = null
                        simklStatusMessage = "Simkl PIN expired. Request a new PIN and try again."
                    }
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    if (mySeq != simklPollSeq) return@onFailure
                    simklSyncBusy = false
                    simklStatusMessage = err.message ?: "Failed to request Simkl PIN"
                }
        }
    }

    fun connectSimklToken(clientId: String, accessToken: String) {
        simklPollSeq++
        simklPollJob?.cancel()
        prefs.simklClientId = clientId
        prefs.simklAccessToken = accessToken
        simklClientId = prefs.simklClientId
        simklConnected = prefs.isSimklConnected
        if (simklConnected) {
            syncSimklFull(silent = false)
        } else {
            simklStatusMessage = "Provide both Simkl Client ID and Access Token."
        }
    }

    fun syncSimklFull(silent: Boolean = false) {
        if (!prefs.isSimklConnected) return
        // Generation guard mirroring syncTraktFull: without it, a sync
        // started under the previous profile publishes its snapshot into
        // the NEW profile's prefs (pKey resolves at completion time),
        // and a sync finishing after disconnect resurrects the lists.
        val gen = simklSyncGeneration.get()
        // Cancel-and-replace, mirroring syncTraktFull.
        simklSyncJob?.cancel()
        val mySeq = ++simklSyncSeq
        simklSyncBusy = !silent
        if (!silent) {
            simklStatusMessage = "Syncing Simkl library…"
        }
        simklSyncJob = viewModelScope.launch {
            SimklAndListsClient.fetchLibrarySnapshot(prefs.simklClientId, prefs.simklAccessToken)
                .onSuccess { snap ->
                    if (gen != simklSyncGeneration.get() || mySeq != simklSyncSeq) return@onSuccess
                    watchedIds = prefs.replaceWatchedIds(
                        LibraryMergePolicy.unionIds(watchedIds, snap.watchedIds)
                    )
                    watchedEpisodes = LibraryMergePolicy.unionEpisodes(watchedEpisodes, snap.watchedEpisodes)
                        .also { prefs.saveWatchedEpisodes(it) }
                    userRatings = LibraryMergePolicy.mergeRatings(userRatings, snap.ratings)
                        .also { prefs.saveUserRatings(it) }
                    watchlist = prefs.replaceWatchlist(
                        LibraryMergePolicy.mergeWatchlist(watchlist, snap.watchlist)
                    )
                    history = prefs.replaceHistory(
                        LibraryMergePolicy.mergeHistory(
                            history,
                            snap.history.filterNot { entry ->
                                ContinueWatchingPolicy.isDismissed(entry.item, dismissedContinueWatchingKeys)
                            },
                        )
                    )
                    simklConnected = true
                    simklSyncBusy = false
                    if (!silent) {
                        simklStatusMessage = "Synced Simkl: ${snap.watchedIds.size} movies, ${snap.watchedEpisodes.size} shows, ${snap.watchlist.size} watchlist"
                    }
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    if (gen != simklSyncGeneration.get() || mySeq != simklSyncSeq) return@onFailure
                    simklSyncBusy = false
                    if (!silent) simklStatusMessage = err.message ?: "Simkl sync failed"
                }
        }
    }

    fun disconnectSimkl() {
        simklPollSeq++
        simklSyncSeq++
        simklSyncJob?.cancel()
        simklSyncGeneration.incrementAndGet()
        simklPollJob?.cancel()
        simklSyncBusy = false
        prefs.simklAccessToken = ""
        simklConnected = false
        simklPinCode = null
        simklStatusMessage = "Disconnected from Simkl"
    }

    // -------------------------------------------------------------------------
    // Fast login: Stremio Core (email/password), debrid key verify, AniList token
    // -------------------------------------------------------------------------

    /**
     * Device-link Stremio sign-in (the TV-style flow): creates a short-lived
     * link code, opens https://link.stremio.com/<code> in the system browser
     * (which redirects to stremio.com/login), then polls readLink until the
     * user finishes logging in there and the authKey arrives. No password
     * ever touches the app.
     */
    fun startStremioLinkLogin() {
        stremioLinkJob?.cancel()
        val mySeq = ++stremioLinkSeq
        stremioLinkBusy = true
        stremioLinkCode = null
        stremioCoreBusy = true
        stremioCoreMessage = "Opening Stremio in your browser…"
        stremioLinkJob = viewModelScope.launch {
            try {
                val page = Http.get(StremioCoreSync.createLinkUrl(), acceptJson = true)
                if (mySeq != stremioLinkSeq) return@launch
                val link = if (page.code in 200..299) {
                    StremioCoreSync.parseLinkCodeResponse(page.body)
                } else {
                    null
                }
                if (link == null) {
                    stremioLinkBusy = false
                    stremioCoreBusy = false
                    stremioCoreMessage = "Couldn't start Stremio sign-in. Check your connection and try again."
                    return@launch
                }
                stremioLinkCode = link.code
                stremioCoreMessage = "Complete Stremio sign-in in your browser, then return here (code ${link.code})…"
                runCatching {
                    FluxApp.instance.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(link.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                val deadline = System.currentTimeMillis() + 5L * 60L * 1000L
                while (System.currentTimeMillis() < deadline) {
                    if (mySeq != stremioLinkSeq) return@launch
                    delay(3_000L)
                    val readPage = runCatching {
                        Http.get(StremioCoreSync.readLinkUrl(link.code), acceptJson = true)
                    }.getOrNull()
                    if (mySeq != stremioLinkSeq) return@launch
                    when (val res = StremioCoreSync.parseLinkReadResponse(readPage?.body)) {
                        is StremioCoreSync.LinkReadResult.Success -> {
                            stremioLinkBusy = false
                            stremioLinkCode = null
                            connectStremioFromWeb(res.authKey, null)
                            return@launch
                        }
                        StremioCoreSync.LinkReadResult.Pending -> Unit
                        is StremioCoreSync.LinkReadResult.Failed -> {
                            stremioLinkBusy = false
                            stremioLinkCode = null
                            stremioCoreBusy = false
                            stremioCoreMessage = "Stremio sign-in failed: ${res.message}"
                            return@launch
                        }
                    }
                }
                if (mySeq == stremioLinkSeq) {
                    stremioLinkBusy = false
                    stremioLinkCode = null
                    stremioCoreBusy = false
                    stremioCoreMessage = "Stremio sign-in timed out. Tap Sign in to try again."
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (mySeq == stremioLinkSeq) {
                    stremioLinkBusy = false
                    stremioLinkCode = null
                    stremioCoreBusy = false
                    stremioCoreMessage = "Couldn't start Stremio sign-in. Check your connection and try again."
                }
            }
        }
    }

    fun cancelStremioLinkLogin() {
        stremioLinkSeq++
        stremioLinkJob?.cancel()
        stremioLinkBusy = false
        stremioLinkCode = null
        stremioCoreBusy = false
        if (!stremioCoreConnected) {
            stremioCoreMessage = "Stremio sign-in cancelled."
        }
    }

    fun disconnectStremioCore() {
        stremioLinkSeq++
        stremioLinkJob?.cancel()
        stremioSyncSeq++
        stremioSyncJob?.cancel()
        stremioSyncGeneration.incrementAndGet()
        stremioLinkBusy = false
        stremioLinkCode = null
        prefs.stremioCoreAuthKey = ""
        prefs.stremioCoreEmail = ""
        stremioCoreConnected = false
        stremioCoreBusy = false
        stremioCoreMessage = "Disconnected from Stremio"
    }

    /** Applies a Stremio session from the device-link login. */
    fun connectStremioFromWeb(authKey: String, email: String?) {
        val cleanKey = authKey.trim()
        if (cleanKey.isBlank()) return
        val cleanEmail = email?.trim().orEmpty()
        prefs.stremioCoreAuthKey = cleanKey
        if (cleanEmail.isNotBlank()) prefs.stremioCoreEmail = cleanEmail
        stremioCoreConnected = true
        stremioCoreBusy = false
        stremioCoreMessage = if (cleanEmail.isNotBlank()) {
            "Signed in to Stremio as $cleanEmail"
        } else {
            "Signed in to Stremio"
        }
        syncStremioFull(silent = false)
    }

    /**
     * Full 2-way Stremio sync:
     * 1) Pulls/pushes add-on collection (`addonCollectionGet` / `addonCollectionSet`).
     * 2) Pulls/pushes library + watchlist + watch progress (`datastoreMeta` /
     *    `datastoreGet` / `datastorePut`).
     */
    fun syncStremioFull(silent: Boolean = false) {
        val authKey = prefs.stremioCoreAuthKey.trim()
        if (authKey.isBlank()) return
        val gen = stremioSyncGeneration.get()
        stremioSyncJob?.cancel()
        val mySeq = ++stremioSyncSeq
        if (!silent) {
            stremioCoreBusy = true
            stremioCoreMessage = "Syncing with Stremio…"
        }
        stremioSyncJob = viewModelScope.launch {
            fun isCurrent() =
                gen == stremioSyncGeneration.get() &&
                    mySeq == stremioSyncSeq &&
                    prefs.stremioCoreAuthKey.trim() == authKey

            try {
                val (pulledAddons, pushedAddons, newCatalogs) = syncStremioAddonsTwoWay(authKey, gen, mySeq)
                if (!isCurrent()) return@launch
                val (pulledLib, pushedLib) = syncStremioLibraryTwoWay(authKey, gen, mySeq)
                if (!isCurrent()) return@launch
                stremioCoreBusy = false
                val failed = stremioCoreMessage?.startsWith("Stremio sync failed") == true
                if (!failed && (!silent || pulledAddons > 0 || pushedAddons > 0 || pulledLib > 0 || pushedLib > 0)) {
                    stremioCoreMessage = "Synced Stremio · ↓$pulledAddons ↑$pushedAddons addons · ↓$pulledLib ↑$pushedLib library"
                }
                if (newCatalogs) loadHome(silent = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent()) return@launch
                stremioCoreBusy = false
                if (!silent) {
                    stremioCoreMessage = "Stremio sync failed: ${e.message ?: "network error"}"
                }
            }
        }
    }

    private suspend fun stremioApiPost(endpoint: String, body: String): Http.ApiResponse =
        Http.request(
            url = "${StremioCoreSync.API_BASE}/$endpoint",
            method = "POST",
            headers = mapOf(
                "Origin" to "https://app.strem.io",
                "Referer" to "https://app.strem.io/",
            ),
            body = body,
            contentType = "application/json",
        )

    private suspend fun syncStremioAddonsTwoWay(
        authKey: String,
        gen: Long,
        mySeq: Int,
    ): Triple<Int, Int, Boolean> {
        val resp = runCatching {
            stremioApiPost("addonCollectionGet", StremioCoreSync.addonCollectionGetPayload(authKey))
        }.getOrNull() ?: run {
            stremioCoreMessage = "Stremio sync failed: could not reach api.strem.io"
            return Triple(0, 0, false)
        }
        if (resp.code !in 200..299) {
            stremioCoreMessage = "Stremio sync failed: addon collection HTTP ${resp.code}"
            return Triple(0, 0, false)
        }
        if (gen != stremioSyncGeneration.get() || mySeq != stremioSyncSeq || prefs.stremioCoreAuthKey.trim() != authKey) {
            return Triple(0, 0, false)
        }

        val synced = StremioCoreSync.parseAddonCollection(resp.body)
        fun keyOf(config: com.dwip.flux.data.StremioAddonConfig): String =
            (StremioAddonClient.normalizeAddonBaseUrl(config.baseUrl)
                ?: config.baseUrl.trim().trimEnd('/').removeSuffix("/manifest.json"))
                .trimEnd('/').lowercase()

        var pulledCount = 0
        var hasNewCatalogs = false
        if (synced.isNotEmpty()) {
            val incomingByKey = synced.associateBy { keyOf(it) }
            val merged = addons.map { existing ->
                val incoming = incomingByKey[keyOf(existing)]
                if (incoming == null) {
                    existing
                } else {
                    existing.copy(
                        baseUrl = incoming.baseUrl.ifBlank { existing.baseUrl },
                        name = incoming.name,
                        description = incoming.description.ifBlank { existing.description },
                        logo = incoming.logo ?: existing.logo,
                        supportsMeta = incoming.supportsMeta,
                        supportsStreams = incoming.supportsStreams,
                        supportsSubtitles = incoming.supportsSubtitles,
                        streamTypes = incoming.streamTypes.ifEmpty { existing.streamTypes },
                        streamIdPrefixes = incoming.streamIdPrefixes.ifEmpty { existing.streamIdPrefixes },
                        catalogs = incoming.catalogs.ifEmpty { existing.catalogs },
                    )
                }
            }
            val existingKeys = merged.map { keyOf(it) }.toSet()
            val added = synced.filter { keyOf(it) !in existingKeys }
            pulledCount = added.size
            if (added.isNotEmpty() || merged != addons) {
                hasNewCatalogs = added.any { it.catalogs.isNotEmpty() }
                val result = merged + added
                addons = result
                prefs.saveAddons(result)
            }
        }

        // Push any local enabled non-builtIn addons not present in Stremio's collection
        val incomingKeys = synced.map { keyOf(it) }.toSet()
        val localMissing = addons.filter { !it.builtIn && it.enabled && keyOf(it) !in incomingKeys }
        var pushedCount = 0
        if (localMissing.isNotEmpty()) {
            val manifests = coroutineScope {
                localMissing.map { addon ->
                    async {
                        val manifestUrl = addon.manifestUrl
                        val fetched = runCatching {
                            val page = Http.get(manifestUrl, acceptJson = true, totalTimeoutMs = 4_000L)
                            if (page.code in 200..299 && page.body.isNotBlank()) {
                                org.json.JSONObject(page.body)
                            } else null
                        }.getOrNull()
                        keyOf(addon) to fetched
                    }
                }.awaitAll().mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
            }
            val (mergedArray, newPushed) = StremioCoreSync.mergeAddonCollectionForPush(
                rawCollectionJson = resp.body,
                localAddons = addons,
                fetchedManifestsByKey = manifests,
            )
            if (newPushed > 0) {
                val setResp = runCatching {
                    stremioApiPost(
                        "addonCollectionSet",
                        StremioCoreSync.addonCollectionSetPayload(authKey, mergedArray),
                    )
                }.getOrNull()
                if (setResp != null && setResp.code in 200..299 &&
                    StremioCoreSync.parseAuthError(setResp.body) == null
                ) {
                    pushedCount = newPushed
                }
            }
        }
        return Triple(pulledCount, pushedCount, hasNewCatalogs)
    }

    private suspend fun syncStremioLibraryTwoWay(
        authKey: String,
        gen: Long,
        mySeq: Int,
    ): Pair<Int, Int> {
        val metaResp = runCatching {
            stremioApiPost(
                "datastoreMeta",
                StremioCoreSync.datastoreMetaPayload(authKey, StremioCoreSync.LIBRARY_COLLECTION),
            )
        }.getOrNull()
        val remoteIds = if (metaResp != null && metaResp.code in 200..299) {
            StremioCoreSync.parseDatastoreMetaIds(metaResp.body)
        } else {
            emptyList()
        }

        val remoteItems = mutableListOf<com.dwip.flux.data.CoreLibraryItem>()
        for (chunk in remoteIds.chunked(200)) {
            val getResp = runCatching {
                stremioApiPost(
                    "datastoreGet",
                    StremioCoreSync.datastoreGetPayload(authKey, StremioCoreSync.LIBRARY_COLLECTION, chunk),
                )
            }.getOrNull() ?: continue
            if (getResp.code in 200..299) {
                remoteItems += StremioCoreSync.parseDatastoreItems(getResp.body)
            }
        }

        if (gen != stremioSyncGeneration.get() || mySeq != stremioSyncSeq || prefs.stremioCoreAuthKey.trim() != authKey) {
            return 0 to 0
        }

        val plan = StremioCoreSync.planTwoWayLibrarySync(
            localWatchlist = watchlist,
            localHistory = history,
            localWatchedIds = watchedIds,
            localWatchedEpisodes = watchedEpisodes,
            remoteItems = remoteItems,
        )

        if (plan.mergedWatchlist !== watchlist) {
            val candidate = plan.mergedWatchlist
            watchlist = candidate
            enqueueLibraryPersist("watchlist") { prefs.replaceWatchlist(candidate) }
        }
        if (plan.mergedHistory !== history) {
            val candidate = plan.mergedHistory
            history = candidate
            enqueueLibraryPersist("history") { prefs.replaceHistory(candidate) }
        }
        if (plan.mergedWatchedIds !== watchedIds) {
            val candidate = plan.mergedWatchedIds
            watchedIds = candidate
            enqueueLibraryPersist("watched") { prefs.replaceWatchedIds(candidate) }
        }
        if (plan.mergedWatchedEpisodes !== watchedEpisodes) {
            val candidate = plan.mergedWatchedEpisodes
            watchedEpisodes = candidate
            enqueueLibraryPersist("episodes") { prefs.saveWatchedEpisodes(candidate) }
        }

        var pushedCount = 0
        for (batch in plan.toPush.chunked(100)) {
            val putResp = runCatching {
                stremioApiPost(
                    "datastorePut",
                    StremioCoreSync.datastorePutPayload(
                        authKey = authKey,
                        collection = StremioCoreSync.LIBRARY_COLLECTION,
                        changes = batch,
                        includeMetadata = true,
                    ),
                )
            }.getOrNull() ?: continue
            if (putResp.code in 200..299 && StremioCoreSync.parseDatastorePutResult(putResp.body)) {
                pushedCount += batch.size
            }
        }
        return plan.pulledCount to pushedCount
    }

    private suspend fun pushStremioLibraryItem(
        item: MediaItem,
        removed: Boolean,
        progressMs: Long? = null,
        durationMs: Long? = null,
        season: Int? = null,
        episode: Int? = null,
    ) {
        val authKey = prefs.stremioCoreAuthKey.trim()
        if (authKey.isBlank()) return
        val key = (item.imdbId ?: item.id).trim()
        if (key.isBlank()) return
        val videoId = if (season != null && episode != null) "$key:$season:$episode" else key
        val change = com.dwip.flux.data.CoreLibraryItem(
            id = key,
            removed = removed,
            name = item.title,
            type = if (item.kind == MediaKind.SERIES) "series" else "movie",
            poster = item.poster,
            year = item.year,
            lastWatchedMs = if (removed) null else System.currentTimeMillis(),
            progressMs = progressMs,
            durationMs = durationMs,
            videoId = videoId,
        )
        runCatching {
            stremioApiPost(
                "datastorePut",
                StremioCoreSync.datastorePutPayload(
                    authKey = authKey,
                    collection = StremioCoreSync.LIBRARY_COLLECTION,
                    changes = listOf(change),
                    includeMetadata = true,
                ),
            )
        }
    }

    fun verifyServiceKey(provider: String, key: String) {
        val cleanKey = key.trim()
        if (cleanKey.isBlank()) {
            debridVerifyMessage = "Paste an API key first."
            return
        }
        val normalized = provider.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
        val label = when (normalized) {
            "realdebrid" -> "Real-Debrid"
            "torbox" -> "TorBox"
            "alldebrid" -> "AllDebrid"
            else -> null
        }
        if (label == null) {
            debridVerifyMessage = "Unknown provider — pick Real-Debrid, TorBox or AllDebrid."
            return
        }
        debridVerifyJob?.cancel()
        // Seq token: the cancelled attempt's blocking HTTP can still
        // return and publish/persist its (stale) key or clear the newer
        // attempt's busy spinner from its finally block.
        val mySeq = ++debridVerifySeq
        debridVerifyBusy = true
        debridVerifyMessage = "Checking $label key…"
        debridVerifyJob = viewModelScope.launch {
            try {
                val (url, headers) = when (normalized) {
                    "torbox" -> ServiceLogin.torBoxUserRequest(cleanKey)
                    "alldebrid" -> ServiceLogin.allDebridPingRequest(cleanKey)
                    else -> ServiceLogin.realDebridUserRequest(cleanKey)
                }
                val result = runCatching {
                    Http.request(url = url, method = "GET", headers = headers)
                }
                result
                    .onSuccess { resp ->
                        if (mySeq != debridVerifySeq) return@onSuccess
                        val ok = resp.code in 200..299 && when (normalized) {
                            "torbox" -> ServiceLogin.parseTorBoxUser(resp.body)
                            "alldebrid" -> ServiceLogin.parseAllDebridPing(resp.body)
                            else -> ServiceLogin.parseRealDebridUser(resp.body)
                        }
                        if (ok) {
                            // Verify also persists a valid key into the existing
                            // debrid prefs fields (and VM state), so Settings'
                            // Verify button acts as a save too.
                            when (normalized) {
                                "torbox" -> {
                                    prefs.torBoxKey = cleanKey
                                    torBoxKey = prefs.torBoxKey
                                }
                                "alldebrid" -> {
                                    prefs.allDebridKey = cleanKey
                                    allDebridKey = prefs.allDebridKey
                                }
                                else -> {
                                    prefs.realDebridKey = cleanKey
                                    realDebridKey = prefs.realDebridKey
                                }
                            }
                            debridVerifyMessage = "$label key OK"
                        } else {
                            debridVerifyMessage = "$label key rejected (HTTP ${resp.code})"
                        }
                    }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        if (mySeq != debridVerifySeq) return@onFailure
                        debridVerifyMessage =
                            "$label key check failed: ${err.message ?: "network error"}"
                    }
            } finally {
                if (mySeq == debridVerifySeq) debridVerifyBusy = false
            }
        }
    }

    fun loginAniListWithToken(token: String) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) {
            anilistMessage = "Paste an AniList access token first."
            return
        }
        prefs.anilistAccessToken = cleanToken
        anilistConnected = prefs.isAniListConnected
        anilistMessage = "AniList token saved"
    }

    fun disconnectAniList() {
        prefs.anilistAccessToken = ""
        anilistConnected = false
        anilistMessage = "Disconnected from AniList"
    }

    fun addCustomList(title: String, provider: CustomListProvider, urlOrSlug: String) {
        val cleanUrl = urlOrSlug.trim()
        if (cleanUrl.isBlank()) return
        val cfg = CustomListConfig(
            id = "${provider.key}:${cleanUrl.hashCode()}:${System.currentTimeMillis()}",
            title = title.trim().ifBlank { "${provider.label} List" },
            urlOrSlug = cleanUrl,
            provider = provider,
            enabled = true,
        )
        val updated = customLists + cfg
        customLists = updated
        prefs.saveCustomLists(updated)
        refreshCustomLists()
    }

    fun removeCustomList(id: String) {
        val updated = customLists.filterNot { it.id == id }
        customLists = updated
        prefs.saveCustomLists(updated)
        customListRows = customListRows.filterNot { it.config.id == id }
    }

    fun refreshCustomLists(hardRefresh: Boolean = false) {
        val active = customLists.filter { it.enabled }
        // Seq token: two overlapping refreshes (startup + user refresh)
        // share the same `active` list, so the equality check below alone
        // let the OLDER fetch overwrite the newer one's rows.
        val mySeq = ++customListSeq
        if (active.isEmpty()) {
            customListRows = emptyList()
            return
        }
        customListRows = active.map { CustomListRow(it, loading = true) }
        val fetchContext = if (hardRefresh) Http.NoCacheContext else EmptyCoroutineContext
        viewModelScope.launch(fetchContext) {
            val loaded = active.map { cfg ->
                async {
                    val res = SimklAndListsClient.fetchCustomListItems(
                        config = cfg,
                        traktClientId = prefs.traktClientId,
                        traktToken = prefs.traktAccessToken,
                        simklClientId = prefs.simklClientId,
                        simklToken = prefs.simklAccessToken,
                    )
                    res.fold(
                        onSuccess = { items -> CustomListRow(cfg, items = items, loading = false) },
                        onFailure = { err -> CustomListRow(cfg, items = emptyList(), loading = false, error = err.message) },
                    )
                }
            }.map { it.await() }
            // A list deleted/disabled (or a profile switched) while this
            // untracked fetch was in flight must not resurrect its rows.
            if (mySeq != customListSeq || customLists.filter { it.enabled } != active) return@launch
            customListRows = loaded
        }
    }

    // -------------------------------------------------------------------------
    // Real-Time Debrid Cloud Browser
    // -------------------------------------------------------------------------

    fun refreshDebridCloud() {
        val cfg = prefs.debridConfig()
        if (!cfg.hasCloudBrowser) {
            debridCloudFiles = emptyList()
            debridCloudError = "Add a Real-Debrid, TorBox, or AllDebrid API key in Settings -> Debrid."
            return
        }
        // Captured synchronously, not inside the launch: the token must
        // invalidate superseded fetches at call time, before scheduling.
        val myCloudSeq = ++debridCloudSeq
        viewModelScope.launch {
            debridCloudLoading = true
            debridCloudError = null
            runCatching {
                DebridResolver.fetchAllCloudFiles(cfg)
            }.onSuccess { files ->
                // A second refresh superseded this one while it fetched: its
                // slow completion must not overwrite the newer result (or
                // clear the newer load's spinner state).
                if (myCloudSeq != debridCloudSeq) return@onSuccess
                debridCloudFiles = files
                debridCloudLoading = false
                if (files.isEmpty()) {
                    debridCloudError = "No torrents or downloads found in your Debrid cloud."
                }
            }.onFailure { err ->
                if (myCloudSeq != debridCloudSeq) return@onFailure
                debridCloudLoading = false
                debridCloudError = err.message ?: "Failed to load Debrid cloud."
            }
        }
    }

    fun streamDebridCloudFile(file: DebridCloudFile) {
        // Latest tap wins: without tracking, two rapid taps on different
        // cloud files launched the player for whichever unrestrict
        // finished last, not the file tapped last.
        debridStreamJob?.cancel()
        val mySeq = ++debridStreamSeq
        debridStreamJob = viewModelScope.launch {
            debridCloudError = null
            DebridResolver.unrestrictCloudFile(file, prefs.debridConfig())
                .onSuccess { opt ->
                    if (mySeq != debridStreamSeq) return@onSuccess
                    val pseudoItem = MediaItem(
                        id = "debrid:${file.provider.key}:${file.id}",
                        title = file.name,
                        poster = null,
                        source = SourceId.CINEMETA,
                        kind = MediaKind.MOVIE,
                        overview = "${file.provider.label} Cloud • ${file.sizeLabel}",
                    )
                    launchPlayer(pseudoItem, listOf(opt), 0, episodeLabel = null)
                }
                .onFailure { err ->
                    if (mySeq != debridStreamSeq) return@onFailure
                    debridCloudError = err.message ?: "Could not unrestrict file."
                }
        }
    }

    fun deleteDebridCloudFile(file: DebridCloudFile) {
        viewModelScope.launch {
            val ok = DebridResolver.deleteCloudFile(file, prefs.debridConfig())
            if (ok) {
                // Invalidate any refresh still in flight: its older
                // listing would otherwise resurrect the deleted file.
                debridCloudSeq++
                debridCloudFiles = debridCloudFiles.filterNot { it.id == file.id && it.provider == file.provider && it.kind == file.kind }
            } else {
                debridCloudError = "Delete failed for ${file.name}."
            }
        }
    }

    fun runDiagnostics() {
        if (diagnosticState.running) return
        diagnosticState = DiagnosticState(running = true, lines = listOf("Starting live addon & scraper check…"))
        viewModelScope.launch {
            val log = mutableListOf<String>()
            fun push(s: String) {
                log += s
                diagnosticState = diagnosticState.copy(lines = log.toList())
            }
            try {
                val cm = CinemetaSource.trendingMovies()
                push("Cinemeta trending -> ${cm.size} items")

                addons.filter { it.enabled && it.id != "com.linvo.cinemeta" }.forEach { addon ->
                    addon.catalogs.firstOrNull()?.let { cat ->
                        val items = runCatching { StremioAddonClient.fetchCatalog(addon, cat) }.getOrDefault(emptyList())
                        push("${addon.name} (${cat.name}) -> ${items.size} items")
                    }
                    if (addon.supportsStreams) {
                        val inception = MediaItem("tt1375666", "Inception", null, SourceId.CINEMETA, kind = MediaKind.MOVIE, imdbId = "tt1375666")
                        val streams = runCatching { StremioAddonClient.fetchAddonStreams(listOf(addon), inception, "27205") }.getOrDefault(emptyList())
                        push("${addon.name} (Streams test tt1375666) -> ${streams.size} streams")
                    }
                }
                if (nuvioPlugins.any { it.enabled }) {
                    val npStreams = runCatching { NuvioPluginClient.fetchPluginStreams(nuvioPlugins, "27205", MediaKind.MOVIE) }.getOrDefault(emptyList())
                    push("Nuvio JS Plugins (${nuvioPlugins.count { it.enabled }} active) -> ${npStreams.size} streams")
                }

                Hdhub4uSource.clearCache()
                val hBase = Hdhub4uSource.base()
                push("HDHub4u base -> $hBase")
                val hHome = Hdhub4uSource.home()
                push("HDHub4u home -> ${hHome.size} items")
                hHome.firstOrNull()?.let { sampleH ->
                    val detail = Hdhub4uSource.detail(sampleH)
                    push("HDHub4u detail -> ${detail.files.size} links")
                    detail.files.firstOrNull()?.let { f ->
                        when (val res = resolver.resolve(f.url, detail.item.id)) {
                            is ResolveResult.Success -> push("HDHub4u resolve -> OK (${res.options.firstOrNull()?.label ?: "no options"})")
                            is ResolveResult.Failure -> push("HDHub4u resolve -> FAIL (${res.message})")
                        }
                    }
                }

                FourKhdhubSource.clearCache()
                val kBase = FourKhdhubSource.base()
                push("4KHDHub base -> $kBase")
                val kHome = FourKhdhubSource.home()
                push("4KHDHub home -> ${kHome.size} items")
                kHome.firstOrNull()?.let { sampleK ->
                    val detail = FourKhdhubSource.detail(sampleK)
                    push("4KHDHub detail -> ${detail.files.size} links")
                    detail.files.firstOrNull()?.let { f ->
                        when (val res = resolver.resolve(f.url, detail.item.id)) {
                            is ResolveResult.Success -> push("4KHDHub resolve -> OK (${res.options.firstOrNull()?.label ?: "no options"})")
                            is ResolveResult.Failure -> push("4KHDHub resolve -> FAIL (${res.message})")
                        }
                    }
                }
                push("Done.")
            } catch (e: Exception) {
                push("Error: ${e.message}")
            } finally {
                diagnosticState = diagnosticState.copy(running = false)
            }
        }
    }
}
