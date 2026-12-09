package com.afdalah.headunit.weather

import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** One hour of Open-Meteo's forecast: WMO weather code, chance of rain (%), day or night. Local time. */
data class ForecastHour(val time: LocalDateTime, val code: Int, val rainChance: Int, val day: Boolean)

/** What the map's weather pill shows: an icon kind, a short time (or none), and a one-line detail for a tap. */
data class WeatherPill(val kind: Kind, val short: String?, val detail: String, val day: Boolean = true) {
    enum class Kind { CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, STORM }
}

/**
 * Turns the hourly forecast into the pill, the weather word first so it never reads as a clock: where it is dry,
 * when rain starts ("Rain in 40 min", "Rain 16:00", within 3 hours); where it rains, when it stops ("Dry from
 * 17:00"); and for a trip, the weather at the destination ("Rain at arrival 01:49").
 */
object WeatherOutlook {

    private val HM = DateTimeFormatter.ofPattern("HH:mm")
    private const val AHEAD_H = 3L

    fun kind(code: Int): WeatherPill.Kind = when (code) {
        0, 1 -> WeatherPill.Kind.CLEAR
        2 -> WeatherPill.Kind.PARTLY
        3 -> WeatherPill.Kind.CLOUDY
        45, 48 -> WeatherPill.Kind.FOG
        in 51..57 -> WeatherPill.Kind.DRIZZLE
        in 61..67, in 80..82, in 71..77, 85, 86 -> WeatherPill.Kind.RAIN
        in 95..99 -> WeatherPill.Kind.STORM
        else -> WeatherPill.Kind.CLOUDY
    }

    fun name(code: Int): String = when (code) {
        0, 1 -> "Clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        61, 80 -> "Light rain"
        63, 81 -> "Rain"
        65, 82 -> "Heavy rain"
        in 66..67 -> "Freezing rain"
        in 71..77, 85, 86 -> "Snow"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm, hail"
        else -> "Cloudy"
    }

    /** The one word the pill leads with for wet weather. */
    fun word(code: Int): String = when (kind(code)) {
        WeatherPill.Kind.DRIZZLE -> "Drizzle"
        WeatherPill.Kind.STORM -> "Storm"
        else -> "Rain"
    }

    /** Rain worth a warning: a wet code with at least a 50% chance. */
    fun wet(h: ForecastHour) = h.code >= 51 && h.rainChance >= 50

    /** Here, now. [currentCode] is the current conditions; [hours] start at the current hour. */
    fun here(now: LocalDateTime, currentCode: Int, tempC: Float?, hours: List<ForecastHour>): WeatherPill {
        val temp = tempC?.let { " · ${it.toInt()}°" }.orEmpty()
        val ahead = hours.filter { it.time.plusHours(1) > now && it.time < now.plusHours(AHEAD_H) }
        val raining = currentCode >= 51
        val dayNow = hours.lastOrNull { !it.time.isAfter(now) }?.day ?: true
        if (raining) {
            val dry = hours.firstOrNull { it.time > now && !wet(it) }
            val short = dry?.let { "Dry from ${it.time.format(HM)}" } ?: word(currentCode)
            return WeatherPill(kind(currentCode), short, name(currentCode) + (dry?.let { " until ${it.time.format(HM)}" } ?: "") + temp, dayNow)
        }
        val first = ahead.firstOrNull(::wet)
            ?: return WeatherPill(kind(currentCode), null, "${name(currentCode)}, no rain expected next $AHEAD_H h$temp", dayNow)
        val minutes = Duration.between(now, first.time).toMinutes()
        val w = word(first.code)
        val short = when {
            minutes <= 10 -> "$w soon"
            minutes < 60 -> "$w in $minutes min"
            else -> "$w ${first.time.format(HM)}"
        }
        val spell = hours.dropWhile { it !== first }.takeWhile(::wet)
        val until = spell.last().time.plusHours(1).format(HM)
        val chance = spell.maxOf { it.rainChance }
        return WeatherPill(kind(first.code), short, "${name(first.code)} ${first.time.format(HM)}–$until · $chance%$temp", dayNow)
    }

    /** At the destination when the trip arrives ([arrival], local time). */
    fun atArrival(arrival: LocalDateTime, hours: List<ForecastHour>, place: String): WeatherPill? {
        val h = hours.lastOrNull { !it.time.isAfter(arrival) } ?: return null
        val at = arrival.format(HM)
        val rain = if (h.code >= 51) " · ${h.rainChance}%" else ""
        val w = if (h.code >= 51) word(h.code) else "Dry"
        return WeatherPill(kind(h.code), "$w at arrival $at", "$place at $at: ${name(h.code)}$rain", h.day)
    }
}
