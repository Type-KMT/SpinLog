package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Adjacent archive end timestamps are an approximation, not evidence of continuous listening. */
object ListeningSessions {
    enum class Gap(val minutes: Int) { SHORT(15), DEFAULT(30), LONG(60) }

    data class Session(
        val firstEndMs: Long,
        val lastEndMs: Long,
        val playRows: Int,
        val playedMs: Long,
        val verifiedTrackRows: Int,
        val additionalTrackPlays: Int
    )

    data class Report(val count: Int, val newest: List<Session>, val gap: Gap)

    private const val KEEP = 12

    suspend fun group(
        records: List<NormalizedPlaybackRecord>,
        filter: AnalyticsFilter,
        gap: Gap
    ): Report {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        var ordered = true
        for (i in 1 until records.size) {
            if ((i and 4095) == 0) ctx.ensureActive()
            if (records[i - 1].playedAtEpochMs < records[i].playedAtEpochMs) {
                ordered = false
                break
            }
        }
        var comparisons = 0
        val rows = if (ordered) records else records.sortedWith { a, b ->
            if ((++comparisons and 4095) == 0) ctx.ensureActive()
            b.playedAtEpochMs.compareTo(a.playedAtEpochMs)
        }
        val threshold = gap.minutes * 60_000L
        val sessions = ArrayList<Session>(KEEP)
        var groups = 0
        var active: Accumulator? = null
        for (i in rows.indices) {
            if ((i and 4095) == 0) ctx.ensureActive()
            val row = rows[i]
            if (!row.matchesFilter(filter)) continue
            val ts = row.playedAtEpochMs
            val prior = active
            if (prior == null || separated(prior.first, ts, threshold)) {
                if (prior != null && sessions.size < KEEP) sessions.add(prior.finish())
                groups++
                active = Accumulator(ts, retainTrackKeys = groups <= KEEP)
            }
            checkNotNull(active).add(row)
        }
        if (active != null && sessions.size < KEEP) sessions.add(active.finish())
        return Report(groups, sessions, gap)
    }

    private fun separated(newer: Long, older: Long, gapMs: Long): Boolean =
        newer >= Long.MIN_VALUE + gapMs && older < newer - gapMs

    private class Accumulator(val last: Long, retainTrackKeys: Boolean) {
        var first = last
        private var rows = 0
        private var played = 0L
        private var knownTracks = 0
        private var repeated = 0
        private val trackIds = if (retainTrackKeys) HashSet<String>() else null
        private val trackPattern = TRACK_URI
        fun add(record: NormalizedPlaybackRecord) {
            first = record.playedAtEpochMs
            rows++
            played = Math.addExact(played, record.msPlayed)
            val ids = trackIds ?: return
            if (record.mediaType != MediaType.TRACK && record.mediaType != MediaType.VIDEO_TRACK) return
            val raw = record.spotifyTrackUri?.trim() ?: return
            if (!trackPattern.matches(raw)) return
            knownTracks++
            if (!ids.add(raw)) repeated++
        }
        fun finish() = Session(first, last, rows, played, knownTracks, repeated)
    }

    // Same catalog-track syntax as SpotifyLinks.parse, but do not allocate network URLs per row.
    private val TRACK_URI = Regex("spotify:track:[A-Za-z0-9]{1,64}")
}
