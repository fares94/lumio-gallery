package com.lumio.gallery

import com.lumio.gallery.data.containsSearchTerms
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
    fun legacyMetadataAndObjectTermsRemainSearchable() {
        assertTrue(containsSearchTerms("document passport-like", "جواز"))
        assertFalse(containsSearchTerms("document passport-like", "Civil IDs"))
        assertTrue(containsSearchTerms("airplane", "Airplanes"))
    }
}
