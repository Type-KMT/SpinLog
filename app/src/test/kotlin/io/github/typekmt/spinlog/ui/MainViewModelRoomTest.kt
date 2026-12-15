package io.github.typekmt.spinlog.ui

import android.app.Application
import android.net.Uri
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.typekmt.spinlog.core.model.DeepDiveTarget
import io.github.typekmt.spinlog.core.model.DeviceFamily
import io.github.typekmt.spinlog.core.model.PeriodSelection
import io.github.typekmt.spinlog.core.model.SpotifyLinkScope
import io.github.typekmt.spinlog.data.artwork.OEmbedArtworkRepository
import io.github.typekmt.spinlog.data.artwork.OEmbedNetworkClient
import io.github.typekmt.spinlog.data.preferences.PrivacyPreferences
import java.io.File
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
        assertTrue(initial.deviceShares.isNotEmpty())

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

    @Test
    fun viewModel_keepsSelectedYearWhenFilterYieldsZero_andSyncsInternalFallbackForMissingYear() = runBlocking(Dispatchers.Default) {
        val json = """
            [
              {"ts":"2025-04-01T10:00:00Z","platform":"android","ms_played":600000,"episode_name":"Pod 25","episode_show_name":"Show 25","spotify_episode_uri":"spotify:episode:vme25"},
              {"ts":"2026-04-01T10:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Track 26","master_metadata_album_artist_name":"Artist 26","spotify_track_uri":"spotify:track:vmt26"}
            ]
        """.trimIndent()
        val zipBytes = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_2026.json" to json.toByteArray(StandardCharsets.UTF_8))
        )
        repository.importFromStream(ByteArrayInputStream(zipBytes), "filter_period.zip", isZip = true)

        withTimeout(5_000L) {
            viewModel.uiState.first { it.hasAnyRecords && it.availableYears == listOf(2026, 2025) }
        }

        // Selecting 2025 while podcasts are off yields 0 plays, yet keeps SpecificYear(2025)
        viewModel.selectPeriod(PeriodSelection.SpecificYear(2025))
        val zeroYear = withTimeout(5_000L) {
            viewModel.uiState.first {
                it.periodSelection == PeriodSelection.SpecificYear(2025) &&
                    it.summary?.totalPlays == 0
            }
        }
        assertEquals(PeriodSelection.SpecificYear(2025), zeroYear.periodSelection)

        // Selecting a truly non-existent year (2020) falls back to AllTime and syncs internal state
        viewModel.selectPeriod(PeriodSelection.SpecificYear(2020))
        val fellBack = withTimeout(5_000L) {
            viewModel.uiState.first {
                it.periodSelection == PeriodSelection.AllTime &&
                    it.summary?.totalPlays == 1
            }
        }
        assertEquals(PeriodSelection.AllTime, fellBack.periodSelection)

        // Toggling podcasts afterward must stay on AllTime (internal state did not keep stale 2020)
        viewModel.toggleIncludePodcasts(true)
        val afterToggle = withTimeout(5_000L) {
            viewModel.uiState.first {
                it.filter.includePodcasts && it.summary?.totalPlays == 2
            }
        }
        assertEquals(PeriodSelection.AllTime, afterToggle.periodSelection)
    }

    @Test
    fun viewModel_distinguishesZeroRecordsWithImportBatch_andClearsCleanly() = runBlocking(Dispatchers.Default) {
        // Valid history JSON with 0 records creates an ImportBatch with 0 PlaybackRecords
        val emptyZip = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025.json" to "[]".toByteArray(StandardCharsets.UTF_8))
        )
        repository.importFromStream(ByteArrayInputStream(emptyZip), "empty_history.zip", isZip = true)

        val zeroRecordsWithBatch = withTimeout(5_000L) {
            viewModel.uiState.first { it.hasImportBatches }
        }
        assertFalse(zeroRecordsWithBatch.hasAnyRecords)
        assertTrue(zeroRecordsWithBatch.hasImportBatches)
        assertEquals(1, zeroRecordsWithBatch.importBatches.size)

        // Clear all data resets batches and returns to completely empty state
        viewModel.clearAllData()
        val afterClear = withTimeout(5_000L) {
            viewModel.uiState.first { !it.isClearing && !it.hasImportBatches && !it.hasAnyRecords }
        }
        assertFalse(afterClear.hasAnyRecords)
        assertFalse(afterClear.hasImportBatches)
        assertTrue(afterClear.importBatches.isEmpty())
        assertEquals(PeriodSelection.AllTime, afterClear.periodSelection)
    }

    @Test
    fun viewModel_deepDive_timelineSearch_andPrivacyOEmbedFlow_againstRealRoomDatabase() = runBlocking(Dispatchers.Default) {
        val json = """
            [
              {
                "ts": "2025-03-10T10:00:00Z",
                "platform": "android",
                "ms_played": 200000,
                "master_metadata_track_name": "Starlight Echo",
                "master_metadata_album_artist_name": "Synthetic Artist",
                "master_metadata_album_album_name": "Orbit Album",
                "spotify_track_uri": "spotify:track:4uLU6hMCjMI75M1A2tKUQC",
                "skipped": false
              },
              {
                "ts": "2025-03-11T10:00:00Z",
                "platform": "windows",
                "ms_played": 120000,
                "master_metadata_track_name": "Midnight Signal",
                "master_metadata_album_artist_name": "Synthetic Artist",
                "master_metadata_album_album_name": "Orbit Album",
                "spotify_track_uri": "spotify:track:5uLU6hMCjMI75M1A2tKUQD",
                "skipped": true
              }
            ]
        """.trimIndent()
        val zipBytes = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_0.json" to json.toByteArray(StandardCharsets.UTF_8))
        )
        repository.importFromStream(ByteArrayInputStream(zipBytes), "phase3_vm.zip", isZip = true)

        var networkCalls = 0
        val fakeClient = object : OEmbedNetworkClient {
            override suspend fun fetchOEmbedJson(oEmbedUrl: String): String {
                networkCalls++
                return """{"title":"Starlight Echo","thumbnail_url":"https://i.scdn.co/image/fake1"}"""
            }
            override suspend fun fetchImageBytes(imageUrl: String): ByteArray {
                networkCalls++
                return createSyntheticPngBytes()
            }
        }
        val cacheDir = File(application.cacheDir, "vm_test_artwork_${System.nanoTime()}").apply { mkdirs() }
        val prefs = PrivacyPreferences(application).apply { resetToDefaults() }
        val artworkRepo = OEmbedArtworkRepository(cacheDir, fakeClient)
        val vm = MainViewModel(application, repository, prefs, artworkRepo)

        try {
            val loaded = withTimeout(5_000L) {
                vm.uiState.first { it.hasAnyRecords && it.topArtists.isNotEmpty() }
            }
            // Defaults must be strictly offline-only & opt-out
            assertTrue(loaded.privacySettings.offlineOnlyMode)
            assertFalse(loaded.privacySettings.oEmbedArtworkOptIn)

            // Search timeline
            vm.updateTimelineSearch("Midnight")
            vm.toggleTimelineOnlySkipped(true)
            vm.selectTimelineDevice(DeviceFamily.WINDOWS)
            val searched = withTimeout(5_000L) {
                vm.uiState.first {
                    it.timelinePage?.totalMatchedCount == 1 &&
                        it.timelinePage.items.singleOrNull()?.displayTitle == "Midnight Signal"
                }
            }
            assertEquals(1, searched.timelinePage?.items?.size)

            // Open Artist Deep Dive -> artwork request blocked with 0 network calls by default
            val artist = loaded.topArtists.first()
            vm.openDeepDive(DeepDiveTarget.Artist(artist.key, artist.title))
            val artistState = withTimeout(5_000L) {
                vm.uiState.first { it.deepDiveReport?.summary?.totalPlays == 2 }
            }
            vm.requestArtworkForUri(artistState.deepDiveReport?.primarySpotifyUri)
            val blockedState = withTimeout(5_000L) {
                vm.uiState.first { it.deepDiveArtwork == ArtworkUiState.BlockedByPrivacy }
            }
            assertEquals(ArtworkUiState.BlockedByPrivacy, blockedState.deepDiveArtwork)
            assertEquals(0, networkCalls)

            // Enable opt-in & disable offline-only -> on-demand fetch succeeds and caches
            vm.setOfflineOnlyMode(false)
            vm.setOEmbedArtworkOptIn(true)
            vm.requestArtworkForUri(artistState.deepDiveReport?.primarySpotifyUri)
            val readyState = withTimeout(5_000L) {
                vm.uiState.first { it.deepDiveArtwork is ArtworkUiState.Ready && it.artworkCacheCount == 1 }
            }
            assertEquals(2, networkCalls)
            assertEquals(1, readyState.artworkCacheCount)

            // Drill down to Track -> navigate back restores Artist
            val track = artistState.deepDiveReport!!.topTracks.first()
            vm.openDeepDive(DeepDiveTarget.Track(track.key, track.title, track.subtitle))
            withTimeout(5_000L) { vm.uiState.first { it.deepDiveTarget is DeepDiveTarget.Track } }
            vm.navigateBackFromDeepDive()
            withTimeout(5_000L) { vm.uiState.first { it.deepDiveTarget is DeepDiveTarget.Artist } }

            // clearAllData wipes DB, deep dive, and artwork cache
            vm.clearAllData()
            val cleared = withTimeout(5_000L) {
                vm.uiState.first {
                    !it.hasAnyRecords && !it.hasImportBatches && it.deepDiveTarget == null && it.artworkCacheCount == 0
                }
            }
            assertEquals(0, cleared.artworkCacheCount)
        } finally {
            prefs.resetToDefaults()
            cacheDir.deleteRecursively()
        }
    }

    private fun createSyntheticPngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun viewModel_clearAllData_distinguishesDbSuccessFromPartialCacheDeleteFailure() = runBlocking(Dispatchers.Default) {
        val json = """
            [
              {
                "ts": "2025-04-01T10:00:00Z",
                "platform": "android",
                "ms_played": 200000,
                "master_metadata_track_name": "Clear Test Song",
                "master_metadata_album_artist_name": "Clear Test Artist",
                "master_metadata_album_album_name": "Clear Test Album",
                "spotify_track_uri": "spotify:track:6uLU6hMCjMI75M1A2tKUQE",
                "skipped": false
              }
            ]
        """.trimIndent()
        val zipBytes = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_0.json" to json.toByteArray(StandardCharsets.UTF_8))
        )
        repository.importFromStream(ByteArrayInputStream(zipBytes), "clear_distinction.zip", isZip = true)

        val fakeClient = object : OEmbedNetworkClient {
            override suspend fun fetchOEmbedJson(oEmbedUrl: String): String =
                """{"title":"Clear Test Song","thumbnail_url":"https://i.scdn.co/image/cleartest"}"""
            override suspend fun fetchImageBytes(imageUrl: String): ByteArray = createSyntheticPngBytes()
        }
        val cacheDir = File(application.cacheDir, "vm_fail_delete_${System.nanoTime()}").apply { mkdirs() }
        val prefs = PrivacyPreferences(application).apply { resetToDefaults() }
        val artworkRepo = OEmbedArtworkRepository(
            baseCacheDir = cacheDir,
            networkClient = fakeClient,
            fileDeleter = { false }
        )
        val vm = MainViewModel(application, repository, prefs, artworkRepo)

        try {
            val loaded = withTimeout(5_000L) { vm.uiState.first { it.hasAnyRecords && it.topArtists.isNotEmpty() } }
            val artist = loaded.topArtists.first()
            vm.openDeepDive(DeepDiveTarget.Artist(artist.key, artist.title))
            val dive = withTimeout(5_000L) { vm.uiState.first { it.deepDiveReport != null } }
            assertEquals(SpotifyLinkScope.REPRESENTATIVE_TRACK, dive.deepDiveReport?.spotifyLinkTarget?.scope)
            assertEquals("Clear Test Song", dive.deepDiveReport?.spotifyLinkTarget?.representativeTitle)

            vm.setOfflineOnlyMode(false)
            vm.setOEmbedArtworkOptIn(true)
            vm.requestArtworkForUri(dive.deepDiveReport?.primarySpotifyUri)
            withTimeout(5_000L) { vm.uiState.first { it.artworkCacheCount == 1 } }

            // clearAllData must clear Room DB cleanly while reporting partial cache delete failure distinctly
            vm.clearAllData()
            val afterClear = withTimeout(5_000L) {
                vm.uiState.first { !it.hasAnyRecords && !it.hasImportBatches && it.artworkCacheErrorMessage != null }
            }
            assertNull(afterClear.errorMessage)
            assertNotNull(afterClear.artworkCacheErrorMessage)
            assertEquals(1, afterClear.artworkCacheCount)
        } finally {
            prefs.resetToDefaults()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun viewModel_andScreenBranch_keepPrivacyAndCacheRetryAccessibleAtZeroRecords_afterPartialClearFailure() =
        runBlocking(Dispatchers.Default) {
            val json = """
                [
                  {
                    "ts": "2025-05-01T10:00:00Z",
                    "platform": "android",
                    "ms_played": 200000,
                    "master_metadata_track_name": "Retry Song",
                    "master_metadata_album_artist_name": "Retry Artist",
                    "master_metadata_album_album_name": "Retry Album",
                    "spotify_track_uri": "spotify:track:7uLU6hMCjMI75M1A2tKUQF",
                    "skipped": false
                  }
                ]
            """.trimIndent()
            val zipBytes = buildZip(
                mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_0.json" to json.toByteArray(StandardCharsets.UTF_8))
            )

            val fakeClient = object : OEmbedNetworkClient {
                override suspend fun fetchOEmbedJson(oEmbedUrl: String): String =
                    """{"title":"Retry Song","thumbnail_url":"https://i.scdn.co/image/retrysong"}"""
                override suspend fun fetchImageBytes(imageUrl: String): ByteArray = createSyntheticPngBytes()
            }
            val allowDelete = AtomicBoolean(false)
            val cacheDir = File(application.cacheDir, "vm_retry_route_${System.nanoTime()}").apply { mkdirs() }
            val prefs = PrivacyPreferences(application).apply { resetToDefaults() }
            val artworkRepo = OEmbedArtworkRepository(
                baseCacheDir = cacheDir,
                networkClient = fakeClient,
                fileDeleter = { file -> if (allowDelete.get()) file.delete() else false }
            )
            val vm = MainViewModel(application, repository, prefs, artworkRepo)

            try {
                // At 0 records & 0 batches, Onboarding must still expose privacy & cache controls
                val emptyState = withTimeout(5_000L) { vm.uiState.first { !it.hasAnyRecords && !it.hasImportBatches } }
                val emptyBranch = resolveMainScreenBranch(emptyState, MainTab.OVERVIEW)
                assertEquals(MainScreenSurface.ONBOARDING, emptyBranch.surface)
                assertTrue(emptyBranch.showsPrivacyAndCacheControls)
                assertFalse(emptyBranch.showsArtworkCacheError)
                assertFalse(emptyBranch.canInvokeClearArtworkCache)

                // Import & cache artwork
                repository.importFromStream(ByteArrayInputStream(zipBytes), "retry_route.zip", isZip = true)
                val loaded = withTimeout(5_000L) { vm.uiState.first { it.hasAnyRecords && it.topArtists.isNotEmpty() } }
                vm.openDeepDive(DeepDiveTarget.Artist(loaded.topArtists.first().key, loaded.topArtists.first().title))
                val dive = withTimeout(5_000L) { vm.uiState.first { it.deepDiveReport != null } }
                vm.setOfflineOnlyMode(false)
                vm.setOEmbedArtworkOptIn(true)
                vm.requestArtworkForUri(dive.deepDiveReport?.primarySpotifyUri)
                withTimeout(5_000L) { vm.uiState.first { it.artworkCacheCount == 1 } }

                // clearAllData: Room DB succeeds (0 records / 0 batches), disk cache delete fails
                vm.clearAllData()
                val partialFail = withTimeout(5_000L) {
                    vm.uiState.first {
                        !it.isClearing && !it.hasAnyRecords && !it.hasImportBatches && it.artworkCacheErrorMessage != null
                    }
                }
                assertNull(partialFail.errorMessage)
                assertNotNull(partialFail.artworkCacheErrorMessage)
                assertEquals(1, partialFail.artworkResidualFileCount)
                assertTrue(partialFail.hasClearableArtworkCache)

                // Screen branching at 0 records MUST expose error & retry delete button
                val partialFailBranch = resolveMainScreenBranch(partialFail, MainTab.OVERVIEW)
                assertEquals(MainScreenSurface.ONBOARDING, partialFailBranch.surface)
                assertTrue(partialFailBranch.showsPrivacyAndCacheControls)
                assertTrue(partialFailBranch.showsArtworkCacheError)
                assertTrue(partialFailBranch.canInvokeClearArtworkCache)
                assertTrue(partialFailBranch.canInvokeImport)

                // Retry deletion succeeds -> error clears and retry button disables cleanly
                allowDelete.set(true)
                vm.clearArtworkCache()
                val afterRetry = withTimeout(5_000L) {
                    vm.uiState.first {
                        !it.isClearingArtworkCache && it.artworkCacheErrorMessage == null && it.artworkResidualFileCount == 0
                    }
                }
                assertEquals(0, afterRetry.artworkCacheCount)
                assertFalse(afterRetry.hasClearableArtworkCache)
                val afterRetryBranch = resolveMainScreenBranch(afterRetry, MainTab.OVERVIEW)
                assertFalse(afterRetryBranch.showsArtworkCacheError)
                assertFalse(afterRetryBranch.canInvokeClearArtworkCache)
            } finally {
                prefs.resetToDefaults()
                cacheDir.deleteRecursively()
            }
        }

    @Test
    fun viewModel_clearAllData_holdsIsClearingAndBlocksConcurrentActionsUntilCacheClearCompletes() =
        runBlocking(Dispatchers.Default) {
            val json = """
                [
                  {
                    "ts": "2025-06-01T10:00:00Z",
                    "platform": "android",
                    "ms_played": 200000,
                    "master_metadata_track_name": "Mutex Song",
                    "master_metadata_album_artist_name": "Mutex Artist",
                    "master_metadata_album_album_name": "Mutex Album",
                    "spotify_track_uri": "spotify:track:8uLU6hMCjMI75M1A2tKUQG",
                    "skipped": false
                  }
                ]
            """.trimIndent()
            val zipBytes = buildZip(
                mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_0.json" to json.toByteArray(StandardCharsets.UTF_8))
            )
            repository.importFromStream(ByteArrayInputStream(zipBytes), "clear_excl.zip", isZip = true)

            val networkCalls = AtomicInteger(0)
            val fakeClient = object : OEmbedNetworkClient {
                override suspend fun fetchOEmbedJson(oEmbedUrl: String): String {
                    networkCalls.incrementAndGet()
                    return """{"title":"Mutex Song","thumbnail_url":"https://i.scdn.co/image/mutexsong"}"""
                }
                override suspend fun fetchImageBytes(imageUrl: String): ByteArray {
                    networkCalls.incrementAndGet()
                    return createSyntheticPngBytes()
                }
            }
            val deleteEntered = CountDownLatch(1)
            val releaseDelete = CountDownLatch(1)
            val blockDelete = AtomicBoolean(false)
            val cacheDir = File(application.cacheDir, "vm_clear_excl_${System.nanoTime()}").apply { mkdirs() }
            val prefs = PrivacyPreferences(application).apply { resetToDefaults() }
            val artworkRepo = OEmbedArtworkRepository(
                baseCacheDir = cacheDir,
                networkClient = fakeClient,
                fileDeleter = { file ->
                    if (blockDelete.get()) {
                        deleteEntered.countDown()
                        releaseDelete.await(10, TimeUnit.SECONDS)
                    }
                    file.delete()
                }
            )
            val vm = MainViewModel(application, repository, prefs, artworkRepo)

            try {
                val loaded = withTimeout(5_000L) { vm.uiState.first { it.hasAnyRecords && it.topArtists.isNotEmpty() } }
                vm.openDeepDive(DeepDiveTarget.Artist(loaded.topArtists.first().key, loaded.topArtists.first().title))
                val dive = withTimeout(5_000L) { vm.uiState.first { it.deepDiveReport != null } }
                vm.setOfflineOnlyMode(false)
                vm.setOEmbedArtworkOptIn(true)
                vm.requestArtworkForUri(dive.deepDiveReport?.primarySpotifyUri)
                withTimeout(5_000L) { vm.uiState.first { it.artworkCacheCount == 1 } }
                val callsBeforeClear = networkCalls.get()

                // Start clearAllData with disk cache deletion blocked
                blockDelete.set(true)
                vm.clearAllData()
                assertTrue("Expected cache clear to start after DB clear", deleteEntered.await(5, TimeUnit.SECONDS))

                // Even after Room DB is already empty, isClearing MUST remain true until cache clear finishes
                val midClearState = withTimeout(5_000L) {
                    vm.uiState.first { !it.hasAnyRecords && !it.hasImportBatches && it.isClearing }
                }
                assertTrue(midClearState.isClearing)
                assertTrue(midClearState.isBusy)

                val midBranch = resolveMainScreenBranch(midClearState, MainTab.OVERVIEW)
                assertFalse(midBranch.canInvokeImport)
                assertFalse(midBranch.canInvokeClearArtworkCache)

                // Concurrent artwork request and cache clear during isClearing must be ignored
                vm.requestArtworkForUri("spotify:track:8uLU6hMCjMI75M1A2tKUQG")
                vm.clearArtworkCache()
                assertEquals(callsBeforeClear, networkCalls.get())

                // Release cache deletion -> isClearing completes cleanly
                releaseDelete.countDown()
                val finished = withTimeout(5_000L) {
                    vm.uiState.first { !it.isClearing && !it.isBusy && it.artworkCacheCount == 0 }
                }
                assertFalse(finished.isClearing)
                assertNull(finished.artworkCacheErrorMessage)
                assertTrue(resolveMainScreenBranch(finished, MainTab.OVERVIEW).canInvokeImport)
            } finally {
                releaseDelete.countDown()
                prefs.resetToDefaults()
                cacheDir.deleteRecursively()
            }
        }

    @Test
    fun viewModel_cancelledFetchWithRollbackDeleteFailure_stillSurfacesResidualErrorAndRetryInUi() =
        runBlocking(Dispatchers.Default) {
            val json = """
                [
                  {
                    "ts": "2025-07-01T10:00:00Z",
                    "platform": "android",
                    "ms_played": 200000,
                    "master_metadata_track_name": "Cancel Rollback Song",
                    "master_metadata_album_artist_name": "Cancel Rollback Artist",
                    "master_metadata_album_album_name": "Cancel Rollback Album",
                    "spotify_track_uri": "spotify:track:9uLU6hMCjMI75M1A2tKUQH",
                    "skipped": false
                  }
                ]
            """.trimIndent()
            val zipBytes = buildZip(
                mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_0.json" to json.toByteArray(StandardCharsets.UTF_8))
            )
            repository.importFromStream(ByteArrayInputStream(zipBytes), "cancel_rollback.zip", isZip = true)

            val fakeClient = object : OEmbedNetworkClient {
                override suspend fun fetchOEmbedJson(oEmbedUrl: String): String =
                    """{"title":"Cancel Rollback Song","thumbnail_url":"https://i.scdn.co/image/cancelrollback"}"""
                override suspend fun fetchImageBytes(imageUrl: String): ByteArray = createSyntheticPngBytes()
            }
            val stagedEntered = CountDownLatch(1)
            val releaseStaged = CountDownLatch(1)
            val allowDelete = AtomicBoolean(false)
            val cacheDir = File(application.cacheDir, "vm_cancel_rollback_${System.nanoTime()}").apply { mkdirs() }
            val prefs = PrivacyPreferences(application).apply { resetToDefaults() }
            val artworkRepo = OEmbedArtworkRepository(
                baseCacheDir = cacheDir,
                networkClient = fakeClient,
                fileDeleter = { f -> if (allowDelete.get()) f.delete() else false },
                onDiskCacheStagedHook = {
                    stagedEntered.countDown()
                    releaseStaged.await(10, TimeUnit.SECONDS)
                }
            )
            val vm = MainViewModel(application, repository, prefs, artworkRepo)

            try {
                val loaded = withTimeout(5_000L) { vm.uiState.first { it.hasAnyRecords && it.topArtists.isNotEmpty() } }
                vm.openDeepDive(DeepDiveTarget.Artist(loaded.topArtists.first().key, loaded.topArtists.first().title))
                val dive = withTimeout(5_000L) { vm.uiState.first { it.deepDiveReport != null } }
                vm.setOfflineOnlyMode(false)
                vm.setOEmbedArtworkOptIn(true)

                vm.requestArtworkForUri(dive.deepDiveReport?.primarySpotifyUri)
                assertTrue("Expected staging hook to be entered", stagedEntered.await(5, TimeUnit.SECONDS))

                // Revoke opt-in (cancels artworkLoadJob) while rollback deletion fails
                vm.setOEmbedArtworkOptIn(false)
                releaseStaged.countDown()

                // Cancelled Job must NOT drop the residual cache status / error update
                val residualState = withTimeout(5_000L) {
                    vm.uiState.first {
                        it.artworkResidualFileCount == 1 && it.artworkCacheErrorMessage != null
                    }
                }
                assertEquals(0, residualState.artworkCacheCount)
                assertEquals(1, residualState.artworkResidualFileCount)
                assertNotNull(residualState.artworkCacheErrorMessage)
                assertTrue(residualState.hasClearableArtworkCache)

                // Leaving Deep Dive exposes the error & retry button on Data tab
                vm.closeDeepDive()
                val closedState = withTimeout(5_000L) { vm.uiState.first { it.deepDiveReport == null } }
                val dataBranch = resolveMainScreenBranch(closedState, MainTab.DATA)
                assertTrue(dataBranch.showsArtworkCacheError)
                assertTrue(dataBranch.canInvokeClearArtworkCache)

                // Retry deletion succeeds and clears error cleanly
                allowDelete.set(true)
                vm.clearArtworkCache()
                val cleaned = withTimeout(5_000L) {
                    vm.uiState.first {
                        !it.isClearingArtworkCache && it.artworkResidualFileCount == 0 && it.artworkCacheErrorMessage == null
                    }
                }
                assertEquals(0, cleaned.artworkCacheCount)
                assertFalse(cleaned.hasClearableArtworkCache)
            } finally {
                releaseStaged.countDown()
                prefs.resetToDefaults()
                cacheDir.deleteRecursively()
            }
        }

    @Test
    fun viewModel_computesPhase4Insights_andExportsWrappedPngLocally() = runBlocking(Dispatchers.Default) {
        val json = """
            [
              {"ts":"2025-01-01T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Favorite","master_metadata_album_artist_name":"Artist P4","master_metadata_album_album_name":"Album P4","spotify_track_uri":"spotify:track:p4old11111111111111111","skipped":false},
              {"ts":"2025-01-02T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Favorite","master_metadata_album_artist_name":"Artist P4","master_metadata_album_album_name":"Album P4","spotify_track_uri":"spotify:track:p4old11111111111111111","skipped":false},
              {"ts":"2025-01-03T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Favorite","master_metadata_album_artist_name":"Artist P4","master_metadata_album_album_name":"Album P4","spotify_track_uri":"spotify:track:p4old11111111111111111","skipped":false},
              {"ts":"2025-01-04T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Favorite","master_metadata_album_artist_name":"Artist P4","master_metadata_album_album_name":"Album P4","spotify_track_uri":"spotify:track:p4old11111111111111111","skipped":false},
              {"ts":"2025-01-05T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Favorite","master_metadata_album_artist_name":"Artist P4","master_metadata_album_album_name":"Album P4","spotify_track_uri":"spotify:track:p4old11111111111111111","skipped":false},
              {"ts":"2025-10-01T14:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Recent Anchor","master_metadata_album_artist_name":"Artist P4","master_metadata_album_album_name":"Album P4","spotify_track_uri":"spotify:track:p4new11111111111111111","skipped":false}
            ]
        """.trimIndent()
        val zipBytes = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_0.json" to json.toByteArray(StandardCharsets.UTF_8))
        )
        repository.importFromStream(ByteArrayInputStream(zipBytes), "phase4_vm.zip", isZip = true)

        val state = withTimeout(5_000L) {
            viewModel.uiState.first { it.hasAnyRecords && it.insights != null }
        }
        val insights = state.insights!!
        assertEquals(24, insights.hourlyBuckets.size)
        assertEquals(168, insights.weekdayHourMatrix.size)
        assertNotNull(insights.peakHour)
        assertNotNull(insights.peakWeekdayIso)
        assertEquals("Old Favorite", insights.rediscoveryTracks.single().title)
        assertEquals("Old Favorite", insights.lowSkipFavorites.single().title)
        assertEquals(0.0, insights.lowSkipFavorites.single().skipRate, 1e-6)

        val out = ByteArrayOutputStream()
        assertTrue(viewModel.exportWrappedPngToStream(out))
        val exportedBytes = out.toByteArray()
        assertTrue(exportedBytes.size > 100)
        assertEquals(0x89.toByte(), exportedBytes[0])

        val afterExport = withTimeout(5_000L) {
            viewModel.uiState.first { it.wrappedExportMessage != null }
        }
        assertNull(afterExport.wrappedExportError)
        assertNotNull(afterExport.wrappedExportMessage)
    }

    @Test
    fun rediscoveryDeepDive_opensWithAllTimeOverride_andRestoresOriginalPeriodOnBack() = runBlocking(Dispatchers.Default) {
        val json = """
            [
              {"ts":"2025-01-01T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Gem","master_metadata_album_artist_name":"Artist R","master_metadata_album_album_name":"Album R","spotify_track_uri":"spotify:track:oldgem222222222222222","skipped":false},
              {"ts":"2025-01-02T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Gem","master_metadata_album_artist_name":"Artist R","master_metadata_album_album_name":"Album R","spotify_track_uri":"spotify:track:oldgem222222222222222","skipped":false},
              {"ts":"2025-01-03T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Gem","master_metadata_album_artist_name":"Artist R","master_metadata_album_album_name":"Album R","spotify_track_uri":"spotify:track:oldgem222222222222222","skipped":false},
              {"ts":"2025-01-04T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Old Gem","master_metadata_album_artist_name":"Artist R","master_metadata_album_album_name":"Album R","spotify_track_uri":"spotify:track:oldgem222222222222222","skipped":false},
              {"ts":"2025-10-01T14:00:00Z","platform":"android","ms_played":180000,"master_metadata_track_name":"Recent Anchor","master_metadata_album_artist_name":"Artist R","master_metadata_album_album_name":"Album R","spotify_track_uri":"spotify:track:anc222222222222222222","skipped":false}
            ]
        """.trimIndent()
        val zipBytes = buildZip(
            mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_0.json" to json.toByteArray(StandardCharsets.UTF_8))
        )
        repository.importFromStream(ByteArrayInputStream(zipBytes), "rediscovery_nav.zip", isZip = true)

        viewModel.selectPeriod(PeriodSelection.Last30Days)
        val scopedState = withTimeout(5_000L) {
            viewModel.uiState.first {
                it.periodSelection == PeriodSelection.Last30Days &&
                    it.insights?.rediscoveryTracks?.isNotEmpty() == true
            }
        }
        val candidate = scopedState.insights!!.rediscoveryTracks.single()
        assertEquals("Old Gem", candidate.title)

        // Open DeepDive from Rediscovery with explicit AllTime override
        viewModel.openDeepDive(
            DeepDiveTarget.Track(
                itemKey = candidate.key,
                displayTitle = candidate.title,
                displaySubtitle = candidate.subtitle
            ),
            periodOverride = PeriodSelection.AllTime
        )
        val diveState = withTimeout(5_000L) {
            viewModel.uiState.first { it.deepDiveReport?.target?.displayTitle == "Old Gem" }
        }
        assertEquals(PeriodSelection.AllTime, diveState.deepDiveReport!!.periodSelection)
        assertEquals(4, diveState.deepDiveReport!!.summary.totalPlays)

        // Navigating back restores original Last30Days period without losing selection
        viewModel.navigateBackFromDeepDive()
        val backState = withTimeout(5_000L) {
            viewModel.uiState.first { it.deepDiveReport == null }
        }
        assertEquals(PeriodSelection.Last30Days, backState.periodSelection)
    }

    @Test
    fun wrappedExport_handlesOpenRenderWriteCloseCancelErrors_andExclusionWithImportAndClear() =
        runBlocking(Dispatchers.Default) {
            val json = """
                [
                  {"ts":"2025-10-01T14:00:00Z","platform":"android","ms_played":200000,"master_metadata_track_name":"Export Song","master_metadata_album_artist_name":"Artist E","master_metadata_album_album_name":"Album E","spotify_track_uri":"spotify:track:exp111111111111111111","skipped":false}
                ]
            """.trimIndent()
            val zipBytes = buildZip(
                mapOf("Spotify Extended Streaming History/Streaming_History_Audio_2025_0.json" to json.toByteArray(StandardCharsets.UTF_8))
            )
            repository.importFromStream(ByteArrayInputStream(zipBytes), "export_errors.zip", isZip = true)

            val fakeUri = Uri.parse("content://spinlog.test/wrapped.png")

            // 1. Open failure (returns null) -> error shown, no success message
            val vmOpenFail = MainViewModel(
                application = application,
                repository = repository,
                wrappedStreamOpener = { null }
            )
            withTimeout(5_000L) { vmOpenFail.uiState.first { it.hasAnyRecords && it.summary != null } }
            vmOpenFail.exportWrappedImageJob(fakeUri)?.join()
            val openFailState = withTimeout(5_000L) { vmOpenFail.uiState.first { it.wrappedExportError != null } }
            assertNull(openFailState.wrappedExportMessage)
            assertFalse(openFailState.isExportingWrapped)

            // 2. Render failure -> opener never called, error shown
            val openerInvoked = AtomicBoolean(false)
            val vmRenderFail = MainViewModel(
                application = application,
                repository = repository,
                wrappedStreamOpener = {
                    openerInvoked.set(true)
                    ByteArrayOutputStream()
                },
                wrappedPngRenderer = { throw IllegalStateException("Render failed") }
            )
            withTimeout(5_000L) { vmRenderFail.uiState.first { it.hasAnyRecords && it.summary != null } }
            vmRenderFail.exportWrappedImageJob(fakeUri)?.join()
            val renderFailState = withTimeout(5_000L) { vmRenderFail.uiState.first { it.wrappedExportError != null } }
            assertFalse("Stream opener must not be called when rendering fails", openerInvoked.get())
            assertNull(renderFailState.wrappedExportMessage)

            // 3. Write / close failure -> stream closed, partial-file warning shown, no success
            val streamClosedOnWriteErr = AtomicBoolean(false)
            val vmWriteFail = MainViewModel(
                application = application,
                repository = repository,
                wrappedStreamOpener = {
                    object : OutputStream() {
                        override fun write(b: Int) {
                            throw IOException("Disk full")
                        }
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            throw IOException("Disk full")
                        }
                        override fun close() {
                            streamClosedOnWriteErr.set(true)
                        }
                    }
                }
            )
            withTimeout(5_000L) { vmWriteFail.uiState.first { it.hasAnyRecords && it.summary != null } }
            vmWriteFail.exportWrappedImageJob(fakeUri)?.join()
            val writeFailState = withTimeout(5_000L) { vmWriteFail.uiState.first { it.wrappedExportError != null } }
            assertTrue("OutputStream must be closed on write error", streamClosedOnWriteErr.get())
            assertNull(writeFailState.wrappedExportMessage)
            assertTrue(writeFailState.wrappedExportError!!.contains("不完全なファイル"))

            // 4. Exclusion: while export is in-flight, duplicate export, import, and clearAllData are blocked;
            //    and clearAllData after export clears prior export message so it never resurrects.
            val enteredRender = CountDownLatch(1)
            val releaseRender = CountDownLatch(1)
            val vmRace = MainViewModel(
                application = application,
                repository = repository,
                wrappedStreamOpener = { ByteArrayOutputStream() },
                wrappedPngRenderer = { data ->
                    enteredRender.countDown()
                    assertTrue(releaseRender.await(5, TimeUnit.SECONDS))
                    io.github.typekmt.spinlog.ui.export.WrappedImageRenderer.renderWrappedPng(data)
                }
            )
            withTimeout(5_000L) { vmRace.uiState.first { it.hasAnyRecords && it.summary != null } }
            val exportJob = vmRace.exportWrappedImageJob(fakeUri)
            assertNotNull(exportJob)
            assertTrue(enteredRender.await(5, TimeUnit.SECONDS))

            val exportingState = withTimeout(5_000L) { vmRace.uiState.first { it.isExportingWrapped } }
            assertTrue("isBusy must include isExportingWrapped", exportingState.isBusy)

            // Duplicate export, importFile, and clearAllData must be blocked while exporting
            assertNull(vmRace.exportWrappedImageJob(fakeUri))
            vmRace.importFile(fakeUri)
            vmRace.clearAllData()
            assertFalse(vmRace.uiState.value.isImporting)
            assertFalse(vmRace.uiState.value.isClearing)
            assertTrue(vmRace.uiState.value.hasAnyRecords)

            // Release export and verify completion message appears
            releaseRender.countDown()
            exportJob!!.join()
            val doneState = withTimeout(5_000L) {
                vmRace.uiState.first { !it.isExportingWrapped && it.wrappedExportMessage != null }
            }
            assertNotNull(doneState.wrappedExportMessage)

            // Now clearAllData succeeds and clears prior export notification permanently
            vmRace.clearAllData()
            val clearedState = withTimeout(5_000L) {
                vmRace.uiState.first { !it.isClearing && !it.hasAnyRecords }
            }
            assertNull("Past export message must be cleared after clearAllData", clearedState.wrappedExportMessage)
            assertNull(clearedState.wrappedExportError)
        }
}
