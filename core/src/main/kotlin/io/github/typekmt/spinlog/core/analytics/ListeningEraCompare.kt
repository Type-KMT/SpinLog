package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.PriorityQueue
import kotlin.math.abs

/**
 * Compare the catalog-identified music in two chronologically separate calendar windows.
 * "Exclusive" applies only to the imported, filtered records with a valid catalog ID.
 * "First" means first recorded in the archive, not first heard. No playback/coverage is
 * inferred outside the rows. This does not modify rankings or deduplicate/rewrite source rows.
 */
object ListeningEraCompare {
    private const val MAX_MS = 86_400_000L
    private const val TRACK_URI_PREFIX = "spotify:track:"
    private const val MAX_DRIVERS = 8
    const val MAX_CATALOG_TRACKS = 100_000
    const val MAX_WINDOW_DAYS = 14_640L

    sealed interface Outcome {
        data object InvalidOrder : Outcome
        /** Exact attribution exceeded the supported window/identity working set; no approximation. */
        data object CapacityExceeded : Outcome
        data class Ready(val report: Report) : Outcome
    }

    data class Totals(val plays: Int, val durationMs: Long)
    data class Change(val deltaPlays: Int, val deltaMs: Long)

    /** Exact additive B−A change in qualified playback records, not causal attribution. */
    data class Reconciliation(
        val total: Change,
        val shownDrivers: Change,
        val otherIdentified: Change,
        val unidentified: Change
    )

    data class Reading(
        val window: CalendarRangeCompare.Window,
        val archivedRows: Int,
        val archivedDays: Int,
        val eligibleDays: Int,
        val total: Totals,
        /** Shared/exclusive are null if the other window has no evidence. */
        val shared: Totals?,
        val exclusive: Totals?,
        val unidentified: Totals,
        val identifiedTracks: Int
    ) {
        val known: Boolean get() = archivedRows > 0
        val calendarDays: Long get() = ChronoUnit.DAYS.between(window.start, window.endInclusive) + 1L
    }

    enum class Origin { FIRST_IN_ARCHIVE, RETURNED, SEEN_BEFORE }

    /** Local route evidence: the key is opaque. Do not publish it or add it to UI/diagnostic text. */
    data class Evidence(val recordHash: String, val epochMs: Long)

    data class TrackSide(val total: Totals, val first: Evidence, val last: Evidence)

    data class Driver(
        val track: DeepDiveTarget.Track,
        val a: TrackSide?,
        val b: TrackSide?,
        val origin: Origin?,
        val beforeB: Evidence?,
        val firstObservedInB: Evidence?,
        val daysSincePrevious: Long?
    ) {
        val deltaMs: Long get() = (b?.total?.durationMs ?: 0L) - (a?.total?.durationMs ?: 0L)
        val deltaPlays: Int get() = (b?.total?.plays ?: 0) - (a?.total?.plays ?: 0)
    }

    data class Report(
        val a: Reading,
        val b: Reading,
        /** These quantities are null rather than zero when either window is unobserved. */
        val sharedTracks: Int?,
        val newInArchive: Int?,
        val returned: Int?,
        val seenBefore: Int?,
        val drivers: List<Driver>,
        /** Newest evidenced return among all B tracks, even when outside the change shortlist. */
        val featuredReturn: Driver? = null
    ) {
        val comparable: Boolean get() = a.known && b.known
        val equalCalendarDays: Boolean get() = a.calendarDays == b.calendarDays
        val shownDrivers: Int get() = drivers.size

        val reconciliation: Reconciliation?
            get() {
                if (!comparable) return null
                // Each row can contribute to only one side. Count and time are bounded by
                // the list size and the 24-hour parser limit, so every signed sum fits.
                val total = Change(b.total.plays - a.total.plays, b.total.durationMs - a.total.durationMs)
                val shown = Change(drivers.sumOf { it.deltaPlays }, drivers.sumOf { it.deltaMs })
                val unidentified = Change(b.unidentified.plays - a.unidentified.plays,
                    b.unidentified.durationMs - a.unidentified.durationMs)
                val other = Change(
                    total.deltaPlays - shown.deltaPlays - unidentified.deltaPlays,
                    total.deltaMs - shown.deltaMs - unidentified.deltaMs
                )
                return Reconciliation(total, shown, other, unidentified)
            }
    }

