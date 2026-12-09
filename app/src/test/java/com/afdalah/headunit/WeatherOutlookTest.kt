package com.afdalah.headunit

import com.afdalah.headunit.weather.ForecastHour
import com.afdalah.headunit.weather.WeatherOutlook
import com.afdalah.headunit.weather.WeatherPill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class WeatherOutlookTest {
    private fun hours(vararg spec: Pair<Int, Int>, from: Int = 15) =
        spec.mapIndexed { i, (code, chance) -> ForecastHour(LocalDateTime.of(2026, 12, 10, from + i, 0), code, chance, true) }

    @Test fun rainStartingSoonCountsDownInMinutes() {
        val h = hours(3 to 20, 80 to 70, 81 to 80, 3 to 30)
        val p = WeatherOutlook.here(LocalDateTime.of(2026, 12, 10, 15, 20), 3, 31f, h)
        assertEquals("Rain in 40 min", p.short)
        assertEquals(WeatherPill.Kind.RAIN, p.kind)
        assertEquals("Light rain 16:00–18:00 · 80% · 31°", p.detail)
    }

    @Test fun laterRainShowsClockTime() {
        val h = hours(3 to 20, 2 to 10, 63 to 60)
        assertEquals("Rain 17:00", WeatherOutlook.here(LocalDateTime.of(2026, 12, 10, 15, 5), 3, null, h).short)
    }

    @Test fun unlikelyRainIsIgnored() {
        val h = hours(3 to 20, 80 to 30, 80 to 40)
        val p = WeatherOutlook.here(LocalDateTime.of(2026, 12, 10, 15, 5), 2, 30f, h)
        assertNull(p.short)
        assertEquals(WeatherPill.Kind.PARTLY, p.kind)
        assertTrue(p.detail.startsWith("Partly cloudy, no rain"))
    }

    @Test fun rainingNowShowsWhenItStops() {
        val h = hours(63 to 90, 80 to 70, 3 to 20)
        val p = WeatherOutlook.here(LocalDateTime.of(2026, 12, 10, 15, 10), 63, 26f, h)
        assertEquals("Dry from 17:00", p.short)
        assertEquals(WeatherPill.Kind.RAIN, p.kind)
    }

    @Test fun atArrivalUsesTheArrivalHour() {
        val h = hours(0 to 0, 95 to 80, 3 to 10)
        val p = WeatherOutlook.atArrival(LocalDateTime.of(2026, 12, 10, 16, 35), h, "Plaza Senayan")!!
        assertEquals("Storm at arrival 16:35", p.short)
        assertEquals(WeatherPill.Kind.STORM, p.kind)
        assertEquals("Plaza Senayan at 16:35: Thunderstorm · 80%", p.detail)
        assertFalse(WeatherOutlook.atArrival(LocalDateTime.of(2026, 12, 10, 10, 0), h, "X") != null)
    }
}
