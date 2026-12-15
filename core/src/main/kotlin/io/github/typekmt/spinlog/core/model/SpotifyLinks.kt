package io.github.typekmt.spinlog.core.model

import com.google.gson.JsonParser
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class SpotifyEntityType(val pathSegment: String) {
    TRACK("track"),
    EPISODE("episode"),
    ALBUM("album"),
    ARTIST("artist"),
    SHOW("show");

    companion object {
        fun fromUriSegment(segment: String): SpotifyEntityType? =
            entries.firstOrNull { it.pathSegment == segment }
    }
}

/**
 * Validated Spotify deep link and oEmbed request URL derived strictly from a catalog Spotify URI.
 * Never embeds user identifiers, timestamps, play counts, or free-text metadata.
 */
data class SpotifyDeepLink(
    val entityType: SpotifyEntityType,
    val id: String,
    val spotifyUri: String,
    val webUrl: String,
    val oEmbedRequestUrl: String
)

object SpotifyLinks {
    private val SPOTIFY_URI_REGEX =
        Regex("^spotify:(track|episode|album|artist|show):([A-Za-z0-9]{1,64})$")

    fun parse(rawUri: String?): SpotifyDeepLink? {
        val trimmed = rawUri?.trim() ?: return null
        val match = SPOTIFY_URI_REGEX.matchEntire(trimmed) ?: return null
        val type = SpotifyEntityType.fromUriSegment(match.groupValues[1]) ?: return null
        val id = match.groupValues[2]
        val canonicalUri = "spotify:${type.pathSegment}:$id"
        val webUrl = "https://open.spotify.com/${type.pathSegment}/$id"
        val encodedWebUrl = URLEncoder.encode(webUrl, StandardCharsets.UTF_8.name())
        val oEmbedUrl = "https://open.spotify.com/oembed?url=$encodedWebUrl"
        return SpotifyDeepLink(
            entityType = type,
            id = id,
            spotifyUri = canonicalUri,
            webUrl = webUrl,
            oEmbedRequestUrl = oEmbedUrl
        )
    }

    fun isValidSpotifyUri(rawUri: String?): Boolean = parse(rawUri) != null
}

data class OEmbedMetadata(
    val title: String?,
    val thumbnailUrl: String?,
    val authorName: String?,
    val providerName: String?
)

/**
 * Strict parser and URL host allowlist validator for Spotify oEmbed responses.
 */
object SpotifyOEmbedParser {
    private val ALLOWED_THUMBNAIL_EXACT_HOSTS = setOf(
        "i.scdn.co",
        "mosaic.scdn.co",
        "image-cdn-ak.spotifycdn.com",
        "image-cdn-fa.spotifycdn.com"
    )

    fun isAllowedOEmbedUrl(rawUrl: String?): Boolean {
        val uri = parseSafeHttpsUri(rawUrl) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return host == "open.spotify.com" && uri.path == "/oembed"
    }

    fun isAllowedThumbnailUrl(rawUrl: String?): Boolean {
        val uri = parseSafeHttpsUri(rawUrl) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (host in ALLOWED_THUMBNAIL_EXACT_HOSTS) return true
        return host.endsWith(".scdn.co") || host.endsWith(".spotifycdn.com")
    }

    fun parse(json: String): OEmbedMetadata? {
        if (json.isBlank()) return null
        return try {
            val root = JsonParser.parseString(json)
            if (!root.isJsonObject) return null
            val obj = root.asJsonObject
            val title = readOptionalString(obj, "title")
            val rawThumb = readOptionalString(obj, "thumbnail_url")
            val validatedThumb = rawThumb?.takeIf { isAllowedThumbnailUrl(it) }
            val authorName = readOptionalString(obj, "author_name")
            val providerName = readOptionalString(obj, "provider_name")
            if (validatedThumb == null && title == null) {
                null
            } else {
                OEmbedMetadata(
                    title = title,
                    thumbnailUrl = validatedThumb,
                    authorName = authorName,
                    providerName = providerName
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readOptionalString(obj: com.google.gson.JsonObject, key: String): String? {
        val elem = obj.get(key) ?: return null
        if (elem.isJsonNull || !elem.isJsonPrimitive || !elem.asJsonPrimitive.isString) return null
        return elem.asString.trim().takeIf { it.isNotEmpty() }
    }

    private fun parseSafeHttpsUri(rawUrl: String?): URI? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            val uri = URI(trimmed)
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            if (uri.userInfo != null) return null
            if (uri.port != -1 && uri.port != 443) return null
            if (uri.host.isNullOrBlank()) return null
            uri
        } catch (_: Exception) {
            null
        }
    }
}