    /**
     * Use the repository's immutable, deduplicated emission. Require A.end < B.start: a row
     * cannot create the appearance of a "shared listening era" by being counted twice.
     * Date windows intentionally replace ordinary dashboard start/end but retain duration
     * and music-video settings. Non-music rows can establish archive presence, never totals.
     */
    fun measure(
        records: List<NormalizedPlaybackRecord>,
        filters: AnalyticsFilter,
        request: CalendarRangeCompare.Request,
        checkCancellation: () -> Unit = {}
    ): Outcome {
        checkCancellation()
        if (request.a.endInclusive >= request.b.start) return Outcome.InvalidOrder
        if (listOf(request.a, request.b).any {
                ChronoUnit.DAYS.between(it.start, it.endInclusive) >= MAX_WINDOW_DAYS
            }
        ) return Outcome.CapacityExceeded
        val zone = filters.zoneId
        val a = WindowAggregate(request.a, zone)
        val b = WindowAggregate(request.b, zone)
        val tracks = HashMap<String, TrackAggregate>()
        val minimum = filters.minMsPlayed.coerceAtLeast(0L)
        // Cheap UTC ranges cover every legal ZoneOffset incl. historic zones. Exact membership
        // uses each row's local date, including midnight rollback and disjoint local days.
        var ascending = true
        var descending = true
        var lastInstant: Long? = null
        for ((i, r) in records.withIndex()) {
            if (i and 4095 == 0) checkCancellation()
            val time = r.playedAtEpochMs
            val previousInstant = lastInstant
            if (previousInstant != null) {
                if (time > previousInstant) descending = false
                if (time < previousInstant) ascending = false
            }
            lastInstant = time
            val maybeA = time in a.candidates
            val maybeB = time in b.candidates
            if (!maybeA && !maybeB) continue
            val day = localDate(time, zone)
            val side = when {
                maybeA && day >= request.a.start && day <= request.a.endInclusive -> a
                maybeB && day >= request.b.start && day <= request.b.endInclusive -> b
                else -> continue
            }
            side.archivedRows++
            side.archivedDays.add(day)
            if (!music(r, filters.includeVideoTracks) || r.msPlayed < minimum) continue
            side.eligibleDays.add(day)
            side.total.add(r)
            val id = catalogUri(r.spotifyTrackUri)
            if (id == null) {
                side.unidentified.add(r)
                continue
            }
            val track = tracks.getOrPut(id) {
                if (tracks.size >= MAX_CATALOG_TRACKS) return Outcome.CapacityExceeded
                TrackAggregate()
            }
            val group = if (side === a) track.a ?: SideAggregate().also { track.a = it }
                        else track.b ?: SideAggregate().also { track.b = it }
            group.add(r)
        }
        if (a.archivedRows == 0 || b.archivedRows == 0) {
            // Each side still exposes its own verified totals and known/unknown evidence.
            var checked = 0
            for (track in tracks.values) {
                if (++checked and 4095 == 0) checkCancellation()
                if (track.a != null) a.identifiedTracks++
                if (track.b != null) b.identifiedTracks++
            }
            return Outcome.Ready(
                Report(a.reading(comparable = false), b.reading(comparable = false), null, null, null, null, emptyList())
            )
        }

        // Freeze prior evidence at the *instant* of the first B record, not simply at
        // the first instant of B.start. A historical midnight rollback can put a later
        // instant on an earlier calendar date. Even short earlier rows count as evidence.
        // Room's usual newest-first feed uses a reverse view (no copy/sort).
        val chronological = when {
            ascending -> records
            descending -> records.asReversed()
            else -> {
                var comparisons = 0
                records.sortedWith { x, y ->
                    if (++comparisons and 4095 == 0) checkCancellation()
                    x.playedAtEpochMs.compareTo(y.playedAtEpochMs)
                }
            }
        }
        for ((i, r) in chronological.withIndex()) {
            if (i and 4095 == 0) checkCancellation()
            val time = r.playedAtEpochMs
            if (time > b.candidates.last) break
            if (!music(r, filters.includeVideoTracks)) continue
            val id = r.spotifyTrackUri?.trim() ?: continue
            val track = tracks[id] ?: continue
            if (track.b == null) continue
            val firstRecord = track.firstInB
            if (firstRecord != null) {
                if (time == firstRecord.playedAtEpochMs) track.firstInB = earliest(firstRecord, r)
                continue
            }

            if (time >= b.candidates.first && localDate(time, zone).let {
                    it >= request.b.start && it <= request.b.endInclusive
                }
            ) track.firstInB = r
            else track.previous = latest(track.previous, r)
        }

        var checked = 0
        var shared = 0
        var first = 0
        var returned = 0
        var seen = 0
        val heap = PriorityQueue(MAX_DRIVERS, driverOrder.reversed())
        var featured: RankedChange? = null
        for ((uri, track) in tracks) {
            if (++checked and 4095 == 0) checkCancellation()
            val ta = track.a
            val tb = track.b
            if (ta != null && tb != null) {
                shared++
                a.shared.add(ta.total)
                b.shared.add(tb.total)
            } else if (ta != null) {
                a.exclusive.add(ta.total)
            } else if (tb != null) {
                b.exclusive.add(tb.total)
            }
            if (ta != null) a.identifiedTracks++
            if (tb != null) b.identifiedTracks++

            var evidence: NormalizedPlaybackRecord? = null
            val origin = if (tb != null) {
                evidence = checkNotNull(track.firstInB ?: tb.first)
                val previous = track.previous
                if (previous == null) {
                    first++
                    Origin.FIRST_IN_ARCHIVE
                } else {
                    val days = ChronoUnit.DAYS.between(localDate(previous.playedAtEpochMs, zone),
                        localDate(evidence.playedAtEpochMs, zone))
                    track.gapDays = days.takeIf { it >= 0L }
                    if (days >= ListeningStories.RETURN_GAP_DAYS) {
                        returned++
                        Origin.RETURNED
                    } else {
                        seen++
                        Origin.SEEN_BEFORE
                    }
                }
            } else null

            val msDiff = (tb?.total?.ms ?: 0L) - (ta?.total?.ms ?: 0L)
            val playsDiff = (tb?.total?.plays ?: 0) - (ta?.total?.plays ?: 0)
            if (origin == Origin.RETURNED && evidence != null && evidence.recordHash.isNotBlank()) {
                val previous = featured
                val previousEnd = previous?.firstObservedInB?.playedAtEpochMs
                if (previousEnd == null || evidence.playedAtEpochMs > previousEnd ||
                    (evidence.playedAtEpochMs == previousEnd && uri < checkNotNull(previous).uri)
                ) {
                    featured = RankedChange(uri, track, origin, evidence, abs(msDiff), abs(playsDiff))
                }
            }
            if (msDiff != 0L || playsDiff != 0) {
                val candidate = RankedChange(uri, track, origin, evidence, abs(msDiff), abs(playsDiff))
                if (heap.size < MAX_DRIVERS) heap.add(candidate)
                else if (driverOrder.compare(candidate, heap.peek()) < 0) {
                    heap.poll()
                    heap.add(candidate)
                }
            }
        }

        val drivers = heap.toList().sortedWith(driverOrder).map { it.toDriver() }
        return Outcome.Ready(Report(a.reading(true), b.reading(true), shared, first, returned, seen, drivers,
            featured?.toDriver()))
    }

