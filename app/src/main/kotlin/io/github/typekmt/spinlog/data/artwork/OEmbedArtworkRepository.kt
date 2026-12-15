package io.github.typekmt.spinlog.data.artwork

import android.graphics.Bitmap
import io.github.typekmt.spinlog.core.model.PrivacySettings
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.core.model.SpotifyOEmbedParser
import io.github.typekmt.spinlog.data.preferences.PrivacyPolicySnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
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
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

interface OEmbedNetworkClient {
    suspend fun fetchOEmbedJson(oEmbedUrl: String): String?
    suspend fun fetchImageBytes(imageUrl: String): ByteArray?
}

/**
 * Strict HTTPS-only network client for Spotify oEmbed metadata and thumbnail images.
 * Enforces host allowlists, disables redirects, caps response sizes, and disconnects
 * active [HttpURLConnection] instances promptly when the calling coroutine is cancelled.
 * Note: Already-transmitted network packets cannot be recalled after they leave the device.
 */
class HttpsOEmbedNetworkClient(
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 5_000
) : OEmbedNetworkClient {

    override suspend fun fetchOEmbedJson(oEmbedUrl: String): String? = withContext(Dispatchers.IO) {
        if (!SpotifyOEmbedParser.isAllowedOEmbedUrl(oEmbedUrl)) return@withContext null
        val bytes = fetchBytes(oEmbedUrl, MAX_OEMBED_JSON_BYTES) ?: return@withContext null
        String(bytes, StandardCharsets.UTF_8)
    }

    override suspend fun fetchImageBytes(imageUrl: String): ByteArray? = withContext(Dispatchers.IO) {
        if (!SpotifyOEmbedParser.isAllowedThumbnailUrl(imageUrl)) return@withContext null
        fetchBytes(imageUrl, MAX_IMAGE_BYTES)
    }

    private suspend fun fetchBytes(urlString: String, maxBytes: Int): ByteArray? {
        coroutineContext.ensureActive()
        val activeConnection = AtomicReference<HttpURLConnection?>(null)
        val completionHandle = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause != null) {
                activeConnection.getAndSet(null)?.disconnect()
            }
        }
        return try {
            val connection = (URL(urlString).openConnection() as? HttpURLConnection) ?: return null
            activeConnection.set(connection)
            coroutineContext.ensureActive()
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("Accept", "application/json, image/*")
            connection.setRequestProperty("User-Agent", "SpinLog-Android/0.3")
            val code = connection.responseCode
            coroutineContext.ensureActive()
            if (code != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.use { input ->
                readBoundedBytes(input, maxBytes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            completionHandle.dispose()
            activeConnection.getAndSet(null)?.disconnect()
        }
    }

    private suspend fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            coroutineContext.ensureActive()
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return if (total == 0) null else out.toByteArray()
    }

    companion object {
        const val MAX_OEMBED_JSON_BYTES: Int = 64 * 1024
        const val MAX_IMAGE_BYTES: Int = SafeArtworkImageDecoder.MAX_COMPRESSED_BYTES
    }
}

