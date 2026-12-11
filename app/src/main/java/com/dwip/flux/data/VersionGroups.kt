package com.dwip.flux.data

import java.util.Locale

/**
 * One playable file inside a [VersionGroup]: the original [FileLink] plus its
 * parsed [edition] label (`"Director's Cut"`, `"Extended Cut"`, `"Unrated"`,
 * `"4K Remaster"`, combinations joined with `" · "`, or `"Standard"` when the
 * label carries no edition token).
 */
data class VersionEntry(
    val file: FileLink,
    val edition: String,
)

/**
 * All stream variants of one title+year (Kodi "video versions", adapted for
 * streams). [versions] is sorted best-default-first (see
 * [VersionGroups.groupVersions]), so [defaultVersion] is `versions.first()`.
 */
data class VersionGroup(
    val title: String,
    val year: String?,
    val versions: List<VersionEntry>,
) {
    /** The preferred version (first after sorting), or null for an empty group. */
    val defaultVersion: VersionEntry? get() = versions.firstOrNull()

    val isMultiVersion: Boolean get() = versions.size > 1
}

/**
 * Pure grouping of stream labels by normalized title + year, with edition
 * tokens lifted out of the title (Kodi A14 "video versions", adapted).
 *
 * Parsing model: a label is tokenized on non-alphanumeric boundaries
 * (apostrophes stay inside tokens, so `Director's` is one token). The
 * trailing region is then consumed backwards from the end while tokens are
 * year tokens (`19xx`/`20xx`), source/quality/codec metadata tokens, or
 * edition phrases. Whatever remains in front is the title — at least one
 * token always remains, so a label that is *only* an edition phrase keeps it
 * as its title. Because edition phrases are only recognized inside that
 * trailing region, a title word like "Extended" in "Extended Family (2024)"
 * (or "The Extended Family") is never mistaken for an edition: a following
 * ordinary title word breaks the trailing scan. Matching is token-based,
 * so substrings inside longer words ("Extendedly") never match either.
 *
 * Edition phrases -> labels: `directors/director cut` -> "Director's Cut",
 * `extended cut/edition/version` and bare `extended` -> "Extended …",
 * `theatrical cut/edition` and bare `theatrical`, `unrated cut` and bare
 * `unrated`, `4k remaster(ed)` -> "4K Remaster", bare `remaster(ed)`.
 * Multiple phrases combine in label order with `" · "`. Source/quality
 * metadata consumed from the trailing region includes resolutions/codecs
 * (`1080p`, `x265`, …), sources (`WEB-DL`, `BluRay`, `HDRip`, … with
 * `web dl` / `blu ray` / `dolby vision` as phrases), HDR flags, release
 * flags (`PROPER`, `REPACK`) and common audio-language tags (`Hindi`,
 * `Dubbed`, …) — enough to stop the title at the first metadata token in
 * typical scene/stream labels.
 *
 * Group key is `normalizedTitle + year`; the year is the last standalone
 * `19xx`/`20xx` token in the label (so `"2012 (2009)"` groups under title
 * `2012`, year `2009`). Labels without a year form a `null`-year group,
 * separate from dated ones. Grouping is lossless: every input file lands
 * in exactly one group, groups keep first-seen order, and each group's
 * display title/year come from its first-seen member.
 *
 * Known limitations (scene-label conventions win over literal titles):
 * a title legitimately *ending* in an edition/metadata word (e.g. a film
 * called simply "Unrated" with a year) is read as that edition; series
 * episode tokens (`S01E02`) are not treated specially, so episodes of one
 * show stay in separate groups; edition tokens before the title are not
 * recognized.
 */
object VersionGroups {

    const val STANDARD_EDITION = "Standard"

    // Two-token phrases precede bare one-token phrases so that, e.g.,
    // "extended cut" wins over bare "extended" at the same end position.
    private val editionPhrases: List<Pair<List<String>, String>> = listOf(
        listOf("directors", "cut") to "Director's Cut",
        listOf("director", "cut") to "Director's Cut",
        listOf("extended", "cut") to "Extended Cut",
        listOf("extended", "edition") to "Extended Edition",
        listOf("extended", "version") to "Extended Version",
        listOf("theatrical", "cut") to "Theatrical Cut",
        listOf("theatrical", "edition") to "Theatrical Edition",
        listOf("unrated", "cut") to "Unrated Cut",
        listOf("4k", "remaster") to "4K Remaster",
        listOf("4k", "remastered") to "4K Remaster",
        listOf("remastered") to "Remastered",
        listOf("remaster") to "Remaster",
        listOf("unrated") to "Unrated",
        listOf("extended") to "Extended",
        listOf("theatrical") to "Theatrical",
    )

    private val metadataPhrases: List<List<String>> = listOf(
        listOf("web", "dl"),
        listOf("blu", "ray"),
        listOf("dolby", "vision"),
    )

    private val metadataSingles: Set<String> = setOf(
        // Resolutions / quality
        "480p", "720p", "1080p", "2160p", "4k", "8k", "uhd", "hd",
        // Codecs / audio
        "x264", "x265", "h264", "h265", "hevc", "avc", "xvid", "divx",
        "aac", "ac3", "dts", "mp3", "flac",
        // Sources
        "webdl", "webrip", "bluray", "brrip", "bdrip", "dvdrip", "dvdscr",
        "hdtv", "hdrip", "cam",
        // HDR/display flags
        "hdr", "hdr10", "dv", "dovi",
        // Release flags
        "proper", "repack",
        // Language / dub tags common in stream labels
        "hindi", "english", "tamil", "telugu", "dubbed", "multi", "dual",
        "subbed", "esub", "esubs",
    )

