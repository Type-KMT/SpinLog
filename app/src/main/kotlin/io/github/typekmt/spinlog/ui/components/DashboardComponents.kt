package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.DeviceShareRow
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.SummaryStats
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US)

private val DEVICE_PALETTE_DARK = listOf(
    Color(0xFF1ED760), // Primary green
    Color(0xFF66D9EF), // Cyan
    Color(0xFFFFB86C), // Amber
    Color(0xFFBD93F9), // Violet
    Color(0xFFFF79C6), // Pink
    Color(0xFF50FA7B), // Mint
    Color(0xFFF1FA8C), // Soft yellow
    Color(0xFFFF5555), // Coral red
    Color(0xFF8B9AA2)  // Slate gray
)

// Device marks keep their identity when the device order or selected period changes.
private val DEVICE_PALETTE_LIGHT = listOf(
    Color(0xFF075B50), Color(0xFF356B96), Color(0xFF9C5B23),
    Color(0xFF765B93), Color(0xFFA33E70), Color(0xFF33827E),
    Color(0xFF7E7019), Color(0xFFB0413E), Color(0xFF54666F)
)

fun formatHours(ms: Long): String {
    val hours = ms / 3_600_000.0
    return if (hours >= 100.0) {
        String.format(Locale.US, "%,.1f時間", hours)
    } else if (hours >= 1.0) {
        String.format(Locale.US, "%.1f時間", hours)
    } else {
        val mins = ms / 60_000.0
        String.format(Locale.US, "%.0f分", mins)
    }
}

