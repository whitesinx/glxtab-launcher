package com.afdalah.headunit.nav

import com.afdalah.headunit.data.FuelPrice
import com.afdalah.headunit.data.FuelPrices
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Which company runs an SPBU, from its map name, and how to show its prices. */
object FuelBrands {

    /**
     * Words in a station's (lowercased, space-padded) name that identify a brand. Anything else, including the
     * usual "SPBU 34.10201" numbering, is Pertamina, which runs most stations in Indonesia.
     */
    val needles: Map<String, List<String>> = linkedMapOf(
        "shell" to listOf("shell"),
        "bp" to listOf(" bp ", " bp-", "bp akr", "bp-akr"),
        "vivo" to listOf("vivo"),
    )
    const val DEFAULT = "pertamina"

    fun brandOf(name: String?): String {
        val hay = " " + name.orEmpty().lowercase(Locale.ROOT) + " "
        return needles.entries.firstOrNull { (_, words) -> words.any { it in hay } }?.key ?: DEFAULT
    }

    fun displayName(brand: String) = when (brand) {
        "bp" -> "BP"
        else -> brand.replaceFirstChar { it.uppercase() }
    }

    /** "Rp10.000" (Indonesian grouping). */
    fun rupiah(value: Int): String = "Rp" + "%,d".format(Locale.US, value).replace(',', '.')

    /** The short price line on the map, e.g. "Pertalite Rp10.000". */
    fun headline(prices: List<FuelPrice>?): String = prices?.firstOrNull()?.let { "${it.product} ${rupiah(it.rupiah)}" }.orEmpty()

    /** "Prices as of 1 Dec 2026 · DKI Jakarta", with a warning once they are over [STALE_DAYS] old. */
    fun asOfLine(p: FuelPrices, today: LocalDate = LocalDate.now()): String {
        val date = runCatching { LocalDate.parse(p.asOf) }.getOrNull()
            ?: return "Prices: date unknown · ${p.region}"
        val shown = date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US))
        val old = ChronoUnit.DAYS.between(date, today) > STALE_DAYS
        return "Prices as of $shown · ${p.region}" + if (old) " · may be outdated, update in config" else ""
    }

    private const val STALE_DAYS = 35
}
