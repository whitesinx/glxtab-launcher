package com.afdalah.headunit

import com.afdalah.headunit.data.FuelPrices
import com.afdalah.headunit.nav.FuelBrands
import com.afdalah.headunit.nav.RestAreas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FuelAndRestTest {

    @Test fun brandsFromStationNames() {
        assertEquals("shell", FuelBrands.brandOf("Shell Satrio-1 SOUTH JKT"))
        assertEquals("bp", FuelBrands.brandOf("BP Tebet"))
        assertEquals("bp", FuelBrands.brandOf("SPBU BP-AKR Pluit"))
        assertEquals("vivo", FuelBrands.brandOf("Vivo Cilangkap"))
        assertEquals("pertamina", FuelBrands.brandOf("SPBU 34 10201"))
        assertEquals("pertamina", FuelBrands.brandOf("Pertamina"))
        assertEquals("pertamina", FuelBrands.brandOf(null))
        // "bp" inside another word is not BP.
        assertEquals("pertamina", FuelBrands.brandOf("SPBU Kebon Bpk"))
    }

    @Test fun rupiahAndHeadline() {
        assertEquals("Rp10.000", FuelBrands.rupiah(10_000))
        assertEquals("Rp6.800", FuelBrands.rupiah(6_800))
        assertEquals("Pertalite Rp10.000", FuelBrands.headline(FuelPrices().brands["pertamina"]))
        assertEquals("", FuelBrands.headline(null))
    }

    @Test fun asOfWarnsWhenOld() {
        val p = FuelPrices(asOf = "2026-12-01")
        val fresh = FuelBrands.asOfLine(p, LocalDate.of(2026, 12, 10))
        assertEquals("Prices as of 1 Dec 2026 · DKI Jakarta", fresh)
        assertTrue(FuelBrands.asOfLine(p, LocalDate.of(2027, 1, 20)).contains("may be outdated"))
        assertFalse(FuelBrands.asOfLine(p, LocalDate.of(2027, 1, 4)).contains("outdated"))
    }

    @Test fun parsesOverpassRestAreas() {
        val json = """{"elements":[
            {"type":"way","center":{"lat":-6.3685,"lon":107.3245},"tags":{"highway":"services","name":"Rest Area KM 57"}},
            {"type":"node","lat":-6.30,"lon":107.16,"tags":{"highway":"rest_area","ref":"KM 39"}},
            {"type":"node","lat":-6.31,"lon":107.17,"tags":{"highway":"rest_area"}},
            {"type":"relation","tags":{"highway":"services"}}
        ]}"""
        val places = RestAreas.parse(json)
        assertEquals(3, places.size)
        assertEquals("Rest Area KM 57", places[0].name)
        assertEquals(-6.3685, places[0].lat, 1e-6)
        assertEquals("Rest Area KM 39", places[1].name)
        assertEquals("Rest Area", places[2].name)
    }
}
