package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class EraPresentationTest {
    private val january = CalendarRangeCompare.Window(LocalDate.parse("2025-01-01"), LocalDate.parse("2025-01-31"))
    private val february = CalendarRangeCompare.Window(LocalDate.parse("2025-02-01"), LocalDate.parse("2025-02-28"))
    private val report = (ListeningEraCompare.measure(
        eraDemoRows(), AnalyticsFilter(zoneId = ZoneId.of("Asia/Tokyo")),
        CalendarRangeCompare.Request(january, february)
    ) as ListeningEraCompare.Outcome.Ready).report

    @Test fun actualGapIsTheHeadlineAndBothDaysRemainAddressable() {
        val returnSong = checkNotNull(report.featuredReturn)
        assertEquals("140日ぶりの再会", eraFeatureTitle(returnSong))
        assertEquals("169日ぶりの再会", eraFeatureTitle(returnSong.copy(daysSincePrevious = 169L)))
        assertEquals("demo-2", returnSong.beforeB?.recordHash)
        assertEquals("demo-9", eraEvidence(returnSong)?.recordHash)
        assertNull(eraEvidence(returnSong.copy(firstObservedInB = ListeningEraCompare.Evidence(" ", 1L))))
        assertEquals("履歴に初登場", eraFeatureTitle(report.drivers.first {
            it.origin == ListeningEraCompare.Origin.FIRST_IN_ARCHIVE
        }))
    }

    @Test fun fallbackDescribesSignedChangeInsteadOfInferringAReason() {
        val departed = report.drivers.first { it.b == null && it.a!!.total.plays == 3 }
        assertEquals("合計 −9分6秒", eraFeatureTitle(departed))
        val back = checkNotNull(report.featuredReturn).copy(origin = ListeningEraCompare.Origin.SEEN_BEFORE)
        assertEquals("合計 ＋11分51秒", eraFeatureTitle(back))
        assertEquals("合計 ＋3件", eraFeatureTitle(back.copy(b = back.b!!.copy(total = ListeningEraCompare.Totals(3, 0)))))
    }

    @Test fun differentLengthsAndArchiveBoundsAreNotLost() {
        assertEquals("2025年1月", eraRange(january))
        assertEquals("2025年2月", eraRange(february))
        assertTrue(eraCaution(report)!!.contains("日数が違います"))
        assertEquals("28日間・記録5日・取込は2025/2/24まで",
            eraCoverage(report.b, null, LocalDate.parse("2025-02-24")))
        assertEquals("31日間・記録4日・取込は2025/1/4から",
            eraCoverage(report.a, LocalDate.parse("2025-01-04"), null))
    }

    @Test fun barsShareScaleAndUnknownCannotLookLikeZero() {
        fun reading(ms: Long) = report.a.copy(total = ListeningEraCompare.Totals(1, ms))
        assertEquals(0.5f, eraBarFraction(reading(100), reading(200))!!, 0f)
        assertEquals(1f, eraBarFraction(reading(200), reading(100))!!, 0f)
        assertEquals(0f, eraBarFraction(reading(0), reading(0))!!, 0f)
        val unknown = reading(0).copy(archivedRows = 0, archivedDays = 0)
        assertNull(eraBarFraction(unknown, reading(0)))
        assertNull(eraBarFraction(reading(0), unknown))
        assertTrue(eraCoverage(unknown, null, null).contains("不明"))
        assertTrue(eraCaution(report.copy(a = unknown))!!.contains("差を表示しません"))
    }

    @Test fun subsecondDifferenceKeepsSignAndExactDisclosure() {
        assertEquals("0秒", eraSignedTime(0))
        assertEquals("−1秒未満", eraSignedTime(-1))
        assertEquals("＋1秒未満", eraSignedTime(999))
        assertEquals("＋0.999秒", eraSignedTime(999, precise = true))
        assertEquals("−3分42秒", eraSignedTime(-222_023L))
        assertEquals("−3分42.023秒", eraSignedTime(-222_023L, precise = true))
    }

    @Test fun fourWeeksUseArchiveDateAcrossLeapDayWithoutOverlap() {
        val last = LocalDate.parse("2024-03-10")
        val pair = checkNotNull(eraFourWeekPair(last))
        assertEquals(last, pair.b.endInclusive)
        assertEquals(pair.a.endInclusive.plusDays(1), pair.b.start)
        assertEquals(last.minusDays(55), pair.a.start)
        assertEquals(last.minusDays(27), pair.b.start)
        assertEquals("2024/2/12〜3/10", eraRange(pair.b))
        assertNull(eraFourWeekPair(LocalDate.of(1, 1, 9)))
        assertNull(eraFourWeekPair(LocalDate.MAX))
    }

    @Test fun fullYearAndCrossYearLabelsDoNotConfuseWindows() {
        assertEquals("2024年", eraRange(CalendarRangeCompare.parse("2024-01-01", "2024-12-31")!!))
        assertEquals("2024/12/31〜2025/1/1", eraRange(CalendarRangeCompare.parse("2024-12-31", "2025-01-01")!!))
        assertEquals("2025/1/1", eraRange(CalendarRangeCompare.parse("2025-01-01", "2025-01-01")!!))
    }
}
