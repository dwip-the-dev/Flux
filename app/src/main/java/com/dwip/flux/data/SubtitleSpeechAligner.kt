package com.dwip.flux.data

import kotlin.math.abs
import kotlin.math.min

/**
 * Pure (no Android, unit-testable) robust consensus over per-window offset estimates.
 *
 * AutoSubSyncEngine estimates a best offset independently for each decoded audio
 * window; individual windows can lock onto music/silence/repeated dialogue and be
 * wildly wrong. [consensusOffset] reduces those estimates to one trustworthy offset:
 *
 * 1. Non-finite values (NaN, +/-Infinity) are dropped.
 * 2. If nothing finite remains, returns null.
 * 3. Computes the median of the finite offsets (odd count: middle value; even count:
 *    mean of the two middle values).
 * 4. Inliers are offsets within [INLIER_TOLERANCE_SEC] (1.5s) of that median.
 * 5. Returns the median of the inliers when `inliers.size >= min(minWindows, size)`.
 *    When fewer than 3 windows are available in total, even a weak median is better
 *    than nothing, so the overall median is returned instead (covers single/double-
 *    element lists). Otherwise — 3+ windows that cannot agree within 1.5s of their
 *    median — returns null so the caller falls back to its pooled/global estimate.
 */
object SubtitleSpeechAligner {

    /** Max distance from the median (seconds) for a window offset to count as an inlier. */
    const val INLIER_TOLERANCE_SEC = 1.5

    fun consensusOffset(windowOffsetsSec: List<Double>, minWindows: Int = 3): Double? {
        val finite = windowOffsetsSec.filter { it.isFinite() }
        if (finite.isEmpty()) return null

        val sorted = finite.sorted()
        val median = medianOfSorted(sorted)
        val inliers = sorted.filter { abs(it - median) <= INLIER_TOLERANCE_SEC }

        val required = min(minWindows.coerceAtLeast(1), finite.size)
        return when {
            inliers.size >= required -> medianOfSorted(inliers.sorted())
            finite.size < 3 -> median
            else -> null
        }
    }

    /** Median of a non-empty, already-sorted list. */
    private fun medianOfSorted(sorted: List<Double>): Double {
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            // Halve before adding so extreme finite offsets cannot overflow
            // to Infinity (contract: result is always finite when non-null).
            sorted[mid - 1] / 2.0 + sorted[mid] / 2.0
        }
    }
}
