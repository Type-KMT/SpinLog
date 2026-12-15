package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceBreakdownItem
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.parser.SpotifyHistoryParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset

class Phase2DashboardAnalyticsTest {

    private val parser = SpotifyHistoryParser()

    private suspend fun parseRecords(json: String): List<NormalizedPlaybackRecord> {
        val out = mutableListOf<NormalizedPlaybackRecord>()
        parser.parseJsonStream(ByteArrayInputStream(json.toByteArray(StandardCharsets.UTF_8))) {
            out.addAll(it)
        }
        return out
    }

    @Test
    fun computeDashboard_computesYearlyMonthlyTrends_topAlbums_andDeviceBreakdown() = runTest {
        val json = """
            [
              {"ts":"2024-06-15T10:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Track A","master_metadata_album_artist_name":"Artist Alpha","master_metadata_album_album_name":"Album One","spotify_track_uri":"spotify:track:a1","skipped":false},
              {"ts":"2025-02-10T12:00:00Z","platform":"Windows 10","ms_played":300000,"master_metadata_track_name":"Track B","master_metadata_album_artist_name":"Artist Beta","master_metadata_album_album_name":"Album Two","spotify_track_uri":"spotify:track:b1","skipped":false},
              {"ts":"2025-02-11T12:00:00Z","platform":"Windows 10","ms_played":120000,"master_metadata_track_name":"Track B2","master_metadata_album_artist_name":"Artist Beta","master_metadata_album_album_name":"Album Two","spotify_track_uri":"spotify:track:b2","skipped":false},
              {"ts":"2026-01-05T09:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Track C","master_metadata_album_artist_name":"Artist Alpha","master_metadata_album_album_name":"Album One","spotify_track_uri":"spotify:track:c1","skipped":false},
              {"ts":"2026-01-20T09:00:00Z","platform":"Partner SCEI sony_tv;ps4;;","ms_played":150000,"master_metadata_track_name":"Track D","master_metadata_album_artist_name":"Artist Gamma","master_metadata_album_album_name":"","spotify_track_uri":"spotify:track:d1","skipped":false},
              {"ts":"2026-01-21T09:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Track A","master_metadata_album_artist_name":"Artist Alpha","master_metadata_album_album_name":"Album One","spotify_track_uri":"spotify:track:a1","skipped":false}
            ]
        """.trimIndent()

        val records = parseRecords(json)
        val baseFilter = AnalyticsFilter(zoneId = ZoneOffset.UTC)
        val reportByTime = SpinLogAnalytics.computeDashboard(
            records = records,
            baseFilter = baseFilter,
            periodSelection = PeriodSelection.AllTime,
            sortByTime = true
        )

        assertEquals(listOf(2026, 2025, 2024), reportByTime.availableYears)
        assertEquals(6, reportByTime.summary.totalPlays)
        assertEquals(1_130_000L, reportByTime.summary.totalMsPlayed)

        // Yearly trends ascending
        assertEquals(3, reportByTime.yearlyTrends.size)
        assertEquals(2024, reportByTime.yearlyTrends[0].year)
        assertEquals(1, reportByTime.yearlyTrends[0].playCount)
        assertEquals(2025, reportByTime.yearlyTrends[1].year)
        assertEquals(2, reportByTime.yearlyTrends[1].playCount)
        assertEquals(420_000L, reportByTime.yearlyTrends[1].totalMsPlayed)
        assertEquals(2026, reportByTime.yearlyTrends[2].year)
        assertEquals(3, reportByTime.yearlyTrends[2].playCount)

        // Monthly trends ascending
        assertEquals(3, reportByTime.monthlyTrends.size)
        assertEquals(2024 to 6, reportByTime.monthlyTrends[0].year to reportByTime.monthlyTrends[0].month)
        assertEquals(2025 to 2, reportByTime.monthlyTrends[1].year to reportByTime.monthlyTrends[1].month)
        assertEquals(2026 to 1, reportByTime.monthlyTrends[2].year to reportByTime.monthlyTrends[2].month)

        // Top albums excludes blank album name ("")
        assertEquals(2, reportByTime.topAlbums.size)
        assertEquals("Album One", reportByTime.topAlbums[0].title)
        assertEquals("Artist Alpha", reportByTime.topAlbums[0].subtitle)
        assertEquals(560_000L, reportByTime.topAlbums[0].totalMsPlayed)
        assertEquals(3, reportByTime.topAlbums[0].playCount)
        assertEquals("Album Two", reportByTime.topAlbums[1].title)
        assertEquals(420_000L, reportByTime.topAlbums[1].totalMsPlayed)

        // Device breakdown sorted by totalMsPlayed descending
        assertEquals(3, reportByTime.deviceBreakdown.size)
        assertEquals(DeviceFamily.ANDROID, reportByTime.deviceBreakdown[0].deviceFamily)
        assertEquals(560_000L, reportByTime.deviceBreakdown[0].totalMsPlayed)
        assertEquals(DeviceFamily.WINDOWS, reportByTime.deviceBreakdown[1].deviceFamily)
        assertEquals(420_000L, reportByTime.deviceBreakdown[1].totalMsPlayed)
        assertEquals(DeviceFamily.PLAYSTATION, reportByTime.deviceBreakdown[2].deviceFamily)
        assertEquals(150_000L, reportByTime.deviceBreakdown[2].totalMsPlayed)

        // Sort by plays switches Track ordering cleanly
        val reportByPlays = SpinLogAnalytics.computeDashboard(
            records = records,
            baseFilter = baseFilter,
            periodSelection = PeriodSelection.AllTime,
            sortByTime = false
        )
        assertEquals("Track A", reportByPlays.topTracks.first().title)
        assertEquals(2, reportByPlays.topTracks.first().playCount)
    }

