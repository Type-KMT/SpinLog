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
