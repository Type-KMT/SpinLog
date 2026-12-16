package io.github.typekmt.spinlog.ui

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.TimelineQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random

class ArchiveProjectionTest {
    private val utc = AnalyticsFilter(zoneId = ZoneOffset.UTC)
    private val all = PeriodSelection.AllTime
    private val midnight = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli()

    private fun row(n: Int) = NormalizedPlaybackRecord(
        recordHash = "h${200 - n}",
        playedAtEpochMs = midnight - n / 4,
        msPlayed = if (n % 7 == 5) 100 else 60_000,
        mediaType = if (n % 9 == 6) MediaType.PODCAST else MediaType.TRACK,
        trackName = "楽曲 ${n % 5}", artistName = "Test Group", albumName = "架空の盤",
        spotifyTrackUri = null, episodeName = null, showName = null,
        spotifyEpisodeUri = null, audiobookTitle = null, audiobookChapterTitle = null,
        audiobookUri = null, platformRaw = "Platform",
        deviceFamily = if (n % 2 == 0) DeviceFamily.ANDROID else DeviceFamily.IOS,
        connCountry = null, reasonStart = null, reasonEnd = null,
        shuffle = null, skipped = when (n % 3) { 0 -> true; 1 -> false; else -> null },
        offline = null, incognitoMode = null
    )

    @Test fun changingSearchPageOrTargetDoesNotRebuildWholeArchiveReports() {
        val rows = List(100, ::row)
        val projection = ArchiveProjection(rows)
        val report = projection.dashboard(utc, all, true)
        val insights = projection.insights(utc, all)
        val target = DeepDiveTarget.Artist(rows.first().stableCreatorKey, "Test Group")
        val play = projection.timeline(report, TimelineQuery(), 1)
        val detail = projection.detail(target, utc, all, true)
        assertSame(play, projection.timeline(report, TimelineQuery(), 1))
        assertEquals(20, projection.timeline(report, TimelineQuery(), 20).items.size)
        assertTrue(projection.timeline(report, TimelineQuery("欠番"), 20).items.isEmpty())
        assertSame(report, projection.dashboard(utc, all, true))
        assertSame(insights, projection.insights(utc, all))
        assertSame(detail, projection.detail(target, utc, all, true))
        assertEquals(SpinLogAnalytics.computeDeepDive(rows, target, utc, all, true), detail)
        val byCount = projection.dashboard(utc, all, false)
        assertNotSame(report, byCount)
        assertEquals(SpinLogAnalytics.computeDashboard(rows, utc, all, false), byCount)
        assertSame(insights, projection.insights(utc, all))
        assertNotSame(detail, projection.detail(target, utc, all, false))
    }

    @Test fun periodFilterZoneAndNewEmissionInvalidateCorrectly() {
        val rows = List(100, ::row)
        val projection = ArchiveProjection(rows)
        val y = PeriodSelection.SpecificYear(2025)
        val tokyo = utc.copy(zoneId = ZoneId.of("Asia/Tokyo"), minMsPlayed = 0, includePodcasts = true)
        for ((filter, period) in listOf(utc to all, utc to y, tokyo to y, tokyo to all, utc to all)) {
            val report = projection.dashboard(filter, period, true)
            assertEquals(SpinLogAnalytics.computeDashboard(rows, filter, period), report)
            assertEquals(SpinLogAnalytics.computeInsights(rows, filter, period), projection.insights(filter, period))
            assertEquals(SpinLogAnalytics.queryTimeline(rows, filter, period), projection.timeline(report, TimelineQuery(), 100))
            assertEquals(if (period == y || filter == tokyo) 1 else 2, projection.observedMonths(report.effectiveFilter).size)
        }
        val fresh = ArchiveProjection(rows.map { it.copy(artistName = "Replacement") })
        assertEquals("Replacement", fresh.dashboard(utc, all, true).topArtists.single().title)
        assertTrue(ArchiveProjection(emptyList()).isEmpty)
    }

    @Test fun timestampTiesCrossingPageBoundaryAreSortedByHashBeforeTruncation() {
        val rows = List(4, ::row)
        val projection = ArchiveProjection(rows)
        val report = projection.dashboard(utc, all, true)
        for (descending in listOf(true, false)) {
            val result = projection.timeline(report, TimelineQuery(sortNewestFirst = descending), 2)
            assertEquals(4, result.totalMatchedCount)
            assertEquals(listOf("h197", "h198"), result.items.map { it.recordHash })
        }
    }

    @Test fun boundedAndUnorderedSearchAgreeWithFullSortIncludingTiesAndUnknownSkips() {
        val rows = List(120, ::row).toMutableList()
        rows.add(1, row(0).copy(trackName = "同一ハッシュのテスト用別行"))
        val queries = listOf(
            TimelineQuery(), TimelineQuery("  楽曲    GROUP   架空  "), TimelineQuery("not-found"),
            TimelineQuery("PLATFORM", onlySkipped = true), TimelineQuery("ios", DeviceFamily.IOS)
        )
        for (source in listOf(rows, rows.shuffled(Random(45)), emptyList())) {
            val projection = ArchiveProjection(source)
            for (period in listOf(all, PeriodSelection.SpecificYear(2024), PeriodSelection.SpecificYear(2030))) {
                val report = projection.dashboard(utc, period, true)
                for (q in queries) for (descending in listOf(true, false)) for (limit in listOf(-1, 1, 5, 20, 100, Int.MAX_VALUE)) {
                    val query = q.copy(sortNewestFirst = descending)
                    val expected = SpinLogAnalytics.queryTimeline(source, utc, period, query, limit)
                    assertEquals(expected, projection.timeline(report, query, limit))
                }
            }
        }
    }
}
