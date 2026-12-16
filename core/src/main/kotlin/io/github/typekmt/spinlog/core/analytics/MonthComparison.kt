package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import java.time.Instant

/** A comparison reads two projected chart points, never the raw archive or the chart's bar height. */
object MonthComparison {
    data class Reading(
        val start: Instant,
        val endInclusive: Instant,
        val clipped: Boolean,
        val plays: Int,
        val durationMs: Long
    ) {
        // Includes qualifying zero-duration plays. No denominator means no average.
        val meanMs: Long? get() = if (plays > 0) durationMs / plays else null
    }

    data class Difference(val plays: Int, val durationMs: Long)

    /**
     * Archive endpoints bound what was imported; they do not imply a fully observed interval.
     * Clip in instant space to preserve a one-millisecond month at a closed endpoint, including
     * DST transitions. An unknown point is not an observed, filtered-out zero.
     */
    fun read(
        point: CalendarTrend.Point,
        filter: AnalyticsFilter,
        archiveStart: Long?,
        archiveEnd: Long?
    ): Reading? {
        if (!point.hasArchiveRows || archiveStart == null || archiveEnd == null) return null
        val month = point.month
        val first = month.atDay(1).atStartOfDay(filter.zoneId).toInstant()
        val last = month.plusMonths(1).atDay(1).atStartOfDay(filter.zoneId).toInstant().minusMillis(1)
        val start = maxOf(first, Instant.ofEpochMilli(maxOf(archiveStart, filter.startEpochMs ?: Long.MIN_VALUE)))
        val end = minOf(last, Instant.ofEpochMilli(minOf(archiveEnd, filter.endEpochMs ?: Long.MAX_VALUE)))
        if (start > end) return null
        val bucket = point.bucket
        if (bucket != null && (month.year != bucket.year || month.monthValue != bucket.month)) return null
        val plays = bucket?.playCount ?: 0
        val ms = bucket?.totalMsPlayed ?: 0L
        if (plays < 0 || ms < 0 || (plays == 0 && ms != 0L)) return null
        return Reading(start, end, start != first || end != last, plays, ms)
    }

    /** Always B minus A. No percentage, extrapolation or implicit normalisation by month length. */
    fun difference(a: Reading?, b: Reading?): Difference? =
        if (a == null || b == null) null else Difference(b.plays - a.plays, b.durationMs - a.durationMs)
}
