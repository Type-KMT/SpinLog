package io.github.typekmt.spinlog.core.model

import java.time.ZoneId
import java.time.LocalDate
import java.util.Locale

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
 * Unambiguous, collision-free analytics key encoder.
 * Normalization policy for analytics identity (distinct from DB `recordHash` in `RecordHasher`):
 * - Valid non-blank URIs are trimmed and preferred verbatim as item identity.
 * - Fallback metadata fields (creator, title, album) are trimmed and lowercased with `Locale.ROOT`.
 * - Each field is encoded with an explicit null/string type tag and character length (`N` vs `S:<len>:<val>`)
 *   so delimiter characters (e.g. `|`, `;`, `:`) can never cause cross-field collisions.
 */
internal object AnalyticsKeyCodec {
    fun normalizeText(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)

    fun normalizeUri(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }

    fun encodeField(value: String?): String =
        if (value == null) "N" else "S:${value.length}:$value"

    fun itemKey(record: NormalizedPlaybackRecord): String {
        val uri = normalizeUri(record.spotifyTrackUri)
            ?: normalizeUri(record.spotifyEpisodeUri)
            ?: normalizeUri(record.audiobookUri)
        if (uri != null) {
            return "U:${uri.length}:$uri"
        }
        return "M;mt:${encodeField(record.mediaType.name)}" +
            ";cr:${encodeField(normalizeText(record.displayCreator))}" +
            ";ti:${encodeField(normalizeText(record.displayTitle))}" +
            ";al:${encodeField(normalizeText(record.albumName))}"
    }

    fun creatorKey(record: NormalizedPlaybackRecord): String =
        "C:${encodeField(normalizeText(record.displayCreator))}"

    fun albumKey(record: NormalizedPlaybackRecord): String? {
        val normAlbum = normalizeText(record.albumName) ?: return null
        return "A;cr:${encodeField(normalizeText(record.displayCreator))};al:${encodeField(normAlbum)}"
    }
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
        get() = trackName?.trim()?.takeIf { it.isNotEmpty() }
            ?: episodeName?.trim()?.takeIf { it.isNotEmpty() }
            ?: audiobookChapterTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: audiobookTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Unknown"

    val displayCreator: String
        get() = artistName?.trim()?.takeIf { it.isNotEmpty() }
            ?: showName?.trim()?.takeIf { it.isNotEmpty() }
            ?: audiobookTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Unknown"

    val stableItemKey: String
        get() = AnalyticsKeyCodec.itemKey(this)

    val stableCreatorKey: String
        get() = AnalyticsKeyCodec.creatorKey(this)

