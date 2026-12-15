package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class Phase4InsightsAnalyticsTest {

    private fun record(
        hash: String,
        isoTime: String,
        msPlayed: Long = 180_000L,
        track: String = "Synthetic Track",
        artist: String = "Synthetic Artist",
        uri: String? = "spotify:track:4uLU6hMCjMI75M1A2tKUQC",
        skipped: Boolean? = false,
        mediaType: MediaType = MediaType.TRACK
    ): NormalizedPlaybackRecord = NormalizedPlaybackRecord(
        recordHash = hash,
        playedAtEpochMs = Instant.parse(isoTime).toEpochMilli(),
        msPlayed = msPlayed,
        mediaType = mediaType,
        trackName = track,
        artistName = artist,
        albumName = "Synthetic Album",
        spotifyTrackUri = uri,
        episodeName = null,
        showName = null,
        spotifyEpisodeUri = null,
        audiobookTitle = null,
        audiobookChapterTitle = null,
        audiobookUri = null,
        platformRaw = "android",
        deviceFamily = DeviceFamily.ANDROID,
        connCountry = "JP",
        reasonStart = "playbtn",
        reasonEnd = "trackdone",
        shuffle = false,
        skipped = skipped,
        offline = false,
        incognitoMode = false
    )

    @Test
    fun computeInsights_builds24HourClockAnd7x24Heatmap_inSpecifiedZoneId() {
        val tokyo = ZoneId.of("Asia/Tokyo") // UTC+9
        // 2025-05-05 is Monday in JST
        val records = listOf(
            // 2025-05-05 14:00 UTC = 2025-05-05 23:00 JST (Mon, hour 23 -> night owl)
            record("h1", "2025-05-05T14:00:00Z", msPlayed = 300_000L),
            // 2025-05-05 14:15 UTC = 2025-05-05 23:15 JST (Mon, hour 23 -> night owl)
            record("h2", "2025-05-05T14:15:00Z", msPlayed = 300_000L),
            // 2025-05-05 23:00 UTC = 2025-05-06 08:00 JST (Tue, hour 8 -> morning)
            record("h3", "2025-05-05T23:00:00Z", msPlayed = 200_000L),
            // 2025-05-06 06:00 UTC = 2025-05-06 15:00 JST (Tue, hour 15 -> afternoon)
            record("h4", "2025-05-06T06:00:00Z", msPlayed = 200_000L)
        )

        val insights = SpinLogAnalytics.computeInsights(
            records = records,
            baseFilter = AnalyticsFilter(zoneId = tokyo),
            periodSelection = PeriodSelection.AllTime
        )

        assertEquals(24, insights.hourlyBuckets.size)
        assertEquals(7 * 24, insights.weekdayHourMatrix.size)
        assertEquals(23, insights.peakHour)
        assertEquals(1, insights.peakWeekdayIso) // Monday = 1 (600s > Tuesday 400s)
        assertEquals(600_000L, insights.maxHeatmapCellMsPlayed)

        val mon23 = insights.weekdayHourMatrix.single { it.dayOfWeekIso == 1 && it.hour == 23 }
        assertEquals(2, mon23.playCount)
        assertEquals(600_000L, mon23.totalMsPlayed)

        val tue08 = insights.weekdayHourMatrix.single { it.dayOfWeekIso == 2 && it.hour == 8 }
        assertEquals(1, tue08.playCount)
        assertEquals(200_000L, tue08.totalMsPlayed)

        // Night owl = 600s / 1000s = 0.6, Morning = 200s / 1000s = 0.2
        assertEquals(0.6, insights.nightOwlShare!!, 1e-6)
        assertEquals(0.2, insights.morningShare!!, 1e-6)
    }

    @Test
    fun computeInsights_rediscovery_anchorsToArchiveLatest_usesStableItemKey_andRespectsGapThreshold() {
        val utc = ZoneId.of("UTC")
        val records = listOf(
            // Old favorite A: 4 plays in Jan 2025 (>= 90 days before archive latest 2025-10-01)
            record("a1", "2025-01-01T10:00:00Z", msPlayed = 200_000L, track = "Old Gem", uri = "spotify:track:oldgem1111111111111111"),
            record("a2", "2025-01-02T10:00:00Z", msPlayed = 200_000L, track = "Old Gem", uri = "spotify:track:oldgem1111111111111111"),
            record("a3", "2025-01-03T10:00:00Z", msPlayed = 200_000L, track = "Old Gem", uri = "spotify:track:oldgem1111111111111111"),
            record("a4", "2025-01-04T10:00:00Z", msPlayed = 200_000L, track = "Old Gem", uri = "spotify:track:oldgem1111111111111111"),
            // Too few plays (2 < 3) -> must be excluded
            record("b1", "2025-01-01T11:00:00Z", msPlayed = 200_000L, track = "Rare Track", uri = "spotify:track:rare111111111111111111"),
            record("b2", "2025-01-02T11:00:00Z", msPlayed = 200_000L, track = "Rare Track", uri = "spotify:track:rare111111111111111111"),
            // Recently played within 90 days of 2025-10-01 -> must be excluded
            record("c1", "2025-01-01T12:00:00Z", msPlayed = 200_000L, track = "Recent Track", uri = "spotify:track:rec1111111111111111111"),
            record("c2", "2025-01-02T12:00:00Z", msPlayed = 200_000L, track = "Recent Track", uri = "spotify:track:rec1111111111111111111"),
            record("c3", "2025-09-15T12:00:00Z", msPlayed = 200_000L, track = "Recent Track", uri = "spotify:track:rec1111111111111111111"),
            // Anchor latest record at 2025-10-01
            record("d1", "2025-10-01T12:00:00Z", msPlayed = 180_000L, track = "Anchor Track", uri = "spotify:track:anc1111111111111111111")
        )

        // Even when viewing Last30Days, rediscovery uses full media-filtered archive anchored to archiveLatestEpochMs
        val insights = SpinLogAnalytics.computeInsights(
            records = records,
            baseFilter = AnalyticsFilter(zoneId = utc),
            periodSelection = PeriodSelection.Last30Days,
            rediscoveryGapDays = 90,
            minPlaysForRediscovery = 3
        )

        assertEquals(1, insights.rediscoveryTracks.size)
        val gem = insights.rediscoveryTracks.single()
        assertEquals("Old Gem", gem.title)
        assertEquals(4, gem.playCount)
        assertEquals(800_000L, gem.totalMsPlayed)
        assertTrue(gem.daysSinceLastPlay >= 260)
    }

    @Test
    fun computeInsights_lowSkipFavorites_excludesUnknownSkipAndBelowMinPlays_andSortsBySkipRateAscending() {
        val utc = ZoneId.of("UTC")
        val records = buildList {
            // Track Perfect: 5 plays, 0 skips (skipRate = 0.0)
            repeat(5) { i ->
                add(record("p$i", "2025-05-0${i + 1}T10:00:00Z", msPlayed = 200_000L, track = "Perfect Song", uri = "spotify:track:perf111111111111111111", skipped = false))
            }
            // Track Good: 5 plays, 1 skip (skipRate = 0.2)
            repeat(5) { i ->
                add(record("g$i", "2025-05-0${i + 1}T11:00:00Z", msPlayed = 250_000L, track = "Good Song", uri = "spotify:track:good111111111111111111", skipped = (i == 0)))
            }
            // Track UnknownSkip: 6 plays, but skipped == null on all -> knownSkipCount = 0 -> MUST be excluded!
            repeat(6) { i ->
                add(record("u$i", "2025-05-0${i + 1}T12:00:00Z", msPlayed = 300_000L, track = "Unknown Skip Song", uri = "spotify:track:unk1111111111111111111", skipped = null))
            }
            // Track FewPlays: 4 plays (< minPlays 5) -> MUST be excluded!
            repeat(4) { i ->
                add(record("f$i", "2025-05-0${i + 1}T13:00:00Z", msPlayed = 200_000L, track = "Few Plays Song", uri = "spotify:track:few1111111111111111111", skipped = false))
            }
        }

        val insights = SpinLogAnalytics.computeInsights(
            records = records,
            baseFilter = AnalyticsFilter(zoneId = utc),
            periodSelection = PeriodSelection.AllTime,
            minPlaysForLowSkip = 5
        )

        assertEquals(2, insights.lowSkipFavorites.size)
        assertEquals("Perfect Song", insights.lowSkipFavorites[0].title)
        assertEquals(0.0, insights.lowSkipFavorites[0].skipRate, 1e-6)
        assertEquals(5, insights.lowSkipFavorites[0].knownSkipCount)

        assertEquals("Good Song", insights.lowSkipFavorites[1].title)
        assertEquals(0.2, insights.lowSkipFavorites[1].skipRate, 1e-6)
        assertEquals(1, insights.lowSkipFavorites[1].skipCount)
        assertEquals(5, insights.lowSkipFavorites[1].knownSkipCount)
    }

    @Test
    fun computeInsights_handlesEmptyAndFilteredRecordsSafely() {
        val insights = SpinLogAnalytics.computeInsights(
            records = emptyList(),
            baseFilter = AnalyticsFilter(zoneId = ZoneId.of("UTC")),
            periodSelection = PeriodSelection.AllTime
        )

        assertEquals(24, insights.hourlyBuckets.size)
        assertTrue(insights.hourlyBuckets.all { it.playCount == 0 && it.totalMsPlayed == 0L })
        assertEquals(168, insights.weekdayHourMatrix.size)
        assertTrue(insights.weekdayHourMatrix.all { it.playCount == 0 && it.totalMsPlayed == 0L })
        assertNull(insights.peakHour)
        assertNull(insights.peakWeekdayIso)
        assertNull(insights.nightOwlShare)
        assertNull(insights.morningShare)
        assertEquals(0L, insights.maxHeatmapCellMsPlayed)
        assertTrue(insights.rediscoveryTracks.isEmpty())
        assertTrue(insights.lowSkipFavorites.isEmpty())
        assertNotNull(insights.effectiveFilter)
    }

    @Test
    fun computeInsights_rediscovery_excludesTrackWithRecentShortPlay() {
        val utc = ZoneId.of("UTC")
        val records = listOf(
            // Track A: 4 full plays in Jan 2025, PLUS a 10s short play on 2025-09-20 (within 90d of 2025-10-01)
            // Must NOT be flagged as unplayed for >= 90 days!
            record("s1", "2025-01-01T10:00:00Z", msPlayed = 200_000L, track = "Short Replayed", uri = "spotify:track:shortrep1111111111111"),
            record("s2", "2025-01-02T10:00:00Z", msPlayed = 200_000L, track = "Short Replayed", uri = "spotify:track:shortrep1111111111111"),
            record("s3", "2025-01-03T10:00:00Z", msPlayed = 200_000L, track = "Short Replayed", uri = "spotify:track:shortrep1111111111111"),
            record("s4", "2025-01-04T10:00:00Z", msPlayed = 200_000L, track = "Short Replayed", uri = "spotify:track:shortrep1111111111111"),
            record("s5", "2025-09-20T10:00:00Z", msPlayed = 10_000L, track = "Short Replayed", uri = "spotify:track:shortrep1111111111111"),
            // Track B: 4 full plays in Jan 2025, NO recent play at all -> MUST appear
            record("k1", "2025-01-01T11:00:00Z", msPlayed = 200_000L, track = "Truly Dormant", uri = "spotify:track:dormant11111111111111"),
            record("k2", "2025-01-02T11:00:00Z", msPlayed = 200_000L, track = "Truly Dormant", uri = "spotify:track:dormant11111111111111"),
            record("k3", "2025-01-03T11:00:00Z", msPlayed = 200_000L, track = "Truly Dormant", uri = "spotify:track:dormant11111111111111"),
            record("k4", "2025-01-04T11:00:00Z", msPlayed = 200_000L, track = "Truly Dormant", uri = "spotify:track:dormant11111111111111"),
            // Archive latest anchor
            record("anc", "2025-10-01T12:00:00Z", msPlayed = 180_000L, track = "Anchor", uri = "spotify:track:anchor999999999999999")
        )

        val insights = SpinLogAnalytics.computeInsights(
            records = records,
            baseFilter = AnalyticsFilter(minMsPlayed = 30_000L, zoneId = utc),
            periodSelection = PeriodSelection.Last30Days,
            rediscoveryGapDays = 90,
            minPlaysForRediscovery = 3
        )

        assertEquals(1, insights.rediscoveryTracks.size)
        assertEquals("Truly Dormant", insights.rediscoveryTracks.single().title)
    }

    @Test
    fun computeInsights_lowSkipFavorites_countsShortSkipsAndExcludesNullFlags() {
        val utc = ZoneId.of("UTC")
        val records = buildList {
            // Track A: 5 full plays (skipped=false) + 5 short 10s skips (skipped=true) + 3 null skips
            // Even with default minMsPlayed=30_000L, short skips MUST be counted -> skipRate = 5/10 = 0.5
            repeat(5) { i ->
                add(record("af$i", "2025-05-0${i + 1}T10:00:00Z", msPlayed = 200_000L, track = "Short Skipped Track", uri = "spotify:track:shskip111111111111111", skipped = false))
            }
            repeat(5) { i ->
                add(record("as$i", "2025-05-1${i + 1}T10:00:00Z", msPlayed = 10_000L, track = "Short Skipped Track", uri = "spotify:track:shskip111111111111111", skipped = true))
            }
            repeat(3) { i ->
                add(record("an$i", "2025-05-2${i + 1}T10:00:00Z", msPlayed = 180_000L, track = "Short Skipped Track", uri = "spotify:track:shskip111111111111111", skipped = null))
            }

            // Track B: 5 full plays (skipped=false) + 2 null skips -> knownSkipCount=5, skipRate=0.0
            repeat(5) { i ->
                add(record("bf$i", "2025-05-0${i + 1}T11:00:00Z", msPlayed = 200_000L, track = "True Low Skip", uri = "spotify:track:truelo111111111111111", skipped = false))
            }
            repeat(2) { i ->
                add(record("bn$i", "2025-05-2${i + 1}T11:00:00Z", msPlayed = 200_000L, track = "True Low Skip", uri = "spotify:track:truelo111111111111111", skipped = null))
            }

            // Track C: 4 known (skipped=false) + 4 null -> knownSkipCount=4 < 5 -> excluded
            repeat(4) { i ->
                add(record("cf$i", "2025-05-0${i + 1}T12:00:00Z", msPlayed = 200_000L, track = "Mixed Below Min", uri = "spotify:track:mixbel111111111111111", skipped = false))
            }
            repeat(4) { i ->
                add(record("cn$i", "2025-05-1${i + 1}T12:00:00Z", msPlayed = 200_000L, track = "Mixed Below Min", uri = "spotify:track:mixbel111111111111111", skipped = null))
            }
        }

        val insights = SpinLogAnalytics.computeInsights(
            records = records,
            baseFilter = AnalyticsFilter(minMsPlayed = 30_000L, zoneId = utc),
            periodSelection = PeriodSelection.AllTime,
            minPlaysForLowSkip = 5
        )

        assertEquals(2, insights.lowSkipFavorites.size)
        assertEquals("True Low Skip", insights.lowSkipFavorites[0].title)
        assertEquals(0.0, insights.lowSkipFavorites[0].skipRate, 1e-6)
        assertEquals(5, insights.lowSkipFavorites[0].knownSkipCount)

        assertEquals("Short Skipped Track", insights.lowSkipFavorites[1].title)
        assertEquals(0.5, insights.lowSkipFavorites[1].skipRate, 1e-6)
        assertEquals(5, insights.lowSkipFavorites[1].skipCount)
        assertEquals(10, insights.lowSkipFavorites[1].knownSkipCount)
    }
}
