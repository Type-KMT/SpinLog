package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.RankingSortMetric

@Composable
fun TrendBarChartCard(
    title: String,
    entries: List<TrendBarEntry>,
    metric: RankingSortMetric,
    modifier: Modifier = Modifier,
    scopeKey: Any? = null,
    comparisonFilter: AnalyticsFilter? = null
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Card(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = type.titleMedium)
            if (entries.isEmpty()) {
                Text("選択中の条件に一致する推移データがありません。", style = type.bodyMedium)
                return@Column
            }
            val monthly = entries.first().month != null
            val byTime = metric == RankingSortMetric.BY_TIME
            val expandable = remember(entries) {
                monthly && entries.size > 12 && (1 until entries.size).all { index ->
                    entries[index - 1].month?.plusMonths(1) == entries[index].month
                }
            }
            var expanded by rememberSaveable(scopeKey, title, entries.first().fullLabel, entries.last().fullLabel) {
                mutableStateOf(false)
            }
            if (expandable) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "末尾12か月に戻す" else "期間全体のグラフを見る")
                }
            }
            val periods = remember(entries, expanded) {
                if (monthly && !(expanded && expandable)) entries.takeLast(12) else entries
            }
            val comparisonAnchor = rememberSaveable(scopeKey, title, entries) { mutableStateOf<String?>(null) }
            key(scopeKey, title, periods) {
                var selectedLabel by rememberSaveable { mutableStateOf(periods.last().fullLabel) }
                val current = periods.find { it.fullLabel == selectedLabel } ?: periods.last()
                val largest = remember(periods, metric) { periods.maxOf { it.value(metric) } }
                Text(current.fullLabel, style = type.labelLarge, color = colors.onSurfaceVariant)
                Text(current.compactValueLabel, style = type.titleLarge, color = colors.primary)
                var exact by rememberSaveable(current.fullLabel, current.totalMsPlayed) { mutableStateOf(false) }
                if (current.valueLabel != current.compactValueLabel) {
                    TextButton(onClick = { exact = !exact }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(if (exact) "正確な値を閉じる" else "正確な値を見る")
                    }
                    if (exact) Text(current.valueLabel, style = type.bodyMedium)
                }
                val window = if (periods.size < entries.size) "末尾12暦月・" else ""
                Text(window + if (byTime) "棒の高さ：再生時間" else "棒の高さ：再生回数", style = type.bodySmall)
                // Newest starts in view, on the right. A new scope resets selection and scroll.
                LazyRow(
                    Modifier.fillMaxWidth().selectableGroup(), reverseLayout = true,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(periods.size, key = { periods[periods.lastIndex - it].fullLabel }) { offset ->
                        val index = periods.lastIndex - offset
                        val entry = periods[index]
                        val spokenLabel = remember(entry) { "${entry.fullLabel}、${entry.compactValueLabel}" }
                        val chosen = current == entry
                        val value = entry.value(metric)
                        val label = entry.month?.let {
                            if (index == 0 || it.monthValue == 1) "${it.year}年\n${entry.shortLabel}" else "\n${entry.shortLabel}"
                        } ?: entry.shortLabel
                        Column(
                            modifier = Modifier.widthIn(min = 52.dp)
                                .background(if (chosen) colors.secondaryContainer else colors.surfaceContainer, MaterialTheme.shapes.medium)
                                .selectable(chosen, role = Role.RadioButton, onClick = { selectedLabel = entry.fullLabel })
                                .semantics { contentDescription = spokenLabel }
                                .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(Modifier.height(112.dp), contentAlignment = Alignment.BottomCenter) {
                                if (value > 0L && !entry.unknown) {
                                    Box(
                                        Modifier.width(22.dp).height(112.dp * trendFraction(value, largest))
                                            .background(if (chosen) colors.primary else colors.secondary, RoundedCornerShape(8.dp))
                                    )
                                } else {
                                    Text(when {
                                        entry.unknown -> "？"
                                        entry.playCount == 0 -> "0件"
                                        else -> "0秒"
                                    }, style = type.labelMedium)
                                }
                            }
                            HorizontalDivider(Modifier.width(38.dp))
                            Text(
                                label, style = type.labelMedium, textAlign = TextAlign.Center,
                                textDecoration = if (chosen) TextDecoration.Underline else TextDecoration.None
                            )
                        }
                    }
                }
                if (monthly && periods.size > 1 && comparisonFilter != null) {
                    PeriodComparison(current, entries, comparisonFilter, comparisonAnchor)
                }
                if (monthly) Text(
                    "取り込んだ履歴のみ。0件は月内に記録があり条件に該当なし、？は範囲内の記録なし。履歴の完全性は不明です。",
                    style = type.bodySmall, color = colors.onSurfaceVariant
                )
            }
        }
    }
}
