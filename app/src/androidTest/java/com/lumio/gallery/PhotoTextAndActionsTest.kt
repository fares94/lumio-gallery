package com.lumio.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.ShareTools
import com.lumio.gallery.data.imageFormats
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.PhotoEdit
import com.lumio.gallery.data.PhotoTextOverlay
import com.lumio.gallery.data.PhotoTextPlacement
import com.lumio.gallery.data.renderPhoto
import com.lumio.gallery.ui.screens.canCreateCollage
import org.junit.Assert.*
import org.junit.Test

class PhotoTextAndActionsTest {
    @Test fun tintBackgroundAndFreePositionAppearInFullSizeRender() {
        val source = Bitmap.createBitmap(500, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        try {
            val placement = PhotoTextPlacement(x = .7f, y = .4f, size = .2f, foreground = Color.GREEN, background = Color.RED)
            val rendered = renderPhoto(source, PhotoEdit(textOverlays = listOf(PhotoTextOverlay(1, "TEST", placement))))
            try {
                assertEquals(500, rendered.width)
                assertEquals(400, rendered.height)
                val pixels = IntArray(200 * 110)
                rendered.getPixels(pixels, 0, 200, 250, 105, 200, 110)
                assertTrue(pixels.contains(Color.GREEN))
                assertTrue(pixels.contains(Color.RED))
                assertEquals(Color.BLACK, rendered.getPixel(100, 300))
                assertEquals(Color.BLACK, source.getPixel(350, 160))
            } finally { rendered.recycle() }
        } finally { source.recycle() }
    }

    @Test fun editedPhotoShareUsesContentUriAndFullResolutionRender() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
        val edited = renderPhoto(source, PhotoEdit(rotation = 90))
        try {
            val uri = ShareTools.image(context, edited, imageFormats[1], 100, "Lumio_Edit_Test_")
            try {
                assertEquals("content", uri.scheme)
                assertEquals(context.packageName + ".share", uri.authority)
                val output = checkNotNull(context.contentResolver.openInputStream(uri)).use {
                    checkNotNull(BitmapFactory.decodeStream(it))
                }
                try {
                    assertEquals(80, output.width)
                    assertEquals(160, output.height)
                    assertEquals(160, source.width)
                } finally {
                    output.recycle()
                }
            } finally {
                context.contentResolver.delete(uri, null, null)
            }
        } finally {
            if (edited !== source) edited.recycle()
            source.recycle()
        }
    }

    @Test fun selectionOffersCollageOnlyForTwoSupportedPhotos() {
        val first = MediaItem(1, Uri.parse("content://media/photo/1"), "photo.jpg", 10L, false, "image/jpeg",
            1L, "Camera", 0, 100L, 30, 40, 20L)
        val second = first.copy(id = 2, uri = Uri.parse("content://media/photo/2"), mime = "image/png")
        assertTrue(canCreateCollage(listOf(first, second)))
        assertFalse(canCreateCollage(listOf(first)))
        assertFalse(canCreateCollage(listOf(first, second.copy(isVideo = true, mime = "video/mp4"))))
        assertFalse(canCreateCollage(listOf(first, second.copy(mime = "image/svg+xml"))))
    }
}
