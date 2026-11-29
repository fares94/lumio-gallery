package com.lumio.gallery

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.*
import com.lumio.gallery.ui.screens.EditablePhotoOverlays
import com.lumio.gallery.ui.screens.OverlayTool
import com.lumio.gallery.ui.screens.PhotoEditorScreen
import com.lumio.gallery.ui.screens.PhotoShapeControls
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhotoShapeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun addAndDeleteEveryShapeAndSaveCopyWithoutChangingSource() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stem = "shape_test_${SystemClock.uptimeMillis()}"
        val uri = writeMedia(context, "$stem.png", "image/png", "Pictures/Lumio") {
            val bitmap = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            try { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } finally { bitmap.recycle() }
        }
        val resolver = context.contentResolver
        val original = resolver.openInputStream(uri)!!.use { it.readBytes() }
        val saved = AtomicBoolean()
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun findCopy() = resolver.query(
            collection, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf("${stem}_edited.png"), null
        )?.use { if (it.moveToFirst()) android.content.ContentUris.withAppendedId(collection, it.getLong(0)) else null }
        try {
            val item = MediaItem(811, uri, "$stem.png", 1, false, "image/png", 1, "Lumio", 0, 1, 160, 100, 1)
            compose.setContent { MaterialTheme { PhotoEditorScreen(viewModel(), item, {}, { saved.set(true) }, { _, _ -> }) } }
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo preview").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Editing tools").performScrollToIndex(7)
            compose.onNodeWithText("Shapes").performClick()
            val delete = compose.onNodeWithContentDescription("Delete shape")
            val undo = compose.onNodeWithText("Undo")
            val redo = compose.onNodeWithText("Redo")
            for (shape in listOf("Star", "Cloud", "Square", "Rounded rectangle", "Speech bubble", "Circle")) {
                compose.onNodeWithText(shape).performScrollTo().performClick()
                compose.onNodeWithText("1 · $shape").assertIsSelected()
                compose.onNodeWithText("Yellow").performScrollTo().performClick().assertIsSelected()
                delete.performClick()
                delete.assertDoesNotExist()
            }
            compose.onNodeWithText("Square").performScrollTo().performClick()
            compose.onNodeWithText("Light blue").performScrollTo().performClick().assertIsSelected()
            val opacity = compose.onNodeWithContentDescription("Shape opacity").performScrollTo().assertIsDisplayed()
            opacity.performSemanticsAction(SemanticsActions.SetProgress) { it(.50f) }
            compose.onNodeWithText("Shape opacity 50%").assertExists()
            undo.performClick()
            compose.onNodeWithText("Shape opacity 100%").assertExists()
            undo.performClick()
            compose.onNodeWithText("White").assertIsSelected()
            redo.performClick()
            redo.performClick()
            compose.onNodeWithText("Shape opacity 50%").assertExists()
            compose.onNodeWithText("Light blue").assertIsSelected()
            compose.onNodeWithContentDescription("More").performClick()
            compose.onNodeWithText("Save a copy").performClick()
            compose.waitUntil(6_000) { saved.get() }
            assertArrayEquals(original, resolver.openInputStream(uri)!!.use { it.readBytes() })
            val copy = readBitmap(context, checkNotNull(findCopy()))
            try {
                assertEquals(160, copy.width)
                assertEquals(100, copy.height)
                val fill = copy.getPixel(80, 50)
                assertTrue(Color.blue(fill) > 245 && Color.red(fill) in 207..216)
                assertEquals(Color.WHITE, copy.getPixel(10, 10))
            } finally { copy.recycle() }
        } finally {
            findCopy()?.let { resolver.delete(it, null, null) }
            resolver.delete(uri, null, null)
        }
    }

    @Test fun oneCombinedGestureTransformsOnlyTheChosenShapeForAllTypes() {
        val state = mutableStateOf(PhotoEdit())
        val history = mutableListOf<PhotoEdit>()
        var selected = -1L
        val text = PhotoTextOverlay(2, "Independent")
        val other = PhotoShapeOverlay(3, PhotoShape.CIRCLE, PhotoOverlayTransform(.82f, .82f, .08f), Color.CYAN)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(220.dp).testTag("shape-canvas")) {
                    EditablePhotoOverlays(
                        state.value, 220, 220, OverlayTool.SHAPES,
                        onSelect = { selected = it.id }, onChange = { state.value = state.value.putOverlay(it) },
                        onGestureFinished = { history.add(it) }
                    )
                }
            }
        }
        for (type in PhotoShape.entries) {
            val subject = PhotoShapeOverlay(1, type, fill = Color.RED, opacity = .62f)
            val starting = PhotoEdit(textOverlays = listOf(text), shapeOverlays = listOf(subject, other))
            compose.runOnIdle { state.value = starting; history.clear(); selected = -1 }
            compose.onNodeWithTag("shape-canvas").performTouchInput {
                down(0, center - Offset(width * .027f, 0f))
                down(1, center + Offset(width * .027f, 0f))
                val moved = center + Offset(width * .11f, height * .06f)
                updatePointerTo(0, moved - Offset(width * .08f, height * .055f))
                updatePointerTo(1, moved + Offset(width * .08f, height * .055f))
                move()
                up(1)
                up(0)
            }
            compose.runOnIdle {
                assertEquals(type.name, subject.id, selected)
                assertEquals(listOf(starting), history)
                val result = state.value.shapeOverlays.first()
                assertEquals(subject.copy(transform = result.transform), result)
                assertTrue(result.transform.x > .58f)
                assertTrue(result.transform.y > .53f)
                assertTrue(result.transform.angle in 20f..55f)
                assertTrue(result.transform.size > .6f)
                assertEquals(other, state.value.shapeOverlays.last())
                assertEquals(text, state.value.textOverlays.single())
            }
        }
    }

    @Test fun zoomedPreviewMatchesExportAndStackingSurvivesCropRotationAndFlip() {
        val input = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val red = PhotoShapeOverlay(0, PhotoShape.SQUARE, PhotoOverlayTransform(.50f, .50f, .62f, 25f), Color.RED)
        val blue = PhotoShapeOverlay(1, PhotoShape.ROUNDED_RECTANGLE, PhotoOverlayTransform(.5f, .5f, .36f, 37f), Color.BLUE, .65f)
        val text = PhotoTextOverlay(2, "I", PhotoTextPlacement(y = .5f, size = .12f, foreground = Color.GREEN, background = Color.GREEN))
        val edit = PhotoEdit(textOverlays = listOf(text), shapeOverlays = listOf(red, blue))
        val rendered = renderPhoto(input, edit)
        try {
            assertEquals(Color.GREEN, rendered.getPixel(100, 100))
            assertTrue(Color.blue(rendered.getPixel(122, 110)) > 135)
            assertEquals(Color.RED, rendered.getPixel(149, 108))
            val zoom = mutableStateOf(1f)
            compose.setContent {
                MaterialTheme {
                    Box(Modifier.size(200.dp).testTag("shape-preview").clipToBounds().background(androidx.compose.ui.graphics.Color.White)) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            scaleX = zoom.value
                            scaleY = zoom.value
                            translationX = size.width * .08f * (zoom.value - 1f)
                            translationY = size.height * -.06f * (zoom.value - 1f)
                        }) {
                            EditablePhotoOverlays(edit, 200, 200, null, onSelect = {}, onChange = {}, onGestureFinished = {})
                        }
                    }
                }
            }
            for (scale in listOf(1f, 1.7f, 2.2f)) {
                compose.runOnIdle { zoom.value = scale }
                val pixels = compose.onNodeWithTag("shape-preview").captureToImage().toPixelMap()
                for ((x, y) in listOf(.50f to .50f, .61f to .55f, .31f to .38f, .37f to .46f)) {
                    val dx = (.5f + (x - .5f) * scale + .08f * (scale - 1f)) * pixels.width
                    val dy = (.5f + (y - .5f) * scale - .06f * (scale - 1f)) * pixels.height
                    val actual = pixels[dx.toInt(), dy.toInt()].toArgb()
                    val expected = rendered.getPixel((x * 200).toInt(), (y * 200).toInt())
                    assertTrue("Scale $scale, $x/$y: $expected vs $actual", Color.red(actual) in (Color.red(expected) - 4)..(Color.red(expected) + 4))
                    assertTrue(Color.green(actual) in (Color.green(expected) - 4)..(Color.green(expected) + 4))
                    assertTrue(Color.blue(actual) in (Color.blue(expected) - 4)..(Color.blue(expected) + 4))
                }
            }
            val bubble = PhotoShapeOverlay(5, PhotoShape.SPEECH_BUBBLE, PhotoOverlayTransform(.28f, .63f, .22f, 27f), Color.MAGENTA)
            val turned = PhotoEdit(left = .1f, top = .08f, right = .9f, bottom = .91f, shapeOverlays = listOf(bubble))
                .rotateClockwise().flipHorizontally()
            val after = turned.shapeOverlays.single()
            assertEquals(.63f, after.transform.x, .001f)
            assertEquals(.28f, after.transform.y, .001f)
            assertEquals(243f, after.transform.angle, .001f)
            assertTrue(after.mirrored)
            val cropped = renderPhoto(input, turned)
            try {
                val x = (after.transform.x - turned.left) / (turned.right - turned.left) * cropped.width
                val y = (after.transform.y - turned.top) / (turned.bottom - turned.top) * cropped.height
                assertEquals(Color.MAGENTA, cropped.getPixel(x.toInt(), y.toInt()))
                assertEquals(Color.WHITE, cropped.getPixel(2, 2))
            } finally { cropped.recycle() }
        } finally { rendered.recycle(); input.recycle() }
    }

    @Test fun shapeControlsDisplayArabicLabelsInRtl() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale("ar")) }
        var added: PhotoShape? = null
        compose.setContent {
            CompositionLocalProvider(
                LocalContext provides context.createConfigurationContext(config),
                LocalConfiguration provides config,
                LocalLayoutDirection provides LayoutDirection.Rtl
            ) {
                MaterialTheme {
                    PhotoShapeControls(emptyList(), null, true, { added = it }, {}, {}, {}, {}, {}, {})
                }
            }
        }
        val star = compose.onNodeWithText("نجمة")
        val cloud = compose.onNodeWithText("سحابة")
        assertTrue(star.getUnclippedBoundsInRoot().left > cloud.getUnclippedBoundsInRoot().left)
        star.performClick()
        compose.runOnIdle { assertEquals(PhotoShape.STAR, added) }
    }
}
