package com.lumio.gallery

import android.graphics.Bitmap
import android.graphics.Color
import android.content.ContentUris
import android.provider.MediaStore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.*
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.screens.EditablePhotoOverlays
import com.lumio.gallery.ui.screens.OverlayTool
import com.lumio.gallery.ui.screens.PhotoEditorScreen
import com.lumio.gallery.ui.screens.PhotoFontSizeSlider
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhotoEditorToolsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun heldRoughCircleClosesTheSeamAndSavesToPng() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val stem = "smart-ink-${android.os.SystemClock.uptimeMillis()}"
        val saved = java.util.concurrent.atomic.AtomicBoolean()
        val ticks = java.util.concurrent.atomic.AtomicInteger()
        val uri = writeMedia(context, "$stem.png", "image/png", "Pictures/Lumio") {
            val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            try { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } finally { bitmap.recycle() }
        }
        fun savedCopy() = resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf("${stem}_edited.png"), null
        )?.use {
            if (it.moveToFirst()) ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it.getLong(0)) else null
        }
        try {
            val item = MediaItem(814, uri, "$stem.png", 1, false, "image/png", 1, "Lumio", 0, 1, 160, 160, 1)
            val haptics = object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    if (hapticFeedbackType == HapticFeedbackType.TextHandleMove) ticks.incrementAndGet()
                }
            }
            compose.setContent {
                CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                    MaterialTheme { PhotoEditorScreen(item, {}, { saved.set(true) }) }
                }
            }
            val preview = compose.onNodeWithContentDescription("Photo preview")
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo preview").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Editing tools").performScrollToIndex(4)
            compose.onNodeWithText("Draw").performClick()
            preview.performTouchInput {
                fun sample(i: Int): Offset {
                    val angle = i * 2 * PI / 40
                    val radius = width * .29 * (1 + .055 * sin(angle * 5))
                    return center + Offset((radius * cos(angle)).toFloat(), (radius * sin(angle)).toFloat())
                }
                down(sample(0))
                for (i in 1..37) moveTo(0, sample(i))
            }
            val holdUntil = android.os.SystemClock.uptimeMillis() + 700
            compose.mainClock.advanceTimeBy(800)
            compose.waitUntil(3_000) { android.os.SystemClock.uptimeMillis() >= holdUntil }
            assertEquals(0, ticks.get())
            preview.performTouchInput { up() }
            compose.onNodeWithContentDescription("More").performClick()
            compose.onNodeWithText("Save as PNG").performClick()
            compose.waitUntil(6_000) { saved.get() }
            val bitmap = readBitmap(context, checkNotNull(savedCopy()))
            try {
                assertEquals(160, bitmap.width)
                assertEquals(160, bitmap.height)
                assertEquals(Color.WHITE, bitmap.getPixel(80, 80))
                val closedGap = (121..129).any { x ->
                    (67..72).any { y -> bitmap.getPixel(x, y) != Color.WHITE }
                }
                assertTrue("The saved correction must cover the gap in the original stroke", closedGap)
            } finally { bitmap.recycle() }
        } finally {
            savedCopy()?.let { resolver.delete(it, null, null) }
            resolver.delete(uri, null, null)
        }
    }

    @Test fun correctedStrokeUndoAndRedoAreOneEdit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(context)
        val oldColor = prefs.photoBrushColor
        val oldWidth = prefs.photoBrushSize
        val ticks = java.util.concurrent.atomic.AtomicInteger()
        val uri = writeMedia(context, "editor-shape.png", "image/png", "Pictures/Lumio") {
            val bitmap = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            try { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            finally { bitmap.recycle() }
        }
        try {
            prefs.photoBrushColor = Color.BLUE
            prefs.photoBrushSize = .028f
            val haptics = object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    if (hapticFeedbackType == HapticFeedbackType.TextHandleMove) ticks.incrementAndGet()
                }
            }
            val item = MediaItem(810, uri, "editor-shape.png", 1, false, "image/png", 1, "Lumio", 0, 1, 120, 60, 1)
            compose.setContent {
                CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                    MaterialTheme { PhotoEditorScreen(item, {}, {}) }
                }
            }
            val preview = compose.onNodeWithContentDescription("Photo preview")
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo preview").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Editing tools").performScrollToIndex(4)
            compose.onNodeWithText("Draw").performClick()
            preview.performTouchInput {
                down(center - Offset(width * .33f, 0f))
                moveTo(0, center + Offset(0f, height * .04f))
                moveTo(0, center + Offset(width * .33f, 0f))
            }
            val holdUntil = android.os.SystemClock.uptimeMillis() + 700
            compose.mainClock.advanceTimeBy(800)
            compose.waitUntil(3_000) { android.os.SystemClock.uptimeMillis() >= holdUntil }
            assertEquals(0, ticks.get())
            preview.performTouchInput { up() }
            fun centerColor(): Int {
                val image = preview.captureToImage().toPixelMap()
                return image[image.width / 2, image.height / 2].toArgb()
            }
            fun blueInkVisible(): Boolean {
                val color = centerColor()
                return Color.blue(color) > 225 && Color.red(color) < 110
            }
            compose.waitUntil(5_000) { blueInkVisible() }
            compose.onNodeWithText("Undo").performClick().assertIsNotEnabled()
            compose.waitUntil(5_000) { centerColor() == Color.WHITE }
            compose.onNodeWithText("Redo").performClick().assertIsNotEnabled()
            compose.waitUntil(5_000) { blueInkVisible() }
        } finally {
            prefs.photoBrushColor = oldColor
            prefs.photoBrushSize = oldWidth
            context.contentResolver.delete(uri, null, null)
        }
    }

    @Test fun straightenHasNoEmptyCornersAndUsesTheExportTransform() {
        val bitmap = Bitmap.createBitmap(120, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        for (x in 60 until bitmap.width) for (y in 0 until bitmap.height) bitmap.setPixel(x, y, Color.BLUE)
        try {
            for (angle in listOf(-45f, 45f)) {
                val edited = PhotoEdit(straighten = angle).rotateClockwise().flipHorizontally()
                val cropped = edited.copy(left = .15f, right = .8f, top = .12f, bottom = .9f)
                for (edit in listOf(edited, cropped)) {
                    val preview = renderPhotoBase(bitmap, edit)
                    val exported = renderPhoto(bitmap, edit)
                    try {
                        assertTrue(preview.sameAs(exported))
                        for (x in listOf(0, exported.width - 1)) for (y in listOf(0, exported.height - 1)) {
                            assertEquals(255, Color.alpha(exported.getPixel(x, y)))
                        }
                        val untilted = renderPhoto(bitmap, edit.copy(straighten = 0f))
                        try {
                            assertEquals(untilted.width, exported.width)
                            assertEquals(untilted.height, exported.height)
                            assertFalse(untilted.sameAs(exported))
                        } finally { untilted.recycle() }
                    } finally {
                        preview.recycle()
                        exported.recycle()
                    }
                }
            }
        } finally { bitmap.recycle() }
    }

    @Test fun resetAdjustmentsPreservesOtherEdits() {
        val geometry = PhotoEdit(
            rotation = 90, mirror = true, left = .12f, top = .15f, right = .8f, bottom = .9f, scale = 50,
            strokes = listOf(InkStroke(listOf(.3f to .7f), Color.GREEN, .04f)),
            textOverlays = listOf(PhotoTextOverlay(1, "Caption")),
            blur = PhotoBlur(40, listOf(PhotoBlurStroke(listOf(.4f to .6f), 70, .2f))),
            straighten = -20f
        )
        assertEquals(geometry, geometry.copy(brightness = 55f, contrast = 1.3f, saturation = .3f).resetAdjustments())
    }

    @Test fun originalHoldStraightenUndoAndBrushPreferencesInEditor() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(ctx)
        val savedColor = prefs.photoBrushColor
        val savedSize = prefs.photoBrushSize
        val original = mutableStateOf(true)
        val uri = writeMedia(ctx, "photo-editor-074-test.png", "image/png", "Pictures/Lumio") {
            val bitmap = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.RED)
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            } finally { bitmap.recycle() }
        }
        try {
            val item = MediaItem(809, uri, "photo-editor-074-test.png", 1, false, "image/png", 1, "Lumio", 0, 1, 120, 60, 1)
            compose.setContent {
                MaterialTheme {
                    val vm: GalleryViewModel = viewModel()
                    if (original.value) PhotoEditorScreen(item, {}, {})
                }
            }
            val preview = compose.onNodeWithContentDescription("Photo preview")
            val before = compose.onNodeWithContentDescription("Original photo")
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo preview").fetchSemanticsNodes().isNotEmpty() }
            fun holdPhoto() {
                preview.performTouchInput { down(center) }
                compose.mainClock.advanceTimeBy(700)
            }
            fun releasePhoto() { preview.performTouchInput { up() } }
            fun chooseTool(index: Int, label: String) {
                compose.onNodeWithContentDescription("Editing tools").performScrollToIndex(index)
                compose.onNodeWithText(label).performClick()
            }
            val angle = compose.onNodeWithContentDescription("Straighten").performScrollTo()
            angle.performSemanticsAction(SemanticsActions.SetProgress) { it(45f) }
            compose.onNodeWithText("Straighten 45°").assertExists()
            holdPhoto()
            before.assertIsDisplayed()
            releasePhoto()
            before.assertDoesNotExist()
            compose.onNodeWithText("Undo").performClick()
            compose.onNodeWithText("Straighten 0°").assertExists()
            compose.onNodeWithText("Redo").performClick()
            compose.onNodeWithText("Straighten 45°").assertExists()
            compose.onNodeWithText("Reset angle").performScrollTo().performClick()
            compose.onNodeWithText("Straighten 0°").assertExists()
            chooseTool(3, "Adjust")
            holdPhoto()
            before.assertIsDisplayed()
            releasePhoto()
            before.assertDoesNotExist()
            chooseTool(4, "Draw")
            compose.onNodeWithTag("brush-color-${Color.BLUE}").performClick()
            val width = compose.onNodeWithContentDescription("Width").performScrollTo()
            width.performSemanticsAction(SemanticsActions.SetProgress) { it(.10f) }
            holdPhoto()
            before.assertDoesNotExist()
            releasePhoto()
            assertEquals(Color.BLUE, Prefs(ctx).photoBrushColor)
            assertEquals(.10f, Prefs(ctx).photoBrushSize, .001f)
            compose.runOnIdle { original.value = false }
            preview.assertDoesNotExist()
            compose.runOnIdle { original.value = true }
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo preview").fetchSemanticsNodes().isNotEmpty() }
            chooseTool(4, "Draw")
            assertEquals(.10f, width.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, .001f)
            preview.performTouchInput { swipe(center - Offset(this.width / 5f, 0f), center + Offset(this.width / 5f, 0f)) }
            compose.waitUntil(5_000) {
                val pixels = preview.captureToImage().toPixelMap()
                pixels[pixels.width / 2, pixels.height / 2].toArgb() == Color.BLUE
            }
        } finally {
            prefs.photoBrushColor = savedColor
            prefs.photoBrushSize = savedSize
            ctx.contentResolver.delete(uri, null, null)
        }
    }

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
        val regular = renderPhoto(source, withCaption(caption, placement))
        try {
            for (font in PhotoTextFont.entries.filter { it != PhotoTextFont.REGULAR }) {
                val styled = renderPhoto(source, withCaption(caption, placement.copy(font = font)))
                try { assertFalse(regular.sameAs(styled)) } finally { styled.recycle() }
            }
            val left = renderPhoto(source, withCaption(caption, placement.copy(alignment = PhotoTextAlignment.LEFT)))
            val right = renderPhoto(source, withCaption(caption, placement.copy(alignment = PhotoTextAlignment.RIGHT)))
            val rotated = renderPhoto(source, withCaption(caption, placement.copy(angle = 90f)))
            try {
                assertFalse(left.sameAs(right))
                assertFalse(regular.sameAs(rotated))
            } finally { left.recycle(); right.recycle(); rotated.recycle() }
        } finally { regular.recycle(); source.recycle() }
    }

    @Test fun textPinchRotatesAndResizesAndVerticalSliderSharesTheSize() {
        val first = PhotoTextOverlay(1, "Transform", PhotoTextPlacement(y = .5f, size = .15f))
        val second = PhotoTextOverlay(2, "Other", PhotoTextPlacement(x = .75f, y = .18f))
        val edit = mutableStateOf(PhotoEdit(textOverlays = listOf(first, second)))
        val selected = mutableStateOf(2L)
        fun overlay(id: Long) = edit.value.textOverlays.single { it.id == id }
        fun change(id: Long, placement: PhotoTextPlacement) {
            edit.value = edit.value.putOverlay(overlay(id).copy(placement = placement))
        }
        compose.setContent {
            MaterialTheme {
                Row {
                    val current = overlay(selected.value)
                    PhotoFontSizeSlider(current.placement.size, (current.placement.size * 240).toInt(),
                        160.dp, true, Modifier, { size -> change(current.id, current.placement.copy(size = size)) }, {})
                    Box(Modifier.size(240.dp).testTag("text area")) {
                        EditablePhotoOverlays(edit.value, 240, 240, OverlayTool.TEXT,
                            onSelect = { selected.value = it.id },
                            onChange = { edit.value = edit.value.putOverlay(it) },
                            onGestureFinished = {})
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
            assertEquals(1L, selected.value)
            assertTrue(overlay(1).placement.size > .19f)
            assertTrue(overlay(1).placement.angle in 20f..340f)
            assertEquals(second, overlay(2))
        }
        compose.onNodeWithContentDescription("Font size").performSemanticsAction(SemanticsActions.SetProgress) {
            it(.3f)
        }
        compose.runOnIdle {
            assertEquals(.3f, overlay(1).placement.size, .001f)
            assertEquals(second, overlay(2))
        }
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
                        PhotoEditorScreen(item, { exited.value = true }, {})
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
            compose.onNodeWithText("Your unsaved changes will be lost.").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            clear.assertIsEnabled().performClick()
            compose.onNodeWithText("Discard", substring = false).performClick()
            clear.assertIsNotEnabled()
            compose.onNodeWithText("Whole image").performScrollTo().performClick()
            compose.onNodeWithText("Strength 0").performScrollTo().assertIsDisplayed()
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

    @Test fun exportIncludesBothOverlaysAndCanRemoveOneIndependently() {
        val source = Bitmap.createBitmap(500, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val left = PhotoTextOverlay(1, "Left", PhotoTextPlacement(x = .25f, y = .25f, background = Color.RED))
        val right = PhotoTextOverlay(2, "Right", PhotoTextPlacement(x = .75f, y = .75f, background = Color.BLUE))
        val edit = PhotoEdit(textOverlays = listOf(left, right))
        val both = renderPhoto(source, edit)
        val remaining = renderPhoto(source, edit.copy(textOverlays = listOf(right)))
        try {
            assertEquals(Color.RED, both.getPixel(125, 86))
            assertEquals(Color.BLUE, both.getPixel(375, 286))
            assertEquals(Color.BLACK, remaining.getPixel(125, 86))
            assertEquals(Color.BLUE, remaining.getPixel(375, 286))
        } finally {
            source.recycle(); both.recycle(); remaining.recycle()
        }
    }

    private fun withCaption(text: String, placement: PhotoTextPlacement) =
        PhotoEdit(textOverlays = listOf(PhotoTextOverlay(1, text, placement)))

    private fun waitForPortrait(preview: SemanticsNodeInteraction) {
        compose.waitUntil(5000) {
            val bounds = preview.getUnclippedBoundsInRoot()
            bounds.bottom - bounds.top > bounds.right - bounds.left
        }
    }
}
