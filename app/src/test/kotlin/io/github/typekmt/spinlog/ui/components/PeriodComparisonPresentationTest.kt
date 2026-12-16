package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.analytics.MonthComparison
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

class PeriodComparisonPresentationTest {
    private val filter = AnalyticsFilter(minMsPlayed = 0, zoneId = ZoneId.of("Asia/Tokyo"))
    private val boundary = Instant.parse("2025-12-31T15:00:00Z").toEpochMilli()

    @Test fun calendarBarsPreserveTheInclusiveLimitsAndLabelSubsecondDifferences() {
        val entries = calendarTrendEntries(
            listOf(MonthlyBucket(2025, 12, 1, 10), MonthlyBucket(2026, 1, 2, 9)),
            filter, boundary - 1, boundary, emptySet()
        )
        val a = entries.first().comparisonReading(filter)!!
        val b = entries.last().comparisonReading(filter)!!
        assertTrue(a.comparisonDetail(filter).contains("31日 23:59:59.999 +09:00"))
        assertTrue(b.comparisonDetail(filter).contains("1日 00:00:00.000 +09:00"))
        assertEquals("A面と比べたB面\n0.001秒短い ・ 1回多い", MonthComparison.difference(a, b)!!.comparisonLabel())
        assertEquals("A面と比べたB面\n0.001秒長い ・ 1回少ない", MonthComparison.difference(b, a)!!.comparisonLabel())
    }

    @Test fun noRecordMissingAndSubMillisecondMeanAreNotConfused() {
        val entries = calendarTrendEntries(
            listOf(MonthlyBucket(2026, 1, 2, 1)), filter,
            Instant.parse("2025-11-15T00:00:00Z").toEpochMilli(), boundary,
            setOf(YearMonth.of(2025, 11))
        )
        assertTrue(entries[0].comparisonReading(filter)!!.comparisonDetail(filter).contains("対象なし"))
        assertNull(entries[1].comparisonReading(filter))
        assertTrue(entries[2].comparisonReading(filter)!!.comparisonDetail(filter).contains("1ミリ秒未満"))
    }

    @Test fun latestTwelveDisplayDoesNotChangeMetricValuesOrInventYearlyEvidence() {
        fun make(latestOnly: Boolean) = calendarTrendEntries(
            listOf(MonthlyBucket(2026, 1, 1, 0)), filter,
            Instant.parse("2022-01-01T00:00:00Z").toEpochMilli(), boundary, emptySet(), latestOnly
        )
        val all = make(false)
        val tail = make(true)
        assertTrue(all.size > 12)
        assertEquals(12, tail.size)
        assertEquals(all.last().comparisonReading(filter), tail.last().comparisonReading(filter))
        assertTrue(tail.last().comparisonReading(filter)!!.comparisonDetail(filter).contains("1回平均：0秒"))
        assertNull(TrendBarEntry("2026", "2026年", 1, 10).comparisonReading(filter))
    }

    @Test fun equalMetricsAreReadAsTiesAndLargeCountsAreNotAbbreviated() {
        assertEquals("A面と比べたB面\n時間は同じ ・ 回数は同じ", MonthComparison.Difference(0, 0).comparisonLabel())
        assertTrue(MonthComparison.Difference(1_000_000, 3_600_999).comparisonLabel().endsWith("1時間0分0.999秒長い ・ 1,000,000回多い"))
    }
}
