package io.github.typekmt.spinlog.ui.components

import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ListeningDiaryPresentationTest {
    @Test fun diarySplitsAtLocalMidnightWithoutChangingRecordOrder() {
        val rows = listOf(
            sample("later", "2024-12-31T15:00:00.001Z"),
            sample("earlier", "2024-12-31T14:59:59.999Z")
        )
        val tokyo = listeningDiary(rows, ZoneId.of("Asia/Tokyo"))
        assertEquals(listOf("2025年1月1日（水）", "2024年12月31日（火）"),
            tokyo.filterIsInstance<ListeningDiaryItem.Day>().map { it.title })
        assertEquals(listOf("00:00:00", "23:59:59"),
            tokyo.filterIsInstance<ListeningDiaryItem.Play>().map { it.time })
        assertEquals(rows, tokyo.filterIsInstance<ListeningDiaryItem.Play>().map { it.record })
        val utc = listeningDiary(rows, ZoneOffset.UTC)
        assertEquals(1, utc.filterIsInstance<ListeningDiaryItem.Day>().size)
    }

    @Test fun repeatedLocalTimeShowsBothOffsets() {
        val rows = listOf(
            sample("winter-clock", "2024-11-03T06:30:00.000Z"),
            sample("summer-clock", "2024-11-03T05:30:00.000Z")
        )
        val plays = listeningDiary(rows, ZoneId.of("America/New_York"))
            .filterIsInstance<ListeningDiaryItem.Play>()
        assertEquals(listOf("01:30:00 -05:00", "01:30:00 -04:00"), plays.map { it.time })
    }

    @Test fun repeatedDateRunsNeverReorderAndKeysStayUnique() {
        val rows = listOf(
            sample("a", "2024-12-31T15:00:01Z"),
            sample("b", "2024-12-30T15:00:01Z"),
            sample("c", "2024-12-31T15:00:00Z"),
            sample("d", "2024-12-31T15:00:00Z")
        )
        val projected = listeningDiary(rows, ZoneId.of("Asia/Tokyo"))
        assertEquals(rows, projected.filterIsInstance<ListeningDiaryItem.Play>().map { it.record })
        assertEquals(projected.size, projected.map { it.key }.toSet().size)
        assertTrue(listeningDiary(emptyList(), ZoneOffset.UTC).isEmpty())
    }

    private fun sample(hash: String, ts: String) = NormalizedPlaybackRecord(
        recordHash = hash,
        playedAtEpochMs = Instant.parse(ts).toEpochMilli(),
        msPlayed = 60_000,
        mediaType = MediaType.TRACK,
        trackName = "架空の曲",
        artistName = "架空の歌手",
        albumName = null,
        spotifyTrackUri = null,
        episodeName = null,
        showName = null,
        spotifyEpisodeUri = null,
        audiobookTitle = null,
        audiobookChapterTitle = null,
        audiobookUri = null,
        platformRaw = "sample",
        deviceFamily = DeviceFamily.OTHER,
        connCountry = null,
        reasonStart = null,
        reasonEnd = null,
        shuffle = null,
        skipped = null,
        offline = null,
        incognitoMode = null
    )
}
