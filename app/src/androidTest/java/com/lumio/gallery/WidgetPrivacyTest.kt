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
        val fixtures = mutableSetOf<android.net.Uri>()
        fun photo(): android.net.Uri {
            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            return try {
                writeMedia(context, "Lumio_Widget_${System.nanoTime()}.png", "image/png", "Pictures/LumioWidgetTest") {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }.also { fixtures.add(it) }
            } finally {
                bitmap.recycle()
            }
        }

        try {
            val privateOriginal = photo()
            val toDelete = photo()
            val media = MediaRepository(context).load(false, photosOnly = true)
            val privateItem = media.single { it.uri.lastPathSegment == privateOriginal.lastPathSegment }
            val deletedItem = media.single { it.uri.lastPathSegment == toDelete.lastPathSegment }
            val config = WidgetConfig("manual", setOf(WidgetPhotos.key(privateItem), WidgetPhotos.key(deletedItem)), true)
            fun candidates() = WidgetPhotos.candidates(context, config, WidgetPhotos.publicPhotos(context)).map { it.uri }.toSet()

            assertEquals(setOf(privateItem.uri, deletedItem.uri), candidates())
            val privateRequest = checkNotNull(WidgetPhotos.requestedPhoto(WidgetPhotos.photoIntent(context, privateItem)))
            val removedRequest = checkNotNull(WidgetPhotos.requestedPhoto(WidgetPhotos.photoIntent(context, deletedItem)))
            assertNotEquals(privateRequest, removedRequest)
            assertEquals(privateItem.uri, WidgetPhotos.resolvePhoto(context, privateRequest)?.uri)
            assertEquals(deletedItem.uri, WidgetPhotos.resolvePhoto(context, removedRequest)?.uri)
            WidgetPhotos.blockPrivateOriginals(context, listOf(privateItem))
            assertEquals(setOf(deletedItem.uri), candidates())
            assertNull(WidgetPhotos.resolvePhoto(context, privateRequest))

            assertEquals(1, resolver.delete(toDelete, null, null))
            fixtures.remove(toDelete)
            assertTrue(candidates().isEmpty())
            assertNull(WidgetPhotos.resolvePhoto(context, removedRequest))
        } finally {
            fixtures.forEach { resolver.delete(it, null, null) }
        }
    }
}
