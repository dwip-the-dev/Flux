package com.dwip.flux

import com.dwip.flux.data.CinemetaSource
import com.dwip.flux.data.FourKhdhubSource
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourcePosterHardeningTest {

    @Test
    fun `4khdhub parseCards resolves protocol-relative, lazy and placeholder poster attributes`() {
        val html = """
            <html><body>
              <a href="/proto-movie-101/" class="movie-card">
                <div class="movie-card-image">
                  <img src="//image.tmdb.org/t/p/w500/proto.jpg" alt="Proto Movie" />
                </div>
                <div class="movie-card-content">
                  <h3 class="movie-card-title">Proto Movie</h3>
                  <p class="movie-card-meta">2001</p>
                </div>
              </a>
              <a href="/placeholder-movie-102/" class="movie-card">
                <div class="movie-card-image">
                  <img src="https://4khdhub.one/assets/placeholder.gif" data-src="https://image.tmdb.org/t/p/w500/lazy-real.jpg" alt="Placeholder Movie" />
                </div>
                <div class="movie-card-content">
                  <h3 class="movie-card-title">Placeholder Movie</h3>
                  <p class="movie-card-meta">2002</p>
                </div>
              </a>
              <a href="/datasrc-movie-103/" class="movie-card">
                <div class="movie-card-image">
                  <img src="" data-src="https://image.tmdb.org/t/p/w500/datasrc.jpg" alt="DataSrc Movie" />
                </div>
                <div class="movie-card-content">
                  <h3 class="movie-card-title">DataSrc Movie</h3>
                  <p class="movie-card-meta">2003</p>
                </div>
              </a>
              <a href="/lazysrc-movie-104/" class="movie-card">
                <div class="movie-card-image">
                  <img src="https://4khdhub.one/assets/blank.gif" data-lazy-src="https://image.tmdb.org/t/p/w500/lazysrc.jpg" alt="LazySrc Movie" />
                </div>
                <div class="movie-card-content">
                  <h3 class="movie-card-title">LazySrc Movie</h3>
                  <p class="movie-card-meta">2004</p>
                </div>
              </a>
              <a href="/datauri-movie-105/" class="movie-card">
                <div class="movie-card-image">
                  <img src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" data-src="https://image.tmdb.org/t/p/w500/datauri-real.jpg" alt="DataUri Movie" />
                </div>
                <div class="movie-card-content">
                  <h3 class="movie-card-title">DataUri Movie</h3>
                  <p class="movie-card-meta">2005</p>
                </div>
              </a>
              <a href="/loader-movie-106/" class="movie-card">
                <div class="movie-card-image">
                  <img src="https://4khdhub.one/assets/loader.gif" data-src="https://image.tmdb.org/t/p/w500/poster6.jpg" alt="Loader Movie" />
                </div>
                <div class="movie-card-content">
                  <h3 class="movie-card-title">Loader Movie</h3>
                  <p class="movie-card-meta">2006</p>
                </div>
              </a>
            </body></html>
        """.trimIndent()

        val cards = FourKhdhubSource.parseCards(Jsoup.parse(html, "https://4khdhub.one/"))

        assertEquals(6, cards.size)
        assertEquals("https://4khdhub.one/proto-movie-101/", cards[0].id)
        assertEquals("https://image.tmdb.org/t/p/w500/proto.jpg", cards[0].poster)
        assertEquals("https://image.tmdb.org/t/p/w500/lazy-real.jpg", cards[1].poster)
        assertEquals("https://image.tmdb.org/t/p/w500/datasrc.jpg", cards[2].poster)
        assertEquals("https://image.tmdb.org/t/p/w500/lazysrc.jpg", cards[3].poster)
        assertEquals("https://image.tmdb.org/t/p/w500/datauri-real.jpg", cards[4].poster)
        assertEquals("https://image.tmdb.org/t/p/w500/poster6.jpg", cards[5].poster)
    }

    @Test
    fun `cinemeta catalog builds metahub fallbacks only for tt ids`() {
        val catJson = """
            {
              "metas": [
                { "id": "tmdb:27205", "type": "movie", "name": "Inception Tmdb" },
                { "id": "tt1375666", "imdb_id": "tt1375666", "type": "movie", "name": "Inception" },
                { "id": "kitsu:12345", "type": "series", "name": "Anime Show" },
                {
                  "id": "tmdb:999",
                  "type": "movie",
                  "name": "Explicit Tmdb",
                  "poster": "https://example.com/poster.jpg",
                  "background": "https://example.com/backdrop.jpg",
                  "logo": "https://example.com/logo.jpg"
                }
              ]
            }
        """.trimIndent()

        val items = CinemetaSource.parseCatalogJson(catJson, MediaKind.MOVIE)

        assertEquals(4, items.size)

        val tmdb = items.first { it.id == "tmdb:27205" }
        assertNull(tmdb.poster)
        assertNull(tmdb.backdrop)
        assertNull(tmdb.logo)
        assertNull(tmdb.imdbId)

        val tt = items.first { it.id == "tt1375666" }
        assertEquals("https://images.metahub.space/poster/medium/tt1375666/img", tt.poster)
        assertEquals("https://images.metahub.space/background/medium/tt1375666/img", tt.backdrop)
        assertEquals("https://images.metahub.space/logo/medium/tt1375666/img", tt.logo)
        assertEquals("tt1375666", tt.imdbId)

        val kitsu = items.first { it.id == "kitsu:12345" }
        assertNull(kitsu.poster)
        assertNull(kitsu.backdrop)
        assertNull(kitsu.logo)
        assertNull(kitsu.imdbId)

        // Explicit image fields keep precedence even for non-tt ids.
        val explicit = items.first { it.id == "tmdb:999" }
        assertEquals("https://example.com/poster.jpg", explicit.poster)
        assertEquals("https://example.com/backdrop.jpg", explicit.backdrop)
        assertEquals("https://example.com/logo.jpg", explicit.logo)
    }

    @Test
    fun `cinemeta meta falls back to singular genre and dedupes cast only`() {
        val fallback = MediaItem(
            id = "tt0903747",
            title = "Breaking Bad",
            poster = null,
            source = SourceId.CINEMETA,
            genres = listOf("FallbackGenre"),
        )
        val metaJson = """
            {
              "meta": {
                "id": "tt0903747",
                "type": "series",
                "name": "Breaking Bad",
                "genres": [],
                "genre": ["Crime", "Drama"],
                "cast": ["Bryan Cranston", "Aaron Paul", "Bryan Cranston"],
                "app_extras": {
                  "cast": [
                    { "name": "Bryan Cranston", "character": "Walter White" },
                    { "name": "Aaron Paul", "character": "Jesse Pinkman" },
                    { "name": "Bryan Cranston", "character": "Walter White again" }
                  ]
                },
                "videos": [
                  { "id": "tt0903747:0:1", "season": 0, "episode": 1, "title": "Specials Pilot" },
                  { "id": "tt0903747:1:1", "season": 1, "episode": 1, "title": "Pilot" },
                  { "id": "tt0903747:bad", "title": "No Numbers" }
                ]
              }
            }
        """.trimIndent()

        val detail = CinemetaSource.parseMetaJson(metaJson, fallback)

        // Empty "genres" falls through to singular "genre", ahead of fallback.genres.
        assertEquals(listOf("Crime", "Drama"), detail.item.genres)
        // Returned cast strings are deduped preserving order; castMembers are untouched.
        assertEquals(listOf("Bryan Cranston", "Aaron Paul"), detail.cast)
        assertEquals(3, detail.castMembers.size)
        assertEquals(
            listOf("Bryan Cranston", "Aaron Paul", "Bryan Cranston"),
            detail.castMembers.map { it.name },
        )
        // Season 0 specials are kept; a video with no season/episode numbers is skipped.
        assertEquals(2, detail.episodes.size)
        assertEquals(0, detail.episodes[0].season)
        assertEquals("Specials Pilot", detail.episodes[0].title)
        assertEquals(1, detail.episodes[1].season)

        // Missing "genres" (not just empty) also falls through to singular "genre".
        val missingGenresDetail = CinemetaSource.parseMetaJson(
            """{"meta":{"id":"tt0903747","type":"series","name":"Breaking Bad","genre":["Crime","Thriller"]}}""",
            fallback,
        )
        assertEquals(listOf("Crime", "Thriller"), missingGenresDetail.item.genres)
    }

    @Test
    fun `cinemeta meta falls back to fallback genres and dedupes extraCast names in cast only`() {
        val fallback = MediaItem(
            id = "tt9999999",
            title = "No Genres",
            poster = null,
            source = SourceId.CINEMETA,
            genres = listOf("FallbackGenre"),
        )
        val metaJson = """
            {
              "meta": {
                "id": "tt9999999",
                "type": "movie",
                "name": "No Genres",
                "genres": [],
                "app_extras": {
                  "cast": [
                    { "name": "Actor X" },
                    { "name": "Actor Y" },
                    { "name": "Actor X" }
                  ]
                }
              }
            }
        """.trimIndent()

        val detail = CinemetaSource.parseMetaJson(metaJson, fallback)

        assertEquals(listOf("FallbackGenre"), detail.item.genres)
        // cast is empty here, so returned cast comes from extraCast names, deduped.
        assertEquals(listOf("Actor X", "Actor Y"), detail.cast)
        assertEquals(3, detail.castMembers.size)
        assertEquals(listOf("Actor X", "Actor Y", "Actor X"), detail.castMembers.map { it.name })
    }
}
