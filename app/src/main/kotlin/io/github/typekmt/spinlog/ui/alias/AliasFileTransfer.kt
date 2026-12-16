package io.github.typekmt.spinlog.ui.alias

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.typekmt.spinlog.core.alias.AliasEntry
import io.github.typekmt.spinlog.core.alias.AliasTransfer
import io.github.typekmt.spinlog.core.alias.readAliasEntries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Retain only the approved file operation across configuration changes, never across process death. */
internal class AliasFileTransfer : ViewModel() {
    private val ticket = AliasPickerTicket()

    var imported by mutableStateOf<List<AliasEntry>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    fun postNotice(message: String) { notice = message }

    fun startImport(): Boolean = start(AliasPickerTicket.Kind.IMPORT)
    fun startExport(entries: List<AliasEntry>): Boolean = start(AliasPickerTicket.Kind.EXPORT, entries)

    private fun start(kind: AliasPickerTicket.Kind, entries: List<AliasEntry> = emptyList()): Boolean {
        if (busy || !ticket.arm(kind, entries)) return false
        busy = true
        notice = "ファイルを選択しています…"
        return true
    }

    fun pickerUnavailable() {
        ticket.cancel()
        busy = false
        notice = "この端末ではファイル選択を開けませんでした。"
    }

    fun clearIdle() {
        if (busy) return
        imported = emptyList()
        notice = null
    }

    fun receiveImport(resolver: ContentResolver, uri: Uri?) {
        if (ticket.take(AliasPickerTicket.Kind.IMPORT) == null) {
            if (uri != null && !busy) notice = "読み込み操作を引き継げませんでした。ファイルをもう一度選んでください。"
            return
        }
        if (uri == null) {
            cancelled()
            return
        }
        // If this replacement fails, never show the previous file as though it were the new one.
        imported = emptyList()
        runTransfer("読み込んでいます…") {
            imported = withContext(Dispatchers.IO) {
                resolver.openInputStream(uri)?.use(::readAliasEntries) ?: throw IOException()
            }
            "表示名を読み込みました。「候補のみ」または「IDなしの復元」から内容を確認してください。"
        }
    }

    fun receiveExport(resolver: ContentResolver, uri: Uri?) {
        val approved = ticket.take(AliasPickerTicket.Kind.EXPORT)
        if (approved == null) {
            if (uri != null && !busy) {
                notice = "書き出し操作を引き継げなかったため、内容は保存していません。空のファイルができた場合は不要です。"
            }
            return
        }
        if (uri == null) {
            cancelled()
            return
        }
        runTransfer("書き出しています…") {
            withContext(Dispatchers.IO) {
                val bytes = AliasTransfer.encode(approved.entries)
                resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: throw IOException()
            }
            "表示名ファイルを書き出しました（${approved.entries.size}件）。再生履歴は含んでいません。"
        }
    }

    private fun cancelled() {
        busy = false
        notice = "ファイル選択を取り消しました。"
    }

    private fun runTransfer(progress: String, task: suspend () -> String) {
        notice = progress
        viewModelScope.launch {
            try {
                notice = task()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: IOException) {
                notice = "ファイルを処理できませんでした。すでに設定した表示名は変更していません。"
            } catch (_: IllegalArgumentException) {
                notice = "読み込めない形式か、上限を超えています。すでに設定した表示名は変更していません。"
            } catch (_: SecurityException) {
                notice = "選んだファイルにアクセスできません。"
            } finally {
                busy = false
            }
        }
    }
}