    @Test
    fun computeDashboard_periodSelection_filtersLast30Days90Days365DaysAndSpecificYear() = runTest {
        val json = """
            [
              {"ts":"2024-03-01T00:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Old 2024","master_metadata_album_artist_name":"Artist 24","master_metadata_album_album_name":"Al 24","spotify_track_uri":"spotify:track:p24"},
              {"ts":"2025-07-01T00:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Mid 2025","master_metadata_album_artist_name":"Artist 25","master_metadata_album_album_name":"Al 25","spotify_track_uri":"spotify:track:p25"},
              {"ts":"2026-04-01T00:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Within 90d","master_metadata_album_artist_name":"Artist 26","master_metadata_album_album_name":"Al 26","spotify_track_uri":"spotify:track:p90"},
              {"ts":"2026-05-20T00:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Within 30d","master_metadata_album_artist_name":"Artist 26","master_metadata_album_album_name":"Al 26","spotify_track_uri":"spotify:track:p30"}
            ]
        """.trimIndent()

        val records = parseRecords(json)
        val filter = AnalyticsFilter(zoneId = ZoneOffset.UTC)

        val last30 = SpinLogAnalytics.computeDashboard(records, filter, PeriodSelection.Last30Days)
        assertEquals(1, last30.summary.totalPlays)
        assertEquals("Within 30d", last30.topTracks.single().title)
        assertEquals(listOf(2026, 2025, 2024), last30.availableYears)

        val last90 = SpinLogAnalytics.computeDashboard(records, filter, PeriodSelection.Last90Days)
        assertEquals(2, last90.summary.totalPlays)

        val last365 = SpinLogAnalytics.computeDashboard(records, filter, PeriodSelection.Last365Days)
        assertEquals(3, last365.summary.totalPlays)

        val year2025 = SpinLogAnalytics.computeDashboard(records, filter, PeriodSelection.SpecificYear(2025))
        assertEquals(1, year2025.summary.totalPlays)
        assertEquals("Mid 2025", year2025.topTracks.single().title)
        assertEquals(listOf(2026, 2025, 2024), year2025.availableYears)

        // Non-existent year falls back gracefully to AllTime
        val missingYear = SpinLogAnalytics.computeDashboard(records, filter, PeriodSelection.SpecificYear(2019))
        assertEquals(PeriodSelection.AllTime, missingYear.periodSelection)
        assertEquals(4, missingYear.summary.totalPlays)
    }

