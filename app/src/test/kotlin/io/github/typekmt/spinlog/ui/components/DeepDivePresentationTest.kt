package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class DeepDivePresentationTest {
    private val tokyo = AnalyticsFilter(zoneId = ZoneId.of("Asia/Tokyo"))
    private val first = play("first", "2023-12-31T15:00:00Z", skipped = true)
    private val last = play("last", "2024-12-31T14:59:59.999Z", skipped = false)
    private val track = DeepDiveTarget.Track(first.stableItemKey, first.displayTitle, first.displayCreator)

    @Test
    fun scopedEndpointsUseAllMatchingRecordsInTheReportZoneNotTheRecentPage() {
        val records = listOf(
            play("next", "2024-12-31T15:00:00Z"),
            last, play("leap", "2024-02-29T12:00:00Z"), first,
            play("previous", "2023-12-31T14:59:59.999Z")
        )
        for (target in listOf(
            track,
            DeepDiveTarget.Artist(first.stableCreatorKey, first.displayCreator),
            DeepDiveTarget.Album(requireNotNull(first.stableAlbumKey), "合成盤", first.displayCreator)
        )) {
            val report = SpinLogAnalytics.computeDeepDive(
                records, target, tokyo, PeriodSelection.SpecificYear(2024), recentLimit = 1
            )
            assertEquals(listOf(last), report.recentPlays)
            assertEquals(3, report.totalMatchingPlays)
            assertEquals(
                listOf(
                    DetailMilestone("最初", "2024年1月1日 00:00:00"),
                    DetailMilestone("最後", "2024年12月31日 23:59:59")
                ),
                detailMilestones(report)
            )
            assertEquals(2, report.summary.knownSkipCount)
        }
    }

    @Test
    fun singleRecordCombinesEndpointsButCoincidentRecordsStayDistinct() {
        val report = SpinLogAnalytics.computeDeepDive(
            listOf(first), track, tokyo.copy(zoneId = ZoneOffset.UTC)
        )
        assertEquals(
            listOf(DetailMilestone("最初・最後（1件）", "2023年12月31日 15:00:00")),
            detailMilestones(report)
        )
        val duplicateTime = SpinLogAnalytics.computeDeepDive(
            listOf(first, first.copy(recordHash = "other", msPlayed = 100_000L)), track, tokyo
        )
        assertEquals(listOf("最初", "最後"), detailMilestones(duplicateTime).map { it.label })
    }

    @Test
    fun durationAndMediaConditionsExplainMissingAndVisiblePlays() {
        val record = first.copy(msPlayed = 29_999, skipped = null)
        val filtered = SpinLogAnalytics.computeDeepDive(listOf(record), track, tokyo)
        assertTrue(detailMilestones(filtered).isEmpty())
        assertEquals("楽曲・動画  /  30秒以上", detailFilterCaption(filtered.effectiveFilter))

        val unfiltered = SpinLogAnalytics.computeDeepDive(
            listOf(record), track, tokyo.copy(minMsPlayed = 0, includePodcasts = true)
        )
        assertEquals(1, detailMilestones(unfiltered).size)
        assertEquals("楽曲・動画・ポッドキャスト  /  再生時間の制限なし", detailFilterCaption(unfiltered.effectiveFilter))
    }

    private fun play(id: String, time: String, skipped: Boolean? = null) = NormalizedPlaybackRecord(
        recordHash = id,
        playedAtEpochMs = Instant.parse(time).toEpochMilli(),
        msPlayed = 90_000L,
        mediaType = MediaType.TRACK,
        trackName = "架空の駅の夜に灯る青い星と、ひとりで聴いた小さな旋律",
        artistName = "The Imaginary Northern Constellation",
        albumName = "合成盤",
        spotifyTrackUri = null, episodeName = null, showName = null, spotifyEpisodeUri = null,
        audiobookTitle = null, audiobookChapterTitle = null, audiobookUri = null,
        platformRaw = "Synthetic", deviceFamily = DeviceFamily.OTHER, connCountry = null,
        reasonStart = null, reasonEnd = null, shuffle = null, skipped = skipped,
        offline = null, incognitoMode = null
    )
}
