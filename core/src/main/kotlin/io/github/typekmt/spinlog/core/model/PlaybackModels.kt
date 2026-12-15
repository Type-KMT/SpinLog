package io.github.typekmt.spinlog.core.model

import java.time.ZoneId

enum class MediaType {
    TRACK,
    VIDEO_TRACK,
    PODCAST,
    AUDIOBOOK,
    UNKNOWN
}

enum class DeviceFamily {
    ANDROID,
    IOS,
    PLAYSTATION,
    TV,
    WINDOWS,
    MAC,
    LINUX,
    WEB,
    OTHER
}

/**
 * Privacy-sanitized playback record parsed from Spotify Extended Streaming History.
 * Intentionally omits `ip_addr` and user identifiers so they are never persisted.
 */
data class NormalizedPlaybackRecord(
    val recordHash: String,
    val playedAtEpochMs: Long,
    val msPlayed: Long,
    val mediaType: MediaType,
    val trackName: String?,
    val artistName: String?,
    val albumName: String?,
    val spotifyTrackUri: String?,
    val episodeName: String?,
    val showName: String?,
    val spotifyEpisodeUri: String?,
    val audiobookTitle: String?,
    val audiobookChapterTitle: String?,
    val audiobookUri: String?,
    val platformRaw: String,
    val deviceFamily: DeviceFamily,
    val connCountry: String?,
    val reasonStart: String?,
    val reasonEnd: String?,
    val shuffle: Boolean?,
    val skipped: Boolean?,
    val offline: Boolean?,
    val incognitoMode: Boolean?
) {
    val displayTitle: String
        get() = trackName ?: episodeName ?: audiobookChapterTitle ?: audiobookTitle ?: "Unknown"

    val displayCreator: String
        get() = artistName ?: showName ?: audiobookTitle ?: "Unknown"

    val stableItemKey: String
        get() = spotifyTrackUri
            ?: spotifyEpisodeUri
            ?: audiobookUri
            ?: "${mediaType.name}|${displayCreator.lowercase()}|${displayTitle.lowercase()}|${(albumName ?: "").lowercase()}"
}

data class ImportParseSummary(
    val filesProcessed: Int,
    val validRecordCount: Int,
    val invalidRecordCount: Int,
    val skippedNonHistoryEntries: Int
)

data class AnalyticsFilter(
    val minMsPlayed: Long = DEFAULT_MIN_MS_PLAYED,
    val includePodcasts: Boolean = false,
    val includeVideoTracks: Boolean = true,
    val includeAudiobooks: Boolean = false,
    val startEpochMs: Long? = null,
    val endEpochMs: Long? = null,
    val zoneId: ZoneId = ZoneId.systemDefault()
) {
    companion object {
        const val DEFAULT_MIN_MS_PLAYED: Long = 30_000L
    }
}

sealed interface PeriodSelection {
    data object AllTime : PeriodSelection
    data object Last30Days : PeriodSelection
    data object Last90Days : PeriodSelection
    data object Last365Days : PeriodSelection
    data class SpecificYear(val year: Int) : PeriodSelection
}

enum class RankingCategory {
    TRACKS,
    ARTISTS,
    ALBUMS
}

enum class RankingSortMetric {
    BY_TIME,
    BY_PLAYS
}

data class SummaryStats(
    val totalPlays: Int,
    val totalMsPlayed: Long,
    val uniqueTitles: Int,
    val uniqueCreators: Int,
    val uniqueAlbums: Int,
    val skipCount: Int,
    val knownSkipCount: Int,
    val earliestEpochMs: Long?,
    val latestEpochMs: Long?
) {
    val totalHours: Double
        get() = totalMsPlayed / 3_600_000.0

    val skipRate: Double?
        get() = if (knownSkipCount > 0) skipCount.toDouble() / knownSkipCount.toDouble() else null
}

data class RankedItem(
    val key: String,
    val title: String,
    val subtitle: String?,
    val spotifyUri: String?,
    val playCount: Int,
    val totalMsPlayed: Long
) {
    val totalHours: Double
        get() = totalMsPlayed / 3_600_000.0
}

data class YearlyBucket(
    val year: Int,
    val playCount: Int,
    val totalMsPlayed: Long
) {
    val totalHours: Double
        get() = totalMsPlayed / 3_600_000.0
}

data class MonthlyBucket(
    val year: Int,
    val month: Int,
    val playCount: Int,
    val totalMsPlayed: Long
) {
    val totalHours: Double
        get() = totalMsPlayed / 3_600_000.0
}

data class DeviceBreakdownItem(
    val deviceFamily: DeviceFamily,
    val playCount: Int,
    val totalMsPlayed: Long
) {
    val totalHours: Double
        get() = totalMsPlayed / 3_600_000.0
}

data class DashboardReport(
    val periodSelection: PeriodSelection,
    val effectiveFilter: AnalyticsFilter,
    val availableYears: List<Int>,
    val summary: SummaryStats,
    val yearlyTrends: List<YearlyBucket>,
    val monthlyTrends: List<MonthlyBucket>,
    val topTracks: List<RankedItem>,
    val topArtists: List<RankedItem>,
    val topAlbums: List<RankedItem>,
    val deviceBreakdown: List<DeviceBreakdownItem>
)
