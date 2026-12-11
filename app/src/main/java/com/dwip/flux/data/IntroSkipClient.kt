package com.dwip.flux.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class ChapterInfo(
    val title: String,
    val startMs: Long,
    val endMs: Long,
)

/**
 * Crowd-sourced Intro / Recap / Credits skip timestamp client backed by IntroDB
 * (`api.introdb.app`) plus embedded MKV/MP4 chapter markers from libmpv / ExoPlayer.
 */
object IntroSkipClient {

    suspend fun fetchSegments(
        imdbId: String?,
        season: Int?,
        episode: Int?,
        chapters: List<ChapterInfo> = emptyList(),
    ): IntroSkipData {
        val dbData = if (!imdbId.isNullOrBlank()) {
            fetchIntroDb(imdbId.trim(), season, episode)
        } else {
            IntroSkipData()
        }
        val chapterData = parseChapterMarkers(chapters)
        return IntroSkipData(
            intro = dbData.intro ?: chapterData.intro,
            recap = dbData.recap ?: chapterData.recap,
            outro = dbData.outro ?: chapterData.outro,
            postCredits = dbData.postCredits ?: chapterData.postCredits,
        )
    }

    private suspend fun fetchIntroDb(imdbId: String, season: Int?, episode: Int?): IntroSkipData = runCatching {
        val sb = StringBuilder("https://api.introdb.app/segments?imdb_id=")
            .append(URLEncoder.encode(imdbId, "UTF-8"))
        if (season != null && episode != null && season > 0 && episode > 0) {
            sb.append("&season=").append(season).append("&episode=").append(episode)
        }
        val res = Http.request(sb.toString())
        if (res.code !in 200..299 || res.body.isBlank()) return@runCatching IntroSkipData()
        parseIntroDbJson(res.body)
    }.getOrDefault(IntroSkipData())

    internal fun parseIntroDbJson(raw: String): IntroSkipData {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return IntroSkipData()

        fun extract(key: String, kind: IntroSkipKind, label: String): IntroSkipSegment? {
            val obj = root.optJSONObject(key) ?: return null
            val startMs = obj.optLong("start_ms", -1L).takeIf { it >= 0L }
                ?: (obj.optDouble("start_sec", -1.0).takeIf { it >= 0.0 }?.times(1000.0)?.toLong())
                ?: return null
            val endMs = obj.optLong("end_ms", -1L).takeIf { it > startMs }
                ?: (obj.optDouble("end_sec", -1.0).takeIf { it * 1000.0 > startMs }?.times(1000.0)?.toLong())
                ?: return null
            return IntroSkipSegment(
                kind = kind,
                startMs = startMs,
                endMs = endMs,
                label = label,
                source = "IntroDB",
            )
        }

        return IntroSkipData(
            intro = extract("intro", IntroSkipKind.INTRO, "Skip Intro"),
            recap = extract("recap", IntroSkipKind.RECAP, "Skip Recap"),
            outro = extract("outro", IntroSkipKind.OUTRO, "Skip Credits"),
            postCredits = extract("post_credits", IntroSkipKind.POST_CREDITS, "Skip Post-Credits"),
        )
    }

    internal fun parseMpvChapterListJson(rawJson: String, totalDurationMs: Long): List<ChapterInfo> {
        val arr = runCatching { JSONArray(rawJson) }.getOrNull() ?: return emptyList()
        val startsAndTitles = (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val title = o.optString("title").trim()
            val sec = o.optDouble("time", -1.0)
            if (sec < 0.0) null else title to (sec * 1000.0).toLong()
        }.sortedBy { it.second }

        return startsAndTitles.mapIndexedNotNull { idx, (title, startMs) ->
            val nextStart = startsAndTitles.getOrNull(idx + 1)?.second
                ?: totalDurationMs.takeIf { it > startMs }
                ?: (startMs + 90_000L)
            if (nextStart <= startMs) null else ChapterInfo(title, startMs, nextStart)
        }
    }

    internal fun parseChapterMarkers(chapters: List<ChapterInfo>): IntroSkipData {
        if (chapters.isEmpty()) return IntroSkipData()
        var intro: IntroSkipSegment? = null
        var recap: IntroSkipSegment? = null
        var outro: IntroSkipSegment? = null
        val introRx = Regex("(?i)^(?:intro|opening|op\\b|main\\s*title|title\\s*sequence|theme\\s*song)")
        val recapRx = Regex("(?i)(?:recap|previously\\s*on|last\\s*time)")
        val outroRx = Regex("(?i)^(?:outro|credits|end\\s*credits|ending|\\bed\\b|closing)")

        for (ch in chapters) {
            val lenMs = ch.endMs - ch.startMs
            if (lenMs < 5_000L || lenMs > 300_000L) continue
            val t = ch.title.trim()
            if (t.isBlank()) continue
            when {
                intro == null && introRx.containsMatchIn(t) ->
                    intro = IntroSkipSegment(IntroSkipKind.INTRO, ch.startMs, ch.endMs, "Skip Intro", "Chapter")
                recap == null && recapRx.containsMatchIn(t) ->
                    recap = IntroSkipSegment(IntroSkipKind.RECAP, ch.startMs, ch.endMs, "Skip Recap", "Chapter")
                outro == null && outroRx.containsMatchIn(t) ->
                    outro = IntroSkipSegment(IntroSkipKind.OUTRO, ch.startMs, ch.endMs, "Skip Credits", "Chapter")
            }
        }
        return IntroSkipData(intro = intro, recap = recap, outro = outro)
    }
}
