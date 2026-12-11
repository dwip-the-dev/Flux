package com.dwip.flux

import com.dwip.flux.data.CloudStreamFilters
import com.dwip.flux.data.CloudStreamSearchCandidate
import com.dwip.flux.data.CloudStreamSearchFilters
import com.dwip.flux.data.CloudStreamSort
import com.dwip.flux.data.isActive
import com.dwip.flux.data.toCloudStreamSearchCandidate
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudStreamFiltersTest {

    private fun candidate(
        title: String,
        year: Int? = null,
        type: String? = null,
        genres: List<String> = emptyList(),
        status: String? = null,
        rating: Float? = null,
        url: String = title,
    ) = CloudStreamSearchCandidate(
        title = title,
        year = year,
        type = type,
        genres = genres,
        status = status,
        rating = rating,
        url = url,
    )

    private fun titles(items: List<CloudStreamSearchCandidate>) = items.map { it.title }

    @Test
    fun `type filter is case-insensitive and honours the tv alias`() {
        val items = listOf(
            candidate("Alpha", type = "Movie"),
            candidate("Beta", type = "TvSeries"),
            candidate("Gamma", type = "Anime"),
            candidate("Delta", type = null),
        )

        assertEquals(
            listOf("Alpha"),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(types = setOf("MOVIE")))),
        )
        // "tv" is the CloudStream-style alias for TvSeries.
        assertEquals(
            listOf("Alpha", "Beta"),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(types = setOf("movie", "TV")))),
        )
        assertEquals(
            listOf("Gamma"),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(types = setOf("anime")))),
        )
        // A null type never passes a non-empty type filter; empty filter passes all.
        assertEquals(4, CloudStreamFilters.apply(items, CloudStreamSearchFilters()).size)
    }

    @Test
    fun `year bounds are inclusive and exclude null years when set`() {
        val items = listOf(
            candidate("y1999", year = 1999),
            candidate("y2000", year = 2000),
            candidate("y2010", year = 2010),
            candidate("y2020", year = 2020),
            candidate("undated", year = null),
        )

        assertEquals(
            listOf("y2000", "y2010"),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(minYear = 2000, maxYear = 2010))),
        )
        assertEquals(
            listOf("y2010", "y2020"),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(minYear = 2010))),
        )
        assertEquals(
            listOf("y1999", "y2000"),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(maxYear = 2000))),
        )
        // With no bound set, the undated item passes.
        assertEquals(5, CloudStreamFilters.apply(items, CloudStreamSearchFilters()).size)
    }

    @Test
    fun `genre filter is any-match and case-insensitive`() {
        val items = listOf(
            candidate("drama-only", genres = listOf("Drama")),
            candidate("comedy-action", genres = listOf("comedy", "Action")),
            candidate("action-only", genres = listOf("Action")),
            candidate("no-genres", genres = emptyList()),
        )
        val filters = CloudStreamSearchFilters(genres = setOf("DRAMA", "Comedy"))

        // Any (not all) genre match passes; unrelated and genre-less items fail.
        assertEquals(
            listOf("drama-only", "comedy-action"),
            titles(CloudStreamFilters.apply(items, filters)),
        )
    }

    @Test
    fun `status filter excludes blank and null statuses`() {
        val items = listOf(
            candidate("done", status = "Completed"),
            candidate("done-upper", status = "COMPLETED"),
            candidate("airing", status = "Ongoing"),
            candidate("unknown", status = null),
            candidate("blank", status = "  "),
        )
        val filters = CloudStreamSearchFilters(statuses = setOf("completed"))

        assertEquals(
            listOf("done", "done-upper"),
            titles(CloudStreamFilters.apply(items, filters)),
        )
    }

    @Test
    fun `textMustContain matches the title case-insensitively and blank is unset`() {
        val items = listOf(
            candidate("Epic Quest [Sub]"),
            candidate("Epic Quest"),
            candidate("Other Title [SUB] Dub"),
        )

        assertEquals(
            listOf("Epic Quest [Sub]", "Other Title [SUB] Dub"),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(textMustContain = "sub"))),
        )
        // Blank needle is treated as unset: everything passes.
        assertEquals(
            titles(items),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(textMustContain = "  "))),
        )
    }

    @Test
    fun `minRating is inclusive and excludes null ratings`() {
        val items = listOf(
            candidate("great", rating = 9.0f),
            candidate("borderline", rating = 7.5f),
            candidate("weak", rating = 7.4f),
            candidate("unrated", rating = null),
        )

        assertEquals(
            listOf("great", "borderline"),
            titles(CloudStreamFilters.apply(items, CloudStreamSearchFilters(minRating = 7.5f))),
        )
    }

    @Test
    fun `combined filters must all pass`() {
        val filters = CloudStreamSearchFilters(
            types = setOf("movie", "tv"),
            minYear = 2020,
            genres = setOf("drama"),
            statuses = setOf("Ongoing"),
            textMustContain = "quest",
            minRating = 8.0f,
        )
        val items = listOf(
            candidate("The Quest Begins", year = 2021, type = "TvSeries", genres = listOf("Drama"), status = "Ongoing", rating = 8.5f),
            candidate("Quest Movie", year = 2022, type = "Movie", genres = listOf("Drama", "Action"), status = "ongoing", rating = 8.0f),
            // Each of the following fails exactly one criterion.
            candidate("Quest Anime", year = 2021, type = "Anime", genres = listOf("Drama"), status = "Ongoing", rating = 9.0f),
            candidate("Quest Old", year = 2019, type = "Movie", genres = listOf("Drama"), status = "Ongoing", rating = 9.0f),
            candidate("Quest Action", year = 2021, type = "Movie", genres = listOf("Action"), status = "Ongoing", rating = 9.0f),
            candidate("Quest Done", year = 2021, type = "Movie", genres = listOf("Drama"), status = "Completed", rating = 9.0f),
            candidate("Other Drama", year = 2021, type = "Movie", genres = listOf("Drama"), status = "Ongoing", rating = 9.0f),
            candidate("Quest Low", year = 2021, type = "Movie", genres = listOf("Drama"), status = "Ongoing", rating = 7.9f),
            candidate("Quest Unrated", year = 2021, type = "Movie", genres = listOf("Drama"), status = "Ongoing", rating = null),
        )

        assertEquals(
            listOf("The Quest Begins", "Quest Movie"),
            titles(CloudStreamFilters.apply(items, filters)),
        )
    }

    @Test
    fun `sort relevance preserves input order`() {
        val items = listOf(
            candidate("zebra", year = 2001, rating = 7.0f),
            candidate("apple", year = 2020, rating = 9.0f),
            candidate("mango", year = null, rating = null),
        )

        assertEquals(
            titles(items),
            titles(CloudStreamFilters.sort(items, CloudStreamSort.RELEVANCE)),
        )
    }

    @Test
    fun `sort by year puts nulls last in both directions and keeps tie order`() {
        val items = listOf(
            candidate("mid", year = 2010),
            candidate("new-first", year = 2021),
            candidate("undated", year = null),
            candidate("new-second", year = 2021),
            candidate("old", year = 1999),
        )

        assertEquals(
            listOf("new-first", "new-second", "mid", "old", "undated"),
            titles(CloudStreamFilters.sort(items, CloudStreamSort.YEAR_DESC)),
        )
        assertEquals(
            listOf("old", "mid", "new-first", "new-second", "undated"),
            titles(CloudStreamFilters.sort(items, CloudStreamSort.YEAR_ASC)),
        )
    }

    @Test
    fun `sort by rating desc puts nulls last`() {
        val items = listOf(
            candidate("low", rating = 6.0f),
            candidate("unrated", rating = null),
            candidate("top", rating = 9.5f),
            candidate("mid", rating = 7.5f),
        )

        assertEquals(
            listOf("top", "mid", "low", "unrated"),
            titles(CloudStreamFilters.sort(items, CloudStreamSort.RATING_DESC)),
        )
    }

    @Test
    fun `sort by title is case-insensitive`() {
        val items = listOf(
            candidate("banana"),
            candidate("Apple"),
            candidate("cherry"),
            candidate("apricot"),
        )

        assertEquals(
            listOf("Apple", "apricot", "banana", "cherry"),
            titles(CloudStreamFilters.sort(items, CloudStreamSort.TITLE_ASC)),
        )
    }

    @Test
    fun `dedupe by title and year keeps the first occurrence`() {
        val items = listOf(
            candidate("Dune", year = 2021, url = "first"),
            candidate("  dune ", year = 2021, url = "duplicate"),
            candidate("Dune", year = 1984, url = "other-year"),
            candidate("DUNE", year = null, url = "undated-first"),
            candidate("dune", year = null, url = "undated-duplicate"),
            candidate("Dune Part Two", year = 2021, url = "sequel"),
        )

        val deduped = CloudStreamFilters.dedupeByTitleYear(items)

        assertEquals(listOf("first", "other-year", "undated-first", "sequel"), deduped.map { it.url })
    }

    @Test
    fun `isActive is false for defaults and true when any field is set`() {
        assertFalse(CloudStreamSearchFilters().isActive())
        // Blank-only values count as unset, mirroring apply().
        assertFalse(CloudStreamSearchFilters(textMustContain = "  ").isActive())
        assertFalse(CloudStreamSearchFilters(types = setOf(" ")).isActive())
        assertFalse(CloudStreamSearchFilters(genres = setOf("")).isActive())

        assertTrue(CloudStreamSearchFilters(types = setOf("movie")).isActive())
        assertTrue(CloudStreamSearchFilters(minYear = 2000).isActive())
        assertTrue(CloudStreamSearchFilters(maxYear = 2020).isActive())
        assertTrue(CloudStreamSearchFilters(genres = setOf("drama")).isActive())
        assertTrue(CloudStreamSearchFilters(statuses = setOf("Ongoing")).isActive())
        assertTrue(CloudStreamSearchFilters(textMustContain = "sub").isActive())
        assertTrue(CloudStreamSearchFilters(minRating = 7.0f).isActive())
    }

    @Test
    fun `candidate mapping carries title year type url and poster from search responses`() {
        val movie = MovieSearchResponse(
            name = "Dune",
            url = "https://provider.example/dune",
            apiName = "Provider",
            year = 2021,
            posterUrl = "https://provider.example/dune.jpg",
        ).toCloudStreamSearchCandidate()

        assertEquals("Dune", movie.title)
        assertEquals(2021, movie.year)
        assertEquals("Movie", movie.type)
        assertEquals("https://provider.example/dune", movie.url)
        assertEquals("Provider", movie.apiName)
        assertEquals("https://provider.example/dune.jpg", movie.posterUrl)
        // The source model carries no genres/status/rating.
        assertTrue(movie.genres.isEmpty())
        assertEquals(null, movie.status)
        assertEquals(null, movie.rating)

        val series = TvSeriesSearchResponse(
            name = "Andor",
            url = "https://provider.example/andor",
            apiName = "Provider",
            year = 2022,
        ).toCloudStreamSearchCandidate()

        assertEquals("Andor", series.title)
        assertEquals(2022, series.year)
        assertEquals("TvSeries", series.type)
    }

    @Test
    fun `generic apply works directly on the existing search response model`() {
        val items = listOf(
            MovieSearchResponse(name = "Old Movie", url = "u1", apiName = "P", year = 1999),
            MovieSearchResponse(name = "New Movie", url = "u2", apiName = "P", year = 2024),
            TvSeriesSearchResponse(name = "New Series", url = "u3", apiName = "P", year = 2024),
        )
        val filters = CloudStreamSearchFilters(types = setOf("movie"), minYear = 2020)

        val result = CloudStreamFilters.apply(
            items = items,
            filters = filters,
            yearOf = {
                when (it) {
                    is MovieSearchResponse -> it.year
                    is TvSeriesSearchResponse -> it.year
                    else -> null
                }
            },
            genresOf = { emptyList() },
            typeOf = { it.type?.name },
            statusOf = { null },
            ratingOf = { null },
            titleOf = { it.name },
        )

        assertEquals(listOf("New Movie"), result.map { it.name })
    }
}
