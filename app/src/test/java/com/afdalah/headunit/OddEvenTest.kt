package com.afdalah.headunit

import com.afdalah.headunit.data.DEFAULT_ODD_EVEN_ROADS
import com.afdalah.headunit.data.OddEvenConfig
import com.afdalah.headunit.nav.LatLng
import com.afdalah.headunit.nav.Maneuver
import com.afdalah.headunit.nav.OddEven
import com.afdalah.headunit.nav.Route
import com.afdalah.headunit.nav.ValhallaClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class OddEvenTest {
    private val cfg = OddEvenConfig()
    private val odd = "B 1235 XYZ"
    private val even = "B 1234 XYZ"

    @Test fun plateDigit() {
        assertEquals(4, OddEven.lastDigit(even))
        assertEquals(7, OddEven.lastDigit("b7 abc"))
        assertNull(OddEven.lastDigit(""))
    }

    @Test fun restrictionByDateHourAndDay() {
        // Thu 10 Dec 2026 (even date), 07:30.
        val t = LocalDateTime.of(2026, 12, 10, 7, 30)
        assertTrue(OddEven.restrictedAt(t, odd, cfg))
        assertFalse(OddEven.restrictedAt(t, even, cfg))
        assertFalse(OddEven.restrictedAt(t, "", cfg))
        assertFalse(OddEven.restrictedAt(t.withHour(10).withMinute(0), odd, cfg)) // window ends at 10:00
        assertTrue(OddEven.restrictedAt(t.withHour(20).withMinute(59), odd, cfg))
        assertFalse(OddEven.restrictedAt(t.withHour(12), odd, cfg))
        assertFalse(OddEven.restrictedAt(LocalDateTime.of(2026, 12, 12, 7, 30), "B 1 A", cfg)) // Saturday
        assertFalse(OddEven.restrictedAt(t, odd, cfg.copy(holidays = listOf("2026-12-10"))))
    }

    @Test fun tripThatRunsIntoTheWindow() {
        val t = LocalDateTime.of(2026, 12, 10, 15, 40)
        assertFalse(OddEven.restrictedDuring(t, 600.0, odd, cfg))
        assertTrue(OddEven.restrictedDuring(t, 1800.0, odd, cfg))
    }

    @Test fun roadNames() {
        val r = DEFAULT_ODD_EVEN_ROADS
        assertTrue(OddEven.isListed("Jalan Jenderal Sudirman", r))
        assertTrue(OddEven.isListed("Jalan Letjen S. Parman", r))
        assertTrue(OddEven.isListed("Jalan Letjen M.T. Haryono", r))
        assertTrue(OddEven.isListed("Jalan H.R. Rasuna Said", r))
        assertFalse(OddEven.isListed("Jalan Tol Gatot Subroto", r))
        assertFalse(OddEven.isListed("Jalan Kyai Haji Mas Mansyur", r))
        assertFalse(OddEven.isListed("Jalan Sudirmanto", r))
    }

    @Test fun violationsSkipTollAndEnds() {
        // 3 km straight south through Jakarta: 1 km side street, 1 km Sudirman, 1 km toll named Sudirman.
        val pts = (0..30).map { LatLng(-6.19 - it * 0.0009, 106.82) }
        val route = Route(pts, listOf(
            Maneuver(1, "a", null, null, 0, 10, listOf("Jalan Kecil")),
            Maneuver(1, "b", null, null, 10, 20, listOf("Jalan Jenderal Sudirman")),
            Maneuver(1, "c", null, null, 20, 30, listOf("Jalan Jenderal Sudirman"), toll = true),
        ), 600.0)
        val bad = OddEven.violations(route, DEFAULT_ODD_EVEN_ROADS)
        assertTrue(bad.size in 3..5)
        assertTrue(bad.all { it.lat < -6.199 && it.lat > -6.208 })
    }

    @Test fun tollSetting() {
        assertEquals(1.0, ValhallaClient.useTolls("prefer"), 0.0)
        assertEquals(0.0, ValhallaClient.useTolls("Avoid"), 0.0)
        assertEquals(0.5, ValhallaClient.useTolls("auto"), 0.0)
    }
}
