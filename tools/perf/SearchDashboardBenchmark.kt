// Standalone production-path benchmark. Run the same source against the prior and new commits.
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.TimelinePage
import io.github.typekmt.spinlog.core.model.TimelineQuery
import io.github.typekmt.spinlog.ui.ArchiveProjection
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import kotlin.system.measureNanoTime

private val origin = Instant.parse("2023-10-01T00:00:00Z").toEpochMilli()
private val filter = AnalyticsFilter(zoneId = ZoneId.of("Asia/Tokyo"), includePodcasts = true)
private val titles = Array(12_000) { "架空楽曲 Song ${it.toString().padStart(5, '0')}" }
private val artists = Array(2_000) { "Artist ${it.toString().padStart(4, '0')}" }
private val albums = Array(5_000) { "Synthetic Album $it" }
private val uris = Array(12_000) { "spotify:track:${it.toString(36).padStart(22, 'a')}" }

private fun rows(count: Int) = List(count) { index ->
    val position = count - index - 1
    val track = position * 179 % titles.size
    val podcast = index % 29 == 0
    NormalizedPlaybackRecord(
        recordHash = "fixture-$index",
        playedAtEpochMs = origin + (position / 3) * 190_000L, // tie groups, across calendar years
        msPlayed = 5_000L + index % 200_000,
        mediaType = if (podcast) MediaType.PODCAST else MediaType.TRACK,
        trackName = if (podcast) null else titles[track],
        artistName = if (podcast) null else artists[track % artists.size],
        albumName = if (podcast || index % 11 == 0) null else albums[track % albums.size],
        spotifyTrackUri = if (podcast || index % 7 == 0) null else uris[track],
        episodeName = if (podcast) "架空エピソード" else null,
        showName = if (podcast) "Synthetic Show" else null,
        spotifyEpisodeUri = null,
        audiobookTitle = null,
        audiobookChapterTitle = null,
        audiobookUri = null,
        platformRaw = if (index % 2 == 0) "Synthetic Android" else "Synthetic Linux",
        deviceFamily = if (index % 2 == 0) DeviceFamily.ANDROID else DeviceFamily.LINUX,
        connCountry = null, reasonStart = null, reasonEnd = null, shuffle = null,
        skipped = if (index % 5 == 0) true else if (index % 7 == 0) null else false,
        offline = null, incognitoMode = null
    )
}

private fun scenario(rows: List<NormalizedPlaybackRecord>, show: Boolean) {
    val archive = ArchiveProjection(rows)
    val start = System.nanoTime()
    val report = archive.dashboard(filter, PeriodSelection.AllTime, true)
    val dashboardMs = (System.nanoTime() - start) / 1_000_000.0
    val pages = ArrayList<TimelinePage>()
    val typeMs = measureNanoTime {
        for (text in listOf("a", "art", "artist", "artist 0", "artist 01", "artist 012", "artist 0123")) {
            pages += archive.timeline(report, TimelineQuery(text), 100)
        }
    } / 1_000_000.0
    val pageMs = measureNanoTime {
        pages += archive.timeline(report, TimelineQuery("artist 0123"), 200)
        pages += archive.timeline(report, TimelineQuery("artist 0123", sortNewestFirst = false), 200)
    } / 1_000_000.0
    val widenMs = measureNanoTime {
        pages += archive.timeline(report, TimelineQuery("artist 01"), 100)
        pages += archive.timeline(report, TimelineQuery("架空 android", onlySkipped = true), 100)
    } / 1_000_000.0
    if (show) {
        val checksum = MessageDigest.getInstance("SHA-256")
        checksum.update(report.toString().toByteArray())
        pages.forEach { checksum.update(it.toString().toByteArray()) }
        val hash = checksum.digest().joinToString("") { "%02x".format(it) }
        println("${rows.size} dashboard_ms=$dashboardMs type_ms=$typeMs page_ms=$pageMs widen_ms=$widenMs SHA256=$hash")
    }
}

fun main(args: Array<String>) {
    val count = args.single().toInt()
    val warm = rows(30_000)
    repeat(4) { scenario(warm, false) }
    val fixture = rows(count)
    repeat(5) { scenario(fixture, true) }
    val status = File("/proc/self/status")
    val peak = if (status.isFile) status.useLines { lines ->
        lines.firstOrNull { it.startsWith("VmHWM:") }
            ?.substringAfter(':')?.trim()?.takeWhile { it.isDigit() }
    } else null
    println("peak_rss_kib=${peak ?: "unavailable"}")
}
