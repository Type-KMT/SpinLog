package io.github.typekmt.spinlog.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankingCategory
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.ui.components.DeepDiveContent
import io.github.typekmt.spinlog.ui.components.DeviceBreakdownCard
import io.github.typekmt.spinlog.ui.components.TimelineTabContent
import io.github.typekmt.spinlog.ui.components.FilterChipRow
import io.github.typekmt.spinlog.ui.components.HeroSummaryCard
import io.github.typekmt.spinlog.ui.components.ListeningClockCard
import io.github.typekmt.spinlog.ui.components.LowSkipFavoritesCard
import io.github.typekmt.spinlog.ui.components.RediscoveryCard
import io.github.typekmt.spinlog.ui.components.WeekdayHourHeatmapCard
import io.github.typekmt.spinlog.ui.components.MetricStatGrid
import io.github.typekmt.spinlog.ui.components.PeriodSelectorStrip
import io.github.typekmt.spinlog.ui.components.RankingRowCard
import io.github.typekmt.spinlog.ui.components.TrendBarChartCard
import io.github.typekmt.spinlog.ui.components.TrendBarEntry
import io.github.typekmt.spinlog.ui.components.formatHours
import io.github.typekmt.spinlog.ui.components.formatPeriodScopeCaption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class MainTab(val label: String, val icon: ImageVector) {
    OVERVIEW("ホーム", Icons.Rounded.Dashboard),
    TRENDS("推移", Icons.Rounded.BarChart),
    RANKINGS("ランキング", Icons.Rounded.Leaderboard),
    TIMELINE("履歴", Icons.Rounded.History),
    DATA("データ", Icons.Rounded.Storage)
}

internal enum class MainScreenSurface {
    DEEP_DIVE,
    ONBOARDING,
    TABS
}

internal data class MainScreenBranchDecision(
    val surface: MainScreenSurface,
    val showBottomNavigation: Boolean,
    val showsPrivacyAndCacheControls: Boolean,
    val showsArtworkCacheError: Boolean,
    val canInvokeClearArtworkCache: Boolean,
    val canInvokeImport: Boolean
)

internal fun resolveMainScreenBranch(
    state: MainUiState,
    selectedTab: MainTab
): MainScreenBranchDecision {
    val isBusy = state.isBusy
    if (state.deepDiveReport != null) {
        return MainScreenBranchDecision(
            surface = MainScreenSurface.DEEP_DIVE,
            showBottomNavigation = false,
            showsPrivacyAndCacheControls = false,
            showsArtworkCacheError = false,
            canInvokeClearArtworkCache = false,
            canInvokeImport = false
        )
    }
    val showTabs = state.hasAnyRecords || state.hasImportBatches
    if (!showTabs) {
        return MainScreenBranchDecision(
            surface = MainScreenSurface.ONBOARDING,
            showBottomNavigation = false,
            showsPrivacyAndCacheControls = true,
            showsArtworkCacheError = state.artworkCacheErrorMessage != null,
            canInvokeClearArtworkCache = state.hasClearableArtworkCache && !isBusy,
            canInvokeImport = !isBusy
        )
    }
    val onDataTab = selectedTab == MainTab.DATA
    return MainScreenBranchDecision(
        surface = MainScreenSurface.TABS,
        showBottomNavigation = true,
        showsPrivacyAndCacheControls = onDataTab,
        showsArtworkCacheError = onDataTab && state.artworkCacheErrorMessage != null,
        canInvokeClearArtworkCache = onDataTab && state.hasClearableArtworkCache && !isBusy,
        canInvokeImport = onDataTab && !isBusy
    )
}

private enum class TrendGranularity(val label: String) {
    YEARLY("年別"),
    MONTHLY("月別")
}