    private val tokenRegex = Regex("[A-Za-z0-9]+(?:['\u2019][A-Za-z0-9]+)*")

    private data class Token(
        val normalized: String,
        val end: Int,
    )

    private data class ParsedLabel(
        val displayTitle: String,
        val normalizedTitle: String,
        val year: String?,
        val edition: String,
    )

    /**
     * Groups [files] by normalized title + year, preserving first-seen group
     * order. Within a group, versions are sorted by [Util.qualityRank] of
     * the effective quality (`file.quality`, else [Util.qualityOf] of the
     * label) ascending, then size descending ([Util.sizeToBytes], unknown
     * sizes last), then seeders descending; ties keep input order (stable).
     * The first entry is the default version. Edition is not factored into
     * the sort. Every file appears exactly once across the result.
     */
    fun groupVersions(files: List<FileLink>): List<VersionGroup> {
        val groups = LinkedHashMap<String, MutableList<VersionEntry>>()
        val firstParsed = LinkedHashMap<String, ParsedLabel>()
        files.forEach { file ->
            val parsed = parse(file.label)
            val key = "${parsed.normalizedTitle}|${parsed.year.orEmpty()}"
            groups.getOrPut(key) { mutableListOf() }.add(VersionEntry(file = file, edition = parsed.edition))
            firstParsed.putIfAbsent(key, parsed)
        }
        return groups.map { (key, versions) ->
            val parsed = firstParsed.getValue(key)
            VersionGroup(
                title = parsed.displayTitle,
                year = parsed.year,
                versions = versions.sortedWith(versionComparator),
            )
        }
    }

    /**
     * Label-string convenience over [groupVersions]: wraps each label in a
     * bare `FileLink(label, url = "")`. Useful for scrapers/UIs that hold
     * display strings before (or without) playable links.
     */
    fun groupLabelVersions(labels: List<String>): List<VersionGroup> =
        groupVersions(labels.map { FileLink(label = it, url = "") })

    /** Edition label of [label] (`"Standard"` when it carries no edition token). */
    fun parseEdition(label: String): String = parse(label).edition

    /** Lowercase, single-spaced title key of [label] (edition/metadata/year stripped). */
    fun normalizedTitle(label: String): String = parse(label).normalizedTitle

    /** Last standalone `19xx`/`20xx` token in [label], or null. */
    fun extractYear(label: String): String? =
        tokenize(label).lastOrNull { isYearToken(it.normalized) }?.normalized

    // -- parsing ------------------------------------------------------------

    private fun parse(label: String): ParsedLabel {
        val tokens = tokenize(label)
        val year = tokens.lastOrNull { isYearToken(it.normalized) }?.normalized
        if (tokens.isEmpty()) {
            return ParsedLabel(displayTitle = "", normalizedTitle = "", year = year, edition = STANDARD_EDITION)
        }

        // Consume the trailing region backwards. Invariant: at least the
        // first token always remains as title, so trailingStart stays >= 1.
        var trailingStart = tokens.size
        val editions = mutableListOf<Pair<Int, String>>()
        var i = tokens.lastIndex
        while (i >= 1) {
            val edition = editionAtEnd(tokens, i)
            if (edition != null) {
                val (phrase, labelText) = edition
                val start = i - phrase.size + 1
                editions.add(start to labelText)
                trailingStart = start
                i -= phrase.size
                continue
            }
            val metadataLen = metadataPhraseLenAtEnd(tokens, i)
            if (metadataLen != null) {
                trailingStart = i - metadataLen + 1
                i -= metadataLen
                continue
            }
            val token = tokens[i].normalized
            if (isYearToken(token) || token in metadataSingles) {
                trailingStart = i
                i--
                continue
            }
            break
        }

        val titleTokens = tokens.subList(0, trailingStart)
        val displayTitle = label.substring(0, titleTokens.last().end)
            .trim()
            .trim('.', '_', '-', '[', ']', '(', ')', '|', ' ')
            .replace(Regex("[._]+"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val editionLabel = editions.sortedBy { it.first }
            .map { it.second }
            .distinct()
            .joinToString(" · ")
            .ifEmpty { STANDARD_EDITION }
        return ParsedLabel(
            displayTitle = displayTitle,
            normalizedTitle = titleTokens.joinToString(" ") { it.normalized },
            year = year,
            edition = editionLabel,
        )
    }

    private fun editionAtEnd(tokens: List<Token>, end: Int): Pair<List<String>, String>? =
        editionPhrases.firstOrNull { (phrase, _) ->
            val start = end - phrase.size + 1
            start >= 1 && (start..end).all { tokens[it].normalized == phrase[it - start] }
        }

    private fun metadataPhraseLenAtEnd(tokens: List<Token>, end: Int): Int? =
        metadataPhrases.firstOrNull { phrase ->
            val start = end - phrase.size + 1
            start >= 1 && (start..end).all { tokens[it].normalized == phrase[it - start] }
        }?.size

    private fun tokenize(label: String): List<Token> =
        tokenRegex.findAll(label).map { match ->
            Token(
                normalized = match.value
                    .replace("'", "")
                    .replace("\u2019", "")
                    .lowercase(Locale.ROOT),
                end = match.range.last + 1,
            )
        }.toList()

    private fun isYearToken(token: String): Boolean =
        token.length == 4 && token.all { it.isDigit() } &&
            (token.startsWith("19") || token.startsWith("20"))

    private val versionComparator = compareBy<VersionEntry> { entry ->
        Util.qualityRank(entry.file.quality ?: Util.qualityOf(entry.file.label))
    }.thenByDescending { Util.sizeToBytes(it.file.size) ?: -1L }
        .thenByDescending { it.file.seeders ?: 0 }
}
