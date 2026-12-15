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
 * - Distinguishes `null` (`N`) from empty string `""` (`S:0:`) and prefixes every string with its
 *   UTF-16 length so delimiter characters (`|`, `:`, `;`, control chars) cannot cause collisions.
 * - Derives media category solely from JSON content (`MUSIC` / `PODCAST` / `AUDIOBOOK` / `UNKNOWN`)
 *   rather than archive filenames so renamed files do not create false duplicates.
 * - Never accepts or hashes `ip_addr` or user identifiers.
 */
object RecordHasher {

    private const val SCHEMA_VERSION = "v2"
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
        val contentCategory = when (mediaType) {
            MediaType.TRACK, MediaType.VIDEO_TRACK -> "MUSIC"
            MediaType.PODCAST -> "PODCAST"
            MediaType.AUDIOBOOK -> "AUDIOBOOK"
            MediaType.UNKNOWN -> "UNKNOWN"
        }

        val payload = buildString(192) {
            append(SCHEMA_VERSION).append(';')
            append("ts:L:").append(playedAtEpochMs).append(';')
            append("ms:L:").append(msPlayed).append(';')
            append("mc:S:").append(contentCategory.length).append(':').append(contentCategory).append(';')
            appendNullableField("uri", primaryUri)
            appendNullableField("cr", creator)
            appendNullableField("ti", title)
            appendNullableField("al", album)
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
