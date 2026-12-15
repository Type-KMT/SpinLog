package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.MonthlyBucket
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.SummaryStats
import java.time.Instant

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

    fun computeSummary(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter()
    ): SummaryStats {
        val filtered = filterRecords(records, filter)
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

    fun topTracks(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter(),
        limit: Int = 20,
        sortByTime: Boolean = true
    ): List<RankedItem> {
        val filtered = filterRecords(records, filter)
        return filtered.groupBy { it.stableItemKey }
            .map { (key, group) ->
                val sample = group.first()
                RankedItem(
                    key = key,
                    title = sample.displayTitle,
                    subtitle = sample.displayCreator,
                    spotifyUri = sample.spotifyTrackUri ?: sample.spotifyEpisodeUri,
                    playCount = group.size,
                    totalMsPlayed = group.sumOf { it.msPlayed }
                )
            }
            .sortedWith(
                if (sortByTime) {
                    compareByDescending<RankedItem> { it.totalMsPlayed }.thenByDescending { it.playCount }
                } else {
                    compareByDescending<RankedItem> { it.playCount }.thenByDescending { it.totalMsPlayed }
                }
            )
            .take(limit)
    }

    fun topArtists(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter(),
        limit: Int = 20,
        sortByTime: Boolean = true
    ): List<RankedItem> {
        val filtered = filterRecords(records, filter)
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
            .sortedWith(
                if (sortByTime) {
                    compareByDescending<RankedItem> { it.totalMsPlayed }.thenByDescending { it.playCount }
                } else {
                    compareByDescending<RankedItem> { it.playCount }.thenByDescending { it.totalMsPlayed }
                }
            )
            .take(limit)
    }

    fun monthlyTrends(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter = AnalyticsFilter()
    ): List<MonthlyBucket> {
        val filtered = filterRecords(records, filter)
        return filtered.groupBy { r ->
            val zdt = Instant.ofEpochMilli(r.playedAtEpochMs).atZone(filter.zoneId)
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
}
