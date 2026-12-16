package io.github.typekmt.spinlog.core.alias

import io.github.typekmt.spinlog.core.model.AnalyticsKeyCodec
import io.github.typekmt.spinlog.core.model.MediaType
import io.github.typekmt.spinlog.core.model.NormalizedPlaybackRecord
import java.security.MessageDigest

enum class AliasField { ARTIST, TRACK, ALBUM }
enum class AliasDisplay { ORIGINAL, PREFERRED, BOTH }

/**
 * A presentation member, NOT an artist/album ID or an analytics key. An identical
 * reimport matches, but new recordings, editions, credits and different media do not.
 * Missing IDs + identical originals cannot distinguish two recordings.
 */
class AliasTarget private constructor(
    val media: MediaType,
    val trackUri: String?,
    val title: String?,
    val artist: String?,
    val album: String?,
    val token: String
) {
    fun original(field: AliasField): String? = when (field) {
        AliasField.ARTIST -> artist
        AliasField.TRACK -> title
        AliasField.ALBUM -> album
    }?.takeUnless { it.isBlank() }

    companion object {
        /** Build once per distinct member, off the UI thread. No raw identifying event data. */
        fun from(record: NormalizedPlaybackRecord): AliasTarget? {
            if (record.mediaType != MediaType.TRACK && record.mediaType != MediaType.VIDEO_TRACK) return null
            if (record.trackName.isNullOrBlank() && record.artistName.isNullOrBlank() &&
                record.albumName.isNullOrBlank()
            ) return null

            // Keep null distinct from the empty string, case and separators intact.
            val scope = listOf(
                record.mediaType.name, record.stableItemKey, record.spotifyTrackUri,
                record.trackName, record.artistName, record.albumName
            ).joinToString("", "spinlog-display-v1:") { AnalyticsKeyCodec.encodeField(it) }
            val encoded = try {
                scope.encodeToByteArray(throwOnInvalidSequence = true)
            } catch (_: java.nio.charset.CharacterCodingException) {
                return null
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
            val token = buildString(64) {
                for (byte in digest) {
                    val n = byte.toInt() and 255
                    append("0123456789abcdef"[n ushr 4])
                    append("0123456789abcdef"[n and 15])
                }
            }
            return AliasTarget(
                record.mediaType, record.spotifyTrackUri, record.trackName,
                record.artistName, record.albumName, token
            )
        }
    }
}

data class AliasEntry(val token: String, val field: AliasField, val value: String) {
    init {
        require(TOKEN.matches(token) && validAlias(value)) { "Invalid display name entry" }
    }

    companion object {
        private val TOKEN = Regex("[a-f0-9]{64}")
    }
}

/** Plain, single-line display text. Retain valid supplementary characters and emoji sequences. */
fun validAlias(value: String): Boolean {
    if (value.length !in 1..200 || value.isBlank() || value != value.trim()) return false
    if (value.any { it.isISOControl() || it in '\u2028'..'\u202E' || it in '\u2066'..'\u2069' }) return false
    return Charsets.UTF_8.newEncoder().canEncode(value)
}
