package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class DetailMilestone(val label: String, val timestamp: String)

private val recordTime = DateTimeFormatter.ofPattern("uuuu年M月d日 HH:mm:ss", Locale.JAPAN)

// Only the full, filtered report can establish the endpoints. The recent list is capped.
internal fun detailMilestones(report: DeepDiveReport): List<DetailMilestone> {
    fun at(epochMs: Long) = recordTime.format(
        Instant.ofEpochMilli(epochMs).atZone(report.effectiveFilter.zoneId)
    )
    val first = report.firstPlayedEpochMs
    val last = report.lastPlayedEpochMs
    if (report.totalMatchingPlays == 0) return emptyList()
    if (report.totalMatchingPlays == 1 && first != null && first == last) {
        return listOf(DetailMilestone("最初・最後（1件）", at(first)))
    }
    return buildList {
        first?.let { add(DetailMilestone("最初", at(it))) }
        last?.let { add(DetailMilestone("最後", at(it))) }
    }
}

internal fun detailFilterCaption(filter: AnalyticsFilter): String {
    val media = buildList {
        add("楽曲")
        if (filter.includeVideoTracks) add("動画")
        if (filter.includePodcasts) add("ポッドキャスト")
        if (filter.includeAudiobooks) add("オーディオブック")
    }
    val minimum = when {
        filter.minMsPlayed == 0L -> "再生時間の制限なし"
        filter.minMsPlayed % 1_000L == 0L -> "${filter.minMsPlayed / 1_000L}秒以上"
        else -> "${filter.minMsPlayed}ミリ秒以上"
    }
    return "${media.joinToString("・")}  /  $minimum"
}

/** Uses the report's full, filtered calendar buckets, never the limited recent-play page. */
internal data class DetailHighlight(
    val activeMonths: Int,
    val peak: String?,
    val firstAndLast: String?
)

private val shortDate = DateTimeFormatter.ofPattern("uuuu/M/d", Locale.JAPAN)

internal fun detailHighlight(report: DeepDiveReport): DetailHighlight? {
    if (report.totalMatchingPlays == 0) return null
    fun date(epoch: Long): String = shortDate.format(
        Instant.ofEpochMilli(epoch).atZone(report.effectiveFilter.zoneId)
    )

    val first = report.firstPlayedEpochMs?.let(::date)
    val last = report.lastPlayedEpochMs?.let(::date)
    val endpoints = when {
        first == null || last == null -> null
        first == last -> "記録日  $first"
        else -> "最初 $first  →  最後 $last"
    }
    // First and last months can be partial. This is a peak in the selected records,
    // not a comparison of normalized rates or a claim of complete coverage.
    val months = report.monthlyTrends
    val most = months.maxByOrNull { it.playCount }
    val peak = if (months.size > 1 && most != null && most.playCount > 0) {
        val tied = months.count { it.playCount == most.playCount }
        val n = String.format(Locale.JAPAN, "%,d", most.playCount)
        when (tied) {
            1 -> "最多は${most.year}年${most.month}月の${n}回"
            months.size -> "記録のある各月で${n}回ずつ"
            else -> "${tied}か月が${n}回で同率最多"
        }
    } else null
    return DetailHighlight(months.size, peak, endpoints)
}
