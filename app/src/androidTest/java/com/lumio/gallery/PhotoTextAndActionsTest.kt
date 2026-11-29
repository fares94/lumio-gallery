package com.lumio.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.PhotoEdit
import com.lumio.gallery.data.PhotoTextOverlay
import com.lumio.gallery.data.PhotoTextPlacement
import com.lumio.gallery.data.renderPhoto
import com.lumio.gallery.ui.screens.DeleteMediaSheet
import com.lumio.gallery.ui.screens.canCreateCollage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhotoTextAndActionsTest {
    @get:Rule val compose = createComposeRule()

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

    @Test fun selectionOffersCollageOnlyForTwoSupportedPhotos() {
        val first = MediaItem(1, Uri.parse("content://media/photo/1"), "photo.jpg", 10L, false, "image/jpeg",
            1L, "Camera", 0, 100L, 30, 40, 20L)
        val second = first.copy(id = 2, uri = Uri.parse("content://media/photo/2"), mime = "image/png")
        assertTrue(canCreateCollage(listOf(first, second)))
        assertFalse(canCreateCollage(listOf(first)))
        assertFalse(canCreateCollage(listOf(first, second.copy(isVideo = true, mime = "video/mp4"))))
        assertFalse(canCreateCollage(listOf(first, second.copy(mime = "image/svg+xml"))))
    }

    @Test fun permanentDeleteKeepsItsAppConfirmation() {
        val visible = mutableStateOf(true)
        var deletions = 0
        val photo = MediaItem(1, Uri.parse("content://media/images/1"), "photo.jpg", 1L,
            false, "image/jpeg", 1L, "Camera", 0, 100L, 40, 40)
        compose.setContent {
            MaterialTheme {
                if (visible.value) DeleteMediaSheet(
                    items = listOf(photo),
                    permanent = true,
                    onCancel = { visible.value = false },
                    onDelete = { deletions++; visible.value = false }
                )
            }
        }
        compose.onNodeWithText("Permanently delete this photo?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0, deletions); visible.value = true }
        compose.onNodeWithText("Delete permanently", substring = false).performClick()
        compose.runOnIdle { assertEquals(1, deletions) }
    }
}
