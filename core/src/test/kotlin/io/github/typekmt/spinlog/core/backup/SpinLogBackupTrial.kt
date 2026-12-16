package io.github.typekmt.spinlog.core.backup

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.parser.DeviceNormalizer
import io.github.typekmt.spinlog.core.parser.RecordHasher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext

/** Synthetic JVM trial only. This is neither a Spotify import nor a database restore. */
internal object SpinLogBackupTrial {
    const val MAX_JSON = 4 * 1024 * 1024
    const val MAX_ARCHIVE = MAX_JSON + 512
    private const val MAX_ROWS = 10_000
    private const val MAX_ALIASES = 5_000
    private const val MAX_BATCHES = 1_000
    private const val FORMAT = "spinlog-trial"
    private val token = Regex("[a-f0-9]{64}")

    data class Snapshot(
        val history: List<NormalizedPlaybackRecord>,
        val imports: List<Batch>,
        val filters: Filters,
        val aliases: List<Alias>
    )

    // The original archive filename may contain private information. No paths/filenames.
    data class Batch(
        val id: Long,
        val importedAtEpochMs: Long,
        val files: Int,
        val valid: Int,
        val inserted: Int,
        val duplicates: Int,
        val invalid: Int
    )

    // Network permissions and consent are not portable settings.
    data class Filters(
        val over30s: Boolean,
        val podcasts: Boolean,
        val videos: Boolean,
        val audiobooks: Boolean,
        val sort: RankingSortMetric
    )

    enum class Field { ARTIST, TRACK, ALBUM }
    data class Alias(val token: String, val field: Field, val value: String)

    suspend fun export(snapshot: Snapshot): ByteArray = checked {
        validate(snapshot)
        val out = object : ByteArrayOutputStream() {
            override fun write(b: Int) {
                require(count < MAX_JSON)
                super.write(b)
            }
            override fun write(b: ByteArray, off: Int, len: Int) {
                require(len <= MAX_JSON - count)
                super.write(b, off, len)
            }
        }
        JsonWriter(OutputStreamWriter(out, Charsets.UTF_8.newEncoder())).use { writer ->
            with(writer) {
                beginObject().name("format").value(FORMAT).name("version").value(1L)
                name("history").beginArray()
                for (row in snapshot.history) {
                    ensureActive()
                    with(row) {
                        beginArray().value(recordHash).value(playedAtEpochMs).value(msPlayed).value(mediaType.name)
                        value(trackName).value(artistName).value(albumName).value(spotifyTrackUri)
                        value(episodeName).value(showName).value(spotifyEpisodeUri)
                        value(audiobookTitle).value(audiobookChapterTitle).value(audiobookUri)
                        value(platformRaw).value(deviceFamily.name).value(connCountry)
                        value(reasonStart).value(reasonEnd)
                        value(shuffle).value(skipped).value(offline).value(incognitoMode).endArray()
                    }
                }
                endArray().name("imports").beginArray()
                for (batch in snapshot.imports) with(batch) {
                    ensureActive()
                    beginArray().value(id).value(importedAtEpochMs).value(files.toLong()).value(valid.toLong())
                    value(inserted.toLong()).value(duplicates.toLong()).value(invalid.toLong()).endArray()
                }
                endArray().name("filters")
                with(snapshot.filters) {
                    beginArray().value(over30s).value(podcasts).value(videos).value(audiobooks).value(sort.name).endArray()
                }
                name("aliases").beginArray()
                for (alias in snapshot.aliases) {
                    ensureActive()
                    beginArray().value(alias.token).value(alias.field.name).value(alias.value).endArray()
                }
                endArray().endObject()
            }
        }
        pack(out.toByteArray())
    }

    // No callbacks, filesystem extraction or partial writes. Nothing escapes before validation.
    suspend fun inspect(archive: ByteArray): Snapshot = checked {
        require(archive.size <= MAX_ARCHIVE)
        val payload = ZipInputStream(archive.inputStream()).use { zip ->
            val json = zip.stored("spinlog.json", MAX_JSON)
            val digest = zip.stored("sha256.txt", 64)
            require(sha256(json).contentEquals(digest))
            require(zip.nextEntry == null)
            json
        }
        // This trial accepts only the writer's deterministic STORED profile: compare the
        // entire envelope too (central directory, sizes, entry names, EOCD, no trailing bytes).
        require(pack(payload).contentEquals(archive))
        JsonReader(InputStreamReader(payload.inputStream(), Charsets.UTF_8.newDecoder())).use { reader ->
            with(reader) {
                strictness = Strictness.STRICT
                beginObject()
                require(nextName() == "format" && text() == FORMAT)
                require(nextName() == "version" && number() == 1L)
                val history = rows("history", MAX_ROWS) {
                    ensureActive()
                    NormalizedPlaybackRecord(
                        text(), number(), number(), MediaType.valueOf(text()),
                        nullableText(), nullableText(), nullableText(), nullableText(),
                        nullableText(), nullableText(), nullableText(),
                        nullableText(), nullableText(), nullableText(),
                        text(), DeviceFamily.valueOf(text()), nullableText(),
                        nullableText(), nullableText(), flag(), flag(), flag(), flag()
                    )
                }
                val imports = rows("imports", MAX_BATCHES) {
                    ensureActive()
                    Batch(number(), number(), count(), count(), count(), count(), count())
                }
                require(nextName() == "filters")
                beginArray()
                val filters = Filters(nextBoolean(), nextBoolean(), nextBoolean(), nextBoolean(), RankingSortMetric.valueOf(text()))
                endArray()
                val aliases = rows("aliases", MAX_ALIASES) {
                    ensureActive()
                    Alias(text(), Field.valueOf(text()), text())
                }
                endObject()
                require(peek() == JsonToken.END_DOCUMENT)
                Snapshot(history, imports, filters, aliases).also { validate(it) }
            }
        }
    }

