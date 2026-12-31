package io.github.typekmt.spinlog.ui.export

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.DeviceBreakdownItem
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.PeriodSelection
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import io.github.typekmt.spinlog.core.model.SummaryStats
import io.github.typekmt.spinlog.ui.MainUiState
import org.junit.Assert.*
import org.junit.Test

class WrappedVisibilityTest {
    private val song = RankedItem("fixture-track-key", "架空の非公開曲", null, null, 9, 120_000)
    private val artist = song.copy(key = "fixture-artist-key", title = "架空の非公開歌手")
    private val report = SpinLogAnalytics.computeInsights(
        listOf(NormalizedPlaybackRecord(
            "fixture", 1_709_251_200_000, 120_000, MediaType.TRACK, song.title, artist.title,
            "架空の盤", null, null, null, null, null, null, null,
            "synthetic", DeviceFamily.ANDROID, null, null, null, null, null, null, null
        )),
        AnalyticsFilter(zoneId = java.time.ZoneId.of("Asia/Tokyo"))
    )
    private val data = MainUiState(
        insights = report,
        summary = SummaryStats(9, 120_000, 1, 1, 1, 0, 0, null, null),
        topTracks = listOf(song),
        topArtists = listOf(artist),
        deviceBreakdown = listOf(DeviceBreakdownItem(DeviceFamily.ANDROID, 9, 120_000))
    )

    @Test fun aggregateModeDropsPrivateRankNamesFromPayloadBeforeRendering() {
        val compact = WrappedImageRenderer.buildCardData(data, aggregatesOnly = true)!!
        assertTrue(compact.aggregatesOnly)
        assertTrue(compact.topTracks.isEmpty())
        assertTrue(compact.topArtists.isEmpty())
        assertNull(compact.topDeviceText)
        assertNull(compact.peakHourText)
        assertNull(compact.peakWeekdayText)
        assertFalse(compact.filterSummary.contains("順位基準"))
        assertEquals("9 回", compact.totalPlaysText)
    }

    @Test fun customRangeWithoutRecordsCannotGenerateAMisleadingZeroCard() {
        val range = PeriodSelection.CustomRange(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 2, 1))
        val scope = data.copy(
            periodSelection = range, filter = AnalyticsFilter(zoneId = ZoneOffset.UTC, calendarRange = range),
            archiveEarliestEpochMs = Instant.parse("2025-01-15T00:00:00Z").toEpochMilli(),
            archiveLatestEpochMs = Instant.parse("2025-01-31T00:00:00Z").toEpochMilli()
        )
        assertNull(WrappedImageRenderer.buildCardData(scope))
        val observed = scope.copy(archiveMonths = setOf(YearMonth.of(2025, 1)))
        val card = WrappedImageRenderer.buildCardData(observed)!!
        assertTrue(card.periodRangeText!!.contains("取込範囲は一部"))
        assertEquals("2分", card.totalHoursText)
        val short = observed.copy(summary = observed.summary!!.copy(totalMsPlayed = 999))
        assertEquals("1秒未満", WrappedImageRenderer.buildCardData(short)!!.totalHoursText)
    }

    @Test fun defaultWrappedKeepsOriginalDetailsAndSameTotals() {
        val regular = WrappedImageRenderer.buildCardData(data)!!
        val compact = WrappedImageRenderer.buildCardData(data, aggregatesOnly = true)!!
        assertFalse(regular.aggregatesOnly)
        assertEquals(song.title, regular.topTracks.single().title)
        assertEquals(artist.title, regular.topArtists.single().title)
        assertNotNull(regular.topDeviceText)
        assertNotNull(regular.peakHourText)
        assertNotNull(regular.peakWeekdayText)
        assertEquals(regular.totalPlaysText, compact.totalPlaysText)
        assertEquals(regular.totalHoursText, compact.totalHoursText)
    }
}
