package io.github.typekmt.spinlog.core.parser

import java.io.FilterInputStream
import java.io.InputStream

/**
 * Pure-JDK, O(1)-memory streaming observer that retains the final 65,557 bytes of a ZIP stream
 * (maximum size of an End of Central Directory record + 65,535-byte comment) without writing
 * any temporary files to disk.
 *
 * After `ZipInputStream` finishes reading entries and the remaining stream is drained to true EOF,
 * [verifyCentralDirectoryAndEocd] validates that:
 * 1. A well-formed End of Central Directory (EOCD, `PK\x05\x06`) record terminates at exact EOF.
 * 2. The Central Directory bounds (`cdOffset + cdSize == eocdOffset`) and header signature
 *    (`PK\x01\x02` when inside the tail window) are intact.
 * 3. The Central Directory total entry count matches the exact number of local entries read by
 *    `ZipInputStream`, catching archives truncated right after a complete entry.
 */
internal class ZipIntegrityObserverInputStream(
    delegate: InputStream
) : FilterInputStream(delegate) {

    private val ring = ByteArray(MAX_EOCD_WINDOW)
    private var ringPos = 0
    var totalBytesRead: Long = 0L
        private set

    override fun read(): Int {
        val b = super.read()
        if (b != -1) {
            ring[ringPos] = b.toByte()
            ringPos = (ringPos + 1) % ring.size
            totalBytesRead++
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            recordBytes(b, off, n)
        }
        return n
    }

    private fun recordBytes(src: ByteArray, off: Int, len: Int) {
        totalBytesRead += len
        if (len >= ring.size) {
            System.arraycopy(src, off + (len - ring.size), ring, 0, ring.size)
            ringPos = 0
            return
        }
        val firstChunk = minOf(len, ring.size - ringPos)
        System.arraycopy(src, off, ring, ringPos, firstChunk)
        val remaining = len - firstChunk
        if (remaining > 0) {
            System.arraycopy(src, off + firstChunk, ring, 0, remaining)
            ringPos = remaining
        } else {
            ringPos = (ringPos + firstChunk) % ring.size
        }
    }

    fun snapshotTail(): ByteArray {
        val size = minOf(totalBytesRead, ring.size.toLong()).toInt()
        val out = ByteArray(size)
        if (totalBytesRead <= ring.size) {
            System.arraycopy(ring, 0, out, 0, size)
        } else {
            val tailLen = ring.size - ringPos
            System.arraycopy(ring, ringPos, out, 0, tailLen)
            System.arraycopy(ring, 0, out, tailLen, ringPos)
        }
        return out
    }

    fun verifyCentralDirectoryAndEocd(localEntryCount: Int) {
        if (totalBytesRead < MIN_EOCD_SIZE) {
            throw ImportException(ImportErrorCode.CORRUPTED_ZIP)
        }
        val tail = snapshotTail()
        val tailStartOffset = totalBytesRead - tail.size

        // Locate EOCD signature (PK\x05\x06) whose comment length reaches exact EOF
        var eocdTailPos = -1
        for (pos in (tail.size - MIN_EOCD_SIZE) downTo 0) {
            if (tail[pos] == 0x50.toByte() &&
                tail[pos + 1] == 0x4B.toByte() &&
                tail[pos + 2] == 0x05.toByte() &&
                tail[pos + 3] == 0x06.toByte()
            ) {
                val commentLen = readUInt16LE(tail, pos + 20)
                if (pos + MIN_EOCD_SIZE + commentLen == tail.size) {
                    eocdTailPos = pos
                    break
                }
            }
        }
        if (eocdTailPos < 0) {
            throw ImportException(ImportErrorCode.CORRUPTED_ZIP)
        }

        val eocdOffset = tailStartOffset + eocdTailPos
        val diskNumber = readUInt16LE(tail, eocdTailPos + 4)
        val cdStartDisk = readUInt16LE(tail, eocdTailPos + 6)
        val entriesOnDisk = readUInt16LE(tail, eocdTailPos + 8)
        val totalEntries = readUInt16LE(tail, eocdTailPos + 10)
        val cdSize = readUInt32LE(tail, eocdTailPos + 12)
        val cdOffset = readUInt32LE(tail, eocdTailPos + 16)

        val isZip64 = diskNumber == 0xFFFF ||
            cdStartDisk == 0xFFFF ||
            entriesOnDisk == 0xFFFF ||
            totalEntries == 0xFFFF ||
            cdSize == 0xFFFFFFFFL ||
            cdOffset == 0xFFFFFFFFL

        if (isZip64) {
            // Require ZIP64 End of Central Directory Locator (PK\x06\x07) immediately before EOCD
            val locatorPos = eocdTailPos - ZIP64_LOCATOR_SIZE
            if (locatorPos < 0 ||
                tail[locatorPos] != 0x50.toByte() ||
                tail[locatorPos + 1] != 0x4B.toByte() ||
                tail[locatorPos + 2] != 0x06.toByte() ||
                tail[locatorPos + 3] != 0x07.toByte()
            ) {
                throw ImportException(ImportErrorCode.CORRUPTED_ZIP)
            }
            return
        }

        // Standard ZIP structural checks
        if (diskNumber != 0 || cdStartDisk != 0) {
            throw ImportException(ImportErrorCode.CORRUPTED_ZIP)
        }
        if (entriesOnDisk != totalEntries || totalEntries != localEntryCount) {
            throw ImportException(ImportErrorCode.CORRUPTED_ZIP)
        }
        if (localEntryCount > 0 && cdSize <= 0L) {
            throw ImportException(ImportErrorCode.CORRUPTED_ZIP)
        }
        if (cdOffset + cdSize != eocdOffset) {
            throw ImportException(ImportErrorCode.CORRUPTED_ZIP)
        }

        // If Central Directory start falls within our tail window, verify PK\x01\x02 signature
        if (localEntryCount > 0 && cdOffset >= tailStartOffset) {
            val cdTailPos = (cdOffset - tailStartOffset).toInt()
            if (cdTailPos + 4 > tail.size ||
                tail[cdTailPos] != 0x50.toByte() ||
                tail[cdTailPos + 1] != 0x4B.toByte() ||
                tail[cdTailPos + 2] != 0x01.toByte() ||
                tail[cdTailPos + 3] != 0x02.toByte()
            ) {
                throw ImportException(ImportErrorCode.CORRUPTED_ZIP)
            }
        }
    }

    private fun readUInt16LE(buf: ByteArray, offset: Int): Int {
        return (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun readUInt32LE(buf: ByteArray, offset: Int): Long {
        return (buf[offset].toLong() and 0xFFL) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 24)
    }

    companion object {
        private const val MIN_EOCD_SIZE = 22
        private const val MAX_ZIP_COMMENT = 65_535
        private const val MAX_EOCD_WINDOW = MIN_EOCD_SIZE + MAX_ZIP_COMMENT
        private const val ZIP64_LOCATOR_SIZE = 20
    }
}
