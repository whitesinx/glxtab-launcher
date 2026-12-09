package com.afdalah.headunit

import com.afdalah.headunit.system.ConnectionHistory
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionHistoryTest {
    @Test fun mostMinutesComesFirst() {
        var l = ConnectionHistory.add(emptyList(), "Home", minutes = 0, joins = 1, now = 1)
        l = ConnectionHistory.add(l, "Phone hotspot", minutes = 0, joins = 1, now = 2)
        repeat(30) { l = ConnectionHistory.add(l, "Home", minutes = 1, joins = 0, now = 3) }
        repeat(5) { l = ConnectionHistory.add(l, "Phone hotspot", minutes = 1, joins = 0, now = 4) }
        assertEquals(listOf("Home", "Phone hotspot"), l.map { it.ssid })
        assertEquals(30, l.first().minutes)
    }

    @Test fun joinsBreakTies() {
        var l = ConnectionHistory.add(emptyList(), "A", minutes = 0, joins = 1, now = 5)
        l = ConnectionHistory.add(l, "B", minutes = 0, joins = 1, now = 1)
        l = ConnectionHistory.add(l, "B", minutes = 0, joins = 1, now = 2)
        assertEquals("B", l.first().ssid)
        assertEquals(2, l.first().joins)
    }
}
