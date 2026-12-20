package com.dwip.flux

import com.dwip.flux.data.CloudStreamPluginConfig
import com.dwip.flux.data.CustomListConfig
import com.dwip.flux.data.CustomListProvider
import com.dwip.flux.data.FavoritePin
import com.dwip.flux.data.FavoritePinType
import com.dwip.flux.data.HistoryEntry
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.NuvioPluginConfig
import com.dwip.flux.data.PlayerAudioConfig
import com.dwip.flux.data.SourceId
import com.dwip.flux.data.StremioAddonConfig
import com.dwip.flux.data.SubtitleStyleConfig
import com.dwip.flux.data.WatchedMediaRecord
import com.dwip.flux.data.WebSetupTransfer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WebSetupTransferTest {

    @Test
    fun parseSetupLink_acceptsValidLanTargetAndId() {
        val id = "0123456789abcdef0123456789abcdef"
        val url = "http://192.168.1.42:3200/api/transfer/$id"
        val link = "flux://web-setup?id=$id&url=${java.net.URLEncoder.encode(url, "UTF-8")}"

        val parsed = WebSetupTransfer.parseSetupLink(link)
        assertNotNull(parsed)
        assertEquals(id, parsed?.id)
        assertEquals(url, parsed?.targetUrl)
        assertEquals("192.168.1.42:3200", parsed?.hostDisplay)
    }

    @Test
    fun parseSetupLink_rejectsPublicHostsAndSpoofedRoutes() {
        val id = "0123456789abcdef0123456789abcdef"
        val evil = "https://evil.example.com/api/transfer/$id"
        assertNull(
            WebSetupTransfer.parseSetupLink(
                "flux://web-setup?id=$id&url=${java.net.URLEncoder.encode(evil, "UTF-8")}"
            )
        )
        assertNull(
            WebSetupTransfer.parseSetupLink(
                "flux://web-setup-evil?id=$id&url=http://192.168.1.42:3200/api/transfer/$id"
            )
        )
        assertNull(
            WebSetupTransfer.parseSetupLink(
                "flux://web-setup?id=$id&url=http://192.168.1.42:3200/api/transfer/other000000000000"
            )
        )
    }

    @Test
    fun buildPayloadJson_includesAddonsPluginsAccountsSettingsAndHistory() {
        val json = WebSetupTransfer.buildPayloadJson(
            addons = listOf(
                StremioAddonConfig(
                    id = "com.torrentio",
                    name = "Torrentio",
                    baseUrl = "https://torrentio.strem.fun",
                    supportsStreams = true,
                )
            ),
            nuvioPlugins = listOf(
                NuvioPluginConfig(
                    id = "nuvio-1",
                    name = "ShowBox",
                    repoName = "Yoru",
                    repoUrl = "https://example.com/repo.json",
                    scriptUrl = "https://example.com/showbox.js",
                    enabled = true,
                )
            ),
            cloudStreamPlugins = listOf(
                CloudStreamPluginConfig(
                    id = "cs-1",
                    name = "CineStream",
                    repoName = "CS",
                    repoUrl = "https://example.com/cs.json",
                    pluginUrl = "https://example.com/cs.cs3",
                    enabled = true,
                )
            ),
            accounts = WebSetupTransfer.AccountsSnapshot(
                realDebridKey = "rd_test_key",
                auddApiToken = "audd_tok",
                traktUsername = "dwip",
                traktAccessToken = "trakt_tok",
                simklClientId = "simkl_cid",
                simklAccessToken = "simkl_tok",
                stremioCoreAuthKey = "stremio_key",
                stremioCoreEmail = "dwip@example.com",
            ),
            settings = WebSetupTransfer.SettingsSnapshot(
                subtitleLang = "en",
                subtitleFontSizePx = 24,
                autoplay = true,
                autoPlayNextEpisode = true,
                engineMode = "LIBMPV",
                nuvioPluginsEnabled = true,
                cloudStreamEnabled = true,
                sourceToggles = mapOf("yts" to true, "archive" to false),
                subtitleStyle = SubtitleStyleConfig(fontSizeSp = 22f, bold = true),
                playerAudioConfig = PlayerAudioConfig(delayMs = -100, nightMode = true),
            ),
            watchlist = listOf(
                MediaItem(
                    id = "tt0133093",
                    title = "The Matrix",
                    poster = "https://img.example/matrix.jpg",
                    source = SourceId.CINEMETA,
                    kind = MediaKind.MOVIE,
                )
            ),
            history = listOf(
                HistoryEntry(
                    item = MediaItem(
                        id = "tt0944947",
                        title = "Game of Thrones",
                        poster = null,
                        source = SourceId.CINEMETA,
                        kind = MediaKind.SERIES,
                    ),
                    positionMs = 120_000L,
                    durationMs = 3_600_000L,
                    updatedAt = 1_700_000_000_000L,
                    episodeLabel = "S1 E1",
                )
            ),
            providerUrls = WebSetupTransfer.ProviderUrlsSnapshot(
                yts = "https://yts.pw",
                moviebox = "https://h5-api.aoneroom.com",
            ),
            genericSites = listOf("MySite" to "https://mysite.example"),
            customLists = listOf(
                CustomListConfig(
                    id = "cl-1",
                    title = "Sci-Fi",
                    urlOrSlug = "https://trakt.tv/users/dwip/lists/sci-fi",
                    provider = CustomListProvider.TRAKT,
                )
            ),
            favoritePins = listOf(FavoritePin(FavoritePinType.PERSON, "Tom Holland")),
            subscribedSeriesKeys = setOf("tt0944947"),
            watchedIds = setOf("tt0133093"),
            watchedEpisodes = mapOf("tt0944947" to setOf("1:1", "1:2")),
            watchedRecords = listOf(
                WatchedMediaRecord(
                    item = MediaItem(
                        id = "tt0133093",
                        title = "The Matrix",
                        poster = null,
                        source = SourceId.CINEMETA,
                        kind = MediaKind.MOVIE,
                    ),
                    plays = 2,
                )
            ),
            userRatings = mapOf("tt0133093" to 9),
            sentAtMs = 1_700_000_000_000L,
        )

        val root = JSONObject(json)
        assertEquals(2, root.getInt("v"))
        assertEquals(1, root.getJSONArray("addons").length())
        assertEquals(2, root.getJSONArray("plugins").length())
        assertEquals("rd_test_key", root.getJSONObject("accounts").getString("realDebridKey"))
        assertEquals("trakt_tok", root.getJSONObject("accounts").getString("traktAccessToken"))
        assertEquals("simkl_tok", root.getJSONObject("accounts").getString("simklAccessToken"))
        assertEquals("stremio_key", root.getJSONObject("accounts").getString("stremioCoreAuthKey"))
        assertEquals("audd_tok", root.getJSONObject("accounts").getString("auddApiToken"))
        assertEquals(true, root.getJSONObject("settings").getBoolean("autoplay"))
        assertEquals(true, root.getJSONObject("settings").getBoolean("autoPlayNextEpisode"))
        assertEquals("LIBMPV", root.getJSONObject("settings").getString("engineMode"))
        assertEquals(true, root.getJSONObject("settings").getJSONObject("sourceToggles").getBoolean("yts"))
        assertEquals(-100, root.getJSONObject("settings").getJSONObject("playerAudioConfig").getInt("delayMs"))
        assertEquals("https://yts.pw", root.getJSONObject("providerUrls").getString("yts"))
        assertEquals(1, root.getJSONArray("genericSites").length())
        assertEquals(1, root.getJSONArray("customLists").length())
        assertEquals(1, root.getJSONArray("favoritePins").length())
        assertEquals(1, root.getJSONArray("subscribedSeriesKeys").length())
        assertEquals(1, root.getJSONArray("watchedIds").length())
        assertEquals(2, root.getJSONObject("watchedEpisodes").getJSONArray("tt0944947").length())
        assertEquals(1, root.getJSONArray("watchedRecords").length())
        assertEquals(9, root.getJSONObject("userRatings").getInt("tt0133093"))
        assertEquals(1, root.getJSONArray("library").length())
        assertEquals(1, root.getJSONArray("watchlist").length())
        assertEquals(120L, root.getJSONArray("history").getJSONObject(0).getLong("positionSec"))
    }
}
