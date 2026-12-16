package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

internal sealed interface CalendarRangeOutcome {
    data class Ready(val result: CalendarRangeCompare.Report) : CalendarRangeOutcome
    data object Unavailable : CalendarRangeOutcome
}

@Composable
internal fun CalendarRangeDialog(
    archiveLatestEpochMs: Long?,
    filter: AnalyticsFilter,
    load: (CalendarRangeCompare.Request) -> Flow<CalendarRangeOutcome>,
    onClose: () -> Unit
) {
    // Seed adjacent months from the archive, leaving both windows independently editable.
    val latest = remember(archiveLatestEpochMs, filter.zoneId) {
        archiveLatestEpochMs?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(filter.zoneId)) }
            ?.takeIf { it.year in 2..9999 }
    }
    val previous = latest?.minusMonths(1)
    var aStart by rememberSaveable { mutableStateOf(previous?.atDay(1)?.toString().orEmpty()) }
    var aEnd by rememberSaveable { mutableStateOf(previous?.atEndOfMonth()?.toString().orEmpty()) }
    var bStart by rememberSaveable { mutableStateOf(latest?.atDay(1)?.toString().orEmpty()) }
    var bEnd by rememberSaveable { mutableStateOf(latest?.atEndOfMonth()?.toString().orEmpty()) }
    var submitted by remember { mutableStateOf<CalendarRangeCompare.Request?>(null) }
    var showError by remember { mutableStateOf(false) }
    val request = remember(aStart, aEnd, bStart, bEnd) {
        val a = CalendarRangeCompare.parse(aStart, aEnd)
        val b = CalendarRangeCompare.parse(bStart, bEnd)
        if (a != null && b != null) CalendarRangeCompare.Request(a, b) else null
    }
    val viewingFilter = filter.copy(startEpochMs = null, endEpochMs = null)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("期間を比べる") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("日付は YYYY-MM-DD。開始日・終了日を含みます（${filter.zoneId.id}）。")
                val scope = buildList {
                    add(if (filter.minMsPlayed > 0) "${filter.minMsPlayed / 1000}秒以上" else "すべての再生時間")
                    if (filter.includePodcasts) add("ポッドキャスト含む")
                    if (!filter.includeVideoTracks) add("動画除外")
                    if (filter.includeAudiobooks) add("オーディオブック含む")
                }.joinToString("・")
                Text("ホームなどで選んだ期間に関係なく、ここで指定した2期間を使います。", style = MaterialTheme.typography.bodySmall)
                Text("引き継ぐ条件：$scope", style = MaterialTheme.typography.bodySmall)
                if (latest != null && previous != null) {
                    TextButton(onClick = {
                        aStart = previous.atDay(1).toString()
                        aEnd = previous.atEndOfMonth().toString()
                        bStart = latest.atDay(1).toString()
                        bEnd = latest.atEndOfMonth().toString()
                        submitted = null
                        showError = false
                    }) { Text("最新の記録月とその前月") }
                    TextButton(onClick = {
                        aStart = LocalDate.of(latest.year - 1, 1, 1).toString()
                        aEnd = LocalDate.of(latest.year - 1, 12, 31).toString()
                        bStart = LocalDate.of(latest.year, 1, 1).toString()
                        bEnd = LocalDate.of(latest.year, 12, 31).toString()
                        submitted = null
                        showError = false
                    }) { Text("最新の記録年とその前年") }
                }
                DateField("A面の開始日", aStart) { aStart = it; showError = false; submitted = null }
                DateField("A面の終了日", aEnd) { aEnd = it; showError = false; submitted = null }
                DateField("B面の開始日", bStart) { bStart = it; showError = false; submitted = null }
                DateField("B面の終了日", bEnd) { bEnd = it; showError = false; submitted = null }
                if (showError) Text("有効な日付を、開始日から終了日の順に入れてください。", color = MaterialTheme.colorScheme.error)
                submitted?.let { snapshot ->
                    key(snapshot, viewingFilter) {
                        val flow = remember(snapshot, viewingFilter) { load(snapshot) }
                        val outcome by flow.collectAsStateWithLifecycle(initialValue = null)
                        HorizontalDivider()
                        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            when (val result = outcome) {
                                null -> Text("集計中…")
                                CalendarRangeOutcome.Unavailable -> Text("この範囲を集計できませんでした。")
                                is CalendarRangeOutcome.Ready -> {
                                    RangeSide("A面", result.result.a)
                                    RangeSide("B面", result.result.b)
                                    result.result.difference?.let { d ->
                                        Text("B − A：${signed(d.plays.toLong(), "件")}・${signedDuration(d.durationMs)}",
                                            style = MaterialTheme.typography.titleMedium)
                                    } ?: Text("記録がない期間は観測範囲が不明なため、差は表示しません。")
                                    Text("取り込んだ履歴の合計です。日数で補正していません。重なる日はそれぞれに含まれます。",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                showError = request == null
                submitted = request
            }) { Text("比較する") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("閉じる") } }
    )
}

@Composable
private fun DateField(label: String, value: String, onEdit: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = { onEdit(it.take(10)) }, singleLine = true,
        label = { Text(label) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    )
}

@Composable
private fun RangeSide(label: String, reading: CalendarRangeCompare.Reading) {
    Text(label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    Text(
        if (reading.known) "${reading.plays}件・${exactRangeDuration(reading.durationMs)}"
        else "該当する履歴なし（観測範囲不明）"
    )
}

private fun signed(n: Long, unit: String): String = (if (n > 0) "+" else "") + n + unit
private fun signedDuration(ms: Long): String = (if (ms > 0) "+" else if (ms < 0) "−" else "") +
    exactRangeDuration(kotlin.math.abs(ms))

private fun exactRangeDuration(ms: Long): String = if (ms % 1000L == 0L) {
    "${ms / 1000}秒"
} else {
    "${ms / 1000}.${(ms % 1000).toString().padStart(3, '0')}秒"
}
