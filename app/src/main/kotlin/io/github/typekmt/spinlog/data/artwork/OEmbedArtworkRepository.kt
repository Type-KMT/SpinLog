package io.github.typekmt.spinlog.data.artwork

import android.graphics.Bitmap
import io.github.typekmt.spinlog.core.model.PrivacySettings
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.core.model.SpotifyOEmbedParser
import io.github.typekmt.spinlog.data.preferences.PrivacyPolicySnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

interface OEmbedNetworkClient {
    suspend fun fetchOEmbedJson(oEmbedUrl: String): String?
    suspend fun fetchImageBytes(imageUrl: String): ByteArray?
}

/**
 * Strict HTTPS-only network client for Spotify oEmbed metadata and thumbnail images.
 * Enforces host allowlists, disables redirects, caps response sizes, and triggers best-effort
 * non-blocking resource release via public [suspendCancellableCoroutine] + [invokeOnCancellation].
 *
 * Cancellation & cleanup semantics:
 * - [HttpURLConnection.disconnect] and [InputStream.close] are dispatched onto [cleanupExecutor]
 *   as independent tasks (with `disconnect()` dispatched first) so cancelling from a UI or caller
 *   thread is never blocked by I/O or `close()` waiting on `disconnect()`.
 * - Actual network interruption is best-effort; already-transmitted packets or immediate TCP
 *   teardown are not guaranteed.
 */
