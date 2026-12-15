package io.github.typekmt.spinlog.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.SummaryStats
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
    val isImporting: Boolean = false,
    val isClearing: Boolean = false,
    val importingProcessedCount: Int = 0,
    val lastOutcome: ImportOutcome? = null,
    val errorMessage: String? = null,
    val filter: AnalyticsFilter = AnalyticsFilter(),
    val summary: SummaryStats? = null,
    val topArtists: List<RankedItem> = emptyList(),
    val importBatches: List<ImportBatchEntity> = emptyList()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = SpinLogRepository(SpinLogDatabase.getInstance(application))

    private val filterFlow = MutableStateFlow(AnalyticsFilter())
    private val importStatusFlow = MutableStateFlow(ImportStatus())

    /**
     * Heavy analytics aggregation is isolated from progress updates and executed on Dispatchers.Default.
     */
    private val analyticsFlow = combine(
        repository.observeAllRecords(),
        filterFlow
    ) { records, filter ->
        if (records.isEmpty()) {
            AnalyticsSnapshot(filter = filter, summary = null, topArtists = emptyList())
        } else {
            AnalyticsSnapshot(
                filter = filter,
                summary = SpinLogAnalytics.computeSummary(records, filter),
                topArtists = SpinLogAnalytics.topArtists(records, filter, limit = 5)
            )
        }
    }.flowOn(Dispatchers.Default)

    val uiState: StateFlow<MainUiState> = combine(
        analyticsFlow,
        repository.observeImportBatches(),
        importStatusFlow
    ) { analytics, batches, status ->
        MainUiState(
            isImporting = status.isImporting,
            isClearing = status.isClearing,
            importingProcessedCount = status.processedCount,
            lastOutcome = status.lastOutcome,
            errorMessage = status.errorMessage,
            filter = analytics.filter,
            summary = analytics.summary,
            topArtists = analytics.topArtists,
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
        filterFlow.value = filterFlow.value.copy(
            minMsPlayed = if (onlyOver30s) AnalyticsFilter.DEFAULT_MIN_MS_PLAYED else 0L
        )
    }

    fun toggleIncludePodcasts(include: Boolean) {
        filterFlow.value = filterFlow.value.copy(includePodcasts = include)
    }

    fun clearAllData() {
        val current = importStatusFlow.value
        if (current.isImporting || current.isClearing) return

        viewModelScope.launch {
            importStatusFlow.value = current.copy(isClearing = true, errorMessage = null)
            try {
                repository.clearAllData()
                importStatusFlow.value = ImportStatus()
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

    private data class ImportStatus(
        val isImporting: Boolean = false,
        val isClearing: Boolean = false,
        val processedCount: Int = 0,
        val lastOutcome: ImportOutcome? = null,
        val errorMessage: String? = null
    )

    private data class AnalyticsSnapshot(
        val filter: AnalyticsFilter,
        val summary: SummaryStats?,
        val topArtists: List<RankedItem>
    )
}
