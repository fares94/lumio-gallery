package com.lumio.gallery

import com.lumio.gallery.data.containsSearchTerms
import com.lumio.gallery.data.visualLayout
import com.lumio.gallery.data.objectTerms
import org.junit.Assert.*
import org.junit.Test

class SmartSearchTermsTest {
    @Test
    fun matchesKuwaitiAndEnglishVehicleQueries() {
        val suv = objectTerms(609, "jeep, landrover").joinToString(" ") + " red"
        assertTrue(containsSearchTerms(suv, "جيب أحمر"))
        assertTrue(containsSearchTerms(suv, "Red SUV"))
        assertFalse(containsSearchTerms(suv, "جيب أصفر"))
        assertFalse(containsSearchTerms(suv, "سيارة صالون زرقاء"))
        assertTrue(containsSearchTerms("car sedan blue", "سيارة صالون زرقاء"))
    }

    @Test
    fun visualDocumentCandidatesDoNotClaimAnIssuer() {
        val width = 140
        val height = 100
        val pixels = IntArray(width * height) { 0xFFEAEAEA.toInt() }
        assertNull(visualLayout(pixels, width, height, portrait = false))
        for (y in listOf(30, 40, 50, 77, 86)) {
            for (x in 17..123 step 3) pixels[y * width + x] = 0xFF333333.toInt()
        }
        val candidate = visualLayout(pixels, width, height, portrait = true)
        assertEquals("document passport-like", candidate)
        assertTrue(containsSearchTerms(candidate.orEmpty(), "جواز"))
        assertFalse(containsSearchTerms(candidate.orEmpty(), "Civil IDs"))
        assertTrue(containsSearchTerms("airplane", "Airplanes"))
    }
}
