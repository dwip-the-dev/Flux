package com.dwip.flux.data

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URLDecoder
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * One message segment of an NZB file.
 *
 * [bytes] is the segment size from the `bytes` attribute (0 when missing or
 * unparseable). [number] is the 1-based segment number from the `number`
 * attribute; when that attribute is missing or unparseable the parser falls
 * back to the segment's 1-based position inside its file.
 */
data class NzbSegment(
    val bytes: Long,
    val messageId: String,
    val number: Int,
)

/**
 * One `<file>` entry of an NZB package. [sizeBytes] is the sum of the
 * segment byte attributes (0 for a file with no parseable segment sizes).
 */
data class NzbFile(
    val name: String,
    val sizeBytes: Long,
    val segments: List<NzbSegment>,
    val groups: List<String>,
)

/**
 * A parsed NZB document: the package-level groups plus its files.
 * [totalSizeBytes] saturates at [Long.MAX_VALUE] instead of overflowing
 * and never counts a negative file size.
 */
data class NzbPackage(
    val groups: List<String>,
    val files: List<NzbFile>,
) {
    val totalSizeBytes: Long
        get() = files.fold(0L) { acc, file ->
            val size = file.sizeBytes.coerceAtLeast(0L)
            if (acc > Long.MAX_VALUE - size) Long.MAX_VALUE else acc + size
        }
}

/**
 * Minimal, dependency-free parser for NZB (Usenet) XML documents.
 *
 * Reimplemented from the public NZB format. Parsing is hardened against
 * XXE: a DOCTYPE declaration is accepted (real NZBs carry one) but external
 * general/parameter entities and external DTD loading are disabled,
 * XInclude is off, and entity references are not expanded.
 */
object UsenetNzb {

    private val videoExtensions = setOf(
        "mkv", "mp4", "m4v", "ts", "avi", "webm", "mov", "wmv", "mpg", "mpeg",
    )

    private val quotedSubjectRegex = Regex("\"([^\"]+)\"")

    // e.g. " yEnc (1/10)", " yEnc", " (1/10)", " [2/10]" at the end of a subject.
    private val trailingSubjectSuffixRegex = Regex(
        """\s*(?:yEnc(?:\s*[\[\(]\d+\s*/\s*\d+[\]\)])?|[\[\(]\d+\s*/\s*\d+[\]\)])\s*$""",
        RegexOption.IGNORE_CASE,
    )

    // e.g. "[1/10] - " at the start of a subject.
    private val leadingSubjectCounterRegex = Regex(
        """^[\[\(]\d+\s*/\s*\d+[\]\)]\s*(?:-\s*)?""",
    )

    private val yEncMarkerRegex = Regex("""\s+yEnc\b""", RegexOption.IGNORE_CASE)

    /**
     * Parses [xml] as an NZB document.
     *
     * File display-name resolution, in priority order:
     * 1. the filename carried by the `subject` attribute, when present:
     *    a quoted filename (`"name.mkv" yEnc (1/10)`), or the subject with
     *    trailing `yEnc` / segment-counter suffixes (and a leading segment
     *    counter) stripped (`name.mkv yEnc (1/10)` -> `name.mkv`);
     * 2. otherwise the `filename` attribute, URL-decoded as UTF-8;
     * 3. otherwise the trimmed `subject` attribute verbatim.
     *
     * Malformed input never throws: it yields `NzbPackage(emptyList(), emptyList())`.
     */
    fun parseNzb(xml: String): NzbPackage {
        if (xml.isBlank()) return NzbPackage(emptyList(), emptyList())
        return try {
            val factory = newHardenedFactory()
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver(EntityResolver { _, _ -> InputSource(StringReader("")) })
            val document = builder.parse(InputSource(StringReader(xml)))
            val root = document.documentElement ?: return NzbPackage(emptyList(), emptyList())

            val packageGroups = extractGroups(root)
            val files = directChildElements(root, "file")
                .ifEmpty { descendantElementsByTag(root, "file") }
                .map { parseFileElement(it) }

            NzbPackage(groups = packageGroups, files = files)
        } catch (e: Exception) {
            NzbPackage(emptyList(), emptyList())
        }
    }

    /**
     * The largest file whose name ends in a known video extension, or null
     * when the package contains no video file. Ties keep document order.
     */
    fun pickLargestVideoFile(pkg: NzbPackage): NzbFile? =
        pkg.files.filter { isVideoFileName(it.name) }.maxByOrNull { it.sizeBytes }

    /**
     * True when the final path segment of [name] (query and fragment
     * stripped) ends in a known video extension, case-insensitively.
     */
    internal fun isVideoFileName(name: String): Boolean {
        if (name.isBlank()) return false
        val withoutQuery = name.substringBefore('?').substringBefore('#')
        val slash = maxOf(withoutQuery.lastIndexOf('/'), withoutQuery.lastIndexOf('\\'))
        val segment = if (slash >= 0) withoutQuery.substring(slash + 1) else withoutQuery
        val dot = segment.lastIndexOf('.')
        if (dot < 0 || dot == segment.length - 1) return false
        return segment.substring(dot + 1).lowercase(Locale.ROOT) in videoExtensions
    }

