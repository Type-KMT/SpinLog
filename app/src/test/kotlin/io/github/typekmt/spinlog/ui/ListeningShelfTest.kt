package io.github.typekmt.spinlog.ui

import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankedItem
import io.github.typekmt.spinlog.core.model.RediscoveryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningShelfTest {
    private val candidates = List(10) {
        RediscoveryItem("track$it", "曲$it", "音楽家$it", null, 3, 120_000L, it.toLong(), 100)
    }

    @Test fun noArchiveWideSpotlightInScopedOrUnanchoredDashboard() {
        for (period in listOf(PeriodSelection.Last30Days, PeriodSelection.Last90Days,
            PeriodSelection.Last365Days, PeriodSelection.SpecificYear(2026))) {
            assertTrue(shelfPicks(period, 10L, candidates).isEmpty())
        }
        assertTrue(shelfPicks(PeriodSelection.AllTime, null, candidates).isEmpty())
    }

    @Test fun picksRespectExistingOrderingAndExcludeInvalidArchiveGaps() {
        val rows = candidates.take(3).mapIndexed { i, item ->
            if (i == 1) item.copy(daysSinceLastPlay = 0) else item
        }
        assertEquals(listOf(rows.first()), shelfPicks(PeriodSelection.AllTime, 2, rows))
        assertEquals(candidates.take(6), shelfPicks(PeriodSelection.AllTime, 20, candidates))
    }

    private val ranks = List(200) { i ->
        RankedItem("key-$i", "Title $i", if (i == 127) "星降る夜" else null, null, 200 - i, (200 - i) * 1000L)
    }

    @Test fun nameSearchKeepsRealRankEvenBeyondFirstPage() {
        val snapshot = ranks.toList()
        assertEquals(listOf(127), rankMatches(ranks, " 星空 ") { it.title to if (it.key == "key-127") "星空" else null })
        assertEquals(listOf(127), rankMatches(ranks, "星降る") { "別名" to null })
        assertEquals(listOf(199), rankMatches(ranks, "title 199") { "日本語" to "別名" })
        assertEquals(snapshot, ranks)
    }

    @Test fun unfilteredRanksSkipLabelLookupAndFirstPageHasFiftyRows() {
        val ordered = rankMatches(ranks, "  ") { error("Unnecessary presentation work") }
        assertEquals(ranks.indices.toList(), ordered)
        assertEquals((0 until 50).toList(), ordered.take(RANK_PAGE_SIZE))
    }

    @Test fun searchDoesNotExposeIdentityKeysOrCollapseMatchingDisplayLabels() {
        assertTrue(rankMatches(ranks, "key-") { it.title to it.subtitle }.isEmpty())
        assertEquals(listOf(1, 100), rankMatches(ranks, "同名") {
            (if (it.key == "key-1" || it.key == "key-100") "同名" else it.title) to null
        })
    }
}
