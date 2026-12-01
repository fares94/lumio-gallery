package com.lumio.gallery

import com.lumio.gallery.data.isOnThisDay
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhotoUtilitiesTest {
    @Test fun onlyEarlierCalendarDatesMatchInTheDeviceZone() {
        val zone = ZoneId.of("Asia/Kuwait")
        val today = LocalDate.of(2024, 2, 29)
        fun time(year: Int, month: Int, day: Int) =
            LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli()
        assertTrue(isOnThisDay(time(2020, 2, 29), today, zone))
        assertFalse(isOnThisDay(time(2023, 2, 28), today, zone))
        assertFalse(isOnThisDay(time(2024, 2, 29), today, zone))
    }
}
