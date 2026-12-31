package io.github.typekmt.spinlog.ui.alias

import io.github.typekmt.spinlog.core.alias.*
import io.github.typekmt.spinlog.core.analytics.SpinLogAnalytics
import io.github.typekmt.spinlog.core.model.*
import org.junit.Assert.*
import org.junit.Test

class AliasPresentationTest {
    private val first = NormalizedPlaybackRecord(
        "synthetic1", 1L, 60_000L, MediaType.TRACK, "Paper", "Sample", "Book",
        "spotify:track:Fixture1", null, null, null, null, null, null, "fixture",
        DeviceFamily.ANDROID, null, null, null, false, false, false, false
    )
    private val later = first.copy(
        recordHash = "synthetic2", playedAtEpochMs = 2L, trackName = "Paper Live", spotifyTrackUri = "spotify:track:Fixture2"
    )
    private val a = requireNotNull(AliasTarget.from(first))
    private val b = requireNotNull(AliasTarget.from(later))
    private val book = AliasBook().edit(listOf(a), AliasField.ARTIST, "架空 標本")

    @Test fun adaptedRowLabelsAndSearchPreserveIdentity() {
        val presentation = AliasPresentation.build(listOf(first, later, first), book, AliasDisplay.BOTH)
        assertEquals(2, presentation.members.size)
        assertEquals("架空 標本（Sample）", presentation.creator(first))
        assertEquals("Sample", presentation.creator(later))
        assertEquals("Book", presentation.album(first))
        assertEquals("Paper", presentation.title(first))
        assertEquals(listOf("架空 標本", "架空標本"), presentation.appendableNames(first))
        assertTrue(presentation.appendableNames(later).isEmpty())
        val ranks = SpinLogAnalytics.topTracks(listOf(first, later))
        val raw = ranks.first { it.key == first.stableItemKey }
        assertEquals("Paper" to "架空 標本（Sample）", presentation.rankedLabels(raw, RankingCategory.TRACKS))
        assertEquals("Sample", raw.subtitle)
        assertEquals("spotify:track:Fixture1", raw.spotifyUri)
        assertEquals(first.stableItemKey, raw.key)
    }

    @Test fun originalModeDoesNotDisableApprovedNameSearch() {
        val p = AliasPresentation.build(listOf(first, later), book, AliasDisplay.ORIGINAL)
        assertEquals("Sample", p.creator(first))
        assertEquals("Sample", p.targetTitle(DeepDiveTarget.Artist(first.stableCreatorKey, "Sample")))
        assertTrue("架空標本" in p.appendableNames(first))
    }

    @Test fun groupTitleRequiresWholeArchiveAgreementIncludingUnsupportedMedia() {
        val artist = DeepDiveTarget.Artist(first.stableCreatorKey, "Sample")
        val partial = AliasPresentation.build(listOf(first, later), book, AliasDisplay.PREFERRED)
        assertEquals("Sample", partial.targetTitle(artist))
        val completeBook = book.edit(listOf(b), AliasField.ARTIST, "架空 標本")
        val complete = AliasPresentation.build(listOf(first, later), completeBook, AliasDisplay.PREFERRED)
        assertEquals("架空 標本", complete.targetTitle(artist))
        val unsupported = first.copy(mediaType = MediaType.PODCAST)
        val withUnsupported = AliasPresentation.build(listOf(first, later, unsupported), completeBook, AliasDisplay.PREFERRED)
        assertEquals("Sample", withUnsupported.targetTitle(artist))
    }

    @Test fun changedEditionAndAnotherMediaAreNotAutomaticallyRelabeled() {
        val edit = book.edit(listOf(a), AliasField.TRACK, "紙")
        for (other in listOf(first.copy(albumName = "Book 2"), first.copy(mediaType = MediaType.VIDEO_TRACK))) {
            val p = AliasPresentation.build(listOf(first, other), edit, AliasDisplay.PREFERRED)
            assertEquals("紙", p.title(first))
            assertEquals("Paper", p.title(other))
            assertEquals("Paper", p.targetTitle(DeepDiveTarget.Track(first.stableItemKey, "Paper", "Sample")))
        }
    }

    @Test fun sparseNameIndexKeepsUriFreeNameAndRejectsLookalikeTitles() {
        val noUri = first.copy(spotifyTrackUri = null)
        val otherEdition = noUri.copy(albumName = "Another Book")
        val edit = AliasBook().edit(listOf(requireNotNull(AliasTarget.from(noUri))), AliasField.TRACK, "架空曲")
        val projection = AliasPresentation.build(listOf(first, later, noUri, otherEdition), edit, AliasDisplay.PREFERRED)
        assertEquals(listOf("架空曲"), projection.appendableNames(noUri))
        assertTrue(projection.appendableNames(otherEdition).isEmpty())
        assertTrue(projection.appendableNames(first).isEmpty())
        assertEquals("架空曲", projection.title(noUri))
    }

    @Test fun groupTitlesDoNotRecoverAfterUneditedMemberBlocksThem() {
        val another = later.copy(trackName = "Third", spotifyTrackUri = "spotify:track:Fixture3")
        val c = requireNotNull(AliasTarget.from(another))
        val p = AliasPresentation.build(listOf(first, later, another),
            book.edit(listOf(c), AliasField.ARTIST, "架空 標本"), AliasDisplay.PREFERRED)
        assertEquals("Sample", p.targetTitle(DeepDiveTarget.Artist(first.stableCreatorKey, "Sample")))
    }
}
