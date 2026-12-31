package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.ListeningStories
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import kotlin.random.Random

class ListeningStoriesTest {
    private val utc = AnalyticsFilter(zoneId = ZoneOffset.UTC)
    private val origin = LocalDate.of(2024, 1, 1)
    private fun date(day: Int) = origin.plusDays(day.toLong())
    private fun epoch(day: Int) = date(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun play(
        day: Int,
        id: String? = "A",
        ms: Long = 45_000L,
        media: MediaType = MediaType.TRACK,
        name: String? = "合成タイトル",
        hash: String = "fixture-$day-$id-$ms"
    ) = NormalizedPlaybackRecord(
        hash, epoch(day), ms, media, name, "合成歌手", "合成盤",
        id?.let { "spotify:track:$it" }, null, null, null, null, null, null,
        "synthetic", DeviceFamily.ANDROID, null, null, null, false, null, false, false
    )

    private fun report(rows: List<NormalizedPlaybackRecord>, f: AnalyticsFilter = utc) =
        ListeningStories.index(rows, f.zoneId).report(f)
    private val previous = listOf(play(0), play(1), play(2))

    @Test fun reunionLinksToActualShortPriorAndEarliestQualifyingReturn() {
        val priorShort = play(2, ms = 4_000, hash = "actual-short")
            .copy(playedAtEpochMs = epoch(2) + 29_000)
        val newFirst = play(92, hash = "actual-return").copy(playedAtEpochMs = epoch(92) + 800)
        val newLater = play(92, hash = "later").copy(playedAtEpochMs = epoch(92) + 5_000)
        val shortOnReturnDay = play(92, ms = 1_000, hash = "nonqualifying")
        val reunion = report((previous + listOf(newLater, newFirst, priorShort, shortOnReturnDay)).reversed(),
            utc.copy(startEpochMs = epoch(92))).returns.single()
        assertEquals(90L, reunion.gapDays)
        assertEquals(ListeningStories.MomentEvidence(priorShort.playedAtEpochMs, "actual-short"), reunion.previousEvidence)
        assertEquals(ListeningStories.MomentEvidence(newFirst.playedAtEpochMs, "actual-return"), reunion.returnEvidence)
    }

    @Test fun shuffledTiedEvidenceUsesExactHashBeforeTheCurrentScope() {
        val p = play(2, hash = "z-actual").copy(playedAtEpochMs = epoch(2) + 10)
        val q = p.copy(recordHash = "a-actual")
        val data = previous + listOf(q, p, play(92))
        val a = report(data).returns.single()
        val b = report(data.reversed()).returns.single()
        assertEquals("a-actual", a.previousEvidence?.recordHash)
        assertEquals(a.previousEvidence, b.previousEvidence)
        assertEquals(a.returnEvidence, b.returnEvidence)
    }

    @Test fun missingExactAnchorDoesNotTurnDateIntoProofOfATimestamp() {
        val last = play(2, hash = "").copy(playedAtEpochMs = epoch(2) + 1)
        val result = report(previous + last + play(92, hash = "")).returns.single()
        assertEquals(date(2), result.previous)
        assertEquals(date(92), result.date)
        assertNull(result.previousEvidence)
        assertNull(result.returnEvidence)
    }

    @Test fun exactlyNinetyDaysUsesWholeCalendarDaysAndMayLookBeforeScope() {
        val r = report(previous + play(92), utc.copy(startEpochMs = epoch(92), endEpochMs = epoch(92)))
        assertEquals(1, r.plays)
        assertEquals(1, r.totalReturns)
        val reunion = r.returns.single()
        assertEquals(date(92), reunion.date)
        assertEquals(date(2), reunion.previous)
        assertEquals(90L, reunion.gapDays)
        assertNull(reunion.followUp)
        val before = report(previous + play(91))
        assertTrue(before.returns.isEmpty())
    }

    @Test fun oneDayAcrossManyRepeatsIsNotThreePriorDaysAndShortBridgesBreakAGap() {
        assertTrue(report(List(7) { play(2, hash = "fixture-$it") } + play(92)).returns.isEmpty())
        assertTrue(report(previous + play(50, ms = 100) + play(92)).returns.isEmpty())
        assertEquals(1, report(previous + play(92, ms = 30_000)).totalReturns)
        assertEquals(0, report(previous + play(92, ms = 29_999)).totalReturns)
    }

    @Test fun aShortEventOnReturnDayDoesNotEraseThePreviousDay() {
        val r = report(previous + listOf(play(92, ms = 9_000), play(92).copy(playedAtEpochMs = epoch(92) + 2)))
        assertEquals(90L, r.returns.single().gapDays)
    }

    @Test fun matchingTextWithoutMatchingCatalogIdentityNeverCreatesAReunion() {
        val missing = previous.map { it.copy(spotifyTrackUri = null) }
        val malformed = previous.map { it.copy(spotifyTrackUri = "spotify:episode:A") }
        assertEquals(0, report(missing + play(92)).totalReturns)
        assertEquals(3, report(malformed + play(92)).withoutTrackUri)
        assertEquals(0, report(previous + play(92, "B")).totalReturns)
        assertEquals(1, report(previous + play(92).copy(spotifyTrackUri = " spotify:track:A ")).totalReturns)
    }

    @Test fun limitsMediaMinutesAndPreservesZerosInOpenDurationSelection() {
        val rows = previous + listOf(play(92, media = MediaType.VIDEO_TRACK), play(93, ms = 0),
            play(94, media = MediaType.PODCAST), play(94, media = MediaType.AUDIOBOOK))
        val noVideo = utc.copy(includeVideoTracks = false, includePodcasts = true, includeAudiobooks = true)
        val r = report(rows, noVideo.copy(minMsPlayed = 0))
        assertEquals(4, r.plays)
        assertEquals(0, r.totalReturns)
        assertEquals(3L, r.longestStreak?.days)
        assertEquals(1L, r.recentStreak?.days)
        assertEquals(1, report(rows).totalReturns)
        assertEquals(0, report(rows, utc.copy(minMsPlayed = 60_000)).plays)
    }

    @Test fun followUpCountsDistinctObservedDaysAndClipsExplicitEnd() {
        val rows = previous + listOf(
            play(92), play(93), play(93).copy(playedAtEpochMs = epoch(93) + 1), play(94, "B"),
            play(95, "B", ms = 200), play(120, id = null), play(121), play(122)
        )
        val r = report(rows).returns.single().followUp!!
        assertTrue(r.fullWindowElapsed)
        assertEquals(date(120), r.through)
        assertEquals(3, r.musicDays)
        assertEquals(1, r.trackDays)
        val partial = report(rows, utc.copy(endEpochMs = epoch(94))).returns.single().followUp!!
        assertFalse(partial.fullWindowElapsed)
        assertEquals(date(94), partial.through)
        assertEquals(2, partial.musicDays)
    }

    @Test fun missingFollowupCannotBeCalledFailureWhenTheWindowHasNoEligibleRows() {
        val rows = previous + listOf(play(92), play(121, media = MediaType.PODCAST))
        val f = report(rows).returns.single().followUp!!
        assertTrue(f.fullWindowElapsed)
        assertEquals(0, f.musicDays)
        assertEquals(0, f.trackDays)
    }

    @Test fun chaptersHaveBoundedResultsButTotalCountAndExactTimeRemain() {
        val rows = List(17) { offset ->
            play(0, id = "B", ms = 45_000L).copy(
                playedAtEpochMs = Instant.parse("${2000 + offset}-02-01T00:00:00Z").toEpochMilli()
            )
        }
        val r = report(rows)
        assertEquals(17, r.totalChapters)
        assertEquals(12, r.chapters.size)
        assertEquals(2016, r.chapters.first().year)
        assertEquals(2005, r.chapters.last().year)
        assertTrue(r.chapters.first().partialYear)
        assertFalse(r.chapters.last().partialYear)
        assertEquals(45_000L, r.chapters.first().durationMs)
    }

    @Test fun chapterLeaderUsesExactTotalsThenCountsThenUriAndKeepsTrackRoute() {
        val rows = listOf(
            play(2, "B", 100_000), play(1, "A", 50_000), play(2, "A", 50_000),
            play(1, "C", 50_000), play(2, "C", 50_000),
            play(1, null, 200_000)
        )
        val r = report(rows)
        val year = r.chapters.single()
        val lead = year.topTrack!!
        assertEquals(500_000L, year.durationMs)
        assertEquals(6, year.plays)
        assertEquals("U:15:spotify:track:A", lead.track.target.itemKey)
        assertEquals("spotify:track:A", lead.track.aliasTarget?.trackUri)
        assertEquals(100_000L, lead.durationMs)
        assertEquals(2, lead.plays)
        assertEquals(1, r.withoutTrackUri)
    }

    @Test fun reportStableAcrossRoomOrderAndShuffleIncludingMetadataTies() {
        val rows = previous + listOf(play(92, name = "Z"), play(92, name = "A"), play(93, id = "C"))
        val a = report(rows)
        val b = report(rows.shuffled(Random(42)))
        val c = report(rows.asReversed())
        assertEquals("A", a.returns.single().track.target.displayTitle)
        assertEquals(a.returns.map { it.track.target }, b.returns.map { it.track.target })
        assertEquals(a.chapters.map { it.topTrack?.track?.target }, c.chapters.map { it.topTrack?.track?.target })
        assertEquals(a.totalReturns, c.totalReturns)
    }

    @Test fun returnListIsLimitedWithoutHidingTotalAndGapTiesAreDeterministic() {
        val rows = ('A'..'G').flatMap { c ->
            val id = c.toString()
            listOf(play(0, id), play(1, id), play(2, id), play(92, id))
        }.reversed()
        val r = report(rows)
        assertEquals(7, r.totalReturns)
        assertEquals(4, r.returns.size)
        assertEquals(listOf("A", "B", "C", "D"), r.returns.map { it.track.aliasTarget!!.trackUri!!.takeLast(1) })
    }

    @Test fun localMidnightAndSpringClockChangeKeepCalendarStreakIntact() {
        val la = ZoneId.of("America/Los_Angeles")
        val rows = listOf("2024-03-09T23:00:00Z", "2024-03-11T00:00:00Z", "2024-03-12T06:59:59Z")
            .mapIndexed { i, ts -> play(i).copy(playedAtEpochMs = Instant.parse(ts).toEpochMilli()) }
        val local = report(rows, utc.copy(zoneId = la))
        assertEquals(3L, local.longestStreak?.days)
        assertEquals(2L, report(rows).longestStreak?.days)
        assertEquals(LocalDate.of(2024, 3, 11), local.longestStreak?.last)
    }

    @Test fun historicalMidnightRollbackCannotProduceFalseStreaksOrReunions() {
        val gooseBay = ZoneId.of("America/Goose_Bay")
        val rows = listOf("2009-11-01T03:00:00Z", "2009-11-01T03:30:00Z", "2009-11-01T04:00:00Z")
            .mapIndexed { i, ts -> play(i).copy(playedAtEpochMs = Instant.parse(ts).toEpochMilli()) }
        assertEquals(listOf(1, 31, 1), rows.map {
            Instant.ofEpochMilli(it.playedAtEpochMs).atZone(gooseBay).dayOfMonth
        })
        val local = utc.copy(zoneId = gooseBay)
        val unsupported = report(rows, local)
        assertTrue(unsupported.calendarOrderUnsupported)
        assertTrue(unsupported.returns.isEmpty())
        assertTrue(unsupported.chapters.isEmpty())
        assertNull(unsupported.longestStreak)
        // The recurrence scan includes pre-selection rows, so a later cutoff does not
        // accidentally bypass the guard. An earlier endpoint stays unaffected.
        assertTrue(report(rows, local.copy(startEpochMs = rows.last().playedAtEpochMs)).calendarOrderUnsupported)
        assertFalse(report(rows, local.copy(endEpochMs = rows.first().playedAtEpochMs)).calendarOrderUnsupported)
        assertEquals(3, report(rows).plays)
        assertFalse(report(rows).calendarOrderUnsupported)
    }

    @Test fun emptyOrOutOfRangeDoesNotInventObservationBounds() {
        assertNull(report(emptyList()).firstArchiveDate)
        assertNull(report(previous, utc.copy(startEpochMs = epoch(3))).lastArchiveDate)
        val filtered = report(previous, utc.copy(minMsPlayed = 1_000_000))
        assertEquals(date(2), filtered.lastArchiveDate)
        assertEquals(0, filtered.musicDays)
        assertNull(filtered.longestStreak)
    }

    @Test fun cancellationInterruptsIndexAndProjectionBeforeWholeInputIsScanned() {
        val rows = List(4096) { play(it) }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            ListeningStories.index(rows, ZoneOffset.UTC) { if (++checks == 3) throw CancellationException() }
        }
        checks = 0
        val index = ListeningStories.index(rows, ZoneOffset.UTC)
        assertThrows(CancellationException::class.java) {
            index.report(utc) { if (++checks == 3) throw CancellationException() }
        }
        assertEquals(4096, index.report(utc).plays)
    }

    @Test fun blankAndNonCatalogTitlesCannotChangeTheIdentityOrHideAnEarlierDisplayName() {
        val rows = listOf(play(0, name = "Title"), play(1, name = null), play(2, name = "   "))
        assertEquals("Title", report(rows).chapters.single().topTrack?.track?.target?.displayTitle)
        assertNull(report(listOf(play(1, ms = 0)), utc.copy(minMsPlayed = 0)).chapters.single().topTrack)
    }
}
