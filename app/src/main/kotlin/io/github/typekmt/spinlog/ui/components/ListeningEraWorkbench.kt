package io.github.typekmt.spinlog.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val eraDate = DateTimeFormatter.ofPattern("uuuu年M月d日", Locale.JAPAN)
private val momentDate = DateTimeFormatter.ofPattern("uuuu年M月d日 HH:mm:ss.SSS xxx", Locale.JAPAN)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningEraWorkbench(
    latestEpochMs: Long?,
    filter: AnalyticsFilter,
    load: (CalendarRangeCompare.Request) -> Flow<ListeningEraCompare.Outcome>,
    aliases: (DeepDiveTarget.Track) -> Pair<String, String?>,
    moment: @Composable (ListeningEraCompare.Evidence) -> Unit,
    demo: Boolean = false,
    onClose: () -> Unit
) {
    val latest = remember(latestEpochMs, filter.zoneId) {
        latestEpochMs?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(filter.zoneId)) }
            ?.takeIf { it.year in 2..9999 }
    }
    val prev = latest?.minusMonths(1)
    var startA by rememberSaveable { mutableStateOf(prev?.atDay(1)?.toString().orEmpty()) }
    var finishA by rememberSaveable { mutableStateOf(prev?.atEndOfMonth()?.toString().orEmpty()) }
    var startB by rememberSaveable { mutableStateOf(latest?.atDay(1)?.toString().orEmpty()) }
    var finishB by rememberSaveable { mutableStateOf(latest?.atEndOfMonth()?.toString().orEmpty()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var submitted by rememberSaveable {
        mutableStateOf(if (prev != null) {
            "${prev.atDay(1)}|${prev.atEndOfMonth()}|${latest.atDay(1)}|${latest.atEndOfMonth()}"
        } else "")
    }
    val run = remember(submitted) {
        val dates = submitted.split('|')
        if (dates.size != 4) null else {
            val a = CalendarRangeCompare.parse(dates[0], dates[1])
            val b = CalendarRangeCompare.parse(dates[2], dates[3])
            if (a != null && b != null && a.endInclusive < b.start) CalendarRangeCompare.Request(a, b) else null
        }
    }
    var dateError by remember { mutableStateOf(false) }
    val normalized = remember(filter) { filter.copy(startEpochMs = null, endEpochMs = null) }
    val comparisonList = key(submitted, normalized) { rememberLazyListState() }
    // Keep the loaded comparison while briefly editing dates or opening the evidence screen.
    val outcome = run?.let { submittedRange ->
        key(submittedRange, normalized) {
            val stream = remember { load(submittedRange) }
            stream.collectAsStateWithLifecycle(initialValue = null).value
        }
    }
    var selected by remember(submitted, normalized) { mutableStateOf<ListeningEraCompare.Evidence?>(null) }

    fun submit() {
        val first = CalendarRangeCompare.parse(startA, finishA)
        val second = CalendarRangeCompare.parse(startB, finishB)
        dateError = first == null || second == null || first.endInclusive >= second.start
        if (!dateError) {
            submitted = "$startA|$finishA|$startB|$finishB"
            editing = false
            selected = null
        }
    }
    fun seed(a: LocalDate, b: LocalDate, c: LocalDate, d: LocalDate) {
        startA = a.toString(); finishA = b.toString()
        startB = c.toString(); finishB = d.toString()
        submit()
    }

    fun restoreSubmittedDates() {
        run?.let {
            startA = it.a.start.toString()
            finishA = it.a.endInclusive.toString()
            startB = it.b.start.toString()
            finishB = it.b.endInclusive.toString()
        }
        dateError = false
    }
    val dismiss = {
        when {
            selected != null -> selected = null
            editing && run != null -> { restoreSubmittedDates(); editing = false }
            else -> onClose()
        }
    }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler(enabled = selected != null || (editing && run != null)) { dismiss() }
        Surface(
            modifier = Modifier.padding(10.dp).widthIn(max = 660.dp).fillMaxWidth().fillMaxHeight(0.96f),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (selected == null) "聴き方の変化" else "その日の記録",
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = dismiss) {
                        Text(if (selected != null || (editing && run != null)) "比較に戻る" else "閉じる")
                    }
                }
                if (demo) Text(
                    "架空データの見本・履歴には保存されません",
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge
                )
                // Keep the saved comparison while drilling into evidence; no network or navigation to Spotify.
                val snapshot = run
                if (snapshot == null || editing) {
                    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            Text("昔と今、聴く曲はどう変わった？", style = MaterialTheme.typography.headlineMedium)
                            Text("同じ曲、新しく出てきた曲、戻ってきた曲。数字だけでなく、その日の記録まで辿れます。",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        item {
                            if (latest != null && prev != null) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(onClick = { seed(prev.atDay(1), prev.atEndOfMonth(), latest.atDay(1), latest.atEndOfMonth()) }) {
                                        Text("記録の最新月と前月")
                                    }
                                    FilledTonalButton(onClick = {
                                        seed(LocalDate.of(latest.year - 1, 1, 1), LocalDate.of(latest.year - 1, 12, 31),
                                            LocalDate.of(latest.year, 1, 1), LocalDate.of(latest.year, 12, 31))
                                    }) { Text("記録の最新年と前年") }
                                }
                            }
                            if (latest != null || run != null) {
                                TextButton(onClick = { restoreSubmittedDates(); editing = !editing }) {
                                    Text(if (editing) "日付入力を閉じる" else "日付を指定する")
                                }
                            }
                        }
                        if (editing || latest == null) item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("前の期間と後の期間を重ねずに指定します（YYYY-MM-DD、両端を含む）。")
                                EraDateField("前の期間・開始日", startA) { startA = it; dateError = false }
                                EraDateField("前の期間・終了日", finishA) { finishA = it; dateError = false }
                                EraDateField("後の期間・開始日", startB) { startB = it; dateError = false }
                                EraDateField("後の期間・終了日", finishB) { finishB = it; dateError = false }
                                FilledTonalButton(onClick = ::submit) { Text("この2期間を比べる") }
                            }
                        }
                        if (dateError) item { Text("日付または期間の順序を確認してください。", color = MaterialTheme.colorScheme.error) }
                    }
                } else key(snapshot, normalized) {
                    val focus = selected
                    if (focus != null) {
                        moment(focus)
                    } else {
                        LazyColumn(state = comparisonList, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            item(key = "intro") {
                                Text("${compactRange(snapshot.a)} と ${compactRange(snapshot.b)}",
                                    style = MaterialTheme.typography.titleMedium)
                                val media = if (normalized.includeVideoTracks) "曲・音楽動画" else "曲のみ"
                                val threshold = if (normalized.minMsPlayed > 0L)
                                    "・${normalized.minMsPlayed / 1000}秒以上" else "・再生時間の下限なし"
                                Text("$media$threshold（${normalized.zoneId.id}）", style = MaterialTheme.typography.bodySmall)
                                val lastRecorded = latestEpochMs?.let { Instant.ofEpochMilli(it).atZone(normalized.zoneId).toLocalDate() }
                                if (lastRecorded != null && snapshot.b.endInclusive > lastRecorded) {
                                    Text("取込履歴は${eraDate.format(lastRecorded)}まで。比較の終了日より手前です。",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { restoreSubmittedDates(); editing = true }) { Text("比べる期間を変える") }
                            }
                            when (val result = outcome) {
                                null -> item(key = "pending") {
                                    Text("曲の記録を照合中…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                }
                                is ListeningEraCompare.Outcome.Ready -> {
                                    val report = result.report
                                    val keyMoment = report.featuredReturn ?: report.drivers.firstOrNull()
                                    val anchor = keyMoment?.firstObservedInB ?: keyMoment?.b?.first ?: keyMoment?.a?.last
                                    if (keyMoment != null && anchor != null) item(key = "featured") {
                                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text("この日の記録からたどる", style = MaterialTheme.typography.labelLarge)
                                                Text(aliases(keyMoment.track).first,
                                                    Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                                                val date = eraDate.format(Instant.ofEpochMilli(anchor.epochMs).atZone(normalized.zoneId))
                                                Text(if (keyMoment.origin == ListeningEraCompare.Origin.RETURNED) "$date・取込履歴上の再会" else date)
                                                FilledTonalButton(onClick = { selected = anchor }) { Text("前後の曲を見る") }
                                                if (keyMoment.origin == ListeningEraCompare.Origin.RETURNED) {
                                                    keyMoment.beforeB?.takeIf { it.recordHash.isNotBlank() }?.let { previous ->
                                                        val previousDate = eraDate.format(Instant.ofEpochMilli(previous.epochMs).atZone(normalized.zoneId))
                                                        TextButton(onClick = { selected = previous }, modifier = Modifier.heightIn(min = 48.dp)) {
                                                            Text("前に聴いた日の記録：$previousDate")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    item(key = "overview") { EraOverview(report) }
                                    if (report.drivers.isNotEmpty()) {
                                        item(key = "driver_heading") {
                                            Text("変化の大きかった曲", Modifier.semantics { heading() },
                                                style = MaterialTheme.typography.titleLarge)
                                            Text("再生時間差の絶対値が大きい順。同じ場合は回数差の絶対値。",
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                        items(report.drivers, key = { it.track.itemKey }) { driver ->
                                            EraDriver(driver, normalized.zoneId, aliases(driver.track)) { selected = it }
                                        }
                                    }
                                    report.reconciliation?.let { reconciliation ->
                                        item(key = "reconciliation") { EraReconciliation(reconciliation, report.shownDrivers) }
                                    }
                                    item(key = "limits") {
                                        Text("配信IDが確認できる曲を照合。IDがない記録は合計だけに含めます。1件の再生時間が24時間を超える値はこの比較から除外します。取り込んだ履歴だけが対象で、再生しなかったことやSpotifyで初めて聴いたことの証明ではありません。",
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                ListeningEraCompare.Outcome.CapacityExceeded -> item(key = "capacity") {
                                    Text("比較の上限を超えました。各期間14,640日以内、照合する配信IDが合計100,000曲以内になるよう範囲を短くしてください。")
                                }
                                ListeningEraCompare.Outcome.InvalidOrder -> item(key = "unavailable") {
                                    Text("この期間を比較できません。前の期間と後の期間が重ならない日付にしてください。")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EraOverview(report: ListeningEraCompare.Report) {
    val colors = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = colors.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (report.a.archivedRows == 0 || report.b.archivedRows == 0) {
                Text("片方に記録がなく、変化は判定できません", style = MaterialTheme.typography.titleLarge)
            } else {
                Text("両方に記録がある曲：${report.sharedTracks}曲", style = MaterialTheme.typography.titleLarge)
                Text("後の期間：取込履歴で初出 ${report.newInArchive}曲・再会 ${report.returned}曲")
                Text("横棒は各期間の合計を100%とした割合です。前後の合計時間の長さを表す棒ではありません。", style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
            EraReading("前の期間", report.a)
            EraReading("後の期間", report.b)
            if (report.a.window.endInclusive.toEpochDay() - report.a.window.start.toEpochDay() !=
                report.b.window.endInclusive.toEpochDay() - report.b.window.start.toEpochDay()) {
                Text("期間の長さが違います。時間は合計で、日数あたりの比較ではありません。",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun EraReading(label: String, reading: ListeningEraCompare.Reading) {
    Text(label, style = MaterialTheme.typography.titleSmall)
    if (reading.archivedRows == 0) {
        Text("観測範囲は不明")
    } else {
        Text("${reading.total.plays}件・${exactDuration(reading.total.durationMs)}")
        val shared = reading.shared
        val exclusive = reading.exclusive
        if (shared != null && exclusive != null) {
            val colors = MaterialTheme.colorScheme
            val fractions = remember(shared, exclusive, reading.unidentified) {
                listOf(shared.durationMs, exclusive.durationMs, reading.unidentified.durationMs)
            }
            if (reading.total.durationMs > 0L) {
                // Scale to exact total. Keep zero at zero and make labels independently readable.
                Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                    var offset = 0f
                    for (i in fractions.indices) {
                        val remaining = (size.width - offset).coerceAtLeast(0f)
                        val length = (fractions[i].toDouble() / reading.total.durationMs * size.width)
                            .toFloat().coerceIn(0f, remaining)
                        if (length > 0f) {
                            val tint = when (i) { 0 -> colors.primary; 1 -> colors.tertiary; else -> colors.outline }
                            drawRect(tint, Offset(offset, 0f), Size(length, size.height))
                            offset += length
                        }
                    }
                }
            }
            Text("両方にある曲 ${exactDuration(shared.durationMs)} ／ この期間だけ ${exactDuration(exclusive.durationMs)}",
                style = MaterialTheme.typography.bodySmall)
        }
        if (reading.unidentified.plays > 0) {
            Text("照合できない記録 ${reading.unidentified.plays}件・${exactDuration(reading.unidentified.durationMs)}",
                style = MaterialTheme.typography.bodySmall)
        }
        Text("取込履歴がある日 ${reading.archivedDays}日", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun EraDriver(
    driver: ListeningEraCompare.Driver,
    zone: ZoneId,
    names: Pair<String, String?>,
    onMoment: (ListeningEraCompare.Evidence) -> Unit
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(names.first, style = MaterialTheme.typography.titleMedium)
            names.second?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text("前：${driver.a?.total?.durationMs?.let(::exactDuration) ?: "該当記録なし"} → 後：${driver.b?.total?.durationMs?.let(::exactDuration) ?: "該当記録なし"}")
            Text("増減：${changeText(ListeningEraCompare.Change(driver.deltaPlays, driver.deltaMs))}",
                style = MaterialTheme.typography.labelLarge)
            val originText = when (driver.origin) {
                ListeningEraCompare.Origin.FIRST_IN_ARCHIVE -> "対象の曲種別で取込履歴に初出"
                ListeningEraCompare.Origin.RETURNED -> "取込履歴上の再会（同じ配信IDで前回から90暦日以上、短い再生も参照）"
                ListeningEraCompare.Origin.SEEN_BEFORE -> "以前の取込履歴にも記録あり"
                null -> null
            }
            originText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            driver.daysSincePrevious?.let {
                Text("直前に確認できた記録から ${it}暦日", style = MaterialTheme.typography.bodySmall)
            }
            driver.beforeB?.let {
                TextButton(onClick = { onMoment(it) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("以前の記録：${momentDate.format(Instant.ofEpochMilli(it.epochMs).atZone(zone))}")
                }
            }
            val current = driver.firstObservedInB ?: driver.b?.first ?: driver.a?.last
            if (driver.firstObservedInB != null) {
                Text("初出・再会の確認には、集計の下限未満の短い記録も使います。", style = MaterialTheme.typography.bodySmall)
            }
            current?.let {
                TextButton(onClick = { onMoment(it) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("その日の記録：${momentDate.format(Instant.ofEpochMilli(it.epochMs).atZone(zone))}")
                }
            }
        }
    }
}

@Composable
private fun EraReconciliation(values: ListeningEraCompare.Reconciliation, drivers: Int) {
    var shown by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = { shown = !shown }) { Text(if (shown) "増減の内訳を閉じる" else "増減の内訳を確認する") }
        if (shown) {
            Text("後の期間 − 前の期間", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text("合計：${changeText(values.total)}")
            Text("上に表示した${drivers}曲：${changeText(values.shownDrivers)}")
            Text("その他の照合できた曲：${changeText(values.otherIdentified)}")
            Text("照合できない記録：${changeText(values.unidentified)}")
            Text("内訳を足すと合計差になります。曲の増減は背景や理由の推定ではありません。",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun changeText(change: ListeningEraCompare.Change): String {
    val msSign = if (change.deltaMs > 0) "＋" else if (change.deltaMs < 0) "−" else ""
    val plays = if (change.deltaPlays > 0) "＋${change.deltaPlays}" else change.deltaPlays.toString()
    return "$plays 件・$msSign${exactDuration(kotlin.math.abs(change.deltaMs))}"
}

@Composable
private fun EraDateField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, { onChange(it.take(10)) }, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp))
}

private fun compactRange(window: CalendarRangeCompare.Window): String =
    "${eraDate.format(window.start)}～${eraDate.format(window.endInclusive)}"
