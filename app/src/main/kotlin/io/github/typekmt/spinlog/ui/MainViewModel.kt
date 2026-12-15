package io.github.typekmt.spinlog.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DashboardReport
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceBreakdownItem
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.DeviceShareRow
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.PrivacySettings
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.RankingCategory
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.SummaryStats
import io.github.typekmt.spinlog.core.model.TimelinePage
import io.github.typekmt.spinlog.core.model.TimelineQuery
import io.github.typekmt.spinlog.core.model.YearlyBucket
import io.github.typekmt.spinlog.core.parser.ImportErrorCode
import io.github.typekmt.spinlog.core.parser.ImportException
import io.github.typekmt.spinlog.data.artwork.ArtworkLoadResult
import io.github.typekmt.spinlog.data.artwork.OEmbedArtworkRepository
import io.github.typekmt.spinlog.data.local.ImportBatchEntity
import io.github.typekmt.spinlog.data.local.SpinLogDatabase
import io.github.typekmt.spinlog.data.preferences.PrivacyPreferences
import io.github.typekmt.spinlog.data.repository.ImportOutcome
import io.github.typekmt.spinlog.data.repository.SpinLogRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface ArtworkUiState {
    data object Idle : ArtworkUiState
    data object Loading : ArtworkUiState
    data class Ready(val bitmap: Bitmap, val fromCache: Boolean) : ArtworkUiState
    data object BlockedByPrivacy : ArtworkUiState
    data object Unavailable : ArtworkUiState
    data object Failed : ArtworkUiState
}

data class MainUiState(
    val hasAnyRecords: Boolean = false,
    val isImporting: Boolean = false,
    val isClearing: Boolean = false,
    val importingProcessedCount: Int = 0,
    val lastOutcome: ImportOutcome? = null,
    val errorMessage: String? = null,
    val filter: AnalyticsFilter = AnalyticsFilter(),
    val periodSelection: PeriodSelection = PeriodSelection.AllTime,
    val archiveEarliestEpochMs: Long? = null,
    val archiveLatestEpochMs: Long? = null,
    val availableYears: List<Int> = emptyList(),
    val rankingCategory: RankingCategory = RankingCategory.ARTISTS,
    val rankingSortMetric: RankingSortMetric = RankingSortMetric.BY_TIME,
    val summary: SummaryStats? = null,
    val yearlyTrends: List<YearlyBucket> = emptyList(),
    val monthlyTrends: List<MonthlyBucket> = emptyList(),
    val topTracks: List<RankedItem> = emptyList(),
    val topArtists: List<RankedItem> = emptyList(),
    val topAlbums: List<RankedItem> = emptyList(),
    val deviceBreakdown: List<DeviceBreakdownItem> = emptyList(),
    val deviceShares: List<DeviceShareRow> = emptyList(),
    val importBatches: List<ImportBatchEntity> = emptyList(),
    val timelineQuery: TimelineQuery = TimelineQuery(),
    val timelinePage: TimelinePage? = null,
    val deepDiveTarget: DeepDiveTarget? = null,
    val deepDiveReport: DeepDiveReport? = null,
    val deepDiveArtwork: ArtworkUiState = ArtworkUiState.Idle,
    val privacySettings: PrivacySettings = PrivacySettings(),
    val artworkCacheCount: Int = 0,
    val artworkCacheErrorMessage: String? = null
) {
    val hasImportBatches: Boolean
        get() = importBatches.isNotEmpty()

    val activeRankings: List<RankedItem>
        get() = when (rankingCategory) {
            RankingCategory.TRACKS -> topTracks
            RankingCategory.ARTISTS -> topArtists
            RankingCategory.ALBUMS -> topAlbums
        }
}

