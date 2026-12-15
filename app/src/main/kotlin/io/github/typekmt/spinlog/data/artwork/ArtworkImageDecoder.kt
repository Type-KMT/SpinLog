package io.github.typekmt.spinlog.data.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ImageBounds(
    val width: Int,
    val height: Int
)

interface ArtworkImageDecoder {
    suspend fun decodeSafely(
        bytes: ByteArray,
        targetMaxPx: Int = SafeArtworkImageDecoder.DEFAULT_TARGET_MAX_PX
    ): Bitmap?
}

/**
 * Memory-safe, two-pass artwork decoder with strict image header dimension & total pixel limits.
 * Prevents decompression bombs before pixel allocation and performs decoding off the main thread.
 */
object SafeArtworkImageDecoder : ArtworkImageDecoder {

    const val MAX_COMPRESSED_BYTES: Int = 2 * 1024 * 1024
    const val MAX_IMAGE_WIDTH: Int = 4096
    const val MAX_IMAGE_HEIGHT: Int = 4096
    const val MAX_TOTAL_PIXELS: Long = 4096L * 4096L
    const val DEFAULT_TARGET_MAX_PX: Int = 512

    override suspend fun decodeSafely(bytes: ByteArray, targetMaxPx: Int): Bitmap? =
        withContext(Dispatchers.Default) {
            decodeSafelySync(bytes, targetMaxPx)
        }

    fun decodeSafelySync(
        bytes: ByteArray,
        targetMaxPx: Int = DEFAULT_TARGET_MAX_PX
    ): Bitmap? {
        if (bytes.isEmpty() || bytes.size > MAX_COMPRESSED_BYTES) return null

        // 1. Parse raw container header dimensions before allocating any bitmap memory
        val headerBounds = inspectImageHeaderBounds(bytes) ?: return null
        if (!isWithinSafeBounds(headerBounds.width, headerBounds.height)) return null

        // 2. Confirm bounds with BitmapFactory inJustDecodeBounds pass
        val boundsOpts = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        } catch (_: Throwable) {
            return null
        }

        val effectiveWidth = if (boundsOpts.outWidth > 0) boundsOpts.outWidth else headerBounds.width
        val effectiveHeight = if (boundsOpts.outHeight > 0) boundsOpts.outHeight else headerBounds.height
        if (!isWithinSafeBounds(effectiveWidth, effectiveHeight)) return null