fun formatDurationMinutes(ms: Long): String {
    val totalSec = ms / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

fun formatDate(epochMs: Long, zoneId: ZoneId): String =
    Instant.ofEpochMilli(epochMs).atZone(zoneId).format(DATE_FORMATTER)

fun formatDateRange(startMs: Long?, endMs: Long?, zoneId: ZoneId): String? {
    if (startMs == null || endMs == null) return null
    val startText = formatDate(startMs, zoneId)
    val endText = formatDate(endMs, zoneId)
    return if (startText == endText) startText else "$startText 〜 $endText"
}

fun periodSelectionLabel(selection: PeriodSelection): String = when (selection) {
    PeriodSelection.AllTime -> "全期間"
    PeriodSelection.Last30Days -> "直近30日"
    PeriodSelection.Last90Days -> "直近90日"
    PeriodSelection.Last365Days -> "直近365日"
    is PeriodSelection.SpecificYear -> "${selection.year}年"
    is PeriodSelection.CustomRange -> "指定期間"
}

fun formatPeriodScopeCaption(
    periodSelection: PeriodSelection,
    effectiveFilter: AnalyticsFilter,
    archiveEarliestEpochMs: Long?,
    archiveLatestEpochMs: Long?
): String? {
    val zone = effectiveFilter.zoneId
    return when (periodSelection) {
        PeriodSelection.AllTime -> {
            val range = formatDateRange(archiveEarliestEpochMs, archiveLatestEpochMs, zone)
            range?.let { "対象期間: $it（全履歴）" }
        }
        PeriodSelection.Last30Days,
        PeriodSelection.Last90Days,
        PeriodSelection.Last365Days -> {
            val range = formatDateRange(effectiveFilter.startEpochMs, effectiveFilter.endEpochMs, zone)
            val anchor = archiveLatestEpochMs?.let { formatDate(it, zone) }
            if (range != null && anchor != null) {
                "対象期間: $range（履歴最新日 $anchor 基準）"
            } else {
                null
            }
        }
        is PeriodSelection.CustomRange -> buildString {
            append("対象期間: ${periodSelection.first.format(DATE_FORMATTER)} 〜 ${periodSelection.last.format(DATE_FORMATTER)}")
            customArchiveNote(periodSelection, zone, archiveEarliestEpochMs, archiveLatestEpochMs)?.let {
                append("・"); append(it)
            }
        }
        is PeriodSelection.SpecificYear -> {
            val range = formatDateRange(effectiveFilter.startEpochMs, effectiveFilter.endEpochMs, zone)
            range?.let { "対象期間: $it" }
        }
    }
}

fun deviceFamilyLabel(family: DeviceFamily): String = when (family) {
    DeviceFamily.ANDROID -> "Android"
    DeviceFamily.IOS -> "iOS"
    DeviceFamily.PLAYSTATION -> "PlayStation"
    DeviceFamily.TV -> "TV"
    DeviceFamily.WINDOWS -> "Windows"
    DeviceFamily.MAC -> "Mac"
    DeviceFamily.LINUX -> "Linux"
    DeviceFamily.WEB -> "Web"
    DeviceFamily.OTHER -> "その他"
}

private val QUICK_PERIODS = listOf(
    PeriodSelection.AllTime,
    PeriodSelection.Last30Days,
    PeriodSelection.Last90Days,
    PeriodSelection.Last365Days
)

@Composable
fun PeriodSelectorStrip(
    selected: PeriodSelection,
    availableYears: List<Int>,
    onSelect: (PeriodSelection) -> Unit,
    scopeCaption: String? = null,
    modifier: Modifier = Modifier
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var showCustom by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).semantics { role = Role.Button },
        onClick = { showPicker = true },
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("対象期間", style = type.labelLarge, color = colors.onSurfaceVariant)
                Text(periodSelectionLabel(selected), style = type.titleMedium)
                if (!scopeCaption.isNullOrBlank()) {
                    Text(scopeCaption, style = type.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Text("変更", style = type.labelLarge, color = colors.primary)
        }
    }

    if (showPicker) {
        val years = remember(availableYears) { availableYears.distinct().sortedDescending() }
        fun choose(period: PeriodSelection) {
            showPicker = false
            if (period != selected) onSelect(period)
        }
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("対象期間を選ぶ") },
            text = {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item(key = "presets", contentType = "title") {
                        Text(
                            text = "よく使う期間",
                            modifier = Modifier.semantics { heading() },
                            style = type.labelLarge
                        )
                    }
                    items(QUICK_PERIODS, key = { periodSelectionLabel(it) }, contentType = { "option" }) { period ->
                        PeriodPickerOption(period, selected) { choose(period) }
                    }
                    item(key = "custom", contentType = "option") {
                        TextButton(
                            onClick = { showPicker = false; showCustom = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("開始日と終了日を指定") }
                    }
                    if (years.isNotEmpty()) {
                        item(key = "years", contentType = "title") {
                            Text(
                                text = "記録のある年",
                                modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                                style = type.labelLarge
                            )
                        }
                        items(years, key = { it }, contentType = { "option" }) { year ->
                            val period = PeriodSelection.SpecificYear(year)
                            PeriodPickerOption(period, selected) { choose(period) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPicker = false }) { Text("閉じる") } }
        )
    }
    if (showCustom) {
        val initial = selected as? PeriodSelection.CustomRange
        var first by rememberSaveable { mutableStateOf(initial?.first?.toString().orEmpty()) }
        var last by rememberSaveable { mutableStateOf(initial?.last?.toString().orEmpty()) }
        val parsed = remember(first, last) { CalendarRangeCompare.parse(first, last) }
        AlertDialog(
            onDismissRequest = { showCustom = false },
            title = { Text("日付を指定") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("YYYY-MM-DDで入力。開始日と終了日の両方を含みます。")
                    OutlinedTextField(first, { first = it.take(10) }, label = { Text("開始日") }, singleLine = true)
                    OutlinedTextField(last, { last = it.take(10) }, label = { Text("終了日") }, singleLine = true)
                    if (parsed == null && first.length == 10 && last.length == 10) {
                        Text("日付とその順序を確認してください。", color = colors.error)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = parsed != null, onClick = {
                    parsed?.let { onSelect(PeriodSelection.CustomRange(it.start, it.endInclusive)) }
                    showCustom = false
                }) { Text("この期間を表示") }
            },
            dismissButton = { TextButton(onClick = { showCustom = false }) { Text("キャンセル") } }
        )
    }
}

