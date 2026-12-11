package com.dwip.flux.data

import org.json.JSONObject
import kotlin.random.Random

/**
 * One host broadcast for a watch party: where the host is in [mediaKey]
 * at [hostEpochMs] (host wall clock), and whether/how fast they play.
 */
data class PartySyncPayload(
    val partyCode: String,
    val mediaKey: String,
    val positionMs: Long,
    val playing: Boolean,
    val rate: Float,
    val hostEpochMs: Long,
)

/**
 * Pure watch-party synchronisation maths: party codes, payload
 * (de)serialisation, drift measurement and correction decisions.
 * No clock, network or player access lives here; callers supply epochs.
 */
object WatchPartySync {

    /** What a guest should do about a measured drift. */
    enum class DriftAction { NONE, RATE_ADJUST, SEEK }

    // Unambiguous when read aloud / typed: no 0/O or 1/I look-alikes.
    private const val PARTY_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val PARTY_CODE_LENGTH = 6

    /** A fresh 6-character party code drawn from [random]. */
    fun generatePartyCode(random: Random): String = buildString(PARTY_CODE_LENGTH) {
        repeat(PARTY_CODE_LENGTH) {
            append(PARTY_CODE_ALPHABET[random.nextInt(PARTY_CODE_ALPHABET.length)])
        }
    }

    /** Serialises [p] to a JSON string (keys match the data-class fields). */
    fun encode(p: PartySyncPayload): String = JSONObject().apply {
        put("partyCode", p.partyCode)
        put("mediaKey", p.mediaKey)
        put("positionMs", p.positionMs)
        put("playing", p.playing)
        put("rate", p.rate.toDouble())
        put("hostEpochMs", p.hostEpochMs)
    }.toString()

    /**
     * Parses a payload produced by [encode]. Returns null for null/blank
     * input, malformed JSON, or a payload missing a party code or media
     * key. Other missing fields default: position/epoch 0, paused, rate 1.
     */
    fun decode(json: String?): PartySyncPayload? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            val partyCode = obj.optString("partyCode", "").trim()
            val mediaKey = obj.optString("mediaKey", "").trim()
            if (partyCode.isEmpty() || mediaKey.isEmpty()) {
                null
            } else {
                val rawRate = obj.optDouble("rate", 1.0)
                PartySyncPayload(
                    partyCode = partyCode,
                    mediaKey = mediaKey,
                    positionMs = obj.optLong("positionMs", 0L),
                    playing = obj.optBoolean("playing", false),
                    rate = if (rawRate.isFinite()) rawRate.toFloat() else 1f,
                    hostEpochMs = obj.optLong("hostEpochMs", 0L),
                )
            }
        }.getOrNull()
    }

    /**
     * Signed drift in milliseconds: the host's expected position when the
     * payload was received, minus the guest's local position. Positive
     * means the guest is behind the host.
     *
     * expected = payload.positionMs
     *          + (payload.playing
     *             ? (localReceiveEpochMs - payload.hostEpochMs) * payload.rate
     *             : 0)
     * drift = expected - localPositionMs
     */
    fun driftMs(localPositionMs: Long, payload: PartySyncPayload, localReceiveEpochMs: Long): Long {
        val advanceMs = if (payload.playing) {
            val elapsedMs = localReceiveEpochMs - payload.hostEpochMs
            (elapsedMs.toDouble() * payload.rate.toDouble()).toLong()
        } else {
            0L
        }
        return payload.positionMs + advanceMs - localPositionMs
    }

    /**
     * Correction policy for a drift: within ±1.5s do nothing; while
     * playing and within ±10s nudge the rate; anything else seeks.
     * A paused drift beyond ±1.5s always seeks (rate nudges are useless
     * when nothing is advancing).
     */
    fun decideDrift(driftMs: Long, playing: Boolean): DriftAction = when {
        driftMs in -1_500L..1_500L -> DriftAction.NONE
        playing && driftMs in -10_000L..10_000L -> DriftAction.RATE_ADJUST
        else -> DriftAction.SEEK
    }

    /**
     * Playback rate that closes [driftMs] gradually:
     *
     *     adjustment = clamp(driftMs / 100_000f, -0.08f, +0.08f)
     *     rate       = clamp(baseRate + adjustment, 0.5f, 2f)
     *
     * Positive drift (guest behind) speeds up, negative slows down, by at
     * most 0.08 either way, and the resulting total rate stays in
     * [0.5, 2]. A non-finite [baseRate] falls back to 1f.
     */
    fun suggestedRate(driftMs: Long, baseRate: Float = 1f): Float {
        val safeBase = if (baseRate.isFinite()) baseRate else 1f
        val adjustment = (driftMs.toFloat() / 100_000f).coerceIn(-0.08f, 0.08f)
        return (safeBase + adjustment).coerceIn(0.5f, 2f)
    }
}

/** Top-level alias for [WatchPartySync.DriftAction]. */
typealias DriftAction = WatchPartySync.DriftAction
