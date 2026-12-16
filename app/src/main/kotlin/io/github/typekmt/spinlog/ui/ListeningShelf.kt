package io.github.typekmt.spinlog.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.RediscoveryItem
import io.github.typekmt.spinlog.ui.components.Cover
import io.github.typekmt.spinlog.ui.components.Page
import io.github.typekmt.spinlog.ui.components.Ribbon
import io.github.typekmt.spinlog.ui.components.formatDate
import io.github.typekmt.spinlog.ui.components.listeningDurationLabel
import io.github.typekmt.spinlog.ui.components.rankingValueLabels

/**
 * Dashboard picks consume only the bounded results computed for the existing reports.
 * A gap at the END of the archive is not an observed return, nor is it measured from today.
 * Never promote such a pick inside a narrower period (including one with no matches).
 */
internal fun shelfPicks(
    period: PeriodSelection,
    latest: Long?,
    candidates: List<RediscoveryItem>
): List<RediscoveryItem> {
    if (period != PeriodSelection.AllTime || latest == null) return emptyList()
    return candidates.take(6).filter { it.daysSinceLastPlay > 0 && it.lastPlayedEpochMs < latest }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningShelf(
    state: MainUiState,
    first: RankedItem,
    onOpen: (DeepDiveTarget.Track) -> Unit,
    onCompare: () -> Unit
) {
    val insights = state.insights?.takeIf {
        it.periodSelection == state.periodSelection && it.effectiveFilter == state.filter &&
            it.archiveLatestEpochMs == state.archiveLatestEpochMs
    }
    val picks = shelfPicks(state.periodSelection, state.archiveLatestEpochMs, insights?.rediscoveryTracks.orEmpty())
    // Slot zero always opens the actual first-ranked title. Store a position, never a title or URI.
    var slot by rememberSaveable(state.filter, state.rankingSortMetric) { mutableStateOf(if (picks.isEmpty()) 0 else 1) }
    val pick = picks.getOrNull(slot - 1)
    val active = if (pick == null) 0 else slot
    val target = if (pick == null) DeepDiveTarget.Track(first.key, first.title, first.subtitle)
        else DeepDiveTarget.Track(pick.key, pick.title, pick.subtitle)
    val basis = if (state.rankingSortMetric == RankingSortMetric.BY_TIME) "再生時間" else "再生回数"
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp, 28.dp, 8.dp, 8.dp),
            color = Cover, contentColor = Page
        ) {
            Column(Modifier.animateContentSize().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Canvas(Modifier.size(28.dp)) {
                        drawCircle(Ribbon)
                        drawCircle(Cover, size.minDimension * 0.36f)
                        drawCircle(Page, size.minDimension * 0.26f, style = Stroke(1.dp.toPx()))
                        drawCircle(Ribbon, size.minDimension * 0.12f)
                    }
                    Text(
                        if (pick == null) "この期間の$basis 1位" else "もう一度、聴くなら",
                        Modifier.weight(1f).semantics { heading() },
                        style = type.titleMedium, color = Ribbon
                    )
                }
                Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                    Text(state.aliasPresentation.targetTitle(target), style = type.headlineMedium,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                    state.aliasPresentation.targetSubtitle(target)?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = type.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (pick != null) {
                        Text("全期間で${pick.playCount}回  ·  ${listeningDurationLabel(pick.totalMsPlayed)}",
                            style = type.titleSmall, modifier = Modifier.padding(top = 8.dp))
                        val zone = state.filter.zoneId
                        val last = formatDate(pick.lastPlayedEpochMs, zone)
                        val latest = formatDate(checkNotNull(state.archiveLatestEpochMs), zone)
                        Text("最後の記録 $last（短い再生も含む）\n履歴の最新日 $latest まで${pick.daysSinceLastPlay}日",
                            style = type.bodySmall)
                    } else {
                        val values = rankingValueLabels(first, state.rankingSortMetric)
                        Text("${values.first}  ·  ${values.second}", style = type.titleMedium,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = { onOpen(target) }, shape = MaterialTheme.shapes.large,
                        color = Ribbon, contentColor = Cover
                    ) {
                        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("詳細を見る", style = type.labelLarge)
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (picks.isNotEmpty()) {
                        TextButton(onClick = { slot = if (active == 0) 1 else 0 }) {
                            Text(if (active == 0) "もう一度、聴くなら" else "1位を見る", color = Page)
                        }
                        if (picks.size > 1 && active > 0) {
                            TextButton(onClick = { slot = active % picks.size + 1 }) {
                                Text("次の候補  $active/${picks.size}", color = Page)
                            }
                        }
                    }
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp, 8.dp, 24.dp, 24.dp),
            color = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
            onClick = onCompare, enabled = !state.isBusy
        ) {
            Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("2つの期間で聴き方を比べる", Modifier.weight(1f), style = type.titleSmall)
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null)
            }
        }
    }
}

internal const val RANK_PAGE_SIZE = 50

/** Match the original and displayed labels without renumbering, regrouping or reranking. */
internal fun rankMatches(
    ranked: List<RankedItem>,
    input: String,
    display: (RankedItem) -> Pair<String, String?>
): List<Int> {
    val query = input.trim()
    if (query.isEmpty()) return ranked.indices.toList()
    return ranked.indices.filter { index ->
        val row = ranked[index]
        val (title, subtitle) = display(row)
        row.title.contains(query, ignoreCase = true) || row.subtitle?.contains(query, ignoreCase = true) == true ||
            title.contains(query, ignoreCase = true) || subtitle?.contains(query, ignoreCase = true) == true
    }
}

@Composable
internal fun RankSearch(query: String, total: Int, onQuery: (String) -> Unit) {
    OutlinedTextField(
        value = query, onValueChange = onQuery, singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        label = { Text("上位${total}件を検索") },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) {
                    Icon(Icons.Rounded.Clear, contentDescription = "順位の検索をクリア")
                }
            }
        }
    )
}