    private fun newHardenedFactory(): DocumentBuilderFactory =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // A DOCTYPE is welcome (real NZBs declare one) but nothing external
            // may be fetched or expanded through it (XXE hardening).
            runCatching {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", false)
            }
            runCatching {
                setFeature("http://xml.org/sax/features/external-general-entities", false)
            }
            runCatching {
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            runCatching {
                setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            }
            // Literal JAXP property names (XMLConstants.ACCESS_EXTERNAL_* are absent on Android stubs).
            runCatching { setAttribute("http://www.oracle.com/xml/jaxp/properties/accessExternalDTD", "") }
            runCatching { setAttribute("http://www.oracle.com/xml/jaxp/properties/accessExternalSchema", "") }
            isXIncludeAware = false
            isExpandEntityReferences = false
        }

    private fun parseFileElement(fileElement: Element): NzbFile {
        val groupsElement = firstDirectChild(fileElement, "groups")
        val fileGroups = if (groupsElement != null) readGroupNames(groupsElement) else emptyList()

        val segmentsElement = firstDirectChild(fileElement, "segments")
        val segmentElements = when {
            segmentsElement != null -> directChildElements(segmentsElement, "segment")
            else -> directChildElements(fileElement, "segment")
        }
        val segments = segmentElements.mapIndexed { index, element ->
            NzbSegment(
                bytes = element.getAttribute("bytes").trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                messageId = element.textContent?.trim().orEmpty(),
                number = element.getAttribute("number").trim().toIntOrNull() ?: (index + 1),
            )
        }
        val sizeBytes = segments.fold(0L) { acc, segment ->
            if (acc > Long.MAX_VALUE - segment.bytes) Long.MAX_VALUE else acc + segment.bytes
        }

        return NzbFile(
            name = resolveDisplayName(
                subject = fileElement.getAttribute("subject"),
                filenameAttr = fileElement.getAttribute("filename"),
            ),
            sizeBytes = sizeBytes,
            segments = segments,
            groups = fileGroups,
        )
    }

    /** Group names from the `<group>` children of a `<groups>` element. */
    private fun readGroupNames(groupsElement: Element): List<String> =
        directChildElements(groupsElement, "group")
            .map { it.textContent?.trim().orEmpty() }
            .filter { it.isNotEmpty() }

    /** Package groups live under the root's own `<groups>` child. */
    private fun extractGroups(root: Element): List<String> {
        val groupsElement = firstDirectChild(root, "groups") ?: return emptyList()
        return readGroupNames(groupsElement)
    }

    private fun resolveDisplayName(subject: String, filenameAttr: String): String {
        decodeSubjectFilename(subject)?.let { return it }
        val filename = filenameAttr.trim()
        if (filename.isNotEmpty()) {
            val decoded = runCatching { URLDecoder.decode(filename, "UTF-8") }
                .getOrDefault(filename)
                .trim()
            if (decoded.isNotEmpty()) return decoded
        }
        return subject.trim()
    }

    /**
     * Extracts the filename carried by an NZB subject, or null when the
     * subject carries no recognisable filename parameter (quoted name, or
     * `yEnc` / segment-counter decoration around a name).
     */
    private fun decodeSubjectFilename(subject: String): String? {
        val trimmed = subject.trim()
        if (trimmed.isEmpty()) return null

        quotedSubjectRegex.find(trimmed)?.let { match ->
            val quoted = match.groupValues[1].trim()
            if (quoted.isNotEmpty()) return quoted
        }

        // "name.mkv yEnc (1/10)": everything before the yEnc marker is the name.
        yEncMarkerRegex.find(trimmed)?.let { match ->
            val beforeMarker = stripLeadingSubjectCounter(trimmed.substring(0, match.range.first).trim())
            val unwrapped = unwrapSurroundingQuotes(beforeMarker)
            if (unwrapped.isNotEmpty()) return unwrapped
        }

        var candidate = trimmed
        var strippedDecoration = false

        leadingSubjectCounterRegex.find(candidate)?.let { match ->
            val rest = candidate.substring(match.range.last + 1).trim()
            if (rest.isNotEmpty()) {
                candidate = rest
                strippedDecoration = true
            }
        }
        while (true) {
            val stripped = trailingSubjectSuffixRegex.replace(candidate, "").trim()
            if (stripped == candidate) break
            candidate = stripped
            strippedDecoration = true
        }

        if (!strippedDecoration) return null
        val unwrapped = unwrapSurroundingQuotes(candidate)
        return unwrapped.ifEmpty { null }
    }

    private fun stripLeadingSubjectCounter(value: String): String {
        val match = leadingSubjectCounterRegex.find(value) ?: return value
        val rest = value.substring(match.range.last + 1).trim()
        return if (rest.isNotEmpty()) rest else value
    }

    private fun unwrapSurroundingQuotes(value: String): String {
        val trimmed = value.trim()
        if (trimmed.length < 2) return trimmed
        val first = trimmed.first()
        val last = trimmed.last()
        return if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }
    }

    private fun matchesTag(element: Element, tag: String): Boolean {
        val local = element.localName ?: element.tagName.substringAfterLast(':')
        return local.equals(tag, ignoreCase = true)
    }

    private fun directChildElements(parent: Node, tag: String): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element && matchesTag(child, tag)) result.add(child)
        }
        return result
    }

    private fun firstDirectChild(parent: Node, tag: String): Element? =
        directChildElements(parent, tag).firstOrNull()

    private fun descendantElementsByTag(root: Element, tag: String): List<Element> {
        val nodeList = root.getElementsByTagName(tag)
        return (0 until nodeList.length).mapNotNull { nodeList.item(it) as? Element }
    }
}
