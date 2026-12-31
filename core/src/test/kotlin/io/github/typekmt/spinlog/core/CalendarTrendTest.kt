package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.CalendarTrend
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class CalendarTrendTest {
    private val jst = ZoneId.of("Asia/Tokyo")
    private val all = AnalyticsFilter(minMsPlayed = 0L, zoneId = jst)
    private fun at(s: String) = Instant.parse(s).toEpochMilli()
    private val midnight = at("2025-12-31T15:00:00Z")
    private fun row(t: Long, ms: Long) = NormalizedPlaybackRecord(
        "fixture-$t", t, ms, MediaType.TRACK, "A", "B", "C", null,
        null, null, null, null, null, null, "synthetic", DeviceFamily.ANDROID,
        null, null, null, false, false, false, false
    )
    private fun axis(rows: List<NormalizedPlaybackRecord>, f: AnalyticsFilter = all, tail: Boolean = false) =
        CalendarTrend.project(
            SpinLogAnalytics.monthlyTrends(rows, f), f,
            rows.minOfOrNull { it.playedAtEpochMs }, rows.maxOfOrNull { it.playedAtEpochMs },
            CalendarTrend.inScope(CalendarTrend.index(rows, f.zoneId), f), tail
        )

    @Test fun inclusiveEndKeepsNewYearAndExcludesFollowingMillis() {
        val rows = listOf(row(midnight - 1, 1), row(midnight, 2), row(midnight + 1, 99))
        val result = axis(rows, all.copy(startEpochMs = midnight - 1, endEpochMs = midnight))
        assertEquals(listOf("2025-12", "2026-01"), result.map { it.month.toString() })
        assertEquals(listOf(1L, 2L), result.map { it.bucket?.totalMsPlayed })
    }

    @Test fun oneMillisecondIsOneMonth() {
        val one = axis(listOf(row(midnight, 4)), all.copy(startEpochMs = midnight, endEpochMs = midnight)).single()
        assertEquals(YearMonth.of(2026, 1), one.month)
        assertEquals(4L, one.bucket?.totalMsPlayed)
    }

    @Test fun leapDayChangesMonthInTokyoNotUtc() {
        val mar = at("2024-02-29T15:00:00Z")
        val rows = listOf(row(mar - 1, 10), row(mar, 90))
        assertEquals(listOf(2, 3), axis(rows).map { it.month.monthValue })
        assertEquals(100L, axis(rows, all.copy(zoneId = ZoneOffset.UTC)).single().bucket?.totalMsPlayed)
    }

    @Test fun gapIsUnknownWhileZeroDurationIsARecord() {
        val points = axis(listOf(row(at("2025-11-15T00:00:00Z"), 1), row(midnight, 0)))
        assertEquals(3, points.size)
        assertFalse(points[1].hasArchiveRows)
        assertNull(points[1].bucket)
        assertEquals(1, points.last().bucket?.playCount)
        assertEquals(0L, points.last().bucket?.totalMsPlayed)
    }

    @Test fun partialMonthWithoutInRangeEvidenceIsNotKnownZero() {
        val points = axis(listOf(row(midnight - 2, 1), row(midnight, 2)),
            all.copy(startEpochMs = midnight - 1, endEpochMs = midnight, minMsPlayed = 30_000))
        assertFalse(points.first().hasArchiveRows)
        assertTrue(points.last().hasArchiveRows)
        assertTrue(points.all { it.bucket == null })
    }

    @Test fun filteredTailStaysAnchoredToArchiveNotLatestMatch() {
        val rows = listOf(row(at("2021-01-01T00:00:00Z"), 50_000), row(midnight, 10))
        val points = axis(rows, all.copy(minMsPlayed = 30_000), tail = true)
        assertEquals(12, points.size)
        assertEquals(YearMonth.of(2025, 2), points.first().month)
        assertEquals(YearMonth.of(2026, 1), points.last().month)
        assertTrue(points.last().hasArchiveRows)
        assertTrue(points.all { it.bucket == null })
    }

    @Test fun selectedYearKeepsTrailingUnknownMonths() {
        val (start, end) = SpinLogAnalytics.resolvePeriodBounds(PeriodSelection.SpecificYear(2026), midnight, jst)
        val points = axis(listOf(row(midnight, 1)), all.copy(startEpochMs = start, endEpochMs = end))
        assertEquals(12, points.size)
        assertEquals(12, points.last().month.monthValue)
        assertFalse(points.last().hasArchiveRows)
    }

    @Test fun unboundedEndsNeverWrapOrGuessToday() {
        val bounds = all.copy(endEpochMs = Long.MAX_VALUE)
        assertTrue(axis(emptyList(), bounds).isEmpty())
        assertEquals(1, axis(listOf(row(midnight, 4)), bounds).size)
        assertTrue(axis(emptyList(), all.copy(startEpochMs = 7, endEpochMs = 6)).isEmpty())
    }

    @Test fun dashboardTotalsAndRankingsStayUnmodified() {
        val rows = listOf(row(midnight, 10), row(at("2025-11-01T00:00:00Z"), 90).copy(trackName = "D"))
        val report = SpinLogAnalytics.computeDashboard(rows, all)
        val points = CalendarTrend.project(report.monthlyTrends, report.effectiveFilter,
            report.archiveEarliestEpochMs, report.archiveLatestEpochMs, emptySet())
        assertEquals(report.summary.totalMsPlayed, points.sumOf { it.bucket?.totalMsPlayed ?: 0L })
        assertEquals(report.summary.totalPlays, points.sumOf { it.bucket?.playCount ?: 0 })
        assertEquals(listOf("D", "A"), report.topTracks.map { it.title })
        assertEquals(report, SpinLogAnalytics.computeDashboard(rows, all))
    }
}
