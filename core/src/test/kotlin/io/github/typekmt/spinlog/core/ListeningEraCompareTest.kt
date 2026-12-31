package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.analytics.CalendarRangeCompare
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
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

class ListeningEraCompareTest {
    private val filter = AnalyticsFilter(zoneId = ZoneOffset.UTC)
    private val a = window("2025-01-01", "2025-01-02")
    private val b = window("2025-06-01", "2025-06-02")
    private val request = CalendarRangeCompare.Request(a, b)
    private fun window(a: String, b: String = a) =
        CalendarRangeCompare.Window(LocalDate.parse(a), LocalDate.parse(b))
    private fun epoch(day: String) = Instant.parse("${day}T00:00:00Z").toEpochMilli()
    private fun play(
        day: String, id: String?, ms: Long = 45_000, media: MediaType = MediaType.TRACK,
        raw: String? = id?.let { "spotify:track:$it" }, title: String? = id,
        hash: String = "synthetic-$day-$id-$ms"
    ) = NormalizedPlaybackRecord(
        hash, epoch(day), ms, media, title, "合成歌手", "合成盤", raw,
        null, null, null, null, null, null, "synthetic", DeviceFamily.ANDROID,
        null, null, null, null, null, null, false
    )

    private fun measure(
        rows: List<NormalizedPlaybackRecord>, f: AnalyticsFilter = filter, r: CalendarRangeCompare.Request = request
    ) = (ListeningEraCompare.measure(rows, f, r) as ListeningEraCompare.Outcome.Ready).report
    private fun t(plays: Int, ms: Long) = ListeningEraCompare.Totals(plays, ms)

    @Test fun featureShowsNewestEvidenceEvenOutsideTheChangeShortlist() {
        val rows = listOf(
            play("2025-01-01", "OlderReturn"), play("2025-01-01", "QuietReturn"),
            play("2025-06-01", "OlderReturn"), play("2025-06-02", "QuietReturn")
        ) + List(12) { play("2025-06-02", "Heavy$it", 300_000) }
        val result = measure(rows.shuffled(Random(8921)))
        assertEquals(2, result.returned)
        assertTrue(result.drivers.none { it.track.displayTitle == "QuietReturn" })
        assertEquals("QuietReturn", result.featuredReturn?.track?.displayTitle)
        assertEquals(0L, result.featuredReturn?.deltaMs)
        assertEquals(epoch("2025-06-02"), result.featuredReturn?.firstObservedInB?.epochMs)
    }

    @Test fun goldenPartitionAndObservedOriginPreserveAllTimeAndRows() {
        val rows = listOf(
            play("2025-01-01", "Shared", 60_000), play("2025-01-02", "OnlyA", 55_000),
            play("2025-01-02", null, 35_000), play("2025-06-01", "Shared", 90_000),
            play("2025-06-02", "OnlyB", 80_000), play("2025-06-02", "Seen", 50_000),
            play("2025-06-01", "Bad", raw = "https://invalid.example/"),
            play("2025-05-31", "Seen", 5_000)
        )
        val r = measure(rows)
        assertTrue(r.comparable)
        assertTrue(r.equalCalendarDays)
        assertEquals(2, r.a.archivedDays)
        assertEquals(t(3, 150_000), r.a.total)
        assertEquals(t(1, 60_000), r.a.shared)
        assertEquals(t(1, 55_000), r.a.exclusive)
        assertEquals(t(1, 35_000), r.a.unidentified)
        assertEquals(t(4, 265_000), r.b.total)
        assertEquals(t(1, 90_000), r.b.shared)
        assertEquals(t(2, 130_000), r.b.exclusive)
        assertEquals(t(1, 45_000), r.b.unidentified)
        assertEquals(1, r.sharedTracks)
        assertEquals(1, r.newInArchive)
        assertEquals(1, r.returned)
        assertEquals(1, r.seenBefore)
        assertEquals(listOf("OnlyB", "OnlyA", "Seen", "Shared"), r.drivers.map { it.track.displayTitle })
        val seen = r.drivers.single { it.track.displayTitle == "Seen" }
        assertEquals(ListeningEraCompare.Origin.SEEN_BEFORE, seen.origin)
        assertEquals(2L, seen.daysSincePrevious)
        assertEquals("synthetic-2025-05-31-Seen-5000", seen.beforeB?.recordHash)
        assertEquals(50_000L, seen.deltaMs)
        for (side in listOf(r.a, r.b)) {
            assertEquals(side.total.plays, side.shared!!.plays + side.exclusive!!.plays + side.unidentified.plays)
            assertEquals(side.total.durationMs, side.shared!!.durationMs + side.exclusive!!.durationMs + side.unidentified.durationMs)
        }
    }

