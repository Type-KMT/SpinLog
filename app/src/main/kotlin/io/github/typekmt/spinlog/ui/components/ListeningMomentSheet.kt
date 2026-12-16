package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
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
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.analytics.ListeningMomentResult
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private val dayTitle = DateTimeFormatter.ofPattern("uuuu年M月d日 EEEE", Locale.JAPAN)
private val clockTitle = DateTimeFormatter.ofPattern("HH:mm", Locale.JAPAN)
private val timeTitle = DateTimeFormatter.ofPattern("HH:mm:ss.SSS xxx", Locale.JAPAN)

@Composable
internal fun ListeningMomentSheet(
    evidence: ListeningEraCompare.Evidence,
    zone: ZoneId,
    load: () -> Flow<ListeningMomentResult>,
    names: (NormalizedPlaybackRecord) -> Pair<String, String>,
    demo: Boolean = false
) {
    // Drop both data and scrolling state when another event is selected, even before
    // its flow emits. The parent owns the always-visible demo banner for both pages.
    key(evidence, zone, demo) {
        val stream = remember { load() }
        val outcome by stream.collectAsStateWithLifecycle(initialValue = null)
        when (val result = outcome) {
            null -> Text("記録を探しています…", Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite })
            ListeningMomentResult.Unavailable -> Text("この再生の記録を確認できませんでした。", Modifier.padding(16.dp))
            is ListeningMomentResult.Found -> MomentQueue(result, zone, names)
        }
    }
}

@Composable
private fun MomentQueue(
    result: ListeningMomentResult.Found,
    zone: ZoneId,
    names: (NormalizedPlaybackRecord) -> Pair<String, String>
) {
    val rows = remember(result) { result.before + result.anchor + result.after }
    val focus = result.before.size
    val scope = rememberCoroutineScope()
    val simultaneous = remember(rows) { rows.zipWithNext().any { (a, b) -> a.playedAtEpochMs == b.playedAtEpochMs } }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        // In short windows, put navigation in the scrolling content so enlarged text
        // cannot consume all the space available for the playback rows.
        val compact = maxHeight < 260.dp * LocalDensity.current.fontScale
        val state = rememberLazyListState(initialFirstVisibleItemIndex = if (compact) 0 else (focus - 1).coerceAtLeast(0))
        val header: @Composable () -> Unit = {
            Column {
                Text(dayTitle.format(result.localDay), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text("終了時刻・${zone.id}・絞り込みなし", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (simultaneous) Text("同時刻の順番は不明です", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                if (rows.size > 1) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val button = Modifier.weight(1f)
                        val padding = PaddingValues(horizontal = 2.dp)
                        val first = if (compact) 1 else 0
                        if (focus > 0) {
                            TextButton(modifier = button, contentPadding = padding,
                                onClick = { scope.launch { state.scrollToItem(first) } }) { Text("前の${focus}件") }
                        }
                        TextButton(modifier = button, contentPadding = padding,
                            onClick = { scope.launch { state.scrollToItem(first + focus) } }) { Text("注目曲") }
                        if (result.after.isNotEmpty()) {
                            TextButton(modifier = button, contentPadding = padding,
                                onClick = { scope.launch { state.scrollToItem(first + focus + 1) } }) {
                                Text("後の${result.after.size}件")
                            }
                        }
                    }
                }
            }
        }
        Column {
            if (!compact) header()
            LazyColumn(
                state = state, contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (compact) item(key = "header") { header() }
                rows.forEachIndexed { index, row ->
                    item(key = "play-$index", contentType = "moment") {
                        key(row.recordHash) { MomentRow(row, index == focus, zone, names(row)) }
                    }
                }
                item(key = "limits") {
                    Text(
                        if (rows.size == 1) "同じ日のほかの記録はありません。"
                        else "同じ日の前後を各5件まで表示。行をタップして元の表記と詳しい時刻を確認できます。",
                        Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MomentRow(
    row: NormalizedPlaybackRecord,
    anchor: Boolean,
    zone: ZoneId,
    names: Pair<String, String>
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val time = Instant.ofEpochMilli(row.playedAtEpochMs).atZone(zone)
    var expanded by remember { mutableStateOf(false) }
    Surface(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = if (anchor) colors.primaryContainer else colors.surface,
        contentColor = if (anchor) colors.onPrimaryContainer else colors.onSurface
    ) {
        Column(
            Modifier.fillMaxWidth()
                .semantics { stateDescription = if (expanded) "展開中" else "折りたたみ" }
                .clickable(role = Role.Button, onClickLabel = if (expanded) "閉じる" else "再生の詳細") { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            val flag = if (anchor) "注目曲  ·  " else ""
            val skip = if (row.skipped == true) "・スキップ" else ""
            Text("$flag${clockTitle.format(time)}  ·  ${listeningDurationLabel(row.msPlayed)}$skip",
                style = type.labelLarge, color = if (anchor) colors.onPrimaryContainer else colors.primary)
            Text(names.first, style = if (anchor) type.titleLarge else type.titleMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            if (names.second.isNotBlank()) Text(names.second, style = type.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
            if (expanded) {
                HorizontalDivider()
                Text("再生終了 ${timeTitle.format(time)}", style = type.bodySmall)
                Text("再生時間 ${if (row.msPlayed < 0L) "不明" else exactDuration(row.msPlayed)}", style = type.bodySmall)
                if (names.first != row.displayTitle || names.second != row.displayCreator) {
                    Text("元の表記：${row.displayTitle} / ${row.displayCreator}", style = type.bodySmall)
                }
            }
        }
    }
}

@Composable
internal fun ListeningMomentDialog(
    evidence: ListeningEraCompare.Evidence,
    zone: ZoneId,
    load: () -> Flow<ListeningMomentResult>,
    names: (NormalizedPlaybackRecord) -> Pair<String, String>,
    onClose: () -> Unit
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(10.dp).widthIn(max = 660.dp).fillMaxWidth().fillMaxHeight(0.96f),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("その日の記録", Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onClose) { Text("閉じる") }
                }
                ListeningMomentSheet(evidence, zone, load, names)
            }
        }
    }
}