    @Test
    fun periodBounds_usesExact365DaysAcrossLeapYear_andRemainsIndependentOfMediaFilters() = runTest {
        // Leap year 2024 has 366 days: 2024-12-31 minus 365 days = 2024-01-01 (excludes 2023-12-31)
        val leapEnd = Instant.parse("2024-12-31T00:00:00Z").toEpochMilli()
        val (leapStart, resolvedEnd) = SpinLogAnalytics.resolvePeriodBounds(
            selection = PeriodSelection.Last365Days,
            archiveLatestEpochMs = leapEnd,
            zoneId = ZoneOffset.UTC
        )
        assertEquals(Instant.parse("2024-01-01T00:00:00Z").toEpochMilli(), leapStart)
        assertEquals(leapEnd, resolvedEnd)

        // Archive latest is a 2026 podcast; 2025 has only a short (<30s) track; 2024 has a normal track
        val json = """
            [
              {"ts":"2024-06-01T00:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Track 24","master_metadata_album_artist_name":"Artist 24","spotify_track_uri":"spotify:track:t24"},
              {"ts":"2025-05-01T00:00:00Z","platform":"android","ms_played":10000,"master_metadata_track_name":"Short 25","master_metadata_album_artist_name":"Artist 25","spotify_track_uri":"spotify:track:t25"},
              {"ts":"2026-06-01T00:00:00Z","platform":"android","ms_played":600000,"episode_name":"Pod 26","episode_show_name":"Show 26","spotify_episode_uri":"spotify:episode:e26"}
            ]
        """.trimIndent()
        val records = parseRecords(json)
        val filterDefault = AnalyticsFilter(minMsPlayed = 30_000L, includePodcasts = false, zoneId = ZoneOffset.UTC)

        // Last30Days stays anchored to 2026-06-01 even though podcasts are excluded (must NOT shift to 2024)
        val last30Excluded = SpinLogAnalytics.computeDashboard(records, filterDefault, PeriodSelection.Last30Days)
        assertEquals(Instant.parse("2026-06-01T00:00:00Z").toEpochMilli(), last30Excluded.archiveLatestEpochMs)
        assertEquals(Instant.parse("2026-05-02T00:00:00Z").toEpochMilli(), last30Excluded.effectiveFilter.startEpochMs)
        assertEquals(0, last30Excluded.summary.totalPlays)
        assertEquals(listOf(2026, 2025, 2024), last30Excluded.availableYears)

        // Selecting 2025 (exists in archive, but 0 plays >= 30s) must keep SpecificYear(2025) with 0 plays
        val year2025Zero = SpinLogAnalytics.computeDashboard(records, filterDefault, PeriodSelection.SpecificYear(2025))
        assertEquals(PeriodSelection.SpecificYear(2025), year2025Zero.periodSelection)
        assertEquals(0, year2025Zero.summary.totalPlays)
    }

    @Test
    fun analyticsKeys_preventDelimiterAndBlankUriCollisions_andAlignSummaryWithRankings() = runTest {
        val json = """
            [
              {"ts":"2026-01-01T00:00:00Z","platform":"android","ms_played":120000,"master_metadata_track_name":"C","master_metadata_album_artist_name":"A|B","master_metadata_album_album_name":"C","spotify_track_uri":"   "},
              {"ts":"2026-01-01T00:05:00Z","platform":"android","ms_played":120000,"master_metadata_track_name":"B|C","master_metadata_album_artist_name":"A","master_metadata_album_album_name":"B|C","spotify_track_uri":""},
              {"ts":"2026-01-01T00:10:00Z","platform":"android","ms_played":120000,"master_metadata_track_name":"  Same Track ","master_metadata_album_artist_name":"  Band X ","master_metadata_album_album_name":"  Album Z ","spotify_track_uri":null},
              {"ts":"2026-01-01T00:15:00Z","platform":"android","ms_played":120000,"master_metadata_track_name":"same track","master_metadata_album_artist_name":"band x","master_metadata_album_album_name":"album z","spotify_track_uri":null}
            ]
        """.trimIndent()
        val records = parseRecords(json)

        // Verify delimiter & blank URI records produce distinct item & album keys
        assertNotEquals(records[0].stableItemKey, records[1].stableItemKey)
        assertNotEquals(records[0].stableAlbumKey, records[1].stableAlbumKey)
        // Verify case/whitespace variants unify identically
        assertEquals(records[2].stableItemKey, records[3].stableItemKey)
        assertEquals(records[2].stableCreatorKey, records[3].stableCreatorKey)
        assertEquals(records[2].stableAlbumKey, records[3].stableAlbumKey)

        val report = SpinLogAnalytics.computeDashboard(
            records = records,
            baseFilter = AnalyticsFilter(zoneId = ZoneOffset.UTC),
            periodSelection = PeriodSelection.AllTime
        )
        // Summary unique counts must match exact ranking bucket counts
        assertEquals(3, report.summary.uniqueTitles)
        assertEquals(3, report.topTracks.size)
        assertEquals(3, report.summary.uniqueCreators)
        assertEquals(3, report.topArtists.size)
        assertEquals(3, report.summary.uniqueAlbums)
        assertEquals(3, report.topAlbums.size)
    }

