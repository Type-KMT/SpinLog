package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class CalendarRangeCompareTest {
    private val tokyo = AnalyticsFilter(zoneId = ZoneId.of("Asia/Tokyo"))
    private fun day(date: String) = CalendarRangeCompare.parse(date, date)!!
    private fun row(at: String, ms: Long = 40_000, type: MediaType = MediaType.TRACK) =
        NormalizedPlaybackRecord(
            at, Instant.parse(at).toEpochMilli(), ms, type,
            "曲", "歌手", "盤", null, null, null, null, null, null, null,
            "synthetic", DeviceFamily.ANDROID, null, null, null, null, null, null, null
        )

    @Test fun acceptsLeapDayAndRejectsImpossibleOrReversedRanges() {
        assertEquals(LocalDate.of(2024, 2, 29), day("2024-02-29").start)
        for ((start, end) in listOf(
            "2023-02-29" to "2023-03-01", "2024-02-29" to "2024-02-28",
            "2024/02/29" to "2024-03-01", "0000-02-20" to "2024-03-01",
            "2024-2-29" to "2024-03-01", " 2024-02-29" to "2024-03-01"
        )) assertNull(CalendarRangeCompare.parse(start, end))
    }

    @Test fun closedCalendarDatesIncludeLastMillisecondAndDoNotDoubleCountMidnight() = runBlocking {
        val rows = listOf(
            row("2024-02-28T14:59:59.999Z"), row("2024-02-28T15:00:00Z", 30_000),
            row("2024-02-29T14:59:59.999Z", 30_001), row("2024-02-29T15:00:00Z", 30_002),
            row("2024-03-01T15:00:00Z")
        )
        val result = CalendarRangeCompare.measure(
            rows, tokyo, CalendarRangeCompare.Request(day("2024-02-29"),day("2024-03-01"))
        )
        assertEquals(CalendarRangeCompare.Reading(2, 2, 60_001), result.a)
        assertEquals(CalendarRangeCompare.Reading(1, 1, 30_002), result.b)
        assertEquals(CalendarRangeCompare.Difference(-1, -29_999), result.difference)
    }

    @Test fun noImportedEvidenceNeverBecomesAZeroDifference() = runBlocking {
        val result = CalendarRangeCompare.measure(
            listOf(row("2024-01-01T00:00:00Z", 100)), tokyo,
            CalendarRangeCompare.Request(day("2024-01-01"),day("2024-01-02"))
        )
        assertEquals(CalendarRangeCompare.Reading(1, 0, 0), result.a)
        assertEquals(CalendarRangeCompare.Reading(0, 0, 0), result.b)
        assertNull(result.difference)
    }

    @Test fun independentOverlappingWindowsUseSameMediaRulesAsDashboard() = runBlocking {
        val window = CalendarRangeCompare.parse("2024-01-01", "2024-01-02")!!
        val rows = MediaType.entries.map { row("2024-01-01T00:00:00Z", 190_000, it) }
        val oldDate = tokyo.copy(startEpochMs = Long.MAX_VALUE, endEpochMs = Long.MAX_VALUE)
        val result = CalendarRangeCompare.measure(rows, oldDate, CalendarRangeCompare.Request(window, window))
        val expected = SpinLogAnalytics.computeSummary(rows, tokyo)
        assertEquals(expected.totalPlays, result.a.plays)
        assertEquals(expected.totalMsPlayed, result.a.durationMs)
        assertEquals(result.a, result.b)
        assertEquals(CalendarRangeCompare.Difference(0, 0), result.difference)
    }

    @Test fun springForwardLocalDayHasNoInventedHour() = runBlocking {
        val rows = listOf(
            row("2024-03-10T04:59:59.999Z"),
            row("2024-03-10T05:00:00Z"),
            row("2024-03-11T03:59:59.999Z"),
            row("2024-03-11T04:00:00Z")
        )
        val result = CalendarRangeCompare.measure(
            rows, tokyo.copy(zoneId = ZoneId.of("America/New_York")),
            CalendarRangeCompare.Request(day("2024-03-10"), day("2024-03-11"))
        )
        assertEquals(2, result.a.plays)
        assertEquals(1, result.b.plays)
    }

    @Test fun midnightRollbackCanReturnToThePreviousLocalDate() = runBlocking {
        val rows = listOf(
            row("2009-11-01T03:00:00Z", 40_000), // 00:00, before rollback
            row("2009-11-01T03:30:00Z", 50_000), // 23:30 on Oct 31, after rollback
            row("2009-11-01T04:00:00Z", 60_000)  // 00:00 again
        )
        val zone = ZoneId.of("America/Goose_Bay")
        val q = CalendarRangeCompare.Request(day("2009-10-31"), day("2009-11-01"))
        val result = CalendarRangeCompare.measure(rows, tokyo.copy(zoneId = zone), q)
        assertEquals(CalendarRangeCompare.Reading(1, 1, 50_000), result.a)
        assertEquals(CalendarRangeCompare.Reading(2, 2, 100_000), result.b)
    }

    @Test fun cancellationAnd32BitBoundaryAreNotSilentPartialResults() = runBlocking {
        val d = day("2024-01-01")
        val q = CalendarRangeCompare.Request(d, d)
        val large = row("2024-01-01T00:00:00Z", Int.MAX_VALUE.toLong())
        assertEquals(2L * Int.MAX_VALUE, CalendarRangeCompare.measure(listOf(large, large), tokyo, q).a.durationMs)
        val cancelled = Job().apply { cancel() }
        try {
            withContext(cancelled) { CalendarRangeCompare.measure(listOf(large), tokyo, q) }
            fail("Expected cancellation, not a partial report")
        } catch (_: CancellationException) { /* cancellation is not converted to a result */ }
    }
}