data class CacheClearResult(
    val deletedMemoryCount: Int,
    val deletedDiskCount: Int,
    val failedDiskCount: Int,
    val remainingCount: Int
) {
    val isFullyCleared: Boolean
        get() = failedDiskCount == 0 && remainingCount == 0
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
 * - Re-checks live [PrivacyPolicySnapshot] (including monotonic generation) and [cacheEpoch]
 *   immediately before every network call and before writing to or publishing from cache.
 * - Enforces [ttlMs] (30 days by default) on both in-memory and on-disk caches, preserving
 *   original creation timestamps when loading disk entries into memory.
 * - Validates and downsamples images off the main thread before caching; corrupt or oversized
 *   images are rejected and never written to cache.
 * - Reports actual remaining count and failed disk deletions rather than swallowing errors.
 */
class OEmbedArtworkRepository(
    baseCacheDir: File,
    private val networkClient: OEmbedNetworkClient = HttpsOEmbedNetworkClient(),
    private val imageDecoder: ArtworkImageDecoder = SafeArtworkImageDecoder,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxMemoryEntries: Int = DEFAULT_MAX_MEMORY_ENTRIES,
    private val maxDiskEntries: Int = DEFAULT_MAX_DISK_ENTRIES,
    private val fileDeleter: (File) -> Boolean = { it.delete() }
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
            val latestPolicy = policyProvider()
            if (!latestPolicy.settings.oEmbedArtworkOptIn || cacheEpoch.get() != startEpoch) {
                return@withContext ArtworkLoadResult.BlockedByPrivacy
            }
            val decoded = imageDecoder.decodeSafely(cachedEntry.bytes)
            if (decoded != null) {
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
                    if (diskFile.isFile) fileDeleter(diskFile)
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

        // 5. Final atomic re-check before persisting to memory/disk cache and publishing result
        val stored = mutex.withLock {
            coroutineContext.ensureActive()
            if (!isNetworkFetchStillAuthorized(policyProvider(), startGen, startEpoch)) {
                false
            } else {
                val now = clockMs()
                memoryCache[cacheKey] = CachedArtworkEntry(bytes = imageBytes, cachedAtEpochMs = now)
                writeDiskCacheLocked(cacheKey, imageBytes, now)
                pruneDiskCacheLocked()
                true
            }
        }
        if (!stored) {
            decodedBitmap.recycle()
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

        ArtworkLoadResult.Ready(
            bitmap = decodedBitmap,
            bytes = imageBytes,
            fromCache = false
        )
    }

    /**
     * Returns total valid (non-expired) cached entry count across BOTH memory and disk caches,
     * so memory-only entries remain visible and clearable.
     */
    suspend fun getCachedEntryCount(): Int = withContext(Dispatchers.IO) {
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
            if (cacheDir.exists()) {
                cacheDir.listFiles { file -> file.isFile && file.name.endsWith(IMG_EXT) }?.forEach { file ->
                    if (isExpired(file.lastModified())) {
                        fileDeleter(file)
                    } else {
                        validKeys.add(file.name.removeSuffix(IMG_EXT))
                    }
                }
            }
            validKeys.size
        }
    }

    /**
     * Invalidates any in-flight fetches via [cacheEpoch], clears memory cache, deletes disk cache files,
     * and reports accurate deleted/failed/remaining counts without swallowing failures.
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
                    remainingCount = 0
                )
            }
            var deletedDisk = 0
            var failedDisk = 0
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    val isImg = file.name.endsWith(IMG_EXT)
                    val deleted = try {
                        fileDeleter(file)
                    } catch (_: Exception) {
                        false
                    }
                    if (deleted) {
                        if (isImg) deletedDisk++
                    } else if (file.exists()) {
                        if (isImg) failedDisk++
                    }
                }
            }
            val remaining = cacheDir.listFiles { file -> file.isFile && file.name.endsWith(IMG_EXT) }?.size ?: 0
            CacheClearResult(
                deletedMemoryCount = deletedMemory,
                deletedDiskCount = deletedDisk,
                failedDiskCount = failedDisk,
                remainingCount = remaining
            )
        }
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
                fileDeleter(diskFile)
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
            fileDeleter(file)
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
            val temp = File(cacheDir, "$cacheKey.tmp")
            temp.writeBytes(bytes)
            temp.setLastModified(timestampMs)
            if (!temp.renameTo(target)) {
                target.writeBytes(bytes)
                target.setLastModified(timestampMs)
                fileDeleter(temp)
            } else {
                target.setLastModified(timestampMs)
            }
        } catch (_: Exception) {
            // Disk cache write failure is non-fatal; memory cache remains visible via getCachedEntryCount()
        }
    }

    private fun pruneDiskCacheLocked() {
        val files = cacheDir.listFiles { file -> file.isFile && file.name.endsWith(IMG_EXT) }
            ?: return
        if (files.size <= maxDiskEntries) return
        val toRemove = files.sortedBy { it.lastModified() }.take(files.size - maxDiskEntries)
        toRemove.forEach { fileDeleter(it) }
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
        private const val CACHE_SUBDIR = "oembed_artwork_cache"
        private const val IMG_EXT = ".img"
        const val DEFAULT_TTL_MS: Long = 30L * 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_MEMORY_ENTRIES: Int = 80
        const val DEFAULT_MAX_DISK_ENTRIES: Int = 200
    }
}
