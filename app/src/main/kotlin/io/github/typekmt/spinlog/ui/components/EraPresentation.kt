package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val eraDayLabel: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu/M/d", Locale.JAPAN)

internal fun eraRange(window: CalendarRangeCompare.Window): String {
    val a = window.start
    val b = window.endInclusive
    return when {
        a == b -> eraDayLabel.format(a)
        a.year == b.year && a.dayOfYear == 1 && b.dayOfYear == b.lengthOfYear() -> "${a.year}年"
        a.year == b.year && a.month == b.month && a.dayOfMonth == 1 && b.dayOfMonth == b.lengthOfMonth() ->
            "${a.year}年${a.monthValue}月"
        a.year == b.year -> "${eraDayLabel.format(a)}〜${b.monthValue}/${b.dayOfMonth}"
        else -> "${eraDayLabel.format(a)}〜${eraDayLabel.format(b)}"
    }
}

internal fun eraCoverage(
    reading: ListeningEraCompare.Reading,
    archiveStart: LocalDate?,
    archiveEnd: LocalDate?
): String = buildString {
    append("${reading.calendarDays}日間")
    if (!reading.known) {
        append("・履歴なし（不明）")
        return@buildString
    }
    append("・記録${reading.archivedDays}日")
    if (archiveStart != null && reading.window.start < archiveStart) {
        append("・取込は${eraDayLabel.format(archiveStart)}から")
    }
    if (archiveEnd != null && reading.window.endInclusive > archiveEnd) {
        append("・取込は${eraDayLabel.format(archiveEnd)}まで")
    }
}

internal fun eraCaution(report: ListeningEraCompare.Report): String? = when {
    !report.comparable -> "履歴のない期間は0とせず、差を表示しません。"
    !report.equalCalendarDays -> "期間の日数が違います。比較は1日平均ではなく合計です。"
    report.a.archivedDays != report.b.archivedDays -> "記録のある日数が違います。比較は合計です。"
    else -> null
}

/** A common scale for both totals. Unknown is not a zero-length bar. */
internal fun eraBarFraction(reading: ListeningEraCompare.Reading, other: ListeningEraCompare.Reading): Float? =
    if (!reading.known || !other.known) null
    else trendFraction(reading.total.durationMs, maxOf(reading.total.durationMs, other.total.durationMs))

internal fun eraFeatureTitle(driver: ListeningEraCompare.Driver): String = when (driver.origin) {
    ListeningEraCompare.Origin.RETURNED -> driver.daysSincePrevious?.let { "${it}日ぶりの再会" } ?: "久しぶりの一曲"
    ListeningEraCompare.Origin.FIRST_IN_ARCHIVE -> "履歴に初登場"
    else -> when {
        driver.deltaMs != 0L -> "合計 ${eraSignedTime(driver.deltaMs)}"
        driver.deltaPlays > 0 -> "合計 ＋${driver.deltaPlays}件"
        driver.deltaPlays < 0 -> "合計 −${-driver.deltaPlays}件"
        else -> "合計は同じ"
    }
}

internal fun eraSignedTime(deltaMs: Long, precise: Boolean = false): String {
    val sign = when {
        deltaMs > 0L -> "＋"
        deltaMs < 0L -> "−"
        else -> ""
    }
    val value = kotlin.math.abs(deltaMs)
    return sign + if (precise) exactDuration(value) else listeningDurationLabel(value)
}

internal fun eraEvidence(driver: ListeningEraCompare.Driver): ListeningEraCompare.Evidence? =
    (driver.firstObservedInB ?: driver.b?.first ?: driver.a?.last)?.takeIf { it.recordHash.isNotBlank() }

/** Adjacent complete calendar windows ending on the latest day with a record, not "today". */
internal fun eraFourWeekPair(last: LocalDate): CalendarRangeCompare.Request? {
    if (last.year !in 1..9999 || last.toEpochDay() < LocalDate.of(1, 1, 1).toEpochDay() + 55L) return null
    return CalendarRangeCompare.Request(
        CalendarRangeCompare.Window(last.minusDays(55), last.minusDays(28)),
        CalendarRangeCompare.Window(last.minusDays(27), last)
    )
}
