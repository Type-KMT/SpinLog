package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.CalendarTrend
import io.github.typekmt.spinlog.core.analytics.MonthComparison
import io.github.typekmt.spinlog.core.analytics.MonthComparison.difference
import io.github.typekmt.spinlog.core.analytics.MonthComparison.read
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import org.junit.Assert.*
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

class MonthComparisonTest {
    private val tokyo = AnalyticsFilter(zoneId = ZoneId.of("Asia/Tokyo"))
    private val dec = YearMonth.of(2025, 12)
    private val jan = YearMonth.of(2026, 1)
    private val boundary = Instant.parse("2025-12-31T15:00:00Z").toEpochMilli()
    private fun point(month: YearMonth, plays: Int = 2, ms: Long = 61_001L) =
        CalendarTrend.Point(month, MonthlyBucket(month.year, month.monthValue, plays, ms), true)
    private fun observe(point: CalendarTrend.Point, filter: AnalyticsFilter = tokyo) =
        read(point, filter, Long.MIN_VALUE, Long.MAX_VALUE)

    @Test fun positiveAndNegativeDifferencesRespectSelectionOrderNotChronology() {
        val a = observe(point(jan, 4, 70_001L))
        val b = observe(point(dec, 5, 70_000L))
        assertEquals(MonthComparison.Difference(1, -1L), difference(a, b))
        assertEquals(MonthComparison.Difference(-1, 1L), difference(b, a))
    }

    @Test fun equalMetricsAreExactTiesAndMeanUsesWholeMilliseconds() {
        val a = observe(point(dec))!!
        assertEquals(30_500L, a.meanMs)
        assertEquals(MonthComparison.Difference(0, 0L), difference(a, observe(point(jan))))
    }

    @Test fun filteredZeroAndZeroDurationHaveDifferentDenominators() {
        val filtered = observe(CalendarTrend.Point(dec, null, true))!!
        val zero = observe(point(jan, 1, 0L))!!
        assertNull(filtered.meanMs)
        assertEquals(0L, zero.meanMs)
        assertEquals(MonthComparison.Difference(1, 0L), difference(filtered, zero))
    }

    @Test fun missingEvidenceSuppressesBothDeltas() {
        val unknown = observe(CalendarTrend.Point(dec, null, false))
        val b = observe(point(jan))
        assertNull(unknown)
        assertNull(difference(unknown, b))
        assertNull(difference(b, unknown))
        assertNull(read(point(dec), tokyo, null, boundary))
        assertNull(read(point(dec), tokyo, boundary - 1, null))
    }

    @Test fun clippedFirstAndFinalMillisecondsAreNotDropped() {
        val selection = tokyo.copy(startEpochMs = boundary - 1, endEpochMs = boundary)
        val a = observe(point(dec), selection)!!
        val b = observe(point(jan), selection)!!
        assertEquals(Instant.ofEpochMilli(boundary - 1), a.start)
        assertEquals(a.start, a.endInclusive)
        assertEquals(Instant.ofEpochMilli(boundary), b.start)
        assertEquals(b.start, b.endInclusive)
        assertTrue(a.clipped && b.clipped)
    }

    @Test fun importedBoundsCanBeNarrowerThanTheFilter() {
        val selection = tokyo.copy(startEpochMs = boundary, endEpochMs = boundary + 100)
        val b = read(point(jan), selection, boundary + 2, boundary + 80)!!
        assertEquals(2, b.start.toEpochMilli() - boundary)
        assertEquals(80, b.endInclusive.toEpochMilli() - boundary)
        assertTrue(b.clipped)
        assertNull(observe(point(dec), selection))
    }

    @Test fun leapFebruaryAndSpringClockChangeUseLocalCalendar() {
        val ny = tokyo.copy(zoneId = ZoneId.of("America/New_York"))
        val feb = observe(point(YearMonth.of(2024, 2)), ny)!!
        val mar = observe(point(YearMonth.of(2024, 3)), ny)!!
        assertFalse(feb.clipped || mar.clipped)
        assertEquals(feb.endInclusive.plusMillis(1), mar.start)
        assertEquals(Duration.ofDays(29), Duration.between(feb.start, mar.start))
        assertEquals(Duration.ofHours(31 * 24 - 1L), Duration.between(mar.start, mar.endInclusive.plusMillis(1)))
    }

    @Test fun inconsistentOrInvalidInputsNeverProduceAComparison() {
        assertNull(observe(point(dec).copy(month = jan)))
        assertNull(observe(point(dec, -1)))
        assertNull(observe(point(dec, 0, 3)))
        assertNull(observe(point(dec, 1, -1)))
        assertNull(read(point(jan), tokyo, boundary + 1, boundary))
        assertNull(observe(point(jan), tokyo.copy(startEpochMs = boundary + 1, endEpochMs = boundary)))
    }
}
