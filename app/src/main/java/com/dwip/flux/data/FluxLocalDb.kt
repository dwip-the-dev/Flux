package com.dwip.flux.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure-JVM policy for [FluxLocalDb]: key hashing, TTL/expiry arithmetic and
 * schema names. Deliberately free of Android types so it can be unit-tested
 * on the JVM without instrumentation or `android.database` stubs.
 */
object FluxDbPolicy {

    const val DB_NAME = "flux.db"
    const val DB_VERSION = 1

    // media_cache
    const val TABLE_MEDIA_CACHE = "media_cache"
    const val COL_MEDIA_ID = "id"
    const val COL_MEDIA_SOURCE_KEY = "source_key"
    const val COL_MEDIA_TITLE = "title"
    const val COL_MEDIA_POSTER = "poster"
    const val COL_MEDIA_BACKDROP = "backdrop"
    const val COL_MEDIA_OVERVIEW = "overview"
    const val COL_MEDIA_YEAR = "year"
    const val COL_MEDIA_KIND = "kind"
    const val COL_MEDIA_UPDATED_AT = "updated_at"

    // stream_cache
    const val TABLE_STREAM_CACHE = "stream_cache"
    const val COL_STREAM_URL_HASH = "url_hash"
    const val COL_STREAM_URL = "url"
    const val COL_STREAM_RESOLVED_JSON = "resolved_json"
    const val COL_STREAM_EXPIRES_AT = "expires_at"

    // episode_guide
    const val TABLE_EPISODE_GUIDE = "episode_guide"
    const val COL_EPISODE_SERIES_KEY = "series_key"
    const val COL_EPISODE_SEASON = "season"
    const val COL_EPISODE_EPISODE = "episode"
    const val COL_EPISODE_TITLE = "title"
    const val COL_EPISODE_AIR_EPOCH_MS = "air_epoch_ms"

    const val INDEX_STREAM_EXPIRES_AT = "idx_stream_cache_expires_at"
    const val INDEX_EPISODE_SERIES_KEY = "idx_episode_guide_series_key"

    // Row/TTL caps for the stream cache: resolved payloads are re-derivable,
    // so the table must not grow without bound (one row per resolved URL).
    internal const val MAX_STREAM_CACHE_ROWS = 2_000
    internal const val MAX_STREAM_CACHE_TTL_MS = 24L * 60 * 60 * 1_000
    internal const val MAX_EPISODES_PER_SERIES = 2_000

    /**
     * Stable cache key for a stream URL: lowercase hex SHA-256 (64 chars) of
     * the trimmed URL encoded as UTF-8. URLs differing only in surrounding
     * whitespace map to the same key.
     */
    fun streamCacheKey(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(url.trim().toByteArray(Charsets.UTF_8))
        val hexChars = "0123456789abcdef".toCharArray()
        val out = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val value = byte.toInt() and 0xFF
            out.append(hexChars[value ushr 4])
            out.append(hexChars[value and 0x0F])
        }
        return out.toString()
    }

    /**
     * Whether an entry expiring at [expiresAtMs] is expired at [nowMs].
     *
     * Convention: an expiry of 0 (or less) means "no expiry" and never
     * expires. Otherwise the entry is expired when `nowMs >= expiresAtMs`,
     * i.e. the exact expiry instant already counts as expired.
     */
    fun isExpired(expiresAtMs: Long, nowMs: Long): Boolean {
        if (expiresAtMs <= 0L) return false
        return nowMs >= expiresAtMs
    }

    /**
     * Absolute expiry timestamp for an entry written at [nowMs] with a TTL of
     * [ttlMs]. A non-positive TTL means "no expiry" and yields 0. Positive
     * sums saturate at [Long.MAX_VALUE] instead of overflowing.
     */
    fun cacheExpiryMs(nowMs: Long, ttlMs: Long): Long {
        if (ttlMs <= 0L) return 0L
        return if (nowMs > Long.MAX_VALUE - ttlMs) Long.MAX_VALUE else nowMs + ttlMs
    }

    /**
     * Whether an error from opening/querying the database looks like a
     * corrupt/unreadable database file (bad header, malformed disk image,
     * truncated write) rather than a transient failure. Only corruption
     * justifies deleting the file and recreating it: a locked database
     * (`database is locked`), a full disk, or a plain SQL error must NOT
     * trigger deletion. Matched on the exception class name and message
     * so this policy stays pure JVM (no android.database stubs in tests).
     */
    fun isCorruptionError(errorClassName: String?, message: String?): Boolean {
        if (errorClassName.orEmpty().endsWith("SQLiteDatabaseCorruptException")) return true
        val msg = message?.lowercase(Locale.ROOT).orEmpty()
        if (msg.isEmpty()) return false
        return msg.contains("corrupt") ||
            msg.contains("malformed") ||
            msg.contains("not a database") ||
            msg.contains("invalid header") ||
            msg.contains("file is encrypted") ||
            msg.contains("disk image")
    }
}

