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

enum class HomeFilter(val label: String) {
    ALL("For You"),
    MOVIES("Movies"),
    SERIES("Series"),
    ANIME("Anime"),
    STREAMING("Streaming"),
}

data class CatalogRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val items: List<MediaItem>,
    val category: HomeFilter = HomeFilter.ALL,
)

data class HomeUiState(
    val heroItems: List<MediaItem> = emptyList(),
    val rows: List<CatalogRow> = emptyList(),
    val filter: HomeFilter = HomeFilter.ALL,
    val loading: Boolean = false,
    val error: String? = null,
    val visibleRows: List<CatalogRow> = homeVisibleRows(rows, filter),
)

/**
 * A deep-link install awaiting explicit user confirmation. Deep links are
 * browsable/exported input: nothing installs (least of all JS plugin
 * repos, whose code later runs in QuickJS) until the user confirms the
 * host shown in the dialog.
 */
data class DeepLinkInstallRequest(
    val url: String,
    val host: String,
    val likelyPluginRepo: Boolean,
)

data class ProviderUrlOverrides(
    val moviebox: String = "",
    val castle: String = "",
    val anifam: String = "",
    val pikashow: String = "",
    val mxplayer: String = "",
    val embedServers: String = "",
)

/**
 * Staged `flux://web-setup` QR transfer request awaiting user confirmation
 * before posting addons, plugins, logins, and settings to the PC's FluxWeb server.
 */
data class WebSetupTransferRequest(
    val id: String,
    val targetUrl: String,
    val hostDisplay: String,
    val addonCount: Int,
    val pluginCount: Int,
    val customListCount: Int = 0,
    val watchedCount: Int = 0,
    val watchlistCount: Int = 0,
    val historyCount: Int = 0,
)

enum class SearchMode(val label: String) {
    CATALOG("All Addons"),
    HDHUB4U("HDHub4u"),
    FOURKHDHUB("4KHDHub"),
}

data class SearchUiState(
    val query: String = "",
    val mode: SearchMode = SearchMode.CATALOG,
    val items: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val visibleLimit: Int = 18,
    val nextSkip: Int = 20,
    val canLoadMore: Boolean = false,
    val searched: Boolean = false,
    val error: String? = null,
)

data class DetailUiState(
    val item: MediaItem? = null,
    val detail: MediaDetail? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val selectedSeason: Int = 1,
    val recommendedSeason: Int? = null,
    val recommendedEpisode: Int? = null,
    val isResumeMidEpisode: Boolean = false,
    val resumeProgressPct: Float = 0f,
    val matchedFiles: List<FileLink> = emptyList(),
    val loadingStreams: Boolean = false,
    val streamSheetOpen: Boolean = false,
    val activeEpisodeLabel: String? = null,
    val resolvingFile: FileLink? = null,
    val resolveLogs: List<String> = emptyList(),
    val resolvedOptions: List<StreamOption> = emptyList(),
    val resolveError: String? = null,
    val downloadSheetOpen: Boolean = false,
    val previewOption: StreamOption? = null,
    val previewBusy: Boolean = false,
    val previewError: String? = null,
)

data class PlayerSession(
    val item: MediaItem,
    val options: List<StreamOption>,
    val activeIndex: Int = 0,
    val resumePositionMs: Long = 0L,
    val episodeLabel: String? = null,
    val engineMode: PlaybackEngineMode = PlaybackEngineMode.AUTO,
    val advisories: List<ContentAdvisory> = emptyList(),
    val synopsis: String? = null,
    val sourceFiles: List<FileLink> = emptyList(),
    val externalSubtitles: List<SubtitleTrack> = emptyList(),
    val activeSeason: Int? = null,
    val activeEpisode: Int? = null,
    val switchingSource: Boolean = false,
    /** Terminal: auto-failover ran out of backup candidates. The player
     *  surfaces this as a real error instead of buffering forever. */
    val failoverExhausted: Boolean = false,
    val introSkipData: IntroSkipData = IntroSkipData(),
    val failoverBanner: String? = null,
    val nextEpisodeLabel: String? = null,
    val nextEpisodePrefetched: Boolean = false,
    val isPipDocked: Boolean = false,
    /** Playback was launched from a WebView embed handoff. Such a session
     *  must not silently auto-fail over into unrelated providers' streams —
     *  the user picked that embed, so a failure is reported instead. */
    val fromEmbed: Boolean = false,
)

/**
 * An embed/external page being shown in the in-app WebView embed player.
 * The WebView runs the page's own JS; when it captures a direct stream URL
 * the ViewModel swaps this session for a native [PlayerSession].
 */
data class EmbedSession(
    val item: MediaItem,
    val embedUrl: String,
    val label: String,
    val headers: Map<String, String> = emptyMap(),
    val episodeLabel: String? = null,
    /** Remaining embed providers for this title, in pick order (url to label). */
    val fallbackEmbeds: List<Pair<String, String>> = emptyList(),
)

data class PrefetchedEpisodeStream(
    val key: String,
    val item: MediaItem,
    val season: Int,
    val episode: Int,
    val episodeLabel: String,
    val options: List<StreamOption>,
    val sourceFiles: List<FileLink>,
    val introSkipData: IntroSkipData,
)

data class DiagnosticState(
    val running: Boolean = false,
    val lines: List<String> = emptyList(),
)

/** Play-on-PC LAN cast session shown in the player dialog. */
data class LanCastUiState(
    val running: Boolean = false,
    val url: String? = null,
    val pcConnected: Boolean = false,
    val pcPlaying: Boolean = false,
    val audioToPhone: Boolean = true,
    val manualSyncMs: Int = 0,
    val error: String? = null,
)

data class AddonInstallState(
    val busy: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
)
