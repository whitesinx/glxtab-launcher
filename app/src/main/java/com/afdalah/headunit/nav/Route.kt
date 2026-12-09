package com.afdalah.headunit.nav

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLng(val lat: Double, val lng: Double)

/** One step of a Valhalla route: what to do when the car reaches point [begin] of the shape. */
data class Maneuver(
    /** Valhalla maneuver type (see [ManeuverIcons]). */
    val type: Int,
    /** Shown on screen, e.g. "Turn left onto Jalan Sudirman." */
    val instruction: String,
    /** Spoken well ahead, e.g. "Turn left onto Jalan Sudirman." (prefixed with the distance). */
    val alert: String?,
    /** Spoken just before the turn, e.g. "Turn left onto Jalan Sudirman. Then turn right." */
    val pre: String?,
    /** Index into [Route.points] where this maneuver happens. */
    val begin: Int,
    /** Index into [Route.points] where the road after this maneuver ends (the next maneuver). */
    val end: Int = begin,
    /** Names of the road driven after this maneuver, e.g. ["Jalan Jenderal Sudirman"]. */
    val streets: List<String> = emptyList(),
    /** That road is a toll road. */
    val toll: Boolean = false,
)

class Route(val points: List<LatLng>, val maneuvers: List<Maneuver>, val timeS: Double) {
    /** Distance from the start to each point, metres. */
    val cumulative: DoubleArray = DoubleArray(points.size).also { c ->
        for (i in 1 until points.size) c[i] = c[i - 1] + distanceM(points[i - 1], points[i])
    }
    val lengthM: Double get() = cumulative.lastOrNull() ?: 0.0
}