/** One cached episode-guide row: season/episode numbers plus optional metadata. */
data class EpisodeGuideRow(
    val season: Int,
    val episode: Int,
    val title: String? = null,
    val airEpochMs: Long = 0L,
)

/**
 * Local SQLite cache layer ("the bigger database") built directly on
 * `android.database.sqlite.SQLiteOpenHelper` — no Room and no new
 * dependencies; all SQL is hand-written below.
 *
 * Tables (schema v1):
 *  - `media_cache(id, source_key, title, poster, backdrop, overview, year,
 *    kind, updated_at)` PK `(id, source_key)`: last-seen [MediaItem] fields.
 *    Only that subset is stored; `genres`, `logo`, `rating`, `quality`,
 *    `imdbId`, `addonName`, `addonBaseUrl`, `rawType`, `trailerYtId`,
 *    `runtime` and `certification` are not persisted here and are lost on a
 *    round-trip through this cache (full fidelity remains in the JSON
 *    storage in `Prefs`/`Models`).
 *  - `stream_cache(url_hash, url, resolved_json, expires_at)` PK `url_hash`,
 *    index on `expires_at`: resolved-stream payloads keyed by
 *    [FluxDbPolicy.streamCacheKey], with TTL expiry (0 = never expires).
 *  - `episode_guide(series_key, season, episode, title, air_epoch_ms)` PK
 *    `(series_key, season, episode)`, index on `series_key`.
 *
 * Every public method is `runCatching`-safe and returns a neutral default
 * (no-op / `null` / empty / 0) on any database error instead of throwing.
 * Thread confinement: every public method is `@Synchronized` (per helper
 * instance) and cursor handles are closed via `use {}` blocks. The
 * `SQLiteDatabase` itself is owned by the helper -- it is deliberately
 * NOT closed per call (closing the helper-cached connection while
 * another thread is mid-query on it would surface as swallowed
 * "database closed"/locked errors and lost cache reads/writes) -- so
 * callers that create short-lived helpers should `close()` the helper
 * when done with it. The long-lived `StreamResolver` instance keeps its
 * connection open for the process lifetime, which is intended. In
 * production there is exactly one helper (the `StreamResolver` lazy in
 * the `FluxApp.resolver` singleton), so the per-instance `@Synchronized`
 * methods fully serialize access; WAL + a busy timeout (see `init` /
 * `onConfigure`) additionally keep a hypothetical second helper or a
 * second process from failing reads with `database is locked` — such a
 * failure is only ever swallowed as a neutral cache miss, never as
 * corruption, so it can never trigger the delete-and-recreate path.
 *
 * [onUpgrade] drops and recreates all tables. That is acceptable at v1
 * because every table here is a reconstructable cache; a future version
 * that must preserve rows should migrate in place instead.
 */