    private fun RankedChange.toDriver(): Driver {
        val track = aggregate
        val sample = (track.b?.label ?: track.a?.label) ?: error("Missing driver sample")
        return Driver(
            track = DeepDiveTarget.Track(sample.stableItemKey, sample.trackName?.trim()
                ?.takeIf { it.isNotEmpty() } ?: "タイトル不明",
                sample.artistName?.trim()?.takeIf { it.isNotEmpty() }),
            a = track.a?.toSide(),
            b = track.b?.toSide(),
            origin = origin,
            beforeB = track.previous?.evidence(),
            firstObservedInB = firstObservedInB?.evidence(),
            daysSincePrevious = track.gapDays
        )
    }

    private data class RankedChange(
        val uri: String,
        val aggregate: TrackAggregate,
        val origin: Origin?,
        val firstObservedInB: NormalizedPlaybackRecord?,
        val magnitudeMs: Long,
        val magnitudePlays: Int
    )

    private val driverOrder = compareByDescending<RankedChange> { it.magnitudeMs }
        .thenByDescending { it.magnitudePlays }.thenBy { it.uri }

    private class TrackAggregate {
        var a: SideAggregate? = null
        var b: SideAggregate? = null
        var previous: NormalizedPlaybackRecord? = null
        var firstInB: NormalizedPlaybackRecord? = null
        var gapDays: Long? = null
    }