    val stableAlbumKey: String?
        get() = AnalyticsKeyCodec.albumKey(this)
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
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val calendarRange: PeriodSelection.CustomRange? = null
) {
    fun withoutPeriod(): AnalyticsFilter = copy(startEpochMs = null, endEpochMs = null, calendarRange = null)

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
    data class CustomRange(val first: LocalDate, val last: LocalDate) : PeriodSelection {
        init {
            require(first.year in 1..9999 && last.year in 1..9999 && first <= last)
        }
    }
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

data class DeviceShareRow(
    val deviceFamily: DeviceFamily,
    val playCount: Int,
    val totalMsPlayed: Long,
    val timeShare: Double?
)

data class DashboardReport(
    val periodSelection: PeriodSelection,
    val effectiveFilter: AnalyticsFilter,
    val archiveEarliestEpochMs: Long?,
    val archiveLatestEpochMs: Long?,
    val availableYears: List<Int>,
    val summary: SummaryStats,
    val yearlyTrends: List<YearlyBucket>,
    val monthlyTrends: List<MonthlyBucket>,
    val topTracks: List<RankedItem>,
    val topArtists: List<RankedItem>,
    val topAlbums: List<RankedItem>,
    val deviceBreakdown: List<DeviceBreakdownItem>
)

/**
 * Privacy & external network policy.
 * Local-first defaults: offline-only mode is ON and external oEmbed artwork fetching is OFF.
 */
data class PrivacySettings(
    val offlineOnlyMode: Boolean = true,
    val oEmbedArtworkOptIn: Boolean = false
) {
    val canFetchExternalArtwork: Boolean
        get() = !offlineOnlyMode && oEmbedArtworkOptIn
}

sealed interface DeepDiveTarget {
    val displayTitle: String
    val displaySubtitle: String?

    data class Artist(
        val creatorKey: String,
        override val displayTitle: String
    ) : DeepDiveTarget {
        override val displaySubtitle: String? = null
    }

    data class Track(
        val itemKey: String,
        override val displayTitle: String,
        override val displaySubtitle: String?
    ) : DeepDiveTarget

    data class Album(
        val albumKey: String,
        override val displayTitle: String,
        override val displaySubtitle: String?
    ) : DeepDiveTarget
}

enum class SpotifyLinkScope {
    EXACT_TARGET,
    REPRESENTATIVE_TRACK
}

data class SpotifyLinkTarget(
    val uri: String,
    val scope: SpotifyLinkScope,
    val representativeTitle: String? = null
)

data class DeepDiveReport(
    val target: DeepDiveTarget,
    val periodSelection: PeriodSelection,
    val effectiveFilter: AnalyticsFilter,
    val summary: SummaryStats,
    val firstPlayedEpochMs: Long?,
    val lastPlayedEpochMs: Long?,
    val spotifyLinkTarget: SpotifyLinkTarget?,
    val yearlyTrends: List<YearlyBucket>,
    val monthlyTrends: List<MonthlyBucket>,
    val topTracks: List<RankedItem>,
    val topAlbums: List<RankedItem>,
    val deviceShares: List<DeviceShareRow>,
    val recentPlays: List<NormalizedPlaybackRecord>,
    val totalMatchingPlays: Int
) {
    val primarySpotifyUri: String?
        get() = spotifyLinkTarget?.uri
}

data class TimelineQuery(
    val searchText: String = "",
    val deviceFamily: DeviceFamily? = null,
    val onlySkipped: Boolean = false,
    val sortNewestFirst: Boolean = true
)

data class TimelinePage(
    val periodSelection: PeriodSelection,
    val effectiveFilter: AnalyticsFilter,
    val items: List<NormalizedPlaybackRecord>,
    val totalMatchedCount: Int,
    val limit: Int
) {
    val hasMore: Boolean
        get() = totalMatchedCount > items.size
}

data class HourlyBucket(
    val hour: Int,
    val playCount: Int,
    val totalMsPlayed: Long
) {
    val totalHours: Double
        get() = totalMsPlayed / 3_600_000.0
}

/**
 * Single cell in the 7x24 weekday-by-hour listening heatmap.
 * [dayOfWeekIso] follows ISO-8601 (1 = Monday .. 7 = Sunday); [hour] is 0..23.
 */
data class WeekdayHourCell(
    val dayOfWeekIso: Int,
    val hour: Int,
    val playCount: Int,
    val totalMsPlayed: Long
)

data class RediscoveryItem(
    val key: String,
    val title: String,
    val subtitle: String?,
    val spotifyUri: String?,
    val playCount: Int,
    val totalMsPlayed: Long,
    val lastPlayedEpochMs: Long,
    val daysSinceLastPlay: Int
) {
    val totalHours: Double
        get() = totalMsPlayed / 3_600_000.0
}

data class LowSkipFavoriteItem(
    val key: String,
    val title: String,
    val subtitle: String?,
    val spotifyUri: String?,
    val playCount: Int,
    val knownSkipCount: Int,
    val skipCount: Int,
    val totalMsPlayed: Long
) {
    val skipRate: Double
        get() = if (knownSkipCount > 0) skipCount.toDouble() / knownSkipCount.toDouble() else 1.0

    val totalHours: Double
        get() = totalMsPlayed / 3_600_000.0
}

data class ListeningInsightsReport(
    val periodSelection: PeriodSelection,
    val effectiveFilter: AnalyticsFilter,
    val archiveLatestEpochMs: Long?,
    val hourlyBuckets: List<HourlyBucket>,
    val peakHour: Int?,
    val nightOwlShare: Double?,
    val morningShare: Double?,
    val weekdayHourMatrix: List<WeekdayHourCell>,
    val peakWeekdayIso: Int?,
    val maxHeatmapCellMsPlayed: Long,
    val rediscoveryGapDays: Int,
    val rediscoveryTracks: List<RediscoveryItem>,
    val minPlaysForLowSkip: Int,
    val lowSkipFavorites: List<LowSkipFavoriteItem>
)