    private fun CoroutineContext.validate(s: Snapshot) {
        require(s.history.size <= MAX_ROWS && s.imports.size <= MAX_BATCHES && s.aliases.size <= MAX_ALIASES)
        val hashes = HashSet<String>()
        for (r in s.history) with(r) {
            ensureActive()
            require(msPlayed in 0L..86_400_000L && hashes.add(recordHash))
            require(platformRaw == platformRaw.trim() && DeviceNormalizer.normalize(platformRaw) == deviceFamily)
            listOf(trackName, artistName, albumName, spotifyTrackUri, episodeName, showName, spotifyEpisodeUri,
                audiobookTitle, audiobookChapterTitle, audiobookUri, platformRaw, connCountry, reasonStart, reasonEnd)
                .filterNotNull().forEach { require(it.length <= 4096 && Charsets.UTF_8.newEncoder().canEncode(it)) }

            val expectedType = when {
                !trackName.isNullOrBlank() || !spotifyTrackUri.isNullOrBlank() ->
                    if (mediaType == MediaType.VIDEO_TRACK) MediaType.VIDEO_TRACK else MediaType.TRACK
                !episodeName.isNullOrBlank() || !spotifyEpisodeUri.isNullOrBlank() -> MediaType.PODCAST
                !audiobookTitle.isNullOrBlank() || !audiobookUri.isNullOrBlank() -> MediaType.AUDIOBOOK
                else -> MediaType.UNKNOWN
            }
            require(mediaType == expectedType)
            fun hash(platform: String?) = RecordHasher.computeHash(
                playedAtEpochMs, msPlayed, mediaType, spotifyTrackUri ?: spotifyEpisodeUri ?: audiobookUri,
                artistName ?: showName ?: audiobookTitle, trackName ?: episodeName ?: audiobookChapterTitle,
                albumName, platform
            )
            // The parser hashes a missing platform as null, but the stored value is "".
            require(recordHash == hash(platformRaw) || (platformRaw.isEmpty() && recordHash == hash(null)))
        }
        val ids = HashSet<Long>()
        for (batch in s.imports) with(batch) {
            ensureActive()
            require(id > 0 && ids.add(id) && importedAtEpochMs >= 0 && files > 0)
            require(inserted >= 0 && duplicates >= 0 && invalid >= 0)
            require(valid.toLong() == inserted.toLong() + duplicates)
        }
        require(s.imports.sumOf { it.inserted.toLong() } == s.history.size.toLong())
        val aliases = HashSet<Pair<String, Field>>()
        for (alias in s.aliases) {
            ensureActive()
            require(token.matches(alias.token) && aliases.add(alias.token to alias.field))
            require(alias.value.length in 1..200 && alias.value.isNotBlank() && alias.value == alias.value.trim())
            require(alias.value.none { it.isISOControl() || it in '\u2028'..'\u202E' || it in '\u2066'..'\u2069' })
            require(Charsets.UTF_8.newEncoder().canEncode(alias.value))
        }
    }

    private fun ZipInputStream.stored(name: String, limit: Int): ByteArray {
        val entry = requireNotNull(nextEntry)
        require(entry.name == name && entry.method == ZipEntry.STORED)
        require(entry.size in 1L..limit.toLong() && entry.compressedSize == entry.size)
        val bytes = readNBytes(entry.size.toInt())
        require(bytes.size.toLong() == entry.size && read() == -1)
        return bytes
    }

    private fun pack(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                val entry = ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    crc = CRC32().also { it.update(bytes) }.value
                    timeLocal = LocalDateTime.of(2000, 1, 1, 0, 0)
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
            put("spinlog.json", payload)
            put("sha256.txt", sha256(payload))
        }
        return out.toByteArray()
    }

    private fun sha256(value: ByteArray) = MessageDigest.getInstance("SHA-256").digest(value)
        .joinToString("") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII)

    private fun JsonReader.text(): String {
        require(peek() == JsonToken.STRING)
        return nextString()
    }

    private fun JsonReader.number(): Long {
        require(peek() == JsonToken.NUMBER)
        return nextString().toLong()
    }

    private fun JsonReader.count(): Int = Math.toIntExact(number())

    private fun JsonReader.nullableText(): String? =
        if (peek() == JsonToken.NULL) { nextNull(); null } else text()

    private fun JsonReader.flag(): Boolean? =
        if (peek() == JsonToken.NULL) { nextNull(); null } else nextBoolean()

    private fun <T> JsonReader.rows(key: String, limit: Int, row: () -> T): List<T> = buildList {
        require(nextName() == key)
        beginArray()
        while (hasNext()) {
            require(size < limit)
            beginArray()
            add(row())
            endArray()
        }
        endArray()
    }

    private suspend fun <T> checked(block: CoroutineContext.() -> T): T {
        try {
            val context = currentCoroutineContext()
            context.ensureActive()
            return context.block().also { context.ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No raw archive strings, enum tags or JSON parsing diagnostics in error output.
            throw IllegalArgumentException("Invalid SpinLog trial snapshot")
        }
    }
}
