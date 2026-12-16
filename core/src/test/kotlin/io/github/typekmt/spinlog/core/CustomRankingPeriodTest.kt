package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.analytics.TimelineSearchSession
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.TimelineQuery
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.test.runTest

class CustomRankingPeriodTest {
    private fun day(s: String) = LocalDate.parse(s)
    private fun row(at: String, n: Int = 1) = NormalizedPlaybackRecord(
        recordHash = "fixture-$n", playedAtEpochMs = Instant.parse(at).toEpochMilli(), msPlayed = 40_000L + n,
        mediaType = MediaType.TRACK, trackName = "見本曲 $n", artistName = "架空歌手 $n",
        albumName = "架空アルバム $n",
        spotifyTrackUri = "spotify:track:" + n.toString().padStart(22, '0'),
        episodeName = null, showName = null, spotifyEpisodeUri = null,
        audiobookTitle = null, audiobookChapterTitle = null, audiobookUri = null,
        platformRaw = "android", deviceFamily = DeviceFamily.ANDROID, connCountry = null,
        reasonStart = null, reasonEnd = null, shuffle = null, skipped = null, offline = null,
        incognitoMode = null
    )

    @Test fun tokyoDaysIncludeBothEndpointsAndEmptySelectionNeverFallsBack() {
        val rows = listOf(row("2025-02-07T14:59:59.999Z", 1), row("2025-02-07T15:00:00Z", 2),
            row("2025-02-08T14:59:59.999Z", 3), row("2025-02-08T15:00:00Z", 4))
        val filter = AnalyticsFilter(zoneId = ZoneId.of("Asia/Tokyo"))
        val selected = PeriodSelection.CustomRange(day("2025-02-08"), day("2025-02-08"))
        val report = SpinLogAnalytics.computeDashboard(rows, filter, selected)
        assertEquals(2, report.summary.totalPlays)
        assertEquals(setOf("見本曲 2", "見本曲 3"), report.topTracks.map { it.title }.toSet())
        val outOfArchive = PeriodSelection.CustomRange(day("2025-02-10"), day("2025-02-11"))
        val empty = SpinLogAnalytics.computeDashboard(rows, filter, outOfArchive)
        assertEquals(outOfArchive, empty.periodSelection)
        assertEquals(0, empty.summary.totalPlays)
    }

    @Test fun fallBackAcrossMidnightIncludesBothPiecesAndNotTheNextDay() = runTest {
        val filter = AnalyticsFilter(zoneId = ZoneId.of("America/St_Johns"))
        val rows = listOf(row("2009-11-01T02:29:59Z", 1), row("2009-11-01T02:30:30Z", 2),
            row("2009-11-01T02:31:00Z", 3), row("2009-11-01T03:30:00Z", 4))
        val oct = day("2009-10-31")
        val nov = day("2009-11-01")
        val report = SpinLogAnalytics.computeDashboard(rows, filter, PeriodSelection.CustomRange(oct, oct))
        assertEquals(2, report.summary.totalPlays)
        assertEquals(setOf("見本曲 1", "見本曲 3"), report.topTracks.map { it.title }.toSet())
        val timeline = TimelineSearchSession(rows).query(report, TimelineQuery(), 20)
        assertEquals(setOf("fixture-1", "fixture-3"), timeline.items.map { it.recordHash }.toSet())
        val explicit = CalendarRangeCompare.measure(rows, report.effectiveFilter,
            CalendarRangeCompare.Request(CalendarRangeCompare.Window(oct, oct), CalendarRangeCompare.Window(nov, nov)))
        assertEquals(2, explicit.a.plays)
        assertEquals(2, explicit.b.plays)
    }

    @Test fun expandedRanksKeepTheExistingTopFiftyAndOrderPastFifty() {
        val rows = (1..220).map { row("2025-02-08T10:00:00Z", it) }
        val before = SpinLogAnalytics.computeDashboard(rows)
        val expanded = SpinLogAnalytics.computeDashboard(rows, rankingLimit = 200)
        assertEquals(before.topTracks, expanded.topTracks.take(50))
        assertEquals(before.topArtists, expanded.topArtists.take(50))
        assertEquals(before.topAlbums, expanded.topAlbums.take(50))
        assertEquals(200, expanded.topTracks.size)
        assertEquals("見本曲 170", expanded.topTracks[50].title)
        assertEquals("見本曲 21", expanded.topTracks.last().title)
        assertEquals(before.summary, expanded.summary)
    }
}
