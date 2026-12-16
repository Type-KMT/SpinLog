package io.github.typekmt.spinlog.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ListeningReadoutTest {
    @Test fun zeroLengthPlayIsNotAnEmptyHour() {
        assertEquals("0時台　0回 ・ 0秒", hourReading(0, 0, 0L))
        assertEquals("0時台　1回 ・ 0秒", hourReading(0, 1, 0L))
    }

    @Test fun aSubSecondPlayIsNotZero() {
        assertNotEquals(hourReading(23, 1, 0L), hourReading(23, 1, 999L))
        assertEquals("23時台　2回 ・ 1秒", hourReading(23, 2, 1_000L))
    }
}
