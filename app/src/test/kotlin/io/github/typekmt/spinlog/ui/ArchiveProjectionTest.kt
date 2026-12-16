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
import java.time.LocalDate
import java.time.YearMonth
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

    @Test fun dateSelectionCountsInteriorObservedDayEvenIfItIsNotAMonthEndpoint() {
        val dates = listOf("2025-01-01T00:00:00Z", "2025-01-15T00:00:00Z", "2025-01-31T00:00:00Z")
        val records = dates.mapIndexed { i, at ->
            row(i).copy(playedAtEpochMs = Instant.parse(at).toEpochMilli(), msPlayed = 0)
        }
        val archive = ArchiveProjection(records)
        val day = LocalDate.of(2025, 1, 15)
        val report = archive.dashboard(utc, PeriodSelection.CustomRange(day, day), true)
        assertEquals(0, report.summary.totalPlays)
        assertEquals(setOf(YearMonth.of(2025, 1)), archive.observedMonths(report.effectiveFilter))
        val gap = archive.dashboard(utc, PeriodSelection.CustomRange(day.minusDays(1), day.minusDays(1)), true)
        assertTrue(archive.observedMonths(gap.effectiveFilter).isEmpty())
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

    @Test fun incrementalSearchStaysExactWhenNarrowingWideningOrEditingInTheMiddle() {
        val rows = List(120, ::row)
        val archive = ArchiveProjection(rows)
        val report = archive.dashboard(utc, all, true)
        val texts = listOf("", "g", "gro", "group", "group 楽", "GROUP 楽曲 1", "楽曲 1 group",
            "group 楽曲", "楽曲 4", "楽曲", "no match", "platform", "")
        for (text in texts) {
            val query = TimelineQuery(text)
            for (edit in listOf(query, query.copy(sortNewestFirst = false),
                query.copy(deviceFamily = DeviceFamily.IOS, onlySkipped = true))) {
                for (limit in listOf(2, 5, 17)) {
                    val expected = SpinLogAnalytics.queryTimeline(rows, utc, all, edit, limit)
                    assertEquals(expected, archive.timeline(report, edit, limit))
                }
            }
        }
    }

    @Test fun aliasLookupIsOnlyUsedWhenNeededAndChangingSnapshotsInvalidatesBothCaches() {
        val rows = List(24, ::row)
        val archive = ArchiveProjection(rows)
        val report = archive.dashboard(utc, all, true)
        var firstCalls = 0
        val firstNames: (NormalizedPlaybackRecord) -> List<String> = {
            firstCalls++
            if (it.recordHash == rows.first().recordHash) listOf("別名 Tokyo") else emptyList()
        }
        val secondNames: (NormalizedPlaybackRecord) -> List<String> = {
            if (it.recordHash == rows[1].recordHash) listOf("別名 Osaka") else emptyList()
        }
        val original = TimelineQuery("test Group")
        assertEquals(SpinLogAnalytics.queryTimeline(rows, utc, all, original, 5),
            archive.timeline(report, original, 5, firstNames))
        assertEquals(0, firstCalls)
        val alias = TimelineQuery("別名 group")
        val first = archive.timeline(report, alias, 1, firstNames)
        assertEquals(listOf(rows.first()), first.items)
        assertSame(first, archive.timeline(report, alias, 1, firstNames))
        val callsAfterFirst = firstCalls
        assertEquals(first.items, archive.timeline(report, alias, 10, firstNames).items)
        assertEquals(first.items, archive.timeline(report, alias.copy(sortNewestFirst = false), 10, firstNames).items)
        assertEquals(callsAfterFirst, firstCalls)
        assertEquals(first.items, archive.timeline(report, TimelineQuery("別名 group TOKYO"), 10, firstNames).items)
        assertEquals(callsAfterFirst + 1, firstCalls)
        assertEquals(listOf(rows[1]), archive.timeline(report, alias, 1, secondNames).items)
        assertTrue(archive.timeline(report, alias, 1).items.isEmpty())
        val fresh = ArchiveProjection(rows.reversed())
        assertTrue(fresh.timeline(report, alias, 1).items.isEmpty())
    }

    @Test fun searchUsesExactLocaleRootCaseAndChecksTokensWithinIndividualFields() {
        val rows = listOf(
            row(0).copy(trackName = "Aa", artistName = "İ", albumName = " ΟΣ "),
            row(1).copy(trackName = "BB", artistName = "境", albumName = null),
            row(2).copy(trackName = null, artistName = "", episodeName = "予備 曲", showName = "番組")
        )
        val archive = ArchiveProjection(rows)
        val report = archive.dashboard(utc, all, true)
        for ((query, expected) in listOf(
            "aa" to listOf(rows[0]), "bb" to listOf(rows[1]), "Ος" to listOf(rows[0]),
            "οσ" to emptyList(), "i̇" to listOf(rows[0]), "aaİ" to emptyList(),
            "予備 番組" to listOf(rows[2]), "予備　番組" to emptyList()
        )) {
            assertEquals(query, expected, archive.timeline(report, TimelineQuery(query), 10).items)
        }
    }

    @Test fun fusedDashboardAgreesWithIndependentAggregatesAcrossScopesAndRepresentativeTies() {
        val rows = List(320, ::row).mapIndexed { i, row ->
            val sameSong = i % 5 < 3
            row.copy(
                playedAtEpochMs = midnight + (i % 30 - 15) * 1_733_000_000L,
                spotifyTrackUri = if (sameSong && i != 0) " spotify:track:syntheticSameSong " else null,
                trackName = if (sameSong) if (i % 2 == 0) " First Version " else "Later Version" else row.trackName,
                artistName = if (i % 2 == 0) " Test GROUP " else "test group",
                albumName = when (i % 3) { 0 -> " Shared Album "; 1 -> "shared album"; else -> null }
            )
        }
        for (source in listOf(rows, rows.shuffled(Random(246)), emptyList())) {
            for (filter in listOf(utc, utc.copy(minMsPlayed = 0, includePodcasts = true,
                zoneId = ZoneId.of("Asia/Tokyo")))) {
                for (period in listOf(all, PeriodSelection.SpecificYear(2024), PeriodSelection.Last30Days)) {
                    for (sortByTime in listOf(true, false)) {
                        val report = SpinLogAnalytics.computeDashboard(source, filter, period, sortByTime, 3)
                        val effective = report.effectiveFilter
                        assertEquals(SpinLogAnalytics.computeSummary(source, effective), report.summary)
                        assertEquals(SpinLogAnalytics.yearlyTrends(source, effective), report.yearlyTrends)
                        assertEquals(SpinLogAnalytics.monthlyTrends(source, effective), report.monthlyTrends)
                        assertEquals(SpinLogAnalytics.deviceBreakdown(source, effective), report.deviceBreakdown)
                        assertEquals(SpinLogAnalytics.topTracks(source, effective, 3, sortByTime), report.topTracks)
                        assertEquals(SpinLogAnalytics.topArtists(source, effective, 3, sortByTime), report.topArtists)
                        assertEquals(SpinLogAnalytics.topAlbums(source, effective, 3, sortByTime), report.topAlbums)
                    }
                }
            }
        }
    }
}
