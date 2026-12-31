package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetailHighlightTest {
    private val tokyo = AnalyticsFilter(zoneId = ZoneId.of("Asia/Tokyo"))
    private val first = NormalizedPlaybackRecord(
        "a", Instant.parse("2023-12-31T15:00:00Z").toEpochMilli(), 50_000L,
        MediaType.TRACK, "架空の北風", "架空の冬楽団", "架空の雪原",
        null, null, null, null, null, null, null, "Synthetic", DeviceFamily.OTHER,
        null, null, null, null, null, null, null
    )
    private val feb = first.copy(recordHash = "b", playedAtEpochMs = Instant.parse("2024-02-25T12:00:00Z").toEpochMilli())
    private val june = first.copy(recordHash = "c", playedAtEpochMs = Instant.parse("2024-06-29T21:00:00Z").toEpochMilli())
    private val track = DeepDiveTarget.Track(first.stableItemKey, first.displayTitle, first.displayCreator)

    private fun highlight(vararg plays: NormalizedPlaybackRecord, target: DeepDiveTarget = track) =
        detailHighlight(SpinLogAnalytics.computeDeepDive(
            plays.toList(), target, tokyo, PeriodSelection.SpecificYear(2024), recentLimit = 1
        ))

    @Test fun scopedPeakIsNotInferredFromLastPageOrOtherYearsOrShortRecords() {
        val outside = first.copy(recordHash = "old", playedAtEpochMs = first.playedAtEpochMs - 1)
        val short = june.copy(recordHash = "short", msPlayed = 29_999L)
        for (target in listOf(
            track, DeepDiveTarget.Artist(first.stableCreatorKey, first.displayCreator),
            DeepDiveTarget.Album(requireNotNull(first.stableAlbumKey), "架空の雪原", first.displayCreator)
        )) {
            assertEquals(
                DetailHighlight(3, "最多は2024年2月の2回", "最初 2024/1/1  →  最後 2024/6/30"),
                highlight(june, outside, first, short, feb, feb.copy(recordHash = "b2"), target = target)
            )
        }
    }

    @Test fun tiesAreExplicitInsteadOfChoosingTheFirstOccurrence() {
        assertEquals("記録のある各月で1回ずつ", highlight(first, feb)?.peak)
        assertEquals("2か月が2回で同率最多", highlight(
            first, feb, june, feb.copy(recordHash = "b2"), june.copy(recordHash = "c2")
        )?.peak)
    }

    @Test fun noPeakForOneMonthAndNoHighlightsForEmptyPeriod() {
        assertEquals(DetailHighlight(1, null, "記録日  2024/1/1"), highlight(first))
        assertNull(highlight(first.copy(msPlayed = 1)))
    }
}
