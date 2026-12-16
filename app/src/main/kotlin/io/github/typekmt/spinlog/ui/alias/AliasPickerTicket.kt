package io.github.typekmt.spinlog.ui.alias

import io.github.typekmt.spinlog.core.alias.AliasEntry

/** A single chooser approval, in memory only. Resolve on the UI thread. */
internal class AliasPickerTicket {
    enum class Kind { IMPORT, EXPORT }
    data class Pick(val kind: Kind, val entries: List<AliasEntry>)

    private var pick: Pick? = null

    fun arm(kind: Kind, entries: List<AliasEntry> = emptyList()): Boolean {
        if (pick != null || kind == Kind.EXPORT && entries.isEmpty()) return false
        pick = Pick(kind, entries.toList())
        return true
    }

    fun take(kind: Kind): Pick? {
        val approved = pick?.takeIf { it.kind == kind } ?: return null
        pick = null
        return approved
    }

    fun cancel() { pick = null }
}
