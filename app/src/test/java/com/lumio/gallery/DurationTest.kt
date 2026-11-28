package com.lumio.gallery
import com.lumio.gallery.ui.formatDuration
import org.junit.Assert.assertEquals
import org.junit.Test
class DurationTest {
    @Test fun formatsVideoDuration() {
        assertEquals("0:00",formatDuration(0))
        assertEquals("1:05",formatDuration(65000))
        assertEquals("60:00",formatDuration(3600000))
    }
}
