package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.ListeningInsightsReport
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val REDISCOVERY_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US)

private val WEEKDAY_SHORT_JA = listOf("月", "火", "水", "木", "金", "土", "日")

/**
 * 24-hour radial Listening Clock card built with Compose Canvas.
 */
@Composable
fun ListeningClockCard(
    insights: ListeningInsightsReport,
    modifier: Modifier = Modifier
) {
    val maxMs = insights.hourlyBuckets.maxOfOrNull { it.totalMsPlayed }?.coerceAtLeast(1L) ?: 1L
    val barColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val peakColor = MaterialTheme.colorScheme.tertiary

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "24時間リスニングクロック",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            val peakCaption = insights.peakHour?.let { h ->
                String.format(Locale.US, "ピーク時間帯: %02d:00–%02d:59", h, h)
            } ?: "対象期間の再生データがありません"
            Text(
                text = peakCaption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(188.dp)) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val outerRadius = size.minDimension / 2f - 8.dp.toPx()
                    val innerRadius = outerRadius * 0.34f
                    val maxBarLen = outerRadius - innerRadius

                    // Subtle clock ring
                    drawCircle(
                        color = trackColor,
                        radius = innerRadius,
                        center = center
                    )

                    insights.hourlyBuckets.forEach { bucket ->
                        // 0:00 at 12 o'clock (-90 deg), clockwise 15 deg per hour
                        val angleRad = ((bucket.hour * 15.0) - 90.0) * (PI / 180.0)
                        val ratio = if (bucket.totalMsPlayed <= 0L) {
                            0f
                        } else {
                            (bucket.totalMsPlayed.toFloat() / maxMs.toFloat()).coerceIn(0.08f, 1f)
                        }
                        val start = Offset(
                            x = center.x + (innerRadius * cos(angleRad)).toFloat(),
                            y = center.y + (innerRadius * sin(angleRad)).toFloat()
                        )
                        val end = Offset(
                            x = center.x + ((innerRadius + maxBarLen * ratio) * cos(angleRad)).toFloat(),
                            y = center.y + ((innerRadius + maxBarLen * ratio) * sin(angleRad)).toFloat()
                        )
                        drawLine(
                            color = when {
                                bucket.totalMsPlayed <= 0L -> trackColor
                                bucket.hour == insights.peakHour -> peakColor
                                else -> barColor
                            },
                            start = start,
                            end = end,
                            strokeWidth = 6.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
                Text(
                    text = insights.peakHour?.let { String.format(Locale.US, "%02d時", it) } ?: "--",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "0時（上） / 6時（右） / 12時（下） / 18時（左）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                insights.morningShare?.let { share ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = String.format(Locale.US, "朝 (5–11時): %.1f%%", share * 100.0),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                insights.nightOwlShare?.let { share ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = String.format(Locale.US, "深夜 (22–4時): %.1f%%", share * 100.0),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }
    }
}

/**
 * 7 (Mon–Sun) x 24 (0–23h) listening intensity heatmap card.
 */
@Composable
fun WeekdayHourHeatmapCard(
    insights: ListeningInsightsReport,
    modifier: Modifier = Modifier
) {
    val maxCellMs = insights.maxHeatmapCellMsPlayed.coerceAtLeast(1L)
    val baseColor = MaterialTheme.colorScheme.primary
    val emptyColor = MaterialTheme.colorScheme.surfaceVariant
    val cellLookup = insights.weekdayHourMatrix.associateBy { it.dayOfWeekIso to it.hour }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "曜日 × 時間帯ヒートマップ",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            val peakDayLabel = insights.peakWeekdayIso?.let { iso ->
                WEEKDAY_SHORT_JA.getOrNull(iso - 1)?.let { "最多曜日: ${it}曜日" }
            } ?: "対象期間の再生データがありません"
            Text(
                text = peakDayLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Hour tick labels
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("0時", "6時", "12時", "18時", "23時").forEach { tick ->
                    Text(
                        text = tick,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (dayIso in 1..7) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = WEEKDAY_SHORT_JA[dayIso - 1],
                            modifier = Modifier.width(20.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        for (hour in 0..23) {
                            val ms = cellLookup[dayIso to hour]?.totalMsPlayed ?: 0L
                            val color = if (ms <= 0L) {
                                emptyColor
                            } else {
                                val alpha = (0.20f + 0.80f * (ms.toFloat() / maxCellMs.toFloat()))
                                    .coerceIn(0.20f, 1f)
                                baseColor.copy(alpha = alpha)
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(color)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Rediscovery tracks card: past favorites unplayed for >= [ListeningInsightsReport.rediscoveryGapDays]
 * anchored to the latest timestamp in the imported archive.
 */
@Composable
fun RediscoveryCard(
    insights: ListeningInsightsReport,
    onOpenDeepDive: (DeepDiveTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "再発見（ご無沙汰のお気に入り）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "アーカイブ最新日時基準で ${insights.rediscoveryGapDays} 日以上再生していない、よく聴いた楽曲です。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (insights.rediscoveryTracks.isEmpty()) {
                Text(
                    text = "該当する再発見候補はありません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                insights.rediscoveryTracks.take(6).forEach { item ->
                    val lastDate = Instant.ofEpochMilli(item.lastPlayedEpochMs)
                        .atZone(insights.effectiveFilter.zoneId)
                        .format(REDISCOVERY_DATE_FORMATTER)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable {
                                onOpenDeepDive(
                                    DeepDiveTarget.Track(
                                        itemKey = item.key,
                                        displayTitle = item.title,
                                        displaySubtitle = item.subtitle
                                    )
                                )
                            },
                        color = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${item.subtitle.orEmpty()} ・ 最終再生 $lastDate（${item.daysSinceLastPlay}日前）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${formatHours(item.totalMsPlayed)} / ${item.playCount}回",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Low-skip favorites card: tracks with the lowest skip rates among plays with known skip status.
 */
@Composable
fun LowSkipFavoritesCard(
    insights: ListeningInsightsReport,
    onOpenDeepDive: (DeepDiveTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "スキップ率の低いお気に入り",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "スキップ判定が記録されている再生が ${insights.minPlaysForLowSkip} 回以上の楽曲から、スキップ率が低い順に表示します。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (insights.lowSkipFavorites.isEmpty()) {
                Text(
                    text = "条件を満たす楽曲がありません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                insights.lowSkipFavorites.take(6).forEach { item ->
                    val rateText = String.format(Locale.US, "%.1f%%", item.skipRate * 100.0)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable {
                                onOpenDeepDive(
                                    DeepDiveTarget.Track(
                                        itemKey = item.key,
                                        displayTitle = item.title,
                                        displaySubtitle = item.subtitle
                                    )
                                )
                            },
                        color = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${item.subtitle.orEmpty()} ・ スキップ ${item.skipCount}/${item.knownSkipCount}回",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "Skip $rateText",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