        // 3. Downsampled decode sized for display target
        val safeTarget = targetMaxPx.coerceIn(64, MAX_IMAGE_WIDTH)
        val sampleSize = calculateInSampleSize(effectiveWidth, effectiveHeight, safeTarget)
        val decodeOpts = BitmapFactory.Options().apply {
            inJustDecodeBounds = false
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
            if (bitmap.width <= 0 || bitmap.height <= 0 || !isWithinSafeBounds(bitmap.width, bitmap.height)) {
                bitmap.recycle()
                null
            } else {
                bitmap
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun isWithinSafeBounds(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        if (width > MAX_IMAGE_WIDTH || height > MAX_IMAGE_HEIGHT) return false
        val totalPixels = width.toLong() * height.toLong()
        return totalPixels in 1L..MAX_TOTAL_PIXELS
    }

    fun calculateInSampleSize(width: Int, height: Int, targetMaxPx: Int): Int {
        var sampleSize = 1
        while (width / (sampleSize * 2) >= targetMaxPx || height / (sampleSize * 2) >= targetMaxPx) {
            sampleSize *= 2
        }
        return sampleSize.coerceAtLeast(1)
    }

    /**
     * Pure-Kotlin container header bounds reader for PNG, JPEG, GIF, and WebP.
     * Returns null for unrecognized or truncated headers.
     */
    fun inspectImageHeaderBounds(bytes: ByteArray): ImageBounds? {
        return parsePngBounds(bytes)
            ?: parseGifBounds(bytes)
            ?: parseJpegBounds(bytes)
            ?: parseWebpBounds(bytes)
    }

    private fun parsePngBounds(bytes: ByteArray): ImageBounds? {
        if (bytes.size < 24) return null
        val pngSig = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        )
        for (i in pngSig.indices) {
            if (bytes[i] != pngSig[i]) return null
        }
        // Chunk type at offset 12..15 must be IHDR
        if (bytes[12] != 'I'.code.toByte() ||
            bytes[13] != 'H'.code.toByte() ||
            bytes[14] != 'D'.code.toByte() ||
            bytes[15] != 'R'.code.toByte()
        ) {
            return null
        }
        val width = readInt32BE(bytes, 16)
        val height = readInt32BE(bytes, 20)
        return if (width > 0 && height > 0) ImageBounds(width, height) else null
    }

    private fun parseGifBounds(bytes: ByteArray): ImageBounds? {
        if (bytes.size < 10) return null
        val header = String(bytes, 0, 6, Charsets.US_ASCII)
        if (header != "GIF87a" && header != "GIF89a") return null
        val width = readUInt16LE(bytes, 6)
        val height = readUInt16LE(bytes, 8)
        return if (width > 0 && height > 0) ImageBounds(width, height) else null
    }

    private fun parseJpegBounds(bytes: ByteArray): ImageBounds? {
        if (bytes.size < 4) return null
        if ((bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) return null
        var offset = 2
        while (offset + 3 < bytes.size) {
            while (offset < bytes.size && (bytes[offset].toInt() and 0xFF) != 0xFF) {
                offset++
            }
            while (offset < bytes.size && (bytes[offset].toInt() and 0xFF) == 0xFF) {
                offset++
            }
            if (offset >= bytes.size) return null
            val marker = bytes[offset].toInt() and 0xFF
            offset++
            // Standalone markers without length
            if (marker == 0xD9 || marker == 0xDA) return null
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (offset + 1 >= bytes.size) return null
            val segLen = readUInt16BE(bytes, offset)
            if (segLen < 2 || offset + segLen > bytes.size) return null
            val isSof = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isSof) {
                if (segLen < 7 || offset + 7 > bytes.size) return null
                val height = readUInt16BE(bytes, offset + 3)
                val width = readUInt16BE(bytes, offset + 5)
                return if (width > 0 && height > 0) ImageBounds(width, height) else null
            }
            offset += segLen
        }
        return null
    }

    private fun parseWebpBounds(bytes: ByteArray): ImageBounds? {
        if (bytes.size < 30) return null
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val webp = String(bytes, 8, 4, Charsets.US_ASCII)
        if (riff != "RIFF" || webp != "WEBP") return null
        val chunk = String(bytes, 12, 4, Charsets.US_ASCII)
        return when (chunk) {
            "VP8X" -> {
                val width = 1 + readUInt24LE(bytes, 24)
                val height = 1 + readUInt24LE(bytes, 27)
                if (width > 0 && height > 0) ImageBounds(width, height) else null
            }
            "VP8 " -> {
                if (bytes.size < 30) return null
                val width = readUInt16LE(bytes, 26) and 0x3FFF
                val height = readUInt16LE(bytes, 28) and 0x3FFF
                if (width > 0 && height > 0) ImageBounds(width, height) else null
            }
            "VP8L" -> {
                if (bytes.size < 25) return null
                val b0 = bytes[21].toInt() and 0xFF
                val b1 = bytes[22].toInt() and 0xFF
                val b2 = bytes[23].toInt() and 0xFF
                val b3 = bytes[24].toInt() and 0xFF
                val width = 1 + (b0 or ((b1 and 0x3F) shl 8))
                val height = 1 + (((b1 and 0xC0) shr 6) or (b2 shl 2) or ((b3 and 0x0F) shl 10))
                if (width > 0 && height > 0) ImageBounds(width, height) else null
            }
            else -> null
        }
    }

    private fun readInt32BE(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun readUInt16BE(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }

    private fun readUInt16LE(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun readUInt24LE(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16)
    }
}
