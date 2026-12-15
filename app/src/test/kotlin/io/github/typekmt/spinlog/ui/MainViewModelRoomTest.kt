package io.github.typekmt.spinlog.ui

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.RankingCategory
import io.github.typekmt.spinlog.core.model.RankingSortMetric
import io.github.typekmt.spinlog.data.local.SpinLogDatabase
import io.github.typekmt.spinlog.data.repository.SpinLogRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainViewModelRoomTest {

    private lateinit var application: Application
    private lateinit var database: SpinLogDatabase
    private lateinit var repository: SpinLogRepository
    private lateinit var viewModel: MainViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        application = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(application, SpinLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SpinLogRepository(database)
        viewModel = MainViewModel(application, repository)
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun viewModel_updatesPeriodSelectionAndRankingFilters_againstRealRoomDatabase() = runBlocking(Dispatchers.Default) {
        val json = """
            [
              {"ts":"2024-08-10T10:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Track 24","master_metadata_album_artist_name":"Artist A","master_metadata_album_album_name":"Album 24","spotify_track_uri":"spotify:track:vm24"},
              {"ts":"2025-05-10T10:00:00Z","platform":"Windows 10","ms_played":120000,"master_metadata_track_name":"Track 25a","master_metadata_album_artist_name":"Artist B","master_metadata_album_album_name":"Album 25","spotify_track_uri":"spotify:track:vm25a"},
              {"ts":"2025-05-11T10:00:00Z","platform":"Windows 10","ms_played":120000,"master_metadata_track_name":"Track 25b","master_metadata_album_artist_name":"Artist B","master_metadata_album_album_name":"Album 25","spotify_track_uri":"spotify:track:vm25b"},
              {"ts":"2026-03-10T10:00:00Z","platform":"android","ms_played":400000,"master_metadata_track_name":"Track 26","master_metadata_album_artist_name":"Artist C","master_metadata_album_album_name":"Album 26","spotify_track_uri":"spotify:track:vm26"}
            ]
        """.trimIndent()

        val zipBytes = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2024_2026.json" to json.toByteArray(StandardCharsets.UTF_8))
        )
        repository.importFromStream(ByteArrayInputStream(zipBytes), "phase2_vm.zip", isZip = true)

        val initial = withTimeout(5_000L) {
            viewModel.uiState.first { it.hasAnyRecords && it.summary?.totalPlays == 4 }
        }
        assertEquals(listOf(2026, 2025, 2024), initial.availableYears)
        assertEquals(3, initial.yearlyTrends.size)
        assertEquals(3, initial.monthlyTrends.size)
        assertEquals("Artist C", initial.topArtists.first().title) // 400s > 240s > 200s
        assertTrue(initial.deviceBreakdown.isNotEmpty())

        // Switch ranking category to ALBUMS and sort by PLAYS -> Album 25 (2 plays) tops Album 26 (1 play)
        viewModel.selectRankingCategory(RankingCategory.ALBUMS)
        viewModel.selectRankingSortMetric(RankingSortMetric.BY_PLAYS)
        val albumByPlays = withTimeout(5_000L) {
            viewModel.uiState.first {
                it.rankingCategory == RankingCategory.ALBUMS &&
                    it.rankingSortMetric == RankingSortMetric.BY_PLAYS &&
                    it.activeRankings.firstOrNull()?.title == "Album 25"
            }
        }
        assertEquals(2, albumByPlays.activeRankings.first().playCount)

        // Filter to SpecificYear(2025) -> 2 plays, availableYears still includes all 3 years
        viewModel.selectPeriod(PeriodSelection.SpecificYear(2025))
        val only2025 = withTimeout(5_000L) {
            viewModel.uiState.first {
                it.periodSelection == PeriodSelection.SpecificYear(2025) &&
                    it.summary?.totalPlays == 2
            }
        }
        assertEquals(listOf(2026, 2025, 2024), only2025.availableYears)
        assertEquals(1, only2025.yearlyTrends.size)
        assertEquals(2025, only2025.yearlyTrends.single().year)
    }
}
