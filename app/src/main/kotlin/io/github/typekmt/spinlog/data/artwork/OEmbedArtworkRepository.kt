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
 * Enforces host allowlists, disables redirects, caps response sizes, and disconnects
 * active [HttpURLConnection] instances immediately upon coroutine cancellation via
 * public [suspendCancellableCoroutine] + [invokeOnCancellation] hooks.
 * Note: Already-transmitted network packets cannot be recalled after they leave the device.
 */
class HttpsOEmbedNetworkClient(
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 5_000,
    private val connectionOpener: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val ioExecutor: Executor = Dispatchers.IO.asExecutor()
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

            fun abortResources() {
                val input = activeInput.getAndSet(null)
                val conn = activeConnection.getAndSet(null)
                runCatching { input?.close() }
                runCatching { conn?.disconnect() }
            }

            cont.invokeOnCancellation {
                cancelled.set(true)
                abortResources()
            }

            try {
                ioExecutor.execute {
                    if (cancelled.get() || !cont.isActive) {
                        abortResources()
                        return@execute
                    }
                    var result: ByteArray? = null
                    try {
                        val connection = connectionOpener(URL(urlString))
                        activeConnection.set(connection)
                        // Re-check after registering activeConnection to close race with invokeOnCancellation
                        if (cancelled.get() || !cont.isActive) {
                            abortResources()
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
                            abortResources()
                            return@execute
                        }
                        if (code == HttpURLConnection.HTTP_OK) {
                            val input = connection.inputStream
                            activeInput.set(input)
                            if (cancelled.get() || !cont.isActive) {
                                abortResources()
                                return@execute
                            }
                            input.use { stream ->
                                result = readBoundedBytes(stream, maxBytes, cancelled)
                            }
                        }
                    } catch (_: Exception) {
                        result = null
                    } finally {
                        abortResources()
                        if (!cancelled.get() && cont.isActive) {
                            cont.resume(result)
                        }
                    }
                }
            } catch (_: Exception) {
                abortResources()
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
 * Distinguishes displayable (valid, non-expired) cache entries from physical residual files
 * (expired .img, .tmp, or other leftover files) and directory enumeration errors.
 */
data class ArtworkCacheStatus(
    val displayableEntryCount: Int,
    val physicalDiskFileCount: Int,
    val directoryListingFailed: Boolean
) {
    val hasClearableOrResidualData: Boolean
        get() = displayableEntryCount > 0 || physicalDiskFileCount > 0 || directoryListingFailed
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
 * Privacy & cache guarantees:
 * - Re-checks live [PrivacyPolicySnapshot] (including monotonic generation), [cacheEpoch],
 *   and coroutine cancellation before and after cache decode, before every network call,
 *   and both before and after disk cache write commit (rolling back if revoked mid-write).
 * - Enforces [ttlMs] (30 days by default) on both in-memory and on-disk caches, preserving
 *   original creation timestamps when loading disk entries into memory.
 * - Validates and downsamples images off the main thread before caching; corrupt or oversized
 *   images are rejected and never written to cache.
 * - Accounts for all physical residual files (including expired .img and .tmp files) and
 *   treats directory listing failures as non-cleared rather than 0 remaining.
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
    private val onDiskCacheWrittenHook: (() -> Unit)? = null
) {
    private data class CachedArtworkEntry(
        val bytes: ByteArray,
        val cachedAtEpochMs: Long
    )

    private val cacheDir = File(baseCacheDir, CACHE_SUBDIR)
    private val mutex = Mutex()
    private val cacheEpoch = AtomicLong(1L)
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

        // 1. Check in-memory (with TTL) and on-disk (with TTL) caches first (zero network)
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

        // 4. Validate & safely decode image off the main thread BEFORE caching
        coroutineContext.ensureActive()
        if (!isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)) {
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }
        val decodedBitmap = imageDecoder.decodeSafely(imageBytes)
            ?: return@withContext ArtworkLoadResult.Failed

        // 5. Final atomic commit check: verify before AND after disk write, rolling back on mid-write revocation
        val stored = mutex.withLock {
            if (!coroutineContext.isActive || !isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)) {
                false
            } else {
                val now = clockMs()
                writeDiskCacheLocked(cacheKey, imageBytes, now)
                onDiskCacheWrittenHook?.invoke()
                val stillAuthorizedAfterWrite = coroutineContext.isActive &&
                    isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)
                if (!stillAuthorizedAfterWrite) {
                    rollbackWrittenCacheEntryLocked(cacheKey)
                    false
                } else {
                    memoryCache[cacheKey] = CachedArtworkEntry(bytes = imageBytes, cachedAtEpochMs = now)
                    pruneDiskCacheLocked()
                    true
                }
            }
        }
        if (!stored) {
            decodedBitmap.recycle()
            coroutineContext.ensureActive()
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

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
     * Returns detailed cache status distinguishing displayable (non-expired) entries,
     * physical residual disk files (including failed-to-delete expired .img and .tmp files),
     * and directory listing failures.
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
                            // Residual .tmp or unexpected cache file remains physically on disk
                            physicalDiskFiles++
                        }
                    }
                }
            }
            ArtworkCacheStatus(
                displayableEntryCount = validKeys.size,
                physicalDiskFileCount = physicalDiskFiles,
                directoryListingFailed = listingFailed
            )
        }
    }

    /**
     * Returns total valid (non-expired) displayable cached entry count across memory and disk.
     */
    suspend fun getCachedEntryCount(): Int = getCacheStatus().displayableEntryCount

    /**
     * Invalidates any in-flight fetches via [cacheEpoch], clears memory cache, deletes ALL disk
     * files in cacheDir (valid .img, expired .img, .tmp, and residual files), and reports accurate
     * deleted/failed/remaining counts and directory listing failures without swallowing errors.
     */
    suspend fun clearCache(): CacheClearResult = withContext(Dispatchers.IO) {
        cacheEpoch.incrementAndGet()
        mutex.withLock {
            val deletedMemory = memoryCache.size
            memoryCache.clear()
            if (!cacheDir.exists()) {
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
            CacheClearResult(
                deletedMemoryCount = deletedMemory,
                deletedDiskCount = deletedDisk,
                failedDiskCount = failedDisk,
                remainingCount = remainingTotal,
                remainingDisplayableCount = remainingDisplayable,
                directoryListingFailed = false
            )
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

    private fun writeDiskCacheLocked(cacheKey: String, bytes: ByteArray, timestampMs: Long) {
        try {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val target = File(cacheDir, "$cacheKey$IMG_EXT")
            val temp = File(cacheDir, "$cacheKey$TMP_EXT")
            temp.writeBytes(bytes)
            temp.setLastModified(timestampMs)
            if (!temp.renameTo(target)) {
                target.writeBytes(bytes)
                target.setLastModified(timestampMs)
                runCatching { fileDeleter(temp) }
            } else {
                target.setLastModified(timestampMs)
            }
        } catch (_: Exception) {
            // Disk cache write failure is non-fatal; memory cache remains visible via getCacheStatus()
        }
    }

    private fun rollbackWrittenCacheEntryLocked(cacheKey: String) {
        memoryCache.remove(cacheKey)
        val target = File(cacheDir, "$cacheKey$IMG_EXT")
        if (target.exists()) {
            runCatching { fileDeleter(target) }
        }
        val temp = File(cacheDir, "$cacheKey$TMP_EXT")
        if (temp.exists()) {
            runCatching { fileDeleter(temp) }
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
