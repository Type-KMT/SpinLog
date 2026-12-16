package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Dates are interpreted in the viewing time zone, not UTC. */
object CalendarRangeCompare {
    private val ISO_DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    data class Window(val start: LocalDate, val endInclusive: LocalDate) {
        init {
            require(start.year in 1..9999 && endInclusive.year in 1..9999 && start <= endInclusive)
        }

        internal fun instants(zoneId: ZoneId) =
            start.atStartOfDay(zoneId).toInstant().toEpochMilli() until
                endInclusive.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
    }

    data class Request(val a: Window, val b: Window)
    data class Reading(val observedRows: Int, val plays: Int, val durationMs: Long) {
        val known: Boolean get() = observedRows > 0
    }

    data class Difference(val plays: Int, val durationMs: Long)
    data class Report(val a: Reading, val b: Reading) {
        val difference: Difference?
            get() = if (!a.known || !b.known) null
            else Difference(b.plays - a.plays, b.durationMs - a.durationMs)
    }

    fun parse(start: String, end: String): Window? {
        if (!ISO_DATE.matches(start) || !ISO_DATE.matches(end)) return null
        return runCatching { Window(LocalDate.parse(start), LocalDate.parse(end)) }.getOrNull()
    }

    /** Explicit windows replace ordinary dashboard date limits but keep its media/minimum filters. */
    suspend fun measure(
        records: List<NormalizedPlaybackRecord>,
        filters: AnalyticsFilter,
        request: Request
    ): Report {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val zone = filters.zoneId
        val fixed = zone.rules.isFixedOffset
        val aRange = if (fixed) request.a.instants(zone) else candidateInstants(request.a)
        val bRange = if (fixed) request.b.instants(zone) else candidateInstants(request.b)
        val rules = filters.copy(startEpochMs = null, endEpochMs = null)
        val a = Accumulator()
        val b = Accumulator()
        records.forEachIndexed { index, row ->
            if ((index and 4095) == 0) ctx.ensureActive()
            val ts = row.playedAtEpochMs
            val maybeA = ts in aRange
            val maybeB = ts in bRange
            if (!maybeA && !maybeB) return@forEachIndexed
            // A midnight rollback can split a local date into two disjoint instant ranges.
            val date = if (fixed) null else Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
            val inA = maybeA && (date == null || date in request.a.start..request.a.endInclusive)
            val inB = maybeB && (date == null || date in request.b.start..request.b.endInclusive)
            if (inA || inB) {
                val qualifies = row.matchesFilter(rules)
                if (inA) a.add(row, qualifies)
                if (inB) b.add(row, qualifies)
            }
        }
        return Report(a.finish(), b.finish())
    }

    private fun candidateInstants(window: Window): LongRange {
        // The widest permitted ZoneOffset is ±18h; this is a cheap superset even in
        // zones with historical date reversals. Exact membership is checked above.
        val utc = window.instants(ZoneOffset.UTC)
        val leeway = 18 * 3_600_000L
        return (utc.first - leeway)..(utc.last + leeway)
    }

    private class Accumulator(
        var observed: Int = 0, var plays: Int = 0, var duration: Long = 0L
    ) {
        fun add(row: NormalizedPlaybackRecord, qualifies: Boolean) {
            observed++
            if (qualifies) {
                plays++
                duration = Math.addExact(duration, row.msPlayed)
            }
        }
        fun finish() = Reading(observed, plays, duration)
    }
}
