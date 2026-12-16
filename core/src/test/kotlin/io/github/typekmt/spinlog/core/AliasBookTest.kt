package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.alias.*
import io.github.typekmt.spinlog.core.alias.AliasField.*
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.*
import io.github.typekmt.spinlog.core.parser.RecordHasher
import org.junit.Assert.*
import org.junit.Test

class AliasBookTest {
    private val sample = NormalizedPlaybackRecord(
        "synthetic", 10, 40_000, MediaType.TRACK, "Paper", "Imagined Name", "Shelf",
        "spotify:track:Fixture1", null, null, null, null, null, null, "test",
        DeviceFamily.ANDROID, null, null, null, false, false, false, false
    )
    private fun target(r: NormalizedPlaybackRecord) = requireNotNull(AliasTarget.from(r))
    private val a = target(sample)
    private val b = target(sample.copy(spotifyTrackUri = "spotify:track:Fixture2", trackName = "Other"))
    private val empty = AliasBook()
    private val renamed = empty.edit(listOf(a), ARTIST, "架空 名")

    @Test fun strictScopeSeparatesEditionMediaAndCreditsNotPlayEvents() {
        val changes = listOf(
            sample.copy(artistName = "Imagined Name & Guest"),
            sample.copy(artistName = "imagined name"),
            sample.copy(mediaType = MediaType.VIDEO_TRACK),
            sample.copy(trackName = "Paper (Live)"),
            sample.copy(albumName = "Shelf II"),
            sample.copy(spotifyTrackUri = "spotify:track:Fixture2")
        )
        for (other in changes) assertNull(renamed.value(target(other), ARTIST))
        val repeat = target(sample.copy(playedAtEpochMs = 60, recordHash = "different"))
        assertEquals("架空 名", renamed.value(repeat, ARTIST))
        assertNull(renamed.value(b, ARTIST))
    }

    @Test fun fallbackIdentityGuardsNullEmptyCaseAndSeparators() {
        val base = sample.copy(spotifyTrackUri = null, albumName = null)
        val tokens = listOf(
            base, base.copy(albumName = ""), base.copy(trackName = "paper"),
            base.copy(trackName = "a|b", artistName = "c"),
            base.copy(trackName = "a", artistName = "b|c")
        ).map { target(it).token }
        assertEquals(5, tokens.toSet().size)
    }

    @Test fun placeholdersOtherMediaAndMalformedTextCannotBeEdited() {
        assertNull(AliasTarget.from(sample.copy(mediaType = MediaType.PODCAST)))
        assertNull(AliasTarget.from(sample.copy(artistName = "\uD800")))
        val missing = target(sample.copy(artistName = null))
        assertNull(empty.display(missing, ARTIST, AliasDisplay.PREFERRED))
        assertThrows(IllegalArgumentException::class.java) {
            empty.edit(listOf(a, missing), ARTIST, "変更")
        }
        assertTrue(empty.entries.isEmpty())
    }

    @Test fun mixedQueryMatchesBothFormsButNotOtherMembers() {
        val both = renamed.edit(listOf(a), TRACK, "紙の川")
        assertTrue(both.matches(a, "架空名 PAPER"))
        assertTrue(both.matches(a, "imagined　紙の"))
        assertTrue(both.matches(a, "SHELF 架空 名"))
        assertFalse(both.matches(b, "架空"))
        assertFalse(both.matches(a, "紙の ない単語"))
    }

    @Test fun displayModesAndRevertArePerField() {
        val book = renamed.edit(listOf(a), ALBUM, "本棚").edit(listOf(a), TRACK, "紙")
        assertEquals("Paper", book.display(a, TRACK, AliasDisplay.ORIGINAL))
        assertEquals("紙", book.display(a, TRACK, AliasDisplay.PREFERRED))
        assertEquals("紙（Paper）", book.display(a, TRACK, AliasDisplay.BOTH))
        val reverted = book.edit(listOf(a), TRACK, null)
        assertEquals("Paper", reverted.display(a, TRACK, AliasDisplay.BOTH))
        assertEquals("本棚", reverted.value(a, ALBUM))
        assertEquals("架空 名", reverted.value(a, ARTIST))
        assertFalse(reverted.matches(a, "紙"))
    }

    @Test fun matchingUneditedOriginalIsNotGroupConsent() {
        val c = target(sample.copy(artistName = "IMAGINED NAME"))
        val partial = empty.edit(listOf(a), ARTIST, c.artist)
        assertNull(partial.groupAlias(listOf(a, c), ARTIST))
        val full = partial.edit(listOf(c), ARTIST, c.artist)
        assertEquals(c.artist, full.groupAlias(listOf(a, c), ARTIST))
        assertNull(full.groupAlias(listOf(a, b, c), ARTIST))
        assertNull(full.groupAlias(listOf(a, c, null), ARTIST))
        assertNull(full.groupAlias(emptyList(), ARTIST))
        assertNull(renamed.edit(listOf(b), ARTIST, "別").groupAlias(listOf(a, b), ARTIST))
    }

    @Test fun dictionaryIsOptInAndNeverOverwritesExistingOrUnknownTargets() {
        val artist = AliasEntry(a.token, ARTIST, "補正")
        val album = AliasEntry(a.token, ALBUM, "棚")
        val absent = AliasEntry(b.token, TRACK, "別")
        val dictionary = listOf(artist, album, absent)
        assertEquals(listOf(album), renamed.offers(listOf(a), dictionary))
        assertSame(renamed, renamed.approve(listOf(a), emptyList()))
        assertThrows(IllegalArgumentException::class.java) { renamed.approve(listOf(a), dictionary) }
        assertThrows(IllegalArgumentException::class.java) { renamed.approve(listOf(a, b), dictionary) }
        assertEquals(1, renamed.entries.size)
        assertTrue(empty.offers(listOf(a), listOf(artist, artist.copy(value = "競合"))).isEmpty())
        val approved = empty.approve(listOf(a), listOf(artist, album))
        assertEquals("補正", approved.value(a, ARTIST))
        assertEquals("棚", approved.value(a, ALBUM))
        assertNull(approved.value(b, TRACK))
    }

