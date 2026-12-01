package com.lumio.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.MediaRepository
import com.lumio.gallery.widget.WidgetConfig
import com.lumio.gallery.widget.WidgetPhotos
import org.junit.Assert.*
import org.junit.Test

class WidgetPrivacyTest {
    @Test fun widgetRejectsPrivateOriginalsAndDeletedSelections() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "Lumio_Widget_${System.nanoTime()}.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/LumioWidgetTest/")
        }))
        try {
            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            try {
                checkNotNull(resolver.openOutputStream(uri)).use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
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
