package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.parser.SpotifyHistoryParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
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
    fun parseZip_readsAudioAndVideo_ignoresPdf_andDiscardsIpAddr() {
        val audioJson = """
            [
              {
                "ts": "2025-05-01T10:00:00Z",
                "platform": "android",
                "ms_played": 210000,
                "conn_country": "JP",
                "ip_addr": "203.0.113.42",
                "master_metadata_track_name": "Starlight Drive",
                "master_metadata_album_artist_name": "Neon Pulse",
                "master_metadata_album_album_name": "Midnight Tape",
                "spotify_track_uri": "spotify:track:fake001",
                "episode_name": null,
                "episode_show_name": null,
                "spotify_episode_uri": null,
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

        // Verify IP addresses are nowhere in the normalized records
        val serialized = collected.joinToString("\n") { it.toString() }
        assertFalse(serialized.contains("203.0.113.42"))
        assertFalse(serialized.contains("2001:db8::1"))
        assertFalse(serialized.contains("192.0.2.99"))

        // Verify media types & normalized device families
        assertEquals(MediaType.TRACK, collected[0].mediaType)
        assertEquals(DeviceFamily.ANDROID, collected[0].deviceFamily)
        assertEquals(DeviceFamily.ANDROID, collected[1].deviceFamily)
        assertEquals(MediaType.PODCAST, collected[2].mediaType)
        assertEquals(DeviceFamily.WINDOWS, collected[2].deviceFamily)
        assertEquals(MediaType.VIDEO_TRACK, collected[3].mediaType)
        assertEquals(DeviceFamily.PLAYSTATION, collected[3].deviceFamily)
    }

    @Test
    fun reimportMerge_deduplicatesIdenticalRecords_andAddsNewRecords() {
        val initialJson = """
            [
              {
                "ts": "2026-01-01T00:00:00Z",
                "platform": "android",
                "ms_played": 200000,
                "master_metadata_track_name": "Dawn Echo",
                "master_metadata_album_artist_name": "Aether",
                "master_metadata_album_album_name": "First Light",
                "spotify_track_uri": "spotify:track:dawn1"
              }
            ]
        """.trimIndent()

        val updatedJson = """
            [
              {
                "ts": "2026-01-01T00:00:00Z",
                "platform": "android",
                "ms_played": 200000,
                "master_metadata_track_name": "Dawn Echo",
                "master_metadata_album_artist_name": "Aether",
                "master_metadata_album_album_name": "First Light",
                "spotify_track_uri": "spotify:track:dawn1"
              },
              {
                "ts": "2026-01-02T00:00:00Z",
                "platform": "android",
                "ms_played": 240000,
                "master_metadata_track_name": "Second Horizon",
                "master_metadata_album_artist_name": "Aether",
                "master_metadata_album_album_name": "First Light",
                "spotify_track_uri": "spotify:track:dawn2"
              }
            ]
        """.trimIndent()

        val dbMap = LinkedHashMap<String, NormalizedPlaybackRecord>()
        parser.parseJsonStream(ByteArrayInputStream(initialJson.toByteArray())) { batch ->
            batch.forEach { dbMap.putIfAbsent(it.recordHash, it) }
        }
        assertEquals(1, dbMap.size)

        var duplicateSkips = 0
        var newlyInserted = 0
        parser.parseJsonStream(ByteArrayInputStream(updatedJson.toByteArray())) { batch ->
            batch.forEach { rec ->
                if (dbMap.putIfAbsent(rec.recordHash, rec) == null) {
                    newlyInserted++
                } else {
                    duplicateSkips++
                }
            }
        }
        assertEquals(1, duplicateSkips)
        assertEquals(1, newlyInserted)
        assertEquals(2, dbMap.size)
    }

    @Test
    fun analytics_appliesDefault30sAndPodcastFilter_andSupportsToggles() {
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

        // Default: >=30s and podcasts excluded -> only Track A
        val defaultSummary = SpinLogAnalytics.computeSummary(
            records,
            AnalyticsFilter(zoneId = ZoneOffset.UTC)
        )
        assertEquals(1, defaultSummary.totalPlays)
        assertEquals(180_000L, defaultSummary.totalMsPlayed)

        // All plays + podcasts included -> all 3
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
    fun parser_handlesMalformedTimestampsAndNegativeDurationsSafely() {
        val badJson = """
            [
              {"ts": "not-a-timestamp", "ms_played": 10000, "master_metadata_track_name": "Bad TS"},
              {"ts": "2026-01-01T00:00:00Z", "ms_played": -500, "master_metadata_track_name": "Negative"},
              {"ts": "2026-01-01T00:01:00Z", "ms_played": 45000, "master_metadata_track_name": "Valid"}
            ]
        """.trimIndent()

        val records = mutableListOf<NormalizedPlaybackRecord>()
        val summary = parser.parseJsonStream(ByteArrayInputStream(badJson.toByteArray())) {
            records.addAll(it)
        }
        assertEquals(1, summary.validRecordCount)
        assertEquals(2, summary.invalidRecordCount)
        assertTrue(records.single().trackName == "Valid")
    }
}
