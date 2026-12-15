package io.github.typekmt.spinlog.core.parser

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.github.typekmt.spinlog.core.model.ImportParseSummary
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.zip.ZipInputStream

/**
 * Streaming parser for Spotify Extended Streaming History `.zip` archives and `.json` files.
 * Discards `ip_addr` and other personal/unused fields on the fly without retaining them in memory.
 */
class SpotifyHistoryParser {

    fun parseZipStream(
        inputStream: InputStream,
        batchSize: Int = 1_000,
        onBatch: (List<NormalizedPlaybackRecord>) -> Unit
    ): ImportParseSummary {
        var filesProcessed = 0
        var validCount = 0
        var invalidCount = 0
        var skippedNonHistory = 0

        val buffer = ArrayList<NormalizedPlaybackRecord>(batchSize)
        fun emitRecord(record: NormalizedPlaybackRecord) {
            buffer.add(record)
            validCount++
            if (buffer.size >= batchSize) {
                onBatch(ArrayList(buffer))
                buffer.clear()
            }
        }

        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val fileName = entry.name.substringAfterLast('/')
                    if (isHistoryJsonFileName(fileName)) {
                        filesProcessed++
                        val isVideo = fileName.contains("Video", ignoreCase = true)
                        val entryInvalid = parseJsonArray(
                            inputStream = NonClosingInputStream(zis),
                            isVideoFile = isVideo,
                            onRecord = ::emitRecord
                        )
                        invalidCount += entryInvalid
                    } else {
                        skippedNonHistory++
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        if (buffer.isNotEmpty()) {
            onBatch(ArrayList(buffer))
            buffer.clear()
        }

        return ImportParseSummary(
            filesProcessed = filesProcessed,
            validRecordCount = validCount,
            invalidRecordCount = invalidCount,
            skippedNonHistoryEntries = skippedNonHistory
        )
    }

    fun parseJsonStream(
        inputStream: InputStream,
        fileNameHint: String = "Streaming_History_Audio.json",
        batchSize: Int = 1_000,
        onBatch: (List<NormalizedPlaybackRecord>) -> Unit
    ): ImportParseSummary {
        val isVideo = fileNameHint.contains("Video", ignoreCase = true)
        var validCount = 0
        val buffer = ArrayList<NormalizedPlaybackRecord>(batchSize)

        val invalidCount = parseJsonArray(
            inputStream = inputStream,
            isVideoFile = isVideo,
            onRecord = { record ->
                buffer.add(record)
                validCount++
                if (buffer.size >= batchSize) {
                    onBatch(ArrayList(buffer))
                    buffer.clear()
                }
            }
        )

        if (buffer.isNotEmpty()) {
            onBatch(ArrayList(buffer))
            buffer.clear()
        }

        return ImportParseSummary(
            filesProcessed = 1,
            validRecordCount = validCount,
            invalidRecordCount = invalidCount,
            skippedNonHistoryEntries = 0
        )
    }

    internal fun isHistoryJsonFileName(fileName: String): Boolean {
        if (!fileName.endsWith(".json", ignoreCase = true)) return false
        if (fileName.startsWith("._")) return false
        return fileName.startsWith("Streaming_History_Audio", ignoreCase = true) ||
            fileName.startsWith("Streaming_History_Video", ignoreCase = true) ||
            fileName.startsWith("endsong", ignoreCase = true)
    }

    private fun parseJsonArray(
        inputStream: InputStream,
        isVideoFile: Boolean,
        onRecord: (NormalizedPlaybackRecord) -> Unit
    ): Int {
        var invalidCount = 0
        val reader = JsonReader(InputStreamReader(inputStream, StandardCharsets.UTF_8))
        if (reader.peek() != JsonToken.BEGIN_ARRAY) {
            return 1
        }
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue()
                invalidCount++
                continue
            }
            val parsed = parseSingleObject(reader, isVideoFile)
            if (parsed != null) {
                onRecord(parsed)
            } else {
                invalidCount++
            }
        }
        reader.endArray()
        return invalidCount
    }

    private fun parseSingleObject(
        reader: JsonReader,
        isVideoFile: Boolean
    ): NormalizedPlaybackRecord? {
        var tsRaw: String? = null
        var platformRaw: String? = null
        var msPlayed: Long? = null
        var connCountry: String? = null
        var trackName: String? = null
        var artistName: String? = null
        var albumName: String? = null
        var spotifyTrackUri: String? = null
        var episodeName: String? = null
        var showName: String? = null
        var spotifyEpisodeUri: String? = null
        var audiobookTitle: String? = null
        var audiobookUri: String? = null
        var audiobookChapterTitle: String? = null
        var reasonStart: String? = null
        var reasonEnd: String? = null
        var shuffle: Boolean? = null
        var skipped: Boolean? = null
        var offline: Boolean? = null
        var incognitoMode: Boolean? = null

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "ts" -> tsRaw = nextNullableString(reader)
                "platform" -> platformRaw = nextNullableString(reader)
                "ms_played" -> msPlayed = nextNullableLong(reader)
                "conn_country" -> connCountry = nextNullableString(reader)
                // Privacy contract: discard IP address and user identifiers immediately
                "ip_addr", "ip_addr_decrypted", "username", "user_agent_decrypted" -> reader.skipValue()
                "master_metadata_track_name" -> trackName = nextNullableString(reader)
                "master_metadata_album_artist_name" -> artistName = nextNullableString(reader)
                "master_metadata_album_album_name" -> albumName = nextNullableString(reader)
                "spotify_track_uri" -> spotifyTrackUri = nextNullableString(reader)
                "episode_name" -> episodeName = nextNullableString(reader)
                "episode_show_name" -> showName = nextNullableString(reader)
                "spotify_episode_uri" -> spotifyEpisodeUri = nextNullableString(reader)
                "audiobook_title" -> audiobookTitle = nextNullableString(reader)
                "audiobook_uri" -> audiobookUri = nextNullableString(reader)
                "audiobook_chapter_title" -> audiobookChapterTitle = nextNullableString(reader)
                "reason_start" -> reasonStart = nextNullableString(reader)
                "reason_end" -> reasonEnd = nextNullableString(reader)
                "shuffle" -> shuffle = nextNullableBoolean(reader)
                "skipped" -> skipped = nextNullableBoolean(reader)
                "offline" -> offline = nextNullableBoolean(reader)
                "incognito_mode" -> incognitoMode = nextNullableBoolean(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        val validTs = tsRaw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val epochMs = try {
            Instant.parse(validTs).toEpochMilli()
        } catch (_: Exception) {
            return null
        }

        val validMsPlayed = msPlayed?.takeIf { it in 0L..MAX_REASONABLE_MS_PLAYED } ?: return null
        val normalizedPlatform = platformRaw?.trim().orEmpty()

        val mediaType = when {
            !trackName.isNullOrBlank() || !spotifyTrackUri.isNullOrBlank() ->
                if (isVideoFile) MediaType.VIDEO_TRACK else MediaType.TRACK
            !episodeName.isNullOrBlank() || !spotifyEpisodeUri.isNullOrBlank() ->
                MediaType.PODCAST
            !audiobookTitle.isNullOrBlank() || !audiobookUri.isNullOrBlank() ->
                MediaType.AUDIOBOOK
            else -> MediaType.UNKNOWN
        }

        val primaryUri = spotifyTrackUri ?: spotifyEpisodeUri ?: audiobookUri
        val recordHash = RecordHasher.computeHash(
            tsRaw = validTs,
            msPlayed = validMsPlayed,
            mediaType = mediaType,
            primaryUri = primaryUri,
            fallbackCreator = artistName ?: showName ?: audiobookTitle,
            fallbackTitle = trackName ?: episodeName ?: audiobookChapterTitle,
            fallbackAlbum = albumName,
            platformRaw = normalizedPlatform,
            isVideoFile = isVideoFile
        )

        return NormalizedPlaybackRecord(
            recordHash = recordHash,
            playedAtEpochMs = epochMs,
            msPlayed = validMsPlayed,
            mediaType = mediaType,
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
            platformRaw = normalizedPlatform,
            deviceFamily = DeviceNormalizer.normalize(normalizedPlatform),
            connCountry = connCountry,
            reasonStart = reasonStart,
            reasonEnd = reasonEnd,
            shuffle = shuffle,
            skipped = skipped,
            offline = offline,
            incognitoMode = incognitoMode
        )
    }

    private fun nextNullableString(reader: JsonReader): String? {
        return if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            null
        } else {
            reader.nextString()
        }
    }

    private fun nextNullableLong(reader: JsonReader): Long? {
        return when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                null
            }
            JsonToken.NUMBER -> {
                try {
                    reader.nextLong()
                } catch (_: NumberFormatException) {
                    reader.nextDouble().toLong()
                }
            }
            else -> {
                reader.skipValue()
                null
            }
        }
    }

    private fun nextNullableBoolean(reader: JsonReader): Boolean? {
        return when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                null
            }
            JsonToken.BOOLEAN -> reader.nextBoolean()
            else -> {
                reader.skipValue()
                null
            }
        }
    }

    private class NonClosingInputStream(private val delegate: InputStream) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun close() {
            // Do not close underlying ZipInputStream between entries
        }
    }

    companion object {
        // Guard against corrupted durations (> 24 hours for a single playback event)
        private const val MAX_REASONABLE_MS_PLAYED = 86_400_000L
    }
}
