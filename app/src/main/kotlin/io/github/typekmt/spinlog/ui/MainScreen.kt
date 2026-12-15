package io.github.typekmt.spinlog.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showResetDialog by remember { mutableStateOf(false) }
    val isBusy = state.isImporting || state.isClearing

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importFile(uri)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "SpinLog",
                        fontWeight = FontWeight.Bold
                    )
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Spotify Extended Streaming History の ZIP または JSON を端末内でローカル取り込みします（IPアドレスは保存されません）。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    enabled = !isBusy,
                    onClick = {
                        filePickerLauncher.launch(
                            arrayOf("application/zip", "application/json", "application/octet-stream", "*/*")
                        )
                    }
                ) {
                    Text(if (state.summary == null) "ZIP / JSON を取り込む" else "新しい ZIP で更新（マージ）")
                }

                if (state.summary != null) {
                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = { showResetDialog = true }
                    ) {
                        Text("初期化")
                    }
                }
            }

            if (state.isImporting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "取り込み中... ${state.importingProcessedCount} 件処理済み",
                    style = MaterialTheme.typography.labelLarge
                )
            } else if (state.isClearing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "データを初期化中...",
                    style = MaterialTheme.typography.labelLarge
                )
            }

            state.errorMessage?.let { err ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Text(
                        text = err,
                        modifier = Modifier.padding(12.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            state.lastOutcome?.let { outcome ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("直近の取り込み結果", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("ファイル: ${outcome.sourceDisplayName}（${outcome.filesProcessed} JSON）")
                        Text("新規追加: ${outcome.insertedCount} 件 / 重複スキップ: ${outcome.duplicateSkippedCount} 件")
                        if (outcome.invalidRecordCount > 0) {
                            Text("不正レコード除外: ${outcome.invalidRecordCount} 件")
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val onlyOver30s = state.filter.minMsPlayed >= AnalyticsFilter.DEFAULT_MIN_MS_PLAYED
                FilterChip(
                    selected = onlyOver30s,
                    onClick = { viewModel.toggleMinDuration30s(!onlyOver30s) },
                    label = { Text("30秒以上のみ") }
                )
                FilterChip(
                    selected = state.filter.includePodcasts,
                    onClick = { viewModel.toggleIncludePodcasts(!state.filter.includePodcasts) },
                    label = { Text("ポッドキャスト含む") }
                )
            }

            state.summary?.let { summary ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("集計サマリー", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = String.format(Locale.US, "%.1f 時間", summary.totalHours),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("再生回数: ${summary.totalPlays} 回")
                        Text("ユニーク曲数: ${summary.uniqueTitles} / アーティスト: ${summary.uniqueCreators} / アルバム: ${summary.uniqueAlbums}")
                    }
                }
            }

            if (state.topArtists.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Top 5 アーティスト（再生時間順）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        state.topArtists.forEachIndexed { index, item ->
                            val hours = item.totalMsPlayed / 3_600_000.0
                            Text(
                                text = String.format(Locale.US, "%d. %s — %.1f時間（%d回）", index + 1, item.title, hours, item.playCount),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("取り込みデータを初期化しますか？") },
            text = { Text("端末内DBに保存された再生履歴をすべて削除します。元のZIPファイルは削除されません。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        viewModel.clearAllData()
                    }
                ) {
                    Text("初期化する")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("キャンセル")
                }
            }
        )
    }
}
