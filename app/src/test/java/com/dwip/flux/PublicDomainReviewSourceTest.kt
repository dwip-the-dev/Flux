package com.dwip.flux

import com.dwip.flux.data.MediaItem
import com.dwip.flux.data.MediaKind
import com.dwip.flux.data.PublicDomainReviewSource
import com.dwip.flux.data.SourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class PublicDomainReviewSourceTest {

    private fun fallback() = MediaItem(
        id = "101",
        title = "Fallback Title",
        poster = "https://publicdomainreview.org/wp-content/uploads/fallback.jpg",
        source = SourceId.PDREVIEW,
        year = "1968",
        kind = MediaKind.MOVIE,
        overview = "Fallback overview",
    )

    @Test
    fun `posts fixture parses yoast and content posters, decodes entities and skips junk without id`() {
        val json = """
            [
              {
                "id": 101,
                "date": "2024-03-02T10:00:00",
                "link": "https://publicdomainreview.org/film/night-of-the-living-dead-1968/",
                "title": {"rendered": "Night of the Living Dead (1968)"},
                "excerpt": {"rendered": "<p>A stranded group &amp; its ghouls fight for survival.</p>"},
                "content": {"rendered": "<p>Intro.</p><p><img src=\"https://publicdomainreview.org/wp-content/uploads/night-content.jpg\" alt=\"Night\" /></p>"},
                "acf": {"poster": "https://publicdomainreview.org/wp-content/uploads/night-acf.jpg"},
                "yoast_head_json": {"og_image": [{"url": "https://publicdomainreview.org/wp-content/uploads/night-og.jpg"}]}
              },
              {
                "id": 202,
                "date": "2023-01-15T09:00:00",
                "title": {"rendered": "Tom &amp; Jerry &quot;Shorts&quot; (1940)"},
                "excerpt": {"rendered": "<p>Cat-and-mouse shorts.</p>"},
                "content": {"rendered": "<p>Intro.</p><img src=\"/wp-content/uploads/tom-and-jerry.jpg\" alt=\"Tom\" />"},
                "acf": false,
                "yoast_head_json": {"og_image": []}
              },
              {
                "title": {"rendered": "Junk Without Id (2001)"},
                "excerpt": {"rendered": "<p>Skip me.</p>"}
              }
            ]
        """.trimIndent()

        val items = PublicDomainReviewSource.parsePostsJson(json)

        // The junk post has no numeric id, so only the two real posts remain.
        assertEquals(2, items.size)

        val night = items[0]
        assertEquals("101", night.id)
        assertEquals("Night of the Living Dead (1968)", night.title)
        assertEquals(SourceId.PDREVIEW, night.source)
        assertEquals(MediaKind.MOVIE, night.kind)
        assertEquals("1968", night.year)
        // yoast og_image wins over both the ACF poster and the content <img>.
        assertEquals(
            "https://publicdomainreview.org/wp-content/uploads/night-og.jpg",
            night.poster,
        )
        assertEquals("A stranded group & its ghouls fight for survival.", night.overview)

        val tom = items[1]
        assertEquals("202", tom.id)
        // HTML entities in title.rendered are decoded.
        assertEquals("Tom & Jerry \"Shorts\" (1940)", tom.title)
        // Trailing parenthesised film year wins over the 2023 publish date.
        assertEquals("1940", tom.year)
        // No yoast image and acf=false: first content <img> src, made absolute.
        assertEquals(
            "https://publicdomainreview.org/wp-content/uploads/tom-and-jerry.jpg",
            tom.poster,
        )
        assertEquals("Cat-and-mouse shorts.", tom.overview)
        assertTrue(items.all { it.title != "Junk Without Id (2001)" })
    }

    @Test
    fun `acf poster fields are used when og_image is absent and date is the year fallback`() {
        val filmPosterJson = """
            [{
              "id": 303,
              "date": "2019-05-01T00:00:00",
              "title": {"rendered": "Poster Film"},
              "excerpt": {"rendered": "<p>Excerpt.</p>"},
              "content": {"rendered": "<p>Body without any image.</p>"},
              "acf": {"film_poster": "https://example.org/film-poster.jpg"}
            }]
        """.trimIndent()

        val items = PublicDomainReviewSource.parsePostsJson(filmPosterJson)
        assertEquals(1, items.size)
        assertEquals("https://example.org/film-poster.jpg", items[0].poster)
        // No year in the title, so the WP post date prefix is the fallback.
        assertEquals("2019", items[0].year)

        val imageObjectJson = """
            [{
              "id": 404,
              "title": {"rendered": "Image Object Film (1955)"},
              "excerpt": {"rendered": "<p>Excerpt.</p>"},
              "content": {"rendered": "<p>Body.</p>"},
              "acf": {"image": {"url": "https://example.org/image-object.jpg"}}
            }]
        """.trimIndent()

        val objectItems = PublicDomainReviewSource.parsePostsJson(imageObjectJson)
        assertEquals(1, objectItems.size)
        assertEquals("https://example.org/image-object.jpg", objectItems[0].poster)
        assertEquals("1955", objectItems[0].year)
    }

    @Test
    fun `detail fixture puts direct files before embeds and builds synopsis from paragraphs`() {
        val json = """
            {
              "id": 101,
              "date": "2024-03-02T10:00:00",
              "link": "https://publicdomainreview.org/film/night-of-the-living-dead-1968/",
              "title": {"rendered": "Night of the Living Dead (1968)"},
              "excerpt": {"rendered": "<p>Excerpt synopsis.</p>"},
              "content": {"rendered": "<iframe src=\"https://www.youtube.com/embed/abc123\" width=\"640\" height=\"360\"></iframe><p>First paragraph about a stranded group fighting ghouls in a farmhouse.</p><p>Second paragraph about the Romero classic.</p><video controls><source src=\"https://archive.org/download/night_of_the_living_dead/night.mp4\" type=\"video/mp4\"></video><iframe src=\"https://player.vimeo.com/video/12345\" width=\"640\" height=\"360\"></iframe><a href=\"https://archive.org/download/night_of_the_living_dead/night_512kb.mp4\">Download MP4 from Internet Archive</a><iframe src=\"https://example.com/widget\"></iframe>"},
              "yoast_head_json": {"og_image": [{"url": "https://publicdomainreview.org/wp-content/uploads/night-og.jpg"}]}
            }
        """.trimIndent()

        val detail = PublicDomainReviewSource.parsePostDetailJson(json, fallback())

        assertEquals("101", detail.item.id)
        assertEquals("Night of the Living Dead (1968)", detail.item.title)
        assertEquals("1968", detail.item.year)
        assertEquals(
            "https://publicdomainreview.org/wp-content/uploads/night-og.jpg",
            detail.item.poster,
        )
        assertEquals(detail.item.poster, detail.backdrop)
        assertEquals(
            "First paragraph about a stranded group fighting ghouls in a farmhouse.\n\n" +
                "Second paragraph about the Romero classic.",
            detail.synopsis,
        )

        // Directs first (in document order), then embeds (in document order),
        // even though a YouTube iframe precedes the <video> in the HTML. The
        // unrelated example.com/widget iframe is not a video embed.
        assertEquals(4, detail.files.size)

        val sourceFile = detail.files[0]
        assertEquals("https://archive.org/download/night_of_the_living_dead/night.mp4", sourceFile.url)
        assertEquals(sourceFile.url, sourceFile.directUrl)
        assertEquals("night.mp4", sourceFile.label)
        assertEquals("archive.org", sourceFile.host)
        assertEquals("Public Domain Review", sourceFile.sourceLabel)
        assertFalse(sourceFile.isExternalOnly)

        val archiveFile = detail.files[1]
        assertEquals(
            "https://archive.org/download/night_of_the_living_dead/night_512kb.mp4",
            archiveFile.url,
        )
        assertEquals(archiveFile.url, archiveFile.directUrl)
        assertEquals("Download MP4 from Internet Archive", archiveFile.label)
        assertFalse(archiveFile.isExternalOnly)

        val youtube = detail.files[2]
        assertEquals("https://www.youtube.com/embed/abc123", youtube.externalUrl)
        assertEquals(youtube.externalUrl, youtube.url)
        assertEquals(null, youtube.directUrl)
        assertTrue(youtube.isExternalOnly)
        assertEquals("YouTube embed", youtube.label)

        val vimeo = detail.files[3]
        assertEquals("https://player.vimeo.com/video/12345", vimeo.externalUrl)
        assertEquals(null, vimeo.directUrl)
        assertTrue(vimeo.isExternalOnly)
        assertEquals("Vimeo embed", vimeo.label)

        assertTrue(detail.files.subList(0, 2).all { it.directUrl != null && it.externalUrl == null })
        assertTrue(detail.files.subList(2, 4).all { it.externalUrl != null && it.directUrl == null })
    }

    @Test
    fun `detail without content paragraphs falls back to fallback overview`() {
        val json = """
            {"id": 999, "title": {"rendered": "No Body Film (1970)"}}
        """.trimIndent()

        val detail = PublicDomainReviewSource.parsePostDetailJson(json, fallback())

        assertEquals("999", detail.item.id)
        assertEquals("No Body Film (1970)", detail.item.title)
        assertEquals("1970", detail.item.year)
        assertEquals("Fallback overview", detail.synopsis)
        assertTrue(detail.files.isEmpty())
        // No parsed poster, so the fallback poster carries through.
        assertEquals(fallback().poster, detail.item.poster)
    }

    @Test
    fun `malformed inputs return empty or fallback and never throw`() {
        val malformedPosts = listOf(
            "",
            "   ",
            "not json",
            "<html>503</html>",
            "{}",
            """{"code":"rest_no_route","message":"No route"}""",
            "[]",
            """[{"title":{"rendered":"No id (2000)"}}]""",
            """[{"id":0,"title":{"rendered":"Zero Id (2000)"}}]""",
            """[{"id":505,"title":{"rendered":""}}]""",
        )
        for (input in malformedPosts) {
            assertTrue("posts input=$input", PublicDomainReviewSource.parsePostsJson(input).isEmpty())
        }

        val fb = fallback()
        val malformedDetail = listOf(
            "",
            "not json",
            "<html>503</html>",
            "[]",
            "{}",
            """{"code":"rest_post_invalid_id"}""",
        )
        for (input in malformedDetail) {
            val detail = PublicDomainReviewSource.parsePostDetailJson(input, fb)
            assertEquals("detail input=$input", fb, detail.item)
            assertTrue("detail input=$input", detail.files.isEmpty())
            assertEquals("Fallback overview", detail.synopsis)
            assertEquals(fb.poster, detail.backdrop)
        }
    }

    @Test
    fun `pre-1900 film years beat the publish date fallback`() {
        // Trailing parenthesised year: the (?:19|20) regex + Util.yearOf both
        // miss 18xx, so the 2015 publish date used to win over the 1888 film.
        val paren = PublicDomainReviewSource.parsePostsJson(
            """[{"id":606,"date":"2015-05-01T00:00:00","title":{"rendered":"Roundhay Garden Scene (1888)"}}]"""
        )
        assertEquals(1, paren.size)
        assertEquals("1888", paren[0].year)

        // Bare year in the title gets the same treatment.
        val bare = PublicDomainReviewSource.parsePostsJson(
            """[{"id":707,"date":"2020-01-01T00:00:00","title":{"rendered":"A 1899 Film"}}]"""
        )
        assertEquals(1, bare.size)
        assertEquals("1899", bare[0].year)
    }

    @Test
    fun `stripHtml decodes entities and collapses whitespace`() {
        assertEquals(
            "Tom & Jerry Spike Lee",
            PublicDomainReviewSource.stripHtml("<p>Tom &amp; Jerry</p><p>Spike&nbsp;Lee</p>"),
        )
        assertEquals("", PublicDomainReviewSource.stripHtml(null))
        assertEquals("", PublicDomainReviewSource.stripHtml(""))
        assertEquals("", PublicDomainReviewSource.stripHtml("   "))
    }

    @Test
    fun `url builders encode search, clamp per page and pin the fields projection`() {
        assertEquals(
            "https://publicdomainreview.org/wp-json/wp/v2",
            PublicDomainReviewSource.BASE,
        )
        assertEquals(
            "id,title,content,excerpt,link,date,acf,yoast_head_json",
            PublicDomainReviewSource.FIELDS,
        )
        assertEquals(PublicDomainReviewSource.FIELDS, PublicDomainReviewSource.POST_FIELDS)

        val homeUrl = PublicDomainReviewSource.postsUrl(null, 20)
        assertEquals("${PublicDomainReviewSource.BASE}/posts?per_page=20&_fields=${PublicDomainReviewSource.FIELDS}", homeUrl)

        // Blank search omits the search param entirely.
        assertFalse(PublicDomainReviewSource.postsUrl("   ", 20).contains("search="))

        val searchUrl = PublicDomainReviewSource.postsUrl("Night & Day: 1968", 20)
        assertTrue(searchUrl.startsWith("${PublicDomainReviewSource.BASE}/posts?search="))
        assertTrue(searchUrl.contains("&per_page=20&_fields="))
        val rawSearch = searchUrl.substringAfter("search=").substringBefore("&per_page=")
        // Spaces are %20 (never form-style '+') and '&' cannot split params.
        assertTrue(rawSearch.contains("%20"))
        assertTrue(rawSearch.contains("%26"))
        assertFalse(rawSearch.contains("+"))
        assertEquals("Night & Day: 1968", URLDecoder.decode(rawSearch, "UTF-8"))

        // per_page is clamped, trimming the input first.
        assertTrue(PublicDomainReviewSource.postsUrl(null, 0).contains("per_page=1&"))
        assertTrue(PublicDomainReviewSource.postsUrl(null, 1000).contains("per_page=100&"))
        assertTrue(PublicDomainReviewSource.postsUrl("  Dune  ", 20).contains("search=Dune&"))

        assertEquals("${PublicDomainReviewSource.BASE}/posts/101", PublicDomainReviewSource.postUrl("101"))
        assertEquals("${PublicDomainReviewSource.BASE}/posts/101", PublicDomainReviewSource.postUrl(101))
        assertEquals("${PublicDomainReviewSource.BASE}/posts/101", PublicDomainReviewSource.postUrl(101L))
        // Path segments are encoded so an id cannot smuggle extra segments.
        assertEquals("${PublicDomainReviewSource.BASE}/posts/a%2Fb", PublicDomainReviewSource.postUrl("a/b"))
    }

    @Test
    fun `extractPostId handles numeric ids and post urls`() {
        assertEquals("101", PublicDomainReviewSource.extractPostId("101"))
        assertEquals("101", PublicDomainReviewSource.extractPostId(" 101 "))
        assertEquals(
            "42",
            PublicDomainReviewSource.extractPostId("https://publicdomainreview.org/wp-json/wp/v2/posts/42"),
        )
        assertEquals(null, PublicDomainReviewSource.extractPostId(null))
        assertEquals(null, PublicDomainReviewSource.extractPostId(""))
        assertEquals(null, PublicDomainReviewSource.extractPostId("0"))
        assertEquals(null, PublicDomainReviewSource.extractPostId("night-of-the-living-dead"))
    }
}
