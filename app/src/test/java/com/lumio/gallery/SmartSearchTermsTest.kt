package com.lumio.gallery

import com.lumio.gallery.data.containsSearchTerms
import com.lumio.gallery.data.documentTerms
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
    fun readsBilingualDocumentSignalsAndArabicDigits() {
        val text = "البطاقة المدنية ١٢٣٤٥"
        val labels = documentTerms(text)
        assertTrue(containsSearchTerms("$labels $text", "Civil ID 12345"))
        assertTrue(containsSearchTerms(documentTerms("Driving License"), "رخصة"))
        assertTrue(containsSearchTerms(documentTerms("فاتورة ضريبية"), "invoices"))
        assertFalse(documentTerms("Thank you for the flowers").contains("receipt"))
    }
}
