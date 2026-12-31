package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.analytics.MonthComparison
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val boundTime = DateTimeFormatter.ofPattern("d日 HH:mm:ss.SSS XXX", Locale.JAPAN)

internal fun TrendBarEntry.comparisonReading(filter: AnalyticsFilter) = calendarPoint?.let {
    MonthComparison.read(it, filter, archiveStart, archiveEnd)
}

internal fun MonthComparison.Reading.comparisonDetail(filter: AnalyticsFilter): String = buildString {
    if (clipped) {
        val time = boundTime.withZone(filter.zoneId)
        append("一部期間：${time.format(start)} ～ ${time.format(endInclusive)}\n")
    }
    val mean = meanMs
    append("1回平均：")
    append(when {
        mean == null -> "対象なし"
        mean == 0L && durationMs > 0L -> "1ミリ秒未満"
        else -> exactDuration(mean)
    })
}

private val shortBound = DateTimeFormatter.ofPattern("M/d HH:mm", Locale.JAPAN)

internal fun shortMonthBounds(reading: MonthComparison.Reading, filter: AnalyticsFilter): String {
    val local = shortBound.withZone(filter.zoneId)
    return "一部期間：${local.format(reading.start)} 〜 ${local.format(reading.endInclusive)}"
}

internal fun MonthComparison.Difference.comparisonLabel(precise: Boolean = true): String {
    val duration = if (precise) ::exactDuration else ::listeningDurationLabel
    val time = when {
        durationMs == 0L -> "時間は同じ"
        durationMs > 0L -> "${duration(durationMs)}長い"
        else -> "${duration(-durationMs)}短い"
    }
    val count = if (plays == 0) "回数は同じ" else String.format(
        Locale.US, "%,d回%s", abs(plays), if (plays > 0) "多い" else "少ない"
    )
    return "A面と比べたB面\n$time ・ $count"
}
