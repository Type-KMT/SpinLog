package io.github.typekmt.spinlog.core.parser

import io.github.typekmt.spinlog.core.model.MediaType
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object RecordHasher {
    fun computeHash(
        tsRaw: String,
        msPlayed: Long,
        mediaType: MediaType,
        primaryUri: String?,
        fallbackCreator: String?,
        fallbackTitle: String?,
        fallbackAlbum: String?,
        platformRaw: String,
        isVideoFile: Boolean
    ): String {
        val identity = primaryUri
            ?: "${fallbackCreator.orEmpty()}|${fallbackTitle.orEmpty()}|${fallbackAlbum.orEmpty()}"
        val payload = buildString(128) {
            append(if (isVideoFile) "V" else "A")
            append('\u001F')
            append(tsRaw)
            append('\u001F')
            append(msPlayed)
            append('\u001F')
            append(mediaType.name)
            append('\u001F')
            append(identity)
            append('\u001F')
            append(platformRaw)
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

    private const val HEX_CHARS = "0123456789abcdef"
}