class HttpsOEmbedNetworkClient(
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 5_000,
    private val connectionOpener: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val ioExecutor: Executor = Dispatchers.IO.asExecutor(),
    private val cleanupExecutor: Executor = Dispatchers.IO.asExecutor()
) : OEmbedNetworkClient {

    override suspend fun fetchOEmbedJson(oEmbedUrl: String): String? {
        if (!SpotifyOEmbedParser.isAllowedOEmbedUrl(oEmbedUrl)) return null
        val bytes = fetchBytes(oEmbedUrl, MAX_OEMBED_JSON_BYTES) ?: return null
        return String(bytes, StandardCharsets.UTF_8)
    }

    override suspend fun fetchImageBytes(imageUrl: String): ByteArray? {
        if (!SpotifyOEmbedParser.isAllowedThumbnailUrl(imageUrl)) return null
        return fetchBytes(imageUrl, MAX_IMAGE_BYTES)
    }

    private suspend fun fetchBytes(urlString: String, maxBytes: Int): ByteArray? {
        coroutineContext.ensureActive()
        return suspendCancellableCoroutine { cont ->
            val cancelled = AtomicBoolean(false)
            val activeConnection = AtomicReference<HttpURLConnection?>(null)
            val activeInput = AtomicReference<InputStream?>(null)

            // Dispatches disconnect() before close() on independent cleanup tasks so neither the
            // cancelling/UI thread nor disconnect() can be blocked by a slow or waiting close().
            fun scheduleAbortResources() {
                val conn = activeConnection.getAndSet(null)
                val input = activeInput.getAndSet(null)
                if (conn != null) {
                    runCatching {
                        cleanupExecutor.execute { runCatching { conn.disconnect() } }
                    }.onFailure {
                        runCatching { conn.disconnect() }
                    }
                }
                if (input != null) {
                    runCatching {
                        cleanupExecutor.execute { runCatching { input.close() } }
                    }.onFailure {
                        runCatching { input.close() }
                    }
                }
            }

            cont.invokeOnCancellation {
                cancelled.set(true)
                scheduleAbortResources()
            }

            try {
                ioExecutor.execute {
                    if (cancelled.get() || !cont.isActive) {
                        scheduleAbortResources()
                        return@execute
                    }
                    var result: ByteArray? = null
                    try {
                        val connection = connectionOpener(URL(urlString))
                        activeConnection.set(connection)
                        // Re-check after registering activeConnection to close race with invokeOnCancellation
                        if (cancelled.get() || !cont.isActive) {
                            scheduleAbortResources()
                            return@execute
                        }
                        connection.requestMethod = "GET"
                        connection.instanceFollowRedirects = false
                        connection.connectTimeout = connectTimeoutMs
                        connection.readTimeout = readTimeoutMs
                        connection.setRequestProperty("Accept", "application/json, image/*")
                        connection.setRequestProperty("User-Agent", "SpinLog-Android/0.3")
                        val code = connection.responseCode
                        if (cancelled.get() || !cont.isActive) {
                            scheduleAbortResources()
                            return@execute
                        }
                        if (code == HttpURLConnection.HTTP_OK) {
                            val input = connection.inputStream
                            activeInput.set(input)
                            if (cancelled.get() || !cont.isActive) {
                                scheduleAbortResources()
                                return@execute
                            }
                            result = readBoundedBytes(input, maxBytes, cancelled)
                        }
                    } catch (_: Exception) {
                        result = null
                    } finally {
                        if (cancelled.get() || !cont.isActive) {
                            scheduleAbortResources()
                        } else {
                            // Normal or error completion on I/O thread: release any remaining resources cleanly
                            val conn = activeConnection.getAndSet(null)
                            val input = activeInput.getAndSet(null)
                            runCatching { conn?.disconnect() }
                            runCatching { input?.close() }
                            if (!cancelled.get() && cont.isActive) {
                                cont.resume(result)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                scheduleAbortResources()
                if (cont.isActive) {
                    cont.resume(null)
                }
            }
        }
    }

    private fun readBoundedBytes(
        input: InputStream,
        maxBytes: Int,
        cancelled: AtomicBoolean
    ): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (!cancelled.get()) {
            val read = input.read(buf)
            if (read == -1) break
            if (cancelled.get()) return null
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        if (cancelled.get()) return null
        return if (total == 0) null else out.toByteArray()
    }

    companion object {
        const val MAX_OEMBED_JSON_BYTES: Int = 64 * 1024
        const val MAX_IMAGE_BYTES: Int = SafeArtworkImageDecoder.MAX_COMPRESSED_BYTES
    }
}

/**
 * Distinguishes displayable (valid, non-expired, committed) cache entries from physical residual
 * files (expired .img, uncommitted .tmp, or other leftover files), rollback cleanup failures,
 * and directory enumeration errors.
 */
data class ArtworkCacheStatus(
    val displayableEntryCount: Int,
    val physicalDiskFileCount: Int,
    val directoryListingFailed: Boolean,
    val hasRollbackCleanupFailure: Boolean = false
) {
    val hasClearableOrResidualData: Boolean
        get() = displayableEntryCount > 0 ||
            physicalDiskFileCount > 0 ||
            directoryListingFailed ||
            hasRollbackCleanupFailure
}

data class CacheClearResult(
    val deletedMemoryCount: Int,
    val deletedDiskCount: Int,
    val failedDiskCount: Int,
    val remainingCount: Int,
    val remainingDisplayableCount: Int = 0,
    val directoryListingFailed: Boolean = false
) {
    val isFullyCleared: Boolean
        get() = failedDiskCount == 0 && remainingCount == 0 && !directoryListingFailed
}

sealed interface ArtworkLoadResult {
    data class Ready(
        val bitmap: Bitmap,
        val bytes: ByteArray,
        val fromCache: Boolean
    ) : ArtworkLoadResult {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Ready) return false
            return fromCache == other.fromCache && bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int = 31 * bytes.contentHashCode() + fromCache.hashCode()
    }

    data object BlockedByPrivacy : ArtworkLoadResult
    data object Unavailable : ArtworkLoadResult
    data object Failed : ArtworkLoadResult
}

/**
 * On-demand, opt-in, cache-backed Spotify oEmbed artwork repository.
 *
 * Privacy & cache commit semantics:
 * - Re-checks live [PrivacyPolicySnapshot] (including monotonic generation), [cacheEpoch],
 *   and coroutine cancellation before and after cache decode, before every network call,
 *   and at the atomic cache commit point inside [mutex].
 * - Two-phase staging & commit: downloaded images are first written only to an uncommitted `.tmp`
 *   file. Only if permission/generation/cacheEpoch/cancellation are STILL valid at the commit point
 *   is the `.tmp` file promoted to `.img` and published into [memoryCache].
 * - If revoked or cancelled BEFORE the commit point, `.img` is never created and `.tmp` deletion
 *   is attempted. Even if `.tmp` deletion fails, uncommitted `.tmp` files are never read as valid
 *   cache (including after re-enabling opt-in or process restart) and are surfaced as residual
 *   files for retry deletion.
 * - If revoked AFTER the commit point, the validly committed cache entry is preserved for future
 *   authorized offline display, while the revoked call itself does not publish [ArtworkLoadResult.Ready].
 */
class OEmbedArtworkRepository(
    baseCacheDir: File,
    private val networkClient: OEmbedNetworkClient = HttpsOEmbedNetworkClient(),
    private val imageDecoder: ArtworkImageDecoder = SafeArtworkImageDecoder,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxMemoryEntries: Int = DEFAULT_MAX_MEMORY_ENTRIES,
    private val maxDiskEntries: Int = DEFAULT_MAX_DISK_ENTRIES,
    private val fileDeleter: (File) -> Boolean = { it.delete() },
    private val fileLister: (File) -> Array<File>? = { it.listFiles() },
    private val onDiskCacheStagedHook: (() -> Unit)? = null,
    private val onDiskCacheCommittedHook: (() -> Unit)? = null
) {
    private data class CachedArtworkEntry(
        val bytes: ByteArray,
        val cachedAtEpochMs: Long
    )

    private enum class CommitOutcome {
        ABORTED_BEFORE_STAGE,
        ROLLED_BACK_BEFORE_COMMIT,
        COMMITTED
    }

    private val cacheDir = File(baseCacheDir, CACHE_SUBDIR)
    private val mutex = Mutex()
    private val cacheEpoch = AtomicLong(1L)
    private val rollbackCleanupFailure = AtomicBoolean(false)
    private val memoryCache = object : LinkedHashMap<String, CachedArtworkEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, CachedArtworkEntry>?
        ): Boolean = size > maxMemoryEntries
    }

    fun currentCacheEpoch(): Long = cacheEpoch.get()

    suspend fun loadArtworkOnDemand(
        spotifyUri: String?,
        settings: PrivacySettings
    ): ArtworkLoadResult = loadArtworkOnDemand(
        spotifyUri = spotifyUri,
        policyProvider = { PrivacyPolicySnapshot(settings = settings, generation = 1L) }
    )

    suspend fun loadArtworkOnDemand(
        spotifyUri: String?,
        policyProvider: () -> PrivacyPolicySnapshot
    ): ArtworkLoadResult = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val deepLink = SpotifyLinks.parse(spotifyUri) ?: return@withContext ArtworkLoadResult.Unavailable
        val startPolicy = policyProvider()
        val startGen = startPolicy.generation
        val startEpoch = cacheEpoch.get()

        if (!startPolicy.settings.oEmbedArtworkOptIn) {
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

        val cacheKey = sha256Hex(deepLink.spotifyUri)

        // 1. Check in-memory (with TTL) and committed on-disk .img (with TTL) caches first (zero network)
        val cachedEntry = mutex.withLock {
            readValidMemoryCacheLocked(cacheKey)
                ?: readValidDiskCacheLocked(cacheKey)?.also { diskEntry ->
                    memoryCache[cacheKey] = diskEntry
                }
        }
        if (cachedEntry != null) {
            coroutineContext.ensureActive()
            if (!isCacheReadStillAuthorized(policyProvider(), startGen, startEpoch)) {
                return@withContext ArtworkLoadResult.BlockedByPrivacy
            }
            val decoded = imageDecoder.decodeSafely(cachedEntry.bytes)
            if (decoded != null) {
                // Re-check cancellation, live policy generation, and cacheEpoch AFTER decode completes
                if (!coroutineContext.isActive) {
                    decoded.recycle()
                    coroutineContext.ensureActive()
                }
                if (!isCacheReadStillAuthorized(policyProvider(), startGen, startEpoch)) {
                    decoded.recycle()
                    return@withContext ArtworkLoadResult.BlockedByPrivacy
                }
                return@withContext ArtworkLoadResult.Ready(
                    bitmap = decoded,
                    bytes = cachedEntry.bytes,
                    fromCache = true
                )
            } else {
                // Evict corrupted cached entry safely
                mutex.withLock {
                    memoryCache.remove(cacheKey)
                    val diskFile = File(cacheDir, "$cacheKey$IMG_EXT")
                    if (diskFile.isFile) runCatching { fileDeleter(diskFile) }
                }
            }
        }

        // 2. Re-check live permission + generation + cache epoch before oEmbed JSON request
        coroutineContext.ensureActive()
        if (!isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)) {
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

        val oEmbedJson = networkClient.fetchOEmbedJson(deepLink.oEmbedRequestUrl)
            ?: return@withContext ArtworkLoadResult.Failed

        // 3. Re-check live permission + generation + cache epoch before thumbnail image request
        coroutineContext.ensureActive()
        if (!isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)) {
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

        val metadata = SpotifyOEmbedParser.parse(oEmbedJson)
            ?: return@withContext ArtworkLoadResult.Failed
        val thumbnailUrl = metadata.thumbnailUrl
            ?: return@withContext ArtworkLoadResult.Unavailable

        val imageBytes = networkClient.fetchImageBytes(thumbnailUrl)
            ?: return@withContext ArtworkLoadResult.Failed
        if (imageBytes.isEmpty()) {
            return@withContext ArtworkLoadResult.Failed
        }

        // 4. Validate & safely decode image off the main thread BEFORE staging/caching
        coroutineContext.ensureActive()
        if (!isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)) {
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }
        val decodedBitmap = imageDecoder.decodeSafely(imageBytes)
            ?: return@withContext ArtworkLoadResult.Failed

        // 5. Two-phase stage (.tmp) -> atomic commit (.img + memoryCache) inside mutex
        val commitOutcome = mutex.withLock {
            if (!coroutineContext.isActive || !isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)) {
                CommitOutcome.ABORTED_BEFORE_STAGE
            } else {
                val now = clockMs()
                val stagedTemp = stageDiskCacheTempLocked(cacheKey, imageBytes, now)
                onDiskCacheStagedHook?.invoke()

                // Commit boundary: check live authorization and cancellation BEFORE promoting .tmp -> .img
                val authorizedAtCommit = coroutineContext.isActive &&
                    isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)
                if (!authorizedAtCommit) {
                    cleanupUncommittedTempLocked(stagedTemp)
                    CommitOutcome.ROLLED_BACK_BEFORE_COMMIT
                } else {
                    commitStagedDiskCacheLocked(cacheKey, stagedTemp, imageBytes, now)
                    memoryCache[cacheKey] = CachedArtworkEntry(bytes = imageBytes, cachedAtEpochMs = now)
                    pruneDiskCacheLocked()
                    onDiskCacheCommittedHook?.invoke()
                    CommitOutcome.COMMITTED
                }
            }
        }
        if (commitOutcome != CommitOutcome.COMMITTED) {
            decodedBitmap.recycle()
            coroutineContext.ensureActive()
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

        // If revoked AFTER commit point, preserve the committed cache entry but do not publish Ready to this call
        if (!coroutineContext.isActive || !isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)) {
            decodedBitmap.recycle()
            coroutineContext.ensureActive()
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

        ArtworkLoadResult.Ready(
            bitmap = decodedBitmap,
            bytes = imageBytes,
            fromCache = false
        )
    }

    /**
     * Returns detailed cache status distinguishing displayable (non-expired, committed) entries,
     * physical residual disk files (including failed-to-delete expired .img and uncommitted .tmp files),
     * rollback cleanup failures, and directory listing failures.
     */
    suspend fun getCacheStatus(): ArtworkCacheStatus = withContext(Dispatchers.IO) {
        mutex.withLock {
            val validKeys = HashSet<String>()
            val memIter = memoryCache.entries.iterator()
            while (memIter.hasNext()) {
                val entry = memIter.next()
                if (isExpired(entry.value.cachedAtEpochMs)) {
                    memIter.remove()
                } else {
                    validKeys.add(entry.key)
                }
            }
            var physicalDiskFiles = 0
            var listingFailed = false
            if (cacheDir.exists()) {
                val listed = runCatching { fileLister(cacheDir) }.getOrNull()
                if (listed == null) {
                    listingFailed = true
                } else {
                    for (file in listed) {
                        if (!file.isFile) continue
                        if (file.name.endsWith(IMG_EXT)) {
                            if (isExpired(file.lastModified())) {
                                val deleted = runCatching { fileDeleter(file) }.getOrDefault(false)
                                if (!deleted && file.exists()) {
                                    physicalDiskFiles++
                                }
                            } else {
                                validKeys.add(file.name.removeSuffix(IMG_EXT))
                                physicalDiskFiles++
                            }
                        } else {
                            // Uncommitted .tmp or other residual file remains physically on disk
                            physicalDiskFiles++
                        }
                    }
                }
            }
            if (physicalDiskFiles == 0 && !listingFailed) {
                rollbackCleanupFailure.set(false)
            }
            ArtworkCacheStatus(
                displayableEntryCount = validKeys.size,
                physicalDiskFileCount = physicalDiskFiles,
                directoryListingFailed = listingFailed,
                hasRollbackCleanupFailure = rollbackCleanupFailure.get() && (physicalDiskFiles > 0 || listingFailed)
            )
        }
    }

    /**
     * Returns total valid (non-expired, committed) displayable cached entry count across memory and disk.
     */
    suspend fun getCachedEntryCount(): Int = getCacheStatus().displayableEntryCount

    /**
     * Invalidates any in-flight fetches via [cacheEpoch], clears memory cache, deletes ALL disk
     * files in cacheDir (valid .img, expired .img, uncommitted .tmp, and residual files), and
     * reports accurate deleted/failed/remaining counts and directory listing failures without
     * swallowing errors.
     */
    suspend fun clearCache(): CacheClearResult = withContext(Dispatchers.IO) {
        cacheEpoch.incrementAndGet()
        mutex.withLock {
            val deletedMemory = memoryCache.size
            memoryCache.clear()
            if (!cacheDir.exists()) {
                rollbackCleanupFailure.set(false)
                return@withLock CacheClearResult(
                    deletedMemoryCount = deletedMemory,
                    deletedDiskCount = 0,
                    failedDiskCount = 0,
                    remainingCount = 0,
                    remainingDisplayableCount = 0,
                    directoryListingFailed = false
                )
            }
            val listedBefore = runCatching { fileLister(cacheDir) }.getOrNull()
            if (listedBefore == null) {
                return@withLock CacheClearResult(
                    deletedMemoryCount = deletedMemory,
                    deletedDiskCount = 0,
                    failedDiskCount = 0,
                    remainingCount = 0,
                    remainingDisplayableCount = 0,
                    directoryListingFailed = true
                )
            }
            var deletedDisk = 0
            var failedDisk = 0
            for (file in listedBefore) {
                if (!file.isFile) continue
                val deleted = runCatching { fileDeleter(file) }.getOrDefault(false)
                if (deleted && !file.exists()) {
                    deletedDisk++
                } else if (file.exists()) {
                    failedDisk++
                } else if (deleted) {
                    deletedDisk++
                }
            }
            val listedAfter = runCatching { fileLister(cacheDir) }.getOrNull()
            if (listedAfter == null) {
                return@withLock CacheClearResult(
                    deletedMemoryCount = deletedMemory,
                    deletedDiskCount = deletedDisk,
                    failedDiskCount = failedDisk,
                    remainingCount = failedDisk,
                    remainingDisplayableCount = 0,
                    directoryListingFailed = true
                )
            }
            var remainingTotal = 0
            var remainingDisplayable = 0
            for (file in listedAfter) {
                if (!file.isFile) continue
                remainingTotal++
                if (file.name.endsWith(IMG_EXT) && !isExpired(file.lastModified())) {
                    remainingDisplayable++
                }
            }
            val result = CacheClearResult(
                deletedMemoryCount = deletedMemory,
                deletedDiskCount = deletedDisk,
                failedDiskCount = failedDisk,
                remainingCount = remainingTotal,
                remainingDisplayableCount = remainingDisplayable,
                directoryListingFailed = false
            )
            if (result.isFullyCleared) {
                rollbackCleanupFailure.set(false)
            }
            result
        }
    }

    private fun isCacheReadStillAuthorized(
        latestPolicy: PrivacyPolicySnapshot,
        expectedGeneration: Long,
        expectedCacheEpoch: Long
    ): Boolean {
        return latestPolicy.generation == expectedGeneration &&
            cacheEpoch.get() == expectedCacheEpoch &&
            latestPolicy.settings.oEmbedArtworkOptIn
    }

    private fun isNetworkFetchStillAuthorized(
        latestPolicy: PrivacyPolicySnapshot,
        expectedGeneration: Long,
        expectedCacheEpoch: Long
    ): Boolean {
        return latestPolicy.generation == expectedGeneration &&
            cacheEpoch.get() == expectedCacheEpoch &&
            latestPolicy.settings.canFetchExternalArtwork
    }

    private fun isExpired(cachedAtEpochMs: Long): Boolean {
        val ageMs = clockMs() - cachedAtEpochMs
        return ageMs < 0L || ageMs > ttlMs
    }

    private fun readValidMemoryCacheLocked(cacheKey: String): CachedArtworkEntry? {
        val entry = memoryCache[cacheKey] ?: return null
        if (isExpired(entry.cachedAtEpochMs)) {
            memoryCache.remove(cacheKey)
            val diskFile = File(cacheDir, "$cacheKey$IMG_EXT")
            if (diskFile.isFile && isExpired(diskFile.lastModified())) {
                runCatching { fileDeleter(diskFile) }
            }
            return null
        }
        return entry
    }

    /**
     * Reads ONLY committed `.img` files; uncommitted `.tmp` files are never read as valid cache.
     */
    private fun readValidDiskCacheLocked(cacheKey: String): CachedArtworkEntry? {
        val file = File(cacheDir, "$cacheKey$IMG_EXT")
        if (!file.isFile) return null
        val originalTimestamp = file.lastModified()
        if (isExpired(originalTimestamp)) {
            runCatching { fileDeleter(file) }
            return null
        }
        return try {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) null else CachedArtworkEntry(bytes = bytes, cachedAtEpochMs = originalTimestamp)
        } catch (_: Exception) {
            null
        }
    }

    private fun stageDiskCacheTempLocked(cacheKey: String, bytes: ByteArray, timestampMs: Long): File? {
        return try {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val temp = File(cacheDir, "$cacheKey$TMP_EXT")
            temp.writeBytes(bytes)
            temp.setLastModified(timestampMs)
            temp
        } catch (_: Exception) {
            null
        }
    }

    private fun commitStagedDiskCacheLocked(
        cacheKey: String,
        stagedTemp: File?,
        bytes: ByteArray,
        timestampMs: Long
    ) {
        try {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val target = File(cacheDir, "$cacheKey$IMG_EXT")
            if (stagedTemp != null && stagedTemp.exists() && stagedTemp.renameTo(target)) {
                target.setLastModified(timestampMs)
            } else {
                target.writeBytes(bytes)
                target.setLastModified(timestampMs)
                if (stagedTemp != null && stagedTemp.exists()) {
                    runCatching { fileDeleter(stagedTemp) }
                }
            }
        } catch (_: Exception) {
            // Disk cache commit failure is non-fatal; memory cache remains visible via getCacheStatus()
        }
    }

    private fun cleanupUncommittedTempLocked(stagedTemp: File?) {
        if (stagedTemp == null || !stagedTemp.exists()) return
        val deleted = runCatching { fileDeleter(stagedTemp) }.getOrDefault(false)
        if (!deleted && stagedTemp.exists()) {
            rollbackCleanupFailure.set(true)
        }
    }

    private fun pruneDiskCacheLocked() {
        val listed = runCatching { fileLister(cacheDir) }.getOrNull() ?: return
        val files = listed.filter { it.isFile && it.name.endsWith(IMG_EXT) }
        if (files.size <= maxDiskEntries) return
        val toRemove = files.sortedBy { it.lastModified() }.take(files.size - maxDiskEntries)
        toRemove.forEach { runCatching { fileDeleter(it) } }
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                append(String.format("%02x", b))
            }
        }
    }

    companion object {
        internal const val CACHE_SUBDIR = "oembed_artwork_cache"
        internal const val IMG_EXT = ".img"
        internal const val TMP_EXT = ".tmp"
        const val DEFAULT_TTL_MS: Long = 30L * 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_MEMORY_ENTRIES: Int = 80
        const val DEFAULT_MAX_DISK_ENTRIES: Int = 200
    }
}
