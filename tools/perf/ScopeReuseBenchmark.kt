// Standalone JVM scenario, not an Android scroll or frame-time measurement.
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.*
import io.github.typekmt.spinlog.ui.ArchiveProjection
import java.time.Instant
import java.time.ZoneId
import kotlin.system.measureNanoTime

private val titles = Array(5_000) { "Song ${it.toString().padStart(4, '0')}" }
private val artists = Array(1_000) { "Artist ${it.toString().padStart(4, '0')}" }
private val albums = Array(2_500) { "Album ${it.toString().padStart(4, '0')}" }
private val uris = Array(5_000) { "spotify:track:${it.toString(36).padStart(22, '0')}" }
private val start = Instant.parse("2024-01-01T00:00:00Z").toEpochMilli()
private val filter = AnalyticsFilter(zoneId = ZoneId.of("Asia/Tokyo"))
private val period = PeriodSelection.SpecificYear(2024)
private val queries = listOf("artist 0001", "song 0", "").map { TimelineQuery(searchText = it) }

private fun fixture(count: Int) = List(count) { i ->
    val position = count - i - 1 // Repository order: timestamp descending.
    val track = position * 137 % titles.size
    NormalizedPlaybackRecord(
        "fixture-$i", start + position * 15_000L, 30_000L + i % 240_000, MediaType.TRACK,
        titles[track], artists[track % artists.size], albums[track % albums.size], uris[track],
        null, null, null, null, null, null, "synthetic", DeviceFamily.ANDROID, null,
        null, null, null, i % 3 == 0, null, null
    )
}

private data class Snapshot(val dashboard: DashboardReport, val insights: ListeningInsightsReport, val page: TimelinePage)
private fun runScenario(records: List<NormalizedPlaybackRecord>, reuse: Boolean): List<Snapshot> {
    val projection = if (reuse) ArchiveProjection(records) else null
    return queries.mapIndexed { idx, query ->
        val report = projection?.dashboard(filter, period, sortByTime = true)
            ?: SpinLogAnalytics.computeDashboard(records, filter, period)
        val limit = (idx + 1) * 100
        val page = projection?.timeline(report, query, limit)
            ?: SpinLogAnalytics.queryTimeline(records, filter, report.periodSelection, query, limit)
        val insights = projection?.insights(filter, report.periodSelection)
            ?: SpinLogAnalytics.computeInsights(records, filter, report.periodSelection)
        Snapshot(report, insights, page)
    }
}

fun main(args: Array<String>) {
    val count = args[0].toInt()
    val mode = args[1]
    require(mode in setOf("old", "reuse", "equal"))
    repeat(2) { runScenario(fixture(10_000), mode == "reuse") }
    val rows = fixture(count)
    if (mode == "equal") {
        check(runScenario(rows, false) == runScenario(rows, true))
        println("$count equal: all dashboard, insights and timeline outputs match for 3 inputs")
        return
    }
    repeat(3) {
        val ms = measureNanoTime {
            check(runScenario(rows, mode == "reuse").size == queries.size)
        } / 1_000_000
        println("$count $mode run ${it + 1}: $ms ms")
    }
}
