package com.lumio.gallery

import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.imageFormats
import com.lumio.gallery.data.readBitmap
import com.lumio.gallery.data.savePhotoCopy
import com.lumio.gallery.ui.screens.CollageBackground
import com.lumio.gallery.ui.screens.CollageDraft
import com.lumio.gallery.ui.screens.CollageGeometry
import com.lumio.gallery.ui.screens.CollageLayout
import com.lumio.gallery.ui.screens.collagePhoto
import com.lumio.gallery.ui.screens.exportCollage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CollageExportTest {
    @Test fun adjustedSplitExportsBothFormatsWithoutChangingSource() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val png = imageFormats.first { it.mime == "image/png" }
        val jpeg = imageFormats.first { it.mime == "image/jpeg" }
        val source = try { savePhotoCopy(context, input, png, 100, "Collage_test_source") }
            finally { input.recycle() }
        try {
            val original = context.contentResolver.openInputStream(source)!!.use { it.readBytes() }
            val draft = CollageDraft(
                photos = listOf(collagePhoto(0, source), collagePhoto(1, source)),
                layout = CollageLayout.SPLIT, split = .3f, ratio = .75f,
                background = CollageBackground.NONE, radius = .025f, margin = .1f
            )
            val geometry = CollageGeometry(draft, 300f, 400f)
            assertEquals(102f, geometry.dividerX(), .1f)
            val saved = exportCollage(context, draft, png, share = false)
            try {
                assertNotEquals(source, saved)
                val bitmap = readBitmap(context, saved, 160)
                try {
                    assertEquals(120, bitmap.width)
                    assertEquals(160, bitmap.height)
                    assertEquals(Color.TRANSPARENT, bitmap.getPixel(0, 0))
                    assertEquals(Color.RED, bitmap.getPixel(25, 80))
                } finally {
                    bitmap.recycle()
                }
                val shared = exportCollage(context, draft, jpeg, share = true)
                try {
                    assertEquals("image/jpeg", context.contentResolver.getType(shared))
                    context.contentResolver.openInputStream(shared)!!.use { assertNull(ExifInterface(it).latLong) }
                } finally {
                    context.contentResolver.delete(shared, null, null)
                }
                assertEquals(original.toList(), context.contentResolver.openInputStream(source)!!.use { it.readBytes().toList() })
            } finally {
                context.contentResolver.delete(saved, null, null)
            }
        } finally {
            context.contentResolver.delete(source, null, null)
        }
        Unit
    }
}
