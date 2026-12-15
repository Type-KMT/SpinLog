package io.github.typekmt.spinlog.data.artwork

import android.graphics.Bitmap
import io.github.typekmt.spinlog.core.model.PrivacySettings
import io.github.typekmt.spinlog.data.preferences.PrivacyPolicySnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OEmbedArtworkRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeOEmbedNetworkClient(
        private val oEmbedResponse: suspend (String) -> String?,
        private val imageResponse: suspend (String) -> ByteArray?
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

    private fun createValidSmallPng(width: Int = 8, height: Int = 8): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun createOversizedDimensionPngHeader(width: Int, height: Int): ByteArray {
        // Minimal PNG signature + IHDR chunk declaring oversized width x height
        val buf = ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN)
        buf.put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        buf.putInt(13) // IHDR length
        buf.put("IHDR".toByteArray(Charsets.US_ASCII))
        buf.putInt(width)
        buf.putInt(height)
        buf.put(8.toByte()) // bit depth
        buf.put(6.toByte()) // RGBA
        buf.put(0.toByte())
        buf.put(0.toByte())
        buf.put(0.toByte())
        buf.putInt(0) // dummy CRC
        return buf.array()
    }

    @Test
    fun loadArtwork_enforcesOfflineOnlyAndOptIn_withZeroNetworkCalls() = runBlocking(Dispatchers.Default) {
        val fakeClient = FakeOEmbedNetworkClient(
            oEmbedResponse = { throw AssertionError("Network must not be called when blocked by privacy") },
            imageResponse = { throw AssertionError("Image fetch must not be called when blocked by privacy") }
        )
        val repo = OEmbedArtworkRepository(tempFolder.root, fakeClient)
        val uri = "spotify:track:4uLU6hMCjMI75M1A2tKUQC"

        assertEquals(
            ArtworkLoadResult.BlockedByPrivacy,
            repo.loadArtworkOnDemand(uri, PrivacySettings())
        )
        assertEquals(
            ArtworkLoadResult.BlockedByPrivacy,
            repo.loadArtworkOnDemand(uri, PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false))
        )
        assertEquals(
            ArtworkLoadResult.BlockedByPrivacy,
            repo.loadArtworkOnDemand(uri, PrivacySettings(offlineOnlyMode = true, oEmbedArtworkOptIn = true))
        )
        assertEquals(0, fakeClient.oEmbedCallCount)
        assertEquals(0, fakeClient.imageCallCount)
    }

    @Test
    fun loadArtwork_fetchesOnceWhenAllowed_cachesToDiskAndMemory_servesOfflineFromCache_andClearsCleanly() =
        runBlocking(Dispatchers.Default) {
            val validPng = createValidSmallPng(16, 16)
            val fakeClient = FakeOEmbedNetworkClient(
                oEmbedResponse = {
                    """{"title":"Synthetic Song","thumbnail_url":"https://i.scdn.co/image/synthetic123"}"""
                },
                imageResponse = { validPng }
            )
            var nowMs = 1_700_000_000_000L
            val repo = OEmbedArtworkRepository(tempFolder.root, fakeClient, clockMs = { nowMs })
            val uri = "spotify:track:4uLU6hMCjMI75M1A2tKUQC"
            val allowedSettings = PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true)

            val first = repo.loadArtworkOnDemand(uri, allowedSettings)
            assertTrue(first is ArtworkLoadResult.Ready)
            first as ArtworkLoadResult.Ready
            assertFalse(first.fromCache)
            assertArrayEquals(validPng, first.bytes)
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
            assertArrayEquals(validPng, fromDisk.bytes)

            // Turning opt-in OFF immediately stops returning remote artwork
            assertEquals(
                ArtworkLoadResult.BlockedByPrivacy,
                coldRepo.loadArtworkOnDemand(uri, PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false))
            )

            // Clearing cache removes all entries accurately
            val clearResult = coldRepo.clearCache()
            assertTrue(clearResult.isFullyCleared)
            assertEquals(1, clearResult.deletedDiskCount)
            assertEquals(0, clearResult.remainingCount)
            assertEquals(0, coldRepo.getCachedEntryCount())
        }

    @Test
    fun loadArtwork_rejectsInvalidUri_untrustedThumbnailHost_andExpiredTtlOnSameInstance() =
        runBlocking(Dispatchers.Default) {
            val badHostClient = FakeOEmbedNetworkClient(
                oEmbedResponse = {
                    """{"title":"Bad Thumb","thumbnail_url":"https://untrusted.example.com/evil.jpg"}"""
                },
                imageResponse = { throw AssertionError("Untrusted host must never be fetched") }
            )
            val allowed = PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true)
            val repo = OEmbedArtworkRepository(tempFolder.root, badHostClient)

            assertEquals(
                ArtworkLoadResult.Unavailable,
                repo.loadArtworkOnDemand("spotify:user:invalid", allowed)
            )
            assertEquals(0, badHostClient.oEmbedCallCount)

            assertEquals(
                ArtworkLoadResult.Unavailable,
                repo.loadArtworkOnDemand("spotify:track:4uLU6hMCjMI75M1A2tKUQC", allowed)
            )
            assertEquals(1, badHostClient.oEmbedCallCount)
            assertEquals(0, badHostClient.imageCallCount)

            // Same-instance memory + disk TTL expiry test
            var nowMs = 1_700_000_000_000L
            val validPng = createValidSmallPng(12, 12)
            val goodClient = FakeOEmbedNetworkClient(
                oEmbedResponse = { """{"title":"Ok","thumbnail_url":"https://i.scdn.co/image/ttltest"}""" },
                imageResponse = { validPng }
            )
            val ttlRepo = OEmbedArtworkRepository(
                baseCacheDir = tempFolder.root,
                networkClient = goodClient,
                clockMs = { nowMs },
                ttlMs = 1_000L
            )
            val initial = ttlRepo.loadArtworkOnDemand("spotify:track:4uLU6hMCjMI75M1A2tKUQC", allowed)
            assertTrue(initial is ArtworkLoadResult.Ready)
            assertEquals(1, goodClient.oEmbedCallCount)

            // Advance clock past TTL on the SAME repository instance -> memory cache must expire
            nowMs += 5_000L
            assertEquals(0, ttlRepo.getCachedEntryCount())
            val refreshed = ttlRepo.loadArtworkOnDemand("spotify:track:4uLU6hMCjMI75M1A2tKUQC", allowed)
            assertTrue(refreshed is ArtworkLoadResult.Ready)
            assertFalse((refreshed as ArtworkLoadResult.Ready).fromCache)
            assertEquals(2, goodClient.oEmbedCallCount)
        }

    @Test
    fun loadArtwork_revocationDuringJsonAndImageFetch_preventsFollowUpNetworkCacheWriteAndResurrection() =
        runBlocking(Dispatchers.Default) {
            val validPng = createValidSmallPng(16, 16)
            val uri1 = "spotify:track:1111111111111111111111"
            val uri2 = "spotify:track:2222222222222222222222"

            // Case A: Offline-only toggled ON during oEmbed JSON fetch -> image fetch must NOT run
            val policyRef = AtomicReference(
                PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true), generation = 1L)
            )
            val jsonStarted = CompletableDeferred<Unit>()
            val releaseJson = CompletableDeferred<Unit>()
            val clientA = FakeOEmbedNetworkClient(
                oEmbedResponse = {
                    jsonStarted.complete(Unit)
                    releaseJson.await()
                    """{"title":"Delayed","thumbnail_url":"https://i.scdn.co/image/delayed1"}"""
                },
                imageResponse = { throw AssertionError("Image fetch must not run after offline-only enabled") }
            )
            val repoA = OEmbedArtworkRepository(tempFolder.newFolder("revA"), clientA)
            val deferredA = async { repoA.loadArtworkOnDemand(uri1) { policyRef.get() } }
            jsonStarted.await()
            policyRef.set(
                PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = true, oEmbedArtworkOptIn = true), generation = 2L)
            )
            releaseJson.complete(Unit)
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, deferredA.await())
            assertEquals(1, clientA.oEmbedCallCount)
            assertEquals(0, clientA.imageCallCount)
            assertEquals(0, repoA.getCachedEntryCount())

            // Case B: Opt-in revoked AND re-enabled during image download -> generation mismatch prevents stale cache write/publication
            val policyRefB = AtomicReference(
                PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true), generation = 10L)
            )
            val imgStarted = CompletableDeferred<Unit>()
            val releaseImg = CompletableDeferred<Unit>()
            val clientB = FakeOEmbedNetworkClient(
                oEmbedResponse = { """{"title":"Delayed2","thumbnail_url":"https://i.scdn.co/image/delayed2"}""" },
                imageResponse = {
                    imgStarted.complete(Unit)
                    releaseImg.await()
                    validPng
                }
            )
            val repoB = OEmbedArtworkRepository(tempFolder.newFolder("revB"), clientB)
            val deferredB = async { repoB.loadArtworkOnDemand(uri2) { policyRefB.get() } }
            imgStarted.await()
            // Revoke (gen 11) and immediately re-enable (gen 12)
            policyRefB.set(PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false), generation = 11L))
            policyRefB.set(PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true), generation = 12L))
            releaseImg.complete(Unit)
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, deferredB.await())
            assertEquals(0, repoB.getCachedEntryCount())
        }

    @Test
    fun clearCache_duringInFlightFetch_preventsResurrection_andReportsDeleteFailuresAccurately() =
        runBlocking(Dispatchers.Default) {
            val validPng = createValidSmallPng(16, 16)
            val uri = "spotify:track:3333333333333333333333"
            val imgStarted = CompletableDeferred<Unit>()
            val releaseImg = CompletableDeferred<Unit>()
            val client = FakeOEmbedNetworkClient(
                oEmbedResponse = { """{"title":"Race","thumbnail_url":"https://i.scdn.co/image/race"}""" },
                imageResponse = {
                    imgStarted.complete(Unit)
                    releaseImg.await()
                    validPng
                }
            )
            val repo = OEmbedArtworkRepository(tempFolder.newFolder("raceDir"), client)
            val allowed = PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true), generation = 1L)
            val fetchJob = async { repo.loadArtworkOnDemand(uri) { allowed } }
            imgStarted.await()
            // Clear cache while fetch is in flight
            val midClear = repo.clearCache()
            assertTrue(midClear.isFullyCleared)
            releaseImg.complete(Unit)
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, fetchJob.await())
            assertEquals(0, repo.getCachedEntryCount())

            // Deletion failure reporting: simulate fileDeleter returning false
            val failDir = tempFolder.newFolder("failDeleteDir")
            val immediateClient = FakeOEmbedNetworkClient(
                oEmbedResponse = { """{"title":"Persist","thumbnail_url":"https://i.scdn.co/image/persist"}""" },
                imageResponse = { validPng }
            )
            val failDeleteRepo = OEmbedArtworkRepository(
                baseCacheDir = failDir,
                networkClient = immediateClient,
                fileDeleter = { false }
            )
            assertTrue(failDeleteRepo.loadArtworkOnDemand(uri, allowed.settings) is ArtworkLoadResult.Ready)
            assertEquals(1, failDeleteRepo.getCachedEntryCount())

            val failedResult = failDeleteRepo.clearCache()
            assertFalse(failedResult.isFullyCleared)
            assertEquals(1, failedResult.failedDiskCount)
            assertEquals(1, failedResult.remainingCount)
            assertEquals(1, failDeleteRepo.getCachedEntryCount())
        }

    @Test
    fun imageDecoder_acceptsValidSmallPng_rejectsCorruptAndOversizedImages_andNeverCachesInvalidImages() =
        runBlocking(Dispatchers.Default) {
            val validPng = createValidSmallPng(32, 32)
            val corruptBytes = "this is definitely not an image".toByteArray(Charsets.UTF_8)
            val oversizedPng = createOversizedDimensionPngHeader(10_000, 10_000)

            assertNotNull(SafeArtworkImageDecoder.decodeSafely(validPng))
            assertNull(SafeArtworkImageDecoder.decodeSafely(corruptBytes))
            assertNull(SafeArtworkImageDecoder.decodeSafely(oversizedPng))

            val allowed = PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true)

            // Corrupt image must fail and NOT be cached
            val corruptRepo = OEmbedArtworkRepository(
                tempFolder.newFolder("corruptCache"),
                FakeOEmbedNetworkClient(
                    oEmbedResponse = { """{"title":"Bad","thumbnail_url":"https://i.scdn.co/image/bad"}""" },
                    imageResponse = { corruptBytes }
                )
            )
            assertEquals(
                ArtworkLoadResult.Failed,
                corruptRepo.loadArtworkOnDemand("spotify:track:4444444444444444444444", allowed)
            )
            assertEquals(0, corruptRepo.getCachedEntryCount())

            // Oversized dimension bomb must fail and NOT be cached
            val bombRepo = OEmbedArtworkRepository(
                tempFolder.newFolder("bombCache"),
                FakeOEmbedNetworkClient(
                    oEmbedResponse = { """{"title":"Bomb","thumbnail_url":"https://i.scdn.co/image/bomb"}""" },
                    imageResponse = { oversizedPng }
                )
            )
            assertEquals(
                ArtworkLoadResult.Failed,
                bombRepo.loadArtworkOnDemand("spotify:track:5555555555555555555555", allowed)
            )
            assertEquals(0, bombRepo.getCachedEntryCount())
        }
}
