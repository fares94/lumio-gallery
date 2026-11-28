package com.lumio.gallery

import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.AlbumStore
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumPreferencesTest {
    @Test fun coversAndPinsPersistIndependently() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("lumio", 0)
        val store = AlbumStore(context)
        val originalCovers = store.covers()
        val originalPins = store.essentials()
        val first = "v065-test-first"
        val second = "v065-test-second"
        val pinned = originalPins.orEmpty() + setOf(first, second)
        val covers = originalCovers + mapOf(
            first to "content://media/external/images/media/17",
            second to "content://media/external/images/media/18"
        )
        try {
            store.setEssentials(pinned)
            store.setCovers(covers)
            assertEquals(pinned, AlbumStore(context).essentials())
            assertEquals(covers, AlbumStore(context).covers())
            store.setCovers(covers - first)
            store.setEssentials(pinned - second)
            assertEquals(covers - first, AlbumStore(context).covers())
            assertEquals(pinned - second, AlbumStore(context).essentials())
        } finally {
            store.setCovers(originalCovers)
            if (originalPins == null) prefs.edit().remove("essential_albums").apply()
            else store.setEssentials(originalPins)
        }
    }
}