    @Test fun missingOrNonCanonicalTrackIdNeverQualifiesForBulkApproval() {
        for (uri in listOf(null, "spotify:artist:Sample1", "spotify:track:Sample1 ", "malformed")) {
            val member = target(sample.copy(spotifyTrackUri = uri))
            val manual = empty.edit(listOf(member), ARTIST, "手動のみ")
            assertEquals("手動のみ", manual.value(member, ARTIST))
            assertTrue(empty.offers(listOf(member), manual.entries).isEmpty())
            assertThrows(IllegalArgumentException::class.java) {
                empty.approve(listOf(member), manual.entries)
            }
        }
    }

    @Test fun transferRecoversNoUriEntryOnceOnlyAfterExactIndividualReview() {
        val member = target(sample.copy(spotifyTrackUri = null))
        val saved = empty.edit(listOf(member), ARTIST, "承認済みの別表示")
        val imported = AliasTransfer.decode(AliasTransfer.encode(saved.entries))
        val entry = imported.single()
        assertTrue(empty.offers(listOf(member), imported).isEmpty())
        assertEquals(listOf(entry), empty.manualRecoveryRows(listOf(member), imported))
        assertTrue(empty.entries.isEmpty())
        val recovered = empty.recoverIndividually(member, entry)
        assertEquals(saved.entries, recovered.entries)
        assertTrue(recovered.manualRecoveryRows(listOf(member), imported).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { recovered.recoverIndividually(member, entry) }
    }

    @Test fun individualRecoveryRejectsDifferentRecordMissingFieldAndAmbiguousFile() {
        val member = target(sample.copy(spotifyTrackUri = null))
        val different = target(sample.copy(spotifyTrackUri = null, artistName = "Another Artist"))
        val entry = AliasEntry(member.token, ARTIST, "別表示")
        assertTrue(empty.manualRecoveryRows(listOf(different), listOf(entry)).isEmpty())
        assertTrue(empty.manualRecoveryRows(listOf(member), listOf(entry, entry.copy(value = "競合"))).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { empty.recoverIndividually(different, entry) }
        assertThrows(IllegalArgumentException::class.java) { empty.recoverIndividually(a, AliasEntry(a.token, ARTIST, "強いID")) }
        val missing = target(sample.copy(spotifyTrackUri = null, artistName = null))
        assertThrows(IllegalArgumentException::class.java) {
            empty.recoverIndividually(missing, AliasEntry(missing.token, ARTIST, "欠損"))
        }
    }

    @Test fun dictionaryBatchHandles965WithoutMergingIdentities() {
        val members = (1..965).map { i ->
            target(sample.copy(artistName = "test$i", spotifyTrackUri = "spotify:track:sample$i"))
        }
        val names = members.mapIndexed { i, member -> AliasEntry(member.token, ARTIST, "架空$i") }
        val offered = empty.offers(members, AliasTransfer.decode(AliasTransfer.encode(names)))
        val approved = empty.approve(members, offered)
        assertEquals(names, approved.entries)
        assertEquals("架空964", approved.value(members.last(), ARTIST))
        assertEquals(0, empty.entries.size)
    }

    @Test fun otherSpellingsNeedExactTrackAndCreditsNeverRenameOtherFields() {
        val localized = sample.copy(trackName = "紙")
        val jp = target(localized)
        val suggestion = empty.observedTitles(listOf(a, jp, a)).single()
        assertEquals(AliasEntry(a.token, TRACK, "紙"), suggestion)
        assertFalse(empty.matches(a, "紙"))
        assertTrue(empty.observedTitles(listOf(a, jp, target(sample.copy(trackName = "Other")))).isEmpty())
        for (different in listOf(
            localized.copy(artistName = "Another"), localized.copy(albumName = "Another"),
            localized.copy(mediaType = MediaType.VIDEO_TRACK),
            localized.copy(spotifyTrackUri = null), localized.copy(spotifyTrackUri = "spotify:artist:Fixture1")
        )) assertTrue(empty.observedTitles(listOf(a, target(different))).isEmpty())
        assertTrue(empty.edit(listOf(a), TRACK, "選択済み").observedTitles(listOf(a, jp)).isEmpty())
    }

    @Test fun noMutationOfHashesUrisOrRankingTiesAtCutoff() {
        val records = (0..54).map { n ->
            val row = sample.copy(
                playedAtEpochMs = 100L + n, trackName = "Title$n", spotifyTrackUri = "spotify:track:Test$n"
            )
            row.copy(recordHash = RecordHasher.computeHash(
                row.playedAtEpochMs, row.msPlayed, row.mediaType, row.spotifyTrackUri,
                row.artistName, row.trackName, row.albumName, row.platformRaw
            ))
        }
        val originals = records.map { it.copy() }
        val before = SpinLogAnalytics.computeDashboard(records)
        val members = records.map(::target)
        val book = empty.edit(members, ARTIST, "日本語").edit(listOf(members.last()), TRACK, "AAA")
        members.forEach { book.display(it, TRACK, AliasDisplay.PREFERRED) }
        assertEquals(originals, records)
        assertEquals(before, SpinLogAnalytics.computeDashboard(records))
    }
}
