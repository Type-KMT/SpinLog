package io.github.typekmt.spinlog.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.typekmt.spinlog.core.parser.ImportErrorCode
import io.github.typekmt.spinlog.core.parser.ImportException
import io.github.typekmt.spinlog.data.local.SpinLogDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpinLogRepositoryRoomTest {

    private lateinit var database: SpinLogDatabase
    private lateinit var repository: SpinLogRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, SpinLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SpinLogRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun buildJsonRecords(
        count: Int,
        startOffsetSec: Long = 0L,
        truncateAtEnd: Boolean = false,
        metadataSuffix: String = ""
    ): ByteArray {
        val baseEpochSec = Instant.parse("2025-01-01T00:00:00Z").epochSecond + startOffsetSec
        val sb = StringBuilder(count * 160)
        sb.append('[')
        for (i in 0 until count) {
            if (i > 0) sb.append(',')
            val ts = Instant.ofEpochSecond(baseEpochSec + i.toLong() * 10L).toString()
            sb.append("""{"ts":"$ts","platform":"android","ms_played":120000,"ip_addr":"203.0.113.10","master_metadata_track_name":"Song $i$metadataSuffix","master_metadata_album_artist_name":"Artist ${i % 10}$metadataSuffix","master_metadata_album_album_name":"Album ${i % 5}$metadataSuffix","spotify_track_uri":"spotify:track:room$i"}""")
        }
        if (!truncateAtEnd) {
            sb.append(']')
        } else {
            // Deliberately corrupt JSON tail
            sb.append(",{\"ts\":\"2025-02-01T00:00:00Z\",\"ms_played\":")
        }
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun findSignatureOffset(bytes: ByteArray, sig: ByteArray, occurrence: Int = 1): Int {
        var found = 0
        for (i in 0..(bytes.size - sig.size)) {
            var match = true
            for (j in sig.indices) {
                if (bytes[i + j] != sig[j]) {
                    match = false
                    break
                }
            }
            if (match) {
                found++
                if (found == occurrence) return i
            }
        }
        return -1
    }

    private fun buildForgedZip64LocatorAndEocd(): ByteArray {
        val baos = ByteArrayOutputStream()
        // 20-byte ZIP64 EOCD Locator signature (PK\x06\x07) + zeroed body (no ZIP64 EOCD record)
        baos.write(byteArrayOf(0x50, 0x4B, 0x06, 0x07))
        baos.write(ByteArray(16))
        // 22-byte EOCD (PK\x05\x06) with ZIP64 sentinel markers
        baos.write(
            byteArrayOf(
                0x50, 0x4B, 0x05, 0x06,
                0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
                0x00, 0x00
            )
        )
        return baos.toByteArray()
    }

    @Test
    fun realRoom_deduplicatesReimport_andMergesIncrementalRecords() = runBlocking {
        val initialZip = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025.json" to buildJsonRecords(50))
        )
        val firstOutcome = repository.importFromStream(
            inputStream = ByteArrayInputStream(initialZip),
            displayName = "my_spotify_data_v1.zip",
            isZip = true
        )
        assertEquals(50, firstOutcome.insertedCount)
        assertEquals(0, firstOutcome.duplicateSkippedCount)

        // Second ZIP contains the same 50 records + 25 new records
        val updatedZip = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025.json" to buildJsonRecords(75))
        )
        val secondOutcome = repository.importFromStream(
            inputStream = ByteArrayInputStream(updatedZip),
            displayName = "my_spotify_data_v2.zip",
            isZip = true
        )
        assertEquals(25, secondOutcome.insertedCount)
        assertEquals(50, secondOutcome.duplicateSkippedCount)

        val stored = repository.observeAllRecords().first()
        val batches = repository.observeImportBatches().first()
        assertEquals(75, stored.size)
        assertEquals(2, batches.size)
    }

    @Test
    fun realRoom_deduplicatesMatchingUriWhenMetadataDiffers() = runBlocking {
        val initialZip = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025.json" to buildJsonRecords(20))
        )
        val firstOutcome = repository.importFromStream(
            inputStream = ByteArrayInputStream(initialZip),
            displayName = "metadata_v1.zip",
            isZip = true
        )
        assertEquals(20, firstOutcome.insertedCount)
        assertEquals(0, firstOutcome.duplicateSkippedCount)

        // Re-import with same URIs/timestamps/ms_played/platform but renamed track/artist/album metadata + 5 new records
        val renamedZip = buildZip(
            mapOf(
                "Spotify Extended Streaming History/Streaming_History_Audio_2025.json" to buildJsonRecords(
                    count = 25,
                    metadataSuffix = " (2026 Remaster)"
                )
            )
        )
        val secondOutcome = repository.importFromStream(
            inputStream = ByteArrayInputStream(renamedZip),
            displayName = "metadata_v2.zip",
            isZip = true
        )
        assertEquals(5, secondOutcome.insertedCount)
        assertEquals(20, secondOutcome.duplicateSkippedCount)

        assertEquals(25, repository.observeAllRecords().first().size)
        assertEquals(2, repository.observeImportBatches().first().size)
    }

    @Test
    fun realRoom_rollsBackAfter1000RecordsWhenZipTruncatedAfterFirstCompleteEntry() = runBlocking {
        // Pre-seed 10 existing records
        val seedZip = buildZip(
            mapOf("Streaming_History_Audio_2024.json" to buildJsonRecords(10, startOffsetSec = -100_000L))
        )
        repository.importFromStream(ByteArrayInputStream(seedZip), "seed.zip", isZip = true)
        assertEquals(10, repository.observeAllRecords().first().size)
        assertEquals(1, repository.observeImportBatches().first().size)

        // Build valid 2-entry ZIP with 1,200 complete records in entry #1 (> 1,000 batch size) and 50 in entry #2
        val fullTwoEntryZip = buildZip(
            linkedMapOf(
                "Streaming_History_Audio_2025_part1.json" to buildJsonRecords(1_200, startOffsetSec = 0L),
                "Streaming_History_Audio_2025_part2.json" to buildJsonRecords(50, startOffsetSec = 50_000L)
            )
        )

        // Truncate right after entry #1 completes (immediately before entry #2 local file header PK\x03\x04)
        val secondEntryOffset = findSignatureOffset(fullTwoEntryZip, byteArrayOf(0x50, 0x4B, 0x03, 0x04), occurrence = 2)
        assertTrue("Expected 2nd local file header offset", secondEntryOffset > 0)
        val truncatedZip = fullTwoEntryZip.copyOfRange(0, secondEntryOffset)

        var maxProgress = 0
        try {
            repository.importFromStream(
                inputStream = ByteArrayInputStream(truncatedZip),
                displayName = "truncated_after_entry1.zip",
                isZip = true,
                batchSize = 1_000,
                onProgress = { maxProgress = it }
            )
            fail("Expected CORRUPTED_ZIP when ZIP is truncated immediately after complete entry #1")
        } catch (e: ImportException) {
            assertEquals(ImportErrorCode.CORRUPTED_ZIP, e.code)
        }

        // Confirm >= 1,000 records were processed before truncation was detected, and full transaction rolled back
        assertTrue("Expected >=1000 records processed before truncation detection, got $maxProgress", maxProgress >= 1_000)
        assertEquals(10, repository.observeAllRecords().first().size)
        assertEquals(1, repository.observeImportBatches().first().size)
    }

    @Test
    fun realRoom_rollsBackAfter1000RecordsWhenZip64Detected_preservingExistingData() = runBlocking {
        // Pre-seed 8 existing records
        val seedZip = buildZip(
            mapOf("Streaming_History_Audio_2024.json" to buildJsonRecords(8, startOffsetSec = -100_000L))
        )
        repository.importFromStream(ByteArrayInputStream(seedZip), "seed.zip", isZip = true)
        assertEquals(8, repository.observeAllRecords().first().size)
        assertEquals(1, repository.observeImportBatches().first().size)

        // Build 2-entry ZIP with 1,200 complete records in entry #1 (> 1,000 batch size), slice before entry #2,
        // and append forged ZIP64 locator + EOCD sentinels
        val fullTwoEntryZip = buildZip(
            linkedMapOf(
                "Streaming_History_Audio_2025_part1.json" to buildJsonRecords(1_200, startOffsetSec = 0L),
                "Streaming_History_Audio_2025_part2.json" to buildJsonRecords(50, startOffsetSec = 50_000L)
            )
        )
        val secondEntryOffset = findSignatureOffset(fullTwoEntryZip, byteArrayOf(0x50, 0x4B, 0x03, 0x04), occurrence = 2)
        assertTrue("Expected 2nd local file header offset", secondEntryOffset > 0)
        val forgedZip64Archive = fullTwoEntryZip.copyOfRange(0, secondEntryOffset) + buildForgedZip64LocatorAndEocd()

        var maxProgress = 0
        try {
            repository.importFromStream(
                inputStream = ByteArrayInputStream(forgedZip64Archive),
                displayName = "forged_zip64_large.zip",
                isZip = true,
                batchSize = 1_000,
                onProgress = { maxProgress = it }
            )
            fail("Expected UNSUPPORTED_ZIP64 when archive carries ZIP64 sentinel markers")
        } catch (e: ImportException) {
            assertEquals(ImportErrorCode.UNSUPPORTED_ZIP64, e.code)
        }

        // Confirm >= 1,000 records were processed before ZIP64 rejection, and full transaction rolled back
        assertTrue("Expected >=1000 records processed before ZIP64 rejection, got $maxProgress", maxProgress >= 1_000)
        assertEquals(8, repository.observeAllRecords().first().size)
        assertEquals(1, repository.observeImportBatches().first().size)
    }

    @Test
    fun realRoom_rollsBackWhenCentralDirectoryAndEocdAreMissing() = runBlocking {
        // Pre-seed 7 existing records
        val seedZip = buildZip(
            mapOf("Streaming_History_Audio_2024.json" to buildJsonRecords(7, startOffsetSec = -100_000L))
        )
        repository.importFromStream(ByteArrayInputStream(seedZip), "seed.zip", isZip = true)

        val fullZip = buildZip(
            linkedMapOf(
                "Streaming_History_Audio_2025_part1.json" to buildJsonRecords(1_100, startOffsetSec = 0L),
                "Streaming_History_Audio_2025_part2.json" to buildJsonRecords(100, startOffsetSec = 50_000L)
            )
        )
        val centralDirOffset = findSignatureOffset(fullZip, byteArrayOf(0x50, 0x4B, 0x01, 0x02), occurrence = 1)
        assertTrue("Expected Central Directory offset", centralDirOffset > 0)
        val missingCentralDirZip = fullZip.copyOfRange(0, centralDirOffset)

        var maxProgress = 0
        try {
            repository.importFromStream(
                inputStream = ByteArrayInputStream(missingCentralDirZip),
                displayName = "missing_cd.zip",
                isZip = true,
                batchSize = 1_000,
                onProgress = { maxProgress = it }
            )
            fail("Expected CORRUPTED_ZIP when Central Directory & EOCD are missing")
        } catch (e: ImportException) {
            assertEquals(ImportErrorCode.CORRUPTED_ZIP, e.code)
        }

        assertTrue("Expected >=1000 records processed before missing CD detection, got $maxProgress", maxProgress >= 1_000)
        assertEquals(7, repository.observeAllRecords().first().size)
        assertEquals(1, repository.observeImportBatches().first().size)
    }

    @Test
    fun realRoom_rollsBackEntireImportAfter1000RecordsOnCorruptedTail_preservingExistingData() = runBlocking {
        // Pre-seed 10 existing records
        val seedZip = buildZip(
            mapOf("Streaming_History_Audio_2024.json" to buildJsonRecords(10, startOffsetSec = -100_000L))
        )
        repository.importFromStream(ByteArrayInputStream(seedZip), "seed.zip", isZip = true)
        assertEquals(10, repository.observeAllRecords().first().size)
        assertEquals(1, repository.observeImportBatches().first().size)

        // Import ZIP with 1,200 valid records in file 1 (> 1,000 batch size) and corrupted JSON in file 2
        val badZip = buildZip(
            linkedMapOf(
                "Streaming_History_Audio_2025_part1.json" to buildJsonRecords(1_200, startOffsetSec = 0L),
                "Streaming_History_Audio_2025_part2.json" to buildJsonRecords(300, startOffsetSec = 50_000L, truncateAtEnd = true)
            )
        )

        var maxProgress = 0
        try {
            repository.importFromStream(
                inputStream = ByteArrayInputStream(badZip),
                displayName = "corrupted_large.zip",
                isZip = true,
                batchSize = 1_000,
                onProgress = { maxProgress = it }
            )
            fail("Expected ImportException on corrupted second JSON")
        } catch (e: ImportException) {
            assertEquals(ImportErrorCode.MALFORMED_JSON, e.code)
        }

        // Confirm batch 1 (>=1,000 records) actually ran before failing, yet DB rolled back completely
        assertTrue("Expected >=1000 records processed before failure, got $maxProgress", maxProgress >= 1_000)
        assertEquals(10, repository.observeAllRecords().first().size)
        assertEquals(1, repository.observeImportBatches().first().size)
    }

    @Test
    fun realRoom_rollsBackEntireImportAfter1000RecordsOnCancellation_preservingExistingData() = runBlocking {
        // Pre-seed 5 records
        val seedZip = buildZip(
            mapOf("Streaming_History_Audio_2024.json" to buildJsonRecords(5, startOffsetSec = -100_000L))
        )
        repository.importFromStream(ByteArrayInputStream(seedZip), "seed.zip", isZip = true)
        assertEquals(5, repository.observeAllRecords().first().size)

        val largeZip = buildZip(
            mapOf("Streaming_History_Audio_2025.json" to buildJsonRecords(2_500, startOffsetSec = 0L))
        )

        var caughtCancellation = false
        var progressBeforeCancel = 0
        val job = launch {
            try {
                repository.importFromStream(
                    inputStream = ByteArrayInputStream(largeZip),
                    displayName = "cancel_test.zip",
                    isZip = true,
                    batchSize = 1_000,
                    onProgress = { count ->
                        progressBeforeCancel = count
                        if (count >= 1_000) {
                            this@launch.cancel("User cancelled mid-import")
                        }
                    }
                )
            } catch (e: CancellationException) {
                caughtCancellation = true
                throw e
            }
        }
        job.join()

        assertTrue(caughtCancellation)
        assertTrue("Expected >=1000 records processed before cancel, got $progressBeforeCancel", progressBeforeCancel >= 1_000)
        // Entire transaction rolled back: only the 5 pre-seeded records remain
        assertEquals(5, repository.observeAllRecords().first().size)
        assertEquals(1, repository.observeImportBatches().first().size)
    }

    @Test
    fun realRoom_importAndClearAllDataAreMutuallyExclusive() = runBlocking {
        val zipBytes = buildZip(
            mapOf("Streaming_History_Audio_2025.json" to buildJsonRecords(1_200))
        )

        val importDeferred = async {
            repository.importFromStream(ByteArrayInputStream(zipBytes), "concurrent.zip", isZip = true)
        }
        val clearDeferred = async {
            repository.clearAllData()
        }

        importDeferred.await()
        clearDeferred.await()

        // Depending on lock acquisition order, final DB must be cleanly consistent: either 0 rows (0 batches) or 1200 rows (1 batch)
        val count = repository.observeAllRecords().first().size
        val batches = repository.observeImportBatches().first().size
        assertTrue(
            "Expected clean serialized state (0/0 or 1200/1), got count=$count batches=$batches",
            (count == 0 && batches == 0) || (count == 1_200 && batches == 1)
        )
    }
}
