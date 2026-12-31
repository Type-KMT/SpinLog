package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import io.github.typekmt.spinlog.core.analytics.ListeningSessions
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

internal sealed interface SessionOutcome {
    data class Ready(val report: ListeningSessions.Report) : SessionOutcome
    data object Unavailable : SessionOutcome
}
private val sessionDate = DateTimeFormatter.ofPattern("uuuu年M月d日 HH:mm", Locale.JAPAN)
private val sessionTime = DateTimeFormatter.ofPattern("HH:mm", Locale.JAPAN)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningSessionsCard(
    filter: AnalyticsFilter,
    active: Boolean,
    gap: ListeningSessions.Gap,
    outcome: SessionOutcome?,
    onActive: (Boolean) -> Unit,
    onGap: (ListeningSessions.Gap) -> Unit
) {
    var expanded by rememberSaveable(filter, gap) { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("再生のまとまり", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (!active) {
                Text("近い時刻の記録をまとめて、その日に聴いた流れを振り返れます。")
                TextButton(onClick = { onActive(true) }) { Text("区切りを表示") }
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ListeningSessions.Gap.entries.forEach { option ->
                        FilterChip(selected = gap == option, onClick = { onGap(option) },
                            label = { Text("${option.minutes}分") })
                    }
                }
                Text(
                    "絞り込みに合う再生終了時刻を、${gap.minutes}分を超える間隔で分けた目安です。連続して聴いた時間ではありません（${filter.zoneId.id}）。",
                    style = MaterialTheme.typography.bodySmall
                )
                when (val r = outcome) {
                    null -> Text("集計中…")
                    SessionOutcome.Unavailable -> Text("この範囲を集計できませんでした。")
                    is SessionOutcome.Ready -> {
                        val report = r.report
                        if (report.count == 0) Text("条件に合う記録がありません。")
                        else Text("${report.count}まとまり", style = MaterialTheme.typography.titleMedium)
                        val shown = if (expanded) report.newest else report.newest.take(3)
                        shown.forEachIndexed { index, session ->
                            if (index > 0) HorizontalDivider()
                            val start = Instant.ofEpochMilli(session.firstEndMs).atZone(filter.zoneId)
                            val end = Instant.ofEpochMilli(session.lastEndMs).atZone(filter.zoneId)
                            val showZoneOffset = start.offset != end.offset
                            val startText = sessionDate.format(start) + if (showZoneOffset) " (${start.offset})" else ""
                            val endText = (if (start.toLocalDate() == end.toLocalDate()) sessionTime else sessionDate).format(end) +
                                if (showZoneOffset) " (${end.offset})" else ""
                            Text(if (session.firstEndMs == session.lastEndMs) startText else "$startText ～ $endText",
                                style = MaterialTheme.typography.titleSmall)
                            Text("${session.playRows}件・再生時間の合計 ${listeningDurationLabel(session.playedMs)}")
                            if (session.verifiedTrackRows > 0) {
                                Text(
                                    "配信IDを確認できる${session.verifiedTrackRows}件のうち、2回目以降の同じ曲：${session.additionalTrackPlays}件",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        if (report.newest.size > 3) {
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(if (expanded) "最新3件に戻す" else "最新${report.newest.size}件を見る")
                            }
                        }
                    }
                }
                TextButton(onClick = { onActive(false) }) { Text("閉じる") }
            }
        }
    }
}
