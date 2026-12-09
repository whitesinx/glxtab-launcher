package com.afdalah.headunit

import com.afdalah.headunit.data.NavigationConfig
import com.afdalah.headunit.nav.PlaceHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceHistoryTest {

    @Test fun mostUsedFirstAndSamePlaceCountsUp() {
        var list = emptyList<PlaceHistory.Entry>()
        list = PlaceHistory.merge(list, "Plaza Senayan", "Jl. Asia Afrika", -6.2255, 106.7990, 1)
        list = PlaceHistory.merge(list, "Grand Indonesia", "Jl. Thamrin", -6.1951, 106.8209, 2)
        // ~50 m away: the same place, new name kept.
        list = PlaceHistory.merge(list, "Plaza Senayan Mall", "Jl. Asia Afrika 8", -6.2259, 106.7992, 3)
        assertEquals(2, list.size)
        assertEquals("Plaza Senayan Mall", list[0].title)
        assertEquals(2, list[0].count)
        // Ties: most recent first.
        list = PlaceHistory.merge(list, "Grand Indonesia", "Jl. Thamrin", -6.1951, 106.8209, 4)
        assertEquals("Grand Indonesia", list[0].title)
    }

    @Test fun privateWords() {
        val w = NavigationConfig().privateWords
        assertTrue(PlaceHistory.isPrivate("Bali Spa, Jl. Kemang Raya", w))
        assertTrue(PlaceHistory.isPrivate("Pijat Refleksi Sehat", w))
        assertTrue(PlaceHistory.isPrivate("Inul Vizta Karaoke", w))
        assertTrue(PlaceHistory.isPrivate("Skye Bar & Restaurant", w))
        assertFalse(PlaceHistory.isPrivate("Plaza Senayan, Jl. Asia Afrika", w))
        assertFalse(PlaceHistory.isPrivate("Barito Pacific Tower", w)) // "bar" only as a whole word
        assertFalse(PlaceHistory.isPrivate("Spark Coffee", w))
    }
}