@Composable
private fun PeriodPickerOption(
    period: PeriodSelection,
    selected: PeriodSelection,
    onChoose: () -> Unit
) {
    val active = period == selected
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(shape)
            .background(if (active) colors.secondaryContainer else colors.surfaceContainerHigh)
            .selectable(selected = active, role = Role.RadioButton, onClick = onChoose)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = periodSelectionLabel(period),
            modifier = Modifier.weight(1f),
            color = if (active) colors.onSecondaryContainer else colors.onSurface,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
        )
        if (active) Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.onSecondaryContainer)
    }
}

@Composable
fun FilterChipRow(
    filter: AnalyticsFilter,
    onToggleMin30s: (Boolean) -> Unit,
    onTogglePodcasts: (Boolean) -> Unit,
    onToggleVideoTracks: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val onlyOver30s = filter.minMsPlayed >= AnalyticsFilter.DEFAULT_MIN_MS_PLAYED
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = onlyOver30s,
            onClick = { onToggleMin30s(!onlyOver30s) },
            shape = RoundedCornerShape(50),
            label = { Text(if (onlyOver30s) "✓ 30秒以上のみ" else "30秒以上のみ") }
        )
        FilterChip(
            selected = filter.includePodcasts,
            onClick = { onTogglePodcasts(!filter.includePodcasts) },
            shape = RoundedCornerShape(50),
            label = { Text(if (filter.includePodcasts) "✓ ポッドキャスト含む" else "ポッドキャスト含む") }
        )
        FilterChip(
            selected = filter.includeVideoTracks,
            onClick = { onToggleVideoTracks(!filter.includeVideoTracks) },
            shape = RoundedCornerShape(50),
            label = { Text(if (filter.includeVideoTracks) "✓ 動画トラック含む" else "動画トラック含む") }
        )
    }
}

internal val Cover = Color(0xFF113E3C)
internal val Page = Color(0xFFF7F6F0)
internal val Ribbon = Color(0xFFFFE48C)

