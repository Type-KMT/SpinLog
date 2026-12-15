package io.github.typekmt.spinlog.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord

/**
 * Room entity for sanitized Spotify playback history.
 * Privacy contract: `ip_addr` is intentionally absent and must never be added.
 */
@Entity(
    tableName = "playback_records",
    indices = [
        Index(value = ["playedAtEpochMs"]),
        Index(value = ["mediaType"]),
        Index(value = ["artistName"]),
        Index(value = ["spotifyTrackUri"])
    ]
)
data class PlaybackRecordEntity(
    @PrimaryKey
    val recordHash: String,
    val playedAtEpochMs: Long,
    val msPlayed: Long,
    val mediaType: String,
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
    val deviceFamily: String,
    val connCountry: String?,
    val reasonStart: String?,
    val reasonEnd: String?,
    val shuffle: Boolean?,
    val skipped: Boolean?,
    val offline: Boolean?,
    val incognitoMode: Boolean?
)

@Entity(tableName = "import_batches")
data class ImportBatchEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val importedAtEpochMs: Long,
    val sourceDisplayName: String,
    val filesProcessed: Int,
    val validRecordCount: Int,
    val insertedCount: Int,
    val duplicateSkippedCount: Int,
    val invalidRecordCount: Int
)

fun NormalizedPlaybackRecord.toEntity(): PlaybackRecordEntity = PlaybackRecordEntity(
    recordHash = recordHash,
    playedAtEpochMs = playedAtEpochMs,
    msPlayed = msPlayed,
    mediaType = mediaType.name,
    trackName = trackName,
    artistName = artistName,
    albumName = albumName,
    spotifyTrackUri = spotifyTrackUri,
    episodeName = episodeName,
    showName = showName,
    spotifyEpisodeUri = spotifyEpisodeUri,
    audiobookTitle = audiobookTitle,
    audiobookChapterTitle = audiobookChapterTitle,
    audiobookUri = audiobookUri,
    platformRaw = platformRaw,
    deviceFamily = deviceFamily.name,
    connCountry = connCountry,
    reasonStart = reasonStart,
    reasonEnd = reasonEnd,
    shuffle = shuffle,
    skipped = skipped,
    offline = offline,
    incognitoMode = incognitoMode
)

fun PlaybackRecordEntity.toDomain(): NormalizedPlaybackRecord = NormalizedPlaybackRecord(
    recordHash = recordHash,
    playedAtEpochMs = playedAtEpochMs,
    msPlayed = msPlayed,
    mediaType = runCatching { MediaType.valueOf(mediaType) }.getOrDefault(MediaType.UNKNOWN),
    trackName = trackName,
    artistName = artistName,
    albumName = albumName,
    spotifyTrackUri = spotifyTrackUri,
    episodeName = episodeName,
    showName = showName,
    spotifyEpisodeUri = spotifyEpisodeUri,
    audiobookTitle = audiobookTitle,
    audiobookChapterTitle = audiobookChapterTitle,
    audiobookUri = audiobookUri,
    platformRaw = platformRaw,
    deviceFamily = runCatching { DeviceFamily.valueOf(deviceFamily) }.getOrDefault(DeviceFamily.OTHER),
    connCountry = connCountry,
    reasonStart = reasonStart,
    reasonEnd = reasonEnd,
    shuffle = shuffle,
    skipped = skipped,
    offline = offline,
    incognitoMode = incognitoMode
)
