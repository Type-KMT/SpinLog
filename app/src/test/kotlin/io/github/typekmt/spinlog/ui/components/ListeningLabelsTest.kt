package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.SummaryStats
import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningLabelsTest {
    @Test
    fun positiveShortListensNeverAppearAsZero() {
        assertEquals("0秒", listeningDurationLabel(0L))
        assertEquals("1秒未満", listeningDurationLabel(1L))
        assertEquals("1秒未満", listeningDurationLabel(999L))
        assertEquals("24秒", listeningDurationLabel(24_001L))
        assertEquals("59秒", listeningDurationLabel(59_999L))
        assertEquals("1分", listeningDurationLabel(60_000L))
    }

    @Test
    fun durationsStayInHoursAndOmitOnlyEmptyUnits() {
        assertEquals("1時間", listeningDurationLabel(3_600_000L))
        assertEquals("1時間1秒", listeningDurationLabel(3_601_000L))
        assertEquals("1時間23分45秒", listeningDurationLabel(5_025_000L))
        assertEquals("1,000時間", listeningDurationLabel(3_600_000_000L))
    }

    @Test
    fun rankingOrderChangesEmphasisNotUnderlyingValuesOrIdentities() {
        val item = RankedItem("fictional-key", "架空の長い曲名".repeat(20), "Fictional Artist", null, 1234, 61000)
        assertEquals("1分1秒" to "1,234回", rankingValueLabels(item, RankingSortMetric.BY_TIME))
        assertEquals("1,234回" to "1分1秒", rankingValueLabels(item, RankingSortMetric.BY_PLAYS))
        assertEquals("fictional-key", item.key)
    }

    @Test
    fun skipRateShowsKnownDenominatorAndNotAFakeZero() {
        val summary = SummaryStats(9, 90_000L, 1, 1, 1, 1, 4, null, null)
        assertEquals("スキップ率 25.0%（判定できた4件中1件）", skipRateLabel(summary))
        assertEquals(
            "スキップ率：判定できる記録なし",
            skipRateLabel(summary.copy(skipCount = 0, knownSkipCount = 0))
        )
    }
}
