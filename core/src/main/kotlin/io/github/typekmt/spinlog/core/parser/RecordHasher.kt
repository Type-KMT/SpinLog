package io.github.typekmt.spinlog.core.parser

import io.github.typekmt.spinlog.core.model.MediaType
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Unambiguous, length-prefixed, typed SHA-256 record fingerprint generator.
 *
 * Design guarantees:
 * - Uses normalized UTC epoch milliseconds (`playedAtEpochMs`) so equivalent ISO-8601 representations
 *   (e.g. `Z`, `.000Z`, `+09:00`) hash identically.
 * - Aligns `mediaType` (`TRACK`, `VIDEO_TRACK`, `PODCAST`, `AUDIOBOOK`, `UNKNOWN`) directly with
 *   parser classification and analytics filtering so deduplication never merges distinct media types.
 * - Prioritizes valid Spotify URI as the media identifier (`id:U:...`) so re-imports with updated
 *   or missing track/artist/album metadata do not create duplicate rows.
 * - Falls back to length-prefixed, typed metadata (`id:M;cr:...;ti:...;al:...`) ONLY when no valid
 *   URI exists, strictly distinguishing `null` (`N`) from `""` (`S:0:`) and preventing delimiter
 *   collisions (`|`, `:`, `;`, control chars).
 * - Never accepts or hashes `ip_addr` or user identifiers.
 */
object RecordHasher {

    private const val SCHEMA_VERSION = "v3"
    private const val HEX_CHARS = "0123456789abcdef"

    fun computeHash(
        playedAtEpochMs: Long,
        msPlayed: Long,
        mediaType: MediaType,
        primaryUri: String?,
        creator: String?,
        title: String?,
        album: String?,
        platformRaw: String?
    ): String {
        val normalizedUri = primaryUri?.trim()?.takeIf { it.isNotEmpty() }
        val mediaTypeTag = mediaType.name

        val payload = buildString(192) {
            append(SCHEMA_VERSION).append(';')
            append("ts:L:").append(playedAtEpochMs).append(';')
            append("ms:L:").append(msPlayed).append(';')
            append("mt:S:").append(mediaTypeTag.length).append(':').append(mediaTypeTag).append(';')
            if (normalizedUri != null) {
                append("id:U:").append(normalizedUri.length).append(':').append(normalizedUri).append(';')
            } else {
                append("id:M;")
                appendNullableField("cr", creator)
                appendNullableField("ti", title)
                appendNullableField("al", album)
            }
            appendNullableField("pl", platformRaw)
        }

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(StandardCharsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            hex.append(HEX_CHARS[v ushr 4])
            hex.append(HEX_CHARS[v and 0x0F])
        }
        return hex.toString()
    }

    private fun StringBuilder.appendNullableField(tag: String, value: String?) {
        append(tag).append(':')
        if (value == null) {
            append("N;")
        } else {
            append("S:").append(value.length).append(':').append(value).append(';')
        }
    }
}
