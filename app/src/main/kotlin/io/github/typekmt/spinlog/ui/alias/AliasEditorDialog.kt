package io.github.typekmt.spinlog.ui.alias

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.typekmt.spinlog.core.alias.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AliasEditorDialog(
    members: List<AliasTarget>,
    book: AliasBook,
    mode: AliasDisplay,
    onBookChange: (AliasBook) -> Unit,
    onModeChange: (AliasDisplay) -> Unit,
    onDismiss: () -> Unit
) {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val transfer: AliasFileTransfer = viewModel()
    val imported = transfer.imported
    val busy = transfer.busy
    val notice = transfer.notice
    var explainExport by remember { mutableStateOf(false) }

    val chooseImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        transfer.receiveImport(resolver, uri)
    }
    val chooseExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        transfer.receiveExport(resolver, uri)
    }
    val close = {
        transfer.clearIdle()
        onDismiss()
    }

    Dialog(onDismissRequest = { if (!busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(12.dp).widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.94f),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            AliasEditorContent(
                members, book, mode, onBookChange, onModeChange, close,
                imported, busy, notice, transfer::postNotice,
                onImport = {
                    if (transfer.startImport()) try {
                        chooseImport.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    } catch (_: android.content.ActivityNotFoundException) {
                        transfer.pickerUnavailable()
                    }
                },
                onExport = { explainExport = true }
            )
        }
    }
    if (explainExport) {
        AlertDialog(
            onDismissRequest = { explainExport = false },
            title = { Text("表示名を書き出す") },
            text = {
                Text("暗号化されません。入力した名前と照合用の値が第三者に読まれる場合があります。" +
                    "クラウドの保存先を選ぶと端末外と同期される場合があります。再生履歴は含みません。")
            },
            dismissButton = { TextButton(onClick = { explainExport = false }) { Text("やめる") } },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    explainExport = false
                    if (transfer.startExport(book.entries)) try {
                        chooseExport.launch("SpinLog-display-names.json")
                    } catch (_: android.content.ActivityNotFoundException) {
                        transfer.pickerUnavailable()
                    }
                }) { Text("保存先を選ぶ") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AliasEditorContent(
    members: List<AliasTarget>,
    book: AliasBook,
    mode: AliasDisplay,
    onBookChange: (AliasBook) -> Unit,
    onModeChange: (AliasDisplay) -> Unit,
    onDismiss: () -> Unit,
    imported: List<AliasEntry>,
    busy: Boolean,
    notice: String?,
    setNotice: (String) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit
) {
    var field by remember { mutableStateOf(AliasField.ARTIST) }
    var search by remember { mutableStateOf("") }
    var panel by remember { mutableStateOf(EditorPanel.ALL) }
    val request = remember(members, book, imported, field, search, panel, busy) {
        EditorRequest(members, book, imported, field, search, panel)
    }
    // Replacing a file, changing the archive, searching or entering a transfer dismisses
    // stale selections and confirmations. Never render an index for a superseded request.
    var selection by remember(request) { mutableStateOf(emptySet<String>()) }
    var limit by remember(request) { mutableIntStateOf(60) }
    var editing by remember(request) { mutableStateOf(false) }
    var reset by remember(request) { mutableStateOf(false) }
    var recovery by remember(request) { mutableStateOf<AliasEntry?>(null) }
    var draft by remember(request, editing) { mutableStateOf("") }
    val computed by produceState<Pair<EditorRequest, EditorIndex>?>(null, request) {
        value = request to withContext(Dispatchers.Default) { request.prepare() }
    }
    val index = computed?.takeIf { it.first === request }?.second
    val visible = index?.visible.orEmpty()
    val selectedMembers = selection.mapNotNull { index?.byToken?.get(it) }
    val canAct = !busy && index != null && selectedMembers.size == selection.size && selection.isNotEmpty()
    val showOffers = panel == EditorPanel.CANDIDATES
    val showRecovery = panel == EditorPanel.RECOVERY
    val applyChanges = fun(block: () -> AliasBook) {
        try {
            onBookChange(block())
            selection = emptySet()
            setNotice("表示名を反映しました。再生履歴と集計は変更していません。")
        } catch (_: IllegalArgumentException) {
            setNotice("表示名を変更できませんでした。対象または登録数をご確認ください。")
        }
    }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("表示名", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onDismiss, enabled = !busy) { Text("閉じる") }
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.weight(1f), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("この画面で変えるのは見え方だけ。原文・再生履歴・順位はそのままです。")
                Text("編集はアプリを閉じるまで。残す場合は表示名ファイルを書き出してください。",
                    style = MaterialTheme.typography.bodySmall)
                if (notice != null) Text(notice, style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AliasDisplay.entries.forEach { choice ->
                        FilterChip(selected = mode == choice, onClick = { onModeChange(choice) },
                            label = { Text(choice.caption) })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AliasField.entries.forEach { choice ->
                        FilterChip(selected = field == choice, onClick = { field = choice },
                            label = { Text(choice.caption) })
                    }
                }
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("原文・変更後の名前で絞り込む") })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(showOffers, {
                        panel = if (showOffers) EditorPanel.ALL else EditorPanel.CANDIDATES
                    }, label = { Text("候補のみ") })
                    FilterChip(panel == EditorPanel.EDITED, {
                        panel = if (panel == EditorPanel.EDITED) EditorPanel.ALL else EditorPanel.EDITED
                    }, label = { Text("変更済みのみ") })
                    if (imported.isNotEmpty() || showRecovery) FilterChip(showRecovery, {
                        panel = if (showRecovery) EditorPanel.ALL else EditorPanel.RECOVERY
                    }, label = { Text("IDなしの復元") })
                    TextButton(onClick = onImport, enabled = !busy) { Text("名前を読み込む") }
                    TextButton(onClick = onExport, enabled = !busy && book.hasEntries) { Text("名前を書き出す") }
                }
                if (index == null) {
                    Text("名前を準備しています…")
                } else {
                    Text(if (showRecovery) "${visible.size}件" else "${visible.size}件 ／ ${selection.size}件選択")
                    if (showOffers) {
                        Text("候補は同じ曲IDの別表記または読み込んだ表示名です。正式名称の保証はありません。",
                            style = MaterialTheme.typography.bodySmall)
                        if (visible.isNotEmpty()) TextButton(
                            enabled = !busy && visible.size <= AliasTransfer.MAX_ENTRIES - book.size,
                            onClick = { selection = visible.mapTo(mutableSetOf()) { it.token } }
                        ) { Text("該当する候補 ${visible.size} 件を選ぶ") }
                    } else if (showRecovery) {
                        Text("照合した原文を確認し、1件ずつ戻せます。曲IDがないため一括反映はできません。",
                            style = MaterialTheme.typography.bodySmall)
                    } else Text("同じ名前でも盤・曲ID・名義が違う場合は別行です。変更する行だけを選んでください。",
                        style = MaterialTheme.typography.bodySmall)
                    if (visible.isEmpty()) Text(if (members.isEmpty()) "まだ編集できる曲がありません。" else "該当する項目はありません。")
                }
            }
            items(visible.take(limit), key = { it.token }, contentType = { "alias-target" }) { member ->
                val entry = index?.recovery?.get(member.token)
                if (entry != null) {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(member.description(), style = MaterialTheme.typography.titleMedium)
                            Text("ファイルの表示名：${entry.value}")
                            TextButton(enabled = !busy, onClick = { recovery = entry }) {
                                Text("原文と照合して戻す")
                            }
                        }
                    }
                } else {
                    val checked = member.token in selection
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = !busy, role = Role.Checkbox) {
                            selection = if (it) selection + member.token else selection - member.token
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked, onCheckedChange = null)
                        Column(Modifier.weight(1f)) {
                            Text(book.display(member, field, mode).orEmpty(), style = MaterialTheme.typography.titleMedium)
                            Text(member.description(), style = MaterialTheme.typography.bodySmall)
                            index?.offers?.get(member.token)?.let { Text("候補：${it.value}") }
                            if (member.trackUri == null) Text("曲IDなし・一括候補の対象外", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (visible.size > limit) item {
                TextButton(onClick = { limit += 60 }) { Text("次の60件を表示") }
            }
        }
        if (selection.isNotEmpty()) {
            HorizontalDivider()
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showOffers) {
                    Button(enabled = canAct, onClick = {
                        val candidates = selection.mapNotNull { index?.offers?.get(it) }
                        if (candidates.size == selection.size) applyChanges { book.approve(members, candidates) }
                    }) { Text("候補を ${selection.size} 件に反映") }
                } else {
                    Button(enabled = canAct, onClick = { editing = true }) { Text("${selection.size} 件の名前を編集") }
                    TextButton(
                        enabled = canAct && selectedMembers.any { book.value(it, field) != null },
                        onClick = { reset = true }
                    ) { Text("原文に戻す") }
                }
                TextButton(onClick = { selection = emptySet() }) { Text("選択解除") }
            }
        }
    }
    val recoveryEntry = recovery
    val recoveryTarget = index?.byToken?.get(recoveryEntry?.token)
    if (recoveryEntry != null && recoveryTarget != null && index?.recovery?.get(recoveryEntry.token) == recoveryEntry) {
        AlertDialog(
            onDismissRequest = { recovery = null },
            title = { Text("この1件の表示名を戻す") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(recoveryTarget.description())
                    Text("${recoveryEntry.field.caption}：${recoveryTarget.original(recoveryEntry.field)} → ${recoveryEntry.value}")
                    Text("曲IDがないため、原文・盤・名義まで同じ録音は区別できません。別の録音と思われる場合は反映しないでください。")
                }
            },
            dismissButton = { TextButton(onClick = { recovery = null }) { Text("やめる") } },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    applyChanges { book.recoverIndividually(recoveryTarget, recoveryEntry) }
                    recovery = null
                }) { Text("この1件に反映") }
            }
        )
    }
    if (editing || reset) AlertDialog(
        onDismissRequest = { editing = false; reset = false },
        title = { Text(if (reset) "選んだ項目を原文に戻す" else "${field.caption}の表示名を変更") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("選択した ${selection.size} 件だけに反映します。")
                if (!reset) OutlinedTextField(
                    draft, { if (it.length <= 200) draft = it }, singleLine = true,
                    label = { Text("表示名") }
                )
            }
        },
        dismissButton = { TextButton(onClick = { editing = false; reset = false }) { Text("やめる") } },
        confirmButton = {
            Button(enabled = canAct && (reset || validAlias(draft)), onClick = {
                val name = if (reset) null else draft
                applyChanges { book.edit(selectedMembers, field, name) }
                editing = false
                reset = false
            }) { Text("反映") }
        }
    )
}

