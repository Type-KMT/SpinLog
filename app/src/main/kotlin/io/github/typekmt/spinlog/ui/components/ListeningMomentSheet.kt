package io.github.typekmt.spinlog.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.analytics.ListeningMomentResult
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayTitle = DateTimeFormatter.ofPattern("uuuu年M月d日 EEEE", Locale.JAPAN)
private val timeTitle = DateTimeFormatter.ofPattern("HH:mm:ss.SSS xxx", Locale.JAPAN)

@Composable
internal fun ListeningMomentSheet(
    evidence: ListeningEraCompare.Evidence,
    zone: ZoneId,
    load: () -> Flow<ListeningMomentResult>,
    names: (NormalizedPlaybackRecord) -> Pair<String, String>,
    demo: Boolean = false
) {
    val stream = remember(evidence, zone, demo) { load() }
    val outcome by stream.collectAsStateWithLifecycle(initialValue = null)
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (demo) item(key = "demo") { Text("架空データの見本・履歴には保存されません", color = MaterialTheme.colorScheme.primary) }
        when (val result = outcome) {
            null -> item(key = "pending") {
                Text("該当する記録を照合中…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            ListeningMomentResult.Unavailable -> item(key = "missing") {
                Text("該当の記録を確認できませんでした。別の再生を、同じ記録として表示しません。")
            }
            is ListeningMomentResult.Found -> {
                item(key = "date") {
                    Text(dayTitle.format(result.localDay), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium)
                    Text("分析の根拠になった1件と、同じ日の前後各最大5件を表示します。フィルターはかけていません。時刻は再生終了（${zone.id}）。同時刻の再生の順番は不明です。",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (result.before.isEmpty() && result.after.isEmpty()) item(key = "single") {
                    Text("取り込んだ履歴では、同日の近くに別の記録がありません。", style = MaterialTheme.typography.bodySmall)
                }
                // Bound to 11 rows. A Boolean marks the specific proof row without relying on color.
                (result.before + result.anchor + result.after).forEachIndexed { index, row ->
                    item(key = "play-$index", contentType = "moment") {
                        val anchor = index == result.before.size
                        val colors = MaterialTheme.colorScheme
                        val (title, artist) = names(row)
                        Card(
                            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                            colors = CardDefaults.cardColors(
                                containerColor = if (anchor) colors.primaryContainer else colors.surfaceContainer
                            )
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                if (anchor) Text("分析の根拠", style = MaterialTheme.typography.labelLarge)
                                Text(title, style = MaterialTheme.typography.titleMedium)
                                Text(artist, style = MaterialTheme.typography.bodyMedium)
                                val time = timeTitle.format(Instant.ofEpochMilli(row.playedAtEpochMs).atZone(zone))
                                val skipped = if (row.skipped == true) " ・ スキップの記録あり" else ""
                                Text("$time ・ ${exactDuration(row.msPlayed.coerceAtLeast(0))}$skipped",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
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
                        style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = onClose) { Text("閉じる") }
                }
                ListeningMomentSheet(evidence, zone, load, names)
            }
        }
    }
}
