package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.analytics.MonthComparison
import io.github.typekmt.spinlog.core.model.AnalyticsFilter

/** The existing chart remains the sole month picker. The baseline survives expanding past 12 months. */
@Composable
internal fun PeriodComparison(
    current: TrendBarEntry,
    entries: List<TrendBarEntry>,
    filter: AnalyticsFilter,
    anchor: MutableState<String?>
) {
    val saved = anchor.value
    val baseline = remember(saved, entries) {
        saved?.let { id -> entries.firstOrNull { it.month?.toString() == id } }
    }
    val a = remember(baseline, filter) { baseline?.comparisonReading(filter) }
    val b = remember(current, filter) { current.comparisonReading(filter) }
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val canCompare = remember(entries, filter) {
        entries.asSequence().filter { it.comparisonReading(filter) != null }.take(2).count() == 2
    }
    if (!canCompare) {
        Text("比較には記録のある月が2つ必要です。", style = type.bodySmall)
        return
    }
    if (baseline == null || a == null) {
        if (b == null) {
            Text("記録がある月を選ぶと、別の月と比較できます。", style = type.bodySmall)
        } else {
            TextButton(
                onClick = { anchor.value = current.month?.toString() },
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text("${current.fullLabel}をA面にして比較") }
        }
        return
    }

    var showDetails by rememberSaveable(baseline.fullLabel, current.fullLabel) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerHigh
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SideReading("A面", baseline, a, filter, showDetails)
            Column(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (current.month == baseline.month) {
                    Text("グラフで別の月を選んでB面にします。", style = type.bodyMedium)
                } else {
                    SideReading("B面", current, b, filter, showDetails)
                    val delta = MonthComparison.difference(a, b)
                    Text(
                        delta?.comparisonLabel(precise = showDetails) ?: "観測範囲が不明な月は比較できません。",
                        style = type.titleMedium, color = colors.primary
                    )
                }
            }
            Text(
                "取込履歴の合計を比較。日数の補正なし。",
                style = type.bodySmall, color = colors.onSurfaceVariant
            )
            TextButton(onClick = { showDetails = !showDetails }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (showDetails) "条件と正確な値を閉じる" else "条件と正確な値を見る")
            }
            if (showDetails) Text(
                "${filter.zoneId.id}・両端を含む。1回平均はミリ秒未満切り捨て。",
                style = type.bodySmall, color = colors.onSurfaceVariant
            )
            TextButton(onClick = { anchor.value = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("比較を終える")
            }
        }
    }
}

@Composable
private fun SideReading(
    side: String,
    entry: TrendBarEntry,
    reading: MonthComparison.Reading?,
    filter: AnalyticsFilter,
    showDetails: Boolean
) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text("$side　${entry.fullLabel}", style = MaterialTheme.typography.labelLarge)
        Text(if (showDetails) entry.valueLabel else entry.compactValueLabel, style = MaterialTheme.typography.titleMedium)
        reading?.let {
            if (!showDetails && it.clipped) Text(
                shortMonthBounds(it, filter), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!showDetails) return@let
            Text(
                it.comparisonDetail(filter), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
