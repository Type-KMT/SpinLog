package io.github.typekmt.spinlog.core.backup

import io.github.typekmt.spinlog.core.alias.AliasEntry
import io.github.typekmt.spinlog.core.alias.AliasField
import io.github.typekmt.spinlog.core.alias.AliasTarget
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.parser.RecordHasher
import io.github.typekmt.spinlog.core.parser.SpotifyHistoryParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class SpinLogBackupTest {
    @get:Rule val temp = TemporaryFolder()
    private val parent get() = temp.root.toPath()

    private suspend fun rejected(action: suspend () -> Unit) {
        try {
            action()
            fail("Unexpectedly accepted archive")
        } catch (e: BackupRejected) {
            assertEquals("Invalid SpinLog backup", e.message)
            assertNull(e.cause)
        }
        assertClean()
    }

    private fun assertClean() = assertEquals(0L, Files.list(parent).use { it.count() })

    private suspend fun rows(): List<NormalizedPlaybackRecord> {
        val records = mutableListOf<NormalizedPlaybackRecord>()
        val json = """
            [
              {"ts":"2024-02-29T12:31:00Z","ms_played":36000,"master_metadata_track_name":"試作🎵\n合成",
               "master_metadata_album_artist_name":"Test Artist","master_metadata_album_album_name":"試験譜",
               "platform":"android","spotify_track_uri":"spotify:track:synthetic","conn_country":"JP",
               "shuffle":false,"offline":true,"incognito_mode":true,"username":"SHOULD-NOT-BE-HERE"},
              {"ts":"2024-03-01T00:00:00Z","ms_played":0,"episode_name":"Test story","episode_show_name":"Test show"},
              {"ts":"2024-03-02T00:00:00Z","ms_played":2,"audiobook_title":"Test book","platform":""}
            ]
        """.trimIndent()
        SpotifyHistoryParser().parseJsonStream(json.byteInputStream()) { records.addAll(it) }
        assertEquals(3, records.size)
        return records.sortedBy { it.recordHash }
    }

    private suspend fun archive(): ByteArray {
        val rows = rows()
        val target = AliasTarget.from(rows.single { it.mediaType == MediaType.TRACK })!!
        val metadata = syntheticMetadata(rows.size).copy(aliases = listOf(AliasEntry(target.token, AliasField.TRACK, "合成曲")))
        return SpinLogBackup.prepareExport(parent, rows.asSequence(), metadata).use { stage ->
            assertEquals(rows.size, stage.rowCount)
            assertEquals(metadata, stage.metadata)
            ByteArrayOutputStream().also { stage.copyTo(it) }.toByteArray()
        }
    }

    private fun entries(bytes: ByteArray): LinkedHashMap<String, ByteArray> = ZipInputStream(bytes.inputStream()).use { zip ->
        linkedMapOf<String, ByteArray>().also { result ->
            while (true) {
                val e = zip.nextEntry ?: break
                result[e.name] = zip.readBytes()
            }
        }
    }

    private fun repack(entries: Map<String, ByteArray>, recompute: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        val checked = listOf("history.ndjson", "imports.json", "filters.json", "aliases.json")
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(if (name == "sha256.txt" && recompute) checked.joinToString("\n", postfix = "\n") {
                    MessageDigest.getInstance("SHA-256").digest(entries.getValue(it)).joinToString("") { n -> "%02x".format(n) }
                }.encodeToByteArray() else bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test fun roundTripPreservesHashesWithoutCountryOrIdentifiers() = runBlocking {
        val bytes = archive()
        val text = entries(bytes).getValue("history.ndjson").decodeToString()
        assertFalse(text.contains("\"JP\""))
        assertFalse(text.contains("SHOULD-NOT-BE-HERE"))
        assertFalse(entries(bytes).containsKey("sourceDisplayName"))
        SpinLogBackup.openVerified(parent, bytes.inputStream()).use { stage ->
            val recovered = mutableListOf<NormalizedPlaybackRecord>()
            stage.replayIntoStaging { recovered.add(it) }
            assertEquals(rows().map { it.copy(connCountry = null) }, recovered)
            assertEquals("合成曲", stage.metadata.aliases.single().value)
            assertArrayEquals(bytes, ByteArrayOutputStream().also { stage.copyTo(it) }.toByteArray())
        }
        assertClean()
    }

    @Test fun emptySnapshotRoundTrips() = runBlocking {
        SpinLogBackup.prepareExport(parent, emptySequence(), syntheticMetadata(0)).use {
            assertEquals(0, it.rowCount)
            it.replayIntoStaging { fail("Empty history produced a row") }
        }
        assertClean()
    }

    @Test fun privateStageUsesOwnerOnlyPermissionsAndCloses() = runBlocking {
        val bytes = archive()
        val stage = SpinLogBackup.openVerified(parent, bytes.inputStream())
        try {
            val directory = Files.list(parent).use { it.iterator().next() }
            val file = Files.list(directory).use { it.iterator().next() }
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        } finally {
            stage.close()
        }
        rejected { stage.copyTo(ByteArrayOutputStream()) }
    }

    @Test fun nonCanonicalStructureAndWrongVersionAreRejected() = runBlocking {
        val bytes = archive()
        rejected { SpinLogBackup.openVerified(parent, bytes.copyOf(bytes.size - 1).inputStream()).close() }
        rejected { SpinLogBackup.openVerified(parent, (bytes + 123).inputStream()).close() }
        val data = entries(bytes)
        for (changed in listOf(
            data - "history.ndjson",
            data + ("extra.json" to byteArrayOf()),
            data + ("version.txt" to "spinlog-backup-v2\n".encodeToByteArray()),
            data + ("../history.ndjson" to data.getValue("history.ndjson")) - "history.ndjson"
        )) rejected { SpinLogBackup.openVerified(parent, repack(changed, false).inputStream()).close() }
    }

    @Test fun centralCrcMismatchAndWrongDigestAreRejected() = runBlocking {
        val archive = archive()
        val c = archive.clone()
        val directory = c.indices.first {
            it <= c.size - 20 && c[it] == 0x50.toByte() && c[it + 1] == 0x4b.toByte() &&
                c[it + 2] == 0x01.toByte() && c[it + 3] == 0x02.toByte()
        }
        c[directory + 16] = (c[directory + 16].toInt() xor 1).toByte()
        rejected { SpinLogBackup.openVerified(parent, c.inputStream()).close() }
        val data = entries(archive) + ("sha256.txt" to "0".repeat(260).encodeToByteArray())
        rejected { SpinLogBackup.openVerified(parent, repack(data, false).inputStream()).close() }
    }

    @Test fun invalidAndOversizedLinesRejectedEvenWithValidChecksums() = runBlocking {
        val entries = entries(archive())
        val history = entries.getValue("history.ndjson")
        val text = history.decodeToString()
        for (replacement in listOf(
            ByteArray(SpinLogBackup.MAX_RECORD_BYTES + 1) { 'a'.code.toByte() } + '\n'.code.toByte(),
            history + 0xc0.toByte(),
            text.replaceFirst("]", ",\"extra\"]").encodeToByteArray(),
            text.dropLast(1).encodeToByteArray(),
            text.replace("Test Artist", "\\uD800").encodeToByteArray()
        )) {
            assertFalse(replacement.contentEquals(history))
            rejected {
                SpinLogBackup.openVerified(parent, repack(entries + ("history.ndjson" to replacement)).inputStream()).close()
            }
        }
    }

    @Test fun duplicateOrReorderedHashesAndBadImportCountsRejected() = runBlocking {
        val rows = rows()
        rejected { SpinLogBackup.prepareExport(parent, (rows + rows.last()).asSequence(), syntheticMetadata(4)).close() }
        rejected { SpinLogBackup.prepareExport(parent, rows.reversed().asSequence(), syntheticMetadata(3)).close() }
        rejected { SpinLogBackup.prepareExport(parent, rows.asSequence(), syntheticMetadata(2)).close() }
        val entries = entries(archive())
        val lines = entries.getValue("history.ndjson").decodeToString().trimEnd('\n').lines()
        val badHash = lines.first().replaceFirst(rows.first().recordHash, "0".repeat(64))
        for (order in listOf(lines + lines.last(), lines.reversed(), listOf(badHash) + lines.drop(1))) {
            val history = order.joinToString("\n", postfix = "\n").encodeToByteArray()
            rejected { SpinLogBackup.openVerified(parent, repack(entries + ("history.ndjson" to history)).inputStream()).close() }
        }
    }

    @Test fun excessMetadataAndDuplicateImportIdsAreRejected() = runBlocking {
        val entries = entries(archive())
        val changes = listOf(
            "filters.json" to "[true,false,true,false,\"BY_TIME\",true]",
            "imports.json" to "[[1,5,1,3,3,0,0],[1,5,1,0,0,0,0]]",
            "aliases.json" to "[\"spinlog-aliases-v1\",[[\"" + "0".repeat(64) + "\",\"ID\",\"合成\"]]]"
        )
        changes.forEach { (name, value) ->
            rejected { SpinLogBackup.openVerified(parent, repack(entries + (name to value.encodeToByteArray())).inputStream()).close() }
        }
    }

    @Test fun cancelledReplayAndFailedOutputDoNotPublishToSimulatedDestination() = runBlocking {
        val prior = listOf(syntheticRecord(-1))
        var live = prior
        val bytes = archive()
        val cancelDuringExport = sequence {
            yield(syntheticRecord(0))
            throw CancellationException("test")
        }
        try {
            SpinLogBackup.prepareExport(parent, cancelDuringExport, syntheticMetadata(2)).close()
            fail("Cancellation lost")
        } catch (_: CancellationException) {
            assertClean()
        }
        SpinLogBackup.openVerified(parent, bytes.inputStream()).use { stage ->
            val staged = mutableListOf<NormalizedPlaybackRecord>()
            try {
                stage.replayIntoStaging {
                    staged += it
                    if (staged.size == 2) throw CancellationException("test")
                }
                live = staged.toList()
                fail("Unexpected publish")
            } catch (_: CancellationException) {
                staged.clear()
            }
            assertEquals(prior, live)
            try {
                stage.copyTo(object : OutputStream() {
                    override fun write(b: Int) = throw IOException("private detail")
                })
                fail("Output failure lost")
            } catch (e: BackupRejected) {
                assertNull(e.cause)
            }
            assertEquals(prior, live)
        }
        assertClean()
    }

    @Test fun badZipTailNeverProducesStageToPublish() = runBlocking {
        val old = listOf(syntheticRecord(-1))
        var live = old
        val bytes = archive()
        rejected {
            SpinLogBackup.openVerified(parent, bytes.copyOf(bytes.size - 10).inputStream()).use {
                val staged = mutableListOf<NormalizedPlaybackRecord>()
                it.replayIntoStaging { row -> staged += row }
                live = staged.toList()
            }
        }
        assertEquals(old, live)
    }

    @Test fun coroutineBoundaryKeepsRejectedExceptionCauseFreeAndPreservesCancellation() = runBlocking {
        val secretDetail = "secret-path/private-history-token"
        val failingInput = object : java.io.InputStream() {
            override fun read(): Int = throw IOException(secretDetail)
        }
        try {
            SpinLogBackup.openVerified(parent, failingInput).close()
            fail("Expected BackupRejected")
        } catch (e: BackupRejected) {
            assertEquals("Invalid SpinLog backup", e.message)
            assertNull(e.cause)
            assertTrue(e.suppressed.isEmpty())
            assertFalse(e.stackTraceToString().contains(secretDetail))
        }
        assertClean()

        val cancellingInput = object : java.io.InputStream() {
            override fun read(): Int = throw CancellationException("caller cancelled")
        }
        try {
            SpinLogBackup.openVerified(parent, cancellingInput).close()
            fail("Cancellation lost")
        } catch (_: CancellationException) {
            // Expected: cancellation must propagate instead of becoming BackupRejected.
        }
        assertClean()
    }
}

internal fun syntheticMetadata(rows: Int) = BackupMetadata(
    if (rows == 0) emptyList() else listOf(BackupImport(1, 5, 1, rows, rows, 0, 0)),
    BackupFilters(over30s = true, podcasts = false, videos = true, audiobooks = false, sort = RankingSortMetric.BY_TIME),
    emptyList()
)

internal fun syntheticRecord(index: Int): NormalizedPlaybackRecord {
    val timestamp = 1_600_000_000_000L + index * 17L
    val title = "合成曲 " + index % 7_000
    val artist = "Synthetic performer " + index % 850
    val uri = "spotify:track:fictional" + index % 7_000
    val key = RecordHasher.computeHash(timestamp, 64_000, MediaType.TRACK, uri, artist, title, "合成アルバム", "android")
    return NormalizedPlaybackRecord(
        key, timestamp, 64_000, MediaType.TRACK, title, artist, "合成アルバム", uri, null,
        null, null, null, null, null, "android", DeviceFamily.ANDROID, "JP", null, "trackdone",
        false, false, true, false
    )
}
