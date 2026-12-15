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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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

    private class BlockingFakeHttpURLConnection(
        url: URL,
        private val blockOnResponseCode: Boolean,
        private val enteredLatch: CountDownLatch,
        private val disconnectedLatch: CountDownLatch,
        private val inputClosedLatch: CountDownLatch = CountDownLatch(1)
    ) : HttpURLConnection(url) {
        private val disconnected = AtomicBoolean(false)
        private val unblockLatch = CountDownLatch(1)

        override fun connect() {}

        override fun usingProxy(): Boolean = false

        override fun disconnect() {
            disconnected.set(true)
            disconnectedLatch.countDown()
            unblockLatch.countDown()
        }

        override fun getResponseCode(): Int {
            if (blockOnResponseCode) {
                enteredLatch.countDown()
                unblockLatch.await(10, TimeUnit.SECONDS)
                if (disconnected.get()) {
                    throw IOException("Connection disconnected")
                }
            }
            return HTTP_OK
        }

        override fun getInputStream(): InputStream {
            return object : InputStream() {
                override fun read(): Int {
                    enteredLatch.countDown()
                    unblockLatch.await(10, TimeUnit.SECONDS)
                    throw IOException("Stream aborted")
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    enteredLatch.countDown()
                    unblockLatch.await(10, TimeUnit.SECONDS)
                    throw IOException("Stream aborted")
                }

                override fun close() {
                    inputClosedLatch.countDown()
                    unblockLatch.countDown()
                }
            }
        }
    }

    @Test
    fun httpsClient_cancelDuringBlockingResponseAndRead_disconnectsImmediatelyWithoutWaitingForUnblock() =
        runBlocking(Dispatchers.Default) {
            val executor = Executors.newFixedThreadPool(2)
            try {
                // Case A: Blocking inside getResponseCode()
                val responseEntered = CountDownLatch(1)
                val responseDisconnected = CountDownLatch(1)
                val clientA = HttpsOEmbedNetworkClient(
                    connectionOpener = { url ->
                        BlockingFakeHttpURLConnection(
                            url = url,
                            blockOnResponseCode = true,
                            enteredLatch = responseEntered,
                            disconnectedLatch = responseDisconnected
                        )
                    },
                    ioExecutor = executor
                )
                val jobA = launch {
                    clientA.fetchOEmbedJson(
                        "https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2F4uLU6hMCjMI75M1A2tKUQC"
                    )
                }
                assertTrue("Expected responseCode() to be entered", responseEntered.await(5, TimeUnit.SECONDS))
                withTimeout(3_000L) { jobA.cancelAndJoin() }
                assertTrue("Expected disconnect() to be called immediately on cancel", responseDisconnected.await(2, TimeUnit.SECONDS))
                assertTrue(jobA.isCancelled)

                // Case B: Blocking inside inputStream.read()
                val readEntered = CountDownLatch(1)
                val readDisconnected = CountDownLatch(1)
                val inputClosed = CountDownLatch(1)
                val clientB = HttpsOEmbedNetworkClient(
                    connectionOpener = { url ->
                        BlockingFakeHttpURLConnection(
                            url = url,
                            blockOnResponseCode = false,
                            enteredLatch = readEntered,
                            disconnectedLatch = readDisconnected,
                            inputClosedLatch = inputClosed
                        )
                    },
                    ioExecutor = executor
                )
                val jobB = launch {
                    clientB.fetchImageBytes("https://i.scdn.co/image/blocking_read_test")
                }
                assertTrue("Expected input.read() to be entered", readEntered.await(5, TimeUnit.SECONDS))
                withTimeout(3_000L) { jobB.cancelAndJoin() }
                assertTrue("Expected disconnect() on cancel during read", readDisconnected.await(2, TimeUnit.SECONDS))
                assertTrue("Expected inputStream.close() on cancel during read", inputClosed.await(2, TimeUnit.SECONDS))
                assertTrue(jobB.isCancelled)
            } finally {
                executor.shutdownNow()
            }
        }

    @Test
    fun loadArtwork_cachedDecodeRace_revocationClearOrReEnableDuringDecode_preventsStaleReady() =
        runBlocking(Dispatchers.Default) {
            val validPng = createValidSmallPng(16, 16)
            val uri = "spotify:track:7777777777777777777777"
            val seedClient = FakeOEmbedNetworkClient(
                oEmbedResponse = { """{"title":"DecodeRace","thumbnail_url":"https://i.scdn.co/image/decoderace"}""" },
                imageResponse = { validPng }
            )
            val cacheRoot = tempFolder.newFolder("decodeRaceDir")
            val seedRepo = OEmbedArtworkRepository(cacheRoot, seedClient)
            val allowed = PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true)
            assertTrue(seedRepo.loadArtworkOnDemand(uri, allowed) is ArtworkLoadResult.Ready)

            // Case A: Revoke and immediately re-enable during cached decode -> generation mismatch blocks Ready
            val decodeStartedA = CompletableDeferred<Unit>()
            val releaseDecodeA = CompletableDeferred<Unit>()
            val delayedDecoderA = object : ArtworkImageDecoder {
                override suspend fun decodeSafely(bytes: ByteArray, targetSizePx: Int): Bitmap? {
                    decodeStartedA.complete(Unit)
                    releaseDecodeA.await()
                    return SafeArtworkImageDecoder.decodeSafely(bytes, targetSizePx)
                }
            }
            val noNetClient = FakeOEmbedNetworkClient(
                oEmbedResponse = { throw AssertionError("Must not hit network on cache hit") },
                imageResponse = { throw AssertionError("Must not hit network on cache hit") }
            )
            val repoA = OEmbedArtworkRepository(cacheRoot, noNetClient, imageDecoder = delayedDecoderA)
            val policyRef = AtomicReference(PrivacyPolicySnapshot(allowed, generation = 1L))
            val jobA = async { repoA.loadArtworkOnDemand(uri) { policyRef.get() } }
            decodeStartedA.await()
            policyRef.set(PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false), generation = 2L))
            policyRef.set(PrivacyPolicySnapshot(allowed, generation = 3L))
            releaseDecodeA.complete(Unit)
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, jobA.await())

            // Case B: clearCache() called during cached decode -> cacheEpoch mismatch blocks Ready
            val decodeStartedB = CompletableDeferred<Unit>()
            val releaseDecodeB = CompletableDeferred<Unit>()
            val delayedDecoderB = object : ArtworkImageDecoder {
                override suspend fun decodeSafely(bytes: ByteArray, targetSizePx: Int): Bitmap? {
                    decodeStartedB.complete(Unit)
                    releaseDecodeB.await()
                    return SafeArtworkImageDecoder.decodeSafely(bytes, targetSizePx)
                }
            }
            val repoB = OEmbedArtworkRepository(cacheRoot, noNetClient, imageDecoder = delayedDecoderB)
            val fixedPolicy = PrivacyPolicySnapshot(allowed, generation = 5L)
            val jobB = async { repoB.loadArtworkOnDemand(uri) { fixedPolicy } }
            decodeStartedB.await()
            assertTrue(repoB.clearCache().isFullyCleared)
            releaseDecodeB.complete(Unit)
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, jobB.await())
        }

    @Test
    fun loadArtwork_commitRace_revocationDuringDiskWrite_rollsBackDiskAndMemoryAndReturnsBlocked() =
        runBlocking(Dispatchers.Default) {
            val validPng = createValidSmallPng(16, 16)
            val uri = "spotify:track:8888888888888888888888"
            val policyRef = AtomicReference(
                PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true), generation = 1L)
            )
            val client = FakeOEmbedNetworkClient(
                oEmbedResponse = { """{"title":"CommitRace","thumbnail_url":"https://i.scdn.co/image/commitrace"}""" },
                imageResponse = { validPng }
            )
            val cacheRoot = tempFolder.newFolder("commitRaceDir")
            val repo = OEmbedArtworkRepository(
                baseCacheDir = cacheRoot,
                networkClient = client,
                onDiskCacheStagedHook = {
                    // Simulate revocation happening right as disk write completes
                    policyRef.set(
                        PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false), generation = 2L)
                    )
                }
            )

            val result = repo.loadArtworkOnDemand(uri) { policyRef.get() }
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, result)
            val status = repo.getCacheStatus()
            assertEquals(0, status.displayableEntryCount)
            assertEquals(0, status.physicalDiskFileCount)
            assertFalse(status.hasClearableOrResidualData)
        }

    @Test
    fun cacheAccounting_handlesExpiredImgDeleteFailure_tmpDeleteFailure_andDirectoryListingFailure() =
        runBlocking(Dispatchers.Default) {
            val nowMs = 1_700_000_000_000L
            val noNet = FakeOEmbedNetworkClient(
                oEmbedResponse = { null },
                imageResponse = { null }
            )

            // Case A: Expired .img file fails to delete -> counted as physical residual & clearCache fails
            val expiredRoot = tempFolder.newFolder("expiredFailDir")
            val expiredSub = File(expiredRoot, OEmbedArtworkRepository.CACHE_SUBDIR).apply { mkdirs() }
            val expiredFile = File(expiredSub, "expired_key${OEmbedArtworkRepository.IMG_EXT}").apply {
                writeBytes(byteArrayOf(1, 2, 3))
                setLastModified(nowMs - OEmbedArtworkRepository.DEFAULT_TTL_MS - 10_000L)
            }
            val expiredRepo = OEmbedArtworkRepository(
                baseCacheDir = expiredRoot,
                networkClient = noNet,
                clockMs = { nowMs },
                fileDeleter = { false }
            )
            val expiredStatus = expiredRepo.getCacheStatus()
            assertEquals(0, expiredStatus.displayableEntryCount)
            assertEquals(1, expiredStatus.physicalDiskFileCount)
            assertTrue(expiredStatus.hasClearableOrResidualData)
            val expiredClear = expiredRepo.clearCache()
            assertFalse(expiredClear.isFullyCleared)
            assertEquals(1, expiredClear.failedDiskCount)
            assertEquals(1, expiredClear.remainingCount)
            assertEquals(0, expiredClear.remainingDisplayableCount)
            assertTrue(expiredFile.exists())

            // Case B: Residual .tmp file fails to delete -> counted as physical residual & clearCache fails
            val tmpRoot = tempFolder.newFolder("tmpFailDir")
            val tmpSub = File(tmpRoot, OEmbedArtworkRepository.CACHE_SUBDIR).apply { mkdirs() }
            val tmpFile = File(tmpSub, "partial_key${OEmbedArtworkRepository.TMP_EXT}").apply {
                writeBytes(byteArrayOf(4, 5, 6))
            }
            val tmpRepo = OEmbedArtworkRepository(
                baseCacheDir = tmpRoot,
                networkClient = noNet,
                clockMs = { nowMs },
                fileDeleter = { false }
            )
            val tmpStatus = tmpRepo.getCacheStatus()
            assertEquals(0, tmpStatus.displayableEntryCount)
            assertEquals(1, tmpStatus.physicalDiskFileCount)
            assertTrue(tmpStatus.hasClearableOrResidualData)
            val tmpClear = tmpRepo.clearCache()
            assertFalse(tmpClear.isFullyCleared)
            assertEquals(1, tmpClear.failedDiskCount)
            assertEquals(1, tmpClear.remainingCount)
            assertEquals(0, tmpClear.remainingDisplayableCount)
            assertTrue(tmpFile.exists())

            // Case C: Directory listing fails (listFiles returns null) -> NEVER treated as 0 / fully cleared
            val listFailRoot = tempFolder.newFolder("listFailDir")
            File(listFailRoot, OEmbedArtworkRepository.CACHE_SUBDIR).mkdirs()
            val listFailRepo = OEmbedArtworkRepository(
                baseCacheDir = listFailRoot,
                networkClient = noNet,
                clockMs = { nowMs },
                fileLister = { null }
            )
            val listFailStatus = listFailRepo.getCacheStatus()
            assertTrue(listFailStatus.directoryListingFailed)
            assertTrue(listFailStatus.hasClearableOrResidualData)
            val listFailClear = listFailRepo.clearCache()
            assertTrue(listFailClear.directoryListingFailed)
            assertFalse(listFailClear.isFullyCleared)
        }

    @Test
    fun httpsClient_cancelDoesNotBlockCallerThread_andDisconnectRunsEvenWhenCloseWaitsForDisconnect() =
        runBlocking(Dispatchers.Default) {
            val ioExecutor = Executors.newSingleThreadExecutor()
            val cleanupExecutor = Executors.newFixedThreadPool(2)
            val readEntered = CountDownLatch(1)
            val disconnectEntered = CountDownLatch(1)
            val allowDisconnectFinish = CountDownLatch(1)
            val disconnectFinished = CountDownLatch(1)
            val closeFinished = CountDownLatch(1)

            val fakeConn = object : HttpURLConnection(URL("https://i.scdn.co/image/close_waits_disconnect")) {
                private val readUnblock = CountDownLatch(1)
                override fun connect() {}
                override fun usingProxy(): Boolean = false
                override fun getResponseCode(): Int = HTTP_OK
                override fun disconnect() {
                    disconnectEntered.countDown()
                    allowDisconnectFinish.await(10, TimeUnit.SECONDS)
                    disconnectFinished.countDown()
                    readUnblock.countDown()
                }
                override fun getInputStream(): InputStream = object : InputStream() {
                    override fun read(): Int {
                        readEntered.countDown()
                        readUnblock.await(10, TimeUnit.SECONDS)
                        throw IOException("aborted")
                    }
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        readEntered.countDown()
                        readUnblock.await(10, TimeUnit.SECONDS)
                        throw IOException("aborted")
                    }
                    override fun close() {
                        // Simulate a close() implementation that blocks until disconnect() completes
                        assertTrue(disconnectFinished.await(5, TimeUnit.SECONDS))
                        closeFinished.countDown()
                    }
                }
            }

            try {
                val client = HttpsOEmbedNetworkClient(
                    connectionOpener = { fakeConn },
                    ioExecutor = ioExecutor,
                    cleanupExecutor = cleanupExecutor
                )
                val job = launch {
                    client.fetchImageBytes("https://i.scdn.co/image/close_waits_disconnect")
                }
                assertTrue("Expected read() to be entered", readEntered.await(5, TimeUnit.SECONDS))

                // Calling job.cancel() MUST return immediately without waiting for disconnect() or close()
                job.cancel()
                assertEquals(
                    "disconnect() must still be gated when job.cancel() returns",
                    1L,
                    allowDisconnectFinish.count
                )

                // disconnect() must start on cleanupExecutor without being blocked by close()
                assertTrue("Expected disconnect() to start promptly", disconnectEntered.await(2, TimeUnit.SECONDS))

                // Release disconnect() -> both disconnect() and close() finish cleanly
                allowDisconnectFinish.countDown()
                assertTrue("Expected disconnect() to complete", disconnectFinished.await(2, TimeUnit.SECONDS))
                assertTrue("Expected close() to complete after disconnect()", closeFinished.await(2, TimeUnit.SECONDS))
                withTimeout(3_000L) { job.join() }
                assertTrue(job.isCancelled)
            } finally {
                allowDisconnectFinish.countDown()
                ioExecutor.shutdownNow()
                cleanupExecutor.shutdownNow()
            }
        }

    @Test
    fun loadArtwork_rollbackDeleteFailure_neverReusesUncommittedAfterReEnableOrRestart_andRetriesCleanly() =
        runBlocking(Dispatchers.Default) {
            val validPng = createValidSmallPng(16, 16)
            val uri = "spotify:track:9999999999999999999999"
            val policyRef = AtomicReference(
                PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true), generation = 1L)
            )
            val allowDelete = AtomicBoolean(false)
            val client = FakeOEmbedNetworkClient(
                oEmbedResponse = { """{"title":"RollbackFail","thumbnail_url":"https://i.scdn.co/image/rollbackfail"}""" },
                imageResponse = { validPng }
            )
            val cacheRoot = tempFolder.newFolder("rollbackDeleteFailDir")
            val repo = OEmbedArtworkRepository(
                baseCacheDir = cacheRoot,
                networkClient = client,
                fileDeleter = { f -> if (allowDelete.get()) f.delete() else false },
                onDiskCacheStagedHook = {
                    // Revoke permission right before commit while fileDeleter fails
                    policyRef.set(
                        PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false), generation = 2L)
                    )
                }
            )

            assertEquals(ArtworkLoadResult.BlockedByPrivacy, repo.loadArtworkOnDemand(uri) { policyRef.get() })

            // Uncommitted .tmp remains physically on disk, NOT counted as displayable cache
            val statusAfterFail = repo.getCacheStatus()
            assertEquals(0, statusAfterFail.displayableEntryCount)
            assertEquals(1, statusAfterFail.physicalDiskFileCount)
            assertTrue(statusAfterFail.hasRollbackCleanupFailure)
            assertTrue(statusAfterFail.hasClearableOrResidualData)

            // Re-enabling opt-in in offline mode on SAME instance must NOT reuse uncommitted image
            val offlineOptIn = PrivacySettings(offlineOnlyMode = true, oEmbedArtworkOptIn = true)
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, repo.loadArtworkOnDemand(uri, offlineOptIn))

            // Simulated process restart (fresh repository instance) must STILL NOT reuse uncommitted image
            val noNetClient = FakeOEmbedNetworkClient(
                oEmbedResponse = { throw AssertionError("Must not hit network in offline mode") },
                imageResponse = { throw AssertionError("Must not hit network in offline mode") }
            )
            val restartedRepo = OEmbedArtworkRepository(
                baseCacheDir = cacheRoot,
                networkClient = noNetClient,
                fileDeleter = { f -> if (allowDelete.get()) f.delete() else false }
            )
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, restartedRepo.loadArtworkOnDemand(uri, offlineOptIn))
            val restartedStatus = restartedRepo.getCacheStatus()
            assertEquals(0, restartedStatus.displayableEntryCount)
            assertEquals(1, restartedStatus.physicalDiskFileCount)
            assertTrue(restartedStatus.hasClearableOrResidualData)

            // Retrying deletion once filesystem allows it clears the residual .tmp cleanly
            allowDelete.set(true)
            val retryResult = restartedRepo.clearCache()
            assertTrue(retryResult.isFullyCleared)
            assertEquals(1, retryResult.deletedDiskCount)
            assertEquals(0, retryResult.remainingCount)
            val finalStatus = restartedRepo.getCacheStatus()
            assertEquals(0, finalStatus.displayableEntryCount)
            assertEquals(0, finalStatus.physicalDiskFileCount)
            assertFalse(finalStatus.hasClearableOrResidualData)
        }

    @Test
    fun loadArtwork_commitBoundary_revocationBeforeCommitDiscards_whileRevocationAfterCommitPreservesCommittedCache() =
        runBlocking(Dispatchers.Default) {
            val validPng = createValidSmallPng(16, 16)
            val uriExisting = "spotify:track:1010101010101010101010"
            val uriBeforeCommit = "spotify:track:2020202020202020202020"
            val uriAfterCommit = "spotify:track:3030303030303030303030"
            val cacheRoot = tempFolder.newFolder("commitBoundaryDir")
            val allowed = PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = true)
            val offlineOptIn = PrivacySettings(offlineOnlyMode = true, oEmbedArtworkOptIn = true)

            // Seed a validly committed existing cache entry
            val seedClient = FakeOEmbedNetworkClient(
                oEmbedResponse = { """{"title":"Existing","thumbnail_url":"https://i.scdn.co/image/existing"}""" },
                imageResponse = { validPng }
            )
            val seedRepo = OEmbedArtworkRepository(cacheRoot, seedClient)
            assertTrue(seedRepo.loadArtworkOnDemand(uriExisting, allowed) is ArtworkLoadResult.Ready)

            // Boundary A: Revoke BEFORE commit -> uriBeforeCommit is discarded, uriExisting stays intact
            val policyA = AtomicReference(PrivacyPolicySnapshot(allowed, generation = 1L))
            val repoBefore = OEmbedArtworkRepository(
                baseCacheDir = cacheRoot,
                networkClient = seedClient,
                onDiskCacheStagedHook = {
                    policyA.set(PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false), generation = 2L))
                }
            )
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, repoBefore.loadArtworkOnDemand(uriBeforeCommit) { policyA.get() })
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, repoBefore.loadArtworkOnDemand(uriBeforeCommit, offlineOptIn))
            val existingStillReady = repoBefore.loadArtworkOnDemand(uriExisting, offlineOptIn)
            assertTrue(existingStillReady is ArtworkLoadResult.Ready && existingStillReady.fromCache)

            // Boundary B: Revoke AFTER commit -> revoked call gets BlockedByPrivacy, but committed entry is preserved offline
            val policyB = AtomicReference(PrivacyPolicySnapshot(allowed, generation = 10L))
            val repoAfter = OEmbedArtworkRepository(
                baseCacheDir = cacheRoot,
                networkClient = seedClient,
                onDiskCacheCommittedHook = {
                    policyB.set(PrivacyPolicySnapshot(PrivacySettings(offlineOnlyMode = false, oEmbedArtworkOptIn = false), generation = 11L))
                }
            )
            assertEquals(ArtworkLoadResult.BlockedByPrivacy, repoAfter.loadArtworkOnDemand(uriAfterCommit) { policyB.get() })
            val committedStillReady = repoAfter.loadArtworkOnDemand(uriAfterCommit, offlineOptIn)
            assertTrue(committedStillReady is ArtworkLoadResult.Ready && committedStillReady.fromCache)
        }
}
