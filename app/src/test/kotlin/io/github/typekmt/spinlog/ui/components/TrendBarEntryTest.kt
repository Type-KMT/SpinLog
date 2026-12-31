package io.github.typekmt.spinlog.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class TrendBarEntryTest {
    @Test fun compactReadingKeepsSubsecondPlaybackAndExactValuesAccessible() {
        val a = TrendBarEntry("2月", "2025年2月", 1, 950)
        assertEquals("1秒未満 / 1回", a.compactValueLabel)
        assertEquals("0.950秒 / 1回", a.valueLabel)
        val b = a.copy(totalMsPlayed = 60_009)
        assertEquals("1分0.009秒 / 1回", b.valueLabel)
        assertEquals(false, b.compactValueLabel.contains(".009"))
        assertEquals("観測範囲不明", b.copy(unknown = true).compactValueLabel)
    }

    @Test fun zeroAndMissingAreNotSmallPositiveBars() {
        assertEquals(0f, trendFraction(0, 100), 0f)
        assertEquals(0f, trendFraction(0, 0), 0f)
        assertEquals(0.001f, trendFraction(1, 1000), 0.000001f)
        val empty = TrendBarEntry("", "", 0, 0)
        assertEquals("観測範囲不明", empty.copy(unknown = true).valueLabel)
        assertEquals("取込内 0件", empty.valueLabel)
        assertEquals("0秒 / 1回", empty.copy(playCount = 1).valueLabel)
        assertEquals("1分0.009秒 / 1回", empty.copy(playCount = 1, totalMsPlayed = 60_009).valueLabel)
    }
}
