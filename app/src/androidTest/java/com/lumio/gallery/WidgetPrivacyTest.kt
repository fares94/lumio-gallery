package com.lumio.gallery

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.MediaRepository
import com.lumio.gallery.data.writeMedia
import com.lumio.gallery.widget.WidgetConfig
import com.lumio.gallery.widget.WidgetPhotos
import org.junit.Assert.*
import org.junit.Test

class WidgetPrivacyTest {
    @Test fun widgetRejectsPrivateOriginalsAndDeletedSelections() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val uri = try {
            writeMedia(context, "Lumio_Widget_${System.nanoTime()}.png", "image/png", "Pictures/LumioWidgetTest") {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
        try {
            val item = MediaRepository(context).load(false, photosOnly = true).single {
                it.uri.lastPathSegment == uri.lastPathSegment
            }
            val config = WidgetConfig("manual", setOf(WidgetPhotos.key(item)), true)
            fun candidates() = WidgetPhotos.candidates(context, config, WidgetPhotos.publicPhotos(context))

            assertEquals(listOf(item.uri), candidates().map { it.uri })
            WidgetPhotos.blockPrivateOriginals(context, listOf(item))
            assertTrue(candidates().isEmpty())
            resolver.delete(uri, null, null)
            assertTrue(candidates().isEmpty())
        } finally {
            resolver.delete(uri, null, null)
        }
    }
}
