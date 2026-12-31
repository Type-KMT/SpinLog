package io.github.typekmt.spinlog.ui.alias

import io.github.typekmt.spinlog.core.alias.AliasEntry
import io.github.typekmt.spinlog.core.alias.AliasField
import io.github.typekmt.spinlog.ui.alias.AliasPickerTicket.Kind.*
import org.junit.Assert.*
import org.junit.Test

class AliasPickerTicketTest {
    private val old = AliasEntry("a".repeat(64), AliasField.TRACK, "架空")

    @Test fun exportUsesApprovedSnapshotOnceAndIgnoresWrongCallback() {
        val ticket = AliasPickerTicket()
        val editable = mutableListOf(old)
        assertTrue(ticket.arm(EXPORT, editable))
        editable[0] = old.copy(value = "後から変更")
        assertFalse(ticket.arm(IMPORT))
        assertNull(ticket.take(IMPORT))
        assertEquals(listOf(old), ticket.take(EXPORT)?.entries)
        assertNull(ticket.take(EXPORT))
    }

    @Test fun cancelAndProcessRestartDoNotAuthorizeWrites() {
        val ticket = AliasPickerTicket()
        assertNull(AliasPickerTicket().take(EXPORT))
        assertFalse(ticket.arm(EXPORT))
        assertTrue(ticket.arm(EXPORT, listOf(old)))
        ticket.cancel()
        assertNull(ticket.take(EXPORT))
        assertTrue(ticket.arm(IMPORT))
        assertNotNull(ticket.take(IMPORT))
        assertNull(ticket.take(IMPORT))
    }
}