    @Test fun observedFilteredZeroIsNotAnUnobservedWindow() {
        val row = play("2025-06-02", "OnlyB")
        val unknown = measure(listOf(row))
        assertFalse(unknown.comparable)
        assertFalse(unknown.a.known)
        assertTrue(unknown.b.known)
        assertNull(unknown.sharedTracks)
        assertNull(unknown.newInArchive)
        assertNull(unknown.b.exclusive)
        assertTrue(unknown.drivers.isEmpty())

        val filtered = measure(listOf(row, play("2025-01-01", null, media = MediaType.PODCAST)))
        assertTrue(filtered.comparable)
        assertEquals(1, filtered.a.archivedRows)
        assertEquals(0, filtered.a.eligibleDays)
        assertEquals(t(0, 0), filtered.a.total)
        assertEquals(t(1, 45_000), filtered.b.exclusive)
        assertEquals(1, filtered.newInArchive)
    }

    @Test fun normalScopeDateLimitsAreReplacedButMinimumAndMusicMediaArePreserved() {
        val rows = listOf(
            play("2025-01-02", "Same", media = MediaType.VIDEO_TRACK),
            play("2025-06-01", "Same", ms = 0),
            play("2025-06-02", "Podcast", media = MediaType.PODCAST)
        )
        val f = filter.copy(startEpochMs = Long.MAX_VALUE, endEpochMs = Long.MIN_VALUE,
            includePodcasts = true, includeVideoTracks = false, minMsPlayed = 0L)
        val r = measure(rows, f)
        assertEquals(t(0, 0), r.a.total)
        assertEquals(t(1, 0), r.b.total)
        assertEquals(1, r.b.eligibleDays)
        assertEquals(1, r.newInArchive)
        assertEquals(1, r.drivers.single().deltaPlays)
    }

    @Test fun rejectsIntersectingAndReversedWindowsRatherThanInventingOverlap() {
        val overlap = CalendarRangeCompare.Request(a, window("2025-01-02", "2025-01-03"))
        assertEquals(ListeningEraCompare.Outcome.InvalidOrder, ListeningEraCompare.measure(emptyList(), filter, overlap))
        assertEquals(ListeningEraCompare.Outcome.InvalidOrder, ListeningEraCompare.measure(emptyList(), filter,
            CalendarRangeCompare.Request(b, a)))
    }

    @Test fun acceptsUnequalPeriodsWithoutNormalizingMisleadingRates() {
        val r = measure(listOf(play("2025-01-01", "A"), play("2025-06-01", "B")),
            r = CalendarRangeCompare.Request(a, window("2025-06-01")))
        assertFalse(r.equalCalendarDays)
        assertEquals(2L, r.a.calendarDays)
        assertEquals(1L, r.b.calendarDays)
        assertEquals(r.a.total, r.b.total)
    }

    @Test fun recordsBeforeEitherWindowAndFirstShortBRecordAreEvidenceNotEligibleTotals() {
        val rows = listOf(
            play("2024-12-01", "X", 12_000), play("2025-01-01", "Control"),
            play("2025-06-01", "X", 500), play("2025-06-02", "X", 85_000)
        )
        val driver = measure(rows).drivers.single { it.track.displayTitle == "X" }
        assertEquals(t(1, 85_000), driver.b?.total)
        assertEquals(epoch("2025-06-02"), driver.b?.first?.epochMs)
        assertEquals(epoch("2025-06-01"), driver.firstObservedInB?.epochMs)
        assertEquals(epoch("2024-12-01"), driver.beforeB?.epochMs)
        assertEquals(ListeningEraCompare.Origin.RETURNED, driver.origin)
    }

    @Test fun caseSensitiveStrictCatalogIdNeverUsesSameTitleOrAlternateMediaUri() {
        val rows = listOf(play("2025-01-01", "A", title = "同名"),
            play("2025-06-01", "a", title = "同名"),
            play("2025-01-02", "ignored", raw = "spotify:episode:a"),
            play("2025-06-02", "A", raw = " spotify:track:A "))
        val r = measure(rows)
        assertEquals(1, r.sharedTracks)
        assertEquals(1, r.newInArchive)
        assertEquals(t(1, 45_000), r.a.unidentified)
        val first = r.drivers.single()
        assertEquals(ListeningEraCompare.Origin.FIRST_IN_ARCHIVE, first.origin)
        assertEquals("U:15:spotify:track:a", first.track.itemKey)
    }

    @Test fun firstWinsOnlyWithNoEarlierEvidenceAndExactNinetyDayGapReturns() {
        val rows = listOf(
            play("2025-01-01", "Control"),
            play("2025-03-03", "Cutoff", 1), play("2025-06-01", "Cutoff"),
            play("2025-03-04", "Later", 1), play("2025-06-01", "Later"),
            play("2025-06-02", "First")
        )
        val r = measure(rows)
        assertEquals(1, r.newInArchive)
        assertEquals(1, r.returned)
        assertEquals(1, r.seenBefore)
        assertEquals(90L, r.drivers.single { it.track.displayTitle == "Cutoff" }.daysSincePrevious)
        assertEquals(89L, r.drivers.single { it.track.displayTitle == "Later" }.daysSincePrevious)
    }

