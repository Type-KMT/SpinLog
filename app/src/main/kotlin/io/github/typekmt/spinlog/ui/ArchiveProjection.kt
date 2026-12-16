package io.github.typekmt.spinlog.ui

import io.github.typekmt.spinlog.core.analytics.CalendarTrend
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.analytics.TimelineSearchSession
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DashboardReport
import io.github.typekmt.spinlog.core.model.DeepDiveReport
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.ListeningInsightsReport
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.TimelinePage
import io.github.typekmt.spinlog.core.model.TimelineQuery
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * One immutable repository emission, owned by one sequential combine transform.
 * No global caches or deep list comparisons. A fresh emission (including a reset or
 * a re-subscription) gets a new projection even if the record count is unchanged.
 */
internal class ArchiveProjection(private val records: List<NormalizedPlaybackRecord>) {
    val isEmpty: Boolean get() = records.isEmpty()

    private data class Scope(val filter: AnalyticsFilter, val period: PeriodSelection)
    private data class PageKey(val scope: Scope, val query: TimelineQuery, val limit: Int)
    private data class DetailKey(val scope: Scope, val target: DeepDiveTarget, val sortByTime: Boolean)

    // Retain only the current result per kind. Never accumulate search terms or targets.
    private class Latest<K, V> {
        private var entry: Pair<K, V>? = null

        fun clear() { entry = null }

        fun get(key: K, compute: () -> V): V {
            entry?.let { if (it.first == key) return it.second }
            return compute().also { entry = key to it }
        }
    }

    private val dashboards = Latest<Pair<Scope, Boolean>, DashboardReport>()
    private val insights = Latest<Scope, ListeningInsightsReport>()
    private val pages = Latest<PageKey, TimelinePage>()
    private val timelineSearch by lazy(LazyThreadSafetyMode.NONE) { TimelineSearchSession(records) }
    private var timelineNames: ((NormalizedPlaybackRecord) -> List<String>)? = null
    private val details = Latest<DetailKey, DeepDiveReport>()
    private val exactMonths = Latest<Pair<ZoneId, PeriodSelection.CustomRange>, Set<YearMonth>>()
    private val months = Latest<ZoneId, Map<YearMonth, LongRange>>()

    fun dashboard(filter: AnalyticsFilter, period: PeriodSelection, sortByTime: Boolean): DashboardReport =
        dashboards.get(Scope(filter, period) to sortByTime) {
            SpinLogAnalytics.computeDashboard(records, filter, period, sortByTime, rankingLimit = 200)
        }

    fun insights(filter: AnalyticsFilter, period: PeriodSelection): ListeningInsightsReport =
        insights.get(Scope(filter, period)) {
            SpinLogAnalytics.computeInsights(records, filter, period, rediscoveryLimit = 10, lowSkipLimit = 10)
        }

    fun timeline(
        report: DashboardReport,
        query: TimelineQuery,
        limit: Int,
        additionalNames: ((NormalizedPlaybackRecord) -> List<String>)? = null
    ): TimelinePage {
        if (timelineNames !== additionalNames) {
            timelineNames = additionalNames
            pages.clear()
        }
        return pages.get(PageKey(Scope(report.effectiveFilter, report.periodSelection), query, limit)) {
            timelineSearch.query(report, query, limit, additionalNames)
        }
    }

    fun detail(
        target: DeepDiveTarget, filter: AnalyticsFilter, period: PeriodSelection, sortByTime: Boolean
    ): DeepDiveReport = details.get(DetailKey(Scope(filter, period), target, sortByTime)) {
        SpinLogAnalytics.computeDeepDive(
            records, target, filter, period, sortByTime, recentLimit = 50, topSubItemsLimit = 20
        )
    }

    fun observedMonths(filter: AnalyticsFilter, checkCancellation: () -> Unit = {}): Set<YearMonth> {
        filter.calendarRange?.let { range ->
            return exactMonths.get(filter.zoneId to range) {
                buildSet {
                    records.forEachIndexed { index, row ->
                        if (index and 4095 == 0) checkCancellation()
                        val ts = row.playedAtEpochMs
                        if (filter.startEpochMs?.let { ts < it } == true ||
                            filter.endEpochMs?.let { ts > it } == true) return@forEachIndexed
                        val day = Instant.ofEpochMilli(ts).atZone(filter.zoneId).toLocalDate()
                        if (day >= range.first && day <= range.last) add(YearMonth.from(day))
                    }
                }
            }
        }
        val index = months.get(filter.zoneId) { CalendarTrend.index(records, filter.zoneId) }
        return CalendarTrend.inScope(index, filter)
    }
}
