package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.SummaryStats
import java.util.Locale
import io.github.typekmt.spinlog.core.model.PeriodSelection
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Whole-second display without rounding a short, positive listen down to "0分". */
internal fun listeningDurationLabel(ms: Long): String {
    if (ms < 0L) return "不明"
    if (ms == 0L) return "0秒"
    if (ms in 1L..999L) return "1秒未満"
    val seconds = ms / 1000
    val minutes = seconds / 60 % 60
    return buildString {
        if (seconds >= 3600) append(String.format(Locale.US, "%,d時間", seconds / 3600))
        if (minutes > 0) append("${minutes}分")
        if (seconds % 60 > 0) append("${seconds % 60}秒")
    }
}

internal fun skipRateLabel(summary: SummaryStats): String {
    val rate = summary.skipRate ?: return "スキップ率：判定できる記録なし"
    return String.format(
        Locale.US, "スキップ率 %.1f%%（判定できた%,d件中%,d件）",
        rate * 100, summary.knownSkipCount, summary.skipCount
    )
}

internal fun rankingValueLabels(item: RankedItem, metric: RankingSortMetric): Pair<String, String> {
    val time = listeningDurationLabel(item.totalMsPlayed)
    val count = String.format(Locale.US, "%,d回", item.playCount)
    return if (metric == RankingSortMetric.BY_TIME) time to count else count to time
}

private val archiveNoteDate = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US)

internal fun customArchiveNote(
    selected: PeriodSelection.CustomRange,
    zone: ZoneId,
    archiveFirstMs: Long?,
    archiveLastMs: Long?
): String? {
    val first = archiveFirstMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: return null
    val last = archiveLastMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: return null
    if (selected.last < first || selected.first > last) return "取込履歴の範囲外"
    if (selected.first >= first && selected.last <= last) return null
    val from = maxOf(first, selected.first).format(archiveNoteDate)
    val through = minOf(last, selected.last).format(archiveNoteDate)
    return "取込範囲は一部（$from 〜 $through）"
}