    @Test fun historicalMidnightRollbackUsesLocalMembershipButTrueInstantChronology() {
        val zone = ZoneId.of("America/Goose_Bay")
        val local = filter.copy(zoneId = zone)
        val windows = CalendarRangeCompare.Request(window("2009-10-31"), window("2009-11-01"))
        fun at(ts: String, ms: Long, hash: String) = play("2009-11-01", "A", ms, hash = hash)
            .copy(playedAtEpochMs = Instant.parse(ts).toEpochMilli())
        val rows = listOf(
            at("2009-11-01T03:00:00Z", 60_000, "first-nov"),
            at("2009-11-01T03:30:00Z", 40_000, "late-oct"),
            at("2009-11-01T04:00:00Z", 50_000, "second-nov")
        )
        val result = measure(rows, local, windows)
        assertEquals(t(1, 40_000), result.a.total)
        assertEquals(t(2, 110_000), result.b.total)
        assertEquals(1, result.a.archivedDays)
        assertEquals(1, result.b.archivedDays)
        assertEquals(1, result.newInArchive)
        assertEquals("first-nov", result.drivers.single().firstObservedInB?.recordHash)
        assertNull(result.drivers.single().beforeB)
        val earlier = at("2009-11-01T02:59:59.999Z", 30_000, "actual-earlier")
        val withEarlier = measure(rows + earlier, local, windows).drivers.single()
        assertEquals("actual-earlier", withEarlier.beforeB?.recordHash)
        assertEquals(1L, withEarlier.daysSincePrevious)
    }

    @Test fun localYearRolloverAndFinalMillisecondAreInclusive() {
        val windows = CalendarRangeCompare.Request(window("2025-12-31"), window("2026-01-01"))
        val tokyo = filter.copy(zoneId = ZoneId.of("Asia/Tokyo"))
        val next = Instant.parse("2025-12-31T15:00:00Z").toEpochMilli()
        val last = Instant.parse("2026-01-01T14:59:59.999Z").toEpochMilli()
        val sample = play("2026-01-01", "A")
        val entries = listOf(next - 1, next, last, last + 1).mapIndexed { i, time ->
            sample.copy(recordHash = "fixture-$i", playedAtEpochMs = time)
        }
        assertEquals(t(1, 45_000), measure(entries, tokyo, windows).a.total)
        val result = measure(entries, tokyo, windows)
        assertEquals(t(2, 90_000), result.b.total)
        assertEquals("fixture-2", result.drivers.single().b?.last?.recordHash)
    }

    @Test fun boundedDriverTiesDoNotDependOnInputOrderAndTotalsNotCapped() {
        val rows = listOf(play("2025-01-01", "Control", 31_000)) +
            (0..24).map { play("2025-06-01", "X${it.toString().padStart(2, '0')}", 60_000) }
        val sorted = measure(rows)
        assertEquals(8, sorted.drivers.size)
        assertEquals(25, sorted.newInArchive)
        assertEquals(25, sorted.b.identifiedTracks)
        assertEquals(t(25, 1_500_000), sorted.b.exclusive)
        assertEquals(sorted, measure(rows.asReversed()))
        assertEquals(sorted, measure(rows.shuffled(Random(42))))
    }

    @Test fun noUnchangedDriverAndTieProofHashesStable() {
        val rows = listOf(play("2025-01-01","A", 60_000),
            play("2025-06-02","A", 60_000), play("2025-01-01","B", hash="second"),
            play("2025-01-01","B", hash="first"), play("2025-06-02","B", 120_000))
        val report = measure(rows)
        assertEquals(listOf("B"), report.drivers.map { it.track.displayTitle })
        assertEquals("first", report.drivers.single().a?.first?.recordHash)
        assertEquals("first", report.drivers.single().a?.last?.recordHash)
        assertEquals("first", report.drivers.single().beforeB?.recordHash)
    }

    @Test fun displayedDriversOtherTracksAndUnidentifiedReconcileExactly() {
        val rows = listOf(play("2025-01-01", "Control", 80_000), play("2025-01-01", null, 30_000),
            play("2025-06-02", null, 31_001)) +
            List(10) { play("2025-06-02", "B$it", 40_000) }
        val r = measure(rows)
        val diff = r.reconciliation!!
        assertEquals(ListeningEraCompare.Change(9, 321_001), diff.total)
        assertEquals(ListeningEraCompare.Change(6, 200_000), diff.shownDrivers)
        assertEquals(ListeningEraCompare.Change(3, 120_000), diff.otherIdentified)
        assertEquals(ListeningEraCompare.Change(0, 1_001), diff.unidentified)
        assertNull(measure(rows.filter { it.playedAtEpochMs in epoch("2025-06-01")..epoch("2025-06-02") }).reconciliation)
    }

