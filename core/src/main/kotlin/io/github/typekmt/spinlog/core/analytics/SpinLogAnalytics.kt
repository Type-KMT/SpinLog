package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.AnalyticsKeyCodec
import io.github.typekmt.spinlog.core.model.DashboardReport
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceBreakdownItem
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

object SpinLogAnalytics {

    fun filterRecords(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter()
    ): List<NormalizedPlaybackRecord> {
        return records.filter { r ->
            if (r.msPlayed < filter.minMsPlayed) return@filter false
            if (filter.startEpochMs != null && r.playedAtEpochMs < filter.startEpochMs) return@filter false
            if (filter.endEpochMs != null && r.playedAtEpochMs > filter.endEpochMs) return@filter false
            when (r.mediaType) {
                MediaType.TRACK -> true
                MediaType.VIDEO_TRACK -> filter.includeVideoTracks
                MediaType.PODCAST -> filter.includePodcasts
                MediaType.AUDIOBOOK -> filter.includeAudiobooks
                MediaType.UNKNOWN -> false
            }
        }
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
        val scoped = scope.scopedRecords

        return DashboardReport(
            periodSelection = scope.effectiveSelection,
            effectiveFilter = scope.effectiveFilter,
            archiveEarliestEpochMs = scope.archiveEarliestEpochMs,
            archiveLatestEpochMs = scope.archiveLatestEpochMs,
            availableYears = scope.availableYears,
            summary = computeSummaryFromFiltered(scoped),
            yearlyTrends = yearlyTrendsFromFiltered(scoped, scope.effectiveFilter.zoneId),
            monthlyTrends = monthlyTrendsFromFiltered(scoped, scope.effectiveFilter.zoneId),
            topTracks = topTracksFromFiltered(scoped, rankingLimit, sortByTime),
            topArtists = topArtistsFromFiltered(scoped, rankingLimit, sortByTime),
            topAlbums = topAlbumsFromFiltered(scoped, rankingLimit, sortByTime),
            deviceBreakdown = deviceBreakdownFromFiltered(scoped)
        )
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
        val tokens = query.searchText
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .map { it.lowercase(Locale.ROOT) }

        val matched = scope.scopedRecords.filter { r ->
            if (query.deviceFamily != null && r.deviceFamily != query.deviceFamily) return@filter false
            if (query.onlySkipped && r.skipped != true) return@filter false
            if (tokens.isEmpty()) return@filter true

            val title = r.displayTitle.lowercase(Locale.ROOT)
            val creator = r.displayCreator.lowercase(Locale.ROOT)
            val album = r.albumName?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val platform = r.platformRaw.lowercase(Locale.ROOT)
            val deviceName = r.deviceFamily.name.lowercase(Locale.ROOT)

            tokens.all { token ->
                title.contains(token) ||
                    creator.contains(token) ||
                    album.contains(token) ||
                    platform.contains(token) ||
                    deviceName.contains(token)
            }
        }

        val comparator = if (query.sortNewestFirst) {
            compareByDescending<NormalizedPlaybackRecord> { it.playedAtEpochMs }
                .thenBy { it.recordHash }
        } else {
            compareBy<NormalizedPlaybackRecord> { it.playedAtEpochMs }
                .thenBy { it.recordHash }
        }

        val safeLimit = limit.coerceAtLeast(1)
        val sorted = matched.sortedWith(comparator)
        return TimelinePage(
            periodSelection = scope.effectiveSelection,
            effectiveFilter = scope.effectiveFilter,
            items = sorted.take(safeLimit),
            totalMatchedCount = sorted.size,
            limit = safeLimit
        )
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
        val effectiveFilter = baseFilter.copy(startEpochMs = startMs, endEpochMs = endMs)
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
            .sortedWith(
                compareByDescending<DeviceBreakdownItem> { it.totalMsPlayed }
                    .thenByDescending { it.playCount }
                    .thenBy { it.deviceFamily.name }
            )
    }
}
