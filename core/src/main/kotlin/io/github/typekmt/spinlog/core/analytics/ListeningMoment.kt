package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

sealed interface ListeningMomentResult {
    /** The exact anchor or one of its displayed neighbors could not be established unambiguously. */
    data object Unavailable : ListeningMomentResult

    /** Both neighbor lists run earliest to latest by (timestamp, record hash). */
    data class Found(
        val localDay: LocalDate,
        val anchor: NormalizedPlaybackRecord,
        val before: List<NormalizedPlaybackRecord>,
        val after: List<NormalizedPlaybackRecord>
    ) : ListeningMomentResult
}

/**
 * Finds actual recorded neighbors on the anchor's local calendar date, not inferred plays.
 * Supply one complete immutable archive snapshot. Neither input order nor analytics filters
 * identify the anchor or constrain its context. Equal timestamps are ordered by exact hash.
 * Time is O(n) and retained space O(1), with two scans over the input and at most ten neighbors.
 */
object ListeningMoment {
    private const val SIDE_LIMIT = 5
    private const val CHECKPOINT_MASK = 255
    // Same date implies local time difference <24 h; Java zone offsets differ by at most 36 h.
    // This conservative UTC envelope only skips needless zone conversions, not date checks.
    private const val LOCAL_DATE_ENVELOPE_MS = 60L * 60 * 60 * 1_000

    private val order = compareBy<NormalizedPlaybackRecord> { it.playedAtEpochMs }.thenBy { it.recordHash }
    private val reverseOrder = order.reversed()

    suspend fun find(
        records: List<NormalizedPlaybackRecord>,
        anchorEpochMs: Long,
        anchorRecordHash: String,
        zoneId: ZoneId
    ): ListeningMomentResult {
        val context = coroutineContext
        context.ensureActive()
        if (anchorRecordHash.isBlank()) return ListeningMomentResult.Unavailable

        val anchorDay = localDay(anchorEpochMs, zoneId)
        val earliest = anchorEpochMs.coerceAtLeast(Long.MIN_VALUE + LOCAL_DATE_ENVELOPE_MS) -
            LOCAL_DATE_ENVELOPE_MS
        val latest = anchorEpochMs.coerceAtMost(Long.MAX_VALUE - LOCAL_DATE_ENVELOPE_MS) +
            LOCAL_DATE_ENVELOPE_MS
        var anchor: NormalizedPlaybackRecord? = null
        val before = ArrayList<NormalizedPlaybackRecord>(SIDE_LIMIT)
        val after = ArrayList<NormalizedPlaybackRecord>(SIDE_LIMIT)

        records.forEachIndexed { index, row ->
            if ((index and CHECKPOINT_MASK) == 0) context.ensureActive()
            if (row.recordHash == anchorRecordHash) {
                if (row.playedAtEpochMs != anchorEpochMs || anchor != null) {
                    return ListeningMomentResult.Unavailable
                }
                anchor = row
                return@forEachIndexed
            }
            val epoch = row.playedAtEpochMs
            if (epoch < earliest || epoch > latest) return@forEachIndexed
            // A rollback across local midnight can interrupt this date and then enter it again.
            if (epoch != anchorEpochMs && localDay(epoch, zoneId) != anchorDay) return@forEachIndexed
            if (epoch < anchorEpochMs || (epoch == anchorEpochMs && row.recordHash < anchorRecordHash)) {
                keepClosest(before, row, nearestFirst = reverseOrder)
            } else {
                keepClosest(after, row, nearestFirst = order)
            }
        }
        context.ensureActive()
        val exact = anchor ?: return ListeningMomentResult.Unavailable

        // Verify only evidence we would display, but against the whole archive. A conflicting
        // hash at a different date/time is still ambiguous, even if it didn't enter a top five.
        val evidence = HashMap<String, NormalizedPlaybackRecord>(2 * SIDE_LIMIT + 1)
        for (item in before + after + exact) {
            if (item.recordHash.isBlank() || evidence.put(item.recordHash, item) != null) {
                return ListeningMomentResult.Unavailable
            }
        }
        val verified = HashSet<String>(evidence.size)
        records.forEachIndexed { index, row ->
            if ((index and CHECKPOINT_MASK) == 0) context.ensureActive()
            val expected = evidence[row.recordHash] ?: return@forEachIndexed
            if (expected !== row && expected != row) return ListeningMomentResult.Unavailable
            // Mark a seen hash while still keeping it in the map for duplicate detection.
            if (!verified.add(row.recordHash)) return ListeningMomentResult.Unavailable
        }
        context.ensureActive()
        if (verified.size != evidence.size) return ListeningMomentResult.Unavailable

        return ListeningMomentResult.Found(anchorDay, exact, before.asReversed().toList(), after.toList())
    }

    private fun localDay(epochMs: Long, zoneId: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate()

    private fun keepClosest(
        side: MutableList<NormalizedPlaybackRecord>,
        row: NormalizedPlaybackRecord,
        nearestFirst: Comparator<NormalizedPlaybackRecord>
    ) {
        val i = side.binarySearch(row, nearestFirst)
        val position = if (i >= 0) i else -i - 1
        if (position >= SIDE_LIMIT) return
        if (side.size == SIDE_LIMIT) side.removeAt(SIDE_LIMIT - 1)
        side.add(position, row)
    }
}
