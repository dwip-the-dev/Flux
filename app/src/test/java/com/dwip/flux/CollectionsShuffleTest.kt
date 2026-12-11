package com.dwip.flux

import com.dwip.flux.data.CollectionsAndShuffle
import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CollectionsShuffleTest {

    private fun mediaItem(id: String, title: String, year: String?) = MediaItem(
        id = id,
        title = title,
        poster = null,
        source = SourceId.CINEMETA,
        year = year,
        kind = MediaKind.MOVIE,
    )

    @Test
    fun `tmdb collection parses images and sorts out-of-order parts by year`() {
        val json = """
            {
              "id": 10,
              "name": "Toy Story Collection",
              "poster_path": "/toy-collection.jpg",
              "backdrop_path": "https://cdn.example.com/backdrop.jpg",
              "parts": [
                {"id": 863, "title": "Toy Story 2", "release_date": "1999-11-19",
                 "poster_path": "https://cdn.example.com/toy2.jpg", "media_type": "movie",
                 "overview": "Buzz gets lost.", "vote_average": 7.9},
                {"id": 1000, "title": "Undated Short", "release_date": "",
                 "poster_path": "/undated.jpg", "media_type": "movie"},
                {"id": 862, "title": "Toy Story", "release_date": "1995-10-30",
                 "poster_path": "/toy1.jpg", "media_type": "movie",
                 "overview": "Toys come alive.", "vote_average": 8.0},
                {"id": 999, "name": "Toy Story Series", "first_air_date": "2001-08-03",
                 "poster_path": null, "media_type": "tv", "overview": ""}
              ]
            }
        """.trimIndent()

        val collection = CollectionsAndShuffle.parseTmdbCollection(json)
        assertNotNull(collection)
        val parsed = collection!!
        assertEquals(10, parsed.id)
        assertEquals("Toy Story Collection", parsed.name)
        // Relative paths expand against the w500 CDN; absolute URLs are kept as-is.
        assertEquals("https://image.tmdb.org/t/p/w500/toy-collection.jpg", parsed.posterPath)
        assertEquals("https://cdn.example.com/backdrop.jpg", parsed.backdropPath)

        // Year ascending, null year last (input order above is deliberately scrambled).
        assertEquals(listOf(862, 863, 999, 1000), parsed.parts.map { it.tmdbId })
        assertEquals(listOf("1995", "1999", "2001", null), parsed.parts.map { it.year })

        assertEquals("https://image.tmdb.org/t/p/w500/toy1.jpg", parsed.parts[0].posterPath)
        assertTrue(parsed.parts[0].rating == 8.0f)
        assertEquals("https://cdn.example.com/toy2.jpg", parsed.parts[1].posterPath)
        assertTrue(parsed.parts[1].rating == 7.9f)

        val tvPart = parsed.parts[2]
        assertEquals("Toy Story Series", tvPart.title) // `name` fallback for TV titles
        assertEquals("tv", tvPart.mediaType)
        assertEquals(null, tvPart.posterPath)
        assertEquals(null, tvPart.overview) // blank overview -> null
        assertEquals(null, tvPart.rating) // missing vote_average -> null
    }

    @Test
    fun `tmdb collection sorts same-year parts by title`() {
        val json = """
            {
              "id": 20,
              "name": "Ties",
              "poster_path": null,
              "backdrop_path": null,
              "parts": [
                {"id": 2, "title": "Zebra", "release_date": "2010-01-01",
                 "poster_path": null, "media_type": "movie"},
                {"id": 1, "title": "Alpha", "release_date": "2010-06-01",
                 "poster_path": null, "media_type": "movie"}
              ]
            }
        """.trimIndent()

        val parsed = CollectionsAndShuffle.parseTmdbCollection(json)
        assertNotNull(parsed)
        assertEquals(listOf("Alpha", "Zebra"), parsed!!.parts.map { it.title })
    }

    @Test
    fun `tmdb collection search parses results with empty parts and skips invalid entries`() {
        val json = """
            {
              "results": [
                {"id": 10, "name": "Toy Story Collection",
                 "poster_path": "/c.jpg", "backdrop_path": "/b.jpg"},
                {"id": 11, "name": "Dune Collection",
                 "poster_path": null, "backdrop_path": null},
                {"id": -1, "name": "Bad Id"},
                {"name": "Missing Id"}
              ]
            }
        """.trimIndent()

        val results = CollectionsAndShuffle.parseTmdbCollectionSearch(json)
        assertEquals(2, results.size)
        assertEquals(listOf(10, 11), results.map { it.id })
        assertEquals("https://image.tmdb.org/t/p/w500/c.jpg", results[0].posterPath)
        assertEquals("https://image.tmdb.org/t/p/w500/b.jpg", results[0].backdropPath)
        assertTrue(results.all { it.parts.isEmpty() })
        assertEquals(null, results[1].posterPath)
        assertEquals(null, results[1].backdropPath)
    }

    @Test
    fun `malformed tmdb collection payloads return null and search returns empty`() {
        assertNull(CollectionsAndShuffle.parseTmdbCollection("not json"))
        assertNull(CollectionsAndShuffle.parseTmdbCollection(""))
        assertNull(CollectionsAndShuffle.parseTmdbCollection("{}"))
        assertNull(CollectionsAndShuffle.parseTmdbCollection("""{"id": 0, "name": "X", "parts": []}"""))
        assertNull(CollectionsAndShuffle.parseTmdbCollection("""{"id": 5, "parts": []}"""))

        assertTrue(CollectionsAndShuffle.parseTmdbCollectionSearch("not json").isEmpty())
        assertTrue(CollectionsAndShuffle.parseTmdbCollectionSearch("").isEmpty())
        assertTrue(CollectionsAndShuffle.parseTmdbCollectionSearch("{}").isEmpty())
        assertTrue(CollectionsAndShuffle.parseTmdbCollectionSearch("""{"results": "nope"}""").isEmpty())
    }

    @Test
    fun `franchiseKey collapses year and sequel suffixes but keeps distinct titles distinct`() {
        // Per the documented rules (see CollectionsAndShuffle.franchiseKey): a trailing
        // year, a trailing "part/chapter" + designator (Arabic, roman i-x, or number
        // word), a trailing Arabic number, and a trailing roman ii-x are all stripped.
        assertEquals("dune", CollectionsAndShuffle.franchiseKey("Dune (2021)"))
        assertEquals("dune", CollectionsAndShuffle.franchiseKey("Dune: Part Two (2024)"))
        assertEquals("dune", CollectionsAndShuffle.franchiseKey("Dune: Part One (2021)"))
        assertEquals("dune", CollectionsAndShuffle.franchiseKey("Dune: Part II"))

        assertEquals("toy story", CollectionsAndShuffle.franchiseKey("Toy Story (1995)"))
        assertEquals("toy story", CollectionsAndShuffle.franchiseKey("Toy Story 2 (1999)"))
        assertEquals("toy story", CollectionsAndShuffle.franchiseKey("Toy Story!! (1995)"))

        assertEquals("john wick", CollectionsAndShuffle.franchiseKey("John Wick (2014)"))
        assertEquals("john wick", CollectionsAndShuffle.franchiseKey("John Wick: Chapter 3 (2019)"))
        assertEquals("rocky", CollectionsAndShuffle.franchiseKey("Rocky II"))

        assertEquals("inception", CollectionsAndShuffle.franchiseKey("Inception (2010)"))
        assertFalse(
            CollectionsAndShuffle.franchiseKey("Toy Story (1995)") ==
                CollectionsAndShuffle.franchiseKey("Inception (2010)"),
        )

        // Apostrophes are dropped rather than treated as word separators.
        assertEquals("oceans eleven", CollectionsAndShuffle.franchiseKey("Ocean's Eleven (2001)"))
        // The sole remaining token is never stripped.
        assertEquals("2012", CollectionsAndShuffle.franchiseKey("2012"))
        assertEquals("", CollectionsAndShuffle.franchiseKey("   "))
        // Documented caveat: any trailing number is treated as a sequel number,
        // even when it is part of the real title.
        assertEquals("apollo", CollectionsAndShuffle.franchiseKey("Apollo 13"))
    }

    @Test
    fun `groupFranchise groups same franchise together and sorts by year then title`() {
        val items = listOf(
            mediaItem("toy2", "Toy Story 2", "1999"),
            mediaItem("inception", "Inception", "2010"),
            mediaItem("dune2", "Dune: Part Two", "2024"),
            mediaItem("toy1", "Toy Story", "1995"),
            mediaItem("dune1", "Dune", "2021"),
            mediaItem("toy-undated", "Toy Story", null),
            mediaItem("john3", "John Wick: Chapter 3", "2019"),
            mediaItem("john1", "John Wick", "2019"),
        )

        val groups = CollectionsAndShuffle.groupFranchise(items)

        // Keys keep first-encounter order; Dune/Toy Story sequels land in the base group.
        assertEquals(listOf("toy story", "inception", "dune", "john wick"), groups.keys.toList())
        assertEquals(listOf("toy1", "toy2", "toy-undated"), groups["toy story"]?.map { it.id })
        assertEquals(listOf("Dune", "Dune: Part Two"), groups["dune"]?.map { it.title })
        assertEquals(listOf("inception"), groups["inception"]?.map { it.id })

        // Same-year tie is broken by title; undated entries sort last within a group.
        assertEquals(
            listOf("John Wick", "John Wick: Chapter 3"),
            groups["john wick"]?.map { it.title },
        )
        assertEquals("toy-undated", groups["toy story"]?.last()?.id)

        assertTrue(CollectionsAndShuffle.groupFranchise(emptyList()).isEmpty())
    }

    @Test
    fun `pickShuffle returns an in-pool seeded pick and never the excluded key`() {
        val pool = listOf("a", "b", "c")

        val seeded = CollectionsAndShuffle.pickShuffle(pool, { it }, null, Random(42))
        assertNotNull(seeded)
        assertTrue(seeded != null && seeded in pool)
        // Same seed, same first pick (the picker consumes exactly one draw per call).
        val reseeded = CollectionsAndShuffle.pickShuffle(pool, { it }, null, Random(42))
        assertEquals(seeded, reseeded)

        val random = Random(42)
        repeat(50) {
            val pick = CollectionsAndShuffle.pickShuffle(pool, { it }, "b", random)
            assertTrue(pick != null && pick in pool && pick != "b")
        }

        val numbers = listOf(10, 20, 30)
        val numberPick = CollectionsAndShuffle.pickShuffle(numbers, { it.toString() }, "20", Random(42))
        assertTrue(numberPick != null && numberPick in numbers && numberPick != 20)
    }

    @Test
    fun `pickShuffle returns null for empty pool and when every key is excluded`() {
        assertNull(CollectionsAndShuffle.pickShuffle(emptyList<String>(), { it }, null, Random(42)))
        assertNull(CollectionsAndShuffle.pickShuffle(listOf("only"), { it }, "only", Random(42)))
        assertNull(CollectionsAndShuffle.pickShuffle(listOf("x", "x"), { it }, "x", Random(42)))
    }

    @Test
    fun `pickShuffleEpisode picks only unwatched episodes and null when none remain`() {
        val episodes = listOf(1 to 1, 1 to 2, 2 to 1)
        val watched = setOf(1 to 1, 9 to 9) // watched entries outside the pool are ignored

        val seeded = CollectionsAndShuffle.pickShuffleEpisode(episodes, watched, Random(42))
        assertNotNull(seeded)
        assertTrue(seeded != null && seeded in episodes && seeded !in watched)

        val random = Random(42)
        repeat(50) {
            val pick = CollectionsAndShuffle.pickShuffleEpisode(episodes, watched, random)
            assertTrue(pick != null && pick in episodes && pick !in watched)
        }

        // A single unwatched episode is picked regardless of seed.
        assertEquals(
            2 to 1,
            CollectionsAndShuffle.pickShuffleEpisode(episodes, setOf(1 to 1, 1 to 2), Random(7)),
        )
        assertNull(CollectionsAndShuffle.pickShuffleEpisode(episodes, episodes.toSet(), Random(42)))
        assertNull(CollectionsAndShuffle.pickShuffleEpisode(emptyList(), emptySet(), Random(42)))
    }
}
