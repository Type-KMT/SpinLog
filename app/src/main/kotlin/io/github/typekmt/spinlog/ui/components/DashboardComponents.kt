package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

private val DEVICE_PALETTE = listOf(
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

@Composable
fun PeriodSelectorStrip(
    selected: PeriodSelection,
    availableYears: List<Int>,
    onSelect: (PeriodSelection) -> Unit,
    scopeCaption: String? = null,
    modifier: Modifier = Modifier
) {
    val options = buildList {
        add(PeriodSelection.AllTime)
        add(PeriodSelection.Last30Days)
        add(PeriodSelection.Last90Days)
        add(PeriodSelection.Last365Days)
        availableYears.forEach { add(PeriodSelection.SpecificYear(it)) }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelect(option) },
                    shape = RoundedCornerShape(50),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    label = {
                        Text(
                            text = periodSelectionLabel(option),
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                )
            }
        }
        if (!scopeCaption.isNullOrBlank()) {
            Text(
                text = scopeCaption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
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
            label = { Text("30秒以上のみ") }
        )
        FilterChip(
            selected = filter.includePodcasts,
            onClick = { onTogglePodcasts(!filter.includePodcasts) },
            shape = RoundedCornerShape(50),
            label = { Text("ポッドキャスト含む") }
        )
        FilterChip(
            selected = filter.includeVideoTracks,
            onClick = { onToggleVideoTracks(!filter.includeVideoTracks) },
            shape = RoundedCornerShape(50),
            label = { Text("動画トラック含む") }
        )
    }
}

@Composable
fun HeroSummaryCard(
    summary: SummaryStats,
    periodSelection: PeriodSelection,
    scopeCaption: String?,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
            ) {
                Text(
                    text = periodSelectionLabel(periodSelection),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            if (!scopeCaption.isNullOrBlank()) {
                Text(
                    text = scopeCaption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                )
            }

            Text(
                text = String.format(Locale.US, "%,.1f 時間", summary.totalHours),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(Locale.US, "%,d 回再生", summary.totalPlays),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                summary.skipRate?.let { rate ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)
                    ) {
                        Text(
                            text = String.format(Locale.US, "スキップ率 %.1f%%", rate * 100.0),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MetricStatGrid(
    summary: SummaryStats,
    modifier: Modifier = Modifier
) {
    val avgPlayMs = if (summary.totalPlays > 0) summary.totalMsPlayed / summary.totalPlays else 0L
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SmallMetricCard(
                label = "ユニーク曲数",
                value = String.format(Locale.US, "%,d", summary.uniqueTitles),
                accent = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            SmallMetricCard(
                label = "アーティスト",
                value = String.format(Locale.US, "%,d", summary.uniqueCreators),
                accent = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SmallMetricCard(
                label = "アルバム",
                value = String.format(Locale.US, "%,d", summary.uniqueAlbums),
                accent = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f)
            )
            SmallMetricCard(
                label = "平均再生時間",
                value = formatDurationMinutes(avgPlayMs),
                accent = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SmallMetricCard(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun DeviceBreakdownCard(
    shares: List<DeviceShareRow>,
    modifier: Modifier = Modifier
) {
    if (shares.isEmpty()) return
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
                                color = DEVICE_PALETTE[idx % DEVICE_PALETTE.size],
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
                shares.forEachIndexed { idx, item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(DEVICE_PALETTE[idx % DEVICE_PALETTE.size])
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
                            String.format(Locale.US, "%s（%.1f%%・%,d回）", formatHours(item.totalMsPlayed), pct, item.playCount)
                        } else {
                            String.format(Locale.US, "0分（割合なし・%,d回）", item.playCount)
                        }
                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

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

    val badgeContainer = when (rank) {
        1 -> MaterialTheme.colorScheme.primary
        2 -> MaterialTheme.colorScheme.secondary
        3 -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val badgeContent = when (rank) {
        1 -> MaterialTheme.colorScheme.onPrimary
        2 -> MaterialTheme.colorScheme.onSecondary
        3 -> MaterialTheme.colorScheme.onTertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val cardModifier = if (onClick != null) {
        modifier.fillMaxWidth().clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }
    Card(
        modifier = cardModifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(badgeContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$rank",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = badgeContent
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!item.subtitle.isNullOrBlank()) {
                    Text(
                        text = item.subtitle!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50)),
                    color = if (rank <= 3) badgeContainer else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = if (sortMetric == RankingSortMetric.BY_TIME) {
                        formatHours(item.totalMsPlayed)
                    } else {
                        String.format(Locale.US, "%,d回", item.playCount)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (sortMetric == RankingSortMetric.BY_TIME) {
                        String.format(Locale.US, "%,d回", item.playCount)
                    } else {
                        formatHours(item.totalMsPlayed)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