class MainViewModel internal constructor(
    application: Application,
    private val repository: SpinLogRepository,
    private val privacyPreferences: PrivacyPreferences = PrivacyPreferences(application),
    private val artworkRepository: OEmbedArtworkRepository = OEmbedArtworkRepository(application.cacheDir)
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        repository = SpinLogRepository(SpinLogDatabase.getInstance(application)),
        privacyPreferences = PrivacyPreferences(application),
        artworkRepository = OEmbedArtworkRepository(application.cacheDir)
    )

    private val queryConfigFlow = MutableStateFlow(AnalyticsQueryConfig())
    private val timelineConfigFlow = MutableStateFlow(TimelineConfig())
    private val deepDiveStackFlow = MutableStateFlow<List<DeepDiveTarget>>(emptyList())
    private val importStatusFlow = MutableStateFlow(ImportStatus())
    private val artworkStatusFlow = MutableStateFlow(ArtworkStatus())

    private var artworkLoadJob: Job? = null

    init {
        viewModelScope.launch {
            refreshArtworkCacheCount()
        }
    }

    /**
     * Heavy analytics, timeline search, and deep dive computations are isolated from progress
     * updates and executed on Dispatchers.Default.
     */
    private val analyticsFlow = combine(
        repository.observeAllRecords(),
        queryConfigFlow,
        timelineConfigFlow,
        deepDiveStackFlow
    ) { records, config, timelineCfg, deepDiveStack ->
        val activeTarget = deepDiveStack.lastOrNull()
        if (records.isEmpty()) {
            if (config.periodSelection != PeriodSelection.AllTime) {
                queryConfigFlow.update { current ->
                    if (current.periodSelection == config.periodSelection) {
                        current.copy(periodSelection = PeriodSelection.AllTime)
                    } else {
                        current
                    }
                }
            }
            if (deepDiveStack.isNotEmpty()) {
                deepDiveStackFlow.value = emptyList()
            }
            AnalyticsSnapshot(
                hasAnyRecords = false,
                config = config.copy(periodSelection = PeriodSelection.AllTime),
                report = null,
                deviceShares = emptyList(),
                timelineQuery = timelineCfg.query,
                timelinePage = null,
                deepDiveTarget = null,
                deepDiveReport = null
            )
        } else {
            val sortByTime = config.rankingSortMetric == RankingSortMetric.BY_TIME
            val report = SpinLogAnalytics.computeDashboard(
                records = records,
                baseFilter = config.filter,
                periodSelection = config.periodSelection,
                sortByTime = sortByTime,
                rankingLimit = RANKING_LIMIT
            )
            // Synchronize internal period state if a truly non-existent year fell back to AllTime
            if (report.periodSelection != config.periodSelection) {
                queryConfigFlow.update { current ->
                    if (current.periodSelection == config.periodSelection) {
                        current.copy(periodSelection = report.periodSelection)
                    } else {
                        current
                    }
                }
            }
            val timelinePage = SpinLogAnalytics.queryTimeline(
                records = records,
                baseFilter = config.filter,
                periodSelection = report.periodSelection,
                query = timelineCfg.query,
                limit = timelineCfg.limit
            )
            val deepDiveReport = activeTarget?.let { target ->
                SpinLogAnalytics.computeDeepDive(
                    records = records,
                    target = target,
                    baseFilter = config.filter,
                    periodSelection = report.periodSelection,
                    sortByTime = sortByTime,
                    recentLimit = DEEP_DIVE_RECENT_LIMIT,
                    topSubItemsLimit = DEEP_DIVE_TOP_ITEMS_LIMIT
                )
            }
            AnalyticsSnapshot(
                hasAnyRecords = true,
                config = config.copy(periodSelection = report.periodSelection),
                report = report,
                deviceShares = SpinLogAnalytics.computeDeviceShares(report.deviceBreakdown),
                timelineQuery = timelineCfg.query,
                timelinePage = timelinePage,
                deepDiveTarget = activeTarget,
                deepDiveReport = deepDiveReport
            )
        }
    }.flowOn(Dispatchers.Default)

    val uiState: StateFlow<MainUiState> = combine(
        analyticsFlow,
        repository.observeImportBatches(),
        importStatusFlow,
        privacyPreferences.settings,
        artworkStatusFlow
    ) { analytics, batches, status, privacy, artworkStatus ->
        val report = analytics.report
        val expectedArtworkUri = analytics.deepDiveReport?.primarySpotifyUri
        val visibleArtwork = when {
            analytics.deepDiveReport == null -> ArtworkUiState.Idle
            !privacy.oEmbedArtworkOptIn -> ArtworkUiState.BlockedByPrivacy
            expectedArtworkUri == null -> ArtworkUiState.Unavailable
            artworkStatus.uri == expectedArtworkUri -> artworkStatus.state
            else -> ArtworkUiState.Idle
        }
        MainUiState(
            hasAnyRecords = analytics.hasAnyRecords,
            isImporting = status.isImporting,
            isClearing = status.isClearing,
            importingProcessedCount = status.processedCount,
            lastOutcome = status.lastOutcome,
            errorMessage = status.errorMessage,
            filter = report?.effectiveFilter ?: analytics.config.filter,
            periodSelection = report?.periodSelection ?: analytics.config.periodSelection,
            archiveEarliestEpochMs = report?.archiveEarliestEpochMs,
            archiveLatestEpochMs = report?.archiveLatestEpochMs,
            availableYears = report?.availableYears.orEmpty(),
            rankingCategory = analytics.config.rankingCategory,
            rankingSortMetric = analytics.config.rankingSortMetric,
            summary = report?.summary,
            yearlyTrends = report?.yearlyTrends.orEmpty(),
            monthlyTrends = report?.monthlyTrends.orEmpty(),
            topTracks = report?.topTracks.orEmpty(),
            topArtists = report?.topArtists.orEmpty(),
            topAlbums = report?.topAlbums.orEmpty(),
            deviceBreakdown = report?.deviceBreakdown.orEmpty(),
            deviceShares = analytics.deviceShares,
            importBatches = batches,
            timelineQuery = analytics.timelineQuery,
            timelinePage = analytics.timelinePage,
            deepDiveTarget = analytics.deepDiveTarget,
            deepDiveReport = analytics.deepDiveReport,
            deepDiveArtwork = visibleArtwork,
            privacySettings = privacy,
            artworkCacheCount = artworkStatus.cacheCount,
            artworkCacheErrorMessage = artworkStatus.cacheErrorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState(privacySettings = privacyPreferences.settings.value)
    )

    fun importFile(uri: Uri) {
        val current = importStatusFlow.value
        if (current.isImporting || current.isClearing) return

        viewModelScope.launch {
            importStatusFlow.value = current.copy(
                isImporting = true,
                processedCount = 0,
                errorMessage = null
            )
            try {
                val outcome = repository.importFromUri(
                    contentResolver = getApplication<Application>().contentResolver,
                    uri = uri,
                    onProgress = { count ->
                        importStatusFlow.value = importStatusFlow.value.copy(processedCount = count)
                    }
                )
                importStatusFlow.value = importStatusFlow.value.copy(
                    isImporting = false,
                    lastOutcome = outcome,
                    errorMessage = null
                )
            } catch (e: CancellationException) {
                importStatusFlow.value = importStatusFlow.value.copy(isImporting = false)
                throw e
            } catch (e: ImportException) {
                importStatusFlow.value = importStatusFlow.value.copy(
                    isImporting = false,
                    errorMessage = toSafeUserMessage(e.code)
                )
            } catch (_: Exception) {
                importStatusFlow.value = importStatusFlow.value.copy(
                    isImporting = false,
                    errorMessage = "取り込み中に予期しないエラーが発生しました。既存データは保持されています。"
                )
            }
        }
    }

    fun toggleMinDuration30s(onlyOver30s: Boolean) {
        queryConfigFlow.update { current ->
            current.copy(
                filter = current.filter.copy(
                    minMsPlayed = if (onlyOver30s) AnalyticsFilter.DEFAULT_MIN_MS_PLAYED else 0L
                )
            )
        }
    }

    fun toggleIncludePodcasts(include: Boolean) {
        queryConfigFlow.update { current ->
            current.copy(
                filter = current.filter.copy(includePodcasts = include)
            )
        }
    }

    fun toggleIncludeVideoTracks(include: Boolean) {
        queryConfigFlow.update { current ->
            current.copy(
                filter = current.filter.copy(includeVideoTracks = include)
            )
        }
    }

    fun selectPeriod(selection: PeriodSelection) {
        queryConfigFlow.update { current ->
            current.copy(periodSelection = selection)
        }
    }

    fun selectRankingCategory(category: RankingCategory) {
        queryConfigFlow.update { current ->
            current.copy(rankingCategory = category)
        }
    }

    fun selectRankingSortMetric(metric: RankingSortMetric) {
        queryConfigFlow.update { current ->
            current.copy(rankingSortMetric = metric)
        }
    }

    fun updateTimelineSearch(searchText: String) {
        timelineConfigFlow.update { current ->
            current.copy(
                query = current.query.copy(searchText = searchText),
                limit = TIMELINE_PAGE_SIZE
            )
        }
    }

    fun selectTimelineDevice(deviceFamily: DeviceFamily?) {
        timelineConfigFlow.update { current ->
            current.copy(
                query = current.query.copy(deviceFamily = deviceFamily),
                limit = TIMELINE_PAGE_SIZE
            )
        }
    }

    fun toggleTimelineOnlySkipped(onlySkipped: Boolean) {
        timelineConfigFlow.update { current ->
            current.copy(
                query = current.query.copy(onlySkipped = onlySkipped),
                limit = TIMELINE_PAGE_SIZE
            )
        }
    }

    fun toggleTimelineSortNewestFirst(newestFirst: Boolean) {
        timelineConfigFlow.update { current ->
            current.copy(
                query = current.query.copy(sortNewestFirst = newestFirst),
                limit = TIMELINE_PAGE_SIZE
            )
        }
    }

    fun loadMoreTimeline() {
        timelineConfigFlow.update { current ->
            current.copy(limit = current.limit + TIMELINE_PAGE_SIZE)
        }
    }

    fun openDeepDive(target: DeepDiveTarget) {
        deepDiveStackFlow.update { stack ->
            if (stack.lastOrNull() == target) stack else stack + target
        }
    }

    fun navigateBackFromDeepDive() {
        artworkLoadJob?.cancel()
        deepDiveStackFlow.update { stack ->
            if (stack.isEmpty()) stack else stack.dropLast(1)
        }
    }

    fun closeDeepDive() {
        artworkLoadJob?.cancel()
        deepDiveStackFlow.value = emptyList()
    }

    /**
     * Loads Spotify oEmbed artwork strictly on demand for [spotifyUri], passing a live
     * [PrivacyPolicySnapshot] supplier so mid-flight revocation or cache clear aborts follow-up
     * requests and prevents stale writes or UI publication.
     */
    fun requestArtworkForUri(spotifyUri: String?) {
        artworkLoadJob?.cancel()
        val startPolicy = privacyPreferences.currentPolicySnapshot()
        if (spotifyUri.isNullOrBlank()) {
            artworkStatusFlow.update { it.copy(uri = null, state = ArtworkUiState.Unavailable) }
            return
        }
        if (!startPolicy.settings.oEmbedArtworkOptIn) {
            artworkStatusFlow.update { it.copy(uri = spotifyUri, state = ArtworkUiState.BlockedByPrivacy) }
            return
        }
        artworkLoadJob = viewModelScope.launch {
            artworkStatusFlow.update { it.copy(uri = spotifyUri, state = ArtworkUiState.Loading) }
            val result = artworkRepository.loadArtworkOnDemand(
                spotifyUri = spotifyUri,
                policyProvider = { privacyPreferences.currentPolicySnapshot() }
            )
            if (!isActive) return@launch
            val latestPolicy = privacyPreferences.currentPolicySnapshot()
            val mapped = when {
                !latestPolicy.settings.oEmbedArtworkOptIn -> ArtworkUiState.BlockedByPrivacy
                result is ArtworkLoadResult.Ready -> {
                    if (!result.fromCache && latestPolicy.generation != startPolicy.generation) {
                        ArtworkUiState.BlockedByPrivacy
                    } else {
                        ArtworkUiState.Ready(result.bitmap, result.fromCache)
                    }
                }
                result is ArtworkLoadResult.BlockedByPrivacy -> ArtworkUiState.BlockedByPrivacy
                result is ArtworkLoadResult.Unavailable -> ArtworkUiState.Unavailable
                else -> ArtworkUiState.Failed
            }
            val cacheCount = artworkRepository.getCachedEntryCount()
            if (!isActive) return@launch
            artworkStatusFlow.update {
                it.copy(uri = spotifyUri, state = mapped, cacheCount = cacheCount)
            }
        }
    }

    fun setOfflineOnlyMode(enabled: Boolean) {
        // Advance policy generation first so in-flight requests detect revocation immediately
        privacyPreferences.setOfflineOnlyMode(enabled)
        if (enabled) {
            artworkLoadJob?.cancel()
            artworkStatusFlow.update { current ->
                if (current.state == ArtworkUiState.Loading) {
                    current.copy(state = ArtworkUiState.BlockedByPrivacy)
                } else {
                    current
                }
            }
        }
    }

    fun setOEmbedArtworkOptIn(enabled: Boolean) {
        // Advance policy generation first so in-flight requests detect revocation immediately
        privacyPreferences.setOEmbedArtworkOptIn(enabled)
        if (!enabled) {
            artworkLoadJob?.cancel()
            artworkStatusFlow.update { it.copy(uri = null, state = ArtworkUiState.BlockedByPrivacy) }
        }
    }

    fun clearArtworkCache() {
        artworkLoadJob?.cancel()
        viewModelScope.launch {
            val result = artworkRepository.clearCache()
            val errorMsg = if (result.isFullyCleared) {
                null
            } else {
                "一部のアートワークキャッシュを削除できませんでした（残存: ${result.remainingCount}件）。"
            }
            artworkStatusFlow.update {
                it.copy(
                    uri = null,
                    state = ArtworkUiState.Idle,
                    cacheCount = result.remainingCount,
                    cacheErrorMessage = errorMsg
                )
            }
        }
    }

    fun clearAllData() {
        val current = importStatusFlow.value
        if (current.isImporting || current.isClearing) return

        artworkLoadJob?.cancel()
        viewModelScope.launch {
            importStatusFlow.value = current.copy(isClearing = true, errorMessage = null)
            artworkStatusFlow.update { it.copy(cacheErrorMessage = null) }
            try {
                // 1. Clear Room database first
                repository.clearAllData()
            } catch (e: CancellationException) {
                importStatusFlow.value = importStatusFlow.value.copy(isClearing = false)
                throw e
            } catch (_: Exception) {
                importStatusFlow.value = importStatusFlow.value.copy(
                    isClearing = false,
                    errorMessage = "データの初期化に失敗しました。"
                )
                return@launch
            }

            // 2. DB reset succeeded -> reset DB/navigation state and clear artwork cache separately
            importStatusFlow.value = ImportStatus()
            queryConfigFlow.update { it.copy(periodSelection = PeriodSelection.AllTime) }
            timelineConfigFlow.value = TimelineConfig()
            deepDiveStackFlow.value = emptyList()

            val cacheResult = artworkRepository.clearCache()
            val cacheError = if (cacheResult.isFullyCleared) {
                null
            } else {
                "再生履歴と取り込み履歴は初期化されましたが、一部のアートワークキャッシュ（${cacheResult.remainingCount}件）を削除できませんでした。"
            }
            artworkStatusFlow.value = ArtworkStatus(
                uri = null,
                state = ArtworkUiState.Idle,
                cacheCount = cacheResult.remainingCount,
                cacheErrorMessage = cacheError
            )
        }
    }

    private suspend fun refreshArtworkCacheCount() {
        val count = artworkRepository.getCachedEntryCount()
        artworkStatusFlow.update { it.copy(cacheCount = count) }
    }

    private fun toSafeUserMessage(code: ImportErrorCode): String = when (code) {
        ImportErrorCode.CANNOT_OPEN_FILE ->
            "選択されたファイルを開けませんでした。"
        ImportErrorCode.CORRUPTED_ZIP ->
            "ZIPファイルが破損しているか、正しいZIP形式ではありません。既存データは保持されています。"
        ImportErrorCode.UNSUPPORTED_ZIP64 ->
            "ZIP64形式のアーカイブは現在未対応です。標準ZIPまたは展開後のJSONファイルを選択してください。既存データは保持されています。"
        ImportErrorCode.NO_HISTORY_FILES ->
            "ZIP内にSpotifyの再生履歴JSON（Streaming_History_*.json）が見つかりませんでした。"
        ImportErrorCode.MALFORMED_JSON ->
            "JSONデータの形式が不正か途中で破損しています。既存データは保持されています。"
        ImportErrorCode.IO_ERROR ->
            "ファイルの読み込みまたは保存に失敗しました。既存データは保持されています。"
    }

    private data class AnalyticsQueryConfig(
        val filter: AnalyticsFilter = AnalyticsFilter(),
        val periodSelection: PeriodSelection = PeriodSelection.AllTime,
        val rankingCategory: RankingCategory = RankingCategory.ARTISTS,
        val rankingSortMetric: RankingSortMetric = RankingSortMetric.BY_TIME
    )

    private data class TimelineConfig(
        val query: TimelineQuery = TimelineQuery(),
        val limit: Int = TIMELINE_PAGE_SIZE
    )

    private data class ImportStatus(
        val isImporting: Boolean = false,
        val isClearing: Boolean = false,
        val processedCount: Int = 0,
        val lastOutcome: ImportOutcome? = null,
        val errorMessage: String? = null
    )

    private data class ArtworkStatus(
        val uri: String? = null,
        val state: ArtworkUiState = ArtworkUiState.Idle,
        val cacheCount: Int = 0,
        val cacheErrorMessage: String? = null
    )

    private data class AnalyticsSnapshot(
        val hasAnyRecords: Boolean,
        val config: AnalyticsQueryConfig,
        val report: DashboardReport?,
        val deviceShares: List<DeviceShareRow>,
        val timelineQuery: TimelineQuery,
        val timelinePage: TimelinePage?,
        val deepDiveTarget: DeepDiveTarget?,
        val deepDiveReport: DeepDiveReport?
    )

    companion object {
        private const val RANKING_LIMIT = 50
        private const val TIMELINE_PAGE_SIZE = 100
        private const val DEEP_DIVE_RECENT_LIMIT = 50
        private const val DEEP_DIVE_TOP_ITEMS_LIMIT = 20
    }
}
