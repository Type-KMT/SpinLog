package io.github.typekmt.spinlog.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.Flow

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
    earliestEpochMs: Long? = null,
    onClose: () -> Unit
) {
    val archiveStart = earliestEpochMs?.let { Instant.ofEpochMilli(it).atZone(filter.zoneId).toLocalDate() }
    val archiveEnd = latestEpochMs?.let { Instant.ofEpochMilli(it).atZone(filter.zoneId).toLocalDate() }
    val latest = remember(archiveEnd) {
        archiveEnd?.let { YearMonth.from(it) }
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
    var dateError by rememberSaveable { mutableStateOf(false) }
    val normalized = remember(filter) { filter.withoutPeriod() }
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
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = dismiss) {
                        Text(if (selected != null || (editing && run != null)) "戻る" else "閉じる")
                    }
                }
                if (demo) Text(
                    "架空データ・保存されません",
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge
                )
                // Keep the saved comparison while drilling into evidence; no network or navigation to Spotify.
                val snapshot = run
                if (snapshot == null || editing) {
                    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            Text("比べる期間", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        }
                        item {
                            if (latest != null && prev != null) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(onClick = { seed(prev.atDay(1), prev.atEndOfMonth(), latest.atDay(1), latest.atEndOfMonth()) }) {
                                        Text("最新月と前月")
                                    }
                                    FilledTonalButton(onClick = {
                                        seed(LocalDate.of(latest.year - 1, 1, 1), LocalDate.of(latest.year - 1, 12, 31),
                                            LocalDate.of(latest.year, 1, 1), LocalDate.of(latest.year, 12, 31))
                                    }) { Text("最新年と前年") }
                                    archiveEnd?.let(::eraFourWeekPair)?.let { pair ->
                                        FilledTonalButton(onClick = {
                                            seed(pair.a.start, pair.a.endInclusive, pair.b.start, pair.b.endInclusive)
                                        }) { Text("直近28日とその前の28日") }
                                    }
                                }
                                archiveEnd?.let { Text("履歴の最終日：${eraDayLabel.format(it)}", style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                        item {
                            Text("日付を指定（YYYY-MM-DD）", style = MaterialTheme.typography.titleMedium)
                            Text("両端を含みます。前後の期間は重ねずに指定してください。", style = MaterialTheme.typography.bodySmall)
                        }
                        item { EraDateField("前の期間・開始日", startA) { startA = it; dateError = false } }
                        item { EraDateField("前の期間・終了日", finishA) { finishA = it; dateError = false } }
                        item { EraDateField("後の期間・開始日", startB) { startB = it; dateError = false } }
                        item { EraDateField("後の期間・終了日", finishB) { finishB = it; dateError = false } }
                        item {
                            if (dateError) Text("日付または期間の順序を確認してください。",
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                            FilledTonalButton(onClick = ::submit) { Text("この2期間を比べる") }
                        }
                    }
                } else key(snapshot, normalized) {
                    val focus = selected
                    if (focus != null) {
                        moment(focus)
                    } else {
                        LazyColumn(
                            state = comparisonList,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val report = (outcome as? ListeningEraCompare.Outcome.Ready)?.report
                            val feature = report?.featuredReturn ?: report?.drivers?.firstOrNull()
                            // Keep the same lazy anchor from loading to the result; inserting
                            // the discovery above a keyed header can leave it offscreen.
                            if (outcome == null || feature != null) item(key = "lead") {
                                if (feature != null && report != null) {
                                    EraFeature(feature, report, normalized.zoneId, aliases(feature.track)) { selected = it }
                                } else {
                                    Text("履歴を集計中…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                }
                            }
                            item(key = "scope") {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (report == null) "${eraRange(snapshot.a)} と ${eraRange(snapshot.b)}" else "再生時間の合計",
                                        Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                                    TextButton(onClick = { restoreSubmittedDates(); editing = true }) { Text("期間を変更") }
                                }
                            }
                            when (val result = outcome) {
                                null -> Unit
                                is ListeningEraCompare.Outcome.Ready -> {
                                    val ready = result.report
                                    item(key = "overview") { EraOverview(ready, normalized, archiveStart, archiveEnd) }
                                    if (ready.drivers.isNotEmpty()) {
                                        item(key = "driver_heading") {
                                            Text("増減の大きい曲", Modifier.semantics { heading() },
                                                style = MaterialTheme.typography.titleLarge)
                                            Text("前 → 後の合計時間差順・タップで記録を見る", style = MaterialTheme.typography.bodySmall)
                                        }
                                        items(ready.drivers, key = { it.track.itemKey }, contentType = { "driver" }) { driver ->
                                            EraDriver(driver, normalized.zoneId, aliases(driver.track)) { selected = it }
                                        }
                                    }
                                    ready.reconciliation?.let { reconciliation ->
                                        item(key = "reconciliation") { EraReconciliation(reconciliation, ready.shownDrivers) }
                                    }
                                }
                                ListeningEraCompare.Outcome.CapacityExceeded -> item(key = "capacity") {
                                    Text("比較の上限を超えました。各期間14,640日以内、照合する配信IDが合計100,000曲以内になるよう範囲を短くしてください。")
                                }
                                ListeningEraCompare.Outcome.InvalidOrder -> item(key = "unavailable") {
                                    Text("前の期間と後の期間が重ならない日付にしてください。")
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
private fun EraReconciliation(values: ListeningEraCompare.Reconciliation, drivers: Int) {
    var shown by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = { shown = !shown }) { Text(if (shown) "増減の内訳を閉じる" else "増減の内訳を確認する") }
        if (shown) {
            Text("後の期間 − 前の期間", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text("合計：${changeText(values.total)}")
            Text("増減リストの${drivers}曲：${changeText(values.shownDrivers)}")
            Text("その他の照合できた曲：${changeText(values.otherIdentified)}")
            Text("照合できない記録：${changeText(values.unidentified)}")
            Text("一覧は再生時間差の絶対値順、同じ場合は回数差の絶対値順です。内訳は丸める前の値です。",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EraFeature(
    driver: ListeningEraCompare.Driver,
    report: ListeningEraCompare.Report,
    zone: ZoneId,
    names: Pair<String, String?>,
    onMoment: (ListeningEraCompare.Evidence) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val anchor = eraEvidence(driver)
    val previous = driver.beforeB?.takeIf { it.recordHash.isNotBlank() }
    val reunion = driver.origin == ListeningEraCompare.Origin.RETURNED
    val window = if (driver.b == null) report.a.window else report.b.window
    Surface(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        color = colors.primaryContainer, contentColor = colors.onPrimaryContainer
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val change = !reunion && driver.origin != ListeningEraCompare.Origin.FIRST_IN_ARCHIVE
            val scope = if (change) "${eraRange(report.a.window)} → ${eraRange(report.b.window)}"
                else "${eraRange(window)}の取込記録"
            Text(scope, style = type.labelLarge)
            Text(eraFeatureTitle(driver), Modifier.semantics { heading() }, style = type.headlineMedium)
            Text(names.first, style = type.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            names.second?.takeIf { it.isNotBlank() }?.let { Text(it, style = type.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (change) {
                eraCaution(report)?.let { Text(it, style = type.bodySmall) }
            } else {
                Text(if (reunion) "短い再生も含む記録の間隔" else "短い再生を含む、履歴上の最初の記録",
                    style = type.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (reunion && previous != null) {
                    FilledTonalButton(onClick = { onMoment(previous) }) {
                        Text("前回 ${previous.shortDate(zone)}")
                    }
                }
                if (anchor != null) {
                    Button(onClick = { onMoment(anchor) }) {
                        Text(if (reunion) "今回 ${anchor.shortDate(zone)}" else "${anchor.shortDate(zone)} の記録")
                    }
                }
            }
            if (anchor != null) Text("日付を選ぶと前後の曲も見られます", style = type.labelMedium)
        }
    }
}

private fun ListeningEraCompare.Evidence.shortDate(zone: ZoneId): String =
    eraDayLabel.format(Instant.ofEpochMilli(epochMs).atZone(zone))

@Composable
private fun EraOverview(
    report: ListeningEraCompare.Report,
    filter: AnalyticsFilter,
    archiveStart: LocalDate?,
    archiveEnd: LocalDate?
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var details by rememberSaveable { mutableStateOf(false) }
    val media = if (filter.includeVideoTracks) "曲・音楽動画" else "曲のみ"
    val threshold = if (filter.minMsPlayed > 0L) "${exactDuration(filter.minMsPlayed)}以上" else "時間の下限なし"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EraReading("前", report.a, report.b, archiveStart, archiveEnd)
        EraReading("後", report.b, report.a, archiveStart, archiveEnd)
        eraCaution(report)?.let {
            Text(it, style = type.labelLarge, color = colors.primary)
        }
        Text("$media・$threshold・${filter.zoneId.id}", style = type.bodySmall, color = colors.onSurfaceVariant)
        if (report.comparable) {
            val difference = report.b.total.durationMs - report.a.total.durationMs
            Text("後 − 前   ${eraSignedTime(difference)}", style = type.titleMedium)
            Text("共通 ${report.sharedTracks}曲  ·  初出 ${report.newInArchive}曲  ·  再会 ${report.returned}曲",
                style = type.titleSmall)
            if (report.a.unidentified.plays > 0 || report.b.unidentified.plays > 0) {
                Text("配信ID不明の記録は合計にのみ含みます。", style = type.bodySmall)
            }
        }
        TextButton(onClick = { details = !details }) {
            Text(if (details) "条件と内訳を閉じる" else "集計条件と正確な内訳")
        }
        if (details) {
            EraBreakdown("前", report.a)
            EraBreakdown("後", report.b)
            Text("記録日数は曲以外を含む取込履歴の日数です。再生終了日で集計し、1件が24時間を超える値は除外します。",
                style = type.bodySmall)
            Text("同じ配信IDで照合します。初出は取込履歴で初めて確認できた曲、再会は前回の記録から90日以上空いた曲です。後の期間で最初の記録とそれ以前の記録には時間の下限を適用しません。記録のない日も聴いた可能性があります。",
                style = type.bodySmall)
            Text("一覧は秒未満を切り捨て、差は元の値で計算します。", style = type.bodySmall)
        }
        HorizontalDivider()
    }
}

@Composable
private fun EraReading(
    label: String,
    reading: ListeningEraCompare.Reading,
    other: ListeningEraCompare.Reading,
    archiveStart: LocalDate?,
    archiveEnd: LocalDate?
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("$label  ${eraRange(reading.window)}", style = type.titleSmall)
        if (reading.known) {
            Text("${listeningDurationLabel(reading.total.durationMs)}  ·  ${reading.total.plays}件", style = type.titleMedium)
        }
        eraBarFraction(reading, other)?.let { fraction ->
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
                if (fraction > 0f) {
                    Box(Modifier.fillMaxWidth(fraction).height(8.dp).background(colors.primary))
                }
            }
        }
        Text(eraCoverage(reading, archiveStart, archiveEnd), style = type.bodySmall, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun EraBreakdown(label: String, reading: ListeningEraCompare.Reading) {
    val type = MaterialTheme.typography
    Text("$label  ${eraRange(reading.window)}", style = type.titleSmall)
    if (!reading.known) {
        Text("履歴なし（不明）", style = type.bodySmall)
        return
    }
    Text("集計対象 ${reading.eligibleDays}日・${reading.total.plays}件・${exactDuration(reading.total.durationMs)}", style = type.bodySmall)
    reading.shared?.let { Text("共通の曲 ${exactDuration(it.durationMs)}", style = type.bodySmall) }
    reading.exclusive?.let { Text("この期間のみ ${exactDuration(it.durationMs)}", style = type.bodySmall) }
    if (reading.unidentified.plays > 0) {
        Text("配信ID不明 ${reading.unidentified.plays}件・${exactDuration(reading.unidentified.durationMs)}", style = type.bodySmall)
    }
}

@Composable
private fun EraDriver(
    driver: ListeningEraCompare.Driver,
    zone: ZoneId,
    names: Pair<String, String?>,
    onMoment: (ListeningEraCompare.Evidence) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var expanded by rememberSaveable { mutableStateOf(false) }
    val a = driver.a?.total?.durationMs?.let(::listeningDurationLabel) ?: "対象なし"
    val b = driver.b?.total?.durationMs?.let(::listeningDurationLabel) ?: "対象なし"
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.surfaceContainer) {
        Column {
            Column(
                Modifier.fillMaxWidth()
                    .semantics { stateDescription = if (expanded) "展開中" else "折りたたみ" }
                    .clickable(role = Role.Button, onClickLabel = if (expanded) "閉じる" else "記録を見る") { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(names.first, style = type.titleMedium, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                names.second?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = type.bodyMedium, maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                }
                Text("前 $a → 後 $b", style = type.bodySmall)
                val tag = when (driver.origin) {
                    ListeningEraCompare.Origin.FIRST_IN_ARCHIVE -> "・履歴に初出"
                    ListeningEraCompare.Origin.RETURNED -> "・${eraFeatureTitle(driver)}"
                    else -> ""
                }
                val plays = if (driver.deltaPlays > 0) "＋${driver.deltaPlays}" else driver.deltaPlays.toString()
                Text("${eraSignedTime(driver.deltaMs)}  /  ${plays}件$tag", style = type.labelLarge, color = colors.primary)
            }
            if (expanded) Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HorizontalDivider()
                Text("前 ${driver.a?.total?.durationMs?.let(::exactDuration) ?: "対象なし"} → 後 ${driver.b?.total?.durationMs?.let(::exactDuration) ?: "対象なし"}", style = type.bodySmall)
                Text("時間差 ${eraSignedTime(driver.deltaMs, precise = true)}", style = type.bodySmall)
                if (driver.firstObservedInB != null) {
                    Text("短い記録も含め、後の期間で最初の記録を表示します。", style = type.bodySmall)
                }
                driver.daysSincePrevious?.let { Text("直前の記録から ${it}日", style = type.bodySmall) }
                driver.beforeB?.takeIf { it.recordHash.isNotBlank() }?.let {
                    TextButton(onClick = { onMoment(it) }) {
                        Text("前回の記録：${momentDate.format(Instant.ofEpochMilli(it.epochMs).atZone(zone))}")
                    }
                }
                eraEvidence(driver)?.let {
                    TextButton(onClick = { onMoment(it) }) {
                        Text("その日の記録：${momentDate.format(Instant.ofEpochMilli(it.epochMs).atZone(zone))}")
                    }
                }
            }
        }
    }
}
