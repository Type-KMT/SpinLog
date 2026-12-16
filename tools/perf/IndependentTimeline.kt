import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.*
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

fun main() {
    val rng = Random(59004)
    val times = listOf("2023-11-05T05:59:59.999Z", "2023-11-05T06:00:00Z", "2023-12-31T14:59:59.999Z", "2023-12-31T15:00:00Z", "2023-12-31T23:59:59.999Z", "2024-01-01T00:00:00Z", "2024-02-29T00:00:00Z", "2024-02-29T23:59:59.999Z", "2024-03-01T00:00:00Z").map { Instant.parse(it).toEpochMilli() }
    val names = listOf(null, " 余白 ", " 徳永 テスト ", " AMÉLIE βeta ", "song5", "album")
    val zones = listOf("UTC", "Asia/Tokyo", "America/New_York").map(ZoneId::of)
    val tokens = listOf("", " ", " βeTa ", "徳永", "余白\t album", "  android   album   ", "Unknown", "not found")
    val periods = listOf(PeriodSelection.AllTime, PeriodSelection.Last30Days, PeriodSelection.Last90Days, PeriodSelection.Last365Days, PeriodSelection.SpecificYear(2023), PeriodSelection.SpecificYear(2024), PeriodSelection.SpecificYear(2026))
    var cases = 0
    repeat(250) {
        val data = List(rng.nextInt(0, 240)) { i ->
            NormalizedPlaybackRecord(
                recordHash = "h${rng.nextInt(6)}",
                playedAtEpochMs = times.random(rng),
                msPlayed = listOf(0L, 20L, 29_999L, 30_000L, 30_001L, 432_100L).random(rng),
                mediaType = MediaType.entries.random(rng),
                trackName = names.random(rng),
                artistName = names.random(rng),
                albumName = names.random(rng),
                spotifyTrackUri = null, episodeName = "$i", showName = "架空の番組",
                spotifyEpisodeUri = null, audiobookTitle = null, audiobookChapterTitle = null,
                audiobookUri = null, platformRaw = listOf("platform", "android").random(rng),
                deviceFamily = DeviceFamily.entries.random(rng), connCountry = null,
                reasonStart = null, reasonEnd = null,
                shuffle = null, skipped = listOf(null, true, false).random(rng),
                offline = null, incognitoMode = null
            )
        }
        for (rows in listOf(data, data.sortedByDescending { it.playedAtEpochMs }, data.sortedBy { it.playedAtEpochMs })) {
            repeat(8) {
                val base = AnalyticsFilter(
                    minMsPlayed = listOf(0L, 30_000L, 60_000L).random(rng),
                    includePodcasts = rng.nextBoolean(), includeVideoTracks = rng.nextBoolean(),
                    includeAudiobooks = rng.nextBoolean(), zoneId = zones.random(rng),
                    startEpochMs = listOf(null, times.random(rng)).random(rng),
                    endEpochMs = listOf(null, times.random(rng)).random(rng)
                )
                val period = periods.random(rng)
                val dashboard = SpinLogAnalytics.computeDashboard(rows, base, period, rng.nextBoolean())
                val q = TimelineQuery(
                    searchText = tokens.random(rng),
                    deviceFamily = listOf(null, DeviceFamily.entries.random(rng)).random(rng),
                    onlySkipped = rng.nextBoolean(),
                    sortNewestFirst = rng.nextBoolean()
                )
                for (limit in listOf(Int.MIN_VALUE, 1, 2, 10, 100, Int.MAX_VALUE)) {
                    val expected = SpinLogAnalytics.queryTimeline(rows, base, period, q, limit)
                    val actual = SpinLogAnalytics.queryDashboardTimeline(rows, dashboard, q, limit)
                    check(expected == actual) { "Mismatch at case $cases, filter=$base, period=$period, query=$q, limit=$limit" }
                    cases++
                }
            }
        }
    }
    println("$cases differential cases pass (seed=59004)")
}
