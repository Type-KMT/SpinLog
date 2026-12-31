package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.AnalyticsKeyCodec
import io.github.typekmt.spinlog.core.model.DashboardReport
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceBreakdownItem
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.SpotifyLinkScope
import io.github.typekmt.spinlog.core.model.SpotifyLinkTarget
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.core.model.TimelinePage
import io.github.typekmt.spinlog.core.model.TimelineQuery
import io.github.typekmt.spinlog.core.model.DeviceShareRow
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.SummaryStats
import io.github.typekmt.spinlog.core.model.YearlyBucket
import io.github.typekmt.spinlog.core.model.HourlyBucket
import io.github.typekmt.spinlog.core.model.ListeningInsightsReport
import io.github.typekmt.spinlog.core.model.LowSkipFavoriteItem
import io.github.typekmt.spinlog.core.model.RediscoveryItem
import io.github.typekmt.spinlog.core.model.WeekdayHourCell
import java.time.temporal.ChronoUnit
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import java.util.Locale

internal fun NormalizedPlaybackRecord.matchesFilter(filter: AnalyticsFilter): Boolean {
    if (msPlayed < filter.minMsPlayed) return false
    if (filter.startEpochMs != null && playedAtEpochMs < filter.startEpochMs) return false
    if (filter.endEpochMs != null && playedAtEpochMs > filter.endEpochMs) return false
    filter.calendarRange?.let { window ->
        if (!filter.zoneId.rules.isFixedOffset || filter.startEpochMs == null || filter.endEpochMs == null) {
            val day = Instant.ofEpochMilli(playedAtEpochMs).atZone(filter.zoneId).toLocalDate()
            if (day < window.first || day > window.last) return false
        }
    }
    return when (mediaType) {
        MediaType.TRACK -> true
        MediaType.VIDEO_TRACK -> filter.includeVideoTracks
        MediaType.PODCAST -> filter.includePodcasts
        MediaType.AUDIOBOOK -> filter.includeAudiobooks
        MediaType.UNKNOWN -> false
    }
}

object SpinLogAnalytics {

    fun filterRecords(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter()
    ): List<NormalizedPlaybackRecord> {
        return records.filter { it.matchesFilter(filter) }
    }

