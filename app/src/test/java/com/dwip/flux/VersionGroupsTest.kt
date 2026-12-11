package com.dwip.flux

import com.dwip.flux.data.FileLink
import com.dwip.flux.data.VersionGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionGroupsTest {

    private fun file(
        label: String,
        url: String = "https://example.com/$label",
        quality: String? = null,
        size: String? = null,
        seeders: Int? = null,
    ) = FileLink(label = label, url = url, quality = quality, size = size, seeders = seeders)

    @Test
    fun `same title with different editions forms one group, best quality first`() {
        val standard4k = file("Dune 2021 2160p WEB-DL", size = "8 GB")
        val directorsCut = file("Dune 2021 Director's Cut 1080p BluRay", size = "2 GB")
        val extendedCut = file("Dune (2021) Extended Cut 1080p", size = "3 GB")
        val standard720 = file("Dune 2021 720p WEBRip", size = "1 GB")

        val groups = VersionGroups.groupVersions(listOf(standard4k, directorsCut, extendedCut, standard720))

        assertEquals(1, groups.size)
        val group = groups[0]
        assertEquals("Dune", group.title)
        assertEquals("2021", group.year)
        assertTrue(group.isMultiVersion)
        // 4K first, then the two 1080p by size descending, then 720p.
        assertEquals(
            listOf(standard4k.url, extendedCut.url, directorsCut.url, standard720.url),
            group.versions.map { it.file.url },
        )
        assertEquals(
            listOf("Standard", "Extended Cut", "Director's Cut", "Standard"),
            group.versions.map { it.edition },
        )
        assertEquals(standard4k.url, group.defaultVersion?.file?.url)
    }

    @Test
    fun `different years stay in separate groups in first-seen order`() {
        val groups = VersionGroups.groupVersions(
            listOf(
                file("Dune 2021 1080p"),
                file("Inception 2010 1080p"),
                file("Dune 2024 1080p"),
                file("Inception 2010 Directors Cut 720p"),
            ),
        )

        assertEquals(listOf("Dune", "Inception", "Dune"), groups.map { it.title })
        assertEquals(listOf("2021", "2010", "2024"), groups.map { it.year })
        assertEquals(2, groups[1].versions.size)
        assertEquals("Director's Cut", groups[1].versions.last().edition)
    }

    @Test
    fun `undated labels form their own group separate from dated ones`() {
        val groups = VersionGroups.groupVersions(
            listOf(
                file("Dune 1080p WEB-DL"),
                file("Dune 2021 1080p"),
            ),
        )

        assertEquals(2, groups.size)
        assertNull(groups[0].year)
        assertEquals("2021", groups[1].year)
    }

    @Test
    fun `edition words that are part of the title are not stripped`() {
        // Leading "Extended" belongs to the title.
        assertEquals("extended family", VersionGroups.normalizedTitle("Extended Family 2024 1080p WEBRip"))
        assertEquals("Standard", VersionGroups.parseEdition("Extended Family 2024 1080p WEBRip"))
        // Even mid-title, a following ordinary word keeps it in the title.
        assertEquals("the extended family", VersionGroups.normalizedTitle("The Extended Family 2024 1080p"))
        assertEquals("Standard", VersionGroups.parseEdition("The Extended Family 2024 1080p"))

        val groups = VersionGroups.groupVersions(
            listOf(
                file("Extended Family 2024 1080p WEBRip"),
                file("Extended Family 2024 Director's Cut 1080p"),
            ),
        )
        assertEquals(1, groups.size)
        assertEquals("Extended Family", groups[0].title)
        assertEquals(listOf("Standard", "Director's Cut"), groups[0].versions.map { it.edition })
    }

    @Test
    fun `edition matching is token based so longer words never match`() {
        assertEquals("Standard", VersionGroups.parseEdition("Extendedly Yours 2024 1080p"))
        assertEquals("extendedly yours", VersionGroups.normalizedTitle("Extendedly Yours 2024 1080p"))
        assertEquals("Standard", VersionGroups.parseEdition("The Unrateds 2023 1080p"))
        assertEquals("the unrateds", VersionGroups.normalizedTitle("The Unrateds 2023 1080p"))
    }

    @Test
    fun `source and quality tag formats group together`() {
        val groups = VersionGroups.groupVersions(
            listOf(
                file("Alien.1979.1080p.BluRay.x264"),
                file("Alien (1979) 720p WEB-DL HEVC"),
                file("Alien 1979 HDRip"),
            ),
        )

        assertEquals(1, groups.size)
        assertEquals("Alien", groups[0].title)
        assertEquals("1979", groups[0].year)
        assertEquals(3, groups[0].versions.size)
        // 1080p, then 720p, then the quality-less HDRip.
        assertTrue(groups[0].versions[0].file.label.contains("1080p"))
        assertTrue(groups[0].versions[1].file.label.contains("720p"))
        assertTrue(groups[0].versions[2].file.label.contains("HDRip"))
    }

    @Test
    fun `remaster editions are parsed and grouped with the standard cut`() {
        val groups = VersionGroups.groupVersions(
            listOf(
                file("Blade Runner 1982 4K Remaster 2160p"),
                file("Blade Runner 1982 Remastered 1080p"),
                file("Blade Runner 1982 1080p"),
            ),
        )

        assertEquals(1, groups.size)
        assertEquals("blade runner", VersionGroups.normalizedTitle("Blade Runner 1982 4K Remaster 2160p"))
        assertEquals("4K Remaster", VersionGroups.parseEdition("Blade Runner 1982 4K Remaster 2160p"))
        assertEquals("Remastered", VersionGroups.parseEdition("Blade Runner 1982 Remastered 1080p"))
        assertEquals(
            listOf("4K Remaster", "Remastered", "Standard"),
            groups[0].versions.map { it.edition },
        )
    }

    @Test
    fun `bare and combined edition tokens parse in label order`() {
        assertEquals("Unrated", VersionGroups.parseEdition("Some Movie 2023 Unrated 1080p"))
        assertEquals("Theatrical Cut", VersionGroups.parseEdition("Some Movie 2023 Theatrical Cut 1080p"))
        assertEquals("Theatrical", VersionGroups.parseEdition("Some Movie 2023 Theatrical 1080p"))
        assertEquals("Extended", VersionGroups.parseEdition("Some Movie 2023 Extended 1080p"))
        assertEquals("Extended Edition", VersionGroups.parseEdition("Some Movie 2023 Extended Edition 1080p"))
        assertEquals(
            "Unrated · Extended Cut",
            VersionGroups.parseEdition("Some Movie 2023 Unrated Extended Cut 2160p"),
        )
        assertEquals("Standard", VersionGroups.parseEdition("Some Movie 2023 1080p WEB-DL"))
    }

    @Test
    fun `default version sorting is quality then size then seeders`() {
        val lowQualityBig = file("Film 2020 720p", url = "u720", size = "5 GB", seeders = 100)
        val hdSmall = file("Film 2020 1080p", url = "u1080small", size = "1 GB", seeders = 5)
        val hdLarge = file("Film 2020 1080p", url = "u1080large", size = "2 GB", seeders = 1)
        val noQuality = file("Film 2020", url = "unoq", size = "9 GB", seeders = 999)

        val group = VersionGroups.groupVersions(listOf(lowQualityBig, hdSmall, hdLarge, noQuality))[0]

        // Quality rank dominates size/seeders; unknown quality ranks last.
        assertEquals(
            listOf("u1080large", "u1080small", "u720", "unoq"),
            group.versions.map { it.file.url },
        )
        assertEquals("u1080large", group.defaultVersion?.file?.url)
    }

    @Test
    fun `seeders break ties and the quality field wins over the label`() {
        val fewSeeders = file("Film 2020 1080p", url = "few", seeders = 10)
        val manySeeders = file("Film 2020 1080p", url = "many", seeders = 50)
        val tieGroup = VersionGroups.groupVersions(listOf(fewSeeders, manySeeders))[0]
        assertEquals(listOf("many", "few"), tieGroup.versions.map { it.file.url })

        // The quality field (720p) wins over the 1080p mention in its label,
        // so it ranks below a label-only 1080p file.
        val fieldLow = file("Film 2020 1080p", url = "fieldlow", quality = "720p")
        val labelOnly = file("Film 2020 1080p", url = "label720")
        val qualityGroup = VersionGroups.groupVersions(listOf(fieldLow, labelOnly))[0]
        assertEquals(listOf("label720", "fieldlow"), qualityGroup.versions.map { it.file.url })
    }

    @Test
    fun `label string API groups blanks together and empty input is empty`() {
        assertTrue(VersionGroups.groupVersions(emptyList()).isEmpty())
        assertTrue(VersionGroups.groupLabelVersions(emptyList()).isEmpty())

        val groups = VersionGroups.groupLabelVersions(
            listOf("Heat 1995 1080p", "Heat 1995 Directors Cut 720p", ""),
        )
        assertEquals(2, groups.size)
        assertEquals("Heat", groups[0].title)
        assertEquals(2, groups[0].versions.size)
        assertEquals("", groups[1].title)
        assertNull(groups[1].year)
        assertEquals("Standard", groups[1].versions[0].edition)
    }

    @Test
    fun `year extraction takes the last standalone year token`() {
        assertEquals("2009", VersionGroups.extractYear("2012 (2009) 1080p"))
        assertEquals("2012", VersionGroups.normalizedTitle("2012 (2009) 1080p"))
        assertEquals("2024", VersionGroups.extractYear("Dune Part Two 2024 2160p"))
        assertEquals("dune part two", VersionGroups.normalizedTitle("Dune: Part Two 2024 2160p"))
        assertNull(VersionGroups.extractYear("No Year Here"))
        assertNull(VersionGroups.extractYear(""))
    }

    @Test
    fun `grouping is lossless and keeps first seen order and display title`() {
        val files = listOf(
            file("Inception.2010.1080p.WEB-DL", url = "i1"),
            file("Dune 2021 1080p", url = "d1"),
            file("Inception (2010) 720p BluRay", url = "i2"),
        )

        val groups = VersionGroups.groupVersions(files)

        assertEquals(listOf("Inception", "Dune"), groups.map { it.title })
        assertEquals(listOf("2010", "2021"), groups.map { it.year })
        // Lossless partition: every input appears exactly once.
        assertEquals(files.size, groups.sumOf { it.versions.size })
        assertEquals(
            files.map { it.url }.toSet(),
            groups.flatMap { group -> group.versions.map { it.file.url } }.toSet(),
        )
    }
}
