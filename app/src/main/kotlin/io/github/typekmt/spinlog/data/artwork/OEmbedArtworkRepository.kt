package io.github.typekmt.spinlog.data.artwork

import io.github.typekmt.spinlog.core.model.PrivacySettings
import io.github.typekmt.spinlog.core.model.SpotifyLinks
import io.github.typekmt.spinlog.core.model.SpotifyOEmbedParser
import kotlinx.coroutines.Dispatchers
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

interface OEmbedNetworkClient {
    suspend fun fetchOEmbedJson(oEmbedUrl: String): String?
    suspend fun fetchImageBytes(imageUrl: String): ByteArray?
}

/**
 * Strict HTTPS-only network client for Spotify oEmbed metadata and thumbnail images.
 * Enforces host allowlists, disables redirects, and caps response sizes to prevent abuse.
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

    private fun fetchBytes(urlString: String, maxBytes: Int): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(urlString).openConnection() as? HttpURLConnection) ?: return null
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("Accept", "application/json, image/*")
            connection.setRequestProperty("User-Agent", "SpinLog-Android/0.3")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.use { input ->
                readBoundedBytes(input, maxBytes)
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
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
        const val MAX_IMAGE_BYTES: Int = 2 * 1024 * 1024
    }
}

sealed interface ArtworkLoadResult {
    data class Ready(val bytes: ByteArray, val fromCache: Boolean) : ArtworkLoadResult {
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
 * Guarantees zero external network requests unless both:
 * - `settings.offlineOnlyMode == false`, AND
 * - `settings.oEmbedArtworkOptIn == true`.
 */
class OEmbedArtworkRepository(
    baseCacheDir: File,
    private val networkClient: OEmbedNetworkClient = HttpsOEmbedNetworkClient(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxMemoryEntries: Int = DEFAULT_MAX_MEMORY_ENTRIES,
    private val maxDiskEntries: Int = DEFAULT_MAX_DISK_ENTRIES
) {
    private val cacheDir = File(baseCacheDir, CACHE_SUBDIR)
    private val mutex = Mutex()
    private val memoryCache = object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > maxMemoryEntries
    }

    suspend fun loadArtworkOnDemand(
        spotifyUri: String?,
        settings: PrivacySettings
    ): ArtworkLoadResult = withContext(Dispatchers.IO) {
        val deepLink = SpotifyLinks.parse(spotifyUri) ?: return@withContext ArtworkLoadResult.Unavailable
        if (!settings.oEmbedArtworkOptIn) {
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

        val cacheKey = sha256Hex(deepLink.spotifyUri)

        // 1. Check in-memory and on-disk caches first (zero network)
        mutex.withLock {
            memoryCache[cacheKey]?.let { cached ->
                return@withContext ArtworkLoadResult.Ready(cached, fromCache = true)
            }
            readValidDiskCache(cacheKey)?.let { diskBytes ->
                memoryCache[cacheKey] = diskBytes
                return@withContext ArtworkLoadResult.Ready(diskBytes, fromCache = true)
            }
        }

        // 2. Enforce offline-only & opt-in contract strictly before any network call
        if (!settings.canFetchExternalArtwork) {
            return@withContext ArtworkLoadResult.BlockedByPrivacy
        }

        // 3. Fetch public oEmbed JSON and validated thumbnail image bytes
        val oEmbedJson = networkClient.fetchOEmbedJson(deepLink.oEmbedRequestUrl)
            ?: return@withContext ArtworkLoadResult.Failed
        val metadata = SpotifyOEmbedParser.parse(oEmbedJson)
            ?: return@withContext ArtworkLoadResult.Failed
        val thumbnailUrl = metadata.thumbnailUrl
            ?: return@withContext ArtworkLoadResult.Unavailable
        val imageBytes = networkClient.fetchImageBytes(thumbnailUrl)
            ?: return@withContext ArtworkLoadResult.Failed
        if (imageBytes.isEmpty()) {
            return@withContext ArtworkLoadResult.Failed
        }

        // 4. Store in memory & disk cache atomically
        mutex.withLock {
            memoryCache[cacheKey] = imageBytes
            writeDiskCache(cacheKey, imageBytes)
            pruneDiskCacheLocked()
        }

        ArtworkLoadResult.Ready(imageBytes, fromCache = false)
    }

    suspend fun getCachedEntryCount(): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!cacheDir.exists()) return@withLock 0
            cacheDir.listFiles { file -> file.isFile && file.name.endsWith(IMG_EXT) }?.size ?: 0
        }
    }

    suspend fun clearCache(): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            memoryCache.clear()
            if (!cacheDir.exists()) return@withLock 0
            var deleted = 0
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.delete()) {
                    if (file.name.endsWith(IMG_EXT)) deleted++
                }
            }
            deleted
        }
    }

    private fun readValidDiskCache(cacheKey: String): ByteArray? {
        val file = File(cacheDir, "$cacheKey$IMG_EXT")
        if (!file.isFile) return null
        val ageMs = clockMs() - file.lastModified()
        if (ageMs < 0L || ageMs > ttlMs) {
            file.delete()
            return null
        }
        return try {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) null else bytes
        } catch (_: Exception) {
            null
        }
    }

    private fun writeDiskCache(cacheKey: String, bytes: ByteArray) {
        try {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val target = File(cacheDir, "$cacheKey$IMG_EXT")
            val temp = File(cacheDir, "$cacheKey.tmp")
            temp.writeBytes(bytes)
            temp.setLastModified(clockMs())
            if (!temp.renameTo(target)) {
                target.writeBytes(bytes)
                target.setLastModified(clockMs())
                temp.delete()
            }
        } catch (_: Exception) {
            // Disk cache write failure is non-fatal; memory cache still serves this session
        }
    }

    private fun pruneDiskCacheLocked() {
        val files = cacheDir.listFiles { file -> file.isFile && file.name.endsWith(IMG_EXT) }
            ?: return
        if (files.size <= maxDiskEntries) return
        val toRemove = files.sortedBy { it.lastModified() }.take(files.size - maxDiskEntries)
        toRemove.forEach { it.delete() }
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