private val IMPORT_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.OVERVIEW) }
    var trendGranularity by rememberSaveable { mutableStateOf(TrendGranularity.MONTHLY) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showWrappedExportDialog by remember { mutableStateOf(false) }
    val isBusy = state.isBusy
    val branch = resolveMainScreenBranch(state, selectedTab)

    // When batches exist with 0 valid playback records, open Data tab so results, history, and reset are immediately reachable
    LaunchedEffect(state.hasAnyRecords, state.hasImportBatches) {
        if (!state.hasAnyRecords && state.hasImportBatches) {
            selectedTab = MainTab.DATA
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importFile(uri)
        }
    }

    val launchFilePicker = {
        filePickerLauncher.launch(
            arrayOf("application/zip", "application/json", "application/octet-stream", "*/*")
        )
    }

    val wrappedExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportWrappedImage(uri)
        }
    }

    val requestWrappedExport = {
        if (!state.isBusy) {
            showWrappedExportDialog = true
        }
    }

    val activeDeepDive = state.deepDiveReport
    BackHandler(enabled = state.deepDiveTarget != null) {
        viewModel.navigateBackFromDeepDive()
    }

    val privacyBadgeText = when {
        state.privacySettings.offlineOnlyMode -> "Offline"
        state.privacySettings.canFetchExternalArtwork -> "oEmbed ON"
        else -> "Local"
    }

    Scaffold(
        topBar = {
            if (activeDeepDive != null) {
                TopAppBar(
                    title = {
                        Text(
                            text = activeDeepDive.target.displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = viewModel::navigateBackFromDeepDive) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "戻る"
                            )
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "SpinLog",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Black
                            )
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = privacyBadgeText,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (branch.showBottomNavigation) {
                NavigationBar {
                    MainTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            icon = { Icon(imageVector = tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        if (branch.surface == MainScreenSurface.DEEP_DIVE && activeDeepDive != null) {
            DeepDiveContent(
                report = activeDeepDive,
                archiveEarliestEpochMs = state.archiveEarliestEpochMs,
                archiveLatestEpochMs = state.archiveLatestEpochMs,
                sortMetric = state.rankingSortMetric,
                privacySettings = state.privacySettings,
                artworkState = state.deepDiveArtwork,
                onRequestArtwork = viewModel::requestArtworkForUri,
                onOpenDeepDive = viewModel::openDeepDive,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        } else if (branch.surface == MainScreenSurface.ONBOARDING) {
            EmptyOnboardingContent(
                state = state,
                isBusy = isBusy,
                onImportClick = launchFilePicker,
                onToggleOfflineOnly = viewModel::setOfflineOnlyMode,
                onToggleOEmbedOptIn = viewModel::setOEmbedArtworkOptIn,
                onClearArtworkCache = viewModel::clearArtworkCache,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        } else {
            when (selectedTab) {
                MainTab.OVERVIEW -> {
                    if (!state.hasAnyRecords) {
                        NoRecordsWithBatchesCard(
                            onOpenData = { selectedTab = MainTab.DATA },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    } else {
                        OverviewTabContent(
                            state = state,
                            viewModel = viewModel,
                            onOpenArtistRankings = {
                                viewModel.selectRankingCategory(RankingCategory.ARTISTS)
                                selectedTab = MainTab.RANKINGS
                            },
                            onOpenTrends = { selectedTab = MainTab.TRENDS },
                            onExportWrapped = requestWrappedExport,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    }
                }
                MainTab.TRENDS -> {
                    if (!state.hasAnyRecords) {
                        NoRecordsWithBatchesCard(
                            onOpenData = { selectedTab = MainTab.DATA },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    } else {
                        TrendsTabContent(
                            state = state,
                            viewModel = viewModel,
                            granularity = trendGranularity,
                            onGranularityChange = { trendGranularity = it },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    }
                }
                MainTab.RANKINGS -> {
                    if (!state.hasAnyRecords) {
                        NoRecordsWithBatchesCard(
                            onOpenData = { selectedTab = MainTab.DATA },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    } else {
                        RankingsTabContent(
                            state = state,
                            viewModel = viewModel,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    }
                }
                MainTab.TIMELINE -> {
                    if (!state.hasAnyRecords) {
                        NoRecordsWithBatchesCard(
                            onOpenData = { selectedTab = MainTab.DATA },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    } else {
                        TimelineTabContent(
                            state = state,
                            onSelectPeriod = viewModel::selectPeriod,
                            onToggle30s = viewModel::toggleMinDuration30s,
                            onTogglePodcasts = viewModel::toggleIncludePodcasts,
                            onToggleVideos = viewModel::toggleIncludeVideoTracks,
                            onSearchChange = viewModel::updateTimelineSearch,
                            onSelectDevice = viewModel::selectTimelineDevice,
                            onToggleOnlySkipped = viewModel::toggleTimelineOnlySkipped,
                            onToggleSortNewestFirst = viewModel::toggleTimelineSortNewestFirst,
                            onLoadMore = viewModel::loadMoreTimeline,
                            onOpenDeepDive = viewModel::openDeepDive,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    }
                }
                MainTab.DATA -> DataTabContent(
                    state = state,
                    isBusy = isBusy,
                    onImportClick = launchFilePicker,
                    onResetRequest = { showResetDialog = true },
                    onToggleOfflineOnly = viewModel::setOfflineOnlyMode,
                    onToggleOEmbedOptIn = viewModel::setOEmbedArtworkOptIn,
                    onClearArtworkCache = viewModel::clearArtworkCache,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }
        }
    }

    if (showWrappedExportDialog) {
        AlertDialog(
            onDismissRequest = { showWrappedExportDialog = false },
            title = { Text("Wrapped PNG を書き出す前に") },
            text = {
                Text(
                    "画像は端末内だけでローカル生成され、SpinLog 自身は外部通信を行いません（オフライン専用モードの契約は維持されます）。\n\n" +
                        "・画像には曲名・アーティスト名・聴取統計が含まれます（IPアドレスやアカウントIDは含まれません）。\n" +
                        "・次の保存先選択（SAF）で Google Drive などのクラウド対応保存先を選ぶと、選択先プロバイダによりクラウド同期される場合があります。\n" +
                        "・厳密な端末内保存を希望する場合は、端末内ローカルフォルダ（ダウンロード等）を選択してください。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWrappedExportDialog = false
                        wrappedExportLauncher.launch("spinlog_wrapped.png")
                    }
                ) {
                    Text("保存先を選択")
                }
            },
            dismissButton = {
                TextButton(onClick = { showWrappedExportDialog = false }) {
                    Text("キャンセル")
                }
            }
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("取り込みデータを初期化しますか？") },
            text = { Text("端末内DBに保存された再生履歴・取り込み履歴およびアートワークキャッシュをすべて削除します。元のZIPファイルや、すでにユーザーが書き出し保存したWrapped PNG画像は削除されません。") },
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

@Composable
private fun NoRecordsWithBatchesCard(
    onOpenData: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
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
                    text = "表示できる再生履歴がありません",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "取り込み履歴はありますが、有効な再生レコードが0件です。データタブから取り込み結果の確認、再取り込み、または初期化を行えます。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = onOpenData, shape = RoundedCornerShape(50)) {
                    Text("データ管理を開く")
                }
            }
        }
    }
}

@Composable
private fun EmptyOnboardingContent(
    state: MainUiState,
    isBusy: Boolean,
    onImportClick: () -> Unit,
    onToggleOfflineOnly: (Boolean) -> Unit,
    onToggleOEmbedOptIn: (Boolean) -> Unit,
    onClearArtworkCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "あなたのSpotify再生履歴を\n端末内だけで可視化",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "Spotify Extended Streaming History の標準ZIP（my_spotify_data.zip）またはJSONを選択してください。IPアドレスは破棄され、外部送信は一切行いません。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                    Button(
                        enabled = !isBusy,
                        onClick = onImportClick,
                        shape = RoundedCornerShape(50)
                    ) {
                        Icon(imageVector = Icons.Rounded.UploadFile, contentDescription = null)
                        Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                        Text("ZIP / JSON を取り込む")
                    }
                }
            }
        }

        if (state.isImporting || state.isClearing) {
            item {
                ImportProgressCard(
                    processedCount = state.importingProcessedCount,
                    isClearing = state.isClearing
                )
            }
        }

        state.errorMessage?.let { err ->
            item { ErrorBannerCard(message = err) }
        }

        item {
            PrivacyAndCacheSettingsCard(
                state = state,
                isBusy = isBusy,
                onToggleOfflineOnly = onToggleOfflineOnly,
                onToggleOEmbedOptIn = onToggleOEmbedOptIn,
                onClearArtworkCache = onClearArtworkCache
            )
        }
    }
}

@Composable
private fun OverviewTabContent(
    state: MainUiState,
    viewModel: MainViewModel,
    onOpenArtistRankings: () -> Unit,
    onOpenTrends: () -> Unit,
    onExportWrapped: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scopeCaption = formatPeriodScopeCaption(
        periodSelection = state.periodSelection,
        effectiveFilter = state.filter,
        archiveEarliestEpochMs = state.archiveEarliestEpochMs,
        archiveLatestEpochMs = state.archiveLatestEpochMs
    )

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.isImporting || state.isClearing) {
            item {
                ImportProgressCard(
                    processedCount = state.importingProcessedCount,
                    isClearing = state.isClearing
                )
            }
        }

        state.errorMessage?.let { err ->
            item { ErrorBannerCard(message = err) }
        }

        item {
            PeriodSelectorStrip(
                selected = state.periodSelection,
                availableYears = state.availableYears,
                onSelect = viewModel::selectPeriod,
                scopeCaption = scopeCaption
            )
        }

        item {
            FilterChipRow(
                filter = state.filter,
                onToggleMin30s = viewModel::toggleMinDuration30s,
                onTogglePodcasts = viewModel::toggleIncludePodcasts,
                onToggleVideoTracks = viewModel::toggleIncludeVideoTracks
            )
        }

        state.summary?.let { summary ->
            item {
                HeroSummaryCard(
                    summary = summary,
                    periodSelection = state.periodSelection,
                    scopeCaption = scopeCaption
                )
            }
            item {
                MetricStatGrid(summary = summary)
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Wrapped シェア画像（端末内生成）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = "選択中の期間のサマリーと Top 5（曲名・アーティスト名・聴取統計）を端末内だけで PNG 生成します。アプリ自身は外部送信しませんが、クラウド対応の保存先を選ぶと同期され得るため、厳密な端末内保存はローカル保存先をご利用ください。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                        )
                        Button(
                            enabled = !state.isBusy && !state.isExportingWrapped,
                            onClick = onExportWrapped,
                            shape = RoundedCornerShape(50)
                        ) {
                            Icon(imageVector = Icons.Rounded.Image, contentDescription = null)
                            Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                            Text(if (state.isExportingWrapped) "書き出し中…" else "Wrapped PNG を書き出す")
                        }
                        state.wrappedExportMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        state.wrappedExportError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        if (state.yearlyTrends.isNotEmpty()) {
            item {
                val yearlyEntries = state.yearlyTrends.map { bucket ->
                    TrendBarEntry(
                        shortLabel = "${bucket.year}",
                        fullLabel = "${bucket.year}年",
                        playCount = bucket.playCount,
                        totalMsPlayed = bucket.totalMsPlayed
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TrendBarChartCard(
                        title = "年別リスニング推移",
                        entries = yearlyEntries,
                        metric = RankingSortMetric.BY_TIME
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onOpenTrends) {
                            Text("月別・詳細推移を見る")
                        }
                    }
                }
            }
        }

        if (state.deviceShares.isNotEmpty()) {
            item {
                DeviceBreakdownCard(shares = state.deviceShares)
            }
        }

        if (state.topArtists.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Top 5 アーティスト",
                        style = MaterialTheme.typography.titleMedium
                    )
                    TextButton(onClick = onOpenArtistRankings) {
                        Text("すべて見る")
                    }
                }
            }
            val topFive = state.topArtists.take(5)
            val maxVal = topFive.firstOrNull()?.let {
                if (state.rankingSortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
            } ?: 1L
            itemsIndexed(topFive, key = { _, item -> "overview_${item.key}" }) { idx, item ->
                RankingRowCard(
                    rank = idx + 1,
                    item = item,
                    maxMetricValue = maxVal,
                    sortMetric = state.rankingSortMetric,
                    onClick = {
                        viewModel.openDeepDive(
                            DeepDiveTarget.Artist(
                                creatorKey = item.key,
                                displayTitle = item.title
                            )
                        )
                    }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun TrendsTabContent(
    state: MainUiState,
    viewModel: MainViewModel,
    granularity: TrendGranularity,
    onGranularityChange: (TrendGranularity) -> Unit,
    modifier: Modifier = Modifier
) {
    val scopeCaption = formatPeriodScopeCaption(
        periodSelection = state.periodSelection,
        effectiveFilter = state.filter,
        archiveEarliestEpochMs = state.archiveEarliestEpochMs,
        archiveLatestEpochMs = state.archiveLatestEpochMs
    )

    val entries = remember(state.yearlyTrends, state.monthlyTrends, granularity) {
        when (granularity) {
            TrendGranularity.YEARLY -> state.yearlyTrends.map { b ->
                TrendBarEntry(
                    shortLabel = "${b.year}",
                    fullLabel = "${b.year}年",
                    playCount = b.playCount,
                    totalMsPlayed = b.totalMsPlayed
                )
            }
            TrendGranularity.MONTHLY -> state.monthlyTrends.map { b ->
                TrendBarEntry(
                    shortLabel = String.format(Locale.US, "%02d/%02d", b.year % 100, b.month),
                    fullLabel = String.format(Locale.US, "%d年%d月", b.year, b.month),
                    playCount = b.playCount,
                    totalMsPlayed = b.totalMsPlayed
                )
            }
        }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            PeriodSelectorStrip(
                selected = state.periodSelection,
                availableYears = state.availableYears,
                onSelect = viewModel::selectPeriod,
                scopeCaption = scopeCaption
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrendGranularity.entries.forEach { g ->
                        FilterChip(
                            selected = granularity == g,
                            onClick = { onGranularityChange(g) },
                            shape = RoundedCornerShape(50),
                            label = { Text(g.label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.rankingSortMetric == RankingSortMetric.BY_TIME,
                        onClick = { viewModel.selectRankingSortMetric(RankingSortMetric.BY_TIME) },
                        shape = RoundedCornerShape(50),
                        label = { Text("時間") }
                    )
                    FilterChip(
                        selected = state.rankingSortMetric == RankingSortMetric.BY_PLAYS,
                        onClick = { viewModel.selectRankingSortMetric(RankingSortMetric.BY_PLAYS) },
                        shape = RoundedCornerShape(50),
                        label = { Text("回数") }
                    )
                }
            }
        }

        item {
            TrendBarChartCard(
                title = if (granularity == TrendGranularity.YEARLY) "年別推移" else "月別推移",
                entries = entries,
                metric = state.rankingSortMetric
            )
        }

        if (entries.isNotEmpty()) {
            item {
                Text(
                    text = "期間別内訳（新しい順）",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            val reversed = entries.asReversed()
            itemsIndexed(reversed, key = { _, e -> "trend_${e.fullLabel}" }) { _, entry ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = entry.fullLabel,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "%s / %,d回",
                                formatHours(entry.totalMsPlayed),
                                entry.playCount
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        state.insights?.let { insights ->
            item {
                ListeningClockCard(insights = insights)
            }
            item {
                WeekdayHourHeatmapCard(insights = insights)
            }
            item {
                RediscoveryCard(
                    insights = insights,
                    onOpenDeepDive = { target ->
                        viewModel.openDeepDive(target, PeriodSelection.AllTime)
                    }
                )
            }
            item {
                LowSkipFavoritesCard(
                    insights = insights,
                    onOpenDeepDive = viewModel::openDeepDive
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun RankingsTabContent(
    state: MainUiState,
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val scopeCaption = formatPeriodScopeCaption(
        periodSelection = state.periodSelection,
        effectiveFilter = state.filter,
        archiveEarliestEpochMs = state.archiveEarliestEpochMs,
        archiveLatestEpochMs = state.archiveLatestEpochMs
    )
    val items = state.activeRankings
    val maxMetric = items.firstOrNull()?.let {
        if (state.rankingSortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
    } ?: 1L

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            PeriodSelectorStrip(
                selected = state.periodSelection,
                availableYears = state.availableYears,
                onSelect = viewModel::selectPeriod,
                scopeCaption = scopeCaption
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.rankingCategory == RankingCategory.ARTISTS,
                    onClick = { viewModel.selectRankingCategory(RankingCategory.ARTISTS) },
                    shape = RoundedCornerShape(50),
                    label = { Text("アーティスト") }
                )
                FilterChip(
                    selected = state.rankingCategory == RankingCategory.TRACKS,
                    onClick = { viewModel.selectRankingCategory(RankingCategory.TRACKS) },
                    shape = RoundedCornerShape(50),
                    label = { Text("曲") }
                )
                FilterChip(
                    selected = state.rankingCategory == RankingCategory.ALBUMS,
                    onClick = { viewModel.selectRankingCategory(RankingCategory.ALBUMS) },
                    shape = RoundedCornerShape(50),
                    label = { Text("アルバム") }
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.rankingSortMetric == RankingSortMetric.BY_TIME,
                    onClick = { viewModel.selectRankingSortMetric(RankingSortMetric.BY_TIME) },
                    shape = RoundedCornerShape(50),
                    label = { Text("再生時間順") }
                )
                FilterChip(
                    selected = state.rankingSortMetric == RankingSortMetric.BY_PLAYS,
                    onClick = { viewModel.selectRankingSortMetric(RankingSortMetric.BY_PLAYS) },
                    shape = RoundedCornerShape(50),
                    label = { Text("再生回数順") }
                )
            }
        }

        if (items.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Text(
                        text = "現在のフィルタ・期間条件に一致する項目がありません。",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            itemsIndexed(items, key = { _, item -> "rank_${state.rankingCategory.name}_${item.key}" }) { idx, item ->
                RankingRowCard(
                    rank = idx + 1,
                    item = item,
                    maxMetricValue = maxMetric,
                    sortMetric = state.rankingSortMetric,
                    onClick = {
                        val target = when (state.rankingCategory) {
                            RankingCategory.ARTISTS -> DeepDiveTarget.Artist(
                                creatorKey = item.key,
                                displayTitle = item.title
                            )
                            RankingCategory.TRACKS -> DeepDiveTarget.Track(
                                itemKey = item.key,
                                displayTitle = item.title,
                                displaySubtitle = item.subtitle
                            )
                            RankingCategory.ALBUMS -> DeepDiveTarget.Album(
                                albumKey = item.key,
                                displayTitle = item.title,
                                displaySubtitle = item.subtitle
                            )
                        }
                        viewModel.openDeepDive(target)
                    }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun DataTabContent(
    state: MainUiState,
    isBusy: Boolean,
    onImportClick: () -> Unit,
    onResetRequest: () -> Unit,
    onToggleOfflineOnly: (Boolean) -> Unit,
    onToggleOEmbedOptIn: (Boolean) -> Unit,
    onClearArtworkCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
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
                        text = "ローカルデータ管理",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "新しい Spotify Extended Streaming History の標準ZIPまたはJSONを取り込むと、重複を自動スキップして差分のみ追加されます（IPアドレスは保存されません）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            enabled = !isBusy,
                            onClick = onImportClick,
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(if (state.hasAnyRecords) "新しい ZIP で更新（マージ）" else "ZIP / JSON を取り込む")
                        }
                        if (state.hasAnyRecords || state.hasImportBatches) {
                            OutlinedButton(
                                enabled = !isBusy,
                                onClick = onResetRequest,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text("初期化")
                            }
                        }
                    }
                }
            }
        }

        item {
            PrivacyAndCacheSettingsCard(
                state = state,
                isBusy = isBusy,
                onToggleOfflineOnly = onToggleOfflineOnly,
                onToggleOEmbedOptIn = onToggleOEmbedOptIn,
                onClearArtworkCache = onClearArtworkCache
            )
        }

        if (state.isImporting || state.isClearing) {
            item {
                ImportProgressCard(
                    processedCount = state.importingProcessedCount,
                    isClearing = state.isClearing
                )
            }
        }

        state.errorMessage?.let { err ->
            item { ErrorBannerCard(message = err) }
        }

        state.lastOutcome?.let { outcome ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "直近の取り込み結果",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text("ファイル: ${outcome.sourceDisplayName}（${outcome.filesProcessed} JSON）")
                        Text("新規追加: ${outcome.insertedCount} 件 / 重複スキップ: ${outcome.duplicateSkippedCount} 件")
                        if (outcome.invalidRecordCount > 0) {
                            Text("不正レコード除外: ${outcome.invalidRecordCount} 件")
                        }
                    }
                }
            }
        }

        if (state.importBatches.isNotEmpty()) {
            item {
                Text(
                    text = "取り込み履歴（${state.importBatches.size}回）",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            itemsIndexed(state.importBatches, key = { _, b -> "batch_${b.id}" }) { _, batch ->
                val dateText = Instant.ofEpochMilli(batch.importedAtEpochMs)
                    .atZone(ZoneId.systemDefault())
                    .format(IMPORT_TIME_FORMATTER)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = batch.sourceDisplayName,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "$dateText ・ 新規 ${batch.insertedCount} 件 / 重複 ${batch.duplicateSkippedCount} 件（${batch.filesProcessed} JSON）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun PrivacyAndCacheSettingsCard(
    state: MainUiState,
    isBusy: Boolean,
    onToggleOfflineOnly: (Boolean) -> Unit,
    onToggleOEmbedOptIn: (Boolean) -> Unit,
    onClearArtworkCache: () -> Unit
) {
    val cacheSummaryText = when {
        state.artworkCacheListingFailed ->
            "ローカルキャッシュ: 表示可能 ${state.artworkCacheCount} 件 / 残存ファイル状態を確認できませんでした"
        state.artworkResidualFileCount > state.artworkCacheCount ->
            "ローカルキャッシュ: 表示可能 ${state.artworkCacheCount} 件（ディスク残存ファイル: ${state.artworkResidualFileCount} 件）"
        else ->
            "ローカルキャッシュ: ${state.artworkCacheCount} 件"
    }
    val clearButtonLabel = if (state.artworkCacheErrorMessage != null || state.artworkCacheListingFailed) {
        "キャッシュを再削除"
    } else {
        "キャッシュを削除"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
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
                text = "プライバシー・外部通信設定",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "初期状態はオフライン専用（外部通信ゼロ）です。アートワーク表示はオプトインをONにし、オフライン専用モードをOFFにした場合のみオンデマンドで取得し端末内キャッシュ（30日TTL）へ保存します。履歴内のIPアドレス・ユーザーID・再生日時・再生回数・検索語は送信しませんが、通信の性質上、閲覧対象の公開SpotifyカタログIDと端末の通常の接続元IPアドレス・User-Agent等が通信先（Spotify / CDN）へ伝わり、閲覧対象から嗜好を推測される可能性があります。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "オフライン専用モード",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "ONの間は新規の外部通信とSpotify外部アプリ／Webへの遷移を停止します（許可済みキャッシュ表示はオフラインのまま利用可能）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.privacySettings.offlineOnlyMode,
                    onCheckedChange = onToggleOfflineOnly
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Spotify oEmbed アートワーク取得（オプトイン）",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (state.privacySettings.offlineOnlyMode) {
                            "オフライン専用モードONのため新規取得は停止中です（既存の許可済みキャッシュのみ表示）"
                        } else {
                            "詳細画面表示時に公開SpotifyカタログIDのみ送信します（接続元IP等は通常のHTTPS通信として通信先に伝わります）"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.privacySettings.oEmbedArtworkOptIn,
                    onCheckedChange = onToggleOEmbedOptIn
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = cacheSummaryText,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    enabled = state.hasClearableArtworkCache && !isBusy,
                    onClick = onClearArtworkCache,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(clearButtonLabel)
                }
            }
            state.artworkCacheErrorMessage?.let { cacheErr ->
                Text(
                    text = cacheErr,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun ImportProgressCard(processedCount: Int, isClearing: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = if (isClearing) {
                    "データを初期化中..."
                } else {
                    "取り込み中... ${String.format(Locale.US, "%,d", processedCount)} 件処理済み"
                },
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
private fun ErrorBannerCard(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(14.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}
