package io.github.typekmt.spinlog.ui.alias

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.typekmt.spinlog.core.alias.*
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.ui.theme.SpinLogTheme

// Debug preview only. All names and IDs are invented. No connection to app history or storage.
private fun samples(): List<AliasTarget> {
    val song = NormalizedPlaybackRecord(
        "fixture", 0L, 60_000L, MediaType.TRACK, "Paper River", "Sample Ensemble", "Shelf",
        "spotify:track:Sample1", null, null, null, null, null, null, "fixture",
        DeviceFamily.ANDROID, null, null, null, false, false, false, false
    )
    return listOf(
        song, song.copy(trackName = "紙の川"),
        song.copy(trackName = "Second Star", spotifyTrackUri = "spotify:track:Sample2"),
        song.copy(trackName = "Paper River (Live)", spotifyTrackUri = "spotify:track:Sample3")
    ).map { requireNotNull(AliasTarget.from(it)) }
}

private val AliasField.label get() = when (this) {
    AliasField.ARTIST -> "アーティスト"
    AliasField.TRACK -> "曲"
    AliasField.ALBUM -> "アルバム"
}

@Preview(name = "名称補正 / 合成データ", widthDp = 360, heightDp = 800)
@Preview(name = "名称補正 / 狭幅", widthDp = 320, heightDp = 800, fontScale = 1.6f,
    uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AliasLabPreview() {
    SpinLogTheme {
        Surface {
            AliasLab()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AliasLab() {
    val members = remember { samples() }
    val imported = remember {
        // Simulate reading a personal dictionary. The live version has no matching entry.
        val example = AliasBook()
            .edit(members.take(3), AliasField.ARTIST, "架空アンサンブル")
            .edit(members.take(1), AliasField.ALBUM, "本棚")
        AliasTransfer.decode(AliasTransfer.encode(example.entries))
    }
    var book by remember { mutableStateOf(AliasBook()) }
    var mode by remember { mutableStateOf(AliasDisplay.BOTH) }
    var query by remember { mutableStateOf("") }
    val offers = remember(book) { book.offers(members, imported) }
    val observed = remember(book) { book.observedTitles(members) }
    var selected by remember(book) { mutableStateOf(emptySet<AliasEntry>()) }
    val shown = remember(book, query) { members.filter { book.matches(it, query) } }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("表示名の試着室", style = MaterialTheme.typography.headlineSmall)
            Text("架空データのみ。端末には保存しません。候補は正式名称の保証ではありません。")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AliasDisplay.entries.forEach { choice ->
                    val caption = when (choice) {
                        AliasDisplay.ORIGINAL -> "原文"
                        AliasDisplay.PREFERRED -> "補正優先"
                        AliasDisplay.BOTH -> "併記"
                    }
                    FilterChip(selected = mode == choice, onClick = { mode = choice }, label = { Text(caption) })
                }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("原文・確定した表示名で検索") })
            Text("一致：${shown.size}件 ／ 補正済み：${book.entries.size}項目")
        }
        items(shown, key = { it.token }) { member ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (field in listOf(AliasField.TRACK, AliasField.ARTIST, AliasField.ALBUM)) {
                        val original = member.original(field) ?: continue
                        val current = book.value(member, field)
                        val title = book.display(member, field, mode).orEmpty()
                        var draft by remember(current, field) { mutableStateOf<String?>(null) }
                        TextButton(onClick = { draft = current ?: original }) {
                            Text("${field.label}：$title　編集")
                        }
                        if (draft != null) {
                            Text("この曲・この版のみ。原文：$original")
                            OutlinedTextField(draft.orEmpty(), { draft = it }, Modifier.fillMaxWidth(),
                                label = { Text("表示名（200文字以内）") }, singleLine = true)
                            FlowRow {
                                TextButton(
                                    enabled = validAlias(draft.orEmpty()),
                                    onClick = { book = book.edit(listOf(member), field, draft); draft = null }
                                ) { Text("決定") }
                                if (current != null) {
                                    TextButton(onClick = {
                                        book = book.edit(listOf(member), field, null)
                                        draft = null
                                    }) { Text("原文に戻す") }
                                }
                                TextButton(onClick = { draft = null }) { Text("やめる") }
                            }
                        }
                    }
                    observed.firstOrNull { it.token == member.token }?.let { hint ->
                        TextButton(onClick = { book = book.approve(members, listOf(hint)) }) {
                            Text("同じ曲IDの別表記「${hint.value}」を採用")
                        }
                    }
                }
            }
        }
        if (offers.isNotEmpty()) {
            item {
                Text("移送ファイルの候補", style = MaterialTheme.typography.titleLarge)
                Text("検索対象外も含む全候補です。原文と曲を確認し、反映する項目を選んでください。")
            }
            items(offers, key = { it.token + it.field.name }) { offer ->
                val member = members.first { it.token == offer.token }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                        value = offer in selected, role = Role.Checkbox,
                        onValueChange = { selected = if (it) selected + offer else selected - offer }
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(offer in selected, onCheckedChange = null)
                    Text("${member.title} ・ ${offer.field.label}\n${member.original(offer.field)} → ${offer.value}")
                }
            }
            item {
                Button(
                    enabled = selected.isNotEmpty(),
                    onClick = { book = book.approve(members, selected) }
                ) { Text("選んだ${selected.size}項目を反映") }
            }
        }
    }
}