class FluxLocalDb(context: Context) : SQLiteOpenHelper(
    context,
    FluxDbPolicy.DB_NAME,
    null,
    FluxDbPolicy.DB_VERSION,
) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ${FluxDbPolicy.TABLE_MEDIA_CACHE} (
                ${FluxDbPolicy.COL_MEDIA_ID} TEXT,
                ${FluxDbPolicy.COL_MEDIA_SOURCE_KEY} TEXT,
                ${FluxDbPolicy.COL_MEDIA_TITLE} TEXT,
                ${FluxDbPolicy.COL_MEDIA_POSTER} TEXT,
                ${FluxDbPolicy.COL_MEDIA_BACKDROP} TEXT,
                ${FluxDbPolicy.COL_MEDIA_OVERVIEW} TEXT,
                ${FluxDbPolicy.COL_MEDIA_YEAR} TEXT,
                ${FluxDbPolicy.COL_MEDIA_KIND} TEXT,
                ${FluxDbPolicy.COL_MEDIA_UPDATED_AT} INTEGER,
                PRIMARY KEY (${FluxDbPolicy.COL_MEDIA_ID}, ${FluxDbPolicy.COL_MEDIA_SOURCE_KEY})
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ${FluxDbPolicy.TABLE_STREAM_CACHE} (
                ${FluxDbPolicy.COL_STREAM_URL_HASH} TEXT PRIMARY KEY,
                ${FluxDbPolicy.COL_STREAM_URL} TEXT,
                ${FluxDbPolicy.COL_STREAM_RESOLVED_JSON} TEXT,
                ${FluxDbPolicy.COL_STREAM_EXPIRES_AT} INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ${FluxDbPolicy.TABLE_EPISODE_GUIDE} (
                ${FluxDbPolicy.COL_EPISODE_SERIES_KEY} TEXT,
                ${FluxDbPolicy.COL_EPISODE_SEASON} INTEGER,
                ${FluxDbPolicy.COL_EPISODE_EPISODE} INTEGER,
                ${FluxDbPolicy.COL_EPISODE_TITLE} TEXT,
                ${FluxDbPolicy.COL_EPISODE_AIR_EPOCH_MS} INTEGER,
                PRIMARY KEY (
                    ${FluxDbPolicy.COL_EPISODE_SERIES_KEY},
                    ${FluxDbPolicy.COL_EPISODE_SEASON},
                    ${FluxDbPolicy.COL_EPISODE_EPISODE}
                )
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS ${FluxDbPolicy.INDEX_STREAM_EXPIRES_AT} " +
                "ON ${FluxDbPolicy.TABLE_STREAM_CACHE} (${FluxDbPolicy.COL_STREAM_EXPIRES_AT})",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS ${FluxDbPolicy.INDEX_EPISODE_SERIES_KEY} " +
                "ON ${FluxDbPolicy.TABLE_EPISODE_GUIDE} (${FluxDbPolicy.COL_EPISODE_SERIES_KEY})",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1: all tables are caches, so drop-and-recreate is acceptable.
        dropAllTables(db)
    }

    /**
     * Downgrades (older build opened over a newer database) get the same
     * drop-and-recreate treatment. Without this override the helper's
     * default `onDowngrade` throws, and every method's `runCatching`
     * would then swallow that forever, leaving the cache permanently
     * unusable until the user clears app data.
     */
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        dropAllTables(db)
    }

    private fun dropAllTables(db: SQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS ${FluxDbPolicy.TABLE_MEDIA_CACHE}")
        db.execSQL("DROP TABLE IF EXISTS ${FluxDbPolicy.TABLE_STREAM_CACHE}")
        db.execSQL("DROP TABLE IF EXISTS ${FluxDbPolicy.TABLE_EPISODE_GUIDE}")
        onCreate(db)
    }

    init {
        // WAL before the first open: readers no longer block the single
        // writer (and vice versa) under the default rollback journal. The
        // corruption-recovery path already deletes -wal/-shm sidecars.
        runCatching { setWriteAheadLoggingEnabled(true) }
        // Sweep expired stream-cache rows at open; otherwise they only ever
        // get deleted lazily on same-URL re-query and the table grows with
        // every distinct resolved URL for the app's lifetime.
        runCatching { clearExpiredStreamCache(System.currentTimeMillis()) }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        // Wait briefly for a contended writer instead of failing instantly
        // with SQLITE_BUSY (which every caller swallows as a cache miss).
        runCatching { db.execSQL("PRAGMA busy_timeout = 5000") }
    }

    private val appContext: Context = context.applicationContext

    /**
     * Set when a corruption delete+retry also failed; stops every later
     * call from re-attempting the delete (which would churn disk on each
     * cache access). Reset by a successful recovery retry, so a later,
     * separate corruption in the same process can still recover.
     * Guarded by the `@Synchronized` public methods.
     */
    private var corruptionRecoveryFailed = false

    /**
     * Runs [block] against the readable/writable database, returning null
     * on any failure (preserving the historical swallow-and-default
     * contract of every public method). If the failure looks like a
     * corrupt database file (see [FluxDbPolicy.isCorruptionError]) the
     * file is deleted and [block] is retried exactly once against a
     * freshly created database: previously a corrupt `flux.db` made
     * every call fail forever (swallowed), silently disabling the cache
     * until app data was cleared. All tables here are reconstructable
     * caches, so delete-and-recreate loses nothing durable. [block] must
     * be idempotent for the retry (all call sites are: upserts/replaces
     * and reads, and a failed [putEpisodes] transaction is rolled back by
     * its `finally` before the retry).
     */
    private inline fun <T> withDatabase(writable: Boolean, block: (SQLiteDatabase) -> T): T? {
        try {
            return block(if (writable) writableDatabase else readableDatabase)
        } catch (e: Exception) {
            if (corruptionRecoveryFailed ||
                !FluxDbPolicy.isCorruptionError(e.javaClass.name, e.message)
            ) {
                return null
            }
        }
        // Corruption recovery: close the poisoned handle, delete the file
        // (plus WAL/journal sidecars deleteDatabase may leave behind),
        // then retry once; the helper recreates the schema via onCreate.
        runCatching { close() }
        runCatching {
            appContext.deleteDatabase(FluxDbPolicy.DB_NAME)
            val dbPath = appContext.getDatabasePath(FluxDbPolicy.DB_NAME).path
            for (suffix in listOf("-journal", "-wal", "-shm")) {
                runCatching { File(dbPath + suffix).delete() }
            }
        }
        return try {
            val result = block(if (writable) writableDatabase else readableDatabase)
            corruptionRecoveryFailed = false
            result
        } catch (e: Exception) {
            corruptionRecoveryFailed = true
            null
        }
    }

    /** Inserts or replaces the cached row for [item] (`CONFLICT_REPLACE`). */
    @Synchronized
    fun upsertMedia(item: MediaItem, nowMs: Long = System.currentTimeMillis()) {
        if (item.id.isBlank()) return
        withDatabase(writable = true) { db ->
            val values = ContentValues().apply {
                put(FluxDbPolicy.COL_MEDIA_ID, item.id)
                put(FluxDbPolicy.COL_MEDIA_SOURCE_KEY, item.source.key)
                put(FluxDbPolicy.COL_MEDIA_TITLE, item.title)
                put(FluxDbPolicy.COL_MEDIA_POSTER, item.poster)
                put(FluxDbPolicy.COL_MEDIA_BACKDROP, item.backdrop)
                put(FluxDbPolicy.COL_MEDIA_OVERVIEW, item.overview)
                put(FluxDbPolicy.COL_MEDIA_YEAR, item.year)
                put(FluxDbPolicy.COL_MEDIA_KIND, item.kind.name)
                put(FluxDbPolicy.COL_MEDIA_UPDATED_AT, nowMs)
            }
            db.insertWithOnConflict(
                FluxDbPolicy.TABLE_MEDIA_CACHE,
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    /** Returns the cached item for ([id], [sourceKey]), or null if absent. */
    @Synchronized
    fun getMedia(id: String, sourceKey: String): MediaItem? {
        if (id.isBlank() || sourceKey.isBlank()) return null
        return withDatabase(writable = false) { db ->
            val columns = arrayOf(
                FluxDbPolicy.COL_MEDIA_ID,
                FluxDbPolicy.COL_MEDIA_SOURCE_KEY,
                FluxDbPolicy.COL_MEDIA_TITLE,
                FluxDbPolicy.COL_MEDIA_POSTER,
                FluxDbPolicy.COL_MEDIA_BACKDROP,
                FluxDbPolicy.COL_MEDIA_OVERVIEW,
                FluxDbPolicy.COL_MEDIA_YEAR,
                FluxDbPolicy.COL_MEDIA_KIND,
            )
            db.query(
                FluxDbPolicy.TABLE_MEDIA_CACHE,
                columns,
                "${FluxDbPolicy.COL_MEDIA_ID} = ? AND ${FluxDbPolicy.COL_MEDIA_SOURCE_KEY} = ?",
                arrayOf(id, sourceKey),
                null,
                null,
                null,
                "1",
            ).use { cursor ->
                if (!cursor.moveToFirst()) {
                    null
                } else {
                    fun text(column: String): String? =
                        cursor.getString(cursor.getColumnIndex(column))

                    MediaItem(
                        id = text(FluxDbPolicy.COL_MEDIA_ID)?.takeIf { it.isNotBlank() } ?: id,
                        title = text(FluxDbPolicy.COL_MEDIA_TITLE)
                            ?.takeIf { it.isNotBlank() } ?: "Untitled",
                        poster = text(FluxDbPolicy.COL_MEDIA_POSTER)
                            ?.takeIf { it.isNotBlank() },
                        source = SourceId.from(text(FluxDbPolicy.COL_MEDIA_SOURCE_KEY)),
                        year = text(FluxDbPolicy.COL_MEDIA_YEAR)
                            ?.takeIf { it.isNotBlank() },
                        kind = runCatching {
                            MediaKind.valueOf(
                                text(FluxDbPolicy.COL_MEDIA_KIND) ?: MediaKind.UNKNOWN.name,
                            )
                        }.getOrDefault(MediaKind.UNKNOWN),
                        backdrop = text(FluxDbPolicy.COL_MEDIA_BACKDROP)
                            ?.takeIf { it.isNotBlank() },
                        overview = text(FluxDbPolicy.COL_MEDIA_OVERVIEW)
                            ?.takeIf { it.isNotBlank() },
                    )
                }
            }
        }
    }

    /** Inserts or replaces a resolved-stream payload for [url] with a TTL. */
    @Synchronized
    fun putStreamCache(
        url: String,
        resolvedJson: String,
        ttlMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (url.isBlank()) return
        val trimmedUrl = url.trim()
        // Cap the TTL: a caller (or hostile future source) must not pin a
        // resolved URL in the cache indefinitely.
        val cappedTtl = if (ttlMs <= 0L) 0L else ttlMs.coerceAtMost(FluxDbPolicy.MAX_STREAM_CACHE_TTL_MS)
        val values = ContentValues().apply {
            put(FluxDbPolicy.COL_STREAM_URL_HASH, FluxDbPolicy.streamCacheKey(trimmedUrl))
            put(FluxDbPolicy.COL_STREAM_URL, trimmedUrl)
            put(FluxDbPolicy.COL_STREAM_RESOLVED_JSON, resolvedJson)
            put(FluxDbPolicy.COL_STREAM_EXPIRES_AT, FluxDbPolicy.cacheExpiryMs(nowMs, cappedTtl))
        }
        withDatabase(writable = true) { db ->
            db.insertWithOnConflict(
                FluxDbPolicy.TABLE_STREAM_CACHE,
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            // Bound the table: drop expired rows first, then trim past the
            // row cap keeping the newest entries.
            db.delete(
                FluxDbPolicy.TABLE_STREAM_CACHE,
                "${FluxDbPolicy.COL_STREAM_EXPIRES_AT} > 0 AND ${FluxDbPolicy.COL_STREAM_EXPIRES_AT} <= ?",
                arrayOf(nowMs.toString()),
            )
            val count = db.query(
                FluxDbPolicy.TABLE_STREAM_CACHE,
                arrayOf("COUNT(*)"),
                null, null, null, null, null,
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            if (count > FluxDbPolicy.MAX_STREAM_CACHE_ROWS) {
                val excess = count - FluxDbPolicy.MAX_STREAM_CACHE_ROWS
                db.delete(
                    FluxDbPolicy.TABLE_STREAM_CACHE,
                    "${FluxDbPolicy.COL_STREAM_URL_HASH} IN (" +
                        "SELECT ${FluxDbPolicy.COL_STREAM_URL_HASH} FROM ${FluxDbPolicy.TABLE_STREAM_CACHE} " +
                        "ORDER BY CASE WHEN ${FluxDbPolicy.COL_STREAM_EXPIRES_AT} <= 0 THEN 1 ELSE 0 END, ${FluxDbPolicy.COL_STREAM_EXPIRES_AT} ASC LIMIT $excess)",
                    null,
                )
            }
        }
    }

    /**
     * Returns the cached resolved-stream payload for [url], or null when it is
     * missing or expired per [FluxDbPolicy.isExpired]. Expired rows are
     * deleted lazily as a side effect of the lookup.
     */
    @Synchronized
    fun getStreamCache(url: String, nowMs: Long = System.currentTimeMillis()): String? {
        if (url.isBlank()) return null
        val hash = FluxDbPolicy.streamCacheKey(url)
        // Writable handle: an expired hit must be deletable in the same pass.
        return withDatabase(writable = true) { db ->
            var resolvedJson: String? = null
            var expiresAt = 0L
            var found = false
            db.query(
                FluxDbPolicy.TABLE_STREAM_CACHE,
                arrayOf(
                    FluxDbPolicy.COL_STREAM_RESOLVED_JSON,
                    FluxDbPolicy.COL_STREAM_EXPIRES_AT,
                ),
                "${FluxDbPolicy.COL_STREAM_URL_HASH} = ?",
                arrayOf(hash),
                null,
                null,
                null,
                "1",
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    found = true
                    expiresAt = cursor.getLong(
                        cursor.getColumnIndex(FluxDbPolicy.COL_STREAM_EXPIRES_AT),
                    )
                    resolvedJson = cursor.getString(
                        cursor.getColumnIndex(FluxDbPolicy.COL_STREAM_RESOLVED_JSON),
                    )
                }
            }
            when {
                !found -> null
                FluxDbPolicy.isExpired(expiresAt, nowMs) -> {
                    // Lazily delete the expired row (cursor already closed).
                    db.delete(
                        FluxDbPolicy.TABLE_STREAM_CACHE,
                        "${FluxDbPolicy.COL_STREAM_URL_HASH} = ?",
                        arrayOf(hash),
                    )
                    null
                }
                else -> resolvedJson
            }
        }
    }

    /**
     * Deletes every stream-cache row expired at [nowMs] (`expires_at > 0` and
     * `expires_at <= nowMs`; rows with no expiry are kept) and returns the
     * number of rows deleted.
     */
    @Synchronized
    fun clearExpiredStreamCache(nowMs: Long): Int = withDatabase(writable = true) { db ->
        db.delete(
            FluxDbPolicy.TABLE_STREAM_CACHE,
            "${FluxDbPolicy.COL_STREAM_EXPIRES_AT} > 0 AND ${FluxDbPolicy.COL_STREAM_EXPIRES_AT} <= ?",
            arrayOf(nowMs.toString()),
        )
    } ?: 0

    /**
     * Replaces the cached guide for [seriesKey] with [episodes] in one
     * transaction: existing rows for the series are deleted first, then
     * the new rows are inserted (`CONFLICT_REPLACE` within the batch).
     * Replace-set (not merge) semantics: callers pass the full current
     * guide, so episodes removed/renumbered upstream cannot linger as
     * ghost rows in [getEpisodes]. An empty [episodes] list is a no-op
     * (it never wipes a previously cached guide).
     */
    @Synchronized
    fun putEpisodes(seriesKey: String, episodes: List<EpisodeGuideRow>) {
        if (seriesKey.isBlank() || episodes.isEmpty()) return
        // Cap a single guide: one automatic 30-episode-per-season multi-season
        // dump is far under this; a hostile 100k-list must not flood the DB.
        val capped = episodes.take(FluxDbPolicy.MAX_EPISODES_PER_SERIES)
        withDatabase(writable = true) { db ->
            db.beginTransaction()
            try {
                db.delete(
                    FluxDbPolicy.TABLE_EPISODE_GUIDE,
                    "${FluxDbPolicy.COL_EPISODE_SERIES_KEY} = ?",
                    arrayOf(seriesKey),
                )
                capped.forEach { episode ->
                    val values = ContentValues().apply {
                        put(FluxDbPolicy.COL_EPISODE_SERIES_KEY, seriesKey)
                        put(FluxDbPolicy.COL_EPISODE_SEASON, episode.season)
                        put(FluxDbPolicy.COL_EPISODE_EPISODE, episode.episode)
                        put(FluxDbPolicy.COL_EPISODE_TITLE, episode.title?.take(512))
                        put(FluxDbPolicy.COL_EPISODE_AIR_EPOCH_MS, episode.airEpochMs)
                    }
                    db.insertWithOnConflict(
                        FluxDbPolicy.TABLE_EPISODE_GUIDE,
                        null,
                        values,
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /** Returns cached episodes for [seriesKey], sorted by season then episode. */
    @Synchronized
    fun getEpisodes(seriesKey: String): List<EpisodeGuideRow> {
        if (seriesKey.isBlank()) return emptyList()
        return withDatabase(writable = false) { db ->
            val rows = mutableListOf<EpisodeGuideRow>()
            db.query(
                FluxDbPolicy.TABLE_EPISODE_GUIDE,
                arrayOf(
                    FluxDbPolicy.COL_EPISODE_SEASON,
                    FluxDbPolicy.COL_EPISODE_EPISODE,
                    FluxDbPolicy.COL_EPISODE_TITLE,
                    FluxDbPolicy.COL_EPISODE_AIR_EPOCH_MS,
                ),
                "${FluxDbPolicy.COL_EPISODE_SERIES_KEY} = ?",
                arrayOf(seriesKey),
                null,
                null,
                "${FluxDbPolicy.COL_EPISODE_SEASON} ASC, ${FluxDbPolicy.COL_EPISODE_EPISODE} ASC",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    rows += EpisodeGuideRow(
                        season = cursor.getInt(
                            cursor.getColumnIndex(FluxDbPolicy.COL_EPISODE_SEASON),
                        ),
                        episode = cursor.getInt(
                            cursor.getColumnIndex(FluxDbPolicy.COL_EPISODE_EPISODE),
                        ),
                        title = cursor.getString(
                            cursor.getColumnIndex(FluxDbPolicy.COL_EPISODE_TITLE),
                        ),
                        airEpochMs = cursor.getLong(
                            cursor.getColumnIndex(FluxDbPolicy.COL_EPISODE_AIR_EPOCH_MS),
                        ),
                    )
                }
            }
            rows.toList()
        } ?: emptyList()
    }

    /** Deletes every row from all three cache tables. */
    @Synchronized
    fun clearAllCaches() {
        withDatabase(writable = true) { db ->
            db.beginTransaction()
            try {
                db.delete(FluxDbPolicy.TABLE_MEDIA_CACHE, null, null)
                db.delete(FluxDbPolicy.TABLE_STREAM_CACHE, null, null)
                db.delete(FluxDbPolicy.TABLE_EPISODE_GUIDE, null, null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
