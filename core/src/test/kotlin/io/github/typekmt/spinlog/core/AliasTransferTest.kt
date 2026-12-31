package io.github.typekmt.spinlog.core

import io.github.typekmt.spinlog.core.alias.AliasEntry
import io.github.typekmt.spinlog.core.alias.AliasField
import io.github.typekmt.spinlog.core.alias.AliasTransfer
import org.junit.Assert.*
import org.junit.Test

class AliasTransferTest {
    private val token = "a".repeat(64)
    private val row = """["$token","ARTIST","合成"]"""
    private fun file(rows: String) = """["spinlog-aliases-v1",[$rows]]"""
    private fun invalid(data: ByteArray) {
        val error = assertThrows(IllegalArgumentException::class.java) { AliasTransfer.decode(data) }
        assertFalse(error.message.orEmpty().contains("合成"))
        assertNull(error.cause)
    }

    @Test fun validFileRoundTripsAllFieldsAndEmpty() {
        val entries = AliasField.entries.map { AliasEntry(token, it, "架空｜名😀 \"境界\"") }
        for (data in listOf(emptyList(), entries)) {
            assertEquals(data, AliasTransfer.decode(AliasTransfer.encode(data)))
        }
    }

    @Test fun rejectsUnknownVersionShapeExtraFieldsTypesAndTrailingData() {
        listOf(
            file(row).replace("-v1", "-v2"), file(row).replace("ARTIST", "未定義合成"),
            file(row).replace(token, "ab"), file(row).replace("\"合成\"", "12"),
            file(row).replace("\"合成\"", "null"), file(row).replace("合成\"", "合成\",42"),
            file(row) + "[]", file(row).dropLast(1), file("$row,"), file(row).replace("[", "/*no*/[")
        ).forEach { invalid(it.encodeToByteArray()) }
    }

    @Test fun unsafeTextAndBrokenEncodingAreRejected() {
        for (text in listOf("", " ", " 末尾", "改\\n行", "A\\u202EB", "\\uDFFF", "字".repeat(201))) {
            invalid(file(row).replace("合成", text).encodeToByteArray())
        }
        invalid(byteArrayOf(0xC3.toByte(), 0x28))
    }

    @Test fun rejectsDuplicateTargetAndFieldEvenWhenLabelsMatch() {
        invalid(file("$row,$row").encodeToByteArray())
        val entry = AliasEntry(token, AliasField.ARTIST, "重複")
        assertThrows(IllegalArgumentException::class.java) { AliasTransfer.encode(listOf(entry, entry)) }
    }

    @Test fun byteAndRowBoundsAreEnforcedBothWays() {
        invalid(ByteArray(AliasTransfer.MAX_BYTES + 1))
        val rows = (0 until AliasTransfer.MAX_ENTRIES).map {
            AliasEntry(it.toString(16).padStart(64, '0'), AliasField.TRACK, "字".repeat(200))
        }
        val full = AliasTransfer.encode(rows)
        assertEquals(rows, AliasTransfer.decode(full))
        assertThrows(IllegalArgumentException::class.java) { AliasTransfer.encode(rows + rows.first()) }
        invalid((full.decodeToString().dropLast(2) + ",$row]]").encodeToByteArray())
    }
}