@Composable
fun HeroSummaryCard(
    summary: SummaryStats,
    periodSelection: PeriodSelection,
    scopeCaption: String?,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp, 28.dp, 8.dp, 8.dp),
        color = Cover,
        contentColor = Page
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "${periodSelectionLabel(periodSelection)}の再生時間",
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = Ribbon
            )
            Text(
                text = listeningDurationLabel(summary.totalMsPlayed),
                style = MaterialTheme.typography.displaySmall.copy(fontSize = 32.sp, lineHeight = 40.sp)
            )
            Text(
                text = String.format(Locale.US, "%,d 回再生", summary.totalPlays),
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, lineHeight = 32.sp)
            )
            if (!scopeCaption.isNullOrBlank()) {
                Text(text = scopeCaption, style = MaterialTheme.typography.bodyMedium)
            }
            if (summary.totalPlays == 0) {
                Text("取り込んだ履歴に条件と合う記録がありません。", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(text = skipRateLabel(summary), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Use the already sorted first item, including videos/episodes if the filter permits them. */
@Composable
internal fun ListeningBookmark(
    item: RankedItem,
    sortMetric: RankingSortMetric,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp, 8.dp, 28.dp, 28.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val basis = if (sortMetric == RankingSortMetric.BY_TIME) "再生時間順" else "再生回数順"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Decorative record. No imagery or lookup derived from the artist/track identity.
                Canvas(Modifier.size(30.dp)) {
                    drawCircle(Cover)
                    drawCircle(Page.copy(alpha = 0.45f), size.minDimension * 0.36f, style = Stroke(1.dp.toPx()))
                    drawCircle(Ribbon, size.minDimension * 0.20f)
                    drawCircle(Cover, 1.5.dp.toPx())
                }
                Text(
                    "音のしおり  /  $basis 1位",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge
                )
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "詳細を開く")
            }
            Text(
                item.title,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            item.subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                text = rankingValueLabels(item, sortMetric).let { "${it.first}  ·  ${it.second}" },
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}

@Composable
fun MetricStatGrid(
    summary: SummaryStats,
    modifier: Modifier = Modifier
) {
    val metrics = listOf(
        "タイトル数" to String.format(Locale.US, "%,d", summary.uniqueTitles),
        "アーティスト数" to String.format(Locale.US, "%,d", summary.uniqueCreators),
        "アルバム数" to String.format(Locale.US, "%,d", summary.uniqueAlbums),
        "平均再生時間" to if (summary.totalPlays > 0) {
            listeningDurationLabel(summary.totalMsPlayed / summary.totalPlays)
        } else {
            "対象なし"
        }
    )
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = if (maxWidth / LocalDensity.current.fontScale < 320.dp) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            metrics.chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    line.forEach { (label, value) ->
                        Surface(
                            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {},
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(label, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    value,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceBreakdownCard(
    shares: List<DeviceShareRow>,
    modifier: Modifier = Modifier
) {
    if (shares.isEmpty()) return
    val palette = if (MaterialTheme.colorScheme.surfaceContainer.luminance() > 0.5f) {
        DEVICE_PALETTE_LIGHT
    } else {
        DEVICE_PALETTE_DARK
    }
    val hasTimeShares = shares.any { it.timeShare != null }
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "再生デバイス構成（全${shares.size}種）",
                style = MaterialTheme.typography.titleMedium
            )

            if (hasTimeShares) {
                // Exact proportional stacked bar covering 100% of all present devices without artificial minimum distortion
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(50))
                ) {
                    drawRect(color = trackColor, size = size)
                    var x = 0f
                    shares.forEachIndexed { idx, row ->
                        val ratio = (row.timeShare ?: 0.0).toFloat().coerceIn(0f, 1f)
                        val segWidth = if (idx == shares.lastIndex) {
                            (size.width - x).coerceAtLeast(0f)
                        } else {
                            size.width * ratio
                        }
                        if (segWidth > 0f) {
                            drawRect(
                                color = palette[row.deviceFamily.ordinal % palette.size],
                                topLeft = Offset(x, 0f),
                                size = Size(segWidth, size.height)
                            )
                            x += segWidth
                        }
                    }
                }
            } else {
                Text(
                    text = "合計再生時間が0分のため、時間割合は算出対象外です。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shares.forEach { item ->
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(palette[item.deviceFamily.ordinal % palette.size])
                            )
                            Text(
                                text = deviceFamilyLabel(item.deviceFamily),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        val share = item.timeShare
                        val detailText = if (share != null) {
                            val pct = share * 100.0
                            String.format(Locale.US, "%s（%.1f%%・%,d回）", listeningDurationLabel(item.totalMsPlayed), pct, item.playCount)
                        } else {
                            String.format(Locale.US, "0分（割合なし・%,d回）", item.playCount)
                        }
                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RankingRowCard(
    rank: Int,
    item: RankedItem,
    maxMetricValue: Long,
    sortMetric: RankingSortMetric,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val metricValue = when (sortMetric) {
        RankingSortMetric.BY_TIME -> item.totalMsPlayed
        RankingSortMetric.BY_PLAYS -> item.playCount.toLong()
    }
    val progress = if (maxMetricValue > 0L) {
        (metricValue.toFloat() / maxMetricValue.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val (firstValue, secondValue) = remember(item.totalMsPlayed, item.playCount, sortMetric) {
        rankingValueLabels(item, sortMetric)
    }
    val shape = RoundedCornerShape(18.dp)
    val tap = if (onClick != null) {
        Modifier.clickable(onClickLabel = "詳細を開く", role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(tap)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$rank",
            modifier = Modifier.widthIn(min = 36.dp)
                .background(
                    if (rank <= 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                    RoundedCornerShape(8.dp, 8.dp, 18.dp, 18.dp)
                ).padding(6.dp),
            textAlign = TextAlign.Center,
            color = if (rank <= 3) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            item.subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = firstValue,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = secondValue,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // Secondary comparison only. The actual rank and both values are always readable.
            Box(
                Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                if (progress > 0f) {
                    Box(Modifier.fillMaxWidth(progress).height(3.dp).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}
