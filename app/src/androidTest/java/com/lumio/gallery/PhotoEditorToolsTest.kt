package com.lumio.gallery

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.*
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.screens.EditablePhotoText
import com.lumio.gallery.ui.screens.PhotoEditorScreen
import com.lumio.gallery.ui.screens.PhotoFontSizeSlider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhotoEditorToolsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun rotateAndFlipKeepPreviewAndExportInTheSameOrientation() {
        val image = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) for (x in 0 until 80) {
            image.setPixel(x, y, if (y < 20) {
                if (x < 40) Color.RED else Color.GREEN
            } else {
                if (x < 40) Color.BLUE else Color.WHITE
            })
        }
        try {
            val rotated = PhotoEdit().rotateClockwise()
            val flipped = rotated.flipHorizontally()
            val preview = renderPhotoBase(image, flipped)
            val exported = renderPhoto(image, flipped)
            try {
                assertEquals(40, exported.width)
                assertEquals(80, exported.height)
                assertEquals(Color.RED, exported.getPixel(5, 5))
                assertEquals(Color.BLUE, exported.getPixel(35, 5))
                assertTrue(preview.sameAs(exported))
            } finally {
                preview.recycle()
                exported.recycle()
            }
            val fourTurns = generateSequence(PhotoEdit()) { it.rotateClockwise() }.elementAt(4)
            val restored = renderPhoto(image, fourTurns)
            try { assertTrue(image.sameAs(restored)) } finally { restored.recycle() }
        } finally { image.recycle() }
    }

    @Test fun blurChangesOnlyTheBrushRegionAndMapsThroughCropAndRotation() {
        val source = Bitmap.createBitmap(760, 600, Bitmap.Config.ARGB_8888)
        for (y in 0 until source.height) for (x in 0 until source.width) {
            source.setPixel(x, y, if ((x + y) % 2 == 0) Color.WHITE else Color.BLACK)
        }
        val stroke = PhotoBlurStroke(listOf(.42f to .5f, .59f to .5f), 100, .2f)
        val edit = PhotoEdit(left = .15f, right = .85f, blur = PhotoBlur(strokes = listOf(stroke))).rotateClockwise()
        val clear = renderPhoto(source, edit.copy(blur = PhotoBlur()))
        val local = renderPhoto(source, edit)
        val whole = renderPhoto(source, edit.copy(blur = PhotoBlur(whole = 100)))
        try {
            assertEquals(600, local.width)
            assertEquals(532, local.height)
            for ((x, y) in listOf(0 to 0, 40 to 40, 580 to 500)) {
                assertEquals(clear.getPixel(x, y), local.getPixel(x, y))
                assertNotEquals(clear.getPixel(x, y), whole.getPixel(x, y))
            }
            assertNotEquals(clear.getPixel(300, 250), local.getPixel(300, 250))
            for (x in 510..514) assertTrue(Color.red(whole.getPixel(x, 100)) in 100..155)
        } finally {
            clear.recycle()
            local.recycle()
            whole.recycle()
            source.recycle()
        }
    }

    @Test fun mixedLanguageTextStylesAndAlignmentChangeTheExport() {
        val source = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val caption = "Arabic and English\nسلام"
        val placement = PhotoTextPlacement(y = .5f, size = .09f, background = Color.BLUE)
        val regular = renderPhoto(source, PhotoEdit(text = caption, textPlacement = placement))
        try {
            for (font in PhotoTextFont.entries.filter { it != PhotoTextFont.REGULAR }) {
                val styled = renderPhoto(source, PhotoEdit(text = caption, textPlacement = placement.copy(font = font)))
                try { assertFalse(regular.sameAs(styled)) } finally { styled.recycle() }
            }
            val left = renderPhoto(source, PhotoEdit(text = caption, textPlacement = placement.copy(alignment = PhotoTextAlignment.LEFT)))
            val right = renderPhoto(source, PhotoEdit(text = caption, textPlacement = placement.copy(alignment = PhotoTextAlignment.RIGHT)))
            val rotated = renderPhoto(source, PhotoEdit(text = caption, textPlacement = placement.copy(angle = 90f)))
            try {
                assertFalse(left.sameAs(right))
                assertFalse(regular.sameAs(rotated))
            } finally { left.recycle(); right.recycle(); rotated.recycle() }
        } finally { regular.recycle(); source.recycle() }
    }

    @Test fun textPinchRotatesAndResizesAndVerticalSliderSharesTheSize() {
        val edit = mutableStateOf(PhotoEdit(text = "Transform", textPlacement = PhotoTextPlacement(y = .5f, size = .15f)))
        compose.setContent {
            MaterialTheme {
                Row {
                    PhotoFontSizeSlider(edit.value.textPlacement.size, (edit.value.textPlacement.size * 240).toInt(),
                        160.dp, true, Modifier, { new ->
                            edit.value = edit.value.copy(textPlacement = edit.value.textPlacement.copy(size = new))
                        }, {})
                    Box(Modifier.size(240.dp).testTag("text area")) {
                        EditablePhotoText(edit.value, 240, 240, true,
                            { edit.value = edit.value.copy(textPlacement = it) }, {})
                    }
                }
            }
        }
        compose.onNodeWithTag("text area").performTouchInput {
            down(0, center - Offset(width * .12f, 0f))
            down(1, center + Offset(width * .12f, 0f))
            updatePointerTo(0, center - Offset(width * .20f, height * .14f))
            updatePointerTo(1, center + Offset(width * .20f, height * .14f))
            move()
            up(1)
            up(0)
        }
        compose.runOnIdle {
            assertTrue(edit.value.textPlacement.size > .19f)
            assertTrue(edit.value.textPlacement.angle in 20f..340f)
        }
        compose.onNodeWithContentDescription("Font size").performSemanticsAction(SemanticsActions.SetProgress) {
            it(.3f)
        }
        compose.runOnIdle { assertEquals(.3f, edit.value.textPlacement.size, .001f) }
    }

    @Test fun editorPreviewsRotateAndKeepsEditsOnCancelAndClearsOnlyBlur() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = writeMedia(context, "editor-tools-test.png", "image/png", "Pictures/Lumio") {
            val image = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888)
            try { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) } finally { image.recycle() }
        }
        val exited = mutableStateOf(false)
        try {
            val item = MediaItem(808, uri, "editor-tools-test.png", 1, false, "image/png", 1, "Lumio", 0, 1, 120, 60, 1)
            compose.setContent {
                MaterialTheme {
                    if (!exited.value) {
                        val vm: GalleryViewModel = viewModel()
                        PhotoEditorScreen(vm, item, { exited.value = true }, {}, { _, _ -> })
                    }
                }
            }
            val preview = compose.onNodeWithContentDescription("Photo preview")
            compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Photo preview").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Rotate").performClick()
            waitForPortrait(preview)
            compose.onNodeWithText("Undo").performClick()
            compose.waitUntil(5000) {
                val bounds = preview.getUnclippedBoundsInRoot()
                bounds.right - bounds.left > bounds.bottom - bounds.top
            }
            compose.onNodeWithText("Redo").performClick()
            waitForPortrait(preview)
            compose.onNodeWithText("Flip").performClick()
            compose.onNodeWithContentDescription("Editing tools").performScrollToIndex(5)
            compose.onNodeWithText("Blur").performClick()
            val strength = compose.onNodeWithContentDescription("Blur strength")
            strength.performSemanticsAction(SemanticsActions.SetProgress) { it(85f) }
            compose.onNodeWithText("Strength 85").assertExists()
            compose.onNodeWithText("Brush", substring = false).performClick()
            compose.onNodeWithContentDescription("Blur brush size").performSemanticsAction(SemanticsActions.SetProgress) { it(.25f) }
            compose.onNodeWithText("Brush size 25%").assertExists()
            preview.performTouchInput { swipe(centerLeft + Offset(width / 4f, 0f), centerRight - Offset(width / 4f, 0f)) }
            val undoStroke = compose.onNodeWithText("Undo stroke").performScrollTo()
            undoStroke.assertIsEnabled().performClick().assertIsNotEnabled()
            val clear = compose.onNodeWithText("Clear").performScrollTo()
            clear.performClick()
            compose.onNodeWithText("Are you sure you want to discard your changes?").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            clear.assertIsEnabled().performClick()
            compose.onNodeWithText("Discard", substring = false).performClick()
            clear.assertIsNotEnabled()
            compose.onNodeWithText("Whole image").performClick()
            compose.onNodeWithText("Strength 0").assertExists()
            waitForPortrait(preview)
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("Cancel").performClick()
            preview.assertIsDisplayed()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("Discard", substring = false).performClick()
            compose.runOnIdle { assertTrue(exited.value) }
            val unchanged = readBitmap(context, uri)
            try { assertEquals(120, unchanged.width); assertEquals(60, unchanged.height) } finally { unchanged.recycle() }
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }

    private fun waitForPortrait(preview: SemanticsNodeInteraction) {
        compose.waitUntil(5000) {
            val bounds = preview.getUnclippedBoundsInRoot()
            bounds.bottom - bounds.top > bounds.right - bounds.left
        }
    }
}
