package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Display projection only: never feed gap markers back into totals, rankings or exports. */
object CalendarTrend {
    data class Point(val month: YearMonth, val bucket: MonthlyBucket?, val hasArchiveRows: Boolean)

    private fun month(ms: Long, zone: ZoneId) = YearMonth.from(Instant.ofEpochMilli(ms).atZone(zone))

    // One pass per archive emission, independent of duration/media/track filters.
    fun index(rows: List<NormalizedPlaybackRecord>, zone: ZoneId): Map<YearMonth, LongRange> {
        val edges = mutableMapOf<YearMonth, LongRange>()
        for (row in rows) {
            val ms = row.playedAtEpochMs
            val key = month(ms, zone)
            val old = edges[key]
            if (old == null || ms !in old) {
                edges[key] = if (old == null) ms..ms else minOf(ms, old.first)..maxOf(ms, old.last)
            }
        }
        return edges
    }

    // A real endpoint lies within each observed month for supported archive-ending or year
    // periods. For a narrower arbitrary period, uncertainty is safer than inventing zeros.
    fun inScope(edges: Map<YearMonth, LongRange>, filter: AnalyticsFilter): Set<YearMonth> {
        val range = (filter.startEpochMs ?: Long.MIN_VALUE)..(filter.endEpochMs ?: Long.MAX_VALUE)
        return edges.filterValues { it.first in range || it.last in range }.keys
    }

    fun project(
        buckets: List<MonthlyBucket>,
        filter: AnalyticsFilter,
        archiveStart: Long?,
        archiveEnd: Long?,
        archiveMonths: Set<YearMonth>,
        latestOnly: Boolean = false
    ): List<Point> {
        val start = filter.startEpochMs?.takeUnless { it == Long.MIN_VALUE } ?: archiveStart ?: return emptyList()
        val end = filter.endEpochMs?.takeUnless { it == Long.MAX_VALUE } ?: archiveEnd ?: return emptyList()
        if (start > end) return emptyList()
        // Existing filter is closed. Exact midnight belongs to the new month.
        val first = filter.calendarRange?.first?.let(YearMonth::from) ?: month(start, filter.zoneId)
        val last = filter.calendarRange?.last?.let(YearMonth::from) ?: month(end, filter.zoneId)
        val byMonth = buckets.associateBy { YearMonth.of(it.year, it.month) }
        val tail = maxOf(first, last.minusMonths(11))
        val compact = !latestOnly && ChronoUnit.MONTHS.between(first, last) > 1200
        val begin = if (latestOnly || compact) tail else first
        return buildList {
            if (compact) byMonth.keys.filter { it >= first && it < tail }.sorted().forEach {
                add(Point(it, byMonth[it], true))
            }
            var cursor = begin
            while (cursor <= last) {
                val bucket = byMonth[cursor]
                add(Point(cursor, bucket, bucket != null || cursor in archiveMonths))
                cursor = cursor.plusMonths(1)
            }
        }
    }
}