    @Test
    fun deviceShares_preservesAll6PlusDevices_exactTinyRatios_andZeroTotalMs() {
        val sevenDevices = listOf(
            DeviceBreakdownItem(DeviceFamily.ANDROID, 100, 600_000L),
            DeviceBreakdownItem(DeviceFamily.WINDOWS, 50, 250_000L),
            DeviceBreakdownItem(DeviceFamily.PLAYSTATION, 20, 100_000L),
            DeviceBreakdownItem(DeviceFamily.IOS, 10, 30_000L),
            DeviceBreakdownItem(DeviceFamily.TV, 5, 15_000L),
            DeviceBreakdownItem(DeviceFamily.WEB, 2, 4_000L),
            DeviceBreakdownItem(DeviceFamily.LINUX, 1, 1_000L) // exact 0.1%
        )
        val shares = SpinLogAnalytics.computeDeviceShares(sevenDevices)
        assertEquals(7, shares.size)
        assertEquals(1.0, shares.sumOf { it.timeShare!! }, 1e-9)
        assertEquals(0.001, shares.last().timeShare!!, 1e-9)

        // Total playback time == 0ms
        val zeroMsDevices = listOf(
            DeviceBreakdownItem(DeviceFamily.ANDROID, 3, 0L),
            DeviceBreakdownItem(DeviceFamily.WINDOWS, 2, 0L)
        )
        val zeroShares = SpinLogAnalytics.computeDeviceShares(zeroMsDevices)
        assertEquals(2, zeroShares.size)
        assertNull(zeroShares[0].timeShare)
        assertNull(zeroShares[1].timeShare)
        assertEquals(3, zeroShares[0].playCount)
    }

    @Test
    fun computeDashboard_100kSyntheticRecords_scalesCleanlyAcrossTrendsAndRankings() = runTest {
        val total = 100_000
        val baseEpochSec = Instant.parse("2023-01-01T00:00:00Z").epochSecond
        val records = ArrayList<NormalizedPlaybackRecord>(total)
        val devices = listOf(DeviceFamily.ANDROID, DeviceFamily.WINDOWS, DeviceFamily.PLAYSTATION)
        for (i in 0 until total) {
            val epochMs = (baseEpochSec + i.toLong() * 900L) * 1000L // spans ~2.85 years (2023..2025)
            val ms = if (i % 4 == 0) 15_000L else 180_000L // 75% >= 30s
            val artistIdx = i % 31
            val albumIdx = i % 67
            val trackIdx = i % 211
            records.add(
                NormalizedPlaybackRecord(
                    recordHash = "synth_$i",
                    playedAtEpochMs = epochMs,
                    msPlayed = ms,
                    mediaType = MediaType.TRACK,
                    trackName = "Song $trackIdx",
                    artistName = "Artist $artistIdx",
                    albumName = "Album $albumIdx",
                    spotifyTrackUri = "spotify:track:s$trackIdx",
                    episodeName = null,
                    showName = null,
                    spotifyEpisodeUri = null,
                    audiobookTitle = null,
                    audiobookChapterTitle = null,
                    audiobookUri = null,
                    platformRaw = "synthetic",
                    deviceFamily = devices[i % devices.size],
                    connCountry = "JP",
                    reasonStart = null,
                    reasonEnd = null,
                    shuffle = false,
                    skipped = (i % 4 == 0),
                    offline = false,
                    incognitoMode = false
                )
            )
        }

        val report = SpinLogAnalytics.computeDashboard(
            records = records,
            baseFilter = AnalyticsFilter(zoneId = ZoneOffset.UTC),
            periodSelection = PeriodSelection.AllTime,
            sortByTime = true,
            rankingLimit = 50
        )

        assertEquals(75_000, report.summary.totalPlays)
        assertEquals(75_000L * 180_000L, report.summary.totalMsPlayed)
        assertTrue("Expected multi-year trends", report.yearlyTrends.size >= 3)
        assertEquals(31, report.topArtists.size)
        assertEquals(50, report.topTracks.size)
        assertEquals(50, report.topAlbums.size)
        assertEquals(3, report.deviceBreakdown.size)
    }
}
