package com.afdalah.headunit.nav

import com.afdalah.headunit.data.OddEvenConfig
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/**
 * Jakarta's ganjil-genap (odd-even plate) rule: on weekdays in the restricted hours, a car whose plate's last digit
 * is odd may use the listed roads only on odd dates, and an even one only on even dates. Toll roads are exempt.
 * Valhalla doesn't know the rule, so routes are checked by road name and the offending roads excluded.
 */
object OddEven {

    val JAKARTA: ZoneId = ZoneId.of("Asia/Jakarta")

    /** Last digit of the plate's number, e.g. "B 1234 XYZ" -> 4; null when there is none (rule off). */
    fun lastDigit(plate: String): Int? =
        Regex("\\d+").find(plate)?.value?.last()?.digitToInt()

    /** The car may not use the listed roads at [t]. */
    fun restrictedAt(t: LocalDateTime, plate: String, cfg: OddEvenConfig): Boolean {
        val digit = lastDigit(plate) ?: return false
        if (t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY) return false
        if (t.toLocalDate() in holidays(cfg)) return false
        if (cfg.hours.none { inWindow(t.toLocalTime(), it) }) return false
        return t.dayOfMonth % 2 != digit % 2
    }

    /** Restricted at any moment of a trip starting at [start] and lasting [durationS] (checked every 5 minutes). */
    fun restrictedDuring(start: LocalDateTime, durationS: Double, plate: String, cfg: OddEvenConfig): Boolean {
        val steps = (durationS / 300).toInt() + 1
        return (0..steps).any { restrictedAt(start.plusSeconds(minOf(it * 300L, durationS.toLong())), plate, cfg) }
    }

    /** A road name is on the list ("Jalan Letjen S. Parman" matches "S. Parman"). Toll roads never are. */
    fun isListed(street: String, roads: List<String>): Boolean {
        val s = " ${normalize(street)} "
        if (" tol " in s) return false
        return roads.any { r -> normalize(r).takeIf { it.isNotEmpty() }?.let { " $it " in s } == true }
    }

    /**
     * Points on [route] that lie on listed roads inside Jakarta, about every [spacingM] metres, for Valhalla to
     * exclude. Points near the start and end are left out: a trip may begin or end on such a road.
     */
    fun violations(route: Route, roads: List<String>, spacingM: Double = 250.0, keepClearM: Double = 300.0): List<LatLng> {
        val out = ArrayList<LatLng>()
        val c = route.cumulative
        val last = route.points.lastIndex
        for (m in route.maneuvers) {
            if (m.toll || m.streets.none { isListed(it, roads) }) continue
            val from = c[m.begin.coerceIn(0, last)]
            val to = c[m.end.coerceIn(0, last)]
            // Stay clear of the junctions at either end, so the point snaps to this road, not a crossing one.
            var d = from + minOf(40.0, (to - from) / 2)
            while (d <= to - minOf(40.0, (to - from) / 2)) {
                if (d > keepClearM && d < route.lengthM - keepClearM) {
                    val p = pointAt(route, d)
                    if (inJakarta(p)) out += p
                }
                d += spacingM
            }
        }
        return out
    }

    fun inJakarta(p: LatLng) = p.lat in -6.38..-6.08 && p.lng in 106.68..106.98

    private fun pointAt(route: Route, d: Double): LatLng {
        val c = route.cumulative
        var i = c.indexOfFirst { it >= d }.let { if (it <= 0) 1 else it }
        i = i.coerceIn(1, route.points.lastIndex)
        val a = route.points[i - 1]
        val b = route.points[i]
        val seg = c[i] - c[i - 1]
        val f = if (seg <= 0) 0.0 else ((d - c[i - 1]) / seg).coerceIn(0.0, 1.0)
        return LatLng(a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f)
    }

    private fun normalize(s: String) =
        s.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun holidays(cfg: OddEvenConfig) = cfg.holidays.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.toSet()

    /** "06:00-10:00" (end exclusive). */
    private fun inWindow(t: LocalTime, window: String): Boolean {
        val parts = window.split("-").map { runCatching { LocalTime.parse(it.trim()) }.getOrNull() }
        val start = parts.getOrNull(0) ?: return false
        val end = parts.getOrNull(1) ?: return false
        return !t.isBefore(start) && t.isBefore(end)
    }
}