    fun availableYears(
        records: List<NormalizedPlaybackRecord>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<Int> {
        val years = HashSet<Int>()
        for (r in records) {
            years.add(Instant.ofEpochMilli(r.playedAtEpochMs).atZone(zoneId).year)
        }
        return years.sortedDescending()
    }

    /**
     * Resolves inclusive `[startEpochMs, endEpochMs]` bounds for [selection] anchored to
     * [archiveLatestEpochMs] (the latest playback timestamp across the full imported archive).
     * Relative windows use exact day counts (`minusDays(30)`, `minusDays(90)`, `minusDays(365)`).
     */
    fun resolvePeriodBounds(
        selection: PeriodSelection,
        archiveLatestEpochMs: Long?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Pair<Long?, Long?> {
        return when (selection) {
            PeriodSelection.AllTime -> null to null
            PeriodSelection.Last30Days -> {
                val end = archiveLatestEpochMs ?: return null to null
                val start = Instant.ofEpochMilli(end).atZone(zoneId).minusDays(30).toInstant().toEpochMilli()
                start to end
            }
            PeriodSelection.Last90Days -> {
                val end = archiveLatestEpochMs ?: return null to null
                val start = Instant.ofEpochMilli(end).atZone(zoneId).minusDays(90).toInstant().toEpochMilli()
                start to end
            }
            PeriodSelection.Last365Days -> {
                val end = archiveLatestEpochMs ?: return null to null
                val start = Instant.ofEpochMilli(end).atZone(zoneId).minusDays(365).toInstant().toEpochMilli()
                start to end
            }
            is PeriodSelection.CustomRange ->
                customRangeBounds(selection, zoneId)
            is PeriodSelection.SpecificYear -> {
                val start = LocalDate.of(selection.year, 1, 1)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
                val end = LocalDate.of(selection.year + 1, 1, 1)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli() - 1L
                start to end
            }
        }
    }

    private fun customRangeBounds(selection: PeriodSelection.CustomRange, zoneId: ZoneId): Pair<Long, Long> {
        val start = selection.first.atStartOfDay(zoneId).toInstant()
        val nextDay = selection.last.plusDays(1).atStartOfDay(zoneId).toInstant()
        // Historical backward jumps just after midnight can revisit the last civil day.
        // Scan a window covering the maximum legal difference in zone offsets. The
        // exact predicate in matchesFilter discards any extra instants between segments.
        val candidate = zoneId.rules.nextTransition(nextDay.minusNanos(1))
        val endExclusive = if (candidate != null &&
            candidate.instant <= nextDay.plusSeconds(36 * 3600L) &&
            candidate.dateTimeAfter.toLocalDate() <= selection.last
        ) selection.last.plusDays(1).atStartOfDay(candidate.offsetAfter).toInstant() else nextDay
        return start.toEpochMilli() to (endExclusive.toEpochMilli() - 1)
    }

    /**
     * Computes all dashboard metrics for the given [baseFilter] and [periodSelection].
     * Period bounds and [DashboardReport.availableYears] are derived from the full archive [records]
     * independently of media/duration filters, so toggling 30s/podcast/video filters never shifts
     * period boundaries or unexpectedly resets a selected year.
     */
    fun computeDashboard(
        records: List<NormalizedPlaybackRecord>,
        baseFilter: AnalyticsFilter = AnalyticsFilter(),
        periodSelection: PeriodSelection = PeriodSelection.AllTime,
        sortByTime: Boolean = true,
        rankingLimit: Int = 50
    ): DashboardReport {
        val scope = resolveArchiveScope(records, baseFilter, periodSelection)
        val counts = DashboardCounts(scope.effectiveFilter.zoneId)
        for (row in scope.scopedRecords) counts.add(row)
        val monthBuckets = counts.monthly()
        val yearlyTotals = HashMap<Int, PlayTotals>()
        for (month in monthBuckets) {
            yearlyTotals.getOrPut(month.year, ::PlayTotals).add(month.totalMsPlayed, month.playCount)
        }
        val rankingOrder = rankedItemComparator(sortByTime)
        return DashboardReport(
            periodSelection = scope.effectiveSelection,
            effectiveFilter = scope.effectiveFilter,
            archiveEarliestEpochMs = scope.archiveEarliestEpochMs,
            archiveLatestEpochMs = scope.archiveLatestEpochMs,
            availableYears = scope.availableYears,
            summary = counts.summary(),
            yearlyTrends = yearlyTotals.map { (year, total) -> YearlyBucket(year, total.count, total.ms) }
                .sortedBy { it.year },
            monthlyTrends = monthBuckets,
            topTracks = counts.tracks.map { (key, item) ->
                val row = item.first
                val uri = AnalyticsKeyCodec.normalizeUri(row.spotifyTrackUri)
                    ?: AnalyticsKeyCodec.normalizeUri(row.spotifyEpisodeUri)
                    ?: AnalyticsKeyCodec.normalizeUri(row.audiobookUri)
                item.ranked(key, row.displayTitle, row.displayCreator, uri)
            }.sortedWith(rankingOrder).take(rankingLimit),
            topArtists = counts.artists.map { (key, item) ->
                item.ranked(key, item.first.displayCreator, null, item.firstTrackUri)
            }.sortedWith(rankingOrder).take(rankingLimit),
            topAlbums = counts.albums.map { (key, item) ->
                item.ranked(key, checkNotNull(item.first.albumName).trim(), item.first.displayCreator, item.firstTrackUri)
            }.sortedWith(rankingOrder).take(rankingLimit),
            deviceBreakdown = counts.devices.map { (family, total) ->
                DeviceBreakdownItem(family, total.count, total.ms)
            }.sortedWith(deviceOrder)
        )
    }

    private class PlayTotals {
        var count: Int = 0
            private set
        var ms: Long = 0
            private set

        fun add(playedMs: Long, plays: Int = 1) {
            count += plays
            ms += playedMs
        }
    }

    private class RankingTotals(val first: NormalizedPlaybackRecord) {
        val totals = PlayTotals()
        var firstTrackUri: String? = null

        fun ranked(key: String, title: String, subtitle: String?, uri: String?) =
            RankedItem(key, title, subtitle, uri, totals.count, totals.ms)
    }

    // Keep one representative and counters per group instead of retaining six sets of
    // record references. Keys and representative choice stay in original archive order.
    private class DashboardCounts(private val zoneId: ZoneId) {
        val tracks = HashMap<String, RankingTotals>()
        val artists = HashMap<String, RankingTotals>()
        val albums = HashMap<String, RankingTotals>()
        val devices = HashMap<DeviceFamily, PlayTotals>()
        private val months = HashMap<YearMonth, PlayTotals>()
        private val all = PlayTotals()
        private var skipped = 0
        private var knownSkipped = 0
        private var firstEpoch = Long.MAX_VALUE
        private var latestEpoch = Long.MIN_VALUE

        fun add(row: NormalizedPlaybackRecord) {
            val time = row.msPlayed
            all.add(time)
            if (row.skipped != null) {
                knownSkipped++
                if (row.skipped) skipped++
            }
            val epoch = row.playedAtEpochMs
            firstEpoch = minOf(firstEpoch, epoch)
            latestEpoch = maxOf(latestEpoch, epoch)
            months.getOrPut(YearMonth.from(Instant.ofEpochMilli(epoch).atZone(zoneId)), ::PlayTotals).add(time)
            devices.getOrPut(row.deviceFamily, ::PlayTotals).add(time)

            tracks.getOrPut(row.stableItemKey) { RankingTotals(row) }.totals.add(time)
            val artist = artists.getOrPut(row.stableCreatorKey) { RankingTotals(row) }
            val album = row.stableAlbumKey?.let { key -> albums.getOrPut(key) { RankingTotals(row) } }
            artist.totals.add(time)
            album?.totals?.add(time)
            val artistNeedsUri = artist.firstTrackUri == null
            val albumNeedsUri = album != null && album.firstTrackUri == null
            if (artistNeedsUri || albumNeedsUri) {
                val uri = AnalyticsKeyCodec.normalizeUri(row.spotifyTrackUri)
                if (artistNeedsUri) artist.firstTrackUri = uri
                if (albumNeedsUri) album?.firstTrackUri = uri
            }
        }

        fun summary(): SummaryStats = SummaryStats(
            all.count, all.ms, tracks.size, artists.size, albums.size, skipped, knownSkipped,
            firstEpoch.takeIf { all.count != 0 }, latestEpoch.takeIf { all.count != 0 }
        )

        fun monthly(): List<MonthlyBucket> = months.entries.sortedBy { it.key }.map { (month, total) ->
            MonthlyBucket(month.year, month.monthValue, total.count, total.ms)
        }
    }

    /**
     * Computes a detailed breakdown for a single Artist, Track, or Album using the exact same
     * full-archive-anchored period resolution and collision-free identity keys as [computeDashboard].
     */
    fun computeDeepDive(
        records: List<NormalizedPlaybackRecord>,
        target: DeepDiveTarget,
        baseFilter: AnalyticsFilter = AnalyticsFilter(),
        periodSelection: PeriodSelection = PeriodSelection.AllTime,
        sortByTime: Boolean = true,
        recentLimit: Int = 50,
        topSubItemsLimit: Int = 20
    ): DeepDiveReport {
        val scope = resolveArchiveScope(records, baseFilter, periodSelection)
        val matched = scope.scopedRecords.filter { r ->
            when (target) {
                is DeepDiveTarget.Artist -> r.stableCreatorKey == target.creatorKey
                is DeepDiveTarget.Track -> r.stableItemKey == target.itemKey
                is DeepDiveTarget.Album -> r.stableAlbumKey == target.albumKey
            }
        }

        val summary = computeSummaryFromFiltered(matched)
        val devices = deviceBreakdownFromFiltered(matched)
        val safeRecentLimit = recentLimit.coerceAtLeast(1)
        val recentPlays = matched
            .sortedWith(
                compareByDescending<NormalizedPlaybackRecord> { it.playedAtEpochMs }
                    .thenBy { it.recordHash }
            )
            .take(safeRecentLimit)

        val topTracks = when (target) {
            is DeepDiveTarget.Artist, is DeepDiveTarget.Album ->
                topTracksFromFiltered(matched, topSubItemsLimit, sortByTime)
            is DeepDiveTarget.Track -> emptyList()
        }
        val topAlbums = when (target) {
            is DeepDiveTarget.Artist ->
                topAlbumsFromFiltered(matched, topSubItemsLimit, sortByTime)
            is DeepDiveTarget.Track, is DeepDiveTarget.Album -> emptyList()
        }

        return DeepDiveReport(
            target = target,
            periodSelection = scope.effectiveSelection,
            effectiveFilter = scope.effectiveFilter,
            summary = summary,
            firstPlayedEpochMs = summary.earliestEpochMs,
            lastPlayedEpochMs = summary.latestEpochMs,
            spotifyLinkTarget = resolveSpotifyLinkTarget(target, matched),
            yearlyTrends = yearlyTrendsFromFiltered(matched, scope.effectiveFilter.zoneId),
            monthlyTrends = monthlyTrendsFromFiltered(matched, scope.effectiveFilter.zoneId),
            topTracks = topTracks,
            topAlbums = topAlbums,
            deviceShares = computeDeviceShares(devices),
            recentPlays = recentPlays,
            totalMatchingPlays = matched.size
        )
    }

    /**
     * Searches and filters playback history within the active period and analytics filter,
     * returning a bounded deterministic page suitable for responsive UI display.
     */
    fun queryTimeline(
        records: List<NormalizedPlaybackRecord>,
        baseFilter: AnalyticsFilter = AnalyticsFilter(),
        periodSelection: PeriodSelection = PeriodSelection.AllTime,
        query: TimelineQuery = TimelineQuery(),
        limit: Int = 100
    ): TimelinePage {
        val scope = resolveArchiveScope(records, baseFilter, periodSelection)
        val matched = scope.scopedRecords.filter(TimelineMatcher(query)::matches)
        val safeLimit = limit.coerceAtLeast(1)
        return TimelinePage(
            periodSelection = scope.effectiveSelection,
            effectiveFilter = scope.effectiveFilter,
            items = matched.sortedWith(timelineOrder(query)).take(safeLimit),
            totalMatchedCount = matched.size,
            limit = safeLimit
        )
    }

    /**
     * UI fast path: [dashboard] must belong to this same snapshot. Its effective
     * filter already includes closed date bounds and the missing-year fallback.
     * Room emits descending timestamps, but hash order within ties is unspecified.
     * Count every match; retain only a page plus its entire timestamp tie group.
     * Unordered input falls back to sorting all matches as in [queryTimeline].
     */
    fun queryDashboardTimeline(
        records: List<NormalizedPlaybackRecord>,
        dashboard: DashboardReport,
        query: TimelineQuery,
        limit: Int
    ): TimelinePage {
        return TimelineSearchSession(records).query(dashboard, query, limit)
    }

    private data class ArchiveScope(
        val effectiveSelection: PeriodSelection,
        val effectiveFilter: AnalyticsFilter,
        val archiveEarliestEpochMs: Long?,
        val archiveLatestEpochMs: Long?,
        val availableYears: List<Int>,
        val scopedRecords: List<NormalizedPlaybackRecord>
    )

    private fun resolveArchiveScope(
        records: List<NormalizedPlaybackRecord>,
        baseFilter: AnalyticsFilter,
        periodSelection: PeriodSelection
    ): ArchiveScope {
        val archiveYears = availableYears(records, baseFilter.zoneId)
        var archiveEarliest: Long? = null
        var archiveLatest: Long? = null
        for (r in records) {
            if (archiveEarliest == null || r.playedAtEpochMs < archiveEarliest) {
                archiveEarliest = r.playedAtEpochMs
            }
            if (archiveLatest == null || r.playedAtEpochMs > archiveLatest) {
                archiveLatest = r.playedAtEpochMs
            }
        }

        val effectiveSelection = when (periodSelection) {
            is PeriodSelection.SpecificYear ->
                if (periodSelection.year in archiveYears) periodSelection else PeriodSelection.AllTime
            else -> periodSelection
        }

        val (startMs, endMs) = resolvePeriodBounds(effectiveSelection, archiveLatest, baseFilter.zoneId)
        val effectiveFilter = baseFilter.copy(
            startEpochMs = startMs, endEpochMs = endMs,
            calendarRange = effectiveSelection as? PeriodSelection.CustomRange
        )
        val scoped = filterRecords(records, effectiveFilter)

        return ArchiveScope(
            effectiveSelection = effectiveSelection,
            effectiveFilter = effectiveFilter,
            archiveEarliestEpochMs = archiveEarliest,
            archiveLatestEpochMs = archiveLatest,
            availableYears = archiveYears,
            scopedRecords = scoped
        )
    }

    private fun resolveSpotifyLinkTarget(
        target: DeepDiveTarget,
        records: List<NormalizedPlaybackRecord>
    ): SpotifyLinkTarget? {
        data class UriStat(
            val uri: String,
            var count: Int,
            var latestEpochMs: Long,
            var latestTitle: String
        )
        val stats = HashMap<String, UriStat>()
        for (r in records) {
            val raw = AnalyticsKeyCodec.normalizeUri(r.spotifyTrackUri)
                ?: AnalyticsKeyCodec.normalizeUri(r.spotifyEpisodeUri)
                ?: continue
            val parsed = SpotifyLinks.parse(raw) ?: continue
            val canonical = parsed.spotifyUri
            val existing = stats[canonical]
            if (existing == null) {
                stats[canonical] = UriStat(canonical, 1, r.playedAtEpochMs, r.displayTitle)
            } else {
                existing.count++
                if (r.playedAtEpochMs >= existing.latestEpochMs) {
                    existing.latestEpochMs = r.playedAtEpochMs
                    existing.latestTitle = r.displayTitle
                }
            }
        }
        val winner = stats.values
            .sortedWith(
                compareByDescending<UriStat> { it.count }
                    .thenByDescending { it.latestEpochMs }
                    .thenBy { it.uri }
            )
            .firstOrNull() ?: return null

        return when (target) {
            is DeepDiveTarget.Track -> SpotifyLinkTarget(
                uri = winner.uri,
                scope = SpotifyLinkScope.EXACT_TARGET,
                representativeTitle = null
            )
            is DeepDiveTarget.Artist, is DeepDiveTarget.Album -> SpotifyLinkTarget(
                uri = winner.uri,
                scope = SpotifyLinkScope.REPRESENTATIVE_TRACK,
                representativeTitle = winner.latestTitle
            )
        }
    }


    /**
     * Converts [devices] into exact, lossless chart shares covering every present device family.
     * When total playback time is 0ms, `timeShare` is `null` (no artificial floor or division by zero).
     */
    fun computeDeviceShares(devices: List<DeviceBreakdownItem>): List<DeviceShareRow> {
        if (devices.isEmpty()) return emptyList()
        val totalMs = devices.sumOf { it.totalMsPlayed }
        return devices.map { item ->
            DeviceShareRow(
                deviceFamily = item.deviceFamily,
                playCount = item.playCount,
                totalMsPlayed = item.totalMsPlayed,
                timeShare = if (totalMs > 0L) item.totalMsPlayed.toDouble() / totalMs.toDouble() else null
            )
        }
    }

    fun computeSummary(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter()
    ): SummaryStats = computeSummaryFromFiltered(filterRecords(records, filter))

    fun topTracks(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter(),
        limit: Int = 20,
        sortByTime: Boolean = true
    ): List<RankedItem> = topTracksFromFiltered(filterRecords(records, filter), limit, sortByTime)

    fun topArtists(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter(),
        limit: Int = 20,
        sortByTime: Boolean = true
    ): List<RankedItem> = topArtistsFromFiltered(filterRecords(records, filter), limit, sortByTime)

    fun topAlbums(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter(),
        limit: Int = 20,
        sortByTime: Boolean = true
    ): List<RankedItem> = topAlbumsFromFiltered(filterRecords(records, filter), limit, sortByTime)

    fun yearlyTrends(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter()
    ): List<YearlyBucket> = yearlyTrendsFromFiltered(filterRecords(records, filter), filter.zoneId)

    fun monthlyTrends(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter()
    ): List<MonthlyBucket> = monthlyTrendsFromFiltered(filterRecords(records, filter), filter.zoneId)

    fun deviceBreakdown(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter()
    ): List<DeviceBreakdownItem> = deviceBreakdownFromFiltered(filterRecords(records, filter))

    private fun computeSummaryFromFiltered(filtered: List<NormalizedPlaybackRecord>): SummaryStats {
        var totalMs = 0L
        var skipCount = 0
        var knownSkipCount = 0
        var earliest: Long? = null
        var latest: Long? = null

        val titles = HashSet<String>()
        val creators = HashSet<String>()
        val albums = HashSet<String>()

        for (r in filtered) {
            totalMs += r.msPlayed
            titles.add(r.stableItemKey)
            creators.add(r.stableCreatorKey)
            r.stableAlbumKey?.let { albums.add(it) }
            if (r.skipped != null) {
                knownSkipCount++
                if (r.skipped) skipCount++
            }
            if (earliest == null || r.playedAtEpochMs < earliest) earliest = r.playedAtEpochMs
            if (latest == null || r.playedAtEpochMs > latest) latest = r.playedAtEpochMs
        }

        return SummaryStats(
            totalPlays = filtered.size,
            totalMsPlayed = totalMs,
            uniqueTitles = titles.size,
            uniqueCreators = creators.size,
            uniqueAlbums = albums.size,
            skipCount = skipCount,
            knownSkipCount = knownSkipCount,
            earliestEpochMs = earliest,
            latestEpochMs = latest
        )
    }

    private fun rankedItemComparator(sortByTime: Boolean): Comparator<RankedItem> {
        return if (sortByTime) {
            compareByDescending<RankedItem> { it.totalMsPlayed }
                .thenByDescending { it.playCount }
                .thenBy { it.title.lowercase(Locale.ROOT) }
                .thenBy { it.key }
        } else {
            compareByDescending<RankedItem> { it.playCount }
                .thenByDescending { it.totalMsPlayed }
                .thenBy { it.title.lowercase(Locale.ROOT) }
                .thenBy { it.key }
        }
    }

    private fun topTracksFromFiltered(
        filtered: List<NormalizedPlaybackRecord>,
        limit: Int,
        sortByTime: Boolean
    ): List<RankedItem> {
        return filtered.groupBy { it.stableItemKey }
            .map { (key, group) ->
                val sample = group.first()
                val uri = AnalyticsKeyCodec.normalizeUri(sample.spotifyTrackUri)
                    ?: AnalyticsKeyCodec.normalizeUri(sample.spotifyEpisodeUri)
                    ?: AnalyticsKeyCodec.normalizeUri(sample.audiobookUri)
                RankedItem(
                    key = key,
                    title = sample.displayTitle,
                    subtitle = sample.displayCreator,
                    spotifyUri = uri,
                    playCount = group.size,
                    totalMsPlayed = group.sumOf { it.msPlayed }
                )
            }
            .sortedWith(rankedItemComparator(sortByTime))
            .take(limit)
    }

    private fun topArtistsFromFiltered(
        filtered: List<NormalizedPlaybackRecord>,
        limit: Int,
        sortByTime: Boolean
    ): List<RankedItem> {
        return filtered.groupBy { it.stableCreatorKey }
            .map { (key, group) ->
                val sample = group.first()
                val sampleUri = group.firstNotNullOfOrNull { AnalyticsKeyCodec.normalizeUri(it.spotifyTrackUri) }
                RankedItem(
                    key = key,
                    title = sample.displayCreator,
                    subtitle = null,
                    spotifyUri = sampleUri,
                    playCount = group.size,
                    totalMsPlayed = group.sumOf { it.msPlayed }
                )
            }
            .sortedWith(rankedItemComparator(sortByTime))
            .take(limit)
    }

    private fun topAlbumsFromFiltered(
        filtered: List<NormalizedPlaybackRecord>,
        limit: Int,
        sortByTime: Boolean
    ): List<RankedItem> {
        return filtered.asSequence()
            .mapNotNull { record ->
                val albumKey = record.stableAlbumKey ?: return@mapNotNull null
                albumKey to record
            }
            .groupBy({ it.first }, { it.second })
            .map { (key, group) ->
                val sample = group.first()
                val albumTitle = sample.albumName!!.trim()
                val sampleUri = group.firstNotNullOfOrNull { AnalyticsKeyCodec.normalizeUri(it.spotifyTrackUri) }
                RankedItem(
                    key = key,
                    title = albumTitle,
                    subtitle = sample.displayCreator,
                    spotifyUri = sampleUri,
                    playCount = group.size,
                    totalMsPlayed = group.sumOf { it.msPlayed }
                )
            }
            .sortedWith(rankedItemComparator(sortByTime))
            .take(limit)
    }

    private fun yearlyTrendsFromFiltered(
        filtered: List<NormalizedPlaybackRecord>,
        zoneId: ZoneId
    ): List<YearlyBucket> {
        return filtered.groupBy { r ->
            Instant.ofEpochMilli(r.playedAtEpochMs).atZone(zoneId).year
        }.map { (year, group) ->
            YearlyBucket(
                year = year,
                playCount = group.size,
                totalMsPlayed = group.sumOf { it.msPlayed }
            )
        }.sortedBy { it.year }
    }

    private fun monthlyTrendsFromFiltered(
        filtered: List<NormalizedPlaybackRecord>,
        zoneId: ZoneId
    ): List<MonthlyBucket> {
        return filtered.groupBy { r ->
            val zdt = Instant.ofEpochMilli(r.playedAtEpochMs).atZone(zoneId)
            zdt.year to zdt.monthValue
        }.map { (ym, group) ->
            MonthlyBucket(
                year = ym.first,
                month = ym.second,
                playCount = group.size,
                totalMsPlayed = group.sumOf { it.msPlayed }
            )
        }.sortedWith(compareBy<MonthlyBucket> { it.year }.thenBy { it.month })
    }

    private val deviceOrder =
        compareByDescending<DeviceBreakdownItem> { it.totalMsPlayed }
            .thenByDescending { it.playCount }
            .thenBy { it.deviceFamily.name }

    private fun deviceBreakdownFromFiltered(
        filtered: List<NormalizedPlaybackRecord>
    ): List<DeviceBreakdownItem> {
        return filtered.groupBy { it.deviceFamily }
            .map { (family, group) ->
                DeviceBreakdownItem(
                    deviceFamily = family,
                    playCount = group.size,
                    totalMsPlayed = group.sumOf { it.msPlayed }
                )
            }
            .sortedWith(deviceOrder)
    }

    /**
     * Computes Phase 4 listening insights:
     * - 24-hour Listening Clock & 7x24 Weekday x Hour Heatmap (anchored to [baseFilter.zoneId]).
     * - Rediscovery tracks (anchored to [archiveLatestEpochMs] across the media/duration-filtered
     *   full archive so past favorites unplayed for >= [rediscoveryGapDays] surface deterministically).
     * - Low-skip favorites within the selected period & filter scope, counting ONLY records with
     *   known skip status (`skipped != null`).
     */
    fun computeInsights(
        records: List<NormalizedPlaybackRecord>,
        baseFilter: AnalyticsFilter = AnalyticsFilter(),
        periodSelection: PeriodSelection = PeriodSelection.AllTime,
        rediscoveryLimit: Int = 10,
        lowSkipLimit: Int = 10,
        rediscoveryGapDays: Int = 90,
        minPlaysForRediscovery: Int = 3,
        minPlaysForLowSkip: Int = 5
    ): ListeningInsightsReport {
        val scope = resolveArchiveScope(records, baseFilter, periodSelection)
        val scoped = scope.scopedRecords
        val zoneId = scope.effectiveFilter.zoneId

        val hourCounts = IntArray(24)
        val hourMs = LongArray(24)
        val matrixCounts = Array(7) { IntArray(24) }
        val matrixMs = Array(7) { LongArray(24) }
        val weekdayMs = LongArray(7)
        val weekdayCounts = IntArray(7)

        var totalScopedMs = 0L
        var nightOwlMs = 0L
        var morningMs = 0L

        for (r in scoped) {
            val zdt = Instant.ofEpochMilli(r.playedAtEpochMs).atZone(zoneId)
            val h = zdt.hour
            val dayIdx = zdt.dayOfWeek.value - 1 // 0=Mon .. 6=Sun
            val ms = r.msPlayed.coerceAtLeast(0L)

            hourCounts[h]++
            hourMs[h] += ms
            matrixCounts[dayIdx][h]++
            matrixMs[dayIdx][h] += ms
            weekdayCounts[dayIdx]++
            weekdayMs[dayIdx] += ms

            totalScopedMs += ms
            if (h >= 22 || h <= 4) {
                nightOwlMs += ms
            }
            if (h in 5..11) {
                morningMs += ms
            }
        }

        val hourlyBuckets = (0..23).map { h ->
            HourlyBucket(hour = h, playCount = hourCounts[h], totalMsPlayed = hourMs[h])
        }
        val peakHour = hourlyBuckets
            .filter { it.playCount > 0 }
            .maxWithOrNull(
                compareBy<HourlyBucket> { it.totalMsPlayed }
                    .thenBy { it.playCount }
                    .thenByDescending { it.hour }
            )?.hour

        val weekdayHourMatrix = ArrayList<WeekdayHourCell>(7 * 24)
        var maxCellMs = 0L
        for (dayIdx in 0..6) {
            for (h in 0..23) {
                val cellMs = matrixMs[dayIdx][h]
                if (cellMs > maxCellMs) maxCellMs = cellMs
                weekdayHourMatrix.add(
                    WeekdayHourCell(
                        dayOfWeekIso = dayIdx + 1,
                        hour = h,
                        playCount = matrixCounts[dayIdx][h],
                        totalMsPlayed = cellMs
                    )
                )
            }
        }

        val peakWeekdayIso = (0..6)
            .filter { weekdayCounts[it] > 0 }
            .maxWithOrNull(
                compareBy<Int> { weekdayMs[it] }
                    .thenBy { weekdayCounts[it] }
                    .thenByDescending { it }
            )?.let { it + 1 }

        val nightOwlShare = if (totalScopedMs > 0L) nightOwlMs.toDouble() / totalScopedMs.toDouble() else null
        val morningShare = if (totalScopedMs > 0L) morningMs.toDouble() / totalScopedMs.toDouble() else null

        // Rediscovery tracks:
        // - Candidate favorites are selected from the full media/duration-filtered archive.
        // - Last played timestamp is computed from ALL plays of matching media types (including short plays)
        //   so a recent brief play correctly disqualifies a track from being marked unplayed for >= gapDays.
        val safeGapDays = rediscoveryGapDays.coerceAtLeast(1)
        val safeMinRediscoveryPlays = minPlaysForRediscovery.coerceAtLeast(1)
        val archiveLatest = scope.archiveLatestEpochMs
        val rediscoveryTracks = if (archiveLatest == null) {
            emptyList()
        } else {
            val fullArchiveFilter = baseFilter.withoutPeriod()
            val archiveFiltered = filterRecords(records, fullArchiveFilter)
            val fullArchiveMediaAllDurationsFilter = baseFilter.withoutPeriod().copy(minMsPlayed = 0L)
            val lastPlayedAcrossAllDurations = HashMap<String, Long>()
            for (r in filterRecords(records, fullArchiveMediaAllDurationsFilter)) {
                val key = r.stableItemKey
                val prev = lastPlayedAcrossAllDurations[key]
                if (prev == null || r.playedAtEpochMs > prev) {
                    lastPlayedAcrossAllDurations[key] = r.playedAtEpochMs
                }
            }

            val latestDate = Instant.ofEpochMilli(archiveLatest).atZone(zoneId).toLocalDate()
            val cutoffEpochMs = Instant.ofEpochMilli(archiveLatest)
                .atZone(zoneId)
                .minusDays(safeGapDays.toLong())
                .toInstant()
                .toEpochMilli()

            archiveFiltered.groupBy { it.stableItemKey }
                .mapNotNull { (key, group) ->
                    if (group.size < safeMinRediscoveryPlays) return@mapNotNull null
                    val lastPlayed = lastPlayedAcrossAllDurations[key] ?: group.maxOf { it.playedAtEpochMs }
                    if (lastPlayed > cutoffEpochMs) return@mapNotNull null
                    val lastDate = Instant.ofEpochMilli(lastPlayed).atZone(zoneId).toLocalDate()
                    val daysSince = ChronoUnit.DAYS.between(lastDate, latestDate).toInt().coerceAtLeast(safeGapDays)
                    val sample = group.first()
                    val uri = group.firstNotNullOfOrNull {
                        AnalyticsKeyCodec.normalizeUri(it.spotifyTrackUri)
                            ?: AnalyticsKeyCodec.normalizeUri(it.spotifyEpisodeUri)
                            ?: AnalyticsKeyCodec.normalizeUri(it.audiobookUri)
                    }
                    RediscoveryItem(
                        key = key,
                        title = sample.displayTitle,
                        subtitle = sample.displayCreator,
                        spotifyUri = uri,
                        playCount = group.size,
                        totalMsPlayed = group.sumOf { it.msPlayed },
                        lastPlayedEpochMs = lastPlayed,
                        daysSinceLastPlay = daysSince
                    )
                }
                .sortedWith(
                    compareByDescending<RediscoveryItem> { it.totalMsPlayed }
                        .thenByDescending { it.playCount }
                        .thenBy { it.title.lowercase(Locale.ROOT) }
                        .thenBy { it.key }
                )
                .take(rediscoveryLimit.coerceAtLeast(1))
        }

        // Low-skip favorites: evaluated within selected period and media filters WITHOUT minMsPlayed
        // so short skips are counted accurately, using ONLY known skip flags (`skipped != null`).
        val safeMinLowSkip = minPlaysForLowSkip.coerceAtLeast(1)
        val lowSkipFilter = scope.effectiveFilter.copy(minMsPlayed = 0L)
        val lowSkipScoped = filterRecords(records, lowSkipFilter)
        val lowSkipFavorites = lowSkipScoped.groupBy { it.stableItemKey }
            .mapNotNull { (key, group) ->
                var knownSkips = 0
                var skips = 0
                for (r in group) {
                    if (r.skipped != null) {
                        knownSkips++
                        if (r.skipped) skips++
                    }
                }
                if (knownSkips < safeMinLowSkip) return@mapNotNull null
                val sample = group.first()
                val uri = group.firstNotNullOfOrNull {
                    AnalyticsKeyCodec.normalizeUri(it.spotifyTrackUri)
                        ?: AnalyticsKeyCodec.normalizeUri(it.spotifyEpisodeUri)
                        ?: AnalyticsKeyCodec.normalizeUri(it.audiobookUri)
                }
                LowSkipFavoriteItem(
                    key = key,
                    title = sample.displayTitle,
                    subtitle = sample.displayCreator,
                    spotifyUri = uri,
                    playCount = group.size,
                    knownSkipCount = knownSkips,
                    skipCount = skips,
                    totalMsPlayed = group.sumOf { it.msPlayed }
                )
            }
            .sortedWith(
                compareBy<LowSkipFavoriteItem> { it.skipRate }
                    .thenByDescending { it.totalMsPlayed }
                    .thenByDescending { it.playCount }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
                    .thenBy { it.key }
            )
            .take(lowSkipLimit.coerceAtLeast(1))

        return ListeningInsightsReport(
            periodSelection = scope.effectiveSelection,
            effectiveFilter = scope.effectiveFilter,
            archiveLatestEpochMs = archiveLatest,
            hourlyBuckets = hourlyBuckets,
            peakHour = peakHour,
            nightOwlShare = nightOwlShare,
            morningShare = morningShare,
            weekdayHourMatrix = weekdayHourMatrix,
            peakWeekdayIso = peakWeekdayIso,
            maxHeatmapCellMsPlayed = maxCellMs,
            rediscoveryGapDays = safeGapDays,
            rediscoveryTracks = rediscoveryTracks,
            minPlaysForLowSkip = safeMinLowSkip,
            lowSkipFavorites = lowSkipFavorites
        )
    }
}
