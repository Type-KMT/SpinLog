package io.github.typekmt.spinlog.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.typekmt.spinlog.core.analytics.ListeningSessions
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankingCategory
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.ui.alias.AliasEditorDialog
import io.github.typekmt.spinlog.ui.alias.AliasPresentation
import io.github.typekmt.spinlog.ui.components.CalendarRangeDialog
import io.github.typekmt.spinlog.ui.components.ListeningEraWorkbench
import io.github.typekmt.spinlog.ui.components.ListeningMomentSheet
import io.github.typekmt.spinlog.ui.components.ListeningMomentDialog
import io.github.typekmt.spinlog.ui.components.SpinLogFlagshipDemo
import io.github.typekmt.spinlog.ui.components.ListeningStoriesCard
import io.github.typekmt.spinlog.ui.components.ListeningSessionsCard
import io.github.typekmt.spinlog.ui.components.DeepDiveContent
import io.github.typekmt.spinlog.ui.components.DeviceBreakdownCard
import io.github.typekmt.spinlog.ui.components.TimelineTabContent
import io.github.typekmt.spinlog.ui.components.formatDateRange
import io.github.typekmt.spinlog.ui.components.listeningDurationLabel
import io.github.typekmt.spinlog.ui.components.periodSelectionLabel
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
import io.github.typekmt.spinlog.ui.components.calendarTrendEntries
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

private enum class TrendSection(val label: String) {
    CALENDAR("月と年"),
    RHYTHM("時間帯"),
    STORIES("再会"),
    SESSIONS("まとまり")
}

private enum class TrendGranularity(val label: String) {
    YEARLY("年別"),
    MONTHLY("月別")
}

