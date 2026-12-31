package io.github.typekmt.spinlog.core.analytics

import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DashboardReport
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.TimelinePage
import io.github.typekmt.spinlog.core.model.TimelineQuery
import java.util.BitSet
import java.util.Locale
import java.util.RandomAccess

/**
 * In-memory search for one immutable archive emission. Confine a session to the sequential
 * analytics transform; create a fresh session on import, reset, or a new record emission.
 * No indices or terms are persisted. Only the latest selection is retained, at one bit per row.
 */
class TimelineSearchSession(records: List<NormalizedPlaybackRecord>) {
    private val records = if (records is RandomAccess) records else records.toList()
    private val descending by lazy(LazyThreadSafetyMode.NONE) {
        var previous = Long.MAX_VALUE
        this.records.all {
            val ordered = it.playedAtEpochMs <= previous
            previous = it.playedAtEpochMs
            ordered
        }
    }
    private val lower = RecentLowercase()
    private var selection: Selection? = null

    /** [additionalNames] is a pure, immutable lookup snapshot; use null if no names are set. */
    fun query(
        dashboard: DashboardReport,
        query: TimelineQuery,
        limit: Int,
        additionalNames: ((NormalizedPlaybackRecord) -> List<String>)? = null
    ): TimelinePage {
        val matcher = TimelineMatcher(query, lower::get, additionalNames)
        val filter = dashboard.effectiveFilter
        val prior = selection?.takeIf {
            it.filter == filter && it.device == query.deviceFamily &&
                it.onlySkipped == query.onlySkipped &&
                (it.tokens.isEmpty() || it.additionalNames === additionalNames)
        }
        val matched = if (prior != null && prior.tokens == matcher.tokens) {
            prior.indices
        } else {
            val indices = BitSet()
            // Matching a longer token must also match each of its substrings in the same field.
            // Only refine when *every* previous token is implied, even after edits or reordering.
            if (prior != null &&
                prior.tokens.all { old -> matcher.tokens.any { it.contains(old) } }
            ) {
                var i = prior.indices.nextSetBit(0)
                while (i >= 0) {
                    if (matcher.matches(records[i])) indices.set(i)
                    i = prior.indices.nextSetBit(i + 1)
                }
            } else {
                for (i in records.indices) {
                    val record = records[i]
                    if (record.matchesFilter(filter) && matcher.matches(record)) indices.set(i)
                }
            }
            selection = Selection(filter, query.deviceFamily, query.onlySkipped, matcher.tokens, additionalNames, indices)
            indices
        }

        val safeLimit = limit.coerceAtLeast(1)
        val backwards = descending && !query.sortNewestFirst
        val candidates = ArrayList<NormalizedPlaybackRecord>()
        var i = if (backwards) matched.previousSetBit(records.lastIndex) else matched.nextSetBit(0)
        while (i >= 0) {
            val record = records[i]
            // Hash order within a timestamp is not guaranteed; keep the entire final tie.
            if (descending && candidates.size >= safeLimit &&
                record.playedAtEpochMs != candidates.last().playedAtEpochMs
            ) break
            candidates.add(record)
            i = if (backwards) matched.previousSetBit(i - 1) else matched.nextSetBit(i + 1)
        }
        // Stable sort must start in input order for even the equal-time/equal-hash case.
        if (backwards) candidates.reverse()
        candidates.sortWith(timelineOrder(query))
        return TimelinePage(
            dashboard.periodSelection, filter, candidates.take(safeLimit), matched.cardinality(), safeLimit
        )
    }

    private data class Selection(
        val filter: AnalyticsFilter,
        val device: DeviceFamily?,
        val onlySkipped: Boolean,
        val tokens: List<String>,
        val additionalNames: ((NormalizedPlaybackRecord) -> List<String>)?,
        val indices: BitSet
    )
}

/** Fixed capacity, held only by one archive. Case mappings keep the exact Locale.ROOT semantics. */
private class RecentLowercase {
    private val source = arrayOfNulls<String>(4096)
    private val result = arrayOfNulls<String>(source.size)

    fun get(text: String): String {
        if (text.length > 256) return text.lowercase(Locale.ROOT)
        val i = text.hashCode() and (source.size - 1)
        if (source[i] == text) return checkNotNull(result[i])
        val normalized = text.lowercase(Locale.ROOT)
        source[i] = text
        result[i] = normalized
        return normalized
    }
}

private val TIMELINE_TOKEN_SEPARATOR = Regex("\\s+")

internal class TimelineMatcher(
    private val query: TimelineQuery,
    private val lower: (String) -> String = { it.lowercase(Locale.ROOT) },
    private val additionalNames: ((NormalizedPlaybackRecord) -> List<String>)? = null
) {
    val tokens = query.searchText.trim().split(TIMELINE_TOKEN_SEPARATOR)
        .filter { it.isNotEmpty() }.map { it.lowercase(Locale.ROOT) }

    fun matches(row: NormalizedPlaybackRecord): Boolean {
        if (query.deviceFamily != null && row.deviceFamily != query.deviceFamily) return false
        if (query.onlySkipped && row.skipped != true) return false
        if (tokens.isEmpty()) return true

        val title = lower(row.displayTitle)
        val creator = lower(row.displayCreator)
        val album = row.albumName?.trim()?.let(lower).orEmpty()
        val platform = lower(row.platformRaw)
        val deviceName = lower(row.deviceFamily.name)
        var names: List<String>? = null
        for (token in tokens) {
            if (title.contains(token) || creator.contains(token) || album.contains(token) ||
                platform.contains(token) || deviceName.contains(token)
            ) continue
            val lookup = additionalNames ?: return false
            val remaining = names ?: lookup(row).also { names = it }
            if (remaining.none { lower(it).contains(token) }) return false
        }
        return true
    }
}

internal fun timelineOrder(query: TimelineQuery): Comparator<NormalizedPlaybackRecord> =
    if (query.sortNewestFirst) {
        compareByDescending<NormalizedPlaybackRecord> { it.playedAtEpochMs }.thenBy { it.recordHash }
    } else {
        compareBy<NormalizedPlaybackRecord> { it.playedAtEpochMs }.thenBy { it.recordHash }
    }
