package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.analytics.CalendarTrend
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import java.time.YearMonth
import java.util.Locale

data class TrendBarEntry(
    val shortLabel: String,
    val fullLabel: String,
    val playCount: Int,
    val totalMsPlayed: Long,
    val month: YearMonth? = null,
    val unknown: Boolean = false,
    val calendarPoint: CalendarTrend.Point? = null,
    val archiveStart: Long? = null,
    val archiveEnd: Long? = null
) {
    val valueLabel: String get() = when {
        unknown -> "観測範囲不明"
        playCount == 0 -> "取込内 0件"
        else -> String.format(Locale.US, "%s / %,d回", exactDuration(totalMsPlayed), playCount)
    }

    val compactValueLabel: String get() = if (unknown || playCount == 0) valueLabel
    else String.format(Locale.US, "%s / %,d回", listeningDurationLabel(totalMsPlayed), playCount)

    fun value(metric: RankingSortMetric) =
        if (metric == RankingSortMetric.BY_TIME) totalMsPlayed else playCount.toLong()
}

internal fun exactDuration(ms: Long) = buildString {
    if (ms >= 3_600_000) append("${ms / 3_600_000}時間")
    if (ms >= 60_000) append("${ms / 60_000 % 60}分")
    append(ms / 1000 % 60)
    if (ms % 1000 != 0L) append("." + (ms % 1000).toString().padStart(3, '0'))
    append("秒")
}

fun calendarTrendEntries(
    buckets: List<MonthlyBucket>,
    filter: AnalyticsFilter,
    archiveStart: Long?,
    archiveEnd: Long?,
    archiveMonths: Set<YearMonth>,
    latestOnly: Boolean = false
): List<TrendBarEntry> = CalendarTrend.project(
    buckets, filter, archiveStart, archiveEnd, archiveMonths, latestOnly
).map { point ->
    val m = point.month
    TrendBarEntry(
        "${m.monthValue}月", "${m.year}年${m.monthValue}月",
        point.bucket?.playCount ?: 0, point.bucket?.totalMsPlayed ?: 0L,
        month = m, unknown = !point.hasArchiveRows,
        calendarPoint = point, archiveStart = archiveStart, archiveEnd = archiveEnd
    )
}

internal fun trendFraction(value: Long, largest: Long): Float =
    if (value <= 0L || largest <= 0L) 0f else (value.toFloat() / largest).coerceIn(0f, 1f)
