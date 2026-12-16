package io.github.typekmt.spinlog.core.alias

import io.github.typekmt.spinlog.core.model.SpotifyEntityType
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import java.util.Locale

private typealias AliasKey = Pair<String, AliasField>

private fun AliasTarget.hasTrackId(): Boolean =
    SpotifyLinks.parse(trackUri)?.let { it.entityType == SpotifyEntityType.TRACK && it.spotifyUri == trackUri } == true

/**
 * Immutable, in-memory overlay, independent of the playback store.
 * Use complete, distinct archive members (not the visible page or representative track).
 * Never pass rendered strings back into hashing, linking, ranking, artwork or image export.
 */
class AliasBook private constructor(private val rows: Map<AliasKey, AliasEntry>) {
    constructor() : this(emptyMap())

    val entries: List<AliasEntry> get() = rows.values.toList()
    val hasEntries: Boolean get() = rows.isNotEmpty()
    val size: Int get() = rows.size

    fun value(target: AliasTarget, field: AliasField): String? = rows[target.token to field]?.value

    fun display(target: AliasTarget, field: AliasField, mode: AliasDisplay): String? {
        val original = target.original(field) ?: return null
        val alias = value(target, field) ?: return original
        return when (mode) {
            AliasDisplay.ORIGINAL -> original
            AliasDisplay.PREFERRED -> alias
            AliasDisplay.BOTH -> if (alias == original) original else "$alias（$original）"
        }
    }

    /** Apply an explicit field edit to selected members only. Null undoes the edit. */
    fun edit(selected: Collection<AliasTarget>, field: AliasField, name: String?): AliasBook {
        require(selected.isNotEmpty())
        val next = rows.toMutableMap()
        for (member in selected) {
            require(member.original(field) != null)
            val key = member.token to field
            if (name == null) next.remove(key) else next[key] = AliasEntry(member.token, field, name)
            require(next.size <= AliasTransfer.MAX_ENTRIES)
        }
        return AliasBook(next)
    }

    /** A matching rendered string alone does not imply consent to relabel a group. */
    fun groupAlias(allGroupMembers: Iterable<AliasTarget?>, field: AliasField): String? {
        var common: String? = null
        for (member in allGroupMembers) {
            val alias = value(member ?: return null, field) ?: return null
            if (common != null && common != alias) return null
            common = alias
        }
        return common
    }

    /** Name filter for the editor. Raw and approved forms are both searchable in every mode. */
    fun matches(target: AliasTarget, query: String): Boolean {
        val terms = query.lowercase(Locale.ROOT).split(SPACES).filter(String::isNotEmpty)
        if (terms.isEmpty()) return true
        val names = AliasField.entries.flatMap { field ->
            listOfNotNull(target.original(field), value(target, field)).map { it.lowercase(Locale.ROOT) }
        }
        return terms.all { term -> names.any { term in it || term in it.filterNot(Char::isWhitespace) } }
    }

    /**
     * Only a complete matching member in the current archive can be offered.
     * Keep unmatched, missing-field, ambiguous and previously edited entries out of bulk approval.
     * The file is a personal dictionary, not proof of an official name.
     */
    fun offers(members: Iterable<AliasTarget>, imported: Collection<AliasEntry>): List<AliasEntry> {
        require(imported.size <= AliasTransfer.MAX_ENTRIES)
        val byToken = members.associateBy { it.token }
        return imported.groupBy { it.token to it.field }.mapNotNull { (key, entries) ->
            val entry = entries.singleOrNull() ?: return@mapNotNull null
            val member = byToken[entry.token] ?: return@mapNotNull null
            entry.takeIf { key !in rows && member.original(entry.field) != null && member.hasTrackId() }
        }
    }

    /**
     * File-only recovery for rows without a verified track URI. These records are not suggestions:
     * the caller must display the exact raw track/credit/album and confirm each separately.
     */
    fun manualRecoveryRows(members: Iterable<AliasTarget>, imported: Collection<AliasEntry>): List<AliasEntry> {
        require(imported.size <= AliasTransfer.MAX_ENTRIES)
        val byToken = members.associateBy { it.token }
        return imported.groupBy { it.token to it.field }.mapNotNull { (_, values) ->
            val entry = values.singleOrNull() ?: return@mapNotNull null
            val target = byToken[entry.token] ?: return@mapNotNull null
            entry.takeIf { canRecoverIndividually(target, it) }
        }
    }

    /** Recover one reviewed exact match; never overwrite an existing edit or apply a batch. */
    fun recoverIndividually(target: AliasTarget, entry: AliasEntry): AliasBook {
        require(canRecoverIndividually(target, entry))
        return edit(listOf(target), entry.field, entry.value)
    }

    private fun canRecoverIndividually(target: AliasTarget, entry: AliasEntry): Boolean =
        target.token == entry.token && !target.hasTrackId() && target.original(entry.field) != null &&
            value(target, entry.field) == null

    /** Recheck at approval. One stale selection rejects the whole batch, never overwrites edits. */
    fun approve(members: Iterable<AliasTarget>, selected: Collection<AliasEntry>): AliasBook {
        if (selected.isEmpty()) return this
        require(selected.size <= AliasTransfer.MAX_ENTRIES - rows.size)
        require(offers(members, selected).size == selected.size)
        return AliasBook(rows + selected.associateBy { it.token to it.field })
    }

    /**
     * Non-authoritative reference only: two spellings observed under one track URI,
     * same media, complete credit string and album. Never infer artist/album identity
     * from that URI, never split credits and never auto-apply a different title.
     */
    fun observedTitles(members: Iterable<AliasTarget>): List<AliasEntry> {
        val exact = members.distinctBy { it.token }.filter {
            it.artist?.isNotBlank() == true && it.album?.isNotBlank() == true &&
                it.title?.isNotBlank() == true && it.hasTrackId()
        }
        return exact.groupBy { it.media to it.trackUri }.values.mapNotNull { variants ->
            if (variants.size != 2) return@mapNotNull null
            val alternative = variants.singleOrNull { JAPANESE_SCRIPT.containsMatchIn(it.title!!) }
                ?: return@mapNotNull null
            val current = variants.single { it !== alternative }
            if (current.artist != alternative.artist || current.album != alternative.album ||
                value(current, AliasField.TRACK) != null || !validAlias(alternative.title!!)
            ) return@mapNotNull null
            AliasEntry(current.token, AliasField.TRACK, alternative.title)
        }
    }

    private companion object {
        val SPACES = Regex("[\\s\\p{Z}]+")
        val JAPANESE_SCRIPT = Regex("[ぁ-ゖァ-ヺ一-龯]")
    }
}
