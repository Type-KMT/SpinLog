package io.github.typekmt.spinlog.core.backup

import io.github.typekmt.spinlog.core.backup.SpinLogBackupTrial.Alias
import io.github.typekmt.spinlog.core.backup.SpinLogBackupTrial.Batch
import io.github.typekmt.spinlog.core.backup.SpinLogBackupTrial.Field
import io.github.typekmt.spinlog.core.backup.SpinLogBackupTrial.Filters
import io.github.typekmt.spinlog.core.backup.SpinLogBackupTrial.Snapshot
import io.github.typekmt.spinlog.core.backup.SpinLogBackupTrial.export
import io.github.typekmt.spinlog.core.backup.SpinLogBackupTrial.inspect
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.core.parser.RecordHasher
import io.github.typekmt.spinlog.core.parser.SpotifyHistoryParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class SpinLogBackupTrialTest {
    private val filters = Filters(true, true, false, true, RankingSortMetric.BY_PLAYS)
    private val example = Alias("ab".repeat(32), Field.ARTIST, "試験用の歌手")

    private suspend fun sample(): Snapshot {
        val rows = mutableListOf<NormalizedPlaybackRecord>()
        val synthetic = """
            [
              {"ts":"2020-02-29T12:31:00Z","ms_played":36000,"master_metadata_track_name":"テストの歌🎵",
               "master_metadata_album_artist_name":"Test Artist","master_metadata_album_album_name":"試験譜",
               "platform":"android","spotify_track_uri":"spotify:track:synthetic","shuffle":false,"offline":true,
               "ip_addr":"ignored-marker","username":"ignored-marker","user_agent_decrypted":"ignored-marker"},
              {"ts":"2020-03-01T00:00:00Z","ms_played":0,"episode_name":"Test story","episode_show_name":"Test show"},
              {"ts":"2020-03-02T00:00:00Z","ms_played":10,"audiobook_title":"Test book","platform":""}
            ]
        """.trimIndent()
        SpotifyHistoryParser().parseJsonStream(synthetic.byteInputStream()) { rows.addAll(it) }
        assertEquals(3, rows.size)
        return Snapshot(rows, listOf(Batch(1, 5_000, 1, 4, 3, 1, 2)), filters, listOf(example))
    }

    private suspend fun rejected(action: suspend () -> Any) {
        try {
            action()
            fail("Unexpectedly accepted snapshot")
        } catch (e: IllegalArgumentException) {
            assertEquals("Invalid SpinLog trial snapshot", e.message)
            assertEquals(null, e.cause)
        }
    }

    private fun payload(bytes: ByteArray) = ZipInputStream(bytes.inputStream()).use {
        assertEquals("spinlog.json", it.nextEntry.name)
        it.readBytes().decodeToString()
    }

    // Rebuild CRC and normally SHA too, so malformed-content tests exercise schema checks.
    private fun wrap(json: ByteArray, wrongDigest: Boolean = false, extra: Boolean = false,
                     name: String = "spinlog.json", compressed: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun entry(path: String, data: ByteArray) {
                zip.putNextEntry(ZipEntry(path).apply {
                    if (!compressed) method = ZipEntry.STORED
                    timeLocal = LocalDateTime.of(2000, 1, 1, 0, 0)
                    size = data.size.toLong()
                    crc = CRC32().also { it.update(data) }.value
                })
                zip.write(data)
                zip.closeEntry()
            }
            entry(name, json)
            val hash = MessageDigest.getInstance("SHA-256").digest(json).joinToString("") { "%02x".format(it) }
            entry("sha256.txt", (if (wrongDigest) "0".repeat(64) else hash).toByteArray())
            if (extra) entry("spinlog.jsoX", byteArrayOf(1))
        }
        return out.toByteArray()
    }

    @Test fun exactRoundTripWithParsedNullAndEmptyPlatformsAndNoPrivateFields() = runTest {
        val sample = sample()
        val bytes = export(sample)
        assertEquals(sample, inspect(bytes))
        assertArrayEquals(bytes, export(inspect(bytes)))
        val json = payload(bytes)
        assertArrayEquals(bytes, wrap(json.toByteArray()))
        for (forbidden in listOf("ignored-marker", "ip_addr", "username", "sourceDisplayName", "oEmbed", "cache")) {
            assertFalse(json.contains(forbidden))
        }
    }

    @Test fun emptyHistoryAndAliasListCanRepresentAnEmptySnapshot() = runTest {
        val empty = Snapshot(emptyList(), emptyList(), filters, emptyList())
        assertEquals(empty, inspect(export(empty)))
    }

    @Test fun unknownVersionAndNonBackupAreRejected() = runTest {
        val json = payload(export(sample()))
        rejected { inspect(wrap(json.replace("\"version\":1", "\"version\":2").toByteArray())) }
        rejected { inspect(wrap("[]".toByteArray(), name = "Streaming_History_Audio.json")) }
    }

    @Test fun malformedOrInjectedFieldsAreRejectedEvenWhenChecksumsMatch() = runTest {
        val json = payload(export(sample()))
        for (changed in listOf(
            json.replace("\"version\":1", "\"version\":1,\"version\":1"),
            json.replace("\"version\":1", "\"version\":\"1\""),
            json.replace("\"version\":1", "\"version\":1,\"username\":\"ignored-marker\""),
            json.replace("\"ARTIST\"", "\"PRIVATE_INVALID\""),
            json.replace("\"BY_PLAYS\"", "\"UNKNOWN_ORDER\""),
            json.replace("\"ANDROID\"", "\"IOS\""),
            json + "{}"
        )) {
            assertTrue(changed != json)
            rejected { inspect(wrap(changed.toByteArray())) }
        }
        rejected { inspect(wrap(json.toByteArray() + 0xc0.toByte())) }
    }

    @Test fun corruptionAndWrongDigestWithValidCrcAreRejected() = runTest {
        val bytes = export(sample())
        rejected { inspect(wrap(payload(bytes).toByteArray(), wrongDigest = true)) }
        val bad = bytes.clone()
        bad[64] = (bad[64].toInt() xor 1).toByte()
        rejected { inspect(bad) }
    }

    @Test fun rejectTruncationTrailingBytesAndMismatchedCentralDirectory() = runTest {
        val bytes = export(sample())
        rejected { inspect(bytes.copyOf(bytes.size - 1)) }
        rejected { inspect(bytes + 0) }
        val bad = bytes.clone()
        bad[bad.size - 23] = '!'.code.toByte()
        rejected { inspect(bad) }
    }

    @Test fun rejectAdditionalWrongPathDeflatedAndOversizedEntries() = runTest {
        val json = payload(export(sample())).toByteArray()
        val extra = wrap(json, extra = true)
        rejected { inspect(extra) }
        // Forge a duplicate local name and directory name, which ZipOutputStream disallows.
        val duplicate = extra.clone()
        val marker = "spinlog.jsoX".toByteArray()
        var replacements = 0
        for (start in 0..duplicate.size - marker.size) {
            if (marker.indices.all { duplicate[start + it] == marker[it] }) {
                duplicate[start + marker.lastIndex] = 'n'.code.toByte()
                replacements++
            }
        }
        assertEquals(2, replacements)
        rejected { inspect(duplicate) }
        rejected { inspect(wrap(json, name = "../spinlog.json")) }
        rejected { inspect(wrap(json, compressed = true)) }
        rejected { inspect(wrap(ByteArray(SpinLogBackupTrial.MAX_JSON + 1))) }
        rejected { inspect(ByteArray(SpinLogBackupTrial.MAX_ARCHIVE + 1)) }
    }

    @Test fun overlongValueAndTooManyRowsAreRejectedAtExport() = runTest {
        val s = sample()
        rejected { export(s.copy(history = List(10_001) { s.history.first() })) }
        rejected { export(s.copy(history = listOf(s.history.first().copy(trackName = "a".repeat(4097))) + s.history.drop(1))) }
        rejected { export(s.copy(aliases = listOf(example.copy(value = "x".repeat(201))))) }
    }

    @Test fun exportAbortsAtTheByteLimitEvenBelowTheRowCap() = runTest {
        val s = sample()
        val row = s.history.first()
        val title = "a".repeat(4096)
        val rows = List(1_024) { n ->
            val hash = RecordHasher.computeHash(
                n.toLong(), row.msPlayed, row.mediaType, row.spotifyTrackUri, row.artistName, title,
                row.albumName, row.platformRaw
            )
            row.copy(recordHash = hash, playedAtEpochMs = n.toLong(), trackName = title)
        }
        fun withRows(items: List<NormalizedPlaybackRecord>) =
            s.copy(history = items, imports = listOf(Batch(1, 1, 1, items.size, items.size, 0, 0)))
        val within = withRows(rows.take(2))
        assertEquals(within, inspect(export(within)))
        rejected { export(withRows(rows)) }
    }

    @Test fun badRecordHashOrRepeatedHistoryAreRejected() = runTest {
        val s = sample()
        val json = payload(export(s))
        rejected { inspect(wrap(json.replace(s.history.first().recordHash, "0".repeat(64)).toByteArray())) }
        val duplicate = s.copy(history = s.history + s.history.first(), imports = listOf(Batch(1, 1, 1, 4, 4, 0, 0)))
        rejected { export(duplicate) }
    }

    @Test fun aliasAndImportConflictsAreNotSilentlyMerged() = runTest {
        val s = sample()
        rejected { export(s.copy(aliases = listOf(example, example.copy(value = "別表記")))) }
        rejected { export(s.copy(aliases = listOf(example.copy(value = "二\u202E行")))) }
        rejected { export(s.copy(aliases = listOf(example.copy(token = "missing")))) }
        rejected { export(s.copy(imports = s.imports + Batch(1, 2, 1, 0, 0, 0, 0))) }
        rejected { export(s.copy(imports = listOf(Batch(1, 2, 1, 0, 3, 1, 0)))) }
        rejected { export(s.copy(imports = emptyList())) }
    }

    @Test fun cancellationPropagatesWithoutPublication() = runTest {
        val s = sample()
        val bytes = export(s)
        var cancelled = 0
        for (op in listOf<suspend () -> Any>({ export(s) }, { inspect(bytes) })) {
            launch {
                cancel()
                try {
                    op()
                    fail("Cancellation lost")
                } catch (_: CancellationException) {
                    cancelled++
                }
            }.join()
        }
        assertEquals(2, cancelled)
    }
}