private enum class EditorPanel { ALL, EDITED, CANDIDATES, RECOVERY }

private class EditorRequest(
    private val members: List<AliasTarget>,
    private val book: AliasBook,
    private val imported: List<AliasEntry>,
    private val field: AliasField,
    private val search: String,
    private val panel: EditorPanel
) {
    fun prepare(): EditorIndex {
        val byToken = members.associateBy { it.token }
        val file = if (panel == EditorPanel.CANDIDATES) book.offers(members, imported).filter { it.field == field } else emptyList()
        val local = if (panel == EditorPanel.CANDIDATES && field == AliasField.TRACK) book.observedTitles(members) else emptyList()
        val offers = (file + local).groupBy { it.token }.mapNotNull { (_, entries) ->
            // Never pick a source automatically if it disagrees with another candidate.
            entries.distinct().singleOrNull()
        }.associateBy { it.token }
        val recovery = if (panel == EditorPanel.RECOVERY) {
            book.manualRecoveryRows(members, imported).filter { it.field == field }.associateBy { it.token }
        } else emptyMap()
        val visible = members.filter { target ->
            target.original(field) != null && when (panel) {
                EditorPanel.ALL -> true
                EditorPanel.EDITED -> book.value(target, field) != null
                EditorPanel.CANDIDATES -> target.token in offers
                EditorPanel.RECOVERY -> target.token in recovery
            } && book.matches(target, search)
        }
        return EditorIndex(byToken, visible, offers, recovery)
    }
}

