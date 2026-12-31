package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.ListeningMoment
import io.github.typekmt.spinlog.core.analytics.ListeningMomentResult
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningMomentTest {
    private val utc = ZoneOffset.UTC
    private val noon = time("2025-05-19T12:00:00Z")

    @Test fun singleAnchorIsFoundAndItsIdentityIsUnchanged() = runTest {
        val anchor = playback("anchor", noon)
        val result = find(listOf(anchor), anchor)
        assertSame(anchor, result.anchor)
        assertEquals(LocalDate.parse("2025-05-19"), result.localDay)
        assertTrue(result.before.isEmpty())
        assertTrue(result.after.isEmpty())
    }

    @Test fun anchorRequiresBothExactHashAndTimestamp() = runTest {
        val first = playback("exact", noon)
        val sameTime = playback("other", noon)
        val wrongTime = playback("later", noon + 1)
        val archive = listOf(first, sameTime, wrongTime)
        for ((epoch, hash) in listOf(noon to "EXACT", noon to "missing", noon to "later",
            noon + 1 to "exact", noon to " exact ", noon to " ")
        ) {
            assertSame(ListeningMomentResult.Unavailable, ListeningMoment.find(archive, epoch, hash, utc))
        }
        assertSame(ListeningMomentResult.Unavailable, ListeningMoment.find(emptyList(), noon, "exact", utc))
        assertSame(sameTime, find(archive, sameTime).anchor)
    }

    @Test fun keepsExactlyFiveNearestOnEachSideIndependentOfArchiveOrderIncludingTies() = runTest {
        val anchor = playback("p10", noon)
        val rows = (0..20).map { i -> playback("p${i.toString().padStart(2, '0')}", noon) }
        val orders = listOf(rows, rows.reversed(), rows.shuffled(Random(834)))
        for (archive in orders) {
            val result = find(archive, anchor)
            assertSame(rows[10], result.anchor)
            assertEquals(rows.subList(5, 10), result.before)
            assertEquals(rows.subList(11, 16), result.after)
        }
    }

    @Test fun contextUsesUnfilteredRowsButNeverInventsRecords() = runTest {
        val anchor = playback("anchor", noon)
        val shortSkip = playback("skip", noon - 1).copy(msPlayed = 512, skipped = true)
        val podcast = playback("podcast", noon + 1).copy(mediaType = MediaType.PODCAST)
        val unknown = playback("unknown", noon + 2).copy(mediaType = MediaType.UNKNOWN, msPlayed = 0)
        val book = playback("book", noon + 3).copy(mediaType = MediaType.AUDIOBOOK)
        val archive = listOf(unknown, shortSkip, anchor, book, podcast)
        val found = find(archive, anchor)
        assertEquals(listOf(shortSkip), found.before)
        assertEquals(listOf(podcast, unknown, book), found.after)
    }

    @Test fun requestedViewingZoneDeterminesClosedByDateNotAnAnchorCentered24HourWindow() = runTest {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val previous = playback("prior", time("2025-05-18T14:59:59.999Z"))
        val midnight = playback("midnight", time("2025-05-18T15:00:00Z"))
        val anchor = playback("anchor", time("2025-05-18T15:00:01Z"))
        val end = playback("end", time("2025-05-19T14:59:59.999Z"))
        val next = playback("next", time("2025-05-19T15:00:00Z"))
        val rows = listOf(previous, midnight, anchor, end, next)
        val japanese = find(rows, anchor, tokyo)
        assertEquals(LocalDate.parse("2025-05-19"), japanese.localDay)
        assertEquals(listOf(midnight), japanese.before)
        assertEquals(listOf(end), japanese.after)
        val universal = find(rows, anchor)
        assertEquals(LocalDate.parse("2025-05-18"), universal.localDay)
        assertEquals(listOf(previous, midnight), universal.before)
        assertTrue(universal.after.isEmpty())
    }

    @Test fun midnightRollbackCanInterruptADateAndLaterReenterIt() = runTest {
        val zone = ZoneId.of("America/Goose_Bay")
        val prior = playback("prior", time("2009-11-01T02:59:59.999Z"))
        val firstMidnight = playback("anchor", time("2009-11-01T03:00:00Z"))
        val rollback = playback("rollback", time("2009-11-01T03:01:00Z"))
        val afterRollback = playback("again", time("2009-11-01T04:00:00Z"))
        val noon = playback("noon", time("2009-11-01T16:00:00Z"))
        val rows = listOf(noon, rollback, afterRollback, prior, firstMidnight)
        val november = find(rows, firstMidnight, zone)
        assertEquals(LocalDate.parse("2009-11-01"), november.localDay)
        assertTrue(november.before.isEmpty())
        assertEquals(listOf(afterRollback, noon), november.after)
        val october = find(rows, rollback, zone)
        assertEquals(LocalDate.parse("2009-10-31"), october.localDay)
        assertEquals(listOf(prior), october.before)
        assertTrue(october.after.isEmpty())
    }

    @Test fun repeatedLocalClockTimeIsOrderedByElapsedTimeThenHash() = runTest {
        val zone = ZoneId.of("America/New_York")
        val first = playback("z", time("2024-11-03T05:30:00Z")) // 01:30 EDT
        val second = playback("b", time("2024-11-03T06:30:00Z")) // 01:30 EST
        val tied = playback("a", second.playedAtEpochMs)
        val result = find(listOf(second, tied, first), tied, zone)
        assertEquals(listOf(first), result.before)
        assertEquals(listOf(second), result.after)
    }

    @Test fun epochBoundsDoNotOverflowAndDoNotWrapAround() = runTest {
        val low = playback("low", Long.MIN_VALUE)
        val later = playback("low-next", Long.MIN_VALUE + 1)
        val earlier = playback("high-before", Long.MAX_VALUE - 1)
        val high = playback("high", Long.MAX_VALUE)
        val rows = listOf(low, high, later, earlier)
        assertEquals(listOf(later), find(rows, low).after)
        assertEquals(listOf(earlier), find(rows, high).before)
    }

    @Test fun duplicateOrConflictingAnchorAndDisplayedNeighborsFailClosedAcrossTheWholeArchive() = runTest {
        val anchor = playback("anchor", noon)
        val near = playback("near", noon - 1)
        val farDuplicate = near.copy(playedAtEpochMs = noon - 30L * 86_400_000)
        val farAnchor = anchor.copy(playedAtEpochMs = noon + 30L * 86_400_000)
        for (rows in listOf(
            listOf(anchor, anchor.copy()),
            listOf(farAnchor, anchor),
            listOf(anchor, farAnchor),
            listOf(near, anchor, near.copy()),
            listOf(farDuplicate, near, anchor),
            listOf(near.copy(recordHash = ""), anchor)
        )) {
            assertSame(ListeningMomentResult.Unavailable,
                ListeningMoment.find(rows, noon, anchor.recordHash, utc))
        }
        val unselected = playback("unselected", noon - 25L * 86_400_000)
        assertEquals(listOf(near), find(listOf(unselected, near, anchor, unselected.copy()), anchor).before)
    }

    @Test fun randomizedArchivesMatchFullDateAndOrderOracle() = runTest {
        val random = Random(72502)
        val zones = listOf(utc, ZoneId.of("America/Goose_Bay"), ZoneId.of("Pacific/Apia"),
            ZoneId.of("Asia/Tokyo"))
        val dates = listOf(noon, time("2009-11-01T03:00:00Z"), time("2011-12-30T10:00:00Z"))
        val order = compareBy<NormalizedPlaybackRecord> { it.playedAtEpochMs }.thenBy { it.recordHash }
        for (zone in zones) for (center in dates) repeat(8) { iteration ->
            val rows = List(160) { i ->
                playback("${iteration}_${i.toString().padStart(3, '0')}",
                    center + random.nextInt(-2_500, 2_501) * 60_000L)
            }
            for (anchor in rows.take(5)) {
                val day = localDate(anchor, zone)
                val fullDay = rows.filter { localDate(it, zone) == day }.sortedWith(order)
                val index = fullDay.indexOf(anchor)
                val found = find(rows, anchor, zone)
                assertEquals(day, found.localDay)
                assertEquals(fullDay.subList((index - 5).coerceAtLeast(0), index), found.before)
                assertEquals(fullDay.subList(index + 1, (index + 6).coerceAtMost(fullDay.size)), found.after)
            }
        }
    }

    @Test fun cancellationIsCheckedBeforeInputAndDuringBothScans() = runTest {
        val count = 1_024
        for (abortAt in listOf(0, 502, count + 523)) {
            var reads = 0
            var completed = false
            val job = launch {
                val ownContext = currentCoroutineContext()
                val rows = object : AbstractList<NormalizedPlaybackRecord>() {
                    override val size = count
                    override fun get(index: Int): NormalizedPlaybackRecord {
                        if (++reads == abortAt) ownContext.cancel()
                        return playback("p$index", noon + index)
                    }
                }
                if (abortAt == 0) ownContext.cancel()
                ListeningMoment.find(rows, noon + 500, "p500", utc)
                completed = true
            }
            job.join()
            assertTrue(job.isCancelled)
            assertFalse(completed)
            assertTrue("read past cancellation checkpoint: $reads",
                if (abortAt == 0) reads == 0 else reads in abortAt..(abortAt + 256))
        }
    }

    private suspend fun find(
        archive: List<NormalizedPlaybackRecord>,
        anchor: NormalizedPlaybackRecord,
        zone: ZoneId = utc
    ) = ListeningMoment.find(archive, anchor.playedAtEpochMs, anchor.recordHash, zone) as ListeningMomentResult.Found

    private fun localDate(row: NormalizedPlaybackRecord, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(row.playedAtEpochMs).atZone(zone).toLocalDate()

    private fun time(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun playback(hash: String, epochMs: Long) = NormalizedPlaybackRecord(
        recordHash = hash, playedAtEpochMs = epochMs, msPlayed = 60_000, mediaType = MediaType.TRACK,
        trackName = "合成曲", artistName = "合成歌手", albumName = null, spotifyTrackUri = null,
        episodeName = null, showName = null, spotifyEpisodeUri = null, audiobookTitle = null,
        audiobookChapterTitle = null, audiobookUri = null, platformRaw = "Synthetic",
        deviceFamily = DeviceFamily.OTHER, connCountry = null, reasonStart = null, reasonEnd = null,
        shuffle = null, skipped = null, offline = null, incognitoMode = null
    )
}
