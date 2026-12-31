package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.analytics.ListeningStories
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import java.time.format.DateTimeFormatter
import java.util.Locale

private val journalDate = DateTimeFormatter.ofPattern("uuuu年M月d日", Locale.JAPAN)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListeningStoriesCard(
    report: ListeningStories.Report,
    onOpenTrack: (DeepDiveTarget.Track) -> Unit,
    displayNames: (ListeningStories.Track) -> Pair<String, String?> =
        { it.target.displayTitle to it.target.displaySubtitle },
    openMoment: ((epochMs: Long, recordHash: String) -> Unit)? = null
) {
    var showReturns by rememberSaveable(report.filter) { mutableStateOf(false) }
    var showChapters by rememberSaveable(report.filter) { mutableStateOf(false) }
    var details by rememberSaveable(report.filter) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            JournalHeading("聴いた日々")
            if (report.calendarOrderUnsupported) {
                JournalNote("この期間は時差の切替で暦日が逆戻りするため、日数・曲の再会・年別のしおりは表示しません。")
                return@Column
            }
            val start = report.firstArchiveDate
            val end = report.lastArchiveDate
            if (start != null && end != null) {
                JournalNote("${eraDayLabel.format(start)} 〜 ${eraDayLabel.format(end)}")
            }
            if (report.plays == 0) {
                Text("この期間に条件と一致する楽曲の記録がありません。", style = typography.bodyMedium)
                return@Column
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val total = count(report.totalReturns.toLong())
                if (report.returns.isEmpty()) {
                    JournalNote("この期間に再会の条件を満たす記録はありません。")
                } else {
                    val visible = if (showReturns) report.returns else report.returns.take(1)
                    for (item in visible) {
                        val names = displayNames(item.track)
                        Text("${count(item.gapDays)}日ぶりの再会",
                            Modifier.semantics { heading() }, style = typography.headlineSmall, color = colors.primary)
                        TrackButton(names) { onOpenTrack(item.track.target) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val previous = item.previousEvidence
                            val current = item.returnEvidence
                            val previousLabel = "前回 ${eraDayLabel.format(item.previous)}"
                            val currentLabel = "今回 ${eraDayLabel.format(item.date)}"
                            if (openMoment != null && previous != null) {
                                FilledTonalButton(onClick = { openMoment(previous.epochMs, previous.recordHash) }) {
                                    Text(previousLabel)
                                }
                            } else JournalNote(previousLabel)
                            if (openMoment != null && current != null) {
                                FilledTonalButton(onClick = { openMoment(current.epochMs, current.recordHash) }) {
                                    Text(currentLabel)
                                }
                            } else JournalNote(currentLabel)
                        }
                        val follow = item.followUp
                        if (follow == null) {
                            JournalNote("対象範囲はこの日までです。")
                        } else {
                            val cover = if (follow.fullWindowElapsed) "翌日から28暦日" else
                                "翌日から${journalDate.format(follow.through)}まで（途中）"
                            JournalNote(
                                if (follow.musicDays == 0) "$cover：条件に合う再生記録なし。"
                                else "$cover：音楽の記録${follow.musicDays}日中、${follow.trackDays}日にこの曲を再生。"
                            )
                        }
                        if (item != visible.last()) HorizontalDivider()
                    }
                    if (report.returns.size > 1) {
                        JournalButton(
                            if (showReturns) "最新の1件だけに戻す" else "新しい順に${report.returns.size}件を見る（該当${total}件）"
                        ) { showReturns = !showReturns }
                    }
                    JournalNote("取込履歴にある記録の間隔です。")
                }
            }

            JournalButton(if (details) "集計条件を閉じる" else "再会と集計の条件") { details = !details }
            if (details) {
                JournalNote(buildString {
                    append("再生終了日で集計（${report.filter.zoneId.id}）。")
                    append(if (report.filter.includeVideoTracks) "楽曲・音楽動画" else "楽曲")
                    if (report.filter.minMsPlayed > 0L) append("・${exactDuration(report.filter.minMsPlayed)}以上")
                    append("。取り込んだ記録のみ。")
                })
                JournalNote(
                    "ここでは以前に${ListeningStories.PRIOR_TRACK_DAYS}日以上記録がある曲に絞り、" +
                        "同じ配信IDの前回記録から${ListeningStories.RETURN_GAP_DAYS}日以上空くと再会です。" +
                        "以前の再生日・再会の再生・その後の集計は${exactDuration(report.returnMinimumMs)}以上。" +
                        "選択期間より前も参照し、短い再生でも間隔を区切ります。"
                )
                JournalNote("年の代表曲は配信IDありの再生時間順（同時間なら回数順）。記録がある年だけを表示します。")
            }
            if (report.withoutTrackUri > 0) {
                JournalNote("配信ID不明の${count(report.withoutTrackUri.toLong())}件は日数・合計に含め、再会と代表曲からは除外。")
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.secondaryContainer,
                contentColor = colors.onSecondaryContainer,
                shape = MaterialTheme.shapes.large
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${count(report.musicDays.toLong())}日", style = typography.headlineMedium)
                    Text("音楽の記録がある日・${count(report.plays.toLong())}件", style = typography.bodyMedium)
                    report.recentStreak?.let { StreakLine("最後の記録日まで", it) }
                    report.longestStreak?.takeIf { it != report.recentStreak }?.let { StreakLine("最長", it) }
                }
            }
            JournalHeading("年ごとのしおり")
            val visible = if (showChapters) report.chapters else report.chapters.take(1)
            for (chapter in visible) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "${chapter.year}年" + if (chapter.partialYear) "（一部期間）" else "",
                        style = typography.titleMedium
                    )
                    Text(
                        "${count(chapter.musicDays.toLong())}日 · ${count(chapter.plays.toLong())}件 · ${listeningDurationLabel(chapter.durationMs)}",
                        style = typography.bodyMedium
                    )
                    chapter.topTrack?.let { best ->
                        JournalNote("代表曲：${listeningDurationLabel(best.durationMs)} · ${count(best.plays.toLong())}件")
                        TrackButton(displayNames(best.track)) { onOpenTrack(best.track.target) }
                    }
                }
            }
            if (report.chapters.size > 1) {
                JournalButton(
                    if (showChapters) "最新の1年だけに戻す" else "新しい順に${report.chapters.size}年分を見る（該当${report.totalChapters}年）"
                ) { showChapters = !showChapters }
            }
        }
    }
}

@Composable
private fun StreakLine(label: String, streak: ListeningStories.Streak) {
    val first = journalDate.format(streak.first)
    val last = journalDate.format(streak.last)
    val range = if (first == last) first else "$first ～ $last"
    Text("$label：${count(streak.days)}暦日連続\n$range", style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun JournalHeading(label: String) {
    Text(label, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun JournalNote(label: String) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun JournalButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
}

@Composable
private fun TrackButton(names: Pair<String, String?>, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Text(names.first, style = MaterialTheme.typography.titleMedium)
            names.second?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text("曲の詳細を開く", style = MaterialTheme.typography.labelMedium)
        }
    }
}

private fun count(value: Long): String = String.format(Locale.JAPAN, "%,d", value)
