package io.github.typekmt.spinlog.ui.alias

import io.github.typekmt.spinlog.core.alias.AliasBook
import io.github.typekmt.spinlog.core.alias.AliasDisplay
import io.github.typekmt.spinlog.core.alias.AliasField
import io.github.typekmt.spinlog.core.alias.AliasTarget
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.RankingCategory
import java.util.Locale

/**
 * Presentation and search strings only; callers keep the original rank rows / targets / URI.
 * Build once per archive emission and set of edits, off the main thread. The result never retains
 * playback rows. Null/missing/unapproved members block a group rename across the entire archive.
 */
class AliasPresentation private constructor(
    val members: List<AliasTarget>,
    private val labels: Map<MemberIdentity, MemberLabels>,
    private val trackLabels: Map<String, String>,
    private val artistLabels: Map<String, String>,
    private val trackArtistLabels: Map<String, String>,
    private val albumLabels: Map<String, String>,
    private val mode: AliasDisplay
) {
    private val aliasUris = labels.keys.mapNotNull { it.uri }.toSet()
    private val aliasTitlesWithoutUri = labels.keys.asSequence().filter { it.uri == null }.map { it.title }.toSet()

    private fun lookup(record: NormalizedPlaybackRecord): MemberLabels? {
        val uri = record.spotifyTrackUri
        if (uri == null) {
            if (record.trackName !in aliasTitlesWithoutUri) return null
        } else if (uri !in aliasUris) {
            return null
        }
        // A coarse guard may reject a miss, never confirm an identity.
        return labels[MemberIdentity.of(record)]
    }

    fun title(record: NormalizedPlaybackRecord): String =
        display(record.displayTitle, alias(record, AliasField.TRACK))

    fun creator(record: NormalizedPlaybackRecord): String =
        display(record.displayCreator, alias(record, AliasField.ARTIST))

    fun album(record: NormalizedPlaybackRecord): String? =
        record.albumName?.let { display(it, alias(record, AliasField.ALBUM)) }

    /** Lowercase alternatives for the existing token predicate, including joined Japanese names. */
    fun appendableNames(record: NormalizedPlaybackRecord): List<String> {
        return lookup(record)?.searchNames.orEmpty()
    }

    fun rankedLabels(item: RankedItem, category: RankingCategory): Pair<String, String?> {
        if (mode == AliasDisplay.ORIGINAL) return item.title to item.subtitle
        val label = when (category) {
            RankingCategory.TRACKS -> trackLabels[item.key]
            RankingCategory.ARTISTS -> artistLabels[item.key]
            RankingCategory.ALBUMS -> albumLabels[item.key]
        }
        // Track subtitle is the representative creator. Album's creator requires a separate
        // whole-membership check; retain the existing subtitle rather than guess.
        val subtitle = if (category == RankingCategory.TRACKS) {
            item.subtitle?.let { display(it, trackArtistLabels[item.key]) }
        } else {
            item.subtitle
        }
        return display(item.title, label) to subtitle
    }

    fun targetTitle(target: DeepDiveTarget): String = display(
        target.displayTitle,
        when (target) {
            is DeepDiveTarget.Track -> trackLabels[target.itemKey]
            is DeepDiveTarget.Artist -> artistLabels[target.creatorKey]
            is DeepDiveTarget.Album -> albumLabels[target.albumKey]
        }
    )

    fun targetSubtitle(target: DeepDiveTarget): String? =
        target.displaySubtitle?.let {
            display(it, (target as? DeepDiveTarget.Track)?.let { track -> trackArtistLabels[track.itemKey] })
        }

    private fun alias(record: NormalizedPlaybackRecord, field: AliasField): String? =
        if (mode == AliasDisplay.ORIGINAL || labels.isEmpty()) null
        else lookup(record)?.byField?.get(field)

    private fun display(original: String, alias: String?): String = when {
        alias == null || alias == original || mode == AliasDisplay.ORIGINAL -> original
        mode == AliasDisplay.PREFERRED -> alias
        else -> "$alias（$original）"
    }

    private class MemberLabels(val byField: Map<AliasField, String>) {
        val searchNames = byField.values.flatMap { name ->
            val lower = name.lowercase(Locale.ROOT)
            val joined = lower.filterNot(Char::isWhitespace)
            if (lower == joined) listOf(lower) else listOf(lower, joined)
        }.distinct()
    }

    // The original stable item key incorporates URI/fallback properties. No play-event fields
    // are needed. The raw fields still separate identifier matches with a different release.
    private data class MemberIdentity(
        val media: MediaType,
        val item: String,
        val uri: String?,
        val title: String?,
        val artist: String?,
        val album: String?
    ) {
        companion object {
            fun of(r: NormalizedPlaybackRecord) = MemberIdentity(
                r.mediaType, r.stableItemKey, r.spotifyTrackUri, r.trackName, r.artistName, r.albumName
            )
        }
    }

    // Key absence means unseen; present-null is a permanently blocked group.
    private class GroupLabels {
        private val values = HashMap<String, String?>()

        fun add(key: String?, label: String?) {
            if (key == null) return
            if (key !in values) values[key] = label
            else if (values[key] != label) values[key] = null
        }

        fun resolved(): Map<String, String> = buildMap {
            this@GroupLabels.values.forEach { (key, value) -> if (value != null) put(key, value) }
        }
    }

    companion object {
        val Original = AliasPresentation(
            emptyList(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), AliasDisplay.ORIGINAL
        )

        fun build(
            records: List<NormalizedPlaybackRecord>,
            book: AliasBook,
            mode: AliasDisplay,
            checkCancellation: () -> Unit = {}
        ): AliasPresentation {
            val seen = HashSet<MemberIdentity>()
            val members = ArrayList<AliasTarget>()
            val labels = HashMap<MemberIdentity, MemberLabels>()
            val tracks = GroupLabels()
            val artists = GroupLabels()
            val trackArtists = GroupLabels()
            val albums = GroupLabels()
            val hasAliases = book.hasEntries
            for ((index, record) in records.withIndex()) {
                if ((index and 1023) == 0) checkCancellation()
                val key = MemberIdentity.of(record)
                if (!seen.add(key)) continue
                val target = AliasTarget.from(record)
                if (target != null) members += target
                if (!hasAliases) continue
                val aliases = if (target == null) emptyMap() else buildMap {
                    for (field in AliasField.entries) {
                        val value = book.value(target, field)
                        if (value != null) put(field, value)
                    }
                }
                if (aliases.isNotEmpty()) labels[key] = MemberLabels(aliases)
                tracks.add(key.item, aliases[AliasField.TRACK])
                artists.add(record.stableCreatorKey, aliases[AliasField.ARTIST])
                trackArtists.add(key.item, aliases[AliasField.ARTIST])
                albums.add(record.stableAlbumKey, aliases[AliasField.ALBUM])
            }
            return AliasPresentation(members, labels, tracks.resolved(), artists.resolved(),
                trackArtists.resolved(), albums.resolved(), mode)
        }
    }
}
