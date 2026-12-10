package com.afdalah.headunit.system

import org.junit.Assert.assertEquals
import org.junit.Test

class CellularLinkTest {
    @Test fun wpaPayload() =
        assertEquals("WIFI:T:WPA;S:Honda HU;P:secret123;;", CellularLink.wifiQrPayload("Honda HU", "secret123"))

    @Test fun specialCharactersAreEscaped() =
        assertEquals("""WIFI:T:WPA;S:a\;b\:c;P:p\"w\\d\,;;""", CellularLink.wifiQrPayload("a;b:c", "p\"w\\d,"))

    @Test fun openNetwork() =
        assertEquals("WIFI:T:nopass;S:Car;;", CellularLink.wifiQrPayload("Car", ""))
}
