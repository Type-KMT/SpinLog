package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.alias.AliasTarget
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.zone.ZoneOffsetTransition
import java.util.ArrayDeque

/** Journal insights from the imported archive only. No gaps or preferences are inferred. */
object ListeningStories {
    const val RETURN_GAP_DAYS = 90L
    const val PRIOR_TRACK_DAYS = 3
    const val FOLLOW_UP_DAYS = 28
    private const val RETURN_MIN_MS = 30_000L
    private const val MAX_RETURNS = 4
    private const val MAX_YEARS = 12
    private const val MAX_PLAY_MS = 86_400_000L

    data class Track(val target: DeepDiveTarget.Track, val aliasTarget: AliasTarget?)

    data class Streak(val first: LocalDate, val last: LocalDate) {
        val days: Long get() = last.toEpochDay() - first.toEpochDay() + 1L
    }

    data class FollowUp(
        val through: LocalDate,
        val fullWindowElapsed: Boolean,
        val musicDays: Int,
        val trackDays: Int
    )

    data class MomentEvidence(val epochMs: Long, val recordHash: String)

    data class Return(
        val track: Track,
        val previous: LocalDate,
        val date: LocalDate,
        val gapDays: Long,
        /** Null when there was no later calendar day in the observable selected range. */
        val followUp: FollowUp?,
        val previousEvidence: MomentEvidence? = null,
        val returnEvidence: MomentEvidence? = null
    )

    data class TopTrack(val track: Track, val plays: Int, val durationMs: Long)

    data class Chapter(
        val year: Int,
        val plays: Int,
        val durationMs: Long,
        val musicDays: Int,
        val partialYear: Boolean,
        val topTrack: TopTrack?
    )

    data class Report(
        val filter: AnalyticsFilter,
        val firstArchiveDate: LocalDate?,
        val lastArchiveDate: LocalDate?,
        val musicDays: Int,
        val plays: Int,
        val withoutTrackUri: Int,
        val recentStreak: Streak?,
        val longestStreak: Streak?,
        val totalReturns: Int,
        val returns: List<Return>,
        val totalChapters: Int,
        val chapters: List<Chapter>,
        val calendarOrderUnsupported: Boolean = false
    ) {
        val returnMinimumMs: Long get() = maxOf(RETURN_MIN_MS, filter.minMsPlayed)
    }

    /**
     * One instance per immutable archive emission and zone. Room emits newest-first; use a
     * reversed view without copying. Sort arbitrary fixture order once rather than each report.
     */
    fun index(
        records: List<NormalizedPlaybackRecord>,
        zoneId: ZoneId,
        checkCancellation: () -> Unit = {}
    ): Index {
        checkCancellation()
        var ascending = true
        var descending = true
        for (i in 1 until records.size) {
            if (i and 1023 == 0) checkCancellation()
            val a = records[i - 1].playedAtEpochMs
            val b = records[i].playedAtEpochMs
            if (a > b) ascending = false
            if (a < b) descending = false
            if (!ascending && !descending) break
        }
        val chronological = when {
            ascending -> records
            descending -> records.asReversed()
            else -> {
                var compares = 0
                records.sortedWith { a, b ->
                    if (++compares and 1023 == 0) checkCancellation()
                    a.playedAtEpochMs.compareTo(b.playedAtEpochMs)
                }
            }
        }
        return Index(chronological, zoneId)
    }

