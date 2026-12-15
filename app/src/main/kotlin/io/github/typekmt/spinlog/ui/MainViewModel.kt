package io.github.typekmt.spinlog.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.SummaryStats
import io.github.typekmt.spinlog.data.local.ImportBatchEntity
import io.github.typekmt.spinlog.data.local.SpinLogDatabase
import io.github.typekmt.spinlog.data.repository.ImportOutcome
import io.github.typekmt.spinlog.data.repository.SpinLogRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val isImporting: Boolean = false,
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
    private val isImportingFlow = MutableStateFlow(false)
    private val importingCountFlow = MutableStateFlow(0)
    private val lastOutcomeFlow = MutableStateFlow<ImportOutcome?>(null)
    private val errorFlow = MutableStateFlow<String?>(null)

    private val importMetaFlow = combine(
        isImportingFlow,
        importingCountFlow,
        lastOutcomeFlow,
        errorFlow
    ) { importing, count, outcome, error ->
        ImportUiMeta(importing, count, outcome, error)
    }

    val uiState: StateFlow<MainUiState> = combine(
        repository.observeAllRecords(),
        repository.observeImportBatches(),
        filterFlow,
        importMetaFlow
    ) { records, batches, filter, meta ->
        val summary = if (records.isEmpty()) null else SpinLogAnalytics.computeSummary(records, filter)
        val topArtists = if (records.isEmpty()) emptyList() else SpinLogAnalytics.topArtists(records, filter, limit = 5)
        MainUiState(
            isImporting = meta.isImporting,
            importingProcessedCount = meta.processedCount,
            lastOutcome = meta.lastOutcome,
            errorMessage = meta.errorMessage,
            filter = filter,
            summary = summary,
            topArtists = topArtists,
            importBatches = batches
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState()
    )

    fun importFile(uri: Uri) {
        if (isImportingFlow.value) return
        viewModelScope.launch {
            isImportingFlow.value = true
            importingCountFlow.value = 0
            errorFlow.value = null
            try {
                val outcome = repository.importFromUri(
                    contentResolver = getApplication<Application>().contentResolver,
                    uri = uri,
                    onProgress = { count -> importingCountFlow.value = count }
                )
                lastOutcomeFlow.value = outcome
            } catch (e: Exception) {
                errorFlow.value = e.message ?: "取り込み中にエラーが発生しました。"
            } finally {
                isImportingFlow.value = false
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
        viewModelScope.launch {
            repository.clearAllData()
            lastOutcomeFlow.value = null
            errorFlow.value = null
        }
    }

    private data class ImportUiMeta(
        val isImporting: Boolean,
        val processedCount: Int,
        val lastOutcome: ImportOutcome?,
        val errorMessage: String?
    )
}
