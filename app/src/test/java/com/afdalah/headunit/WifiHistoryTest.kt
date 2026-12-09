package com.afdalah.headunit

import com.afdalah.headunit.system.WifiHistory
import org.junit.Assert.assertEquals
import org.junit.Test

class WifiHistoryTest {
    @Test fun mostMinutesComesFirst() {
        var l = WifiHistory.add(emptyList(), "Home", minutes = 0, joins = 1, now = 1)
        l = WifiHistory.add(l, "Phone hotspot", minutes = 0, joins = 1, now = 2)
        repeat(30) { l = WifiHistory.add(l, "Home", minutes = 1, joins = 0, now = 3) }
        repeat(5) { l = WifiHistory.add(l, "Phone hotspot", minutes = 1, joins = 0, now = 4) }
        assertEquals(listOf("Home", "Phone hotspot"), l.map { it.ssid })
        assertEquals(30, l.first().minutes)
    }

    @Test fun joinsBreakTies() {
        var l = WifiHistory.add(emptyList(), "A", minutes = 0, joins = 1, now = 5)
        l = WifiHistory.add(l, "B", minutes = 0, joins = 1, now = 1)
        l = WifiHistory.add(l, "B", minutes = 0, joins = 1, now = 2)
        assertEquals("B", l.first().ssid)
        assertEquals(2, l.first().joins)
    }
}