    class Index internal constructor(
        private val chronological: List<NormalizedPlaybackRecord>,
        private val zone: ZoneId
    ) {
        /**
         * Run on a background dispatcher; cache per effective filter in the current projection.
         * O(N + chronological music days) on the Room path, O(K + Y) auxiliary storage, where
         * K is distinct catalog tracks and Y tracks in the currently accumulating year.
         * The result keeps at most four returns and twelve chapters, never raw events.
         */
        fun report(filter: AnalyticsFilter, checkCancellation: () -> Unit = {}): Report {
            checkCancellation()
            require(filter.zoneId == zone) { "Create a journal index in the selected zone" }
            val first = chronological.firstOrNull()?.playedAtEpochMs
            val last = chronological.lastOrNull()?.playedAtEpochMs
            val start = maxOf(first ?: Long.MAX_VALUE, filter.startEpochMs ?: Long.MIN_VALUE)
            val end = minOf(last ?: Long.MIN_VALUE, filter.endEpochMs ?: Long.MAX_VALUE)
            if (start > end) return Report(
                filter, null, null, 0, 0, 0, null, null, 0, emptyList(), 0, emptyList()
            )

            val firstDate = day(start, zone)
            val lastDate = day(end, zone)
            // A few historical rules moved the civil date backward after local midnight.
            // Streaks and grouping below assume chronological rows have nondecreasing
            // civil dates; refuse to report in that interval instead of inventing facts.
            // Include older archive rows, since gap detection looks before the UI selection.
            if (calendarReverses(zone, checkNotNull(first), end, checkCancellation)) return Report(
                filter, firstDate, lastDate, 0, 0, 0, null, null, 0, emptyList(), 0, emptyList(),
                calendarOrderUnsupported = true
            )
            val dayCursor = DayCursor(zone)
            val tracks = HashMap<String, TrackState>()
            val latest = ArrayList<ReturnSeed>(MAX_RETURNS + 1)
            val chapters = ArrayDeque<Chapter>(MAX_YEARS)
            val minimum = maxOf(0L, filter.minMsPlayed)
            val returnMinimum = maxOf(RETURN_MIN_MS, minimum)
            var musicDays = 0
            var plays = 0
            var noUri = 0
            var returnCount = 0
            var yearCount = 0
            var streakStart: LocalDate? = null
            var streakEnd: LocalDate? = null
            var longest: Streak? = null
            var year: YearAccumulator? = null

            fun finishStreak() {
                val a = streakStart ?: return
                val b = streakEnd ?: return
                val finished = Streak(a, b)
                if (finished.days > (longest?.days ?: 0L)) longest = finished
            }

            fun finishYear() {
                val value = year ?: return
                yearCount++
                if (chapters.size == MAX_YEARS) chapters.removeFirst()
                chapters.addLast(value.finish(start, end, zone, checkCancellation))
            }

            for (i in chronological.indices) {
                if (i and 1023 == 0) checkCancellation()
                val r = chronological[i]
                val whenMs = r.playedAtEpochMs
                if (whenMs > end) break
                if (!music(r, filter)) continue
                val uri = catalogTrackUri(r.spotifyTrackUri)
                val date = dayCursor.at(whenMs)
                val dayKey = date.toEpochDay()

                // Even sub-threshold rows may shorten the observed gap. Rows without a
                // verified catalog track URI can count toward music activity, never a reunion.
                if (uri != null) {
                    val state = tracks.getOrPut(uri) { TrackState() }
                    if (dayKey != state.lastSeen) {
                        state.beforeToday = state.lastSeen
                        state.lastSeen = dayKey
                    }
                    if (r.msPlayed >= returnMinimum && state.lastQualifyingDay != dayKey) {
                        val previous = state.beforeToday
                        if (whenMs >= start && previous != null &&
                            dayKey - previous >= RETURN_GAP_DAYS && state.priorDays >= PRIOR_TRACK_DAYS
                        ) {
                            returnCount++
                            latest.add(ReturnSeed(uri, r, previous, dayKey))
                            latest.sortWith(returnOrder)
                            if (latest.size > MAX_RETURNS) latest.removeAt(latest.lastIndex)
                        }
                        state.lastQualifyingDay = dayKey
                        state.priorDays++
                    } else if (latest.any { it.dayKey == dayKey && it.uri == uri } &&
                        r.msPlayed >= returnMinimum && whenMs >= start
                    ) {
                        // Resolve competing labels at the same timestamp without retaining rows.
                        val candidate = latest.first { it.dayKey == dayKey && it.uri == uri }
                        if (whenMs == candidate.row.playedAtEpochMs && betterLabel(r, candidate.row)) {
                            candidate.row = r
                        }
                    }
                }
                if (whenMs < start || r.msPlayed < minimum) continue
                plays++
                if (uri == null) noUri++
                if (date != streakEnd) {
                    musicDays++
                    if (streakEnd?.plusDays(1) != date) {
                        finishStreak()
                        streakStart = date
                    }
                    streakEnd = date
                }
                if (year?.year != date.year) {
                    finishYear()
                    year = YearAccumulator(date.year)
                }
                year.add(uri, r, dayKey)
            }
            finishStreak()
            finishYear()
            return Report(
                filter, firstDate, lastDate, musicDays, plays, noUri,
                streakStart?.let { Streak(it, requireNotNull(streakEnd)) }, longest,
                returnCount, followUp(latest, end, lastDate, filter, returnMinimum, checkCancellation),
                yearCount, chapters.toList().asReversed()
            )
        }

        /** At most four 28-day windows. Seek to each window; never scan the unrelated interval between them. */
        private fun followUp(
            seeds: List<ReturnSeed>,
            end: Long,
            lastDate: LocalDate,
            filter: AnalyticsFilter,
            minimum: Long,
            checkCancellation: () -> Unit
        ): List<Return> {
            return seeds.map { item ->
                checkCancellation()
                val date = LocalDate.ofEpochDay(item.dayKey)
                val followEnd = date.plusDays(FOLLOW_UP_DAYS.toLong())
                val through = minOf(followEnd, lastDate)
                val follow = if (through == date) null else {
                    val first = epochStart(date.plusDays(1), zone)
                    val last = minOf(end, epochEnd(followEnd, zone))
                    var i = lowerBound(first)
                    var observedDays = 0
                    var trackDays = 0
                    val cursor = DayCursor(zone)
                    while (i < chronological.size) {
                        if (i and 1023 == 0) checkCancellation()
                        val r = chronological[i++]
                        if (r.playedAtEpochMs > last) break
                        if (!music(r, filter) || r.msPlayed < minimum) continue
                        val offset = cursor.at(r.playedAtEpochMs).toEpochDay() - item.dayKey
                        if (offset in 1L..FOLLOW_UP_DAYS.toLong()) {
                            val bit = 1 shl (offset.toInt() - 1)
                            observedDays = observedDays or bit
                            if (catalogTrackUri(r.spotifyTrackUri) == item.uri) trackDays = trackDays or bit
                        }
                    }
                    FollowUp(
                        through, end >= epochEnd(followEnd, zone),
                        Integer.bitCount(observedDays), Integer.bitCount(trackDays)
                    )
                }
                val previousDay = LocalDate.ofEpochDay(item.previous)
                Return(
                    label(item.row), previousDay, date, item.dayKey - item.previous, follow,
                    lastEvidenceOnDay(previousDay, item.uri, filter, checkCancellation),
                    item.row.takeIf { it.recordHash.isNotBlank() }?.let {
                        MomentEvidence(it.playedAtEpochMs, it.recordHash)
                    }
                )
            }
        }

        // Only the requested day for each displayed reunion is searched, never the full gap.
        // The report has already failed closed for a reversal of local dates.
        private fun lastEvidenceOnDay(
            date: LocalDate,
            uri: String,
            filter: AnalyticsFilter,
            checkCancellation: () -> Unit
        ): MomentEvidence? {
            val start = epochStart(date, zone)
            val end = epochEnd(date, zone)
            if (end < start) return null
            var i = if (end == Long.MAX_VALUE) chronological.lastIndex else lowerBound(end + 1L) - 1
            var best: NormalizedPlaybackRecord? = null
            while (i >= 0) {
                if ((i and 1023) == 0) checkCancellation()
                val row = chronological[i--]
                val time = row.playedAtEpochMs
                if (time < start || (best != null && time < best.playedAtEpochMs)) break
                if (day(time, zone) != date || !music(row, filter) || catalogTrackUri(row.spotifyTrackUri) != uri) continue
                // Do not substitute midnight or an older valid hash for the latest event.
                if (best == null || (row.recordHash.isNotBlank() &&
                    (best.recordHash.isBlank() || row.recordHash < best.recordHash))) best = row
            }
            return best?.takeIf { it.recordHash.isNotBlank() }?.let { MomentEvidence(it.playedAtEpochMs, it.recordHash) }
        }

        private fun lowerBound(epoch: Long): Int {
            var lo = 0
            var hi = chronological.size
            while (lo < hi) {
                val mid = lo + (hi - lo) / 2
                if (chronological[mid].playedAtEpochMs < epoch) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }

    private class TrackState(
        var lastSeen: Long? = null,
        var beforeToday: Long? = null,
        var lastQualifyingDay: Long? = null,
        var priorDays: Int = 0
    )

    private data class ReturnSeed(
        val uri: String, var row: NormalizedPlaybackRecord, val previous: Long, val dayKey: Long
    )

    private val returnOrder = compareByDescending<ReturnSeed> { it.dayKey }
        .thenByDescending { it.dayKey - it.previous }.thenBy { it.uri }

    private class YearAccumulator(val year: Int) {
        private data class Leader(
            var row: NormalizedPlaybackRecord, var plays: Int = 0, var ms: Long = 0L
        )

        private val counts = HashMap<String, Leader>()
        private var previousDay: Long? = null
        private var musicDays = 0
        private var durationMs = 0L
        private var plays = 0

        fun add(uri: String?, row: NormalizedPlaybackRecord, day: Long) {
            if (day != previousDay) {
                musicDays++
                previousDay = day
            }
            plays++
            durationMs += row.msPlayed
            if (uri != null) {
                val group = counts.getOrPut(uri) { Leader(row) }
                group.plays++
                group.ms += row.msPlayed
                if ((!row.trackName.isNullOrBlank() && group.row.trackName.isNullOrBlank()) ||
                    (row.trackName.isNullOrBlank() == group.row.trackName.isNullOrBlank() &&
                    row.playedAtEpochMs > group.row.playedAtEpochMs) ||
                    (row.playedAtEpochMs == group.row.playedAtEpochMs && betterLabel(row, group.row))
                ) group.row = row
            }
        }

        fun finish(start: Long, end: Long, zone: ZoneId, checkCancellation: () -> Unit): Chapter {
            val order = compareByDescending<Map.Entry<String, Leader>> { it.value.ms }
                .thenByDescending { it.value.plays }.thenBy { it.key }
            var best: Map.Entry<String, Leader>? = null
            var checked = 0
            for (candidate in counts.entries) {
                if (++checked and 1023 == 0) checkCancellation()
                if (candidate.value.ms > 0L && (best == null || order.compare(candidate, best) < 0)) best = candidate
            }
            val top = best?.value?.let { TopTrack(label(it.row), it.plays, it.ms) }
            return Chapter(
                year, plays, durationMs, musicDays,
                start > epochStart(LocalDate.of(year, 1, 1), zone) ||
                    end < epochEnd(LocalDate.of(year, 12, 31), zone),
                top
            )
        }
    }

    private fun calendarReverses(
        zone: ZoneId, firstMs: Long, lastMs: Long, checkCancellation: () -> Unit
    ): Boolean {
        val rules = zone.rules
        if (rules.isFixedOffset || firstMs >= lastMs) return false
        val first = Instant.ofEpochMilli(firstMs)
        val last = Instant.ofEpochMilli(lastMs)
        val historical = rules.transitions

        fun inRange(transition: ZoneOffsetTransition, after: Instant) =
            transition.instant > after && transition.instant <= last &&
                transition.dateTimeAfter.toLocalDate() <
                    transition.dateTimeBefore.minusNanos(1).toLocalDate()

        if (historical.any { inRange(it, first) }) return true
        val recurring = rules.transitionRules
        if (recurring.isEmpty()) return false
        val recurringStart = maxOf(first, historical.lastOrNull()?.instant ?: first)
        if (recurringStart >= last) return false

        // Recurring rules use month, day-of-month, weekday and fixed offsets. Gregorian
        // weekdays/leap years repeat every 400 years. Cover a full cycle plus the partial
        // edge years; do not iterate a potentially untrusted millisecond range by year.
        val firstYear = recurringStart.atZone(zone).year - 1
        val lastYear = minOf(last.atZone(zone).year + 1, firstYear + 402)
        for (year in firstYear..lastYear) {
            checkCancellation()
            if (recurring.any { inRange(it.createTransition(year), recurringStart) }) return true
        }
        return false
    }

    private class DayCursor(private val zone: ZoneId) {
        private var current: LocalDate? = null
        private var nextStart = Long.MIN_VALUE
        fun at(epoch: Long): LocalDate {
            val existing = current
            if (existing != null && epoch < nextStart) return existing
            return day(epoch, zone).also {
                current = it
                nextStart = epochStart(it.plusDays(1), zone)
            }
        }
    }

    private fun day(epoch: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(epoch).atZone(zone).toLocalDate()

    private fun epochStart(day: LocalDate, zone: ZoneId): Long = clampedMillis(day.atStartOfDay(zone).toInstant())

    private fun epochEnd(day: LocalDate, zone: ZoneId): Long =
        clampedMillis(day.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1))

    private fun clampedMillis(instant: Instant): Long = try {
        instant.toEpochMilli()
    } catch (_: ArithmeticException) {
        if (instant.isBefore(Instant.EPOCH)) Long.MIN_VALUE else Long.MAX_VALUE
    }

    private fun music(r: NormalizedPlaybackRecord, filter: AnalyticsFilter): Boolean =
        r.msPlayed in 0L..MAX_PLAY_MS && (
            r.mediaType == MediaType.TRACK || (r.mediaType == MediaType.VIDEO_TRACK && filter.includeVideoTracks)
        )

    // Mirrors the existing track URI validation without allocating outbound URL strings.
    private const val URI_PREFIX = "spotify:track:"
    private fun catalogTrackUri(raw: String?): String? {
        val uri = raw?.trim() ?: return null
        if (uri.length !in (URI_PREFIX.length + 1)..(URI_PREFIX.length + 64) || !uri.startsWith(URI_PREFIX)) {
            return null
        }
        for (i in URI_PREFIX.length until uri.length) {
            val c = uri[i]
            if (c !in 'A'..'Z' && c !in 'a'..'z' && c !in '0'..'9') return null
        }
        return uri
    }

    private fun betterLabel(a: NormalizedPlaybackRecord, b: NormalizedPlaybackRecord): Boolean {
        val aTitle = a.trackName?.trim()?.takeIf { it.isNotEmpty() }
        val bTitle = b.trackName?.trim()?.takeIf { it.isNotEmpty() }
        if (aTitle != bTitle) return aTitle != null && (bTitle == null || aTitle < bTitle)
        val aArtist = a.artistName?.trim()?.takeIf { it.isNotEmpty() }
        val bArtist = b.artistName?.trim()?.takeIf { it.isNotEmpty() }
        if (aArtist != bArtist) return aArtist != null && (bArtist == null || aArtist < bArtist)
        return a.recordHash < b.recordHash
    }

    private fun label(r: NormalizedPlaybackRecord): Track = Track(
        DeepDiveTarget.Track(
            r.stableItemKey,
            r.trackName?.trim()?.takeIf { it.isNotEmpty() } ?: "タイトル不明",
            r.artistName?.trim()?.takeIf { it.isNotEmpty() }
        ),
        AliasTarget.from(r)
    )
}
