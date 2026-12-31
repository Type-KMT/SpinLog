package io.github.typekmt.spinlog.core.backup

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.parser.DeviceNormalizer
import io.github.typekmt.spinlog.core.parser.RecordHasher
import java.io.StringReader
import java.io.StringWriter

internal object BackupJson {
    fun writeRecord(row: NormalizedPlaybackRecord): ByteArray = encode {
        with(row) {
            beginArray().value(recordHash).value(playedAtEpochMs).value(msPlayed).value(mediaType.name)
            value(trackName).value(artistName).value(albumName).value(spotifyTrackUri)
            value(episodeName).value(showName).value(spotifyEpisodeUri)
            value(audiobookTitle).value(audiobookChapterTitle).value(audiobookUri).value(platformRaw)
            value(reasonStart).value(reasonEnd).value(shuffle).value(skipped).value(offline).value(incognitoMode)
            endArray()
        }
    }

    fun readRecord(bytes: ByteArray, size: Int): NormalizedPlaybackRecord = decode(bytes, size) {
        beginArray()
        val hash = str()
        val at = integer()
        val ms = integer()
        val media = MediaType.valueOf(str())
        val track = text()
        val artist = text()
        val album = text()
        val trackUri = text()
        val episode = text()
        val show = text()
        val episodeUri = text()
        val book = text()
        val chapter = text()
        val bookUri = text()
        val platform = str()
        val start = text()
        val end = text()
        val shuffle = flag()
        val skipped = flag()
        val offline = flag()
        val incognito = flag()
        endArray()
        NormalizedPlaybackRecord(
            hash, at, ms, media, track, artist, album, trackUri, episode, show, episodeUri,
            book, chapter, bookUri, platform, DeviceNormalizer.normalize(platform), null,
            start, end, shuffle, skipped, offline, incognito
        )
    }

    fun validateRecord(row: NormalizedPlaybackRecord, previous: String?) = with(row) {
        require(msPlayed in 0L..86_400_000L && (previous == null || recordHash > previous))
        require(platformRaw == platformRaw.trim() && deviceFamily == DeviceNormalizer.normalize(platformRaw))
        for (s in arrayOf(trackName, artistName, albumName, spotifyTrackUri, episodeName, showName, spotifyEpisodeUri,
            audiobookTitle, audiobookChapterTitle, audiobookUri, platformRaw, reasonStart, reasonEnd)) {
            if (s != null) {
                require(s.length <= 4_096)
                // JSON escape sequences can otherwise introduce a lone UTF-16 surrogate on read.
                var i = 0
                while (i < s.length) {
                    val ch = s[i++]
                    require(!ch.isLowSurrogate())
                    if (ch.isHighSurrogate()) require(i < s.length && s[i++].isLowSurrogate())
                }
            }
        }
        val expected = when {
            !trackName.isNullOrBlank() || !spotifyTrackUri.isNullOrBlank() ->
                if (mediaType == MediaType.VIDEO_TRACK) MediaType.VIDEO_TRACK else MediaType.TRACK
            !episodeName.isNullOrBlank() || !spotifyEpisodeUri.isNullOrBlank() -> MediaType.PODCAST
            !audiobookTitle.isNullOrBlank() || !audiobookUri.isNullOrBlank() -> MediaType.AUDIOBOOK
            else -> MediaType.UNKNOWN
        }
        require(mediaType == expected)
        fun hash(platform: String?) = RecordHasher.computeHash(
            playedAtEpochMs, msPlayed, mediaType, spotifyTrackUri ?: spotifyEpisodeUri ?: audiobookUri,
            artistName ?: showName ?: audiobookTitle, trackName ?: episodeName ?: audiobookChapterTitle,
            albumName, platform
        )
        require(recordHash == hash(platformRaw) || (platformRaw.isEmpty() && recordHash == hash(null)))
    }

    fun writeImports(imports: List<BackupImport>): ByteArray = encode {
        beginArray()
        for (batch in imports) with(batch) {
            beginArray().value(id).value(importedAtEpochMs).value(files.toLong()).value(valid.toLong())
            value(inserted.toLong()).value(duplicates.toLong()).value(invalid.toLong()).endArray()
        }
        endArray()
    }

    fun readImports(bytes: ByteArray): List<BackupImport> = decode(bytes) {
        buildList {
            beginArray()
            while (hasNext()) {
                require(size < MAX_IMPORTS)
                beginArray()
                add(BackupImport(integer(), integer(), readInt(), readInt(), readInt(), readInt(), readInt()))
                endArray()
            }
            endArray()
        }
    }

    fun writeFilters(filters: BackupFilters): ByteArray = encode {
        with(filters) {
            beginArray().value(over30s).value(podcasts).value(videos).value(audiobooks).value(sort.name).endArray()
        }
    }

    fun readFilters(bytes: ByteArray): BackupFilters = decode(bytes) {
        beginArray()
        BackupFilters(nextBoolean(), nextBoolean(), nextBoolean(), nextBoolean(), RankingSortMetric.valueOf(str()))
            .also { endArray() }
    }

    fun validateImports(imports: List<BackupImport>, rows: Int) {
        require(imports.size <= MAX_IMPORTS)
        val ids = HashSet<Long>()
        for (batch in imports) with(batch) {
            require(id > 0 && ids.add(id) && importedAtEpochMs >= 0 && files > 0)
            require(inserted >= 0 && duplicates >= 0 && invalid >= 0 && valid.toLong() == inserted.toLong() + duplicates)
        }
        require(imports.sumOf { it.inserted.toLong() } == rows.toLong())
    }

    private fun encode(write: JsonWriter.() -> Unit): ByteArray = StringWriter().let { out ->
        JsonWriter(out).use { it.write() }
        out.toString().encodeToByteArray(throwOnInvalidSequence = true)
    }

    private fun <T> decode(bytes: ByteArray, size: Int = bytes.size, read: JsonReader.() -> T): T =
        JsonReader(StringReader(bytes.decodeToString(endIndex = size, throwOnInvalidSequence = true))).use { json ->
            json.strictness = Strictness.STRICT
            json.read().also { require(json.peek() == JsonToken.END_DOCUMENT) }
        }

    private fun JsonReader.str(): String {
        require(peek() == JsonToken.STRING)
        return nextString()
    }

    private fun JsonReader.integer(): Long {
        require(peek() == JsonToken.NUMBER)
        return nextString().toLong()
    }

    private fun JsonReader.readInt(): Int = Math.toIntExact(integer())
    private fun JsonReader.text() = if (peek() == JsonToken.NULL) { nextNull(); null } else str()
    private fun JsonReader.flag() = if (peek() == JsonToken.NULL) { nextNull(); null } else nextBoolean()

    private const val MAX_IMPORTS = 5_000
}