    private class MutableTotal(var plays: Int = 0, var ms: Long = 0L) {
        fun add(row: NormalizedPlaybackRecord) { plays++; ms += row.msPlayed }
        fun add(other: MutableTotal) { plays += other.plays; ms += other.ms }
        fun value() = Totals(plays, ms)
    }

    private class SideAggregate {
        var first: NormalizedPlaybackRecord? = null
        var last: NormalizedPlaybackRecord? = null
        var label: NormalizedPlaybackRecord? = null
        val total = MutableTotal()

        fun add(row: NormalizedPlaybackRecord) {
            first = earliest(first, row)
            last = latest(last, row)
            val current = label
            label = when {
                current == null -> row
                row.trackName.isNullOrBlank() && !current.trackName.isNullOrBlank() -> current
                !row.trackName.isNullOrBlank() && current.trackName.isNullOrBlank() -> row
                else -> latest(current, row)
            }
            total.add(row)
        }

        fun toSide() = TrackSide(total.value(), checkNotNull(first).evidence(), checkNotNull(last).evidence())
    }

    private class WindowAggregate(val window: CalendarRangeCompare.Window, zone: ZoneId) {
        val candidates: LongRange = if (zone.rules.isFixedOffset) {
            window.instants(zone)
        } else {
            window.start.atStartOfDay().toInstant(ZoneOffset.MAX).toEpochMilli() until
                window.endInclusive.plusDays(1).atStartOfDay().toInstant(ZoneOffset.MIN).toEpochMilli()
        }
        var archivedRows = 0
        val archivedDays = HashSet<LocalDate>()
        val eligibleDays = HashSet<LocalDate>()
        var identifiedTracks = 0
        val total = MutableTotal()
        val shared = MutableTotal()
        val exclusive = MutableTotal()
        val unidentified = MutableTotal()

        fun reading(comparable: Boolean) = Reading(
            window, archivedRows, archivedDays.size, eligibleDays.size, total.value(),
            if (comparable) shared.value() else null,
            if (comparable) exclusive.value() else null,
            unidentified.value(), identifiedTracks
        )
    }

    private fun localDate(time: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

    private fun earliest(a: NormalizedPlaybackRecord?, b: NormalizedPlaybackRecord) =
        if (a == null || b.playedAtEpochMs < a.playedAtEpochMs ||
            (b.playedAtEpochMs == a.playedAtEpochMs && b.recordHash < a.recordHash)) b else a

    private fun latest(a: NormalizedPlaybackRecord?, b: NormalizedPlaybackRecord) =
        if (a == null || b.playedAtEpochMs > a.playedAtEpochMs ||
            (b.playedAtEpochMs == a.playedAtEpochMs && b.recordHash < a.recordHash)) b else a

    private fun NormalizedPlaybackRecord.evidence() = Evidence(recordHash, playedAtEpochMs)

    private fun music(row: NormalizedPlaybackRecord, includeVideo: Boolean) =
        row.msPlayed in 0L..MAX_MS && (row.mediaType == MediaType.TRACK ||
            (includeVideo && row.mediaType == MediaType.VIDEO_TRACK))

    /** Existing validated track URI shape; recognition does not build links or use a network. */
    private fun catalogUri(raw: String?): String? {
        val uri = raw?.trim() ?: return null
        if (!uri.startsWith(TRACK_URI_PREFIX) ||
            uri.length !in (TRACK_URI_PREFIX.length + 1)..(TRACK_URI_PREFIX.length + 64)
        ) return null
        for (i in TRACK_URI_PREFIX.length until uri.length) {
            val c = uri[i]
            if (c !in 'a'..'z' && c !in 'A'..'Z' && c !in '0'..'9') return null
        }
        return uri
    }
}
