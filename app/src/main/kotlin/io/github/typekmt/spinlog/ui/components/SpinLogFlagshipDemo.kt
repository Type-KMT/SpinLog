package io.github.typekmt.spinlog.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.typekmt.spinlog.core.analytics.ListeningEraCompare
import io.github.typekmt.spinlog.core.analytics.ListeningMoment
import io.github.typekmt.spinlog.core.model.AnalyticsFilter
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDateTime
import java.time.ZoneId

private val demoZone = ZoneId.of("Asia/Tokyo")

internal fun eraDemoRows(): List<NormalizedPlaybackRecord> {
    data class Cue(val at: String, val track: Int, val seconds: Long)
    val cues = listOf(
        Cue("2024-09-07T19:13", 0, 241), Cue("2024-09-09T06:51", 0, 222), Cue("2024-09-21T21:08", 0, 245),
        Cue("2025-01-04T13:06", 1, 182), Cue("2025-01-04T13:10", 3, 217), Cue("2025-01-17T23:10", 1, 182),
        Cue("2025-01-19T20:31", 1, 182), Cue("2025-01-27T16:12", 2, 209),
        Cue("2025-02-08T18:04", 2, 209), Cue("2025-02-08T18:08", 0, 245), Cue("2025-02-08T18:14", 4, 119),
        Cue("2025-02-09T19:53", 0, 225), Cue("2025-02-14T21:08", 0, 241),
        Cue("2025-02-22T16:31", 4, 155), Cue("2025-02-24T17:20", 2, 209)
    )
    val titles = listOf("架空曲・北口の灯り", "架空曲・始発を待つ", "架空曲・青い切符", "架空曲・紙の空", "架空曲・二月のベランダ")
    val artists = listOf("見本楽団・ひだまり", "見本楽団・薄明", "見本楽団・静かな窓")
    return cues.mapIndexed { i, cue ->
        NormalizedPlaybackRecord(
            recordHash = "demo-$i",
            playedAtEpochMs = LocalDateTime.parse(cue.at).atZone(demoZone).toInstant().toEpochMilli(),
            msPlayed = cue.seconds * 1_000L, mediaType = MediaType.TRACK,
            trackName = titles[cue.track], artistName = artists[cue.track % artists.size], albumName = null,
            spotifyTrackUri = "spotify:track:SpinLogSyntheticDemo${cue.track}",
            episodeName = null, showName = null, spotifyEpisodeUri = null,
            audiobookTitle = null, audiobookChapterTitle = null, audiobookUri = null,
            platformRaw = "Sample", deviceFamily = DeviceFamily.ANDROID, connCountry = null,
            reasonStart = null, reasonEnd = null, shuffle = null, skipped = null, offline = null, incognitoMode = null
        )
    }
}

/** A self-contained preview. Neither the repository, export, nor any Spotify handler is invoked. */
@Composable
internal fun SpinLogFlagshipDemo(onClose: () -> Unit) {
    val rows = remember { eraDemoRows() }
    val filters = remember { AnalyticsFilter(zoneId = demoZone) }
    ListeningEraWorkbench(
        latestEpochMs = rows.maxOf { it.playedAtEpochMs },
        earliestEpochMs = rows.minOf { it.playedAtEpochMs },
        filter = filters,
        load = { request ->
            flow {
                val ctx = currentCoroutineContext()
                emit(ListeningEraCompare.measure(rows, filters, request) { ctx.ensureActive() })
            }.flowOn(Dispatchers.Default)
        },
        aliases = { it.displayTitle to it.displaySubtitle },
        moment = { evidence ->
            ListeningMomentSheet(evidence = evidence, zone = demoZone, load = {
                flow { emit(ListeningMoment.find(rows, evidence.epochMs, evidence.recordHash, demoZone)) }
                    .flowOn(Dispatchers.Default)
            }, names = { it.displayTitle to it.displayCreator }, demo = true)
        },
        demo = true,
        onClose = onClose
    )
}