/** Valhalla's encoded polyline, precision 6. */
fun decodePolyline6(encoded: String): List<LatLng> {
    val out = ArrayList<LatLng>()
    var i = 0
    var lat = 0L
    var lng = 0L
    while (i < encoded.length) {
        for (axis in 0..1) {
            var shift = 0
            var result = 0L
            var b: Int
            do {
                b = encoded[i++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            val delta = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            if (axis == 0) lat += delta else lng += delta
        }
        out += LatLng(lat / 1e6, lng / 1e6)
    }
    return out
}

private const val EARTH_M = 6_371_000.0
private fun rad(d: Double) = d * PI / 180

fun distanceM(a: LatLng, b: LatLng): Double {
    val dLat = rad(b.lat - a.lat)
    val dLng = rad(b.lng - a.lng)
    val h = sin(dLat / 2).let { it * it } + cos(rad(a.lat)) * cos(rad(b.lat)) * sin(dLng / 2).let { it * it }
    return 2 * EARTH_M * atan2(sqrt(h), sqrt(1 - h))
}

/** Initial bearing from [a] to [b], degrees clockwise from north (0..360). */
fun bearingDeg(a: LatLng, b: LatLng): Float {
    val y = sin(rad(b.lng - a.lng)) * cos(rad(b.lat))
    val x = cos(rad(a.lat)) * sin(rad(b.lat)) - sin(rad(a.lat)) * cos(rad(b.lat)) * cos(rad(b.lng - a.lng))
    return ((Math.toDegrees(atan2(y, x)) + 360) % 360).toFloat()
}

/** Where the car is along a route. */
data class Progress(
    /** Distance from the car to the route line. */
    val offRouteM: Double,
    /** Index into [Route.maneuvers] of the next maneuver. */
    val next: Int,
    val toNextM: Double,
    val remainingM: Double,
    val remainingS: Double,
    /** The car's position moved onto the route line, and the road's direction there (degrees from north). */
    val snapped: LatLng? = null,
    val roadBearing: Float = 0f,
) {
    val arrived: Boolean get() = remainingM < ARRIVED_M

    companion object { const val ARRIVED_M = 30.0 }
}

/** Snaps GPS fixes onto a route, moving forward along it. Pure, so it is unit tested. */
class RouteTracker(val route: Route) {
    private var segment = 0

    fun update(pos: LatLng): Progress {
        val pts = route.points
        if (pts.size < 2) return Progress(0.0, route.maneuvers.lastIndex.coerceAtLeast(0), 0.0, 0.0, 0.0)
        // Look a little back and well ahead of the last match; if that misses, search the whole route.
        var best = nearest(pos, (segment - 5).coerceAtLeast(0), (segment + 400).coerceAtMost(pts.size - 2))
        if (best.dist > 60) nearest(pos, 0, pts.size - 2).let { if (it.dist < best.dist) best = it }
        segment = best.seg
        val along = route.cumulative[best.seg] + best.t * (route.cumulative[best.seg + 1] - route.cumulative[best.seg])
        val next = route.maneuvers.indexOfFirst { route.cumulative[it.begin.coerceIn(0, pts.lastIndex)] > along + 1 }
            .let { if (it < 0) route.maneuvers.lastIndex else it }
        val nextAt = route.cumulative[route.maneuvers[next].begin.coerceIn(0, pts.lastIndex)]
        val remaining = (route.lengthM - along).coerceAtLeast(0.0)
        val remainingS = if (route.lengthM > 0) route.timeS * remaining / route.lengthM else 0.0
        val a = pts[best.seg]
        val b = pts[best.seg + 1]
        val snapped = LatLng(a.lat + best.t * (b.lat - a.lat), a.lng + best.t * (b.lng - a.lng))
        return Progress(best.dist, next, (nextAt - along).coerceAtLeast(0.0), remaining, remainingS, snapped, bearingDeg(a, b))
    }

    private class Match(val seg: Int, val t: Double, val dist: Double)

    private fun nearest(p: LatLng, from: Int, to: Int): Match {
        var best = Match(from, 0.0, Double.MAX_VALUE)
        // Local flat projection around the car: metres east/north.
        val kx = cos(rad(p.lat)) * EARTH_M * PI / 180
        val ky = EARTH_M * PI / 180
        for (i in from..to) {
            val a = route.points[i]
            val b = route.points[i + 1]
            val ax = (a.lng - p.lng) * kx; val ay = (a.lat - p.lat) * ky
            val bx = (b.lng - p.lng) * kx; val by = (b.lat - p.lat) * ky
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val cx = ax + t * dx; val cy = ay + t * dy
            val d = sqrt(cx * cx + cy * cy)
            if (d < best.dist) best = Match(i, t, d)
        }
        return best
    }
}

/** "In 400 meters" style distances for speech, rounded the way drivers expect. */
fun spokenDistance(m: Double): String = when {
    m >= 950 -> {
        val km = Math.round(m / 100.0) / 10.0
        when {
            km == 1.0 -> "1 kilometer"
            km % 1.0 == 0.0 -> "${km.toInt()} kilometers"
            else -> "$km kilometers"
        }
    }
    m >= 100 -> "${(Math.round(m / 50.0) * 50)} meters"
    else -> "${(Math.round(m / 10.0) * 10).coerceAtLeast(10)} meters"
}

/** "300 m" / "1.2 km" for the screen. */
fun shownDistance(m: Double): String = when {
    m >= 1000 -> String.format(java.util.Locale.US, "%.1f km", m / 1000)
    m >= 100 -> "${Math.round(m / 10.0) * 10} m"
    else -> "${Math.round(m / 5.0) * 5} m"
}

/**
 * Decides what to say as the car approaches each maneuver: an early alert ("In 400 meters, turn left") and a
 * reminder just before it. Each is said once per maneuver.
 */
class Announcer {
    private val said = HashSet<Pair<Int, Int>>()

    fun reset() = said.clear()

    /** Returns the sentence to speak now, or null. [speedMps] scales the warning distances. */
    fun next(route: Route, p: Progress, speedMps: Double): String? {
        val m = route.maneuvers.getOrNull(p.next) ?: return null
        val nearM = maxOf(40.0, speedMps * 7)
        val farM = (speedMps * 25).coerceIn(250.0, 1200.0)
        return when {
            p.toNextM <= nearM -> once(p.next, NEAR) { m.pre ?: m.instruction }
            p.toNextM <= farM && p.toNextM > nearM + 100 && m.alert != null ->
                once(p.next, FAR) { "In ${spokenDistance(p.toNextM)}, ${m.alert.replaceFirstChar { it.lowercase() }}" }
            else -> null
        }
    }

    private fun once(i: Int, stage: Int, text: () -> String): String? =
        if (said.add(i to stage)) { said.add(i to FAR); text() } else null

    private companion object { const val FAR = 0; const val NEAR = 1 }
}
