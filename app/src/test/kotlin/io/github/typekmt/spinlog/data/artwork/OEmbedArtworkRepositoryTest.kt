package io.github.typekmt.spinlog.data.artwork

import io.github.typekmt.spinlog.core.model.PrivacySettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OEmbedArtworkRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeOEmbedNetworkClient(
        private val oEmbedResponse: (String) -> String?,
        private val imageResponse: (String) -> ByteArray?
    ) : OEmbedNetworkClient {
        var oEmbedCallCount = 0
            private set
        var imageCallCount = 0
            private set
        val requestedOEmbedUrls = mutableListOf<String>()

        override suspend fun fetchOEmbedJson(oEmbedUrl: String): String? {
            oEmbedCallCount++
            requestedOEmbedUrls.add(oEmbedUrl)
            return oEmbedResponse(oEmbedUrl)
        }

        override suspend fun fetchImageBytes(imageUrl: String): ByteArray? {
            imageCallCount++
            return imageResponse(imageUrl)
        }
    }

    @Test
    fun loadArtwork_enforcesOfflineOnlyAndOptIn_withZeroNetworkCalls() = runTest {
        val fakeClient = FakeOEmbedNetworkClient(
            oEmbedResponse = { throw AssertionError("Network must not be called when blocked by privacy") },
            imageResponse = { throw AssertionError("Image fetch must not be called when blocked by privacy") }
        )
        val repo = OEmbedArtworkRepository(tempFolder.root, fakeClient)
        val uri = "spotify:track:4uLU6hMCjMI75M1A2tKUQC"

        // 1. Default settings (offlineOnly=true, optIn=false) -> 0 network calls
        assertEquals(
            ArtworkLoadResult.BlockedByPrivacy,
            repo.loadArtworkOnDemand(uri, PrivacySettings())
        )
        // 2. Online but opt-in OFF -> 0 network calls
        assertEquals(
            ArtworkLoadResult.BlockedByPrivacy,
            repo.loadArtworkOnDemand(uri, PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false))
        )
        // 3. Opt-in ON but offline-only ON (uncached) -> 0 network calls
        assertEquals(
            ArtworkLoadResult.BlockedByPrivacy,
            repo.loadArtworkOnDemand(uri, PrivacySettings(offlineOnlyMode = true, oEmbedArtworkOptIn = true))
        )
        assertEquals(0, fakeClient.oEmbedCallCount)
        assertEquals(0, fakeClient.imageCallCount)
    }

    @Test
    fun loadArtwork_fetchesOnceWhenAllowed_cachesToDiskAndMemory_servesOfflineFromCache_andClearsCleanly() = runTest {
        val fakeImageBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val fakeClient = FakeOEmbedNetworkClient(
            oEmbedResponse = {
                """{"title":"Synthetic Song","thumbnail_url":"https://i.scdn.co/image/synthetic123"}"""
            },
            imageResponse = { fakeImageBytes }
        )
        var nowMs = 1_700_000_000_000L
        val repo = OEmbedArtworkRepository(tempFolder.root, fakeClient, clockMs = { nowMs })
        val uri = "spotify:track:4uLU6hMCjMI75M1A2tKUQC"
        val allowedSettings = PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true)

        // First fetch hits network once and stores in cache
        val first = repo.loadArtworkOnDemand(uri, allowedSettings)
        assertTrue(first is ArtworkLoadResult.Ready)
        first as ArtworkLoadResult.Ready
        assertFalse(first.fromCache)
        assertArrayEquals(fakeImageBytes, first.bytes)
        assertEquals(1, fakeClient.oEmbedCallCount)
        assertEquals(1, fakeClient.imageCallCount)
        assertEquals(1, repo.getCachedEntryCount())
        assertEquals(
            "https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2F4uLU6hMCjMI75M1A2tKUQC",
            fakeClient.requestedOEmbedUrls.single()
        )

        // Second fetch hits memory cache with zero additional network calls
        val second = repo.loadArtworkOnDemand(uri, allowedSettings)
        assertTrue(second is ArtworkLoadResult.Ready)
        assertTrue((second as ArtworkLoadResult.Ready).fromCache)
        assertEquals(1, fakeClient.oEmbedCallCount)
        assertEquals(1, fakeClient.imageCallCount)

        // Fresh repository instance reads disk cache even when offline-only mode is turned back ON
        val offlineClient = FakeOEmbedNetworkClient(
            oEmbedResponse = { throw AssertionError("Must read from disk cache without network") },
            imageResponse = { throw AssertionError("Must read from disk cache without network") }
        )
        val coldRepo = OEmbedArtworkRepository(tempFolder.root, offlineClient, clockMs = { nowMs })
        val fromDisk = coldRepo.loadArtworkOnDemand(
            uri,
            PrivacySettings(offlineOnlyMode = true, oEmbedArtworkOptIn = true)
        )
        assertTrue(fromDisk is ArtworkLoadResult.Ready)
        assertTrue((fromDisk as ArtworkLoadResult.Ready).fromCache)
        assertArrayEquals(fakeImageBytes, fromDisk.bytes)

        // Turning opt-in OFF immediately stops returning remote artwork
        assertEquals(
            ArtworkLoadResult.BlockedByPrivacy,
            coldRepo.loadArtworkOnDemand(uri, PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false))
        )

        // Clearing cache removes all entries
        val cleared = coldRepo.clearCache()
        assertEquals(1, cleared)
        assertEquals(0, coldRepo.getCachedEntryCount())
    }

    @Test
    fun loadArtwork_rejectsInvalidUri_untrustedThumbnailHost_andExpiredTtl() = runTest {
        val badHostClient = FakeOEmbedNetworkClient(
            oEmbedResponse = {
                """{"title":"Bad Thumb","thumbnail_url":"https://untrusted.example.com/evil.jpg"}"""
            },
            imageResponse = { throw AssertionError("Untrusted host must never be fetched") }
        )
        val allowed = PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true)
        val repo = OEmbedArtworkRepository(tempFolder.root, badHostClient)

        // Invalid URI -> Unavailable with 0 network calls
        assertEquals(
            ArtworkLoadResult.Unavailable,
            repo.loadArtworkOnDemand("spotify:user:invalid", allowed)
        )
        assertEquals(0, badHostClient.oEmbedCallCount)

        // Untrusted thumbnail host -> Unavailable with 0 image calls
        assertEquals(
            ArtworkLoadResult.Unavailable,
            repo.loadArtworkOnDemand("spotify:track:4uLU6hMCjMI75M1A2tKUQC", allowed)
        )
        assertEquals(1, badHostClient.oEmbedCallCount)
        assertEquals(0, badHostClient.imageCallCount)

        // TTL expiry test
        var nowMs = 1_700_000_000_000L
        val goodClient = FakeOEmbedNetworkClient(
            oEmbedResponse = { """{"title":"Ok","thumbnail_url":"https://i.scdn.co/image/ttltest"}""" },
            imageResponse = { byteArrayOf(1, 2, 3, 4) }
        )
        val ttlRepo = OEmbedArtworkRepository(
            tempFolder.root,
            goodClient,
            clockMs = { nowMs },
            ttlMs = 1_000L
        )
        assertTrue(ttlRepo.loadArtworkOnDemand("spotify:track:4uLU6hMCjMI75M1A2tKUQC", allowed) is ArtworkLoadResult.Ready)
        assertEquals(1, goodClient.oEmbedCallCount)

        // Advance clock past TTL and use a fresh repo instance (bypassing memory cache) -> forces re-fetch
        nowMs += 5_000L
        val freshAfterExpiry = OEmbedArtworkRepository(
            tempFolder.root,
            goodClient,
            clockMs = { nowMs },
            ttlMs = 1_000L
        )
        val refreshed = freshAfterExpiry.loadArtworkOnDemand("spotify:track:4uLU6hMCjMI75M1A2tKUQC", allowed)
        assertTrue(refreshed is ArtworkLoadResult.Ready)
        assertFalse((refreshed as ArtworkLoadResult.Ready).fromCache)
        assertEquals(2, goodClient.oEmbedCallCount)
    }
}
