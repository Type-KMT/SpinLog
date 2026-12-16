package io.github.typekmt.spinlog.ui

import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import java.time.YearMonth
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.typekmt.spinlog.core.alias.AliasBook
import io.github.typekmt.spinlog.core.alias.AliasDisplay
import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.analytics.ListeningMoment
import io.github.typekmt.spinlog.core.analytics.ListeningMomentResult
import io.github.typekmt.spinlog.core.analytics.ListeningStories
import io.github.typekmt.spinlog.core.analytics.ListeningSessions
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DashboardReport
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceBreakdownItem
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.DeviceShareRow
import io.github.typekmt.spinlog.core.model.ListeningInsightsReport
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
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
import io.github.typekmt.spinlog.data.artwork.CacheClearResult
import io.github.typekmt.spinlog.data.artwork.OEmbedArtworkRepository
import io.github.typekmt.spinlog.data.local.ImportBatchEntity
import io.github.typekmt.spinlog.data.local.SpinLogDatabase
import io.github.typekmt.spinlog.data.preferences.PrivacyPreferences
import io.github.typekmt.spinlog.data.repository.ImportOutcome
import io.github.typekmt.spinlog.data.repository.SpinLogRepository
import io.github.typekmt.spinlog.ui.alias.AliasPresentation
import io.github.typekmt.spinlog.ui.components.CalendarRangeOutcome
import io.github.typekmt.spinlog.ui.components.SessionOutcome
import io.github.typekmt.spinlog.ui.export.WrappedCardData
import io.github.typekmt.spinlog.ui.export.WrappedExportOpenException
import io.github.typekmt.spinlog.ui.export.WrappedExportRenderException
import io.github.typekmt.spinlog.ui.export.WrappedImageRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong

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
    val isClearingArtworkCache: Boolean = false,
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
    val artworkResidualFileCount: Int = 0,
    val artworkCacheListingFailed: Boolean = false,
    val artworkCacheErrorMessage: String? = null,
    val insights: ListeningInsightsReport? = null,
    val isExportingWrapped: Boolean = false,
    val wrappedExportMessage: String? = null,
    val wrappedExportError: String? = null,
    val archiveMonths: Set<YearMonth> = emptySet(),
    val aliasPresentation: AliasPresentation = AliasPresentation.Original
) {
    val hasImportBatches: Boolean
        get() = importBatches.isNotEmpty()

    val isBusy: Boolean
        get() = isImporting || isClearing || isClearingArtworkCache || isExportingWrapped

    val hasClearableArtworkCache: Boolean
        get() = artworkCacheCount > 0 ||
            artworkResidualFileCount > 0 ||
            artworkCacheListingFailed ||
            artworkCacheErrorMessage != null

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
    private val artworkRepository: OEmbedArtworkRepository = OEmbedArtworkRepository(application.cacheDir),
    private val wrappedStreamOpener: (Uri) -> OutputStream? = { uri ->
        application.contentResolver.openOutputStream(uri)
    },
    private val wrappedPngRenderer: suspend (WrappedCardData) -> ByteArray = WrappedImageRenderer::renderWrappedPng
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        repository = SpinLogRepository(SpinLogDatabase.getInstance(application)),
        privacyPreferences = PrivacyPreferences(application),
        artworkRepository = OEmbedArtworkRepository(application.cacheDir)
    )

    internal data class AliasSession(
        val book: AliasBook = AliasBook(),
        val mode: AliasDisplay = AliasDisplay.PREFERRED,
        val editorOpen: Boolean = false
    )

    private val aliasSessionFlow = MutableStateFlow(AliasSession())
    internal val aliasSession = aliasSessionFlow.asStateFlow()
    internal fun setAliasEditorOpen(open: Boolean) = aliasSessionFlow.update { it.copy(editorOpen = open) }
    internal fun updateAliasBook(book: AliasBook) = aliasSessionFlow.update { it.copy(book = book) }
    internal fun updateAliasMode(mode: AliasDisplay) = aliasSessionFlow.update { it.copy(mode = mode) }
    // Session-only data: no mutation of the archive store or reset transaction.
    private fun forgetSessionAliases() { aliasSessionFlow.value = AliasSession() }

    private val queryConfigFlow = MutableStateFlow(AnalyticsQueryConfig())
    private val timelineConfigFlow = MutableStateFlow(TimelineConfig())
    // Echo input immediately, independently of the background analytics transform.
    internal val timelineInput = timelineConfigFlow.asStateFlow()
    private val deepDiveStackFlow = MutableStateFlow<List<DeepDiveEntry>>(emptyList())
    private val importStatusFlow = MutableStateFlow(ImportStatus())
    private val artworkStatusFlow = MutableStateFlow(ArtworkStatus())
    private val wrappedExportStatusFlow = MutableStateFlow(WrappedExportStatus())

    private val artworkRequestSeq = AtomicLong(0L)
    private var artworkLoadJob: Job? = null
    private val exportRequestSeq = AtomicLong(0L)
    private var wrappedExportJob: Job? = null

    init {
        viewModelScope.launch {
            refreshArtworkCacheStatus()
        }
    }

    /**
     * Heavy analytics, timeline search, and deep dive computations are isolated from progress
     * updates and executed on Dispatchers.Default.
     */
    private val archiveRows = repository.observeAllRecords()
        .flowOn(Dispatchers.Default)
        .shareIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L, replayExpirationMillis = 0L),
            replay = 1
        )

    internal fun calendarComparison(
        request: CalendarRangeCompare.Request,
        filter: AnalyticsFilter
    ): Flow<CalendarRangeOutcome> = archiveRows.map { records ->
        try {
            CalendarRangeOutcome.Ready(CalendarRangeCompare.measure(records, filter, request))
        } catch (_: ArithmeticException) {
            CalendarRangeOutcome.Unavailable
        } catch (_: java.time.DateTimeException) {
            CalendarRangeOutcome.Unavailable
        }
    }.flowOn(Dispatchers.Default)

    internal fun listeningEraComparison(
        request: CalendarRangeCompare.Request,
        filter: AnalyticsFilter
    ): Flow<ListeningEraCompare.Outcome> = archiveRows.map { rows ->
        val ctx = currentCoroutineContext()
        ListeningEraCompare.measure(rows, filter, request) { ctx.ensureActive() }
    }.flowOn(Dispatchers.Default)

    internal fun listeningMoment(
        epochMs: Long,
        recordHash: String,
        zone: ZoneId
    ): Flow<ListeningMomentResult> = archiveRows.map { rows ->
        ListeningMoment.find(rows, epochMs, recordHash, zone)
    }.flowOn(Dispatchers.Default)

    // This object belongs to one archive emission and a single sequential analytics collector.
    private class ArchiveWork(val rows: List<NormalizedPlaybackRecord>) {
        val projection = ArchiveProjection(rows)
        private var cached: Pair<AliasSession, AliasPresentation>? = null
        private var searchBook: AliasBook? = null
        private var search: ((NormalizedPlaybackRecord) -> List<String>)? = null

        fun presentation(session: AliasSession, check: () -> Unit): AliasPresentation {
            if (!session.book.hasEntries && !session.editorOpen) return AliasPresentation.Original
            cached?.let { if (it.first.book === session.book && it.first.mode == session.mode) return it.second }
            return AliasPresentation.build(rows, session.book, session.mode, check).also {
                cached = session to it
            }
        }

        fun nameSearch(book: AliasBook, presentation: AliasPresentation): ((NormalizedPlaybackRecord) -> List<String>)? {
            if (!book.hasEntries) {
                searchBook = null
                search = null
                return null
            }
            if (searchBook !== book) {
                searchBook = book
                search = presentation::appendableNames
            }
            return search
        }
    }

    private val analyticsFlow = combine(
        archiveRows.map { rows -> ArchiveWork(rows) },
        queryConfigFlow,
        timelineConfigFlow,
        deepDiveStackFlow,
        aliasSessionFlow
    ) { work, config, timelineCfg, deepDiveStack, aliases ->
        val archive = work.projection
        val activeEntry = deepDiveStack.lastOrNull()
        val activeTarget = activeEntry?.target
        if (archive.isEmpty) {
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
                wrappedExportStatusFlow.value = WrappedExportStatus()
            }
            AnalyticsSnapshot(
                hasAnyRecords = false,
                config = config.copy(periodSelection = PeriodSelection.AllTime),
                report = null,
                deviceShares = emptyList(),
                timelineQuery = timelineCfg.query,
                timelinePage = null,
                deepDiveTarget = null,
                deepDiveReport = null,
                insights = null
            )
        } else {
            val sortByTime = config.rankingSortMetric == RankingSortMetric.BY_TIME
            val report = archive.dashboard(config.filter, config.periodSelection, sortByTime)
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
            val ctx = currentCoroutineContext()
            val presentation = work.presentation(aliases) { ctx.ensureActive() }
            val timelinePage = archive.timeline(report, timelineCfg.query, timelineCfg.limit,
                additionalNames = work.nameSearch(aliases.book, presentation))
            val deepDivePeriod = activeEntry?.periodOverride ?: report.periodSelection
            val deepDiveReport = activeTarget?.let { target ->
                archive.detail(target, config.filter, deepDivePeriod, sortByTime)
            }
            val insights = archive.insights(config.filter, report.periodSelection)
            AnalyticsSnapshot(
                hasAnyRecords = true,
                config = config.copy(periodSelection = report.periodSelection),
                report = report,
                deviceShares = SpinLogAnalytics.computeDeviceShares(report.deviceBreakdown),
                timelineQuery = timelineCfg.query,
                timelinePage = timelinePage,
                deepDiveTarget = activeTarget,
                deepDiveReport = deepDiveReport,
                insights = insights,
                archiveMonths = archive.observedMonths(deepDiveReport?.effectiveFilter ?: report.effectiveFilter) { ctx.ensureActive() },
                aliasPresentation = presentation
            )
        }
    }.flowOn(Dispatchers.Default)

    private val combinedAuxStatusFlow = combine(
        artworkStatusFlow,
        wrappedExportStatusFlow
    ) { artworkStatus, wrappedStatus ->
        artworkStatus to wrappedStatus
    }

    val uiState: StateFlow<MainUiState> = combine(
        analyticsFlow,
        repository.observeImportBatches(),
        importStatusFlow,
        privacyPreferences.settings,
        combinedAuxStatusFlow
    ) { analytics, batches, status, privacy, (artworkStatus, wrappedStatus) ->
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
            isClearingArtworkCache = artworkStatus.isClearingCache,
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
            archiveMonths = analytics.archiveMonths,
            aliasPresentation = analytics.aliasPresentation,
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
            artworkResidualFileCount = artworkStatus.residualDiskFileCount,
            artworkCacheListingFailed = artworkStatus.cacheListingFailed,
            artworkCacheErrorMessage = artworkStatus.cacheErrorMessage,
            insights = analytics.insights,
            isExportingWrapped = wrappedStatus.isExporting,
            wrappedExportMessage = wrappedStatus.message,
            wrappedExportError = wrappedStatus.error
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState(privacySettings = privacyPreferences.settings.value)
    )

    internal fun listeningSessions(
        filter: AnalyticsFilter,
        gap: ListeningSessions.Gap
    ): Flow<SessionOutcome> = archiveRows.map { rows ->
        try {
            SessionOutcome.Ready(ListeningSessions.group(rows, filter, gap))
        } catch (_: ArithmeticException) {
            SessionOutcome.Unavailable
        }
    }.flowOn(Dispatchers.Default)

    /** Constructed only while the user has opened the stories section. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun listeningStories(): Flow<ListeningStories.Report> {
        var indexedRows: List<NormalizedPlaybackRecord>? = null
        var indexedZone: ZoneId? = null
        var index: ListeningStories.Index? = null
        return combine(archiveRows, uiState.map { it.filter }.distinctUntilChanged()) { rows, filter ->
            rows to filter
        }.mapLatest { (rows, filter) ->
            val ctx = currentCoroutineContext()
            if (indexedRows !== rows || indexedZone != filter.zoneId) {
                index = ListeningStories.index(rows, filter.zoneId) { ctx.ensureActive() }
                indexedRows = rows
                indexedZone = filter.zoneId
            }
            checkNotNull(index).report(filter) { ctx.ensureActive() }
        }.flowOn(Dispatchers.Default)
    }

    private fun isAnyOperationBusy(): Boolean =
        importStatusFlow.value.isImporting ||
            importStatusFlow.value.isClearing ||
            artworkStatusFlow.value.isClearingCache ||
            wrappedExportStatusFlow.value.isExporting

    fun importFile(uri: Uri) {
        val current = importStatusFlow.value
        if (isAnyOperationBusy()) return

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

    fun openDeepDive(target: DeepDiveTarget, periodOverride: PeriodSelection? = null) {
        deepDiveStackFlow.update { stack ->
            val effectiveOverride = periodOverride ?: stack.lastOrNull()?.periodOverride
            val entry = DeepDiveEntry(target = target, periodOverride = effectiveOverride)
            if (stack.lastOrNull() == entry) stack else stack + entry
        }
    }

    fun navigateBackFromDeepDive() {
        artworkRequestSeq.incrementAndGet()
        artworkLoadJob?.cancel()
        deepDiveStackFlow.update { stack ->
            if (stack.isEmpty()) stack else stack.dropLast(1)
        }
    }

    fun closeDeepDive() {
        artworkRequestSeq.incrementAndGet()
        artworkLoadJob?.cancel()
        deepDiveStackFlow.value = emptyList()
    }

    /**
     * Loads Spotify oEmbed artwork strictly on demand for [spotifyUri], passing a live
     * [PrivacyPolicySnapshot] supplier and verifying request sequence, policy generation,
     * cacheEpoch, and cancellation before publishing any result to UI.
     */
    fun requestArtworkForUri(spotifyUri: String?) {
        if (importStatusFlow.value.isClearing || artworkStatusFlow.value.isClearingCache) return
        val requestSeq = artworkRequestSeq.incrementAndGet()
        artworkLoadJob?.cancel()
        val startPolicy = privacyPreferences.currentPolicySnapshot()
        val startCacheEpoch = artworkRepository.currentCacheEpoch()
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
            try {
                val result = artworkRepository.loadArtworkOnDemand(
                    spotifyUri = spotifyUri,
                    policyProvider = { privacyPreferences.currentPolicySnapshot() }
                )
                if (!isActive || artworkRequestSeq.get() != requestSeq || importStatusFlow.value.isClearing) {
                    if (result is ArtworkLoadResult.Ready) result.bitmap.recycle()
                    return@launch
                }
                val latestPolicy = privacyPreferences.currentPolicySnapshot()
                val latestCacheEpoch = artworkRepository.currentCacheEpoch()
                val generationOrEpochChanged =
                    latestPolicy.generation != startPolicy.generation ||
                        latestCacheEpoch != startCacheEpoch
                val mapped = when {
                    !latestPolicy.settings.oEmbedArtworkOptIn || generationOrEpochChanged -> {
                        if (result is ArtworkLoadResult.Ready) result.bitmap.recycle()
                        ArtworkUiState.BlockedByPrivacy
                    }
                    result is ArtworkLoadResult.Ready -> ArtworkUiState.Ready(result.bitmap, result.fromCache)
                    result is ArtworkLoadResult.BlockedByPrivacy -> ArtworkUiState.BlockedByPrivacy
                    result is ArtworkLoadResult.Unavailable -> ArtworkUiState.Unavailable
                    else -> ArtworkUiState.Failed
                }
                if (!isActive || artworkRequestSeq.get() != requestSeq || importStatusFlow.value.isClearing) {
                    if (mapped is ArtworkUiState.Ready) mapped.bitmap.recycle()
                    return@launch
                }
                artworkStatusFlow.update {
                    it.copy(uri = spotifyUri, state = mapped)
                }
            } finally {
                // Always refresh residual cache status even when this Job is cancelled so rollback
                // cleanup failures are never lost from UI state.
                withContext(NonCancellable) {
                    refreshArtworkCacheStatus()
                }
            }
        }
    }

    fun setOfflineOnlyMode(enabled: Boolean) {
        // Advance policy generation first so in-flight requests detect revocation immediately
        privacyPreferences.setOfflineOnlyMode(enabled)
        if (enabled) {
            artworkRequestSeq.incrementAndGet()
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
            artworkRequestSeq.incrementAndGet()
            artworkLoadJob?.cancel()
            artworkStatusFlow.update { it.copy(uri = null, state = ArtworkUiState.BlockedByPrivacy) }
        }
    }

    fun clearArtworkCache() {
        if (isAnyOperationBusy()) return
        artworkRequestSeq.incrementAndGet()
        artworkLoadJob?.cancel()
        viewModelScope.launch {
            artworkStatusFlow.update { it.copy(isClearingCache = true, cacheErrorMessage = null) }
            try {
                val result = try {
                    artworkRepository.clearCache()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    CacheClearResult(
                        deletedMemoryCount = 0,
                        deletedDiskCount = 0,
                        failedDiskCount = 0,
                        remainingCount = 0,
                        remainingDisplayableCount = 0,
                        directoryListingFailed = true
                    )
                }
                val errorMsg = buildArtworkCacheErrorMessage(result)
                artworkStatusFlow.update {
                    it.copy(
                        uri = null,
                        state = ArtworkUiState.Idle,
                        cacheCount = result.remainingDisplayableCount,
                        residualDiskFileCount = result.remainingCount,
                        cacheListingFailed = result.directoryListingFailed,
                        isClearingCache = false,
                        cacheErrorMessage = errorMsg
                    )
                }
            } catch (e: CancellationException) {
                artworkStatusFlow.update { it.copy(isClearingCache = false) }
                throw e
            }
        }
    }

    fun clearAllData() {
        val current = importStatusFlow.value
        if (isAnyOperationBusy()) return

        artworkRequestSeq.incrementAndGet()
        artworkLoadJob?.cancel()
        exportRequestSeq.incrementAndGet()
        wrappedExportJob?.cancel()
        viewModelScope.launch {
            importStatusFlow.value = current.copy(isClearing = true, errorMessage = null)
            artworkStatusFlow.update { it.copy(cacheErrorMessage = null) }
            wrappedExportStatusFlow.value = WrappedExportStatus()
            var dbCleared = false
            try {
                // 1. Clear Room database first
                repository.clearAllData()
                dbCleared = true
                // Drop only the in-memory editor after the archive transaction succeeds.
                forgetSessionAliases()
                queryConfigFlow.update { it.copy(periodSelection = PeriodSelection.AllTime) }
                timelineConfigFlow.value = TimelineConfig()
                deepDiveStackFlow.value = emptyList()

                // 2. Clear artwork cache BEFORE releasing isClearing so imports/fetches/duplicate clears cannot race
                val cacheResult = try {
                    artworkRepository.clearCache()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    CacheClearResult(
                        deletedMemoryCount = 0,
                        deletedDiskCount = 0,
                        failedDiskCount = 0,
                        remainingCount = 0,
                        remainingDisplayableCount = 0,
                        directoryListingFailed = true
                    )
                }
                val cacheError = buildClearAllCacheErrorMessage(cacheResult)
                artworkStatusFlow.value = ArtworkStatus(
                    uri = null,
                    state = ArtworkUiState.Idle,
                    cacheCount = cacheResult.remainingDisplayableCount,
                    residualDiskFileCount = cacheResult.remainingCount,
                    cacheListingFailed = cacheResult.directoryListingFailed,
                    isClearingCache = false,
                    cacheErrorMessage = cacheError
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!dbCleared) {
                    importStatusFlow.value = importStatusFlow.value.copy(
                        isClearing = false,
                        errorMessage = "データの初期化に失敗しました。"
                    )
                    return@launch
                }
            } finally {
                if (dbCleared) {
                    wrappedExportStatusFlow.value = WrappedExportStatus()
                    importStatusFlow.value = ImportStatus(isClearing = false)
                } else if (importStatusFlow.value.isClearing) {
                    importStatusFlow.value = importStatusFlow.value.copy(isClearing = false)
                }
            }
        }
    }


    private fun tryClaimWrappedExport(): Long? {
        if (importStatusFlow.value.isImporting ||
            importStatusFlow.value.isClearing ||
            artworkStatusFlow.value.isClearingCache
        ) {
            return null
        }
        while (true) {
            val current = wrappedExportStatusFlow.value
            if (current.isExporting) return null
            if (wrappedExportStatusFlow.compareAndSet(current, WrappedExportStatus(isExporting = true))) {
                return exportRequestSeq.incrementAndGet()
            }
        }
    }

    private fun publishWrappedExportIfCurrent(reqSeq: Long, status: WrappedExportStatus) {
        if (exportRequestSeq.get() == reqSeq && !importStatusFlow.value.isClearing) {
            wrappedExportStatusFlow.value = status
        }
    }

    fun exportWrappedImage(uri: Uri, aggregatesOnly: Boolean = false) {
        exportWrappedImageJob(uri, aggregatesOnly)
    }

    internal fun exportWrappedImageJob(uri: Uri, aggregatesOnly: Boolean = false): Job? {
        if (isAnyOperationBusy()) return null
        val cardData = WrappedImageRenderer.buildCardData(uiState.value, aggregatesOnly)
        if (cardData == null) {
            wrappedExportStatusFlow.value = WrappedExportStatus(
                error = "書き出せる集計データがありません。"
            )
            return null
        }
        val reqSeq = tryClaimWrappedExport() ?: return null
        val job = viewModelScope.launch {
            try {
                WrappedImageRenderer.exportWrappedPngWithOpener(
                    data = cardData,
                    openStream = { wrappedStreamOpener(uri) },
                    renderer = wrappedPngRenderer
                )
                if (isActive) {
                    publishWrappedExportIfCurrent(
                        reqSeq,
                        WrappedExportStatus(
                            message = "Wrapped画像（PNG）を指定された保存先へ書き出しました。"
                        )
                    )
                }
            } catch (e: CancellationException) {
                publishWrappedExportIfCurrent(
                    reqSeq,
                    WrappedExportStatus(
                        error = "Wrapped画像の書き出しが中断されました。保存先に不完全なファイルが残っている可能性があるため、必要に応じて確認・削除してください。"
                    )
                )
                throw e
            } catch (_: WrappedExportRenderException) {
                publishWrappedExportIfCurrent(
                    reqSeq,
                    WrappedExportStatus(
                        error = "Wrapped画像の生成に失敗しました。保存先への書き込みは行われていません。"
                    )
                )
            } catch (_: WrappedExportOpenException) {
                publishWrappedExportIfCurrent(
                    reqSeq,
                    WrappedExportStatus(
                        error = "保存先ファイルを開けませんでした。"
                    )
                )
            } catch (_: Exception) {
                publishWrappedExportIfCurrent(
                    reqSeq,
                    WrappedExportStatus(
                        error = "Wrapped画像の書き込みまたは保存完了処理に失敗しました。保存先に不完全なファイルが残っている可能性があるため、必要に応じてファイルアプリ等から確認・削除してください。"
                    )
                )
            } finally {
                if (exportRequestSeq.get() == reqSeq && wrappedExportStatusFlow.value.isExporting) {
                    wrappedExportStatusFlow.update { it.copy(isExporting = false) }
                }
            }
        }
        wrappedExportJob = job
        return job
    }

    internal suspend fun exportWrappedPngToStream(outputStream: OutputStream): Boolean {
        if (isAnyOperationBusy()) return false
        val cardData = WrappedImageRenderer.buildCardData(uiState.value) ?: return false
        val reqSeq = tryClaimWrappedExport() ?: return false
        return try {
            WrappedImageRenderer.exportWrappedPngToStream(
                data = cardData,
                outputStream = outputStream,
                renderer = wrappedPngRenderer
            )
            publishWrappedExportIfCurrent(
                reqSeq,
                WrappedExportStatus(
                    message = "Wrapped画像（PNG）を指定された保存先へ書き出しました。"
                )
            )
            true
        } catch (e: CancellationException) {
            publishWrappedExportIfCurrent(
                reqSeq,
                WrappedExportStatus(
                    error = "Wrapped画像の書き出しが中断されました。保存先に不完全なファイルが残っている可能性があるため、必要に応じて確認・削除してください。"
                )
            )
            throw e
        } catch (_: WrappedExportRenderException) {
            publishWrappedExportIfCurrent(
                reqSeq,
                WrappedExportStatus(
                    error = "Wrapped画像の生成に失敗しました。"
                )
            )
            false
        } catch (_: Exception) {
            publishWrappedExportIfCurrent(
                reqSeq,
                WrappedExportStatus(
                    error = "Wrapped画像の書き込みまたは保存完了処理に失敗しました。保存先に不完全なファイルが残っている可能性があるため、必要に応じてファイルアプリ等から確認・削除してください。"
                )
            )
            false
        } finally {
            if (exportRequestSeq.get() == reqSeq && wrappedExportStatusFlow.value.isExporting) {
                wrappedExportStatusFlow.update { it.copy(isExporting = false) }
            }
        }
    }

    private suspend fun refreshArtworkCacheStatus() {
        val status = artworkRepository.getCacheStatus()
        val statusErr = when {
            status.directoryListingFailed ->
                "アートワークキャッシュ一覧の確認に失敗したため残存状態が不明です。再度削除をお試しください。"
            status.hasRollbackCleanupFailure ->
                "取得中断時の一時キャッシュファイルを削除できませんでした（残存ファイル: ${status.physicalDiskFileCount}件）。再度削除をお試しください。"
            else -> null
        }
        artworkStatusFlow.update {
            it.copy(
                cacheCount = status.displayableEntryCount,
                residualDiskFileCount = status.physicalDiskFileCount,
                cacheListingFailed = status.directoryListingFailed,
                cacheErrorMessage = statusErr ?: it.cacheErrorMessage
            )
        }
    }

    private fun buildArtworkCacheErrorMessage(result: CacheClearResult): String? = when {
        result.directoryListingFailed ->
            "アートワークキャッシュ一覧の確認に失敗したため残存状態が不明です。再度削除をお試しください。"
        !result.isFullyCleared ->
            "一部のアートワークキャッシュファイルを削除できませんでした（残存ファイル: ${result.remainingCount}件）。再度削除をお試しください。"
        else -> null
    }

    private fun buildClearAllCacheErrorMessage(result: CacheClearResult): String? = when {
        result.directoryListingFailed ->
            "再生履歴と取り込み履歴は初期化されましたが、アートワークキャッシュ一覧の確認に失敗したため残存状態が不明です。再度削除をお試しください。"
        !result.isFullyCleared ->
            "再生履歴と取り込み履歴は初期化されましたが、一部のアートワークキャッシュファイルを削除できませんでした（残存ファイル: ${result.remainingCount}件）。再度削除をお試しください。"
        else -> null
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

    internal data class TimelineConfig(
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
        val residualDiskFileCount: Int = 0,
        val cacheListingFailed: Boolean = false,
        val isClearingCache: Boolean = false,
        val cacheErrorMessage: String? = null
    )

    private data class DeepDiveEntry(
        val target: DeepDiveTarget,
        val periodOverride: PeriodSelection? = null
    )

    private data class WrappedExportStatus(
        val isExporting: Boolean = false,
        val message: String? = null,
        val error: String? = null
    )

    private data class AnalyticsSnapshot(
        val hasAnyRecords: Boolean,
        val config: AnalyticsQueryConfig,
        val report: DashboardReport?,
        val deviceShares: List<DeviceShareRow>,
        val timelineQuery: TimelineQuery,
        val timelinePage: TimelinePage?,
        val deepDiveTarget: DeepDiveTarget?,
        val deepDiveReport: DeepDiveReport?,
        val insights: ListeningInsightsReport?,
        val archiveMonths: Set<YearMonth> = emptySet(),
        val aliasPresentation: AliasPresentation = AliasPresentation.Original
    )

    companion object {
        private const val TIMELINE_PAGE_SIZE = 100
    }
}
