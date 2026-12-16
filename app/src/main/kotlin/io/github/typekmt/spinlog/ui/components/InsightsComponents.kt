package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.ListeningInsightsReport
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

@Composable
private fun HourReadingRow(hour: Int, count: Int, ms: Long) {
    Text(hourReading(hour, count, ms), Modifier.fillMaxWidth().padding(vertical = 4.dp),
        style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun InsightScope(insights: ListeningInsightsReport) {
    Text(
        text = "${periodSelectionLabel(insights.periodSelection)} ・ ${insights.effectiveFilter.zoneId.id}。" +
            "選択条件に合う履歴を記録時刻で集計。日付や時刻をまたいでも分割しません。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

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
    val rawMaxMs = insights.hourlyBuckets.maxOfOrNull { it.totalMsPlayed } ?: 0L
    val maxMs = rawMaxMs.coerceAtLeast(1L)
    val barColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val peakColor = MaterialTheme.colorScheme.tertiary

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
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

            val peak = insights.hourlyBuckets.firstOrNull { it.hour == insights.peakHour }
            if (peak == null) {
                Text("対象期間の再生データがありません")
                return@Column
            }
            Text(hourReading(peak.hour, peak.playCount, peak.totalMsPlayed),
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Text(if (rawMaxMs == 0L) "再生時間がすべて0秒のため、ピークは回数で判定。"
                else "再生時間のピーク。棒の長さは各時間帯の合計です。")
            InsightScope(insights)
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
                        if (bucket.totalMsPlayed <= 0L) return@forEach
                        val ratio = bucket.totalMsPlayed.toFloat() / maxMs
                        val start = Offset(
                            x = center.x + (innerRadius * cos(angleRad)).toFloat(),
                            y = center.y + (innerRadius * sin(angleRad)).toFloat()
                        )
                        val end = Offset(
                            x = center.x + ((innerRadius + maxBarLen * ratio) * cos(angleRad)).toFloat(),
                            y = center.y + ((innerRadius + maxBarLen * ratio) * sin(angleRad)).toFloat()
                        )
                        drawLine(
                            color = if (bucket.hour == insights.peakHour) peakColor else barColor,
                            start = start,
                            end = end,
                            strokeWidth = 6.dp.toPx(),
                            cap = StrokeCap.Butt
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "0時（上） / 6時（右） / 12時（下） / 18時（左）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (rawMaxMs > 0L) {
                Text("対象の総再生時間に占める割合", style = MaterialTheme.typography.labelLarge)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                insights.morningShare?.let { share ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = String.format(Locale.US, "朝 (5–11時): %.1f%%", share * 100.0),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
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
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            var open by rememberSaveable(insights.periodSelection, insights.effectiveFilter) { mutableStateOf(false) }
            TextButton(onClick = { open = !open }) {
                Text(if (open) "時間別の内訳を閉じる" else "24時間の内訳を見る")
            }
            if (open) {
                insights.hourlyBuckets.forEach { HourReadingRow(it.hour, it.playCount, it.totalMsPlayed) }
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
    val rawMaxCellMs = insights.maxHeatmapCellMsPlayed
    val maxCellMs = rawMaxCellMs.coerceAtLeast(1L)
    val baseColor = MaterialTheme.colorScheme.primary
    val emptyColor = MaterialTheme.colorScheme.surfaceVariant
    val cells = remember(insights.weekdayHourMatrix) {
        val byTime = insights.weekdayHourMatrix.associateBy { it.dayOfWeekIso to it.hour }
        List(7) { day -> List(24) { hour -> byTime[day + 1 to hour] } }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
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
                WEEKDAY_SHORT_JA.getOrNull(iso - 1)?.let { day ->
                    if (rawMaxCellMs <= 0L) {
                        "最多曜日: ${day}曜日（全件の再生時間が0秒のため再生回数基準）"
                    } else {
                        "最多曜日: ${day}曜日（再生時間基準）"
                    }
                }
            } ?: "対象期間の再生データがありません"
            Text(
                text = peakDayLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            InsightScope(insights)
            Text("左から0時〜23時。高さと濃さは再生時間を示します。曜日を押すと内訳が開きます。",
                style = MaterialTheme.typography.bodyMedium)
            var expanded by rememberSaveable(insights.periodSelection, insights.effectiveFilter) { mutableStateOf(0) }
            Row(Modifier.fillMaxWidth().padding(start = 34.dp)) {
                listOf("0時", "6時", "12時", "18時").forEach {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                }
            }
            for (day in 1..7) {
                val open = expanded == day
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .semantics { stateDescription = if (open) "展開中" else "折りたたみ" }
                        .clickable(role = Role.Button, onClickLabel = if (open) "内訳を閉じる" else "内訳を見る") {
                            expanded = if (open) 0 else day
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(WEEKDAY_SHORT_JA[day - 1], Modifier.width(34.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (open) FontWeight.Bold else FontWeight.Normal)
                    // One draw node per day instead of 24 clipped layouts plus 24 fills.
                    // The day button and the exact text readout stay outside the Canvas.
                    val hours = cells[day - 1]
                    Canvas(Modifier.weight(1f).height(30.dp)) {
                        val slot = size.width / 24f
                        val inset = minOf(1.dp.toPx(), slot / 4f)
                        val column = Size(slot - 2 * inset, size.height)
                        val radius = CornerRadius(minOf(3.dp.toPx(), column.width / 2f))
                        for (hour in hours.indices) {
                            val position = if (layoutDirection == LayoutDirection.Rtl) 23 - hour else hour
                            val origin = Offset(slot * position + inset, 0f)
                            val ms = hours[hour]?.totalMsPlayed ?: 0L
                            drawRoundRect(
                                color = if (ms > 0L) baseColor.copy(alpha = 0.18f) else emptyColor,
                                topLeft = origin, size = column, cornerRadius = radius
                            )
                            if (ms > 0L) {
                                val ratio = (ms.toFloat() / maxCellMs).coerceIn(0f, 1f)
                                clipRect(top = size.height * (1f - ratio)) {
                                    drawRoundRect(
                                        color = baseColor.copy(alpha = 0.4f + 0.6f * ratio),
                                        topLeft = origin, size = column, cornerRadius = radius
                                    )
                                }
                            }
                        }
                    }
                }
                if (open) {
                    Text("${WEEKDAY_SHORT_JA[day - 1]}曜日の内訳", Modifier.semantics { heading() })
                    for (hour in 0..23) {
                        cells[day - 1][hour]?.let { HourReadingRow(hour, it.playCount, it.totalMsPlayed) }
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
    val durationLabel = if (insights.effectiveFilter.minMsPlayed > 0L) {
        "${insights.effectiveFilter.minMsPlayed / 1000L}秒以上"
    } else {
        "再生時間制限なし"
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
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
                text = "全期間 ・ アーカイブ最新記録から${insights.rediscoveryGapDays}日以上、再生記録のない曲。全期間で$durationLabel・対象メディアの条件に3回以上合う曲の、合計再生時間順で上位6件まで表示。最終記録には短時間の再生も含みます。曲を押すと全期間の詳細が開き、戻ると元の期間に戻ります。",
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
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleMedium)
                            item.subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            Text("最終記録 $lastDate ・ 最新記録まで${item.daysSinceLastPlay}日")
                            Text("${listeningDurationLabel(item.totalMsPlayed)} ・ ${item.playCount}回",
                                color = MaterialTheme.colorScheme.primary)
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
    val detailFilterNote = if (insights.effectiveFilter.minMsPlayed > 0L) {
        "（詳細画面では現在設定中の ${insights.effectiveFilter.minMsPlayed / 1000L} 秒以上フィルタが適用されるため、件数やスキップ率が異なる場合があります）"
    } else {
        ""
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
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
                text = "選択期間・対象メディア内のスキップ率が低い順。短時間の再生も含め、スキップ有無が分かる記録が${insights.minPlaysForLowSkip}件以上の曲を対象にしています。$detailFilterNote",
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
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleMedium)
                            item.subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            Text("スキップ $rateText ・ ${item.skipCount}回 / 判定あり${item.knownSkipCount}回",
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
