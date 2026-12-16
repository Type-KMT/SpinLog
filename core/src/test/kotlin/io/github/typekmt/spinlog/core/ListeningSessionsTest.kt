package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.ListeningSessions
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ListeningSessionsTest {
    private fun row(time: Long, key: String?, duration: Long = 40_000, media: MediaType = MediaType.TRACK) =
        NormalizedPlaybackRecord("$time-$key", time, duration, media, "架空曲", "架空名", null,
            key, null, null, null, null, null, null, "synth", DeviceFamily.ANDROID,
            null, null, null, null, null, null, null)
    private val trackA = "spotify:track:syntheticA"
    private val trackB = "spotify:track:syntheticB"
    private val gap = ListeningSessions.Gap.DEFAULT
    private val filter = AnalyticsFilter()

    @Test fun thresholdIncludesEqualityAndSplitsTheNextMillisecond() = runBlocking {
        val rows = listOf(row(0, trackA), row(1_800_000, trackA), row(3_600_001, trackB))
        val report = ListeningSessions.group(rows, filter, gap)
        assertEquals(2, report.count)
        assertEquals(listOf(1, 2), report.newest.map { it.playRows })
        assertEquals(80_000L, report.newest.last().playedMs)
        assertEquals(1, report.newest.last().additionalTrackPlays)
    }

    @Test fun mediaAndTimeFiltersApplyBeforeGrouping() = runBlocking {
        val rows = listOf(
            row(0, trackA), row(1_500_000, trackA, duration = 1_000),
            row(2_000_000, trackA, media = MediaType.PODCAST), row(3_000_000, trackA)
        )
        val current = ListeningSessions.group(rows, filter, gap)
        assertEquals(2, current.count)
        val zeroCut = ListeningSessions.group(rows, filter.copy(minMsPlayed = 0), gap)
        assertEquals(1, zeroCut.count)
        assertEquals(3, zeroCut.newest.single().playRows)
        assertEquals(0, ListeningSessions.group(rows, filter.copy(startEpochMs = 1, endEpochMs = 2), gap).count)
    }

    @Test fun ignoresUnknownTrackIdsForRepeatAndNeverMergesIdenticalNames() = runBlocking {
        val rows = listOf(row(10, trackA), row(10, trackB), row(10, trackA), row(10, null), row(10, "invalid"))
        val session = ListeningSessions.group(rows, filter, gap).newest.single()
        assertEquals(5, session.playRows)
        assertEquals(3, session.verifiedTrackRows)
        assertEquals(1, session.additionalTrackPlays)
    }

    @Test fun sortedUnsortedAndTiedEventsGiveIdenticalSessions() = runBlocking {
        val rows = listOf(row(0, trackB), row(1_000_000, trackA), row(1_000_000, trackB), row(3_600_000, trackA))
        assertEquals(ListeningSessions.group(rows, filter, gap),
            ListeningSessions.group(listOf(rows[3], rows[0], rows[2], rows[1]), filter, gap))
    }

    @Test fun visibleWindowIsBoundedButTotalAccountsForAllSessions() = runBlocking {
        val rows = (0..50).map { row(it * 3_600_001L, trackA) }
        val report = ListeningSessions.group(rows, filter, gap)
        assertEquals(51, report.count)
        assertEquals(12, report.newest.size)
        assertEquals(50L * 3_600_001L, report.newest.first().lastEndMs)
        assertEquals(39L * 3_600_001L, report.newest.last().lastEndMs)
    }

    @Test fun extremeTimeValuesStillKeepTheClosedDataBoundsAndSplit() = runBlocking {
        val rows = listOf(row(Long.MAX_VALUE, trackA), row(Long.MIN_VALUE, trackB))
        val report = ListeningSessions.group(rows, filter, gap)
        assertEquals(2, report.count)
        assertEquals(Long.MAX_VALUE, report.newest.first().firstEndMs)
        assertEquals(Long.MIN_VALUE, report.newest.last().firstEndMs)
    }
}