    @Test fun partitionsAgreeWithAnIndependentSyntheticReferenceAcrossMixedWindows() {
        repeat(100) { seed ->
            val rng = Random(seed)
            val dates = listOf("2024-11-01", "2025-01-01", "2025-01-02", "2025-03-01", "2025-06-01", "2025-06-02")
            val rows = List(rng.nextInt(8, 160)) { i ->
                val d = dates.random(rng)
                val id = if (rng.nextInt(5) == 0) null else rng.nextInt(8).toString()
                play(d, id, rng.nextLong(0, 150_000), MediaType.entries.random(rng), hash = "random-$seed-$i")
            }
            val scope = filter.copy(minMsPlayed = rng.nextLong(0, 100_000), includeVideoTracks = rng.nextBoolean())
            val r = measure(rows.shuffled(rng), scope)
            fun qualify(window: CalendarRangeCompare.Window) = rows.filter { row ->
                val date = Instant.ofEpochMilli(row.playedAtEpochMs).atOffset(ZoneOffset.UTC).toLocalDate()
                date in window.start..window.endInclusive && row.msPlayed >= scope.minMsPlayed &&
                    (row.mediaType == MediaType.TRACK || (scope.includeVideoTracks && row.mediaType == MediaType.VIDEO_TRACK))
            }
            val af = qualify(a)
            val bf = qualify(b)
            val at = af.mapNotNull { it.spotifyTrackUri }.toSet()
            val bt = bf.mapNotNull { it.spotifyTrackUri }.toSet()
            val both = at intersect bt
            fun totals(rows: List<NormalizedPlaybackRecord>) = t(rows.size, rows.sumOf { it.msPlayed })
            assertEquals(totals(af), r.a.total)
            assertEquals(totals(bf), r.b.total)
            if (r.comparable) {
                assertEquals(both.size, r.sharedTracks)
                assertEquals(totals(af.filter { it.spotifyTrackUri in both }), r.a.shared)
                assertEquals(totals(bf.filter { it.spotifyTrackUri != null && it.spotifyTrackUri !in both }), r.b.exclusive)
                assertEquals(bt.size, r.newInArchive!! + r.returned!! + r.seenBefore!!)
                val x = r.reconciliation!!
                assertEquals(x.total.deltaMs, x.shownDrivers.deltaMs + x.otherIdentified.deltaMs + x.unidentified.deltaMs)
                assertEquals(x.total.deltaPlays, x.shownDrivers.deltaPlays + x.otherIdentified.deltaPlays + x.unidentified.deltaPlays)
            } else {
                assertTrue(r.drivers.isEmpty())
                assertNull(r.b.exclusive)
            }
        }
    }

    @Test fun refusesPathologicalCatalogRatherThanReturningPartialTotals() {
        val size = ListeningEraCompare.MAX_CATALOG_TRACKS
        val rows = List(size + 2) { i ->
            when (i) {
                0 -> play("2025-01-01", "Fixture0")
                else -> play("2025-06-01", "Fixture${i - 1}")
            }
        }
        val accepted = measure(rows.subList(0, size + 1))
        assertEquals(size, accepted.b.identifiedTracks)
        assertEquals(size, accepted.b.total.plays)
        assertEquals(1, accepted.sharedTracks)
        assertEquals(ListeningEraCompare.Outcome.CapacityExceeded, ListeningEraCompare.measure(rows, filter, request))
    }

    @Test fun refusesExcessivelyWideCalendarWithoutAllocatingRows() {
        val first = LocalDate.of(1900, 1, 1)
        val sixtyYears = CalendarRangeCompare.Window(first, first.plusYears(60))
        assertEquals(ListeningEraCompare.Outcome.CapacityExceeded, ListeningEraCompare.measure(
            emptyList(), filter, CalendarRangeCompare.Request(sixtyYears, b)
        ))
        val limit = ListeningEraCompare.MAX_WINDOW_DAYS
        val maximum = CalendarRangeCompare.Window(first, first.plusDays(limit - 1L))
        assertEquals(limit, measure(emptyList(), r = CalendarRangeCompare.Request(maximum, b)).a.calendarDays)
    }

    @Test fun cooperativeCancellationCanStopWorkDuringArchiveScan() {
        val rows = List(9000) { play("2025-06-02","X", hash="synthetic-$it") }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            ListeningEraCompare.measure(rows, filter, request) { if (++checks == 3) throw CancellationException() }
        }
    }
}