private val IMPORT_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.US)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.OVERVIEW) }
    var trendGranularity by rememberSaveable { mutableStateOf(TrendGranularity.MONTHLY) }
    var trendSection by rememberSaveable { mutableStateOf(TrendSection.CALENDAR) }
    // Keep search on return from detail, but do not put queries into saved instance state.
    var rankQuery by remember(state.hasAnyRecords, state.filter, state.rankingCategory) { mutableStateOf("") }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var storyMoment by remember { mutableStateOf<ListeningEraCompare.Evidence?>(null) }
    var showEraWorkbench by rememberSaveable { mutableStateOf(false) }
    var showFlagshipDemo by rememberSaveable { mutableStateOf(false) }
    var showAliasDialog by rememberSaveable { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showWrappedExportDialog by remember { mutableStateOf(false) }
    var wrappedAggregatesOnly by rememberSaveable { mutableStateOf(false) }
    var pendingWrappedMode by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var wrappedPickerUnavailable by remember { mutableStateOf(false) }
    val isBusy = state.isBusy
    val branch = resolveMainScreenBranch(state, selectedTab)
    // A different dataset window must not restore one of its old scroll/selection slots.
    val tabState = key(state.periodSelection, state.filter) { rememberSaveableStateHolder() }
    var showDetailSettings by remember(state.deepDiveTarget) { mutableStateOf(false) }
    var hadRecords by remember { mutableStateOf(false) }

    // When batches exist with 0 valid playback records, open Data tab so results, history, and reset are immediately reachable
    LaunchedEffect(state.hasAnyRecords, state.hasImportBatches) {
        if (hadRecords && !state.hasAnyRecords) {
            storyMoment = null
            showFilters = false
            trendSection = TrendSection.CALENDAR
            showEraWorkbench = false
            showAliasDialog = false
            MainTab.entries.forEach { tabState.removeState(it.name) }
            selectedTab = MainTab.OVERVIEW
        }
        if (state.hasAnyRecords) showFlagshipDemo = false
        hadRecords = state.hasAnyRecords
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
        val mode = pendingWrappedMode
        pendingWrappedMode = null
        if (uri != null && mode != null) viewModel.exportWrappedImage(uri, mode)
    }

    val requestWrappedExport = {
        if (!state.isBusy) {
            wrappedAggregatesOnly = false
            showWrappedExportDialog = true
        }
    }

    LaunchedEffect(showAliasDialog) { viewModel.setAliasEditorOpen(showAliasDialog) }
    val activeDeepDive = state.deepDiveReport
    BackHandler(enabled = state.deepDiveTarget != null) {
        if (showDetailSettings) showDetailSettings = false else viewModel.navigateBackFromDeepDive()
    }

    val privacyBadgeText = when {
        state.privacySettings.offlineOnlyMode -> "オフライン"
        state.privacySettings.canFetchExternalArtwork -> "画像取得 ON"
        else -> "画像取得 OFF"
    }

    Scaffold(
        topBar = {
            if (activeDeepDive != null) {
                TopAppBar(
                    title = {
                        Text(
                            text = state.aliasPresentation.targetTitle(activeDeepDive.target),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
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
                                text = when {
                                    !branch.showBottomNavigation || selectedTab == MainTab.OVERVIEW -> "SpinLog"
                                    selectedTab == MainTab.DATA -> "データと設定"
                                    else -> selectedTab.label
                                },
                                modifier = Modifier.weight(1f, fill = false),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
                    val largeText = LocalDensity.current.fontScale >= 1.4f
                    MainTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            icon = { Icon(imageVector = tab.icon, contentDescription = null) },
                            label = {
                                val compact = when (tab) {
                                    MainTab.RANKINGS -> "順位"
                                    MainTab.DATA -> if (largeText) "管理" else tab.label
                                    MainTab.OVERVIEW -> if (largeText) "概要" else tab.label
                                    else -> tab.label
                                }
                                Text(compact)
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        if (branch.surface == MainScreenSurface.DEEP_DIVE && activeDeepDive != null) {
            DeepDiveContent(
                report = activeDeepDive,
                aliases = state.aliasPresentation,
                onOpenDataSettings = { showDetailSettings = true },
                archiveMonths = state.archiveMonths,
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
                onOpenDemo = { showFlagshipDemo = true },
                onToggleOfflineOnly = viewModel::setOfflineOnlyMode,
                onToggleOEmbedOptIn = viewModel::setOEmbedArtworkOptIn,
                onClearArtworkCache = viewModel::clearArtworkCache,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        } else {
            // Only a stable tab name is used as a key, never item identities or search queries.
            tabState.SaveableStateProvider(selectedTab.name) {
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
                                onOpenFilters = { showFilters = true },
                                viewModel = viewModel,
                                onOpenArtistRankings = {
                                    viewModel.selectRankingCategory(RankingCategory.ARTISTS)
                                    selectedTab = MainTab.RANKINGS
                                },
                                onOpenTrends = {
                                    trendGranularity = TrendGranularity.MONTHLY
                                    trendSection = TrendSection.CALENDAR
                                    selectedTab = MainTab.TRENDS
                                },
                                onExportWrapped = requestWrappedExport,
                                onOpenEraWorkbench = { showEraWorkbench = true },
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
                                onOpenFilters = { showFilters = true },
                                viewModel = viewModel,
                                section = trendSection,
                                onSectionChange = { trendSection = it },
                                onOpenEraWorkbench = { showEraWorkbench = true },
                                granularity = trendGranularity,
                                onGranularityChange = { trendGranularity = it },
                                onOpenStoryMoment = { epochMs, hash -> storyMoment = ListeningEraCompare.Evidence(hash, epochMs) },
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
                                onOpenFilters = { showFilters = true },
                                query = rankQuery,
                                onQuery = { rankQuery = it },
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
                            val input by viewModel.timelineInput.collectAsStateWithLifecycle()
                            TimelineTabContent(
                                state = state,
                                input = input.query,
                                requestedLimit = input.limit,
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
                        onOpenAliasEditor = { showAliasDialog = true },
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
    }

    storyMoment?.takeIf { state.hasAnyRecords && !state.isClearing }?.let { evidence ->
        ListeningMomentDialog(evidence, state.filter.zoneId, load = {
            viewModel.listeningMoment(evidence.epochMs, evidence.recordHash, state.filter.zoneId)
        }, names = { row -> state.aliasPresentation.title(row) to state.aliasPresentation.creator(row) },
            onClose = { storyMoment = null })
    }

    if (showEraWorkbench && state.hasAnyRecords && !state.isClearing) {
        ListeningEraWorkbench(
            latestEpochMs = state.archiveLatestEpochMs,
            earliestEpochMs = state.archiveEarliestEpochMs,
            filter = state.filter,
            load = { request -> viewModel.listeningEraComparison(request, state.filter) },
            aliases = { track -> state.aliasPresentation.targetTitle(track) to state.aliasPresentation.targetSubtitle(track) },
            moment = { evidence ->
                ListeningMomentSheet(evidence, state.filter.zoneId, load = {
                    viewModel.listeningMoment(evidence.epochMs, evidence.recordHash, state.filter.zoneId)
                }, names = { row -> state.aliasPresentation.title(row) to state.aliasPresentation.creator(row) })
            },
            onClose = { showEraWorkbench = false }
        )
    }
    if (showFlagshipDemo && !state.hasAnyRecords) {
        SpinLogFlagshipDemo { showFlagshipDemo = false }
    }

    if (showFilters && state.hasAnyRecords && !state.isClearing) {
        AlertDialog(
            onDismissRequest = { showFilters = false },
            title = { Text("集計の対象") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("この条件はほかのタブにも反映されます。", style = MaterialTheme.typography.bodyMedium)
                    val filter = state.filter
                    val longOnly = filter.minMsPlayed >= AnalyticsFilter.DEFAULT_MIN_MS_PLAYED
                    ChoiceChip("30秒以上のみ", longOnly) { viewModel.toggleMinDuration30s(!longOnly) }
                    ChoiceChip("動画も含む", filter.includeVideoTracks) {
                        viewModel.toggleIncludeVideoTracks(!filter.includeVideoTracks)
                    }
                    ChoiceChip("ポッドキャストも含む", filter.includePodcasts) {
                        viewModel.toggleIncludePodcasts(!filter.includePodcasts)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFilters = false }) { Text("閉じる") } }
        )
    }

    if (showAliasDialog && state.hasAnyRecords && !state.isClearing) {
        val session by viewModel.aliasSession.collectAsStateWithLifecycle()
        if (state.aliasPresentation === AliasPresentation.Original) {
            AlertDialog(
                onDismissRequest = { showAliasDialog = false },
                title = { Text("表示名") },
                text = { Text("対象を準備中…") },
                confirmButton = { TextButton(onClick = { showAliasDialog = false }) { Text("閉じる") } }
            )
        } else {
            AliasEditorDialog(
                members = state.aliasPresentation.members,
                book = session.book,
                mode = session.mode,
                onBookChange = viewModel::updateAliasBook,
                onModeChange = viewModel::updateAliasMode,
                onDismiss = { showAliasDialog = false }
            )
        }
    }

    if (showDetailSettings && activeDeepDive != null) {
        AlertDialog(
            onDismissRequest = { showDetailSettings = false },
            title = { Text("外部通信設定") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("オフライン専用を解除して画像取得を許可すると、開いている詳細の画像も取得対象です。")
                    CommunicationControls(
                        state = state,
                        onToggleOfflineOnly = viewModel::setOfflineOnlyMode,
                        onToggleOEmbedOptIn = viewModel::setOEmbedArtworkOptIn
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetailSettings = false }) {
                    Text("詳細に戻る")
                }
            }
        )
    }

    if (showWrappedExportDialog) {
        AlertDialog(
            onDismissRequest = { showWrappedExportDialog = false },
            title = { Text("Wrapped PNG を書き出す前に") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(periodSelectionLabel(state.periodSelection), style = MaterialTheme.typography.titleMedium)
                    formatPeriodScopeCaption(state.periodSelection, state.filter,
                        state.archiveEarliestEpochMs, state.archiveLatestEpochMs)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                    state.summary?.let {
                        Text("${listeningDurationLabel(it.totalMsPlayed)}  ·  ${it.totalPlays}回",
                            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    Text("画像に載せる情報", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip("ランキング付き", !wrappedAggregatesOnly) { wrappedAggregatesOnly = false }
                        ChoiceChip("集計だけ", wrappedAggregatesOnly) { wrappedAggregatesOnly = true }
                    }
                    Text(if (wrappedAggregatesOnly) {
                        "期間・フィルター・合計値だけを載せます。曲名・歌手名・ピーク時間帯・最多曜日・端末名は表示しません。"
                    } else {
                        "曲・アーティストの原文名を各最大5件（${sortLabel(state.rankingSortMetric)}）と、ピーク時間帯・最多曜日・端末名を載せます。"
                    })
                    Text(
                        "IPアドレスやアカウントIDは含めません。Google Driveなどを保存先に選ぶと同期されることがあります。端末内だけに残すなら、ダウンロードなどローカルの保存先を選んでください。",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWrappedExportDialog = false
                        val summaryOnly = wrappedAggregatesOnly
                        pendingWrappedMode = summaryOnly
                        try {
                            wrappedExportLauncher.launch(if (summaryOnly) "spinlog_summary.png" else "spinlog_wrapped.png")
                        } catch (_: android.content.ActivityNotFoundException) {
                            pendingWrappedMode = null
                            wrappedPickerUnavailable = true
                        }
                    },
                    enabled = !state.isBusy && state.summary != null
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

    if (wrappedPickerUnavailable) {
        AlertDialog(
            onDismissRequest = { wrappedPickerUnavailable = false },
            title = { Text("保存先を開けませんでした") },
            text = { Text("この端末でファイル選択が利用可能か確認してください。書き出しは行っていません。") },
            confirmButton = { TextButton(onClick = { wrappedPickerUnavailable = false }) { Text("閉じる") } }
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("取り込みデータを初期化しますか？") },
            text = {
                Text(
                    "端末内DBに保存された再生履歴・取り込み履歴および画像キャッシュを削除し、このセッションの表示名も戻します。元のZIP、書き出した名前のファイルやPNGは削除されません。",
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        viewModel.clearAllData()
                    },
                    enabled = !state.isBusy && (state.hasAnyRecords || state.hasImportBatches)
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
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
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
    onOpenDemo: () -> Unit,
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
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "あの頃、何を聴いてた？",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "Spotifyの再生履歴で、よく聴いた曲や久しぶりの再会を振り返れます。",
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
                    OutlinedButton(onClick = onOpenDemo, enabled = !isBusy) {
                        Text("架空の履歴で試す")
                    }
                    Text("ログイン不要。端末内で解析し、履歴のIPアドレスは保存しません。",
                        style = MaterialTheme.typography.bodySmall)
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

        item(key = "file-guide") {
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("どのファイルを使う？", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text("Spotifyの「拡張ストリーミング履歴」（Extended Streaming History）のZIP（my_spotify_data.zip）か、展開した履歴JSONを選びます。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    }
}

private fun sortLabel(metric: RankingSortMetric): String =
    if (metric == RankingSortMetric.BY_TIME) "再生時間順" else "再生回数順"

@Composable
private fun rememberCalendarEntries(state: MainUiState): List<TrendBarEntry> = remember(
    state.monthlyTrends, state.filter, state.archiveEarliestEpochMs, state.archiveLatestEpochMs,
    state.archiveMonths
) {
    calendarTrendEntries(
        state.monthlyTrends, state.filter, state.archiveEarliestEpochMs,
        state.archiveLatestEpochMs, state.archiveMonths
    )
}

@Composable
private fun rememberYearlyEntries(state: MainUiState): List<TrendBarEntry> = remember(state.yearlyTrends) {
    state.yearlyTrends.map { bucket ->
        TrendBarEntry(
            shortLabel = "${bucket.year}",
            fullLabel = "${bucket.year}年",
            playCount = bucket.playCount,
            totalMsPlayed = bucket.totalMsPlayed
        )
    }
}

@Composable
private fun DashboardFilters(filter: AnalyticsFilter, onOpenFilters: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val caption = buildString {
        append(if (filter.minMsPlayed == 0L) "下限なし" else "${listeningDurationLabel(filter.minMsPlayed)}以上")
        append("  ·  曲")
        if (filter.includeVideoTracks) append("・動画")
        if (filter.includePodcasts) append("・ポッドキャスト")
        if (filter.includeAudiobooks) append("・オーディオブック")
    }
    Surface(
        onClick = onOpenFilters, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(caption, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("絞り込み", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun OverviewTabContent(
    state: MainUiState,
    onOpenFilters: () -> Unit,
    viewModel: MainViewModel,
    onOpenArtistRankings: () -> Unit,
    onOpenTrends: () -> Unit,
    onExportWrapped: () -> Unit,
    onOpenEraWorkbench: () -> Unit,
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
            item(key = "progress", contentType = "progress") {
                ImportProgressCard(
                    processedCount = state.importingProcessedCount,
                    isClearing = state.isClearing
                )
            }
        }

        state.errorMessage?.let { err ->
            item(key = "error", contentType = "error") { ErrorBannerCard(message = err) }
        }

        item(key = "period", contentType = "period") {
            PeriodSelectorStrip(
                selected = state.periodSelection,
                availableYears = state.availableYears,
                onSelect = viewModel::selectPeriod,
                scopeCaption = scopeCaption
            )
        }

        item(key = "filters", contentType = "filters") {
            DashboardFilters(state.filter, onOpenFilters)
        }

        state.summary?.let { summary ->
            val hasObservation = state.periodSelection !is PeriodSelection.CustomRange || state.archiveMonths.isNotEmpty()
            item(key = "shelf", contentType = "shelf") {
                val first = state.topTracks.firstOrNull()
                if (first != null && summary.totalPlays > 0) {
                    ListeningShelf(
                        state, first, onOpen = { target -> viewModel.openDeepDive(target) },
                        onCompare = onOpenEraWorkbench
                    )
                } else {
                    OutlinedButton(onClick = onOpenEraWorkbench, enabled = !state.isBusy) {
                        Text("ほかの2期間を比べる")
                    }
                }
            }
            item(key = "summary", contentType = "summary") {
                if (hasObservation) HeroSummaryCard(
                    summary = summary,
                    periodSelection = state.periodSelection,
                    scopeCaption = null
                ) else Text(
                    "この指定期間には取り込まれた記録がありません。再生回数は不明です。",
                    style = MaterialTheme.typography.bodyLarge
                )
            }
            if (hasObservation) item(key = "wrapped", contentType = "wrapped") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        enabled = !state.isBusy && !state.isExportingWrapped,
                        onClick = onExportWrapped
                    ) {
                        Icon(imageVector = Icons.Rounded.Image, contentDescription = null)
                        Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                        Text(if (state.isExportingWrapped) "書き出し中…" else "この期間のWrappedを作る")
                    }
                    state.wrappedExportMessage?.let { msg ->
                        Text(text = msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    state.wrappedExportError?.let { err ->
                        Text(text = err, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (hasObservation) item(key = "metrics", contentType = "metrics") { MetricStatGrid(summary = summary) }
            item(key = "months", contentType = "chart") {
                TrendBarChartCard(
                    title = "月別の再生時間",
                    entries = rememberCalendarEntries(state),
                    metric = RankingSortMetric.BY_TIME,
                    scopeKey = state.filter,
                    comparisonFilter = state.filter
                )
                TextButton(onClick = onOpenTrends) { Text("月ごとの内訳・時間帯・再会を見る") }
            }

        }

        if (state.yearlyTrends.isNotEmpty()) {
            item(key = "years", contentType = "chart") {
                TrendBarChartCard(
                    title = "年別の再生時間",
                    entries = rememberYearlyEntries(state),
                    metric = RankingSortMetric.BY_TIME,
                    scopeKey = state.filter
                )
            }
        }

        if (state.deviceShares.isNotEmpty()) {
            item(key = "devices", contentType = "devices") {
                DeviceBreakdownCard(shares = state.deviceShares)
            }
        }

        if (state.topArtists.isNotEmpty()) {
            item(key = "artists", contentType = "heading") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "アーティスト上位${minOf(5, state.topArtists.size)}件\n${sortLabel(state.rankingSortMetric)}",
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium
                    )
                    TextButton(onClick = onOpenArtistRankings) {
                        Text("順位を見る")
                    }
                }
            }
            val topFive = state.topArtists.take(5)
            val maxVal = topFive.firstOrNull()?.let {
                if (state.rankingSortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
            } ?: 1L
            itemsIndexed(topFive, key = { _, item -> "overview_${item.key}" }, contentType = { _, _ -> "ranking" }) { idx, item ->
                val (label, subtitle) = state.aliasPresentation.rankedLabels(item, RankingCategory.ARTISTS)
                RankingRowCard(
                    rank = idx + 1,
                    item = item.copy(title = label, subtitle = subtitle),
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

        item(key = "end", contentType = "spacer") { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrendsTabContent(
    state: MainUiState,
    onOpenFilters: () -> Unit,
    viewModel: MainViewModel,
    section: TrendSection,
    onSectionChange: (TrendSection) -> Unit,
    onOpenEraWorkbench: () -> Unit,
    granularity: TrendGranularity,
    onGranularityChange: (TrendGranularity) -> Unit,
    onOpenStoryMoment: (Long, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val sessionsOpen = section == TrendSection.SESSIONS
    var sessionsGap by rememberSaveable { mutableStateOf(ListeningSessions.Gap.DEFAULT.name) }
    val gap = ListeningSessions.Gap.valueOf(sessionsGap)
    // Above the virtualized list: a scroll past this card must not restart the archive scan.
    val sessions = if (sessionsOpen) {
        key(viewModel, state.filter, gap) {
            val stream = remember { viewModel.listeningSessions(state.filter, gap) }
            stream.collectAsStateWithLifecycle(initialValue = null).value
        }
    } else null
    val storiesExpanded = section == TrendSection.STORIES
    val stories = if (storiesExpanded) {
        val storyFlow = remember(viewModel) { viewModel.listeningStories() }
        storyFlow.collectAsStateWithLifecycle(initialValue = null).value
    } else null
    var showCalendarComparison by rememberSaveable { mutableStateOf(false) }
    val scopeCaption = formatPeriodScopeCaption(
        periodSelection = state.periodSelection,
        effectiveFilter = state.filter,
        archiveEarliestEpochMs = state.archiveEarliestEpochMs,
        archiveLatestEpochMs = state.archiveLatestEpochMs
    )

    val entries = if (section == TrendSection.CALENDAR) {
        when (granularity) {
            TrendGranularity.YEARLY -> rememberYearlyEntries(state)
            TrendGranularity.MONTHLY -> rememberCalendarEntries(state)
        }
    } else emptyList()
    var expanded by rememberSaveable(granularity, state.periodSelection) { mutableStateOf(false) }
    val listState = rememberSaveable(state.filter, granularity, section, saver = LazyListState.Saver) {
        LazyListState()
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = "period", contentType = "period") {
            PeriodSelectorStrip(
                selected = state.periodSelection,
                availableYears = state.availableYears,
                onSelect = viewModel::selectPeriod,
                scopeCaption = scopeCaption
            )
        }

        item(key = "filters", contentType = "filters") {
            DashboardFilters(state.filter, onOpenFilters)
        }

        item(key = "section", contentType = "selectors") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TrendSection.entries.forEach { part ->
                    ChoiceChip(part.label, section == part) { onSectionChange(part) }
                }
            }
        }
        if (section == TrendSection.CALENDAR) {
            item(key = "granularity", contentType = "selectors") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    TrendGranularity.entries.forEach { g ->
                        ChoiceChip(g.label, granularity == g) { onGranularityChange(g) }
                    }
                    RankingSortMetric.entries.forEach { metric ->
                        val label = if (metric == RankingSortMetric.BY_TIME) "時間" else "回数"
                        ChoiceChip(label, state.rankingSortMetric == metric) {
                            viewModel.selectRankingSortMetric(metric)
                        }
                    }
                }
            }

            item(key = "trend", contentType = "chart") {
                TrendBarChartCard(
                    title = if (granularity == TrendGranularity.YEARLY) "年別推移" else "月別推移",
                    entries = entries,
                    metric = state.rankingSortMetric,
                    scopeKey = state.filter,
                    comparisonFilter = state.filter
                )
            }

            item(key = "calendar-compare", contentType = "shortcut") {
                OutlinedButton(onClick = { showCalendarComparison = true }, enabled = !state.isBusy) {
                    Text("日付を指定して比べる")
                }
            }

            if (entries.isNotEmpty()) {
                item(key = "expand", contentType = "expand") {
                    OutlinedButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "期間別内訳を閉じる" else "期間別内訳を見る（新しい順・${entries.size}件）")
                    }
                }
                if (expanded) {
                    itemsIndexed(entries.asReversed(), key = { _, e -> "trend_${e.fullLabel}" }, contentType = { _, _ -> "trend-row" }) { _, entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) {}
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(entry.fullLabel, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = entry.valueLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        if (storiesExpanded) {
            item(key = "era-shortcut", contentType = "shortcut") {
                OutlinedButton(onClick = onOpenEraWorkbench, enabled = !state.isBusy) {
                    Text("2つの期間で聴き方を比べる")
                }
            }
            item(key = "story-content", contentType = "story") {
                stories?.takeIf { it.filter == state.filter }?.let {
                    ListeningStoriesCard(
                        report = it,
                        onOpenTrack = { target -> viewModel.openDeepDive(target) },
                        openMoment = onOpenStoryMoment,
                        displayNames = { track -> state.aliasPresentation.targetTitle(track.target) to
                            state.aliasPresentation.targetSubtitle(track.target) }
                    )
                } ?: Text("聴取のしおりを集計中…", style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (sessionsOpen) {
            item(key = "listening-sessions", contentType = "story") {
                ListeningSessionsCard(
                    filter = state.filter, active = true, gap = gap, outcome = sessions,
                    onActive = { if (!it) onSectionChange(TrendSection.CALENDAR) }, onGap = { sessionsGap = it.name }
                )
            }
        }

        state.insights?.let { insights ->
            if (section == TrendSection.RHYTHM) {
                item(key = "clock", contentType = "clock") {
                    ListeningClockCard(insights = insights)
                }
                item(key = "heatmap", contentType = "heatmap") {
                    WeekdayHourHeatmapCard(insights = insights)
                }
            }
            if (section == TrendSection.STORIES) {
                item(key = "rediscovery", contentType = "rediscovery") {
                    RediscoveryCard(
                        insights = insights,
                        onOpenDeepDive = { target ->
                            viewModel.openDeepDive(target, PeriodSelection.AllTime)
                        },
                        displayNames = { state.aliasPresentation.targetTitle(it) to state.aliasPresentation.targetSubtitle(it) }
                    )
                }
                item(key = "low-skip", contentType = "low-skip") {
                    LowSkipFavoritesCard(
                        insights = insights,
                        onOpenDeepDive = viewModel::openDeepDive,
                        displayNames = { state.aliasPresentation.targetTitle(it) to state.aliasPresentation.targetSubtitle(it) }
                    )
                }
            }
        }

        item(key = "end", contentType = "spacer") { Spacer(modifier = Modifier.height(12.dp)) }
    }

    if (showCalendarComparison && state.hasAnyRecords) {
        CalendarRangeDialog(
            archiveLatestEpochMs = state.archiveLatestEpochMs,
            filter = state.filter,
            load = { request -> viewModel.calendarComparison(request, state.filter) },
            onClose = { showCalendarComparison = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RankingsTabContent(
    state: MainUiState,
    onOpenFilters: () -> Unit,
    query: String,
    onQuery: (String) -> Unit,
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
    var showSearch by rememberSaveable(state.filter, state.rankingCategory) { mutableStateOf(false) }
    val matches = remember(items, query, state.rankingCategory, state.aliasPresentation) {
        rankMatches(items, query) { state.aliasPresentation.rankedLabels(it, state.rankingCategory) }
    }
    var limit by rememberSaveable(state.filter, state.rankingCategory, state.rankingSortMetric) {
        mutableStateOf(RANK_PAGE_SIZE)
    }
    val visible = remember(matches, limit) { matches.take(limit) }
    val maxMetric = items.firstOrNull()?.let {
        if (state.rankingSortMetric == RankingSortMetric.BY_TIME) it.totalMsPlayed else it.playCount.toLong()
    } ?: 1L
    val listState = rememberSaveable(
        state.filter, state.rankingCategory, state.rankingSortMetric, saver = LazyListState.Saver
    ) { LazyListState() }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "period", contentType = "period") {
            PeriodSelectorStrip(
                selected = state.periodSelection,
                availableYears = state.availableYears,
                onSelect = viewModel::selectPeriod,
                scopeCaption = scopeCaption
            )
        }

        item(key = "filters", contentType = "filters") {
            DashboardFilters(state.filter, onOpenFilters)
        }

        item(key = "categories", contentType = "selectors") {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    RankingCategory.ARTISTS to "アーティスト",
                    RankingCategory.TRACKS to "曲",
                    RankingCategory.ALBUMS to "アルバム"
                ).forEach { (category, label) ->
                    ChoiceChip(label, state.rankingCategory == category) {
                        viewModel.selectRankingCategory(category)
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                RankingSortMetric.entries.forEach { metric ->
                    ChoiceChip(sortLabel(metric), state.rankingSortMetric == metric) {
                        viewModel.selectRankingSortMetric(metric)
                    }
                }
            }
        }

        if (items.isNotEmpty()) {
            item(key = "rank-search", contentType = "search") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val open = showSearch || query.isNotEmpty()
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val result = if (query.isBlank()) "上位${items.size}件" else "該当${matches.size}件・元の順位"
                        val scale = if (maxMetric > 0L) "  ·  棒は1位との比率" else "  ·  1位が0のため比率なし"
                        Text(result + scale, Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(
                            onClick = {
                                if (open) {
                                    limit = RANK_PAGE_SIZE
                                    onQuery("")
                                }
                                showSearch = !open
                            },
                            modifier = Modifier.semantics { stateDescription = if (open) "展開中" else "折りたたみ" }
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null)
                            Text(if (open) "検索を終了" else "検索")
                        }
                    }
                    if (open) RankSearch(query, items.size) {
                        limit = RANK_PAGE_SIZE
                        onQuery(it)
                    }
                }
            }
        }
        if (matches.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                ) {
                    Text(
                        text = if (items.isEmpty()) "この期間と条件に合う記録はありません。"
                            else "上位${items.size}件に一致する名前はありません。すべての再生記録は「履歴」で検索できます。",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            itemsIndexed(visible, key = { _, index -> "rank_${state.rankingCategory.name}_${items[index].key}" },
                contentType = { _, _ -> "ranking" }) { _, idx ->
                val item = items[idx]
                val (label, subtitle) = state.aliasPresentation.rankedLabels(item, state.rankingCategory)
                RankingRowCard(
                    rank = idx + 1,
                    item = item.copy(title = label, subtitle = subtitle),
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
            if (matches.size > limit) {
                item(key = "more", contentType = "more") {
                    OutlinedButton(onClick = { limit += RANK_PAGE_SIZE }, modifier = Modifier.fillMaxWidth()) {
                        Text("次の${minOf(RANK_PAGE_SIZE, matches.size - limit)}件を表示")
                    }
                }
            }
        }

        item(key = "end", contentType = "spacer") { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        shape = if (selected) RoundedCornerShape(50) else RoundedCornerShape(10.dp),
        label = { Text(if (selected) "✓ $label" else label) }
    )
}

@Composable
private fun DataTabContent(
    state: MainUiState,
    isBusy: Boolean,
    onImportClick: () -> Unit,
    onResetRequest: () -> Unit,
    onOpenAliasEditor: () -> Unit,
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
                        text = "端末内の履歴",
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = formatDateRange(state.archiveEarliestEpochMs, state.archiveLatestEpochMs, state.filter.zoneId)
                            ?.let { "最初と最後の記録  $it" } ?: "有効な再生記録がありません",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Spotifyの拡張ストリーミング履歴を選んでください。重複はスキップし、IPアドレスは保存しません。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(enabled = !isBusy, onClick = onImportClick) {
                        Icon(imageVector = Icons.Rounded.UploadFile, contentDescription = null)
                        Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                        Text(if (state.hasAnyRecords) "ZIP / JSON を追加" else "ZIP / JSON を取り込む")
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

        if (state.hasAnyRecords) {
            item(key = "display-names", contentType = "settings") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("表示名", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        Text("このセッションだけの変更です。次回も使うには表示名のファイルに書き出してください。原文と履歴は変わりません。",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(enabled = !isBusy, onClick = onOpenAliasEditor) { Text("曲・歌手・アルバムの表示名を調整") }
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

        if (state.importBatches.isNotEmpty()) {
            item {
                Text(
                    text = "取り込み履歴（${state.importBatches.size}回）",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            itemsIndexed(state.importBatches, key = { _, b -> "batch_${b.id}" }, contentType = { _, _ -> "import" }) { _, batch ->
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

        if (state.hasAnyRecords || state.hasImportBatches) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("データの初期化", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        Text("この端末の履歴・取り込み履歴・画像キャッシュを消します。元のZIPと保存済みPNGは残ります。")
                        OutlinedButton(enabled = !isBusy, onClick = onResetRequest) {
                            Text("初期化の確認へ", color = MaterialTheme.colorScheme.onErrorContainer)
                        }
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
                text = "プライバシーと画像取得",
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium
            )
            CommunicationControls(state, onToggleOfflineOnly, onToggleOEmbedOptIn)
            Text("端末内の画像", style = MaterialTheme.typography.titleMedium)
            Text(
                text = cacheSummaryText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                enabled = state.hasClearableArtworkCache && !isBusy,
                onClick = onClearArtworkCache,
                shape = RoundedCornerShape(50)
            ) {
                Text(clearButtonLabel)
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
private fun CommunicationControls(
    state: MainUiState,
    onToggleOfflineOnly: (Boolean) -> Unit,
    onToggleOEmbedOptIn: (Boolean) -> Unit
) {
    Text(
        text = "初期設定はオフライン専用。解除して画像取得を許可したときだけ、必要な画像を取得し端末に30日間保存します。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(
        "画像取得時、Spotify / CDN に公開カタログID・接続元IPアドレス・User-Agent等が伝わり、嗜好を推測される可能性があります。履歴内のIPアドレス・ユーザーID・再生日時・回数・検索語は送りません。",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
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
            modifier = Modifier.semantics { contentDescription = "オフライン専用モード" },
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
                text = "Spotifyの画像取得を許可（oEmbed）",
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
            modifier = Modifier.semantics { contentDescription = "Spotify oEmbed アートワーク取得" },
            onCheckedChange = onToggleOEmbedOptIn
        )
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
