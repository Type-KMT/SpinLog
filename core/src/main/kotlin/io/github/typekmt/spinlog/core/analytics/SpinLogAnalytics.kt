package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DashboardReport
import io.github.typekmt.spinlog.core.model.DeviceBreakdownItem
import io.github.typekmt.spinlog.core.model.DeviceFamily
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

    fun resolvePeriodBounds(
        selection: PeriodSelection,
        latestEpochMs: Long?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Pair<Long?, Long?> {
        return when (selection) {
            PeriodSelection.AllTime -> null to null
            PeriodSelection.Last30Days -> {
                val end = latestEpochMs ?: return null to null
                val start = Instant.ofEpochMilli(end).atZone(zoneId).minusDays(30).toInstant().toEpochMilli()
                start to end
            }
            PeriodSelection.Last90Days -> {
                val end = latestEpochMs ?: return null to null
                val start = Instant.ofEpochMilli(end).atZone(zoneId).minusDays(90).toInstant().toEpochMilli()
                start to end
            }
            PeriodSelection.Last365Days -> {
                val end = latestEpochMs ?: return null to null
                val start = Instant.ofEpochMilli(end).atZone(zoneId).minusYears(1).toInstant().toEpochMilli()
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

    fun computeDashboard(
        records: List<NormalizedPlaybackRecord>,
        baseFilter: AnalyticsFilter = AnalyticsFilter(),
        periodSelection: PeriodSelection = PeriodSelection.AllTime,
        sortByTime: Boolean = true,
        rankingLimit: Int = 50
    ): DashboardReport {
        val unboundedFilter = baseFilter.copy(startEpochMs = null, endEpochMs = null)
        val mediaFiltered = filterRecords(records, unboundedFilter)
        val years = availableYears(mediaFiltered, baseFilter.zoneId)
        val latestInScope = mediaFiltered.maxOfOrNull { it.playedAtEpochMs }

        val effectiveSelection = when (periodSelection) {
            is PeriodSelection.SpecificYear ->
                if (periodSelection.year in years) periodSelection else PeriodSelection.AllTime
            else -> periodSelection
        }

        val (startMs, endMs) = resolvePeriodBounds(effectiveSelection, latestInScope, baseFilter.zoneId)
        val effectiveFilter = unboundedFilter.copy(startEpochMs = startMs, endEpochMs = endMs)
        val scoped = if (startMs == null && endMs == null) {
            mediaFiltered
        } else {
            mediaFiltered.filter { r ->
                (startMs == null || r.playedAtEpochMs >= startMs) &&
                    (endMs == null || r.playedAtEpochMs <= endMs)
            }
        }

        return DashboardReport(
            periodSelection = effectiveSelection,
            effectiveFilter = effectiveFilter,
            availableYears = years,
            summary = computeSummaryFromFiltered(scoped),
            yearlyTrends = yearlyTrendsFromFiltered(scoped, effectiveFilter.zoneId),
            monthlyTrends = monthlyTrendsFromFiltered(scoped, effectiveFilter.zoneId),
            topTracks = topTracksFromFiltered(scoped, rankingLimit, sortByTime),
            topArtists = topArtistsFromFiltered(scoped, rankingLimit, sortByTime),
            topAlbums = topAlbumsFromFiltered(scoped, rankingLimit, sortByTime),
            deviceBreakdown = deviceBreakdownFromFiltered(scoped)
        )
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
            creators.add(r.displayCreator)
            if (!r.albumName.isNullOrBlank()) {
                albums.add("${r.displayCreator}|${r.albumName}")
            }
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
                .thenBy { it.title.lowercase() }
                .thenBy { it.key }
        } else {
            compareByDescending<RankedItem> { it.playCount }
                .thenByDescending { it.totalMsPlayed }
                .thenBy { it.title.lowercase() }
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
                RankedItem(
                    key = key,
                    title = sample.displayTitle,
                    subtitle = sample.displayCreator,
                    spotifyUri = sample.spotifyTrackUri ?: sample.spotifyEpisodeUri ?: sample.audiobookUri,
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
        return filtered.groupBy { it.displayCreator }
            .map { (creator, group) ->
                val sampleUri = group.firstNotNullOfOrNull { it.spotifyTrackUri }
                RankedItem(
                    key = creator,
                    title = creator,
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
            .filter { !it.albumName.isNullOrBlank() }
            .groupBy { "${it.displayCreator.lowercase()}|${it.albumName!!.trim().lowercase()}" }
            .map { (key, group) ->
                val sample = group.first()
                val albumTitle = sample.albumName!!.trim()
                val sampleUri = group.firstNotNullOfOrNull { it.spotifyTrackUri }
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
