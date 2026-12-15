package io.github.typekmt.spinlog.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DashboardReport
import io.github.typekmt.spinlog.core.model.DeviceBreakdownItem
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.RankingCategory
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.model.SummaryStats
import io.github.typekmt.spinlog.core.model.YearlyBucket
import io.github.typekmt.spinlog.core.parser.ImportErrorCode
import io.github.typekmt.spinlog.core.parser.ImportException
import io.github.typekmt.spinlog.data.local.ImportBatchEntity
import io.github.typekmt.spinlog.data.local.SpinLogDatabase
import io.github.typekmt.spinlog.data.repository.ImportOutcome
import io.github.typekmt.spinlog.data.repository.SpinLogRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val hasAnyRecords: Boolean = false,
    val isImporting: Boolean = false,
    val isClearing: Boolean = false,
    val importingProcessedCount: Int = 0,
    val lastOutcome: ImportOutcome? = null,
    val errorMessage: String? = null,
    val filter: AnalyticsFilter = AnalyticsFilter(),
    val periodSelection: PeriodSelection = PeriodSelection.AllTime,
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
    val importBatches: List<ImportBatchEntity> = emptyList()
) {
    val activeRankings: List<RankedItem>
        get() = when (rankingCategory) {
            RankingCategory.TRACKS -> topTracks
            RankingCategory.ARTISTS -> topArtists
            RankingCategory.ALBUMS -> topAlbums
        }
}

class MainViewModel internal constructor(
    application: Application,
    private val repository: SpinLogRepository
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        repository = SpinLogRepository(SpinLogDatabase.getInstance(application))
    )

    private val queryConfigFlow = MutableStateFlow(AnalyticsQueryConfig())
    private val importStatusFlow = MutableStateFlow(ImportStatus())

    /**
     * Heavy analytics aggregation is isolated from progress updates and executed on Dispatchers.Default.
     */
    private val analyticsFlow = combine(
        repository.observeAllRecords(),
        queryConfigFlow
    ) { records, config ->
        if (records.isEmpty()) {
            AnalyticsSnapshot(
                hasAnyRecords = false,
                config = config,
                report = null
            )
        } else {
            val report = SpinLogAnalytics.computeDashboard(
                records = records,
                baseFilter = config.filter,
                periodSelection = config.periodSelection,
                sortByTime = config.rankingSortMetric == RankingSortMetric.BY_TIME,
                rankingLimit = RANKING_LIMIT
            )
            AnalyticsSnapshot(
                hasAnyRecords = true,
                config = config,
                report = report
            )
        }
    }.flowOn(Dispatchers.Default)

    val uiState: StateFlow<MainUiState> = combine(
        analyticsFlow,
        repository.observeImportBatches(),
        importStatusFlow
    ) { analytics, batches, status ->
        val report = analytics.report
        MainUiState(
            hasAnyRecords = analytics.hasAnyRecords,
            isImporting = status.isImporting,
            isClearing = status.isClearing,
            importingProcessedCount = status.processedCount,
            lastOutcome = status.lastOutcome,
            errorMessage = status.errorMessage,
            filter = report?.effectiveFilter ?: analytics.config.filter,
            periodSelection = report?.periodSelection ?: analytics.config.periodSelection,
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
            importBatches = batches
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState()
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
        queryConfigFlow.value = queryConfigFlow.value.copy(
            filter = queryConfigFlow.value.filter.copy(
                minMsPlayed = if (onlyOver30s) AnalyticsFilter.DEFAULT_MIN_MS_PLAYED else 0L
            )
        )
    }

    fun toggleIncludePodcasts(include: Boolean) {
        queryConfigFlow.value = queryConfigFlow.value.copy(
            filter = queryConfigFlow.value.filter.copy(includePodcasts = include)
        )
    }

    fun toggleIncludeVideoTracks(include: Boolean) {
        queryConfigFlow.value = queryConfigFlow.value.copy(
            filter = queryConfigFlow.value.filter.copy(includeVideoTracks = include)
        )
    }

    fun selectPeriod(selection: PeriodSelection) {
        queryConfigFlow.value = queryConfigFlow.value.copy(periodSelection = selection)
    }

    fun selectRankingCategory(category: RankingCategory) {
        queryConfigFlow.value = queryConfigFlow.value.copy(rankingCategory = category)
    }

    fun selectRankingSortMetric(metric: RankingSortMetric) {
        queryConfigFlow.value = queryConfigFlow.value.copy(rankingSortMetric = metric)
    }

    fun clearAllData() {
        val current = importStatusFlow.value
        if (current.isImporting || current.isClearing) return

        viewModelScope.launch {
            importStatusFlow.value = current.copy(isClearing = true, errorMessage = null)
            try {
                repository.clearAllData()
                importStatusFlow.value = ImportStatus()
                queryConfigFlow.value = queryConfigFlow.value.copy(periodSelection = PeriodSelection.AllTime)
            } catch (e: CancellationException) {
                importStatusFlow.value = importStatusFlow.value.copy(isClearing = false)
                throw e
            } catch (_: Exception) {
                importStatusFlow.value = importStatusFlow.value.copy(
                    isClearing = false,
                    errorMessage = "データの初期化に失敗しました。"
                )
            }
        }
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

    private data class ImportStatus(
        val isImporting: Boolean = false,
        val isClearing: Boolean = false,
        val processedCount: Int = 0,
        val lastOutcome: ImportOutcome? = null,
        val errorMessage: String? = null
    )

    private data class AnalyticsSnapshot(
        val hasAnyRecords: Boolean,
        val config: AnalyticsQueryConfig,
        val report: DashboardReport?
    )

    companion object {
        private const val RANKING_LIMIT = 50
    }
}
