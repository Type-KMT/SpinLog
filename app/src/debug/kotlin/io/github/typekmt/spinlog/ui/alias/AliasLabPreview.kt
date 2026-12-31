package io.github.typekmt.spinlog.ui.alias

import android.content.res.Configuration
import androidx.compose.runtime.*
import androidx.compose.ui.tooling.preview.Preview
import io.github.typekmt.spinlog.core.alias.AliasBook
import io.github.typekmt.spinlog.core.alias.AliasDisplay
import io.github.typekmt.spinlog.core.alias.AliasTarget
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.ui.theme.SpinLogTheme

@Preview(name = "表示名 / 合成データ", widthDp = 360, heightDp = 800)
@Preview(name = "表示名 / 狭幅", widthDp = 320, heightDp = 800, fontScale = 1.6f,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AliasLabPreview() {
    val members = remember {
        val song = NormalizedPlaybackRecord(
            "fixture", 0L, 60_000L, MediaType.TRACK, "Paper River", "Sample Ensemble", "Shelf",
            "spotify:track:Sample1", null, null, null, null, null, null, "fixture",
            DeviceFamily.ANDROID, null, null, null, false, false, false, false
        )
        listOf(song, song.copy(trackName = "紙の川"),
            song.copy(trackName = "Second Star", spotifyTrackUri = "spotify:track:Sample2"),
            song.copy(trackName = "Paper River (Live)", spotifyTrackUri = "spotify:track:Sample3")
        ).map { requireNotNull(AliasTarget.from(it)) }
    }
    var show by remember { mutableStateOf(true) }
    var book by remember { mutableStateOf(AliasBook()) }
    var mode by remember { mutableStateOf(AliasDisplay.BOTH) }
    SpinLogTheme {
        // Preview the real editor content, but never launch a platform file chooser.
        if (show) AliasPreviewContent(members, book, mode, { book = it }, { mode = it }, { show = false })
    }
}