private data class EditorIndex(
    val byToken: Map<String, AliasTarget>,
    val visible: List<AliasTarget>,
    val offers: Map<String, AliasEntry>,
    val recovery: Map<String, AliasEntry>
)

private fun AliasTarget.description(): String = buildString {
    append(title ?: "曲名なし")
    artist?.let { append(" ／ ").append(it) }
    album?.let { append(" ／ ").append(it) }
}

private val AliasField.caption get() = when (this) {
    AliasField.ARTIST -> "アーティスト"
    AliasField.TRACK -> "曲"
    AliasField.ALBUM -> "アルバム"
}

private val AliasDisplay.caption get() = when (this) {
    AliasDisplay.ORIGINAL -> "原文"
    AliasDisplay.PREFERRED -> "変更後を優先"
    AliasDisplay.BOTH -> "併記"
}

/** Invoke only in the synthetic toolkit preview. */
@Composable
internal fun AliasPreviewContent(
    members: List<AliasTarget>,
    book: AliasBook,
    mode: AliasDisplay,
    onBookChange: (AliasBook) -> Unit,
    onModeChange: (AliasDisplay) -> Unit,
    onDismiss: () -> Unit
) {
    var notice by remember { mutableStateOf<String?>("プレビュー：架空データのみ。ファイルにはアクセスしません。") }
    Surface {
        AliasEditorContent(
            members, book, mode, onBookChange, onModeChange, onDismiss, emptyList(),
            false, notice, { notice = it }, {}, {}
        )
    }
}
