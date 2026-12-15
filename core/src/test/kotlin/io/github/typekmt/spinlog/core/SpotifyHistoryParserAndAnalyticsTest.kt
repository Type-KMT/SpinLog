package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.parser.ImportErrorCode
import io.github.typekmt.spinlog.core.parser.ImportException
import io.github.typekmt.spinlog.core.parser.RecordHasher
import io.github.typekmt.spinlog.core.parser.SpotifyHistoryParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SpotifyHistoryParserAndAnalyticsTest {

    private val parser = SpotifyHistoryParser()

    private fun buildSyntheticZip(entries: Map<String, ByteArray>): ByteArray {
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

    @Test
    fun parseZip_readsAudioAndVideo_ignoresPdf_andDiscardsPersonalIdentifiers() = runTest {
        val audioJson = """
            [
              {
                "ts": "2025-05-01T10:00:00Z",
                "platform": "android",
                "ms_played": 210000,
                "conn_country": "JP",
                "ip_addr": "203.0.113.42",
                "username": "synthetic_user_01",
                "user_agent_decrypted": "FakeUA/1.0",
                "master_metadata_track_name": "Starlight Drive",
                "master_metadata_album_artist_name": "Neon Pulse",
                "master_metadata_album_album_name": "Midnight Tape",
                "spotify_track_uri": "spotify:track:fake001",
                "reason_start": "playbtn",
                "reason_end": "trackdone",
                "shuffle": false,
                "skipped": false,
                "offline": false,
                "incognito_mode": false
              },
              {
                "ts": "2025-05-01T10:05:00Z",
                "platform": "Android-tablet OS 12 API 31 (samsung, SC-52B)",
                "ms_played": 12000,
                "conn_country": "JP",
                "ip_addr": "2001:db8::1",
                "master_metadata_track_name": "Quick Skip Song",
                "master_metadata_album_artist_name": "Neon Pulse",
                "master_metadata_album_album_name": "Midnight Tape",
                "spotify_track_uri": "spotify:track:fake002",
                "skipped": true
              },
              {
                "ts": "2025-05-02T14:00:00Z",
                "platform": "Windows 10 (10.0.22000; x64; AppX)",
                "ms_played": 900000,
                "conn_country": "JP",
                "ip_addr": "198.51.100.7",
                "master_metadata_track_name": null,
                "episode_name": "Ep 1: Fictional Talk",
                "episode_show_name": "Synthetic Radio",
                "spotify_episode_uri": "spotify:episode:fakeep1",
                "skipped": false
              }
            ]
        """.trimIndent()

        val videoJson = """
            [
              {
                "ts": "2025-06-10T08:30:00Z",
                "platform": "Partner SCEI sony_tv;ps4;;",
                "ms_played": 185000,
                "conn_country": "JP",
                "ip_addr": "192.0.2.99",
                "master_metadata_track_name": "Live Encore",
                "master_metadata_album_artist_name": "Synth Wave",
                "master_metadata_album_album_name": "Stage 2025",
                "spotify_track_uri": "spotify:track:fakevid1",
                "skipped": false
              }
            ]
        """.trimIndent()

        val zipBytes = buildSyntheticZip(
            mapOf(
                "Spotify Extended Streaming History/Streaming_History_Audio_2025.json" to audioJson.toByteArray(StandardCharsets.UTF_8),
                "Spotify Extended Streaming History/Streaming_History_Video_2025.json" to videoJson.toByteArray(StandardCharsets.UTF_8),
                "Spotify Extended Streaming History/ReadMeFirst_ExtendedStreamingHistory.pdf" to "%PDF-1.4 fake".toByteArray(StandardCharsets.UTF_8)
            )
        )

        val collected = mutableListOf<NormalizedPlaybackRecord>()
        val summary = parser.parseZipStream(ByteArrayInputStream(zipBytes)) { batch ->
            collected.addAll(batch)
        }

        assertEquals(2, summary.filesProcessed)
        assertEquals(4, summary.validRecordCount)
        assertEquals(0, summary.invalidRecordCount)
        assertEquals(1, summary.skippedNonHistoryEntries)

        val serialized = collected.joinToString("\n") { it.toString() }
        assertFalse(serialized.contains("203.0.113.42"))
        assertFalse(serialized.contains("2001:db8::1"))
        assertFalse(serialized.contains("192.0.2.99"))
        assertFalse(serialized.contains("synthetic_user_01"))
        assertFalse(serialized.contains("FakeUA/1.0"))

        assertEquals(MediaType.TRACK, collected[0].mediaType)
        assertEquals(DeviceFamily.ANDROID, collected[0].deviceFamily)
        assertEquals(DeviceFamily.ANDROID, collected[1].deviceFamily)
        assertEquals(MediaType.PODCAST, collected[2].mediaType)
        assertEquals(DeviceFamily.WINDOWS, collected[2].deviceFamily)
        assertEquals(MediaType.VIDEO_TRACK, collected[3].mediaType)
        assertEquals(DeviceFamily.PLAYSTATION, collected[3].deviceFamily)
    }

    @Test
    fun recordHasher_preventsDelimiterAndNullEmptyCollisions_andNormalizesTimestamps() = runTest {
        val epoch = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()

        // Delimiter ambiguity check: ("A|B", "C") vs ("A", "B|C")
        val h1 = RecordHasher.computeHash(epoch, 60_000L, MediaType.TRACK, null, "A|B", "C", null, "android")
        val h2 = RecordHasher.computeHash(epoch, 60_000L, MediaType.TRACK, null, "A", "B|C", null, "android")
        assertNotEquals(h1, h2)

        // null vs empty string check
        val hNull = RecordHasher.computeHash(epoch, 60_000L, MediaType.TRACK, null, "Artist", "Title", null, "android")
        val hEmpty = RecordHasher.computeHash(epoch, 60_000L, MediaType.TRACK, null, "Artist", "Title", "", "android")
        assertNotEquals(hNull, hEmpty)

        // Equivalent ISO-8601 timestamp representations & different IPs must produce identical hash
        val jsonVariants = """
            [
              {"ts": "2026-01-01T00:00:00Z", "ip_addr": "203.0.113.1", "platform": "android", "ms_played": 90000, "master_metadata_track_name": "Same", "master_metadata_album_artist_name": "Band", "spotify_track_uri": "spotify:track:same1"},
              {"ts": "2026-01-01T00:00:00.000Z", "ip_addr": "198.51.100.2", "platform": "android", "ms_played": 90000, "master_metadata_track_name": "Same", "master_metadata_album_artist_name": "Band", "spotify_track_uri": "spotify:track:same1"},
              {"ts": "2026-01-01T09:00:00+09:00", "ip_addr": "192.0.2.3", "platform": "android", "ms_played": 90000, "master_metadata_track_name": "Same", "master_metadata_album_artist_name": "Band", "spotify_track_uri": "spotify:track:same1"}
            ]
        """.trimIndent()
        val parsed = mutableListOf<NormalizedPlaybackRecord>()
        parser.parseJsonStream(ByteArrayInputStream(jsonVariants.toByteArray())) { parsed.addAll(it) }
        assertEquals(3, parsed.size)
        assertEquals(parsed[0].recordHash, parsed[1].recordHash)
        assertEquals(parsed[1].recordHash, parsed[2].recordHash)

        // Filename independence: Audio vs Video filename with identical record hashes identically
        val hAudio = RecordHasher.computeHash(epoch, 60_000L, MediaType.TRACK, "spotify:track:x", "A", "T", "Al", "android")
        val hVideo = RecordHasher.computeHash(epoch, 60_000L, MediaType.VIDEO_TRACK, "spotify:track:x", "A", "T", "Al", "android")
        assertEquals(hAudio, hVideo)
    }

    @Test
    fun parser_rejectsTrailingGarbage_corruptedZip_andEmptyHistoryZip() = runTest {
        // Trailing garbage after root array
        val trailingJson = """[{"ts":"2026-01-01T00:00:00Z","ms_played":40000,"master_metadata_track_name":"Ok"}] trailing"""
        try {
            parser.parseJsonStream(ByteArrayInputStream(trailingJson.toByteArray())) {}
            fail("Expected ImportException for trailing garbage")
        } catch (e: ImportException) {
            assertEquals(ImportErrorCode.MALFORMED_JSON, e.code)
        }

        // Corrupted / non-ZIP bytes
        try {
            parser.parseZipStream(ByteArrayInputStream("not-a-valid-zip".toByteArray())) {}
            fail("Expected ImportException for corrupted ZIP")
        } catch (e: ImportException) {
            assertEquals(ImportErrorCode.CORRUPTED_ZIP, e.code)
        }

        // Valid ZIP with no Spotify history JSON files
        val emptyHistoryZip = buildSyntheticZip(
            mapOf("ReadMeFirst.pdf" to "%PDF-1.4".toByteArray())
        )
        try {
            parser.parseZipStream(ByteArrayInputStream(emptyHistoryZip)) {}
            fail("Expected ImportException for ZIP with no history files")
        } catch (e: ImportException) {
            assertEquals(ImportErrorCode.NO_HISTORY_FILES, e.code)
        }
    }

    @Test
    fun parser_handlesUnexpectedFieldTypesAndInvalidValuesSafely() = runTest {
        val mixedJson = """
            [
              {"ts": 12345, "ms_played": 45000, "master_metadata_track_name": "BadTsType"},
              {"ts": "2026-01-01T00:00:00Z", "ms_played": "wrong", "master_metadata_track_name": "BadMsType"},
              {"ts": "2026-01-01T00:01:00Z", "ms_played": -500, "master_metadata_track_name": "Negative"},
              {"ts": "2026-01-01T00:02:00Z", "ms_played": 45000, "platform": {"nested": true}, "master_metadata_track_name": "ValidWithBadPlatform"}
            ]
        """.trimIndent()

        val records = mutableListOf<NormalizedPlaybackRecord>()
        val summary = parser.parseJsonStream(ByteArrayInputStream(mixedJson.toByteArray())) {
            records.addAll(it)
        }
        assertEquals(1, summary.validRecordCount)
        assertEquals(3, summary.invalidRecordCount)
        assertEquals("ValidWithBadPlatform", records.single().trackName)
        assertEquals(DeviceFamily.OTHER, records.single().deviceFamily)
    }

    @Test
    fun analytics_appliesDefault30sAndPodcastFilter_andSupportsToggles() = runTest {
        val json = """
            [
              {
                "ts": "2026-03-01T12:00:00Z",
                "platform": "android",
                "ms_played": 180000,
                "master_metadata_track_name": "Track A",
                "master_metadata_album_artist_name": "Artist 1",
                "master_metadata_album_album_name": "Album 1",
                "spotify_track_uri": "spotify:track:a",
                "skipped": false
              },
              {
                "ts": "2026-03-01T12:04:00Z",
                "platform": "android",
                "ms_played": 5000,
                "master_metadata_track_name": "Track B (Short)",
                "master_metadata_album_artist_name": "Artist 2",
                "master_metadata_album_album_name": "Album 2",
                "spotify_track_uri": "spotify:track:b",
                "skipped": true
              },
              {
                "ts": "2026-04-01T12:00:00Z",
                "platform": "android",
                "ms_played": 600000,
                "episode_name": "Podcast Ep",
                "episode_show_name": "Pod Show",
                "spotify_episode_uri": "spotify:episode:p1",
                "skipped": false
              }
            ]
        """.trimIndent()

        val records = mutableListOf<NormalizedPlaybackRecord>()
        parser.parseJsonStream(ByteArrayInputStream(json.toByteArray())) { records.addAll(it) }

        val defaultSummary = SpinLogAnalytics.computeSummary(records, AnalyticsFilter(zoneId = ZoneOffset.UTC))
        assertEquals(1, defaultSummary.totalPlays)
        assertEquals(180_000L, defaultSummary.totalMsPlayed)

        val fullSummary = SpinLogAnalytics.computeSummary(
            records,
            AnalyticsFilter(minMsPlayed = 0L, includePodcasts = true, zoneId = ZoneOffset.UTC)
        )
        assertEquals(3, fullSummary.totalPlays)
        assertEquals(785_000L, fullSummary.totalMsPlayed)

        val monthly = SpinLogAnalytics.monthlyTrends(
            records,
            AnalyticsFilter(minMsPlayed = 0L, includePodcasts = true, zoneId = ZoneOffset.UTC)
        )
        assertEquals(2, monthly.size)
        assertEquals(2026, monthly[0].year)
        assertEquals(3, monthly[0].month)
        assertEquals(2, monthly[0].playCount)
    }

    @Test
    fun largeScale_100kSyntheticRecords_parsesAndAggregatesAccurately() = runTest {
        val totalRecords = 100_000
        val sb = StringBuilder(totalRecords * 160)
        sb.append('[')
        val baseEpochSec = Instant.parse("2024-01-01T00:00:00Z").epochSecond
        for (i in 0 until totalRecords) {
            if (i > 0) sb.append(',')
            val ts = Instant.ofEpochSecond(baseEpochSec + i.toLong() * 60L).toString()
            val ms = if (i % 5 == 0) 10_000L else 180_000L // 20% under 30s, 80% >= 30s
            val artistIdx = i % 47
            val trackIdx = i % 500
            sb.append("""{"ts":"$ts","platform":"android","ms_played":$ms,"master_metadata_track_name":"Track $trackIdx","master_metadata_album_artist_name":"Artist $artistIdx","master_metadata_album_album_name":"Album $artistIdx","spotify_track_uri":"spotify:track:synth$trackIdx","skipped":${i % 5 == 0}}""")
        }
        sb.append(']')

        val collected = ArrayList<NormalizedPlaybackRecord>(totalRecords)
        val summary = parser.parseJsonStream(
            inputStream = ByteArrayInputStream(sb.toString().toByteArray(StandardCharsets.UTF_8)),
            batchSize = 2_000
        ) { batch ->
            collected.addAll(batch)
        }

        assertEquals(totalRecords, summary.validRecordCount)
        assertEquals(0, summary.invalidRecordCount)
        assertEquals(totalRecords, collected.size)

        val stats = SpinLogAnalytics.computeSummary(collected, AnalyticsFilter(zoneId = ZoneOffset.UTC))
        assertEquals(80_000, stats.totalPlays)
        assertEquals(80_000L * 180_000L, stats.totalMsPlayed)
        assertEquals(47, stats.uniqueCreators)

        val topArtists = SpinLogAnalytics.topArtists(collected, AnalyticsFilter(zoneId = ZoneOffset.UTC), limit = 10)
        assertEquals(10, topArtists.size)
        assertTrue(topArtists.first().playCount > 0)
    }
}
