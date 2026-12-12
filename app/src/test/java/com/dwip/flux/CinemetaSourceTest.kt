package com.dwip.flux

import com.dwip.flux.data.CinemetaSource
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CinemetaSourceTest {

    private fun seriesFallback() = MediaItem(
        id = "tt0903747",
        title = "Breaking Bad",
        poster = null,
        source = SourceId.CINEMETA,
        kind = MediaKind.SERIES,
    )

    @Test
    fun `episodes dedupe by season episode and fall back to number`() {
        val json = """
            {"meta":{"id":"tt0903747","type":"series","name":"Breaking Bad","videos":[
              {"id":"tt0903747:1:1","season":1,"episode":1,"title":"Pilot","released":"2008-01-20T05:00:00.000Z"},
              {"id":"tt0903747:1:1-copy","season":1,"episode":1,"title":"Pilot duplicate","released":"2008-01-20T05:00:00.000Z"},
              {"id":"tt0903747:0:1","season":0,"number":1,"title":"Special","description":"Behind the scenes"}
            ]}}
        """.trimIndent()

        val detail = CinemetaSource.parseMetaJson(json, seriesFallback())

        // Duplicate S1E1 collapsed (first wins); season-0 special survives
        // via the `number` fallback and keeps its description overview.
        assertEquals(2, detail.episodes.size)
        assertEquals(0, detail.episodes[0].season)
        assertEquals("Behind the scenes", detail.episodes[0].overview)
        assertEquals(1, detail.episodes[1].season)
        assertEquals("Pilot", detail.episodes[1].title)
        assertEquals("2008-01-20", detail.episodes[1].released)
    }

    @Test
    fun `episodes drop implausible numbering and invalid air dates`() {
        val json = """
            {"meta":{"id":"tt0903747","type":"series","name":"Breaking Bad","videos":[
              {"season":1,"episode":2147483647,"title":"Huge"},
              {"season":1,"episode":1.9,"title":"Fractional"},
              {"season":999999,"episode":1,"title":"Huge Season"},
              {"season":1,"episode":2,"title":"Bad Date","released":"2010-13-45T05:00:00.000Z"},
              {"season":1,"episode":3,"title":"Bare Year","released":"2010"},
              {"season":1,"episode":4,"title":"Good","released":"2010-01-21T05:00:00.000Z"}
            ]}}
        """.trimIndent()

        val detail = CinemetaSource.parseMetaJson(json, seriesFallback())

        assertEquals(listOf("Bad Date", "Bare Year", "Good"), detail.episodes.map { it.title })
        assertNull(detail.episodes[0].released)
        assertNull(detail.episodes[1].released)
        assertEquals("2010-01-21", detail.episodes[2].released)
    }

    @Test
    fun `meta without videos array yields no episodes`() {
        val detail = CinemetaSource.parseMetaJson(
            """{"meta":{"id":"tt1375666","type":"movie","name":"Inception"}}""",
            MediaItem(id = "tt1375666", title = "Inception", poster = null, source = SourceId.CINEMETA),
        )
        assertEquals(0, detail.episodes.size)
    }

    @Test
    fun `tv type maps to series kind`() {
        val detail = CinemetaSource.parseMetaJson(
            """{"meta":{"id":"tt1","type":"tv","name":"Some Show"}}""",
            MediaItem(id = "tt1", title = "x", poster = null, source = SourceId.CINEMETA),
        )
        assertEquals(MediaKind.SERIES, detail.item.kind)
    }

    @Test
    fun `catalog rejects non-http image tokens and garbage years`() {
        val json = """
            {"metas":[
              {"id":"tt1","name":"A","type":"movie","poster":"httposter.jpg","releaseInfo":"0000"},
              {"id":"tt2","name":"B","type":"movie","poster":"https://cdn.example.com/b.jpg","releaseInfo":"9999"},
              {"id":"tt3","name":"C","type":"movie","releaseInfo":"1999"}
            ]}
        """.trimIndent()

        val items = CinemetaSource.parseCatalogJson(json, MediaKind.MOVIE)

        assertEquals(3, items.size)
        // "httposter.jpg" is not an http URL, so the tt metahub fallback wins.
        assertEquals("https://images.metahub.space/poster/medium/tt1/img", items[0].poster)
        assertNull(items[0].year)
        assertEquals("https://cdn.example.com/b.jpg", items[1].poster)
        assertNull(items[1].year)
        assertEquals("1999", items[2].year)
    }

    @Test
    fun `catalog dedupes exact repeated rows only`() {
        val json = """
            {"metas":[
              {"id":"tt9","name":"Show","type":"series"},
              {"id":"tt9","name":"Show","type":"series"},
              {"id":"tt9","name":"Show Alt Cut","type":"series"}
            ]}
        """.trimIndent()

        val items = CinemetaSource.parseCatalogJson(json, MediaKind.SERIES)

        assertEquals(2, items.size)
    }

    @Test
    fun `meta type for detail respects series rawType when kind unknown`() {
        val unknownSeries = MediaItem(
            id = "tt0903747", title = "Breaking Bad", poster = null,
            source = SourceId.CINEMETA, kind = MediaKind.UNKNOWN, rawType = "tv",
        )
        assertEquals("series", CinemetaSource.metaTypeFor(unknownSeries))

        val movie = MediaItem(
            id = "tt1375666", title = "Inception", poster = null,
            source = SourceId.CINEMETA, kind = MediaKind.MOVIE, rawType = "movie",
        )
        assertEquals("movie", CinemetaSource.metaTypeFor(movie))
    }
}
