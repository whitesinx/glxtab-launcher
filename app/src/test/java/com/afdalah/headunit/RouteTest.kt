package com.afdalah.headunit

import com.afdalah.headunit.nav.Announcer
import com.afdalah.headunit.nav.LatLng
import com.afdalah.headunit.nav.Maneuver
import com.afdalah.headunit.nav.Route
import com.afdalah.headunit.nav.RouteTracker
import com.afdalah.headunit.nav.ValhallaClient
import com.afdalah.headunit.nav.decodePolyline6
import com.afdalah.headunit.nav.distanceM
import com.afdalah.headunit.nav.spokenDistance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToLong

class RouteTest {

    private fun encode6(points: List<LatLng>): String = buildString {
        var pLat = 0L
        var pLng = 0L
        for (p in points) {
            for ((v, prev) in listOf((p.lat * 1e6).roundToLong() to pLat, (p.lng * 1e6).roundToLong() to pLng)) {
                var d = v - prev
                d = if (d < 0) (d shl 1).inv() else d shl 1
                while (d >= 0x20) { append(((0x20 or (d and 0x1f).toInt()) + 63).toChar()); d = d shr 5 }
                append((d + 63).toInt().toChar())
            }
            pLat = (p.lat * 1e6).roundToLong(); pLng = (p.lng * 1e6).roundToLong()
        }
    }

    // A straight road due south from Monas, ~1.1 km, points every ~111 m; turn left at point 5.
    private val road = (0..10).map { LatLng(-6.1754 - it * 0.001, 106.8272) }
    private val route = Route(
        road,
        listOf(
            Maneuver(2, "Drive south.", null, "Drive south.", 0),
            Maneuver(15, "Turn left onto Jalan A.", "Turn left onto Jalan A.", "Turn left onto Jalan A.", 5),
            Maneuver(4, "You have arrived at your destination.", null, null, 10),
        ),
        timeS = 120.0,
    )

    @Test fun polylineRoundTrip() {
        val pts = listOf(LatLng(-6.175400, 106.827200), LatLng(-6.195012, 106.823044), LatLng(38.5, -120.2))
        val back = decodePolyline6(encode6(pts))
        assertEquals(pts.size, back.size)
        pts.zip(back).forEach { (a, b) -> assertTrue(abs(a.lat - b.lat) < 1e-6 && abs(a.lng - b.lng) < 1e-6) }
    }

    @Test fun distanceOfOneMilliDegreeLatitude() {
        assertEquals(111.2, distanceM(LatLng(0.0, 0.0), LatLng(0.001, 0.0)), 0.5)
    }

    @Test fun trackerFindsNextManeuverAndRemaining() {
        val t = RouteTracker(route)
        // Between points 2 and 3, 20 m east of the road.
        val p = t.update(LatLng(-6.1779, 106.82738))
        assertEquals(1, p.next)
        assertEquals(20.0, p.offRouteM, 2.0)
        assertEquals(2.5 * 111.2, p.toNextM, 3.0)
        assertEquals(7.5 * 111.2, p.remainingM, 5.0)
        assertEquals(120.0 * 0.75, p.remainingS, 1.0)
        assertFalse(p.arrived)
        // Snapped back onto the road (same longitude), heading due south.
        assertEquals(106.8272, p.snapped!!.lng, 1e-6)
        assertEquals(180f, p.roadBearing, 0.5f)
    }

    @Test fun trackerReportsArrivalAndLastStep() {
        val t = RouteTracker(route)
        t.update(road[8])
        val p = t.update(LatLng(-6.18535, 106.8272))
        assertEquals(2, p.next)
        assertTrue(p.arrived)
    }

    @Test fun announcerWarnsEarlyThenRemindsOnce() {
        val a = Announcer()
        val t = RouteTracker(route)
        // 50 km/h ≈ 13.9 m/s: early alert within ~350 m, reminder within ~100 m.
        assertNull(a.next(route, t.update(road[0]), 13.9)) // 556 m out: too early
        assertEquals("In 350 meters, turn left onto Jalan A.", a.next(route, t.update(road[2]), 13.9)) // ~334 m
        assertNull(a.next(route, t.update(LatLng(-6.1775, 106.8272)), 13.9)) // still far: said already
        assertEquals("Turn left onto Jalan A.", a.next(route, t.update(LatLng(-6.1800, 106.8272)), 13.9)) // ~45 m
        assertNull(a.next(route, t.update(LatLng(-6.1802, 106.8272)), 13.9))
    }

    @Test fun spokenDistances() {
        assertEquals("400 meters", spokenDistance(412.0))
        assertEquals("50 meters", spokenDistance(47.0))
        assertEquals("1 kilometer", spokenDistance(990.0))
        assertEquals("1.5 kilometers", spokenDistance(1480.0))
    }

    @Test fun parsesValhallaResponse() {
        val shape = encode6(road)
        val json = """{"trip":{"locations":[],"legs":[{"maneuvers":[
            {"type":2,"instruction":"Drive south.","verbal_pre_transition_instruction":"Drive south. Then Turn left.","begin_shape_index":0,"end_shape_index":5,"length":0.5,"time":60},
            {"type":15,"instruction":"Turn left.","verbal_transition_alert_instruction":"Turn left.","verbal_pre_transition_instruction":"Turn left.","begin_shape_index":5,"end_shape_index":10},
            {"type":5,"instruction":"Your destination is on the right.","begin_shape_index":10,"end_shape_index":10}
            ],"summary":{"time":120.5,"length":1.1},"shape":"$shape"}],"summary":{"time":120.5,"length":1.1},"status":0}}"""
        val r = ValhallaClient.parse(json)
        assertEquals(11, r.points.size)
        assertEquals(3, r.maneuvers.size)
        assertEquals("Turn left.", r.maneuvers[1].alert)
        assertNull(r.maneuvers[0].alert)
        assertEquals(5, r.maneuvers[1].begin)
        assertEquals(120.5, r.timeS, 0.01)
    }
}
